//! SID's own idea of the time, so changing the Mac's clock changes nothing.
//!
//! It advances with the hardware counter, which nobody can set and which keeps
//! running during sleep. The Mac's clock may only nudge it very slowly. A time
//! server, when reachable, has the final word.
use serde::{Deserialize, Serialize};

/// Seconds the Mac's clock may differ before it counts as changed.
pub const TOLERANCE: f64 = 120.0;
/// Fastest correction toward the Mac's clock: real drift is far below this.
const SLEW: f64 = 0.005;

#[derive(Clone, Copy, Debug, Default, PartialEq, Serialize, Deserialize)]
pub struct Saved {
    pub last_seen: f64,
    /// Mac's clock minus SID's clock.
    pub offset: f64,
}

#[derive(Clone, Copy, Debug)]
pub struct Clock {
    time: f64,
    counter: f64,
}

impl Clock {
    /// The counter restarts with the Mac, so work out the time from what was
    /// saved. Time never runs backwards, and a known wrong offset still applies.
    pub fn start(wall: f64, counter: f64, saved: Option<Saved>) -> Clock {
        let s = saved.unwrap_or(Saved { last_seen: wall, offset: 0.0 });
        let corrected = wall - s.offset;
        let time = if wall < s.last_seen - TOLERANCE {
            corrected.max(s.last_seen)
        } else if s.offset > TOLERANCE && corrected >= s.last_seen - TOLERANCE {
            corrected
        } else {
            wall
        };
        Clock { time, counter }
    }

    pub fn now(&self, counter: f64) -> f64 {
        self.time + (counter - self.counter).max(0.0)
    }

    pub fn tick(&mut self, wall: f64, counter: f64) {
        let passed = (counter - self.counter).max(0.0);
        self.time = self.now(counter);
        self.counter = counter;
        let off = wall - self.time;
        if off.abs() <= TOLERANCE {
            self.time += off.clamp(-passed * SLEW, passed * SLEW);
        }
    }

    pub fn set(&mut self, real: f64, counter: f64) {
        *self = Clock { time: real, counter };
    }

    pub fn save(&self, wall: f64, counter: f64) -> Saved {
        let now = self.now(counter);
        Saved { last_seen: now, offset: wall - now }
    }

    pub fn changed(&self, wall: f64, counter: f64) -> bool {
        (wall - self.now(counter)).abs() > TOLERANCE
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    const T: f64 = 1_800_000_000.0;
    const DAY: f64 = 86400.0;

    #[test]
    fn jumps_are_ignored_both_ways() {
        for jump in [DAY, -DAY, 3600.0, -600.0] {
            let mut c = Clock::start(T, 50.0, None);
            c.tick(T + 10.0 + jump, 60.0);
            assert_eq!(c.now(60.0), T + 10.0);
            assert!(c.changed(T + 10.0 + jump, 60.0));
            c.tick(T + 20.0, 70.0); // put right again
            assert!(!c.changed(T + 20.0, 70.0));
        }
    }

    #[test]
    fn small_steps_cannot_creep() {
        // Every 2 seconds the clock is moved another 100 seconds ahead.
        let mut c = Clock::start(T, 0.0, None);
        for i in 1..=1800 {
            let real = i as f64 * 2.0;
            c.tick(c.now(real) + 100.0, real);
        }
        assert!(c.now(3600.0) - (T + 3600.0) < 20.0, "an hour of trying gains seconds");
    }

    #[test]
    fn real_drift_is_followed_and_sleep_counts() {
        let mut c = Clock::start(T, 0.0, None);
        c.tick(T + 8.0 * 3600.0 + 2.0, 8.0 * 3600.0);
        assert_eq!(c.now(8.0 * 3600.0), T + 8.0 * 3600.0 + 2.0);
    }

    #[test]
    fn restart_does_not_launder_a_changed_clock() {
        let run = |jump: f64| {
            let mut c = Clock::start(T, 0.0, None);
            c.tick(T + 10.0 + jump, 10.0);
            c.save(T + 10.0 + jump, 10.0)
        };
        // Still wrong after a one-minute restart.
        assert_eq!(Clock::start(T + 70.0 + DAY, 1.0, Some(run(DAY))).now(1.0), T + 70.0);
        assert_eq!(Clock::start(T + 70.0 - DAY, 1.0, Some(run(-DAY))).now(1.0), T + 70.0);
        // Put right while off.
        assert_eq!(Clock::start(T + 70.0, 1.0, Some(run(DAY))).now(1.0), T + 70.0);
        assert_eq!(Clock::start(T + 70.0, 1.0, Some(run(-DAY))).now(1.0), T + 70.0);
        // Moved back while SID was not running: time does not go backwards.
        assert_eq!(Clock::start(T - DAY, 1.0, Some(run(0.0))).now(1.0), T + 10.0);
        // Simply off overnight.
        assert_eq!(Clock::start(T + DAY, 1.0, Some(run(0.0))).now(1.0), T + DAY);
    }
}
