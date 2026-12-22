//! Watches over SID itself: notes when it wasn't running, puts back what was
//! removed, and tells the parent's computer through the relay.
use crate::core::Core;
use crate::enforce::lock;
use crate::{relay, sys};
use serde_json::{json, Value};
use sid::remote::Link;
use std::path::Path;
use std::sync::{Arc, Mutex};
use std::time::{Duration, Instant};

/// How often the status goes to the relay when nothing changes.
const QUIET_REPORT: Duration = Duration::from_secs(10 * 60);
/// A gap shorter than this is SID restarting, not someone stopping it.
const GAP: f64 = 180.0;

fn ms(secs: f64) -> i64 {
    (secs * 1000.0) as i64
}

pub fn run(core: Arc<Mutex<Core>>, dev: bool) {
    let dir = lock(&core).dir.clone();
    let alive = dir.join("alive");
    if let Some((at, minutes)) = gap(&alive, sys::wall(), sys::counter()) {
        lock(&core).alert(ms(at), &format!("SID wasn't running for {}", span(minutes)));
    }
    if !dev {
        sys::keep_copy(&dir);
    }
    let mut last: Option<(Value, Instant)> = None;
    let mut tick = 0u64;
    loop {
        let _ = sys::write_private(&alive, format!("{}", sys::wall()).as_bytes());
        if !dev {
            let now = ms(sys::wall());
            let events = sys::repair(&dir, sid::DAEMON_LABEL);
            let from_guard = sys::take_guard_events(&dir);
            let mut c = lock(&core);
            for what in events {
                c.alert(now, &what);
            }
            for (at, what) in from_guard {
                c.alert(at, &what);
            }
        }
        if tick.is_multiple_of(6) {
            report(&core, &mut last, false);
        }
        tick += 1;
        std::thread::sleep(Duration::from_secs(10));
    }
}

/// When SID last noted it was alive during this start of the computer, and for
/// how many minutes it wasn't running since. None if the gap is a restart or a
/// new start of the computer.
pub fn gap(alive: &Path, wall: f64, counter: f64) -> Option<(f64, f64)> {
    let last: f64 = std::fs::read_to_string(alive).ok()?.trim().parse().ok()?;
    let booted = wall - counter;
    (last > booted + 30.0 && wall - last > GAP).then(|| (last, (wall - last) / 60.0))
}

fn span(minutes: f64) -> String {
    let m = minutes.round() as i64;
    match m {
        ..=1 => "a minute".into(),
        2..=59 => format!("{m} minutes"),
        _ if m < 120 => "an hour".into(),
        _ => format!("{} hours", m / 60),
    }
}

/// Sends this computer's status to the relay, when it changed or now and then.
/// `last` is the status sent last, without its time.
pub fn report(core: &Mutex<Core>, last: &mut Option<(Value, Instant)>, removed: bool) {
    let (link, mut status) = {
        let c = lock(core);
        let Some(link) = c.state.report.as_deref().and_then(|l| Link::parse(l).ok()) else {
            *last = None;
            return;
        };
        let alerts: Vec<_> = c.state.alerts.iter().rev().take(10).rev().cloned().collect();
        (link, json!({
            "v": 1,
            "platform": if cfg!(windows) { "windows" } else { "mac" },
            "device": sys::computer_name(),
            "version": env!("CARGO_PKG_VERSION"),
            "alerts": alerts,
            "removed": removed,
        }))
    };
    if !removed && last.as_ref().is_some_and(|(v, at)| *v == status && at.elapsed() < QUIET_REPORT) {
        return;
    }
    let same = status.clone();
    status["at"] = json!(ms(sys::wall()));
    let sealed = link.seal("status", status.to_string().as_bytes());
    let r = relay::send(json!({ "url": link.url("status"), "sealed": sealed }));
    let mut c = lock(core);
    match r {
        Ok(_) => {
            c.report_sent = Some(ms(sys::wall()));
            c.report_problem = None;
            *last = Some((same, Instant::now()));
        }
        Err(e) => c.report_problem = Some(e),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn a_gap_counts_only_within_one_start() {
        let dir = std::env::temp_dir().join(format!("sid-gap-{}", std::process::id()));
        std::fs::create_dir_all(&dir).unwrap();
        let alive = dir.join("alive");
        assert_eq!(gap(&alive, 10_000.0, 5_000.0), None, "first start");
        std::fs::write(&alive, "9000").unwrap();
        // Started at 5000; alive at 9000; now 10000: stopped for 1000 s.
        let (at, minutes) = gap(&alive, 10_000.0, 5_000.0).unwrap();
        assert_eq!(at, 9000.0);
        assert!((minutes - 1000.0 / 60.0).abs() < 1e-9);
        assert_eq!(span(minutes), "17 minutes");
        // A quick restart is not a gap.
        assert_eq!(gap(&alive, 9_100.0, 4_100.0), None);
        // The computer was turned off and on again: not SID's doing.
        assert_eq!(gap(&alive, 10_000.0, 500.0), None);
    }
}
