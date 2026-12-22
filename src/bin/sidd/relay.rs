//! Talks to the relay for remote phones. Runs outside the core's lock, so a
//! slow network never holds up the rules on this computer.
use serde_json::{json, Value};
use sid::model::Phone;
use sid::remote::Link;
use std::time::Duration;

fn agent() -> ureq::Agent {
    ureq::Agent::config_builder().timeout_global(Some(Duration::from_secs(12))).build().into()
}

/// The phones as the app shows them: name, relay and the latest status, never the key.
pub fn phones(list: Value) -> Value {
    let phones: Vec<Phone> = serde_json::from_value(list).unwrap_or_default();
    let agent = agent();
    let handles: Vec<_> = phones
        .into_iter()
        .map(|p| {
            let agent = agent.clone();
            std::thread::spawn(move || {
                let (status, problem) = match Link::parse(&p.link) {
                    Err(e) => (Value::Null, Some(e)),
                    Ok(l) => match fetch(&agent, &l) {
                        Ok(s) => (s, None),
                        Err(e) => (Value::Null, Some(e)),
                    },
                };
                let relay = Link::parse(&p.link).map(|l| l.relay).unwrap_or_default();
                json!({ "id": p.id, "name": p.name, "relay": relay, "status": status, "problem": problem })
            })
        })
        .collect();
    json!(handles.into_iter().filter_map(|h| h.join().ok()).collect::<Vec<_>>())
}

fn fetch(agent: &ureq::Agent, l: &Link) -> Result<Value, String> {
    let text = match agent.get(&l.url("status")).call() {
        Ok(mut r) => r.body_mut().read_to_string().map_err(|e| format!("The relay's answer was cut off: {e}"))?,
        Err(ureq::Error::StatusCode(404)) => return Ok(Value::Null),
        Err(e) => return Err(problem(e)),
    };
    let plain = l.open("status", &text)?;
    serde_json::from_slice(&plain).map_err(|_| "The phone sent something SID doesn't understand. Update SID on the phone.".into())
}

pub fn send(plan: Value) -> Result<Value, String> {
    let (Some(url), Some(sealed)) = (plan["url"].as_str(), plan["sealed"].as_str()) else {
        return Err("Nothing to send.".into());
    };
    agent().put(url).header("content-type", "text/plain").send(sealed).map_err(problem)?;
    Ok(json!({ "sent": true }))
}

fn problem(e: ureq::Error) -> String {
    match e {
        ureq::Error::StatusCode(code) => format!("The relay refused (error {code}). Check its address on the phone."),
        ureq::Error::Timeout(_) => "The relay didn't answer. Check this computer's internet connection.".into(),
        _ => format!("Couldn't reach the relay: {e}"),
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::collections::HashMap;
    use std::io::{BufRead, BufReader, Read, Write};
    use std::net::TcpListener;
    use std::sync::{Arc, Mutex};

    /// A tiny relay on this computer, enough for SID's two calls.
    fn relay() -> (String, Arc<Mutex<HashMap<String, String>>>) {
        let boxes = Arc::new(Mutex::new(HashMap::new()));
        let l = TcpListener::bind("127.0.0.1:0").unwrap();
        let addr = format!("http://127.0.0.1:{}", l.local_addr().unwrap().port());
        let b = boxes.clone();
        std::thread::spawn(move || {
            for s in l.incoming().flatten() {
                let mut r = BufReader::new(s.try_clone().unwrap());
                let mut line = String::new();
                r.read_line(&mut line).unwrap();
                let parts: Vec<_> = line.split_whitespace().map(String::from).collect();
                let mut len = 0;
                loop {
                    let mut h = String::new();
                    r.read_line(&mut h).unwrap();
                    if h.trim().is_empty() { break; }
                    if let Some(v) = h.to_lowercase().strip_prefix("content-length:") { len = v.trim().parse().unwrap(); }
                }
                let mut body = vec![0; len];
                r.read_exact(&mut body).unwrap();
                let mut s = s;
                let reply = if parts[0] == "PUT" {
                    b.lock().unwrap().insert(parts[1].clone(), String::from_utf8(body).unwrap());
                    "HTTP/1.1 204 No Content\r\nconnection: close\r\n\r\n".to_string()
                } else {
                    match b.lock().unwrap().get(&parts[1]) {
                        Some(v) => format!("HTTP/1.1 200 OK\r\ncontent-length: {}\r\nconnection: close\r\n\r\n{v}", v.len()),
                        None => "HTTP/1.1 404 Not Found\r\ncontent-length: 0\r\nconnection: close\r\n\r\n".into(),
                    }
                };
                s.write_all(reply.as_bytes()).unwrap();
            }
        });
        (addr, boxes)
    }

    #[test]
    fn sends_rules_and_reads_status() {
        let (addr, boxes) = relay();
        let link = Link { relay: addr, key: vec![3; 32] };
        let phone = Phone { id: "p1".into(), name: "Ana's phone".into(), link: link.text() };

        // Before the phone checks in there's nothing to show, and no error.
        let list = phones(json!([phone.clone()]));
        assert_eq!(list[0]["status"], Value::Null);
        assert_eq!(list[0]["problem"], Value::Null);
        assert!(list[0].get("link").is_none(), "the key must never reach the app");

        send(json!({ "url": link.url("rules"), "sealed": link.seal("rules", br#"{"seq":5}"#) })).unwrap();
        let stored = boxes.lock().unwrap().get(&format!("/v1/{}/rules", link.mailbox())).cloned().unwrap();
        assert_eq!(link.open("rules", &stored).unwrap(), br#"{"seq":5}"#);

        boxes.lock().unwrap().insert(format!("/v1/{}/status", link.mailbox()), link.seal("status", br#"{"platform":"android","seq":5}"#));
        let list = phones(json!([phone.clone()]));
        assert_eq!(list[0]["status"]["seq"], 5);
        assert_eq!(list[0]["name"], "Ana's phone");

        // A status sealed with another key is refused, not shown.
        let other = Link { key: vec![4; 32], ..link.clone() };
        boxes.lock().unwrap().insert(format!("/v1/{}/status", link.mailbox()), other.seal("status", b"{}"));
        let list = phones(json!([phone]));
        assert_eq!(list[0]["status"], Value::Null);
        assert!(list[0]["problem"].as_str().unwrap().contains("isn't from this phone"));
    }
}
