//! SID's background service. Runs as root on a Mac and as a Windows service.
//!
//!   sidd                    run the service
//!   sidd reset-key          (administrator) forget the parent key; rules stay
//!   sidd --dev DIR APP_EXE  run as yourself for testing; never shuts down
// A user id is a number on a Mac and text on Windows, so it is cloned everywhere.
#![allow(clippy::clone_on_copy)]
mod core;
mod enforce;
mod relay;
mod sys;
mod watch;

use crate::core::Core;
use enforce::lock;
use serde_json::json;
use sid::model::Request;
use std::path::PathBuf;
use std::sync::atomic::Ordering;
use std::sync::{Arc, Mutex, OnceLock};
use std::time::Duration;

pub static CORE: OnceLock<Arc<Mutex<Core>>> = OnceLock::new();

fn main() {
    let args: Vec<String> = std::env::args().skip(1).collect();
    if args.first().is_some_and(|a| a == "--front") {
        return sys::front_agent();
    }
    #[cfg(target_os = "macos")]
    if args.first().is_some_and(|a| a == "--guard") {
        if !sys::is_admin_process() {
            return report(Err("run this as an administrator".into()));
        }
        return sys::guard();
    }
    #[cfg(windows)]
    if args.is_empty() && sys::run_as_service(|| report(start(vec![]))) {
        return;
    }
    report(start(args));
}

fn report(r: Result<(), String>) {
    if let Err(e) = r {
        eprintln!("sidd: {e}");
        std::process::exit(1);
    }
}

fn start(args: Vec<String>) -> Result<(), String> {
    let dev = args.first().is_some_and(|a| a == "--dev");
    if !dev && !sys::is_admin_process() {
        return Err("run this as an administrator".into());
    }
    let (dir, app_exe) = if dev {
        let dir = PathBuf::from(args.get(1).ok_or("--dev needs a folder")?);
        (dir, args.get(2).ok_or("--dev needs the app's path")?.clone())
    } else {
        (sys::state_dir(), sys::app_exe())
    };
    sys::prepare_dir(&dir)?;
    let reset = args.first().is_some_and(|a| a == "reset-key");
    if reset {
        // Pause the running service so it can't write the old key back.
        sys::pause_service(true);
    }
    if dev {
        let shift = std::fs::read_to_string(dir.join("shift")).ok().and_then(|s| s.trim().parse().ok());
        sys::TEST_SHIFT.store(shift.unwrap_or(0), Ordering::Relaxed);
    }
    let mut core = Core::load(dir.clone())?;

    if reset {
        core.state.secret = None;
        core.state.last_step = 0;
        core.save()?;
        sys::pause_service(false);
        println!("Key removed. Open SID with your administrator account to pair your phone again.");
        return Ok(());
    }

    let core = CORE.get_or_init(|| Arc::new(Mutex::new(core))).clone();
    let c = core.clone();
    std::thread::spawn(move || enforce::watch_time(c));
    let c = core.clone();
    std::thread::spawn(move || watch::run(c, dev));
    if dev {
        // Tests write seconds into DIR/shift to pretend the clock was changed.
        let file = dir.join("shift");
        std::thread::spawn(move || loop {
            let shift = std::fs::read_to_string(&file).ok().and_then(|s| s.trim().parse().ok()).unwrap_or(0);
            sys::TEST_SHIFT.store(shift, Ordering::Relaxed);
            std::thread::sleep(Duration::from_millis(300));
        });
    }
    let c = core.clone();
    std::thread::spawn(move || {
        // If the loop ever dies, exit so the system brings the whole service back.
        let _ = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| enforce::run(c, dev, app_exe)));
        std::process::exit(1);
    });

    let (c1, c2) = (core.clone(), core);
    sys::listen(
        dev.then_some(dir.as_path()),
        move |uid, line| {
            let reply = match serde_json::from_str::<Request>(line) {
                Err(e) => Err(format!("Bad request: {e}")),
                Ok(req) => {
                    enum After { Nothing, Apps, Phones, Send }
                    let after = match req {
                        Request::Apps { .. } => After::Apps,
                        Request::Phones { .. } => After::Phones,
                        Request::PhoneSend { .. } => After::Send,
                        _ => After::Nothing,
                    };
                    let r = lock(&c1).handle(uid, req);
                    match (after, r) {
                        (After::Apps, Ok(_)) => Ok(list_apps(&c1)),
                        (After::Phones, Ok(list)) => Ok(relay::phones(list)),
                        (After::Send, Ok(plan)) => relay::send(plan),
                        (_, r) => r,
                    }
                }
            };
            match reply {
                Ok(v) => json!({ "ok": true, "data": v }),
                Err(e) => json!({ "ok": false, "error": e }),
            }
            .to_string()
        },
        move || {
            let (gone, dir) = {
                let c = lock(&c2);
                (c.uninstall, c.dir.clone())
            };
            if gone {
                eprintln!("sidd: uninstalling");
                // Tell the parent's computer it was removed with the key, not stopped.
                watch::report(&c2, &mut None, true);
                if !dev {
                    sys::uninstall(&dir);
                }
                std::process::exit(0);
            }
        },
    )
}

fn list_apps(core: &Mutex<Core>) -> serde_json::Value {
    let managed = lock(core).state.config.managed_users.clone();
    let users: Vec<_> = sys::users().into_iter().filter(|u| managed.contains(&u.name)).collect();
    let uids = users.iter().map(|u| u.uid.clone()).collect();
    let running = sys::Scanner::default().scan(&uids).into_iter().flat_map(|p| p.apps.into_iter().take(1)).collect();
    let apps = sys::installed(&users, running);
    json!(apps.iter().map(|a| json!({"bundle_id": a.id, "name": a.name})).collect::<Vec<_>>())
}
