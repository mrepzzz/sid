//! The parent key: a standard time-based code (RFC 6238) that changes every
//! 30 seconds and is generated on the parent's phone, never on this Mac.
use data_encoding::BASE32_NOPAD;
use hmac::{Hmac, Mac};
use sha1::Sha1;
use subtle::ConstantTimeEq;

pub const STEP: u64 = 30;

pub fn new_secret() -> Vec<u8> {
    let mut b = vec![0u8; 20];
    getrandom::getrandom(&mut b).expect("system randomness");
    b
}

pub fn encode(secret: &[u8]) -> String {
    BASE32_NOPAD.encode(secret)
}

pub fn decode(s: &str) -> Option<Vec<u8>> {
    BASE32_NOPAD.decode(s.as_bytes()).ok()
}

pub fn code(secret: &[u8], step: u64) -> String {
    let mut mac = Hmac::<Sha1>::new_from_slice(secret).expect("any key length works");
    mac.update(&step.to_be_bytes());
    let d = mac.finalize().into_bytes();
    let o = (d[19] & 0xf) as usize;
    let n = u32::from_be_bytes([d[o] & 0x7f, d[o + 1], d[o + 2], d[o + 3]]);
    format!("{:06}", n % 1_000_000)
}

/// Returns the matching time step. Codes at or before `last_step` are refused,
/// so a code someone saw being typed cannot be used again.
pub fn verify(secret: &[u8], input: &str, unix: u64, last_step: u64) -> Option<u64> {
    let input: String = input.chars().filter(|c| !c.is_whitespace()).collect();
    let now = unix / STEP;
    (now.saturating_sub(1)..=now + 1)
        .filter(|s| *s > last_step)
        .find(|s| bool::from(code(secret, *s).as_bytes().ct_eq(input.as_bytes())))
}

pub fn uri(secret: &[u8]) -> String {
    format!(
        "otpauth://totp/SID:Parent%20key?secret={}&issuer=SID&algorithm=SHA1&digits=6&period=30",
        encode(secret)
    )
}

#[cfg(test)]
mod tests {
    use super::*;
    const K: &[u8] = b"12345678901234567890";

    #[test]
    fn matches_rfc6238_vectors() {
        for (t, c) in [(59, "287082"), (1111111109, "081804"), (1234567890, "005924"), (20000000000, "353130")] {
            assert_eq!(code(K, t / STEP), c);
        }
    }

    #[test]
    fn code_works_once_and_expires() {
        let t = 1_700_000_000;
        let c = code(K, t / STEP);
        let used = verify(K, &c, t, 0).unwrap();
        assert!(verify(K, &c, t, used).is_none(), "replay");
        assert!(verify(K, &c, t + 90, 0).is_none(), "expired");
        assert!(verify(K, "", t, 0).is_none());
    }
}
