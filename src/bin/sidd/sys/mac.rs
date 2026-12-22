//! macOS: processes, users, apps, the request socket and power.
use std::io::{BufRead, BufReader, Read, Write};
use std::os::fd::AsRawFd;
use std::os::unix::fs::PermissionsExt;
use std::os::unix::net::UnixListener;
use std::sync::atomic::{AtomicUsize, Ordering};

pub type Uid = u32;
pub const DEVICE: &str = "Mac";
pub const TIME_SERVER: &str = "time.apple.com";
pub const ALLOWED_PLACE: &str = "Only apps in the Applications folder can open.";
use super::{App, Proc, User};
use std::collections::{BTreeMap, HashMap, HashSet};
use std::ffi::{CStr, CString};
use std::os::unix::fs::MetadataExt;
use std::path::{Path, PathBuf};
use std::process::{Command, Stdio};
use std::sync::Mutex;
use std::time::{Duration, Instant};

unsafe extern "C" {
    /// The app macOS holds responsible for a helper process. This is how a game
    /// started by a launcher (Minecraft's java, for example) is tied to its app.
    fn responsibility_get_pid_responsible_for_pid(pid: libc::pid_t) -> libc::pid_t;
}

pub fn pid_path(pid: i32) -> Option<PathBuf> {
    let mut buf = vec![0u8; 4096];
    let n = unsafe { libc::proc_pidpath(pid, buf.as_mut_ptr().cast(), buf.len() as u32) };
    if n <= 0 {
        return None;
    }
    buf.truncate(n as usize);
    Some(PathBuf::from(String::from_utf8_lossy(&buf).into_owned()))
}

fn pid_info(pid: i32) -> Option<(u32, u64)> {
    unsafe {
        let mut i: libc::proc_bsdinfo = std::mem::zeroed();
        let size = std::mem::size_of::<libc::proc_bsdinfo>() as i32;
        let n = libc::proc_pidinfo(pid, libc::PROC_PIDTBSDINFO, 0, (&mut i as *mut libc::proc_bsdinfo).cast(), size);
        (n == size).then_some((i.pbi_uid, i.pbi_start_tvsec * 1_000_000 + i.pbi_start_tvusec))
    }
}

/// `/Applications/X.app/Contents/.../Helper.app/...` -> `/Applications/X.app`
pub fn outer_app(path: &Path) -> Option<PathBuf> {
    let mut out = PathBuf::new();
    for c in path.components() {
        out.push(c);
        if Path::new(c.as_os_str()).extension().is_some_and(|e| e.eq_ignore_ascii_case("app")) {
            return Some(out);
        }
    }
    None
}

pub fn read_app(path: &Path) -> Option<App> {
    let info = [path.join("Contents/Info.plist"), path.join("Info.plist")]
        .into_iter()
        .find_map(|p| plist::Value::from_file(p).ok())?;
    let d = info.as_dictionary()?;
    let s = |k: &str| d.get(k).and_then(|v| v.as_string()).filter(|s| !s.is_empty()).map(str::to_string);
    let file_name = path.file_stem()?.to_string_lossy().into_owned();
    Some(App { id: s("CFBundleIdentifier")?, name: file_name, path: path.to_path_buf() })
}

#[derive(Default)]
pub struct Scanner {
    bundles: HashMap<PathBuf, (Instant, Option<App>)>,
    /// Kept while a process lives, so a game stays tied to its launcher even
    /// after the launcher quits.
    procs: HashMap<(i32, u64, PathBuf), Vec<App>>,
}

impl Scanner {
    fn bundle(&mut self, exe: &Path) -> Option<App> {
        let app = outer_app(exe)?;
        if let Some((t, a)) = self.bundles.get(&app)
            && t.elapsed() < Duration::from_secs(30) {
                return a.clone();
            }
        let a = read_app(&app);
        self.bundles.insert(app, (Instant::now(), a.clone()));
        a
    }

    pub fn scan(&mut self, uids: &HashSet<u32>) -> Vec<Proc> {
        let mut pids = vec![0i32; 16384];
        let n = unsafe { libc::proc_listallpids(pids.as_mut_ptr().cast(), (pids.len() * 4) as i32) };
        pids.truncate(n.max(0) as usize);
        let mut live = HashMap::new();
        let mut out = vec![];
        for pid in pids {
            let Some((uid, start)) = pid_info(pid) else { continue };
            if !uids.contains(&uid) {
                continue;
            }
            let Some(path) = pid_path(pid) else { continue };
            let key = (pid, start, path);
            let apps = match self.procs.remove(&key) {
                Some(a) => a,
                None => {
                    let mut apps: Vec<App> = self.bundle(&key.2).into_iter().collect();
                    let r = unsafe { responsibility_get_pid_responsible_for_pid(pid) };
                    if r > 0 && r != pid
                        && let Some(a) = pid_path(r).and_then(|p| self.bundle(&p))
                            && !apps.contains(&a) {
                                apps.push(a);
                            }
                    apps
                }
            };
            live.insert(key, apps.clone());
            out.push(Proc { pid: pid as u32, uid, apps });
        }
        self.procs = live;
        out
    }
}

/// Seconds since the Mac started, sleep included. Cannot be set.
pub fn counter() -> f64 {
    let mut t = libc::timespec { tv_sec: 0, tv_nsec: 0 };
    unsafe { libc::clock_gettime(libc::CLOCK_MONOTONIC_RAW, &mut t) };
    t.tv_sec as f64 + t.tv_nsec as f64 / 1e9
}

/// The user at the screen, if any.
pub fn console_uid() -> Option<u32> {
    std::fs::metadata("/dev/console").ok().map(|m| m.uid()).filter(|u| *u >= 500)
}

/// A command that runs inside the given user's login session.
pub fn in_session(uid: u32, program: &str) -> Command {
    let mut c;
    if unsafe { libc::geteuid() } == 0 {
        c = Command::new("/bin/launchctl");
        c.args(["asuser", &uid.to_string(), "/usr/bin/sudo", "-u", &format!("#{uid}"), program]);
    } else {
        c = Command::new(program);
    }
    c.stdin(Stdio::null());
    c
}

/// Err: could not tell. Ok(None): nothing is in front.
pub fn front_pid(uid: &Uid) -> Result<Option<u32>, String> {
    let uid = *uid;
    let run = |args: &[&str]| -> Result<String, String> {
        let o = in_session(uid, "/usr/bin/lsappinfo").args(args).output().map_err(|e| e.to_string())?;
        if !o.status.success() {
            return Err(String::from_utf8_lossy(&o.stderr).trim().to_string());
        }
        Ok(String::from_utf8_lossy(&o.stdout).into_owned())
    };
    let asn = run(&["front"])?;
    let asn = asn.trim();
    if asn.is_empty() {
        return Err("lsappinfo gave no answer".into());
    }
    if !asn.starts_with("ASN:") {
        return Ok(None);
    }
    let info = run(&["info", "-only", "pid", asn])?;
    Ok(parse_pid(&info).map(|p| p as u32))
}

fn parse_pid(s: &str) -> Option<i32> {
    let rest = &s[s.find("pid")? + 3..];
    let rest = rest.trim_start_matches(|c: char| !c.is_ascii_digit());
    rest.chars().take_while(char::is_ascii_digit).collect::<String>().parse().ok()
}

static PW: Mutex<()> = Mutex::new(());

pub fn users() -> Vec<User> {
    let _g = PW.lock().unwrap_or_else(|e| e.into_inner());
    let s = |p: *const libc::c_char| {
        if p.is_null() { String::new() } else { unsafe { CStr::from_ptr(p) }.to_string_lossy().into_owned() }
    };
    let mut out: Vec<(User, u32)> = vec![];
    unsafe {
        libc::setpwent();
        loop {
            let p = libc::getpwent();
            if p.is_null() {
                break;
            }
            let p = &*p;
            let name = s(p.pw_name);
            let shell = s(p.pw_shell);
            if p.pw_uid < 500 || name.starts_with('_') || name == "nobody" || shell.ends_with("/false") {
                continue;
            }
            if out.iter().any(|(u, _)| u.uid == p.pw_uid) {
                continue;
            }
            let gecos = s(p.pw_gecos);
            let full = gecos.split(',').next().unwrap_or("").to_string();
            out.push((
                User {
                    full_name: if full.is_empty() { name.clone() } else { full },
                    name,
                    admin: false,
                    uid: p.pw_uid,
                    home: s(p.pw_dir).into(),
                },
                p.pw_gid,
            ));
        }
        libc::endpwent();
    }
    out.into_iter()
        .map(|(mut u, gid)| {
            u.admin = in_admin_group(&u.name, gid);
            u
        })
        .collect()
}

fn in_admin_group(name: &str, gid: u32) -> bool {
    let Ok(c) = CString::new(name) else { return false };
    let mut groups = vec![0i32; 512];
    let mut n = groups.len() as i32;
    unsafe { libc::getgrouplist(c.as_ptr(), gid as i32, groups.as_mut_ptr(), &mut n) };
    groups.iter().take(n.clamp(0, 512) as usize).any(|g| *g == 80)
}

/// Apps a parent can pick: installed ones, plus whatever the children have open.
pub fn installed(users: &[User], running: Vec<App>) -> Vec<App> {
    let homes: Vec<PathBuf> = users.iter().map(|u| u.home.clone()).collect();
    fn walk(dir: &Path, depth: u8, out: &mut BTreeMap<String, App>) {
        for e in std::fs::read_dir(dir).into_iter().flatten().flatten() {
            let p = e.path();
            if p.extension().is_some_and(|x| x == "app") {
                if let Some(a) = read_app(&p) {
                    out.entry(a.id.to_lowercase()).or_insert(a);
                }
            } else if depth > 0 && e.file_type().is_ok_and(|t| t.is_dir()) {
                walk(&p, depth - 1, out);
            }
        }
    }
    let mut out = BTreeMap::new();
    walk(Path::new("/Applications"), 2, &mut out);
    walk(Path::new("/System/Applications"), 1, &mut out);
    walk(Path::new("/System/Cryptexes/App/System/Applications"), 0, &mut out);
    for h in &homes {
        walk(&h.join("Applications"), 1, &mut out);
        walk(&h.join("Library/Application Support/Steam/steamapps/common"), 1, &mut out);
    }
    for a in running {
        if !a.path.starts_with("/System/Library") && !a.path.starts_with("/Library") {
            out.entry(a.id.to_lowercase()).or_insert(a);
        }
    }
    let mut v: Vec<App> = out.into_values().filter(|a| !sid::model::is_protected(&a.id)).collect();
    v.sort_by_key(|a| a.name.to_lowercase());
    v
}

pub fn allowed_place(p: &Path) -> bool {
    ["/Applications", "/System", "/Library", "/usr", "/opt"].iter().any(|d| p.starts_with(d))
}

/// Nothing on a Mac needs this: protected apps can't get a rule.
pub fn essential(_apps: &[App]) -> bool {
    false
}

pub fn end(pid: u32, force: bool) {
    unsafe { libc::kill(pid as i32, if force { libc::SIGKILL } else { libc::SIGTERM }) };
}

pub fn power_off() {
    let _ = Command::new("/sbin/shutdown").args(["-h", "now"]).stdin(Stdio::null()).spawn();
}

/// Shows SID's notice window to the user at the screen.
pub fn notice(uid: &Uid, app_exe: &str, args: &[&str]) {
    if let Ok(mut child) = in_session(*uid, app_exe).args(args).stdout(Stdio::null()).stderr(Stdio::null()).spawn() {
        std::thread::spawn(move || child.wait());
    }
}

pub fn is_admin_process() -> bool {
    unsafe { libc::geteuid() == 0 }
}

pub fn state_dir() -> PathBuf {
    sid::STATE_DIR.into()
}

pub fn app_exe() -> String {
    sid::APP_EXE.into()
}

pub fn timezone() -> String {
    std::fs::read_link("/etc/localtime")
        .ok()
        .and_then(|p| p.to_string_lossy().split("zoneinfo/").nth(1).map(str::to_string))
        .filter(|z| z.parse::<chrono_tz::Tz>().is_ok())
        .unwrap_or_else(|| "UTC".into())
}

/// Only root may read SID's folder.
pub fn prepare_dir(dir: &Path) -> Result<(), String> {
    std::fs::create_dir_all(dir).map_err(|e| e.to_string())?;
    std::fs::set_permissions(dir, PermissionsExt::from_mode(0o700)).map_err(|e| e.to_string())
}

pub fn write_private(path: &Path, bytes: &[u8]) -> std::io::Result<()> {
    use std::os::unix::fs::OpenOptionsExt;
    let mut f = std::fs::OpenOptions::new().write(true).create(true).truncate(true).mode(0o600).open(path)?;
    f.write_all(bytes)?;
    f.sync_all()
}

/// Stops (or restarts) the installed service around `reset-key`.
pub fn pause_service(pause: bool) {
    let service = format!("system/{}", sid::DAEMON_LABEL);
    let args: &[&str] = if pause { &["kill", "SIGSTOP", &service] } else { &["kickstart", "-k", &service] };
    let _ = Command::new("/bin/launchctl").args(args).status();
}

/// Answers requests on a socket anyone may use. Who is asking comes from the
/// kernel, never from the request.
pub fn listen(dev: Option<&Path>, handle: impl Fn(Uid, &str) -> String + Send + Sync + 'static, after: impl Fn() + Send + Sync + 'static) -> Result<(), String> {
    let socket = dev.map_or_else(|| PathBuf::from(sid::SOCKET), |d| d.join("sid.sock"));
    let _ = std::fs::remove_file(&socket);
    let listener = UnixListener::bind(&socket).map_err(|e| format!("socket: {e}"))?;
    std::fs::set_permissions(&socket, PermissionsExt::from_mode(0o666)).map_err(|e| e.to_string())?;
    let work = std::sync::Arc::new((handle, after));
    static OPEN: AtomicUsize = AtomicUsize::new(0);
    for stream in listener.incoming().flatten() {
        if OPEN.fetch_add(1, Ordering::SeqCst) >= 64 {
            OPEN.fetch_sub(1, Ordering::SeqCst);
            continue;
        }
        let work = work.clone();
        std::thread::spawn(move || {
            let _ = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| -> Option<()> {
                let _ = stream.set_read_timeout(Some(Duration::from_secs(3)));
                let _ = stream.set_write_timeout(Some(Duration::from_secs(3)));
                let (mut uid, mut gid) = (0, 0);
                if unsafe { libc::getpeereid(stream.as_raw_fd(), &mut uid, &mut gid) } != 0 {
                    return None;
                }
                let mut line = String::new();
                BufReader::new((&stream).take(256 * 1024)).read_line(&mut line).ok()?;
                let reply = (work.0)(uid, &line);
                writeln!(&stream, "{reply}").ok()?;
                (work.1)();
                Some(())
            }));
            OPEN.fetch_sub(1, Ordering::SeqCst);
        });
    }
    Ok(())
}

pub fn uninstall(dir: &Path) {
    // Stop the guard first, or it would put everything back.
    let keep = dir.join("keep");
    let _ = std::fs::write(keep.join("off"), b"");
    launchctl(&["bootout", &format!("system/{}", sid::GUARD_LABEL)]);
    for p in [sid::GUARD_PLIST, sid::GUARD_EXE, sid::DAEMON_PLIST, sid::DAEMON_EXE, sid::APP_PATH] {
        let _ = Command::new("/usr/bin/chflags").args(["-R", "noschg", p]).status();
        let _ = Command::new("/bin/rm").args(["-rf", p]).status();
    }
    let _ = std::fs::remove_dir_all(dir);
    let _ = std::fs::remove_file(sid::SOCKET);
    let _ = Command::new("/usr/sbin/pkgutil").args(["--forget", "com.sidcon.sid.pkg"]).status();
    // Last, because it ends this process too.
    let _ = Command::new("/bin/launchctl").args(["bootout", &format!("system/{}", sid::DAEMON_LABEL)]).status();
}

/// Windows only.
pub fn front_agent() {}

pub fn computer_name() -> String {
    Command::new("/usr/sbin/scutil")
        .args(["--get", "ComputerName"])
        .output()
        .ok()
        .map(|o| String::from_utf8_lossy(&o.stdout).trim().to_string())
        .filter(|n| !n.is_empty())
        .unwrap_or_else(|| "Mac".into())
}

/* ---- Self-repair ----
 * SID keeps a copy of its files in its own folder, which only root can open,
 * and runs a second service, the guard. Each puts back the other's files and
 * starts the other again if it's stopped. An administrator can still stop
 * both on purpose; what they did is noted and reported to the parent. */

fn launchctl(args: &[&str]) -> bool {
    Command::new("/bin/launchctl").args(args).stdout(Stdio::null()).stderr(Stdio::null()).status().is_ok_and(|s| s.success())
}

fn run(program: &str, args: &[&str]) {
    let _ = Command::new(program).args(args).stdout(Stdio::null()).stderr(Stdio::null()).status();
}

/// Copies `from` to `to`, owned by root and locked against deleting.
fn put(from: &Path, to: &str) -> bool {
    run("/usr/bin/chflags", &["-R", "noschg", to]);
    run("/bin/rm", &["-rf", to]);
    let ok = Command::new("/usr/bin/ditto").arg(from).arg(to).status().is_ok_and(|s| s.success());
    run("/usr/sbin/chown", &["-R", "root:wheel", to]);
    run("/usr/bin/chflags", &["-R", "schg", to]);
    ok
}

fn guard_plist() -> String {
    format!(
        r#"<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0">
<dict>
  <key>Label</key><string>{}</string>
  <key>ProgramArguments</key>
  <array><string>{}</string><string>--guard</string></array>
  <key>RunAtLoad</key><true/>
  <key>KeepAlive</key><dict><key>SuccessfulExit</key><false/></dict>
  <key>ThrottleInterval</key><integer>5</integer>
</dict>
</plist>
"#,
        sid::GUARD_LABEL,
        sid::GUARD_EXE
    )
}

/// What to keep a copy of: where it lives, the copy's name, and what to say if it goes missing.
const KEPT: [(&str, &str, &str); 5] = [
    (sid::DAEMON_EXE, "daemon", "SID's service was deleted"),
    (sid::DAEMON_PLIST, "daemon.plist", "SID's service was deleted"),
    (sid::APP_PATH, "SID.app", "The SID app was deleted"),
    (sid::GUARD_EXE, "daemon", "SID's guard was deleted"),
    (sid::GUARD_PLIST, "guard.plist", "SID's guard was deleted"),
];

/// At each start of the service: copy the installed files, then put a fresh guard in place.
pub fn keep_copy(dir: &Path) {
    let keep = dir.join("keep");
    if prepare_dir(&keep).is_err() {
        return;
    }
    let _ = std::fs::remove_file(keep.join("off"));
    for (live, name, _) in &KEPT[..3] {
        if Path::new(live).exists() {
            let to = keep.join(name);
            put(Path::new(live), &to.to_string_lossy());
        }
    }
    let plist = keep.join("guard.plist");
    run("/usr/bin/chflags", &["noschg", &plist.to_string_lossy()]);
    if write_private(&plist, guard_plist().as_bytes()).is_err() || !keep.join("daemon").exists() {
        return;
    }
    let _ = std::fs::set_permissions(&plist, PermissionsExt::from_mode(0o644));
    // Replace the guard only when it's a different version, so a restart never cuts it off mid-repair.
    let same = |a: &Path, b: &str| std::fs::read(a).ok().is_some_and(|x| std::fs::read(b).ok().is_some_and(|y| x == y));
    if same(&keep.join("daemon"), sid::GUARD_EXE) && same(&plist, sid::GUARD_PLIST) {
        return;
    }
    launchctl(&["bootout", &format!("system/{}", sid::GUARD_LABEL)]);
    put(&keep.join("daemon"), sid::GUARD_EXE);
    put(&plist, sid::GUARD_PLIST);
    launchctl(&["enable", &format!("system/{}", sid::GUARD_LABEL)]);
    launchctl(&["bootstrap", "system", sid::GUARD_PLIST]);
}

fn disabled(label: &str) -> bool {
    let out = Command::new("/bin/launchctl").args(["print-disabled", "system"]).output();
    let text = out.map(|o| String::from_utf8_lossy(&o.stdout).into_owned()).unwrap_or_default();
    text.lines().any(|l| l.contains(&format!("\"{label}\"")) && (l.contains("=> disabled") || l.contains("=> true")))
}

/// Puts back missing files and starts the other service if it's stopped.
/// `me` is the service asking. Each thing found is passed to `note` at once.
pub fn repair(dir: &Path, me: &str, note: &mut dyn FnMut(String)) {
    let keep = dir.join("keep");
    if !keep.join("daemon").exists() || keep.join("off").exists() {
        return;
    }
    let mut said = vec![];
    let mut found = |what: String| {
        if !said.contains(&what) {
            said.push(what.clone());
            note(what);
        }
    };
    for (live, name, what) in KEPT {
        let copy = keep.join(name);
        if !Path::new(live).exists() && copy.exists() && put(&copy, live) {
            found(format!("{what}. SID put it back."));
        }
    }
    for (label, plist, who) in [(sid::DAEMON_LABEL, sid::DAEMON_PLIST, "SID's service"), (sid::GUARD_LABEL, sid::GUARD_PLIST, "SID's guard")] {
        if disabled(label) {
            launchctl(&["enable", &format!("system/{label}")]);
            found(format!("{who} was turned off. SID turned it back on."));
        }
        if label != me && !launchctl(&["print", &format!("system/{label}")]) {
            launchctl(&["bootstrap", "system", plist]);
            found(format!("{who} was stopped. SID started it again."));
        }
    }
}

/// The guard: checks on the service every few seconds, and leaves notes for it.
pub fn guard() {
    let dir = PathBuf::from(sid::STATE_DIR);
    loop {
        if !dir.join("keep").join("daemon").exists() || dir.join("keep").join("off").exists() {
            // SID was removed with the key. Exiting cleanly keeps the guard stopped.
            std::process::exit(0);
        }
        repair(&dir, sid::GUARD_LABEL, &mut |what| {
            use std::os::unix::fs::OpenOptionsExt;
            if let Ok(mut f) = std::fs::OpenOptions::new().create(true).append(true).mode(0o600).open(dir.join("guard-events")) {
                let at = (super::wall() * 1000.0) as i64;
                let _ = writeln!(f, "{at}\t{what}");
                let _ = f.sync_all();
            }
        });
        std::thread::sleep(Duration::from_secs(5));
    }
}

/// The guard's notes since last time.
pub fn take_guard_events(dir: &Path) -> Vec<(i64, String)> {
    let file = dir.join("guard-events");
    let Ok(text) = std::fs::read_to_string(&file) else { return vec![] };
    let _ = std::fs::remove_file(&file);
    text.lines()
        .filter_map(|l| l.split_once('\t'))
        .filter_map(|(at, what)| Some((at.parse().ok()?, what.to_string())))
        .collect()
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn helpers_belong_to_the_outer_app() {
        let p = Path::new("/Applications/A.app/Contents/Frameworks/H.app/Contents/MacOS/H");
        assert_eq!(outer_app(p), Some("/Applications/A.app".into()));
        assert_eq!(outer_app(Path::new("/usr/bin/java")), None);
    }

    #[test]
    fn reads_lsappinfo_pid() {
        assert_eq!(parse_pid("\"pid\"=3415\n"), Some(3415));
        assert_eq!(parse_pid("  pid = 77 !cgs"), Some(77));
        assert_eq!(parse_pid(""), None);
    }
}
