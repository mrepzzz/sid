//! What SID needs from the operating system. Each system has its own file
//! with the same functions; this part is shared.
use serde::Serialize;
use std::net::{ToSocketAddrs, UdpSocket};
use std::path::PathBuf;
use std::sync::atomic::{AtomicI64, Ordering};
use std::time::{Duration, SystemTime, UNIX_EPOCH};

#[cfg(target_os = "macos")]
mod mac;
#[cfg(target_os = "macos")]
pub use mac::*;
#[cfg(windows)]
mod win;
#[cfg(windows)]
pub use win::*;

#[derive(Clone, Debug, PartialEq)]
pub struct App {
    pub id: String,
    pub name: String,
    pub path: PathBuf,
}

#[derive(Clone, Debug)]
pub struct Proc {
    pub pid: u32,
    pub uid: Uid,
    /// The process's own app first, then the app it belongs to.
    pub apps: Vec<App>,
}

#[derive(Clone, Debug, Serialize)]
pub struct User {
    pub name: String,
    pub full_name: String,
    pub admin: bool,
    #[serde(skip)]
    pub uid: Uid,
    #[serde(skip)]
    pub home: PathBuf,
}

/// Seconds the clock pretends to be off. Set only by `--dev`, for tests.
pub static TEST_SHIFT: AtomicI64 = AtomicI64::new(0);

fn unix() -> f64 {
    SystemTime::now().duration_since(UNIX_EPOCH).map_or(0.0, |d| d.as_secs_f64())
}

/// The computer's clock, which an administrator can change.
pub fn wall() -> f64 {
    unix() + TEST_SHIFT.load(Ordering::Relaxed) as f64
}

/// Asks the time server the system itself uses. Returns the real time and the
/// counter reading it belongs to.
pub fn network_time() -> Option<(f64, f64)> {
    for addr in (TIME_SERVER, 123).to_socket_addrs().ok()? {
        let any = if addr.is_ipv6() { "[::]:0" } else { "0.0.0.0:0" };
        let Ok(sock) = UdpSocket::bind(any) else { continue };
        let _ = sock.set_read_timeout(Some(Duration::from_secs(3)));
        let mut nonce = [0u8; 8];
        if getrandom::getrandom(&mut nonce).is_err() || sock.connect(addr).is_err() {
            continue;
        }
        let mut ask = [0u8; 48];
        ask[0] = 0x23; // version 4, client
        ask[40..48].copy_from_slice(&nonce);
        let sent = counter();
        if sock.send(&ask).is_err() {
            continue;
        }
        let mut reply = [0u8; 64];
        let Ok(n) = sock.recv(&mut reply) else { continue };
        let got = counter();
        if let Some(t) = sid::portable::parse_ntp(&reply[..n], &nonce) {
            return Some((t + (got - sent) / 2.0, got));
        }
    }
    None
}
