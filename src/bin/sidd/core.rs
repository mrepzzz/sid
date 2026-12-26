//! State on disk, parent sessions, and every request the app can make.
use crate::sys;
use chrono::{DateTime, NaiveDateTime};
use serde_json::{json, Value};
use sid::clock::Clock;
use sid::model::{Alert, Config, Phone, Request, State};
use sid::remote::Link;
use sid::rules::{self, Downtime};
use sid::totp;
use std::collections::HashMap;
use std::path::PathBuf;
use std::time::{Duration, Instant};

const SESSION: Duration = Duration::from_secs(5 * 60);
const FREE_TRIES: u32 = 5;

pub struct Core {
    pub dir: PathBuf,
    pub state: State,
    pub dirty: bool,
    pub uninstall: bool,
    /// When this computer's status last reached the relay, and what went wrong if it didn't.
    pub report_sent: Option<i64>,
    pub report_problem: Option<String>,
    clock: Clock,
    clock_wrong: bool,
    pending: Option<Vec<u8>>,
    /// token -> (user, last used)
    sessions: HashMap<String, (sys::Uid, Instant)>,
    /// Per user, so a child guessing cannot lock the parent out.
    fails: HashMap<sys::Uid, (u32, Instant)>,
}

type Reply = Result<Value, String>;

impl Core {
    pub fn load(dir: PathBuf) -> Result<Core, String> {
        let state: State = match std::fs::read(dir.join("state.json")) {
            Ok(b) => serde_json::from_slice(&b).map_err(|e| format!("state.json is damaged: {e}"))?,
            Err(e) if e.kind() == std::io::ErrorKind::NotFound => State::default(),
            Err(e) => return Err(format!("cannot read state.json: {e}")),
        };
        let clock = Clock::start(sys::wall(), sys::counter(), state.clock);
        Ok(Core {
            clock,
            dir,
            state,
            dirty: false,
            uninstall: false,
            report_sent: None,
            report_problem: None,
            clock_wrong: false,
            pending: None,
            sessions: HashMap::new(),
            fails: HashMap::new(),
        })
    }

    pub fn save(&mut self) -> Result<(), String> {
        self.state.clock = Some(self.clock.save(sys::wall(), sys::counter()));
        // Usage older than a week is not shown anywhere.
        while self.state.usage.len() > 8 {
            self.state.usage.pop_first();
        }
        while self.state.extra.len() > 8 {
            self.state.extra.pop_first();
        }
        let tmp = self.dir.join("state.json.tmp");
        let write = || -> std::io::Result<()> {
            sys::write_private(&tmp, &serde_json::to_vec_pretty(&self.state)?)?;
            std::fs::rename(&tmp, self.dir.join("state.json"))
        };
        write().map_err(|e| format!("Couldn't save: {e}"))?;
        self.dirty = false;
        Ok(())
    }

    /// Notes a sign that SID was stopped or removed. The same note twice in ten minutes is kept once.
    pub fn alert(&mut self, at: i64, what: &str) {
        if self.state.alerts.last().is_some_and(|a| a.what == what && (at - a.at).abs() < 10 * 60_000) {
            return;
        }
        eprintln!("sidd: {what}");
        self.state.alerts.push(Alert { at, what: what.into() });
        let extra = self.state.alerts.len().saturating_sub(20);
        self.state.alerts.drain(..extra);
        // Saved at once: whoever stopped SID may stop it again before the next save.
        if self.save().is_err() {
            self.dirty = true;
        }
    }

    /// Notes an app closed for running from outside the Applications folder, newest first.
    pub fn closed_outside(&mut self, id: &str, name: &str, path: &str, at: i64) {
        let list = &mut self.state.closed_outside;
        if let Some(i) = list.iter().position(|c| c.id.eq_ignore_ascii_case(id)) {
            // Saved again at most once a minute while it keeps being closed.
            if at - list[i].at < 60_000 {
                return;
            }
            list.remove(i);
        }
        list.insert(0, sid::model::Closed { id: id.into(), name: name.into(), path: path.into(), at });
        list.truncate(20);
        self.dirty = true;
    }

    pub fn now(&self) -> NaiveDateTime {
        let tz: chrono_tz::Tz = self.state.config.timezone.parse().unwrap_or(chrono_tz::UTC);
        let now = DateTime::from_timestamp(self.unix_now() as i64, 0).unwrap_or_default();
        now.with_timezone(&tz).naive_local()
    }

    fn unix_now(&self) -> u64 {
        self.clock.now(sys::counter()) as u64
    }

    /// Follows the real time. Returns true when the Mac's clock was just found
    /// changed or put right.
    pub fn tick_clock(&mut self) -> bool {
        let (wall, counter) = (sys::wall(), sys::counter());
        self.clock.tick(wall, counter);
        self.note_clock(self.clock.changed(wall, counter))
    }

    pub fn set_clock(&mut self, real: f64, counter: f64) {
        self.clock.set(real, counter);
        self.note_clock(self.clock.changed(sys::wall(), sys::counter()));
    }

    pub fn clock_wrong(&self) -> bool {
        self.clock_wrong
    }

    fn note_clock(&mut self, wrong: bool) -> bool {
        if wrong == self.clock_wrong {
            return false;
        }
        self.clock_wrong = wrong;
        if wrong {
            self.state.clock_changed = Some(self.now().format("%Y-%m-%dT%H:%M").to_string());
        }
        eprintln!("sidd: the Mac's clock {}", if wrong { "is wrong; using SID's own time" } else { "is right again" });
        // Saved at once, so a restart can't hide it.
        if let Err(e) = self.save() {
            eprintln!("sidd: {e}");
        }
        true
    }

    pub fn used(&self, user: &str, bundle: &str) -> f64 {
        let day = self.now().date().to_string();
        let u = self.state.usage.get(&day).and_then(|d| d.get(user));
        u.and_then(|m| m.get(bundle)).copied().unwrap_or(0.0)
    }

    pub fn extra(&self, bundle: &str) -> u32 {
        let day = self.now().date().to_string();
        self.state.extra.get(&day).and_then(|d| d.get(bundle)).copied().unwrap_or(0)
    }

    pub fn add_usage(&mut self, user: &str, bundle: &str, secs: f64) {
        let day = self.now().date().to_string();
        let day = self.state.usage.entry(day).or_default();
        *day.entry(user.into()).or_default().entry(bundle.into()).or_default() += secs;
        self.dirty = true;
    }

    pub fn downtime(&self) -> Downtime {
        rules::downtime(&self.state.config.shutdown, self.now(), self.state.skip_shutdown.as_deref())
    }

    /// Checks a parent key, slowing down guesses.
    fn check(&mut self, uid: &sys::Uid, secret: &[u8], code: &str) -> Result<(), String> {
        if let Some((n, at)) = self.fails.get(uid)
            && *n >= FREE_TRIES {
                let wait = 60u64 << (*n - FREE_TRIES).min(6);
                let left = wait.saturating_sub(at.elapsed().as_secs());
                if left > 0 {
                    return Err(format!("Too many wrong keys. Try again in {} min.", left.div_ceil(60)));
                }
            }
        match totp::verify(secret, code, self.unix_now(), self.state.last_step) {
            Some(step) => {
                self.fails.remove(uid);
                self.state.last_step = step;
                self.save()
            }
            None => {
                let e = self.fails.entry(uid.clone()).or_insert((0, Instant::now()));
                *e = (e.0 + 1, Instant::now());
                Err("That key is wrong or already used. Enter the one showing on your phone now.".into())
            }
        }
    }

    fn secret(&self) -> Result<Vec<u8>, String> {
        let s = self.state.secret.as_deref().ok_or("SID isn't set up yet.")?;
        totp::decode(s).ok_or_else(|| "The saved key is damaged.".into())
    }

    fn open_session(&mut self, uid: &sys::Uid) -> Value {
        let token = data_encoding::HEXLOWER.encode(&[totp::new_secret(), totp::new_secret()].concat());
        self.sessions.insert(token.clone(), (uid.clone(), Instant::now()));
        json!({ "token": token })
    }

    fn session_ok(&mut self, uid: &sys::Uid, token: &str, touch: bool) -> bool {
        self.sessions.retain(|_, (_, t)| t.elapsed() < SESSION);
        match self.sessions.get_mut(token) {
            Some((u, t)) if u == uid => {
                if touch {
                    *t = Instant::now();
                }
                true
            }
            _ => false,
        }
    }

    fn need(&mut self, uid: &sys::Uid, token: &str) -> Result<(), String> {
        if self.session_ok(uid, token, true) { Ok(()) } else { Err("LOCKED".into()) }
    }

    pub fn handle(&mut self, uid: sys::Uid, req: Request) -> Reply {
        let uid = &uid;
        let users = sys::users();
        let me = users.iter().find(|u| &u.uid == uid);
        match req {
            Request::Status { token } => {
                let unlocked = token.is_some_and(|t| self.session_ok(uid, &t, false));
                let day = self.now().date().to_string();
                let my_name = me.map(|u| u.name.clone()).unwrap_or_default();
                let cfg = &self.state.config;
                let mut usage = json!({});
                for u in &cfg.managed_users {
                    // A child sees their own time; the parent sees everyone's.
                    if unlocked || *u == my_name {
                        usage[u] = json!(self.state.usage.get(&day).and_then(|d| d.get(u)).cloned().unwrap_or_default());
                    }
                }
                let now = self.now();
                let down = match self.downtime() {
                    Downtime::None => Value::Null,
                    Downtime::Next(s) => json!({"inside": false, "start": s.format("%Y-%m-%dT%H:%M").to_string()}),
                    Downtime::Inside { start, .. } => json!({"inside": true, "start": start.format("%Y-%m-%dT%H:%M").to_string()}),
                };
                Ok(json!({
                    "enrolled": self.state.secret.is_some(),
                    "admin": me.is_some_and(|u| u.admin),
                    "me": my_name,
                    "unlocked": unlocked,
                    "config": cfg,
                    "usage": usage,
                    "extra": self.state.extra.get(&day).cloned().unwrap_or_default(),
                    "now": now.format("%Y-%m-%dT%H:%M").to_string(),
                    "clock_wrong": self.clock_wrong,
                    "clock_changed": if unlocked { json!(self.state.clock_changed) } else { Value::Null },
                    "downtime": down,
                    "skipped": self.state.skip_shutdown,
                    "users": if unlocked { json!(users) } else { json!([]) },
                    "mac_timezone": sys::timezone(),
                    "report": self.state.report.as_deref().and_then(|l| Link::parse(l).ok()).map(|l| json!({
                        "relay": l.relay,
                        // The link works like a key, so only the parent sees it.
                        "link": if unlocked { json!(l.text()) } else { Value::Null },
                        "sent": self.report_sent,
                        "problem": self.report_problem,
                    })),
                    "alerts": if unlocked { json!(self.state.alerts) } else { json!([]) },
                    "closed_outside": if unlocked { json!(self.state.closed_outside) } else { json!([]) },
                }))
            }
            Request::SetupBegin => {
                self.can_set_up(me)?;
                let secret = self.pending.get_or_insert_with(totp::new_secret);
                let uri = totp::uri(secret);
                let qr = qrcode::QrCode::new(&uri).map_err(|e| e.to_string())?;
                let svg = qr
                    .render::<qrcode::render::svg::Color>()
                    .min_dimensions(200, 200)
                    .dark_color(qrcode::render::svg::Color("#0B0F14"))
                    .light_color(qrcode::render::svg::Color("#FFFFFF"))
                    .build();
                Ok(json!({ "svg": svg, "secret": totp::encode(secret) }))
            }
            Request::SetupFinish { code } => {
                self.can_set_up(me)?;
                let secret = self.pending.clone().ok_or("Start setup again.")?;
                self.check(uid, &secret, &code)?;
                self.state.secret = Some(totp::encode(&secret));
                self.state.config = Config {
                    managed_users: users.iter().filter(|u| !u.admin).map(|u| u.name.clone()).collect(),
                    timezone: sys::timezone(),
                    ..Config::default()
                };
                self.save()?;
                self.pending = None;
                Ok(self.open_session(uid))
            }
            Request::Unlock { code } => {
                let s = self.secret()?;
                self.check(uid, &s, &code)?;
                Ok(self.open_session(uid))
            }
            Request::Lock { token } => {
                self.sessions.remove(&token);
                Ok(json!({}))
            }
            Request::Save { token, config } => {
                self.need(uid, &token)?;
                config.validate()?;
                let old = std::mem::replace(&mut self.state.config, config);
                let cfg = &self.state.config;
                self.state.closed_outside.retain(|c| !cfg.allowed_outside(&c.id));
                if old.shutdown != self.state.config.shutdown {
                    self.state.skip_shutdown = None;
                }
                self.save()?;
                Ok(json!({}))
            }
            Request::Apps { token } => {
                self.need(uid, &token)?;
                // Listed by the caller, outside the lock.
                Ok(json!({}))
            }
            Request::AddTime { token, bundle_id, minutes } => {
                self.need(uid, &token)?;
                let id = self.state.config.rule(&bundle_id).ok_or("That app has no limit.")?.bundle_id.clone();
                let day = self.now().date().to_string();
                let e = self.state.extra.entry(day).or_default().entry(id).or_default();
                *e = (*e + minutes.min(240)).min(1440);
                self.save()?;
                Ok(json!({}))
            }
            Request::SkipShutdown { token, skip } => {
                self.need(uid, &token)?;
                self.state.skip_shutdown = match (skip, self.downtime()) {
                    (true, Downtime::Next(start) | Downtime::Inside { start, .. }) => Some(start.date().to_string()),
                    _ => None,
                };
                self.save()?;
                Ok(json!({}))
            }
            Request::Phones { token } => {
                self.need(uid, &token)?;
                // The caller asks the relay for each phone's status, outside the lock.
                Ok(json!(self.state.phones))
            }
            Request::ReportOn { token, relay } => {
                self.need(uid, &token)?;
                let link = Link::new(&relay)?;
                self.state.report = Some(link.text());
                (self.report_sent, self.report_problem) = (None, None);
                self.save()?;
                Ok(json!({ "link": link.text() }))
            }
            Request::ReportOff { token } => {
                self.need(uid, &token)?;
                self.state.report = None;
                (self.report_sent, self.report_problem) = (None, None);
                self.save()?;
                Ok(json!({}))
            }
            Request::PhoneAdd { token, name, link } => {
                self.need(uid, &token)?;
                let l = Link::parse(&link)?;
                if self.state.phones.iter().any(|p| Link::parse(&p.link).is_ok_and(|o| o.key == l.key)) {
                    return Err("That phone is already here.".into());
                }
                if self.state.phones.len() >= 20 {
                    return Err("SID can control up to 20 phones.".into());
                }
                let name: String = name.trim().chars().take(40).collect();
                let mut id = [0u8; 6];
                getrandom::getrandom(&mut id).map_err(|e| e.to_string())?;
                self.state.phones.push(Phone {
                    id: data_encoding::HEXLOWER.encode(&id),
                    name: if name.is_empty() { "Phone".into() } else { name },
                    link: l.text(),
                });
                self.save()?;
                Ok(json!({}))
            }
            Request::PhoneRemove { token, id } => {
                self.need(uid, &token)?;
                self.state.phones.retain(|p| p.id != id);
                self.save()?;
                Ok(json!({}))
            }
            Request::PhoneSend { token, id, rules } => {
                self.need(uid, &token)?;
                let (_, link) = self.phone(&id)?;
                let mut msg = rules;
                let obj = msg.as_object_mut().ok_or("Bad rules.")?;
                // Each message must be newer than the last one the phone took.
                let after = obj.get("after").and_then(Value::as_i64).unwrap_or(0);
                let now_ms = (self.unix_now() * 1000) as i64;
                obj.remove("after");
                obj.insert("v".into(), json!(1));
                obj.insert("seq".into(), json!(now_ms.max(after + 1)));
                let body = serde_json::to_vec(&msg).map_err(|e| e.to_string())?;
                if body.len() > 48 * 1024 {
                    return Err("Too many rules to send at once.".into());
                }
                // The caller sends it to the relay, outside the lock.
                Ok(json!({ "url": link.url("rules"), "sealed": link.seal("rules", &body) }))
            }
            Request::Uninstall { code } => {
                let s = self.secret()?;
                self.check(uid, &s, &code)?;
                self.uninstall = true;
                Ok(json!({}))
            }
        }
    }

    fn phone(&self, id: &str) -> Result<(Phone, Link), String> {
        let p = self.state.phones.iter().find(|p| p.id == id).ok_or("That phone isn't here anymore.")?;
        Ok((p.clone(), Link::parse(&p.link)?))
    }

    fn can_set_up(&self, me: Option<&sys::User>) -> Result<(), String> {
        if self.state.secret.is_some() {
            return Err("SID is already set up.".into());
        }
        if !me.is_some_and(|u| u.admin) {
            return Err("Log in with an administrator account to set up SID.".into());
        }
        Ok(())
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use sid::model::*;

    fn core(name: &str) -> (Core, Vec<u8>, sys::Uid) {
        let dir = std::env::temp_dir().join(format!("sid-test-{name}-{}", std::process::id()));
        let _ = std::fs::remove_dir_all(&dir);
        std::fs::create_dir_all(&dir).unwrap();
        let mut c = Core::load(dir).unwrap();
        let k = totp::new_secret();
        c.state.secret = Some(totp::encode(&k));
        (c, k, test_uid(1))
    }
    #[cfg(unix)]
    fn test_uid(n: u32) -> sys::Uid {
        4000 + n
    }
    #[cfg(windows)]
    fn test_uid(n: u32) -> sys::Uid {
        format!("S-1-5-21-1-{n}")
    }
    fn other(_: &sys::Uid) -> sys::Uid {
        test_uid(2)
    }
    fn key(k: &[u8]) -> String {
        totp::code(k, sys::wall() as u64 / totp::STEP)
    }

    #[test]
    fn nothing_changes_without_a_key() {
        let (mut c, k, uid) = core("locked");
        let cfg = Config::default();
        for token in ["", "guess"] {
            let token = token.to_string();
            assert_eq!(c.handle(uid.clone(), Request::Save { token: token.clone(), config: cfg.clone() }).unwrap_err(), "LOCKED");
            assert!(c.handle(uid.clone(), Request::SkipShutdown { token: token.clone(), skip: true }).is_err());
            assert!(c.handle(uid.clone(), Request::AddTime { token, bundle_id: "x".into(), minutes: 5 }).is_err());
        }
        assert!(c.handle(uid.clone(), Request::Uninstall { code: "abc".into() }).is_err());
        assert!(!c.uninstall);
        assert!(c.handle(uid.clone(), Request::SetupBegin).is_err(), "no second setup");
        let t = c.handle(uid.clone(), Request::Unlock { code: key(&k) }).unwrap()["token"].as_str().unwrap().to_string();
        assert!(c.handle(other(&uid), Request::Save { token: t.clone(), config: cfg.clone() }).is_err(), "other user");
        assert!(c.handle(uid.clone(), Request::Save { token: t, config: cfg }).is_ok());
    }

    #[test]
    fn phones_need_the_key_and_messages_count_up() {
        let (mut c, k, uid) = core("phones");
        let link = Link { relay: "https://relay.example".into(), key: vec![5; 32] }.text();
        let add = |t: &str| Request::PhoneAdd { token: t.into(), name: " Ana's phone ".into(), link: link.clone() };
        assert_eq!(c.handle(uid.clone(), add("guess")).unwrap_err(), "LOCKED");
        assert_eq!(c.handle(uid.clone(), Request::Phones { token: "guess".into() }).unwrap_err(), "LOCKED");
        let t = c.handle(uid.clone(), Request::Unlock { code: key(&k) }).unwrap()["token"].as_str().unwrap().to_string();
        c.handle(uid.clone(), add(&t)).unwrap();
        assert!(c.handle(uid.clone(), add(&t)).unwrap_err().contains("already"));
        assert!(c.handle(uid.clone(), Request::PhoneAdd { token: t.clone(), name: "x".into(), link: "nonsense".into() }).is_err());
        let id = c.state.phones[0].id.clone();
        assert_eq!(c.state.phones[0].name, "Ana's phone");

        // The message is sealed for this phone, and newer than the one the phone last took.
        let far = 9_000_000_000_000i64;
        let plan = c.handle(uid.clone(), Request::PhoneSend { token: t.clone(), id: id.clone(), rules: json!({"after": far, "android": {}}) }).unwrap();
        let l = Link::parse(&link).unwrap();
        assert_eq!(plan["url"], l.url("rules"));
        let msg: Value = serde_json::from_slice(&l.open("rules", plan["sealed"].as_str().unwrap()).unwrap()).unwrap();
        assert_eq!(msg["seq"], far + 1);
        assert!(msg.get("after").is_none());

        c.handle(uid.clone(), Request::PhoneRemove { token: t.clone(), id: id.clone() }).unwrap();
        assert!(c.handle(uid.clone(), Request::PhoneSend { token: t, id, rules: json!({}) }).is_err());
        assert!(Core::load(c.dir.clone()).unwrap().state.phones.is_empty());
    }

    #[test]
    fn report_link_is_made_here_and_shown_only_unlocked() {
        let (mut c, k, uid) = core("report");
        assert_eq!(c.handle(uid.clone(), Request::ReportOn { token: "x".into(), relay: "https://r.example".into() }).unwrap_err(), "LOCKED");
        let t = c.handle(uid.clone(), Request::Unlock { code: key(&k) }).unwrap()["token"].as_str().unwrap().to_string();
        assert!(c.handle(uid.clone(), Request::ReportOn { token: t.clone(), relay: "http://r.example".into() }).is_err());
        let link = c.handle(uid.clone(), Request::ReportOn { token: t.clone(), relay: "https://r.example/".into() }).unwrap()["link"].as_str().unwrap().to_string();
        assert!(link.starts_with("https://r.example#"));
        c.alert(1000, "SID's service was stopped. SID started it again.");
        c.alert(2000, "SID's service was stopped. SID started it again.");
        assert_eq!(c.state.alerts.len(), 1, "the same note twice is kept once");
        let locked = c.handle(uid.clone(), Request::Status { token: None }).unwrap();
        assert_eq!(locked["report"]["link"], Value::Null);
        assert_eq!(locked["alerts"], json!([]));
        let open = c.handle(uid.clone(), Request::Status { token: Some(t.clone()) }).unwrap();
        assert_eq!(open["report"]["link"], link);
        assert_eq!(open["alerts"][0]["at"], 1000);
        c.handle(uid.clone(), Request::ReportOff { token: t }).unwrap();
        assert!(Core::load(c.dir.clone()).unwrap().state.report.is_none());
    }

    #[test]
    fn closed_apps_are_listed_until_allowed() {
        let (mut c, k, uid) = core("outside");
        c.closed_outside("us.zoom.ZoomAutoUpdater", "ZoomAutoUpdater", "/Users/ana/Library/x.app", 1_000);
        c.closed_outside("us.zoom.zoomautoupdater", "ZoomAutoUpdater", "/Users/ana/Library/x.app", 30_000);
        c.closed_outside("org.sparkle-project.Sparkle.Autoupdate", "Autoupdate", "/Users/ana/Library/y.app", 40_000);
        assert_eq!(c.state.closed_outside.len(), 2, "one entry per app");
        assert_eq!(c.state.closed_outside[0].name, "Autoupdate", "newest first");
        assert_eq!(c.state.closed_outside[1].at, 1_000, "not saved again within a minute");
        let locked = c.handle(uid.clone(), Request::Status { token: None }).unwrap();
        assert_eq!(locked["closed_outside"], json!([]), "the child doesn't see the list");
        let t = c.handle(uid.clone(), Request::Unlock { code: key(&k) }).unwrap()["token"].as_str().unwrap().to_string();
        let mut cfg = c.state.config.clone();
        cfg.allowed_outside.push(sid::model::OutsideApp { id: "US.ZOOM.ZoomAutoUpdater".into(), name: "ZoomAutoUpdater".into() });
        c.handle(uid.clone(), Request::Save { token: t, config: cfg }).unwrap();
        assert!(c.state.config.allowed_outside("us.zoom.zoomautoupdater"));
        assert_eq!(c.state.closed_outside.len(), 1, "an allowed app leaves the list");
    }

    #[test]
    fn key_is_single_use_and_guessing_is_slowed_per_user() {
        let (mut c, k, uid) = core("guess");
        for _ in 0..FREE_TRIES {
            assert!(c.handle(uid.clone(), Request::Unlock { code: "nope".into() }).unwrap_err().contains("wrong"));
        }
        assert!(c.handle(uid.clone(), Request::Unlock { code: key(&k) }).unwrap_err().contains("Too many"));
        let good = key(&k);
        assert!(c.handle(other(&uid), Request::Unlock { code: good.clone() }).is_ok(), "parent is not locked out");
        assert!(c.handle(other(&uid), Request::Uninstall { code: good }).is_err(), "replay");
    }

    #[test]
    fn state_survives_restart_and_is_private() {
        let (mut c, _, _) = core("persist");
        c.add_usage("ana", "app", 90.0);
        c.save().unwrap();
        let again = Core::load(c.dir.clone()).unwrap();
        assert_eq!(again.used("ana", "app"), 90.0);
        #[cfg(unix)]
        {
            use std::os::unix::fs::PermissionsExt;
            let mode = std::fs::metadata(c.dir.join("state.json")).unwrap().permissions().mode();
            assert_eq!(mode & 0o777, 0o600);
        }
    }

    #[test]
    fn bad_rules_are_refused() {
        let mut c = Config::default();
        let r = AppRule { bundle_id: "com.apple.finder".into(), name: "Finder".into(), mode: Mode::Block, minutes: 60 };
        c.apps = vec![r.clone()];
        assert!(c.validate().is_err());
        c.apps = vec![AppRule { bundle_id: "a.b".into(), ..r }];
        assert!(c.validate().is_ok());
        c.shutdown.at = "25:00".into();
        assert!(c.validate().is_err());
    }
}
