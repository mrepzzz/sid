//! Parsing that needs no particular system, kept here so it is tested anywhere.

/// Reads a time server's reply (RFC 5905). `nonce` must come back unchanged.
pub fn parse_ntp(reply: &[u8], nonce: &[u8; 8]) -> Option<f64> {
    if reply.len() < 48 || reply[0] & 7 != 4 || reply[0] >> 6 == 3 || !(1..=15).contains(&reply[1]) || reply[24..32] != nonce[..] {
        return None;
    }
    let word = |i: usize| u32::from_be_bytes([reply[i], reply[i + 1], reply[i + 2], reply[i + 3]]) as f64;
    let mut secs = word(40);
    if secs < 2_208_988_800.0 {
        secs += 4_294_967_296.0; // the counter wraps in 2036
    }
    Some(secs - 2_208_988_800.0 + word(44) / 4_294_967_296.0)
}

/// Quotes one argument the way Windows programs split their command line.
pub fn quote_arg(arg: &str) -> String {
    let mut out = String::from("\"");
    let mut slashes = 0;
    for c in arg.chars() {
        match c {
            '\\' => slashes += 1,
            '"' => {
                out.push_str(&"\\".repeat(slashes * 2 + 1));
                slashes = 0;
                out.push('"');
                continue;
            }
            _ => {
                out.push_str(&"\\".repeat(slashes));
                slashes = 0;
                out.push(c);
                continue;
            }
        }
    }
    out.push_str(&"\\".repeat(slashes * 2));
    out.push('"');
    out
}

/// Last part of a Windows path, lower case.
pub fn file_name(path: &str) -> String {
    path.rsplit(['\\', '/']).next().unwrap_or(path).to_lowercase()
}

fn folder(path: &str) -> String {
    path.rfind('\\').map_or("", |i| &path[..=i]).to_lowercase()
}

/// Whether a process belongs to the app that started it: a game run by its
/// launcher does, a browser opened from a chat app does not.
pub fn belongs_to_parent(child: &str, parent: &str) -> bool {
    let dir = folder(parent);
    matches!(file_name(child).as_str(), "java.exe" | "javaw.exe") || (dir.len() > 3 && child.to_lowercase().starts_with(&dir))
}

/// Target and arguments of a Windows shortcut.
pub fn parse_lnk(b: &[u8]) -> Option<(String, String)> {
    let u16_at = |i: usize| Some(u16::from_le_bytes([*b.get(i)?, *b.get(i + 1)?]) as usize);
    let u32_at = |i: usize| Some(u16_at(i)? | u16_at(i + 2)? << 16);
    if u32_at(0)? != 0x4c {
        return None;
    }
    let flags = u32_at(20)?;
    let mut at = 0x4c;
    if flags & 1 != 0 {
        at += 2 + u16_at(at)?;
    }
    if flags & 2 == 0 {
        return None;
    }
    let info = at;
    let head = u32_at(info + 4)?;
    if u32_at(info + 8)? & 1 == 0 {
        return None; // on a network share
    }
    let target = if head >= 0x24 {
        wide(b, info + u32_at(info + 28)?)?
    } else {
        let s = b.get(info + u32_at(info + 16)?..)?;
        s[..s.iter().position(|c| *c == 0)?].iter().map(|c| *c as char).collect()
    };
    at += u32_at(info)?;
    let mut args = String::new();
    for bit in [4, 8, 0x10, 0x20] {
        if flags & bit == 0 {
            continue;
        }
        let n = u16_at(at)?;
        let size = if flags & 0x80 != 0 { n * 2 } else { n };
        let s = b.get(at + 2..at + 2 + size)?;
        if bit == 0x20 {
            args = if flags & 0x80 != 0 {
                String::from_utf16_lossy(&s.as_chunks::<2>().0.iter().map(|c| u16::from_le_bytes([c[0], c[1]])).collect::<Vec<_>>())
            } else {
                s.iter().map(|c| *c as char).collect()
            };
        }
        at += 2 + size;
    }
    Some((target, args))
}

fn wide(b: &[u8], at: usize) -> Option<String> {
    let v: Vec<u16> = b.get(at..)?.as_chunks::<2>().0.iter().map(|c| u16::from_le_bytes([c[0], c[1]])).take_while(|c| *c != 0).collect();
    Some(String::from_utf16_lossy(&v))
}

/// The program a shortcut really runs. Discord and similar apps start through
/// `Update.exe --processStart App.exe`.
pub fn shortcut_program(target: &str, args: &str) -> Option<String> {
    let name = file_name(target);
    if name == "update.exe" {
        let rest = args.split("--processStart").nth(1)?.trim_start_matches([' ', '=']);
        let app = if let Some(q) = rest.strip_prefix('"') { q.split('"').next()? } else { rest.split_whitespace().next()? };
        return Some(file_name(app));
    }
    name.ends_with(".exe").then_some(name)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn ntp_reply() {
        let nonce = *b"12345678";
        let mut r = [0u8; 48];
        r[0] = 0x24;
        r[1] = 1;
        r[24..32].copy_from_slice(&nonce);
        r[40..44].copy_from_slice(&(2_208_988_800u32 + 1_800_000_000).to_be_bytes());
        r[44] = 0x80;
        assert_eq!(parse_ntp(&r, &nonce), Some(1_800_000_000.5));
        assert_eq!(parse_ntp(&r, b"87654321"), None, "someone else's reply");
        r[1] = 0;
        assert_eq!(parse_ntp(&r, &nonce), None, "refused");
        assert_eq!(parse_ntp(&r[..20], &nonce), None);
    }

    #[test]
    fn quoting() {
        assert_eq!(quote_arg("a b"), r#""a b""#);
        assert_eq!(quote_arg(r#"say "hi""#), r#""say \"hi\"""#);
        assert_eq!(quote_arg(r"C:\x\"), r#""C:\x\\""#);
        assert_eq!(quote_arg(r#"a\" --evil"#), r#""a\\\" --evil""#);
    }

    #[test]
    fn games_belong_to_launchers() {
        let steam = r"C:\Program Files (x86)\Steam\steam.exe";
        assert!(belongs_to_parent(r"c:\program files (x86)\steam\steamapps\common\G\g.exe", steam));
        assert!(belongs_to_parent(r"C:\Users\a\AppData\runtime\bin\javaw.exe", r"C:\XboxGames\Minecraft Launcher\Minecraft.exe"));
        assert!(!belongs_to_parent(r"C:\Program Files\Google\Chrome\chrome.exe", r"C:\Users\a\AppData\Local\Discord\Discord.exe"));
        assert!(!belongs_to_parent(r"C:\Games\g.exe", r"C:\run.exe"));
    }

    fn lnk(target: &str, args: &str) -> Vec<u8> {
        let mut b = vec![0u8; 0x4c];
        b[0] = 0x4c;
        b[20] = 1 | 2 | 0x20 | 0x80;
        b.extend([3, 0, 9, 9, 9]); // item list
        let mut info = vec![0u8; 0x1c];
        info[4] = 0x1c;
        info[8] = 1;
        info[16] = 0x1c;
        info.extend(target.bytes());
        info.push(0);
        info[0] = info.len() as u8;
        b.extend(info);
        b.extend((args.len() as u16).to_le_bytes());
        b.extend(args.encode_utf16().flat_map(u16::to_le_bytes));
        b
    }

    #[test]
    fn shortcuts() {
        let (t, a) = parse_lnk(&lnk(r"C:\D\Update.exe", "--processStart Discord.exe")).unwrap();
        assert_eq!(t, r"C:\D\Update.exe");
        assert_eq!(shortcut_program(&t, &a).as_deref(), Some("discord.exe"));
        assert_eq!(shortcut_program(r"C:\S\Steam.exe", "").as_deref(), Some("steam.exe"));
        assert_eq!(shortcut_program(r"C:\readme.txt", ""), None);
        let whole = lnk(r"C:\a.exe", "x");
        for n in 0..whole.len() {
            let _ = parse_lnk(&whole[..n]); // damaged files must not crash
        }
    }
}
