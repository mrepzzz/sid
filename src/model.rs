use serde::{Deserialize, Serialize};
use std::collections::BTreeMap;

#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "lowercase")]
pub enum Mode {
    Block,
    Limit,
}

#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
pub struct AppRule {
    pub bundle_id: String,
    pub name: String,
    pub mode: Mode,
    /// Minutes allowed per day, per child. Ignored when blocked.
    pub minutes: u32,
}

#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
pub struct OutsideApp {
    pub id: String,
    pub name: String,
}

/// An app SID closed because it ran from outside the Applications folder.
#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
pub struct Closed {
    pub id: String,
    pub name: String,
    pub path: String,
    /// Milliseconds since 1970, the last time it was closed.
    pub at: i64,
}

#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
pub struct Shutdown {
    pub enabled: bool,
    /// Monday first.
    pub days: [bool; 7],
    /// "HH:MM": the Mac turns off at this time...
    pub at: String,
    /// ...and turns itself off again if started before this time.
    pub until: String,
}

#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
pub struct Config {
    pub managed_users: Vec<String>,
    pub apps: Vec<AppRule>,
    pub shutdown: Shutdown,
    /// Close apps that run from outside the Applications folder.
    pub only_installed_apps: bool,
    /// Apps the parent lets run from outside it anyway, such as an app's updater.
    #[serde(default)]
    pub allowed_outside: Vec<OutsideApp>,
    /// Pinned, so changing the Mac's time zone does not move the limits.
    pub timezone: String,
}

impl Default for Config {
    fn default() -> Self {
        Config {
            managed_users: vec![],
            apps: vec![],
            shutdown: Shutdown {
                enabled: false,
                days: [true; 7],
                at: "21:00".into(),
                until: "06:00".into(),
            },
            only_installed_apps: false,
            allowed_outside: vec![],
            timezone: "UTC".into(),
        }
    }
}

/// Closing these would break the Mac or SID itself.
pub const PROTECTED: &[&str] = &[
    "com.sidcon.sid",
    "com.apple.finder",
    "com.apple.dock",
    "com.apple.loginwindow",
    "com.apple.systemuiserver",
    "com.apple.controlcenter",
    "com.apple.WindowManager",
    "com.apple.notificationcenterui",
    "com.apple.Spotlight",
    "exe:sid.exe",
    "exe:sidd.exe",
    "exe:explorer.exe",
    "exe:msedgewebview2.exe",
    "exe:applicationframehost.exe",
    "exe:searchhost.exe",
    "exe:startmenuexperiencehost.exe",
    "exe:shellexperiencehost.exe",
    "exe:textinputhost.exe",
    "exe:systemsettings.exe",
    "exe:lockapp.exe",
];

pub fn is_protected(id: &str) -> bool {
    PROTECTED.iter().any(|p| p.eq_ignore_ascii_case(id))
}

impl Config {
    pub fn validate(&self) -> Result<(), String> {
        if self.apps.len() > 500 || self.managed_users.len() > 100 || self.allowed_outside.len() > 200 {
            return Err("Too many entries.".into());
        }
        for (i, a) in self.apps.iter().enumerate() {
            if a.bundle_id.is_empty() || a.name.is_empty() {
                return Err("An app rule is missing its app.".into());
            }
            if is_protected(&a.bundle_id) {
                return Err(format!("{} is needed by the Mac and can't be limited.", a.name));
            }
            if !(1..=1440).contains(&a.minutes) {
                return Err("A daily limit must be between 1 minute and 24 hours.".into());
            }
            if self.apps[..i].iter().any(|b| b.bundle_id.eq_ignore_ascii_case(&a.bundle_id)) {
                return Err(format!("{} already has a rule.", a.name));
            }
        }
        let at = crate::rules::parse_time(&self.shutdown.at).ok_or("Enter a valid shutdown time.")?;
        let until = crate::rules::parse_time(&self.shutdown.until).ok_or("Enter a valid start time.")?;
        if at == until {
            return Err("Shutdown and start times must be different.".into());
        }
        self.timezone.parse::<chrono_tz::Tz>().map_err(|_| "Unknown time zone.")?;
        Ok(())
    }

    pub fn allowed_outside(&self, bundle_id: &str) -> bool {
        self.allowed_outside.iter().any(|a| a.id.eq_ignore_ascii_case(bundle_id))
    }

    pub fn rule(&self, bundle_id: &str) -> Option<&AppRule> {
        self.apps.iter().find(|a| a.bundle_id.eq_ignore_ascii_case(bundle_id))
    }
}

/// date -> user -> bundle id -> seconds
pub type Usage = BTreeMap<String, BTreeMap<String, BTreeMap<String, f64>>>;

#[derive(Clone, Debug, Default, Serialize, Deserialize)]
pub struct State {
    pub secret: Option<String>,
    #[serde(default)]
    pub last_step: u64,
    pub config: Config,
    #[serde(default)]
    pub usage: Usage,
    /// date -> bundle id -> extra minutes the parent granted that day
    #[serde(default)]
    pub extra: BTreeMap<String, BTreeMap<String, u32>>,
    /// Start date of the one shutdown the parent chose to skip.
    #[serde(default)]
    pub skip_shutdown: Option<String>,
    #[serde(default)]
    pub clock: Option<crate::clock::Saved>,
    /// When the Mac's clock was last found changed.
    #[serde(default)]
    pub clock_changed: Option<String>,
    /// Children's phones this computer controls through a relay.
    #[serde(default)]
    pub phones: Vec<Phone>,
    /// This computer's own remote link, when the parent watches it from another computer.
    #[serde(default)]
    pub report: Option<String>,
    /// Signs that SID was stopped or removed, newest last.
    #[serde(default)]
    pub alerts: Vec<Alert>,
    /// Apps closed lately for running from outside the Applications folder, so the parent can allow one.
    #[serde(default)]
    pub closed_outside: Vec<Closed>,
}

#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
pub struct Alert {
    /// Milliseconds since 1970.
    pub at: i64,
    pub what: String,
}

#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
pub struct Phone {
    pub id: String,
    pub name: String,
    /// The remote link the phone showed: the relay's address and the key.
    pub link: String,
}

#[derive(Debug, Serialize, Deserialize)]
#[serde(tag = "op", rename_all = "snake_case")]
pub enum Request {
    Status { token: Option<String> },
    SetupBegin,
    SetupFinish { code: String },
    Unlock { code: String },
    Lock { token: String },
    Save { token: String, config: Config },
    Apps { token: String },
    AddTime { token: String, bundle_id: String, minutes: u32 },
    SkipShutdown { token: String, skip: bool },
    Uninstall { code: String },
    /// The phones, each with the latest status it sent.
    Phones { token: String },
    PhoneAdd { token: String, name: String, link: String },
    ReportOn { token: String, relay: String },
    ReportOff { token: String },
    PhoneRemove { token: String, id: String },
    /// Send new rules to a phone. `rules` is what the phone's app understands.
    PhoneSend { token: String, id: String, rules: serde_json::Value },
}
