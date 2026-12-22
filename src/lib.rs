//! SID: Screen Intervals & Downtime.
//! Shared pieces used by the root service (`sidd`) and the app (`sid-app`).
pub mod clock;
pub mod model;
pub mod portable;
pub mod remote;
pub mod rules;
pub mod totp;

#[cfg(unix)]
pub const SOCKET: &str = "/var/run/sid.sock";
#[cfg(windows)]
pub const SOCKET: &str = r"\\.\pipe\sid";
pub const STATE_DIR: &str = "/Library/Application Support/SID";
pub const APP_PATH: &str = "/Applications/SID.app";
pub const APP_EXE: &str = "/Applications/SID.app/Contents/MacOS/SID";
pub const DAEMON_EXE: &str = "/Library/PrivilegedHelperTools/com.sidcon.sid.daemon";
pub const DAEMON_PLIST: &str = "/Library/LaunchDaemons/com.sidcon.sid.daemon.plist";
pub const DAEMON_LABEL: &str = "com.sidcon.sid.daemon";
/// A second service that brings the first back if it's stopped, and the other way round.
pub const GUARD_EXE: &str = "/Library/PrivilegedHelperTools/com.sidcon.sid.guard";
pub const GUARD_PLIST: &str = "/Library/LaunchDaemons/com.sidcon.sid.guard.plist";
pub const GUARD_LABEL: &str = "com.sidcon.sid.guard";
