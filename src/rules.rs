//! Pure decisions, kept free of system calls so they can be tested.
use crate::model::{AppRule, Mode, Shutdown};
use chrono::{Datelike, Duration, NaiveDateTime, NaiveTime};

pub fn parse_time(s: &str) -> Option<NaiveTime> {
    NaiveTime::parse_from_str(s, "%H:%M").ok()
}

/// Seconds left today, or 0 when blocked.
pub fn remaining(rule: &AppRule, used_secs: f64, extra_minutes: u32) -> f64 {
    match rule.mode {
        Mode::Block => 0.0,
        Mode::Limit => ((rule.minutes + extra_minutes) as f64 * 60.0 - used_secs).max(0.0),
    }
}

#[derive(Debug, PartialEq, Clone)]
pub enum Downtime {
    None,
    /// The Mac may run; the next shutdown starts at this local time.
    Next(NaiveDateTime),
    /// The Mac should be off until `end`.
    Inside { start: NaiveDateTime, end: NaiveDateTime },
}

pub fn downtime(s: &Shutdown, now: NaiveDateTime, skip: Option<&str>) -> Downtime {
    let (Some(at), Some(until)) = (parse_time(&s.at), parse_time(&s.until)) else {
        return Downtime::None;
    };
    if !s.enabled {
        return Downtime::None;
    }
    // Yesterday's window can still be open after midnight. Look 8 days ahead so
    // a once-a-week shutdown is found even when this week's is skipped or past.
    for offset in -1..=14 {
        let day = now.date() + Duration::days(offset);
        if !s.days[day.weekday().num_days_from_monday() as usize] || skip == Some(day.to_string().as_str()) {
            continue;
        }
        let start = day.and_time(at);
        let end = if until > at { day.and_time(until) } else { (day + Duration::days(1)).and_time(until) };
        if now < start {
            return Downtime::Next(start);
        }
        if now < end {
            return Downtime::Inside { start, end };
        }
    }
    Downtime::None
}

#[cfg(test)]
mod tests {
    use super::*;

    fn t(s: &str) -> NaiveDateTime {
        NaiveDateTime::parse_from_str(s, "%Y-%m-%d %H:%M").unwrap()
    }
    fn nightly() -> Shutdown {
        Shutdown { enabled: true, days: [true; 7], at: "21:00".into(), until: "06:00".into() }
    }

    #[test]
    fn downtime_crosses_midnight() {
        let s = nightly();
        assert_eq!(downtime(&s, t("2026-12-22 20:59"), None), Downtime::Next(t("2026-12-22 21:00")));
        let inside = Downtime::Inside { start: t("2026-12-22 21:00"), end: t("2026-12-23 06:00") };
        assert_eq!(downtime(&s, t("2026-12-22 21:00"), None), inside);
        assert_eq!(downtime(&s, t("2026-12-23 05:59"), None), inside);
        assert_eq!(downtime(&s, t("2026-12-23 06:00"), None), Downtime::Next(t("2026-12-23 21:00")));
    }

    #[test]
    fn skipping_applies_to_one_night_even_after_midnight() {
        let s = nightly();
        let next = Downtime::Next(t("2026-12-23 21:00"));
        assert_eq!(downtime(&s, t("2026-12-22 22:00"), Some("2026-12-22")), next);
        assert_eq!(downtime(&s, t("2026-12-23 02:00"), Some("2026-12-22")), next);
        assert!(matches!(downtime(&s, t("2026-12-23 21:30"), Some("2026-12-22")), Downtime::Inside { .. }));
    }

    #[test]
    fn only_chosen_days() {
        let mut s = nightly();
        s.days = [false, true, false, false, false, false, false]; // Tuesday; 2026-12-22 is one
        assert_eq!(downtime(&s, t("2026-12-23 22:00"), None), Downtime::Next(t("2026-12-29 21:00")));
        assert_eq!(downtime(&s, t("2026-12-22 20:00"), Some("2026-12-22")), Downtime::Next(t("2026-12-29 21:00")));
        s.enabled = false;
        assert_eq!(downtime(&s, t("2026-12-22 22:00"), None), Downtime::None);
    }

    #[test]
    fn remaining_time() {
        let mut r = AppRule { bundle_id: "a".into(), name: "A".into(), mode: Mode::Limit, minutes: 30 };
        assert_eq!(remaining(&r, 600.0, 0), 1200.0);
        assert_eq!(remaining(&r, 1800.0, 15), 900.0);
        assert_eq!(remaining(&r, 9999.0, 0), 0.0);
        r.mode = Mode::Block;
        assert_eq!(remaining(&r, 0.0, 60), 0.0);
    }
}
