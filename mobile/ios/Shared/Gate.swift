import CryptoKit
import Foundation

/// Checks a parent key the way SID does on a computer: the key from just
/// before, now or just after is accepted, each key works once, and after five
/// wrong tries the next try waits a minute, then two, up to 64 minutes.
struct Gate: Codable, Equatable {
    var lastStep: Int64 = -1
    var fails = 0
    var lockedUntil: Int64 = 0

    enum Result: Equatable {
        case ok
        case wrong
        case wait(seconds: Int64)
    }

    mutating func attempt(_ secret: Data, _ input: String, at unix: Int64) -> Result {
        if unix < lockedUntil { return .wait(seconds: lockedUntil - unix) }
        let code = Data(input.filter(\.isNumber).utf8)
        let step = unix >= 0 ? unix / Totp.period : (unix - Totp.period + 1) / Totp.period
        for s in (step - 1)...(step + 1) {
            let want = Data(Totp.code(secret, at: s * Totp.period).utf8)
            // Compare as HMACs so the time taken doesn't depend on how many digits match.
            let key = SymmetricKey(size: .bits256)
            let same = HMAC<SHA256>.authenticationCode(for: want, using: key) == HMAC<SHA256>.authenticationCode(for: code, using: key)
            if same && s > lastStep {
                lastStep = s
                fails = 0
                return .ok
            }
        }
        fails += 1
        if fails >= 5 { lockedUntil = unix + (60 << Int64(min(fails - 5, 6))) }
        return .wrong
    }
}

enum PairingLink {
    /// The link SID shows as a QR code when it is set up; SID Parent reads it.
    static func make(_ secret: Data, device: String) -> String {
        let name = device.addingPercentEncoding(withAllowedCharacters: .alphanumerics) ?? "Phone"
        return "otpauth://totp/SID:\(name)?secret=\(Base32.encode(secret))&issuer=SID&algorithm=SHA1&digits=6&period=30"
    }
}
