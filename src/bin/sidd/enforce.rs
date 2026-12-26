//! The loop that counts time, closes apps and shuts the Mac down.
use crate::core::Core;
use crate::sys::{self, Proc, Scanner};
use sid::model::Mode;
use sid::rules::{self, Downtime};
use std::collections::{HashMap, HashSet};
use std::sync::{Arc, Mutex};
use std::time::{Duration, Instant};

const TICK: Duration = Duration::from_secs(2);
/// Time given when the Mac is started during downtime, so a parent can log in
/// and skip the shutdown.
const GRACE: Duration = Duration::from_secs(180);

struct Loop {
    core: Arc<Mutex<Core>>,
    dev: bool,
    app_exe: String,
    scanner: Scanner,
    /// Asked to quit once already; the next look is a force quit.
    asked: HashMap<u32, Instant>,
    noticed: HashMap<String, Instant>,
    down: Down,
    last_front_error: Option<Instant>,
}

#[derive(Default)]
struct Down {
    warned: Option<i64>,
    deadline: Option<Instant>,
    fired: Option<Instant>,
}

pub fn run(core: Arc<Mutex<Core>>, dev: bool, app_exe: String) {
    let mut l = Loop {
        core,
        dev,
        app_exe,
        scanner: Scanner::default(),
        asked: HashMap::new(),
        noticed: HashMap::new(),
        down: Down::default(),
        last_front_error: None,
    };
    let mut last = Instant::now();
    let mut saved = Instant::now();
    loop {
        std::thread::sleep(TICK);
        // Capped, so waking from sleep never charges for time spent asleep.
        let secs = last.elapsed().as_secs_f64().min(10.0);
        last = Instant::now();
        lock(&l.core).tick_clock();
        l.apps(secs);
        l.shutdown();
        let mut c = lock(&l.core);
        if saved.elapsed() > Duration::from_secs(if c.dirty { 20 } else { 60 }) {
            saved = Instant::now();
            if let Err(e) = c.save() {
                eprintln!("sidd: {e}");
            }
        }
    }
}

/// Checks the time server: at start until it answers, soon after the Mac's
/// clock looks wrong, and hourly otherwise.
pub fn watch_time(core: Arc<Mutex<Core>>) {
    let mut asked: Option<Instant> = None;
    let mut answered = false;
    let mut wrong = false;
    loop {
        let now_wrong = lock(&core).clock_wrong();
        let wait = if answered && !now_wrong { 3600 } else { 60 };
        if now_wrong != wrong || asked.is_none_or(|t| t.elapsed() > Duration::from_secs(wait)) {
            wrong = now_wrong;
            asked = Some(Instant::now());
            if let Some((real, counter)) = sys::network_time() {
                answered = true;
                lock(&core).set_clock(real, counter);
            }
        }
        std::thread::sleep(Duration::from_secs(2));
    }
}

pub fn lock(c: &Mutex<Core>) -> std::sync::MutexGuard<'_, Core> {
    c.lock().unwrap_or_else(|e| e.into_inner())
}

impl Loop {
    fn apps(&mut self, secs: f64) {
        let cfg = {
            let c = lock(&self.core);
            if c.state.secret.is_none() {
                return;
            }
            c.state.config.clone()
        };
        if cfg.managed_users.is_empty() || (cfg.apps.is_empty() && !cfg.only_installed_apps) {
            return;
        }
        let names: HashMap<sys::Uid, String> =
            sys::users().into_iter().filter(|u| cfg.managed_users.contains(&u.name)).map(|u| (u.uid.clone(), u.name)).collect();
        let procs = self.scanner.scan(&names.keys().cloned().collect::<HashSet<_>>());
        let rule_of = |p: &Proc| p.apps.iter().find_map(|a| cfg.rule(&a.id));

        // Count time for the app in front.
        if let Some(uid) = sys::console_uid().filter(|u| names.contains_key(u)) {
            let limited: Vec<(&Proc, &str)> = procs
                .iter()
                .filter(|p| p.uid == uid)
                .filter_map(|p| rule_of(p).filter(|r| r.mode == Mode::Limit).map(|r| (p, r.bundle_id.as_str())))
                .collect();
            if !limited.is_empty() {
                let using: HashSet<&str> = match sys::front_pid(&uid) {
                    Ok(front) => limited.iter().filter(|(p, _)| Some(p.pid) == front).map(|(_, id)| *id).collect(),
                    Err(e) => {
                        // Better to count an open app than to give free time.
                        if self.last_front_error.is_none_or(|t| t.elapsed() > Duration::from_secs(600)) {
                            eprintln!("sidd: can't see the front app, counting open apps instead: {e}");
                            self.last_front_error = Some(Instant::now());
                        }
                        limited.iter().map(|(_, id)| *id).collect()
                    }
                };
                let mut warn = vec![];
                {
                    let mut c = lock(&self.core);
                    for id in using {
                        let Some(rule) = cfg.rule(id) else { continue };
                        let extra = c.extra(id);
                        let before = rules::remaining(rule, c.used(&names[&uid], id), extra);
                        c.add_usage(&names[&uid], id, secs);
                        let after = rules::remaining(rule, c.used(&names[&uid], id), extra);
                        for m in [5u32, 1] {
                            let edge = m as f64 * 60.0;
                            if before > edge && after <= edge {
                                warn.push((rule.name.clone(), m));
                            }
                        }
                    }
                }
                for (name, m) in warn {
                    let unit = if m == 1 { "minute" } else { "minutes" };
                    self.notice(&uid, "warn", &format!("{m} {unit} left"), &format!("Save your work in {name}. It closes when time is up."));
                }
            }
        }

        // Close what is not allowed.
        let mut close: Vec<(u32, sys::Uid, &str, String, &str)> = vec![];
        {
            let mut c = lock(&self.core);
            for p in &procs {
                if sys::essential(&p.apps) {
                    continue;
                }
                if let Some(r) = rule_of(p) {
                    if rules::remaining(r, c.used(&names[&p.uid], &r.bundle_id), c.extra(&r.bundle_id)) <= 0.0 {
                        let (k, t, b) = match r.mode {
                            Mode::Block => ("block", format!("{} is blocked", r.name), "You need your parent's approval to use this app."),
                            Mode::Limit => (
                                "time",
                                format!("Time's up for {}", r.name),
                                "You need your parent's approval to keep using it today.",
                            ),
                        };
                        close.push((p.pid, p.uid.clone(), k, t, b));
                    }
                } else if cfg.only_installed_apps
                    && let Some(a) = p.apps.first().filter(|a| !sys::allowed_place(&a.path) && !cfg.allowed_outside(&a.id)) {
                        c.closed_outside(&a.id, &a.name, &a.path.to_string_lossy(), (sys::wall() * 1000.0) as i64);
                        let t = format!("{} isn't allowed", a.name);
                        close.push((p.pid, p.uid.clone(), "block", t, sys::ALLOWED_PLACE));
                    }
            }
        }
        let live: HashSet<u32> = close.iter().map(|c| c.0).collect();
        self.asked.retain(|pid, _| live.contains(pid));
        for (pid, uid, kind, title, body) in close {
            let force = match self.asked.get(&pid) {
                None => false,
                Some(t) if t.elapsed() > Duration::from_secs(3) => true,
                Some(_) => continue,
            };
            self.asked.entry(pid).or_insert_with(Instant::now);
            sys::end(pid, force);
            self.notice(&uid, kind, &title, body);
        }
    }

    fn shutdown(&mut self) {
        let (state, now) = {
            let c = lock(&self.core);
            if c.state.secret.is_none() {
                return;
            }
            (c.downtime(), c.now())
        };
        match state {
            Downtime::None => self.down = Down::default(),
            Downtime::Next(start) => {
                let left = (start - now).num_seconds();
                self.down.deadline = None;
                self.down.fired = None;
                // The smallest warning that applies now.
                match [1i64, 5, 10].into_iter().find(|m| left <= m * 60) {
                    Some(m) if self.down.warned.is_none_or(|w| m < w) => {
                        self.down.warned = Some(m);
                        let mins = (left + 59) / 60;
                        let unit = if mins == 1 { "minute" } else { "minutes" };
                        self.notice_all(&format!("Shutting down in {mins} {unit}"), "Save your work now.");
                    }
                    None => self.down.warned = None,
                    _ => {}
                }
            }
            Downtime::Inside { .. } => {
                if self.down.deadline.is_none() {
                    let warned = self.down.warned == Some(1);
                    self.down.deadline = Some(Instant::now() + if warned { Duration::ZERO } else { GRACE });
                    if !warned {
                        self.notice_all("Shutting down in 3 minutes", &format!("It's past shutdown time on this {}.", sys::DEVICE));
                    }
                }
                let due = self.down.deadline.is_some_and(|d| Instant::now() >= d);
                // Try again if something kept the Mac on.
                if due && self.down.fired.is_none_or(|t| t.elapsed() > Duration::from_secs(60)) {
                    self.down.fired = Some(Instant::now());
                    if let Err(e) = lock(&self.core).save() {
                        eprintln!("sidd: {e}");
                    }
                    eprintln!("sidd: shutting down");
                    if !self.dev {
                        sys::power_off();
                    }
                }
            }
        }
    }

    fn notice_all(&mut self, title: &str, body: &str) {
        if let Some(uid) = sys::console_uid() {
            self.notice(&uid, "warn", title, body);
        }
    }

    fn notice(&mut self, uid: &sys::Uid, kind: &str, title: &str, body: &str) {
        let key = format!("{uid:?}{title}");
        self.noticed.retain(|_, t| t.elapsed() < Duration::from_secs(20));
        if self.noticed.contains_key(&key) {
            return;
        }
        self.noticed.insert(key, Instant::now());
        eprintln!("sidd: notice: {title}");
        sys::notice(uid, &self.app_exe, &["--notice", title, body, kind]);
    }
}

