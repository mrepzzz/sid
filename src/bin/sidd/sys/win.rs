//! Windows: processes, users, apps, the request pipe, power and the service.
//!
//! The service runs as SYSTEM in session 0, which can't see the screen. To
//! learn which app is in front it starts a small helper, `sidd --front`, as
//! SYSTEM inside the child's session: the child can neither stop nor fake it.
use super::{App, Proc, User};
use sid::portable::{belongs_to_parent, file_name, parse_lnk, quote_arg, shortcut_program};
use std::collections::{BTreeMap, HashMap, HashSet};
use std::ffi::c_void;
use std::fs::File;
use std::io::{BufRead, BufReader, Write};
use std::os::windows::io::FromRawHandle;
use std::os::windows::process::CommandExt;
use std::path::{Path, PathBuf};
use std::process::Command;
use std::ptr::{null, null_mut};
use std::sync::atomic::{AtomicUsize, Ordering};
use std::sync::{Arc, Mutex, OnceLock};
use std::time::{Duration, Instant};
use windows_sys::core::{BOOL, PWSTR};
use windows_sys::Win32::Foundation::*;
use windows_sys::Win32::NetworkManagement::NetManagement::*;
use windows_sys::Win32::Security::Authorization::*;
use windows_sys::Win32::Security::*;
use windows_sys::Win32::Storage::FileSystem::*;
use windows_sys::Win32::Storage::Packaging::Appx::GetPackageFamilyName;
use windows_sys::Win32::System::Console::{STD_ERROR_HANDLE, SetStdHandle};
use windows_sys::Win32::System::Diagnostics::ToolHelp::*;
use windows_sys::Win32::System::Environment::*;
use windows_sys::Win32::System::Pipes::*;
use windows_sys::Win32::System::Registry::*;
use windows_sys::Win32::System::RemoteDesktop::*;
use windows_sys::Win32::System::Services::*;
use windows_sys::Win32::System::SystemInformation::GetTickCount64;
use windows_sys::Win32::System::Threading::*;
use windows_sys::Win32::UI::WindowsAndMessaging::*;

/// A user's security identifier, such as `S-1-5-21-…-1001`.
pub type Uid = String;
pub const DEVICE: &str = "PC";
pub const TIME_SERVER: &str = "time.windows.com";
pub const ALLOWED_PLACE: &str = "Only apps installed in Program Files can open.";
const NO_WINDOW: u32 = 0x0800_0000;
const SERVICE: &str = "SID";

fn w(s: &str) -> Vec<u16> {
    s.encode_utf16().chain([0]).collect()
}

fn from_w(p: *const u16) -> String {
    if p.is_null() {
        return String::new();
    }
    let mut n = 0;
    unsafe {
        while *p.add(n) != 0 {
            n += 1;
        }
        String::from_utf16_lossy(std::slice::from_raw_parts(p, n))
    }
}

/// Closes a handle when dropped.
struct H(HANDLE);
impl Drop for H {
    fn drop(&mut self) {
        if !self.0.is_null() && self.0 != INVALID_HANDLE_VALUE {
            unsafe { CloseHandle(self.0) };
        }
    }
}
unsafe impl Send for H {}

fn sid_string(sid: PSID) -> Option<String> {
    let mut s: PWSTR = null_mut();
    unsafe {
        if ConvertSidToStringSidW(sid, &mut s) == 0 {
            return None;
        }
        let out = from_w(s);
        LocalFree(s as _);
        Some(out)
    }
}

fn token_user(token: HANDLE) -> Option<Uid> {
    let mut buf = vec![0u8; 256];
    let mut n = 0;
    unsafe {
        if GetTokenInformation(token, TokenUser, buf.as_mut_ptr().cast(), buf.len() as u32, &mut n) == 0 {
            return None;
        }
        sid_string((*(buf.as_ptr() as *const TOKEN_USER)).User.Sid)
    }
}

fn process_user(p: HANDLE) -> Option<Uid> {
    let mut t = null_mut();
    if unsafe { OpenProcessToken(p, TOKEN_QUERY, &mut t) } == 0 {
        return None;
    }
    let t = H(t);
    token_user(t.0)
}

fn process_path(p: HANDLE) -> Option<String> {
    let mut buf = vec![0u16; 1024];
    let mut n = buf.len() as u32;
    (unsafe { QueryFullProcessImageNameW(p, 0, buf.as_mut_ptr(), &mut n) } != 0).then(|| String::from_utf16_lossy(&buf[..n as usize]))
}

fn process_start(p: HANDLE) -> u64 {
    let z = FILETIME { dwLowDateTime: 0, dwHighDateTime: 0 };
    let (mut c, mut e, mut k, mut u) = (z, z, z, z);
    unsafe { GetProcessTimes(p, &mut c, &mut e, &mut k, &mut u) };
    (c.dwHighDateTime as u64) << 32 | c.dwLowDateTime as u64
}

fn package_family(p: HANDLE) -> Option<String> {
    let mut buf = vec![0u16; 256];
    let mut n = buf.len() as u32;
    (unsafe { GetPackageFamilyName(p, &mut n, buf.as_mut_ptr()) } == 0).then(|| from_w(buf.as_ptr()))
}

/// OriginalFilename and FileDescription from an exe's version information.
fn version_strings(path: &str) -> (Option<String>, Option<String>) {
    let wp = w(path);
    unsafe {
        let size = GetFileVersionInfoSizeW(wp.as_ptr(), null_mut());
        if size == 0 {
            return (None, None);
        }
        let mut data = vec![0u8; size as usize];
        if GetFileVersionInfoW(wp.as_ptr(), 0, size, data.as_mut_ptr().cast()) == 0 {
            return (None, None);
        }
        let mut tr: *mut c_void = null_mut();
        let mut n = 0;
        let lang = if VerQueryValueW(data.as_ptr().cast(), w(r"\VarFileInfo\Translation").as_ptr(), &mut tr, &mut n) != 0 && n >= 4 {
            let t = tr as *const u16;
            format!("{:04x}{:04x}", *t, *t.add(1))
        } else {
            "040904b0".into()
        };
        let get = |key: &str| -> Option<String> {
            let mut v: *mut c_void = null_mut();
            let mut n = 0;
            let q = w(&format!(r"\StringFileInfo\{lang}\{key}"));
            (VerQueryValueW(data.as_ptr().cast(), q.as_ptr(), &mut v, &mut n) != 0 && n > 1)
                .then(|| from_w(v as *const u16).trim().to_string())
                .filter(|s| !s.is_empty())
        };
        (get("OriginalFilename"), get("FileDescription"))
    }
}

fn stem(path: &str) -> String {
    let f = path.rsplit(['\\', '/']).next().unwrap_or(path);
    f.rsplit_once('.').map_or(f, |(a, _)| a).to_string()
}

struct Info {
    uid: Option<Uid>,
    path: String,
    apps: Vec<App>,
}

#[derive(Default)]
pub struct Scanner {
    procs: HashMap<(u32, u64), Arc<Info>>,
    versions: HashMap<String, (Option<String>, Option<String>)>,
}

impl Scanner {
    /// A program's own names: its package, its file name, and the file name it
    /// was built with, so a renamed copy is still recognised.
    fn own_apps(&mut self, p: HANDLE, path: &str) -> Vec<App> {
        let (original, description) = self.versions.entry(path.to_lowercase()).or_insert_with(|| version_strings(path)).clone();
        let name = description.unwrap_or_else(|| stem(path));
        let mut ids = vec![];
        if let Some(f) = package_family(p) {
            ids.push(format!("pkg:{}", f.to_lowercase()));
        }
        ids.push(format!("exe:{}", file_name(path)));
        if let Some(o) = original.map(|o| format!("exe:{}", file_name(&o)))
            && o.ends_with(".exe") && !ids.contains(&o) {
                ids.push(o);
            }
        ids.into_iter().map(|id| App { id, name: name.clone(), path: path.into() }).collect()
    }

    pub fn scan(&mut self, uids: &HashSet<Uid>) -> Vec<Proc> {
        let mut entries = vec![];
        unsafe {
            let snap = H(CreateToolhelp32Snapshot(TH32CS_SNAPPROCESS, 0));
            if snap.0 == INVALID_HANDLE_VALUE {
                return vec![];
            }
            let mut e: PROCESSENTRY32W = std::mem::zeroed();
            e.dwSize = std::mem::size_of::<PROCESSENTRY32W>() as u32;
            let mut ok = Process32FirstW(snap.0, &mut e);
            while ok != 0 {
                entries.push((e.th32ProcessID, e.th32ParentProcessID));
                ok = Process32NextW(snap.0, &mut e);
            }
        }
        let mut live: HashMap<(u32, u64), Arc<Info>> = HashMap::new();
        let mut by_pid: HashMap<u32, ((u32, u64), u32)> = HashMap::new();
        for (pid, parent) in entries {
            if pid <= 4 {
                continue;
            }
            let p = H(unsafe { OpenProcess(PROCESS_QUERY_LIMITED_INFORMATION, 0, pid) });
            if p.0.is_null() {
                continue;
            }
            let key = (pid, process_start(p.0));
            by_pid.insert(pid, (key, parent));
            if let Some(i) = self.procs.get(&key) {
                live.insert(key, i.clone());
                continue;
            }
            let Some(path) = process_path(p.0) else { continue };
            let apps = self.own_apps(p.0, &path);
            live.insert(key, Arc::new(Info { uid: process_user(p.0), path, apps }));
        }
        // A new process also takes the apps of the launcher that started it.
        for (pid, (key, parent)) in &by_pid {
            if self.procs.contains_key(key) {
                continue;
            }
            let Some((pkey, _)) = by_pid.get(parent).filter(|(k, _)| k.1 <= key.1 && k.0 != *pid) else { continue };
            let (Some(child), Some(up)) = (live.get(key), live.get(pkey)) else { continue };
            if essential(&up.apps) || !belongs_to_parent(&child.path, &up.path) {
                continue;
            }
            let mut apps = child.apps.clone();
            apps.extend(up.apps.iter().filter(|a| !child.apps.contains(a)).cloned());
            let info = Info { uid: child.uid.clone(), path: child.path.clone(), apps };
            live.insert(*key, Arc::new(info));
        }
        let out = live
            .iter()
            .filter_map(|(k, i)| Some(Proc { pid: k.0, uid: i.uid.clone().filter(|u| uids.contains(u))?, apps: i.apps.clone() }))
            .collect();
        self.procs = live;
        out
    }
}

fn windows_dir() -> String {
    std::env::var("SystemRoot").unwrap_or_else(|_| r"C:\Windows".into()).to_lowercase() + "\\"
}

/// The parts of Windows that keep it running, and SID. They're never closed.
/// Other Windows programs, such as Command Prompt or Task Manager, can be
/// blocked. A game renamed to explorer.exe is not in the Windows folder.
pub fn essential(apps: &[App]) -> bool {
    let Some(a) = apps.first() else { return false };
    let path = a.path.to_string_lossy().to_lowercase();
    let mine = std::env::current_exe().ok().and_then(|p| p.parent().map(|d| d.to_string_lossy().to_lowercase() + "\\"));
    if mine.is_some_and(|d| path.starts_with(&d)) {
        return true;
    }
    let in_windows = path.starts_with(&windows_dir()) && !path.starts_with(&(windows_dir() + "temp\\"));
    in_windows && (sid::model::is_protected(&a.id) || CORE_PROCESSES.contains(&file_name(&path).as_str()))
}

/// Run in every signed-in session; closing one would break the desktop.
const CORE_PROCESSES: &[&str] = &[
    "sihost.exe", "ctfmon.exe", "taskhostw.exe", "runtimebroker.exe", "dllhost.exe", "conhost.exe", "svchost.exe",
    "fontdrvhost.exe", "dwm.exe", "smartscreen.exe", "backgroundtaskhost.exe", "userinit.exe", "securityhealthsystray.exe",
    "widgets.exe", "phoneexperiencehost.exe", "crossdeviceresume.exe", "useroobebroker.exe", "searchprotocolhost.exe",
];

pub fn allowed_place(p: &Path) -> bool {
    let p = p.to_string_lossy().to_lowercase();
    let dirs = ["ProgramFiles", "ProgramFiles(x86)", "ProgramW6432"].iter().filter_map(|v| std::env::var(v).ok());
    dirs.map(|d| d.to_lowercase() + "\\").any(|d| p.starts_with(&d)) || (p.starts_with(&windows_dir()) && !p.starts_with(&(windows_dir() + "temp\\")))
}

fn sessions() -> Vec<u32> {
    let mut info: *mut WTS_SESSION_INFOW = null_mut();
    let mut n = 0;
    let mut out = vec![];
    unsafe {
        if WTSEnumerateSessionsW(null_mut(), 0, 1, &mut info, &mut n) != 0 {
            for i in 0..n as usize {
                let s = &*info.add(i);
                if s.SessionId != 0 && (s.State == WTSActive || s.State == WTSDisconnected) {
                    out.push(s.SessionId);
                }
            }
            WTSFreeMemory(info.cast());
        }
    }
    out
}

fn session_user(session: u32) -> Option<Uid> {
    let mut t = null_mut();
    if unsafe { WTSQueryUserToken(session, &mut t) } == 0 {
        return None;
    }
    let t = H(t);
    token_user(t.0)
}

fn console_session() -> Option<u32> {
    let s = unsafe { WTSGetActiveConsoleSessionId() };
    (s != u32::MAX && s != 0).then_some(s)
}

pub fn console_uid() -> Option<Uid> {
    session_user(console_session()?)
}

struct Child {
    process: H,
    stdin: Option<File>,
    stdout: Option<File>,
}

static SPAWN: Mutex<()> = Mutex::new(());

/// Starts a program on a user's desktop, either as that user or as SYSTEM.
fn spawn(session: u32, as_system: bool, cmd: &str, pipes: bool) -> Result<Child, String> {
    let _only_one = SPAWN.lock().unwrap_or_else(|e| e.into_inner());
    let err = |what: &str| format!("{what}: {}", std::io::Error::last_os_error());
    unsafe {
        let mut token = null_mut();
        if as_system {
            let mut mine = null_mut();
            if OpenProcessToken(GetCurrentProcess(), TOKEN_ALL_ACCESS, &mut mine) == 0 {
                return Err(err("token"));
            }
            let mine = H(mine);
            if DuplicateTokenEx(mine.0, 0x0200_0000, null(), SecurityIdentification, TokenPrimary, &mut token) == 0 {
                return Err(err("token copy"));
            }
            let t = H(token);
            if SetTokenInformation(t.0, TokenSessionId, (&session as *const u32).cast(), 4) == 0 {
                return Err(err("session"));
            }
            std::mem::forget(t);
        } else if WTSQueryUserToken(session, &mut token) == 0 {
            return Err(err("user token"));
        }
        let token = H(token);
        let mut env = null_mut();
        let have_env = CreateEnvironmentBlock(&mut env, token.0, 0) != 0;
        let sa = SECURITY_ATTRIBUTES { nLength: std::mem::size_of::<SECURITY_ATTRIBUTES>() as u32, lpSecurityDescriptor: null_mut(), bInheritHandle: 1 };
        let (mut in_r, mut in_w, mut out_r, mut out_w) = (null_mut(), null_mut(), null_mut(), null_mut());
        let mut si: STARTUPINFOW = std::mem::zeroed();
        si.cb = std::mem::size_of::<STARTUPINFOW>() as u32;
        let mut desktop = w(r"winsta0\default");
        si.lpDesktop = desktop.as_mut_ptr();
        if pipes {
            if CreatePipe(&mut in_r, &mut in_w, &sa, 0) == 0 || CreatePipe(&mut out_r, &mut out_w, &sa, 0) == 0 {
                return Err(err("pipe"));
            }
            SetHandleInformation(in_w, HANDLE_FLAG_INHERIT, 0);
            SetHandleInformation(out_r, HANDLE_FLAG_INHERIT, 0);
            si.dwFlags = STARTF_USESTDHANDLES;
            si.hStdInput = in_r;
            si.hStdOutput = out_w;
            si.hStdError = null_mut();
        }
        let mut line = w(cmd);
        let mut pi: PROCESS_INFORMATION = std::mem::zeroed();
        let ok = CreateProcessAsUserW(
            token.0,
            null(),
            line.as_mut_ptr(),
            null(),
            null(),
            pipes as i32,
            CREATE_UNICODE_ENVIRONMENT | NO_WINDOW,
            if have_env { env } else { null_mut() },
            null(),
            &si,
            &mut pi,
        );
        let failed = err("start");
        if have_env {
            DestroyEnvironmentBlock(env);
        }
        if pipes {
            CloseHandle(in_r);
            CloseHandle(out_w);
        }
        if ok == 0 {
            if pipes {
                CloseHandle(in_w);
                CloseHandle(out_r);
            }
            return Err(failed);
        }
        CloseHandle(pi.hThread);
        Ok(Child {
            process: H(pi.hProcess),
            stdin: pipes.then(|| File::from_raw_handle(in_w as _)),
            stdout: pipes.then(|| File::from_raw_handle(out_r as _)),
        })
    }
}

fn running(p: &H) -> bool {
    unsafe { WaitForSingleObject(p.0, 0) == WAIT_TIMEOUT }
}

fn command_line(exe: &str, args: &[&str]) -> String {
    std::iter::once(exe).chain(args.iter().copied()).map(quote_arg).collect::<Vec<_>>().join(" ")
}

struct Agent {
    session: u32,
    child: Child,
    stdin: File,
    front: Arc<Mutex<(Instant, Option<u32>)>>,
}

static AGENTS: Mutex<Vec<Agent>> = Mutex::new(vec![]);

pub fn front_pid(uid: &Uid) -> Result<Option<u32>, String> {
    let session = console_session().ok_or("no one at the screen")?;
    if session_user(session).as_ref() != Some(uid) {
        return Ok(None);
    }
    let mut agents = AGENTS.lock().unwrap_or_else(|e| e.into_inner());
    agents.retain(|a| running(&a.child.process));
    if !agents.iter().any(|a| a.session == session) {
        let me = std::env::current_exe().map_err(|e| e.to_string())?;
        let mut child = spawn(session, true, &command_line(&me.to_string_lossy(), &["--front"]), true)?;
        let front = Arc::new(Mutex::new((Instant::now() - Duration::from_secs(60), None)));
        let (out, stdin) = (child.stdout.take().ok_or("no output")?, child.stdin.take().ok_or("no input")?);
        let f = front.clone();
        std::thread::spawn(move || {
            for line in BufReader::new(out).lines() {
                let Ok(line) = line else { break };
                *f.lock().unwrap_or_else(|e| e.into_inner()) = (Instant::now(), line.trim().parse().ok().filter(|p| *p != 0));
            }
        });
        agents.push(Agent { session, child, stdin, front });
    }
    let a = agents.iter().find(|a| a.session == session).ok_or("helper missing")?;
    let (at, pid) = *a.front.lock().unwrap_or_else(|e| e.into_inner());
    if at.elapsed() > Duration::from_secs(5) {
        return Err("the front-app helper isn't answering".into());
    }
    Ok(pid)
}

/// `sidd --front`: reports the app in front every second, and asks an app's
/// windows to close when the service says so.
pub fn computer_name() -> String {
    std::env::var("COMPUTERNAME").unwrap_or_else(|_| "PC".into())
}

/// Windows brings the service back by itself; there's no copy to keep yet.
pub fn keep_copy(_dir: &Path) {}

pub fn repair(_dir: &Path, _me: &str, _note: &mut dyn FnMut(String)) {}

pub fn take_guard_events(_dir: &Path) -> Vec<(i64, String)> {
    vec![]
}

pub fn front_agent() {
    std::thread::spawn(|| {
        for line in std::io::stdin().lock().lines() {
            let Ok(line) = line else { break };
            if let Some(pid) = line.strip_prefix("close ").and_then(|p| p.trim().parse::<u32>().ok()) {
                unsafe { EnumWindows(Some(close_window), pid as LPARAM) };
            }
        }
        std::process::exit(0); // the service went away
    });
    let mut out = std::io::stdout().lock();
    loop {
        if writeln!(out, "{}", foreground_pid()).and_then(|_| out.flush()).is_err() {
            return;
        }
        std::thread::sleep(Duration::from_secs(1));
    }
}

fn window_pid(h: HWND) -> u32 {
    let mut pid = 0;
    unsafe { GetWindowThreadProcessId(h, &mut pid) };
    pid
}

fn foreground_pid() -> u32 {
    unsafe {
        let h = GetForegroundWindow();
        if h.is_null() {
            return 0;
        }
        let mut pid = window_pid(h);
        // Store apps draw inside ApplicationFrameHost; the app is a child window.
        let mut class = [0u16; 64];
        let n = GetClassNameW(h, class.as_mut_ptr(), 64);
        if String::from_utf16_lossy(&class[..n.max(0) as usize]) == "ApplicationFrameWindow" {
            let mut found = (pid, pid);
            EnumChildWindows(h, Some(inner_app), (&mut found as *mut (u32, u32)) as LPARAM);
            pid = found.1;
        }
        pid
    }
}

unsafe extern "system" fn inner_app(h: HWND, data: LPARAM) -> BOOL {
    let found = unsafe { &mut *(data as *mut (u32, u32)) };
    let pid = window_pid(h);
    if pid != found.0 {
        found.1 = pid;
        return 0;
    }
    1
}

unsafe extern "system" fn close_window(h: HWND, pid: LPARAM) -> BOOL {
    unsafe {
        if window_pid(h) == pid as u32 && IsWindowVisible(h) != 0 {
            PostMessageW(h, WM_CLOSE, 0, 0);
        }
    }
    1
}

/// Asks first, through the helper, so apps can close properly; then forces.
pub fn end(pid: u32, force: bool) {
    if !force {
        for a in AGENTS.lock().unwrap_or_else(|e| e.into_inner()).iter_mut() {
            let _ = writeln!(a.stdin, "close {pid}");
        }
        return;
    }
    unsafe {
        let p = H(OpenProcess(PROCESS_TERMINATE, 0, pid));
        if !p.0.is_null() {
            TerminateProcess(p.0, 1);
        }
    }
}

pub fn notice(uid: &Uid, app_exe: &str, args: &[&str]) {
    for s in sessions() {
        if session_user(s).as_ref() == Some(uid)
            && let Err(e) = spawn(s, false, &command_line(app_exe, args), false) {
                eprintln!("sidd: notice: {e}");
            }
    }
}

pub fn power_off() {
    let _ = Command::new("shutdown.exe").args(["/s", "/f", "/t", "0"]).creation_flags(NO_WINDOW).spawn();
}

fn registry(key: &str, value: &str) -> Option<String> {
    let mut buf = vec![0u16; 1024];
    let mut n = (buf.len() * 2) as u32;
    let r = unsafe { RegGetValueW(HKEY_LOCAL_MACHINE, w(key).as_ptr(), w(value).as_ptr(), RRF_RT_REG_SZ | RRF_RT_REG_EXPAND_SZ, null_mut(), buf.as_mut_ptr().cast(), &mut n) };
    (r == 0).then(|| from_w(buf.as_ptr()))
}

fn account_sid(name: &str) -> Option<Uid> {
    let mut sid = vec![0u8; 256];
    let mut sn = sid.len() as u32;
    let mut dom = vec![0u16; 256];
    let mut dn = dom.len() as u32;
    let mut kind = 0;
    unsafe {
        (LookupAccountNameW(null(), w(name).as_ptr(), sid.as_mut_ptr().cast(), &mut sn, dom.as_mut_ptr(), &mut dn, &mut kind) != 0)
            .then(|| sid_string(sid.as_mut_ptr().cast()))
            .flatten()
    }
}

/// Local accounts. Work or school accounts aren't listed.
pub fn users() -> Vec<User> {
    let mut out = vec![];
    unsafe {
        let mut buf: *mut u8 = null_mut();
        let (mut read, mut total, mut resume) = (0, 0, 0);
        if NetUserEnum(null(), 3, FILTER_NORMAL_ACCOUNT, &mut buf, u32::MAX, &mut read, &mut total, &mut resume) != 0 {
            return out;
        }
        for i in 0..read as usize {
            let u = &*(buf as *const USER_INFO_3).add(i);
            if u.usri3_flags & UF_ACCOUNTDISABLE != 0 {
                continue;
            }
            let name = from_w(u.usri3_name);
            let Some(uid) = account_sid(&name) else { continue };
            let full = from_w(u.usri3_full_name);
            let home = registry(&format!(r"SOFTWARE\Microsoft\Windows NT\CurrentVersion\ProfileList\{uid}"), "ProfileImagePath").unwrap_or_default();
            out.push(User { full_name: if full.is_empty() { name.clone() } else { full }, name, admin: u.usri3_priv == USER_PRIV_ADMIN, uid, home: home.into() });
        }
        NetApiBufferFree(buf.cast());
    }
    out
}

/// Apps a parent can pick: Start menu and desktop shortcuts, Store apps, and
/// what the children have open.
pub fn installed(users: &[User], running: Vec<App>) -> Vec<App> {
    fn walk(dir: &Path, depth: u8, out: &mut BTreeMap<String, App>) {
        for e in std::fs::read_dir(dir).into_iter().flatten().flatten() {
            let p = e.path();
            if e.file_type().is_ok_and(|t| t.is_dir()) {
                if depth > 0 {
                    walk(&p, depth - 1, out);
                }
                continue;
            }
            if !p.extension().is_some_and(|x| x.eq_ignore_ascii_case("lnk")) {
                continue;
            }
            let name = p.file_stem().map(|s| s.to_string_lossy().into_owned()).unwrap_or_default();
            let Some((target, args)) = std::fs::read(&p).ok().and_then(|b| parse_lnk(&b)) else { continue };
            let Some(program) = shortcut_program(&target, &args) else { continue };
            if name.to_lowercase().contains("uninstall") || program.starts_with("unins") {
                continue;
            }
            out.entry(format!("exe:{program}")).or_insert(App { id: format!("exe:{program}"), name, path: target.into() });
        }
    }
    let mut out = BTreeMap::new();
    let data = std::env::var("ProgramData").unwrap_or_else(|_| r"C:\ProgramData".into());
    walk(&Path::new(&data).join(r"Microsoft\Windows\Start Menu\Programs"), 3, &mut out);
    walk(Path::new(r"C:\Users\Public\Desktop"), 0, &mut out);
    for u in users {
        walk(&u.home.join(r"AppData\Roaming\Microsoft\Windows\Start Menu\Programs"), 3, &mut out);
        walk(&u.home.join("Desktop"), 0, &mut out);
    }
    let wanted: HashSet<&Uid> = users.iter().map(|u| &u.uid).collect();
    for s in sessions().into_iter().filter(|s| session_user(*s).is_some_and(|u| wanted.contains(&u) || is_admin_uid(&u))) {
        for a in store_apps(s) {
            out.entry(a.id.clone()).or_insert(a);
        }
    }
    for a in running {
        if !essential(std::slice::from_ref(&a)) {
            out.entry(a.id.clone()).or_insert(a);
        }
    }
    let mut v: Vec<App> = out.into_values().filter(|a| !sid::model::is_protected(&a.id)).collect();
    v.sort_by_key(|a| a.name.to_lowercase());
    v
}

fn is_admin_uid(uid: &Uid) -> bool {
    users().iter().any(|u| &u.uid == uid && u.admin)
}

/// Store apps installed for whoever is in this session.
fn store_apps(session: u32) -> Vec<App> {
    let script = "Get-StartApps | Where-Object AppID -like '*!*' | Select-Object Name,AppID | ConvertTo-Json -Compress";
    let cmd = command_line(r"C:\Windows\System32\WindowsPowerShell\v1.0\powershell.exe", &["-NoProfile", "-NonInteractive", "-Command", script]);
    let Ok(mut child) = spawn(session, false, &cmd, true) else { return vec![] };
    let Some(mut out) = child.stdout.take() else { return vec![] };
    let process = child.process;
    // Never wait long for it.
    std::thread::spawn(move || {
        std::thread::sleep(Duration::from_secs(10));
        if running(&process) {
            unsafe { TerminateProcess(process.0, 1) };
        }
    });
    let mut text = String::new();
    let _ = std::io::Read::read_to_string(&mut out, &mut text);
    let v: serde_json::Value = serde_json::from_str(text.trim()).unwrap_or_default();
    let list = if v.is_array() { v.as_array().cloned().unwrap_or_default() } else { vec![v] };
    list.iter()
        .filter_map(|a| {
            let family = a["AppID"].as_str()?.split('!').next()?.to_lowercase();
            Some(App { id: format!("pkg:{family}"), name: a["Name"].as_str()?.to_string(), path: PathBuf::new() })
        })
        .collect()
}

pub fn is_admin_process() -> bool {
    // SYSTEM, or an elevated administrator.
    unsafe {
        let mut t = null_mut();
        if OpenProcessToken(GetCurrentProcess(), TOKEN_QUERY, &mut t) == 0 {
            return false;
        }
        let t = H(t);
        let mut e = TOKEN_ELEVATION { TokenIsElevated: 0 };
        let mut n = 0;
        GetTokenInformation(t.0, TokenElevation, (&mut e as *mut TOKEN_ELEVATION).cast(), 4, &mut n) != 0 && e.TokenIsElevated != 0
    }
}

pub fn state_dir() -> PathBuf {
    PathBuf::from(std::env::var("ProgramData").unwrap_or_else(|_| r"C:\ProgramData".into())).join("SID")
}

fn install_dir() -> PathBuf {
    std::env::current_exe().ok().and_then(|p| p.parent().map(Path::to_path_buf)).unwrap_or_default()
}

pub fn app_exe() -> String {
    install_dir().join("SID.exe").to_string_lossy().into_owned()
}

pub fn counter() -> f64 {
    // Keeps counting during sleep and hibernation.
    unsafe { GetTickCount64() as f64 / 1000.0 }
}

pub fn timezone() -> String {
    iana_time_zone::get_timezone().ok().filter(|z| z.parse::<chrono_tz::Tz>().is_ok()).unwrap_or_else(|| "UTC".into())
}

/// Only SYSTEM and administrators may open SID's folder.
pub fn prepare_dir(dir: &Path) -> Result<(), String> {
    std::fs::create_dir_all(dir).map_err(|e| e.to_string())?;
    let d = dir.to_string_lossy();
    for args in [
        vec![&*d, "/setowner", "*S-1-5-32-544"],
        vec![&*d, "/inheritance:r", "/grant:r", "*S-1-5-18:(OI)(CI)F", "*S-1-5-32-544:(OI)(CI)F"],
    ] {
        let ok = Command::new("icacls.exe").args(args).creation_flags(NO_WINDOW).output().is_ok_and(|o| o.status.success());
        if !ok {
            return Err("couldn't protect SID's folder".into());
        }
    }
    Ok(())
}

pub fn write_private(path: &Path, bytes: &[u8]) -> std::io::Result<()> {
    let mut f = File::create(path)?;
    f.write_all(bytes)?;
    f.sync_all()
}

pub fn pause_service(pause: bool) {
    let _ = Command::new("sc.exe").args([if pause { "stop" } else { "start" }, SERVICE]).creation_flags(NO_WINDOW).output();
    if pause {
        std::thread::sleep(Duration::from_secs(3));
    }
}

/// Answers requests on a named pipe. Signed-in users may connect but not
/// create the pipe, so nobody can stand in for the service. Who is asking
/// comes from Windows, never from the request.
pub fn listen(dev: Option<&Path>, handle: impl Fn(Uid, &str) -> String + Send + Sync + 'static, after: impl Fn() + Send + Sync + 'static) -> Result<(), String> {
    let name = w(if dev.is_some() { r"\\.\pipe\sid-dev" } else { sid::SOCKET });
    let mut sd: PSECURITY_DESCRIPTOR = null_mut();
    let sddl = w("D:P(A;;GA;;;SY)(A;;GA;;;BA)(A;;0x12019b;;;AU)");
    if unsafe { ConvertStringSecurityDescriptorToSecurityDescriptorW(sddl.as_ptr(), 1, &mut sd, null_mut()) } == 0 {
        return Err("pipe security".into());
    }
    let sa = SECURITY_ATTRIBUTES { nLength: std::mem::size_of::<SECURITY_ATTRIBUTES>() as u32, lpSecurityDescriptor: sd, bInheritHandle: 0 };
    let work = Arc::new((handle, after));
    static OPEN: AtomicUsize = AtomicUsize::new(0);
    let mut first = true;
    loop {
        let flags = PIPE_ACCESS_DUPLEX | if first { FILE_FLAG_FIRST_PIPE_INSTANCE } else { 0 };
        let pipe = unsafe {
            CreateNamedPipeW(name.as_ptr(), flags, PIPE_TYPE_BYTE | PIPE_READMODE_BYTE | PIPE_WAIT | PIPE_REJECT_REMOTE_CLIENTS, PIPE_UNLIMITED_INSTANCES, 65536, 65536, 0, &sa)
        };
        if pipe == INVALID_HANDLE_VALUE {
            if first {
                return Err(format!("pipe: {}", std::io::Error::last_os_error()));
            }
            std::thread::sleep(Duration::from_millis(200));
            continue;
        }
        first = false;
        let pipe = H(pipe);
        let ok = unsafe { ConnectNamedPipe(pipe.0, null_mut()) } != 0 || unsafe { GetLastError() } == ERROR_PIPE_CONNECTED;
        if !ok || OPEN.fetch_add(1, Ordering::SeqCst) >= 64 {
            if ok {
                OPEN.fetch_sub(1, Ordering::SeqCst);
            }
            continue;
        }
        let work = work.clone();
        std::thread::spawn(move || {
            let _ = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| serve(&pipe, &work)));
            unsafe { DisconnectNamedPipe(pipe.0) };
            OPEN.fetch_sub(1, Ordering::SeqCst);
        });
    }
}

fn serve<A: Fn(Uid, &str) -> String, B: Fn()>(pipe: &H, work: &(A, B)) -> Option<()> {
    let deadline = Instant::now() + Duration::from_secs(3);
    let mut data = vec![];
    // Read without blocking, so a client that sends nothing can't hold a thread.
    while !data.contains(&b'\n') {
        let mut avail = 0;
        if unsafe { PeekNamedPipe(pipe.0, null_mut(), 0, null_mut(), &mut avail, null_mut()) } == 0 || Instant::now() > deadline || data.len() > 256 * 1024 {
            return None;
        }
        if avail == 0 {
            std::thread::sleep(Duration::from_millis(5));
            continue;
        }
        let mut buf = vec![0u8; avail.min(65536) as usize];
        let mut n = 0;
        if unsafe { ReadFile(pipe.0, buf.as_mut_ptr(), buf.len() as u32, &mut n, null_mut()) } == 0 {
            return None;
        }
        data.extend_from_slice(&buf[..n as usize]);
    }
    let uid = unsafe {
        if ImpersonateNamedPipeClient(pipe.0) == 0 {
            return None;
        }
        let mut t = null_mut();
        let got = OpenThreadToken(GetCurrentThread(), TOKEN_QUERY, 1, &mut t) != 0;
        RevertToSelf();
        if !got {
            return None;
        }
        let t = H(t);
        token_user(t.0)?
    };
    let line = String::from_utf8_lossy(&data);
    let reply = (work.0)(uid, line.lines().next().unwrap_or(""));
    let bytes = format!("{reply}\n").into_bytes();
    let mut at = 0;
    while at < bytes.len() {
        let mut n = 0;
        if unsafe { WriteFile(pipe.0, bytes[at..].as_ptr(), (bytes.len() - at) as u32, &mut n, null_mut()) } == 0 {
            return None;
        }
        at += n as usize;
    }
    // Wait for the client to read the reply before hanging up.
    let until = Instant::now() + Duration::from_secs(3);
    while Instant::now() < until && unsafe { PeekNamedPipe(pipe.0, null_mut(), 0, null_mut(), null_mut(), null_mut()) } != 0 {
        std::thread::sleep(Duration::from_millis(5));
    }
    (work.1)();
    Some(())
}

pub fn uninstall(dir: &Path) {
    let inst = install_dir();
    let data = std::env::var("ProgramData").unwrap_or_else(|_| r"C:\ProgramData".into());
    let script = format!(
        "@echo off\r\nping -n 3 127.0.0.1 >nul\r\ntaskkill /f /im SID.exe >nul 2>&1\r\nsc.exe delete {SERVICE} >nul\r\n\
         reg delete \"HKLM\\SYSTEM\\CurrentControlSet\\Control\\SafeBoot\\Minimal\\{SERVICE}\" /f >nul 2>&1\r\n\
         reg delete \"HKLM\\SYSTEM\\CurrentControlSet\\Control\\SafeBoot\\Network\\{SERVICE}\" /f >nul 2>&1\r\n\
         reg delete \"HKLM\\SOFTWARE\\Microsoft\\Windows\\CurrentVersion\\Uninstall\\{SERVICE}\" /f >nul 2>&1\r\n\
         del /f /q \"{data}\\Microsoft\\Windows\\Start Menu\\Programs\\SID.lnk\" >nul 2>&1\r\n\
         rmdir /s /q \"{}\"\r\nrmdir /s /q \"{}\"\r\n(goto) 2>nul & del \"%~f0\"\r\n",
        inst.display(),
        dir.display()
    );
    let file = std::env::temp_dir().join("sid-uninstall.cmd");
    if std::fs::write(&file, script).is_ok() {
        let _ = Command::new("cmd.exe").arg("/c").arg(&file).creation_flags(NO_WINDOW | 0x0000_0008).spawn();
    }
    service_stopped();
}

/// A service has nowhere to print, so messages go to `ProgramData\SID\sid.log`.
fn log_to_file() {
    use std::os::windows::io::IntoRawHandle;
    let dir = state_dir();
    if prepare_dir(&dir).is_err() {
        return;
    }
    let path = dir.join("sid.log");
    if std::fs::metadata(&path).is_ok_and(|m| m.len() > 1 << 20) {
        let _ = std::fs::rename(&path, dir.join("sid.old.log"));
    }
    if let Ok(f) = std::fs::OpenOptions::new().create(true).append(true).open(&path) {
        unsafe { SetStdHandle(STD_ERROR_HANDLE, f.into_raw_handle() as HANDLE) };
        eprintln!("sidd: started, version {}", env!("CARGO_PKG_VERSION"));
    }
}

static STATUS: OnceLock<usize> = OnceLock::new();
static BODY: OnceLock<fn()> = OnceLock::new();

fn set_status(state: SERVICE_STATUS_CURRENT_STATE) {
    let Some(h) = STATUS.get() else { return };
    let s = SERVICE_STATUS {
        dwServiceType: SERVICE_WIN32_OWN_PROCESS,
        dwCurrentState: state,
        dwControlsAccepted: if state == SERVICE_RUNNING { SERVICE_ACCEPT_STOP | SERVICE_ACCEPT_SHUTDOWN } else { 0 },
        dwWin32ExitCode: 0,
        dwServiceSpecificExitCode: 0,
        dwCheckPoint: 0,
        dwWaitHint: 0,
    };
    unsafe { SetServiceStatus(*h as SERVICE_STATUS_HANDLE, &s) };
}

/// Tells Windows the service ended on purpose, so it isn't restarted.
fn service_stopped() {
    set_status(SERVICE_STOPPED);
}

/// Runs `body` as the SID service. False when not started by Windows.
pub fn run_as_service(body: fn()) -> bool {
    let _ = BODY.set(body);
    let mut name = w(SERVICE);
    let table = [
        SERVICE_TABLE_ENTRYW { lpServiceName: name.as_mut_ptr(), lpServiceProc: Some(service_main) },
        SERVICE_TABLE_ENTRYW { lpServiceName: null_mut(), lpServiceProc: None },
    ];
    unsafe { StartServiceCtrlDispatcherW(table.as_ptr()) != 0 }
}

unsafe extern "system" fn service_main(_argc: u32, _argv: *mut PWSTR) {
    let h = unsafe { RegisterServiceCtrlHandlerExW(w(SERVICE).as_ptr(), Some(control), null()) };
    let _ = STATUS.set(h as usize);
    log_to_file();
    set_status(SERVICE_RUNNING);
    if let Some(body) = BODY.get() {
        body();
    }
    set_status(SERVICE_STOPPED);
}

unsafe extern "system" fn control(ctrl: u32, _: u32, _: *mut c_void, _: *mut c_void) -> u32 {
    match ctrl {
        SERVICE_CONTROL_STOP | SERVICE_CONTROL_SHUTDOWN => {
            if let Some(c) = crate::CORE.get() {
                let _ = crate::enforce::lock(c).save();
            }
            set_status(SERVICE_STOPPED);
            std::process::exit(0);
        }
        SERVICE_CONTROL_INTERROGATE => NO_ERROR,
        _ => ERROR_CALL_NOT_IMPLEMENTED,
    }
}
