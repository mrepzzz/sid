//! Remote control of a child's phone from a parent's computer, through a relay
//! that only ever sees sealed messages.
//!
//! The phone makes a random 32-byte key and shows it, with the relay's
//! address, as a link: `https://relay.example#<key in base32>`. From the key:
//!   box  = first 32 hex digits of HMAC-SHA256(key, "sid box")   the mailbox name
//!   seal = HMAC-SHA256(key, "sid seal")                         the AES-256-GCM key
//! A message is base64(nonce[12] ‖ ciphertext ‖ tag[16]), with the text
//! "sid/<box>/<kind>" as associated data so a status can't pass as rules.
//! Kinds: "rules" (computer to phone) and "status" (phone to computer).
use aes_gcm::aead::{Aead, KeyInit, Payload};
use aes_gcm::{Aes256Gcm, Nonce};
use data_encoding::{BASE32_NOPAD, BASE64, HEXLOWER};
use hmac::{Hmac, Mac};
use sha2::Sha256;

#[derive(Clone, Debug, PartialEq)]
pub struct Link {
    pub relay: String,
    pub key: Vec<u8>,
}

fn hmac(key: &[u8], text: &str) -> [u8; 32] {
    let mut m = <Hmac<Sha256> as Mac>::new_from_slice(key).expect("any key length works");
    m.update(text.as_bytes());
    m.finalize().into_bytes().into()
}

impl Link {
    pub fn parse(text: &str) -> Result<Link, String> {
        let text: String = text.split_whitespace().collect();
        let (relay, key) = text.split_once('#').ok_or("That isn't a remote link. Copy the whole link SID shows on the phone.")?;
        let relay = relay.trim_end_matches('/');
        if !(relay.starts_with("https://") || relay.starts_with("http://localhost") || relay.starts_with("http://127.0.0.1")) {
            return Err("The relay address must start with https://".into());
        }
        let key = BASE32_NOPAD.decode(key.to_uppercase().trim_end_matches('=').as_bytes()).map_err(|_| "Part of the link is missing or mistyped.")?;
        if key.len() != 32 {
            return Err("Part of the link is missing or mistyped.".into());
        }
        Ok(Link { relay: relay.into(), key })
    }

    /// A new link with a random key, for the relay at this address.
    pub fn new(relay: &str) -> Result<Link, String> {
        let mut key = vec![0u8; 32];
        getrandom::getrandom(&mut key).map_err(|e| e.to_string())?;
        let relay = relay.trim().trim_end_matches('/');
        if relay.is_empty() {
            return Err("Enter the relay's address.".into());
        }
        Link::parse(&format!("{relay}#{}", BASE32_NOPAD.encode(&key)))
    }

    pub fn text(&self) -> String {
        format!("{}#{}", self.relay, BASE32_NOPAD.encode(&self.key))
    }

    pub fn mailbox(&self) -> String {
        HEXLOWER.encode(&hmac(&self.key, "sid box")[..16])
    }

    pub fn url(&self, kind: &str) -> String {
        format!("{}/v1/{}/{}", self.relay, self.mailbox(), kind)
    }

    fn aad(&self, kind: &str) -> String {
        format!("sid/{}/{}", self.mailbox(), kind)
    }

    pub fn seal(&self, kind: &str, message: &[u8]) -> String {
        let mut nonce = [0u8; 12];
        getrandom::getrandom(&mut nonce).expect("system randomness");
        self.seal_with(kind, message, nonce)
    }

    pub fn seal_with(&self, kind: &str, message: &[u8], nonce: [u8; 12]) -> String {
        let cipher = Aes256Gcm::new_from_slice(&hmac(&self.key, "sid seal")).expect("32-byte key");
        let aad = self.aad(kind);
        let sealed = cipher.encrypt(Nonce::from_slice(&nonce), Payload { msg: message, aad: aad.as_bytes() }).expect("encrypts");
        BASE64.encode(&[&nonce[..], &sealed].concat())
    }

    pub fn open(&self, kind: &str, sealed: &str) -> Result<Vec<u8>, String> {
        let bytes = BASE64.decode(sealed.trim().as_bytes()).map_err(|_| "The message is damaged.")?;
        if bytes.len() < 12 + 16 {
            return Err("The message is damaged.".into());
        }
        let cipher = Aes256Gcm::new_from_slice(&hmac(&self.key, "sid seal")).expect("32-byte key");
        let aad = self.aad(kind);
        cipher
            .decrypt(Nonce::from_slice(&bytes[..12]), Payload { msg: &bytes[12..], aad: aad.as_bytes() })
            .map_err(|_| "The message isn't from this phone or was changed on the way.".into())
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    /// The same values are checked by the Android and iPhone apps, so all three agree.
    pub fn sample() -> Link {
        Link { relay: "https://relay.example".into(), key: (0u8..32).collect() }
    }

    #[test]
    fn vectors() {
        let l = sample();
        assert_eq!(l.text(), "https://relay.example#AAAQEAYEAUDAOCAJBIFQYDIOB4IBCEQTCQKRMFYYDENBWHA5DYPQ");
        assert_eq!(l.mailbox(), "0226413f066eee9c7a3fc31361a69804");
        let sealed = l.seal_with("rules", br#"{"seq":1}"#, [7u8; 12]);
        assert_eq!(sealed, "BwcHBwcHBwcHBwcHolSsa1/Fssb8hpdcrReMtPi/+LxE/Jheag==");
        assert_eq!(l.open("rules", &sealed).unwrap(), br#"{"seq":1}"#);
        assert_eq!(Link::parse(&l.text()).unwrap(), l);
        assert_eq!(Link::parse(" https://relay.example/ # aaaqeayeaudaocajbifqydiob4ibceqtcqkrmfyydenbwha5dypq ").unwrap(), l);
    }

    #[test]
    fn round_trip_and_tamper() {
        let l = sample();
        let s = l.seal("rules", b"hello");
        assert_eq!(l.open("rules", &s).unwrap(), b"hello");
        assert!(l.open("status", &s).is_err(), "a sealed rules message must not open as a status");
        let other = Link { key: vec![9; 32], ..sample() };
        assert!(other.open("rules", &s).is_err());
        let mut bad = BASE64.decode(s.as_bytes()).unwrap();
        bad[20] ^= 1;
        assert!(l.open("rules", &BASE64.encode(&bad)).is_err());
    }

    #[test]
    fn refuses_bad_links() {
        assert!(Link::parse("https://relay.example").is_err());
        assert!(Link::parse("ftp://relay.example#AAAA").is_err());
        assert!(Link::parse("https://relay.example#AAAA").is_err());
    }
}
