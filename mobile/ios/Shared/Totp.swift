import CryptoKit
import Foundation

/// SID's key: RFC 6238, SHA-1, 6 digits, a new one every 30 seconds.
enum Totp {
    static let period: Int64 = 30

    static func code(_ secret: Data, at unix: Int64) -> String {
        var step = (unix >= 0 ? unix / period : (unix - period + 1) / period).bigEndian
        let msg = Data(bytes: &step, count: 8)
        let h = Array(HMAC<Insecure.SHA1>.authenticationCode(for: msg, using: SymmetricKey(data: secret)))
        let o = Int(h[19] & 15)
        let bin = (UInt32(h[o] & 0x7f) << 24) | (UInt32(h[o + 1]) << 16) | (UInt32(h[o + 2]) << 8) | UInt32(h[o + 3])
        return String(format: "%06u", bin % 1_000_000)
    }

    static func secondsLeft(at unix: Int64) -> Int64 {
        period - ((unix % period) + period) % period
    }
}

enum Base32 {
    private static let alphabet = Array("ABCDEFGHIJKLMNOPQRSTUVWXYZ234567")

    static func encode(_ data: Data) -> String {
        var out = ""
        var buffer = 0, bits = 0
        for b in data {
            buffer = (buffer << 8) | Int(b)
            bits += 8
            while bits >= 5 {
                bits -= 5
                out.append(alphabet[(buffer >> bits) & 31])
            }
            buffer &= (1 << bits) - 1
        }
        if bits > 0 { out.append(alphabet[(buffer << (5 - bits)) & 31]) }
        return out
    }

    /// Nil if the text isn't a base32 key. Spaces, dashes and padding are ignored.
    static func decode(_ text: String) -> Data? {
        let s = text.uppercased().filter { $0 != " " && $0 != "-" && $0 != "=" }
        if s.isEmpty { return nil }
        var out = Data()
        var buffer = 0, bits = 0
        for ch in s {
            guard let v = alphabet.firstIndex(of: ch) else { return nil }
            buffer = (buffer << 5) | v
            bits += 5
            if bits >= 8 {
                bits -= 8
                out.append(UInt8((buffer >> bits) & 0xff))
                buffer &= (1 << bits) - 1
            }
        }
        return out
    }
}

enum Pairing: Equatable {
    case key(Data)
    case problem(String)

    /// SID's QR code holds an otpauth://totp/ link; the key can also be typed.
    static func parse(_ raw: String) -> Pairing {
        let t = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        guard t.lowercased().hasPrefix("otpauth://") else {
            guard let key = Base32.decode(t) else { return .problem("That isn't a SID key. Check it against the computer and try again.") }
            return key.count < 10 ? .problem("That key is too short. Type all of it.") : .key(key)
        }
        guard let url = URLComponents(string: t), url.host?.lowercased() == "totp" else {
            return .problem("This QR code isn't from SID.")
        }
        var q: [String: String] = [:]
        for item in url.queryItems ?? [] { q[item.name.lowercased()] = item.value ?? "" }
        if (q["algorithm"] ?? "SHA1").uppercased() != "SHA1" || (q["digits"] ?? "6") != "6" || (q["period"] ?? "30") != "30" {
            return .problem("This QR code is for a different kind of key, not SID's.")
        }
        guard let key = q["secret"].flatMap(Base32.decode), key.count >= 10 else { return .problem("This QR code has no key in it.") }
        return .key(key)
    }
}
