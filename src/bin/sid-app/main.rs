//! The SID window. It holds no secrets and enforces nothing; it only asks the
//! service, which checks the parent key on every change.
#![cfg_attr(windows, windows_subsystem = "windows")]
use serde_json::{json, Value};
use std::io::{BufRead, BufReader, Write};
use std::time::{Duration, Instant};
use tao::dpi::{LogicalPosition, LogicalSize};
use tao::event::{Event, WindowEvent};
use tao::event_loop::{ControlFlow, EventLoopBuilder};
use tao::window::WindowBuilder;
use wry::{WebContext, WebViewBuilder};

const PAGE: &str = include_str!("index.html");
#[cfg(target_os = "macos")]
const TITLE: &str = "SID — Parental Control for Mac";
#[cfg(windows)]
const TITLE: &str = "SID — Parental Control for Windows";
const NOTICE_TITLE: &str = "SID notice";

struct Reply(String);

fn setup_script() -> String {
    format!(
        "window.__version={};window.__os={};window.__tagline={}",
        json!(env!("CARGO_PKG_VERSION")),
        json!(std::env::consts::OS),
        json!(TITLE.split("— ").nth(1).unwrap_or(""))
    )
}

#[cfg(unix)]
fn ask(req: &Value) -> Result<Value, String> {
    use std::os::unix::net::UnixStream;
    // Only for trying SID without installing it; the real service ignores this.
    let path = std::env::var("SID_SOCKET").unwrap_or_else(|_| sid::SOCKET.into());
    let s = UnixStream::connect(path).map_err(|e| e.to_string())?;
    let _ = s.set_read_timeout(Some(Duration::from_secs(20)));
    talk(&s, req)
}

#[cfg(windows)]
fn ask(req: &Value) -> Result<Value, String> {
    use std::os::windows::fs::OpenOptionsExt;
    let mut tries = 0;
    let pipe = loop {
        // Read and write, but not "create another pipe". Identification only,
        // so the service can see who is asking but can't act as them.
        match std::fs::OpenOptions::new().access_mode(0x0012_019b).security_qos_flags(0x0001_0000).open(sid::SOCKET) {
            Ok(p) => break p,
            // Busy, or between two connections.
            Err(e) if matches!(e.raw_os_error(), Some(231 | 2)) && tries < 40 => {
                tries += 1;
                std::thread::sleep(Duration::from_millis(50));
            }
            Err(e) => return Err(e.to_string()),
        }
    };
    talk(&pipe, req)
}

fn talk<S>(s: S, req: &Value) -> Result<Value, String>
where
    S: std::io::Read + Write,
{
    let mut s = s;
    writeln!(s, "{req}").map_err(|e| e.to_string())?;
    let mut line = String::new();
    BufReader::new(s).read_line(&mut line).map_err(|e| e.to_string())?;
    serde_json::from_str(&line).map_err(|e| e.to_string())
}

/// WebView2 can't keep its data next to the app in Program Files.
fn web_context() -> WebContext {
    #[cfg(windows)]
    {
        let base = std::env::var("LOCALAPPDATA").map(std::path::PathBuf::from).unwrap_or_else(|_| std::env::temp_dir());
        WebContext::new(Some(base.join("SID").join("WebView")))
    }
    #[cfg(not(windows))]
    WebContext::new(None)
}

fn main() -> wry::Result<()> {
    let args: Vec<String> = std::env::args().skip(1).collect();
    if let [flag, title, body, kind] = args.as_slice()
        && flag == "--notice" {
            return notice(title, body, kind);
        }
    #[cfg(windows)]
    if win::bring_back(TITLE) {
        return Ok(());
    }

    let events = EventLoopBuilder::<Reply>::with_user_event().build();
    #[cfg(target_os = "macos")]
    let _menu = mac_menu();
    let builder = WindowBuilder::new()
        .with_title(TITLE)
        .with_inner_size(LogicalSize::new(900.0, 620.0))
        .with_min_inner_size(LogicalSize::new(480.0, 440.0));
    #[cfg(windows)]
    let builder = {
        use tao::platform::windows::IconExtWindows;
        builder.with_window_icon(tao::window::Icon::from_resource(1, None).ok())
    };
    let window = builder.build(&events).expect("window");
    let proxy = events.create_proxy();
    let mut context = web_context();
    let view = WebViewBuilder::new_with_web_context(&mut context)
        .with_initialization_script(setup_script())
        .with_html(PAGE)
        .with_navigation_handler(|url| url == "about:blank" || url.starts_with("data:"))
        .with_ipc_handler(move |msg| {
            let proxy = proxy.clone();
            std::thread::spawn(move || {
                let Ok(m) = serde_json::from_str::<Value>(msg.body()) else { return };
                let reply = ask(&m["req"]).unwrap_or_else(|e| json!({ "ok": false, "error": e }));
                let _ = proxy.send_event(Reply(format!("__reply({},{reply})", m["id"])));
            });
        })
        .build(&window)?;

    events.run(move |event, _, flow| {
        *flow = ControlFlow::Wait;
        match event {
            Event::UserEvent(Reply(js)) => {
                let _ = view.evaluate_script(&js);
            }
            Event::WindowEvent { event: WindowEvent::CloseRequested, window_id, .. } if window_id == window.id() => {
                *flow = ControlFlow::Exit;
            }
            _ => {}
        }
    });
}

#[cfg(target_os = "macos")]
fn mac_menu() -> muda::Menu {
    use muda::{Menu, PredefinedMenuItem, Submenu};
    let menu = Menu::new();
    let app = Submenu::new("SID", true);
    let edit = Submenu::new("Edit", true);
    let window_menu = Submenu::new("Window", true);
    let _ = app.append_items(&[&PredefinedMenuItem::hide(None), &PredefinedMenuItem::separator(), &PredefinedMenuItem::quit(None)]);
    let _ = edit.append_items(&[&PredefinedMenuItem::cut(None), &PredefinedMenuItem::copy(None), &PredefinedMenuItem::paste(None), &PredefinedMenuItem::select_all(None)]);
    let _ = window_menu.append_items(&[&PredefinedMenuItem::minimize(None), &PredefinedMenuItem::close_window(None)]);
    let _ = menu.append_items(&[&app, &edit, &window_menu]);
    menu.init_for_nsapp();
    menu
}

/// A small window that goes away by itself: a plain pill for warnings, or the
/// Sid character in the middle of the screen when an app has been closed.
fn notice(title: &str, body: &str, kind: &str) -> wry::Result<()> {
    let buddy = kind != "warn";
    #[allow(unused_mut)]
    let mut events = EventLoopBuilder::<Reply>::with_user_event().build();
    #[cfg(target_os = "macos")]
    {
        use tao::platform::macos::{ActivationPolicy, EventLoopExtMacOS};
        events.set_activation_policy(ActivationPolicy::Accessory);
    }
    let (w, h) = if buddy { (460.0, 440.0) } else { (500.0, 120.0) };
    let mut builder = WindowBuilder::new()
        .with_title(NOTICE_TITLE)
        .with_inner_size(LogicalSize::new(w, h))
        .with_decorations(false)
        .with_transparent(true)
        .with_resizable(false)
        .with_focused(false)
        .with_visible_on_all_workspaces(true)
        .with_always_on_top(true);
    #[cfg(target_os = "macos")]
    {
        use tao::platform::macos::WindowBuilderExtMacOS;
        builder = builder.with_has_shadow(false);
    }
    #[cfg(windows)]
    {
        use tao::platform::windows::WindowBuilderExtWindows;
        builder = builder.with_skip_taskbar(true).with_undecorated_shadow(false);
    }
    if let Some(m) = events.primary_monitor() {
        let size = m.size().to_logical::<f64>(m.scale_factor());
        let y = if buddy { (size.height - h) / 2.0 } else { 40.0 };
        builder = builder.with_position(LogicalPosition::new((size.width - w) / 2.0, y));
    }
    let window = builder.build(&events).expect("window");
    let proxy = events.create_proxy();
    let mut context = web_context();
    let _view = WebViewBuilder::new_with_web_context(&mut context)
        .with_transparent(true)
        .with_accept_first_mouse(true)
        .with_initialization_script(format!("{};window.__notice={}", setup_script(), json!([title, body, kind])))
        .with_ipc_handler(move |msg| {
            if msg.body() == "open" {
                open_app();
            }
            let _ = proxy.send_event(Reply(String::new()));
        })
        .with_html(PAGE)
        .build(&window)?;
    let end = Instant::now() + Duration::from_secs(if buddy { 20 } else { 12 });
    events.run(move |event, _, flow| {
        let _ = &window;
        let done = matches!(event, Event::UserEvent(_)) || Instant::now() >= end;
        *flow = if done { ControlFlow::Exit } else { ControlFlow::WaitUntil(end) };
    });
}

/// Brings the SID window up so a parent can enter the key.
fn open_app() {
    let Ok(exe) = std::env::current_exe() else { return };
    #[cfg(windows)]
    win::allow_foreground();
    let bundle = exe.ancestors().find(|p| p.extension().is_some_and(|e| e == "app"));
    let _ = match bundle {
        Some(b) => std::process::Command::new("/usr/bin/open").arg(b).spawn(),
        None => std::process::Command::new(exe).spawn(),
    };
}

#[cfg(windows)]
mod win {
    use windows_sys::Win32::UI::Input::KeyboardAndMouse::SetFocus;
    use windows_sys::Win32::UI::WindowsAndMessaging::*;

    /// Shows the SID window that is already open instead of a second one.
    pub fn bring_back(title: &str) -> bool {
        let t: Vec<u16> = title.encode_utf16().chain([0]).collect();
        unsafe {
            let h = FindWindowW(std::ptr::null(), t.as_ptr());
            if h.is_null() {
                return false;
            }
            ShowWindow(h, SW_RESTORE);
            SetForegroundWindow(h);
            SetFocus(h);
        }
        true
    }

    pub fn allow_foreground() {
        unsafe { AllowSetForegroundWindow(u32::MAX) };
    }
}
