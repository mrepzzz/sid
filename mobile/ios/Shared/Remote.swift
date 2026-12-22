import CryptoKit
import Foundation

/// Remote control from a parent's computer, through a relay that only sees
/// sealed messages. The same format as SID on the computer (src/remote.rs):
///   link    = "<relay>#<key in base32>", the key 32 random bytes
///   mailbox = first 32 hex digits of HMAC-SHA256(key, "sid box")
///   seal    = AES-256-GCM with HMAC-SHA256(key, "sid seal"), "sid/<mailbox>/<kind>" as associated data
///   message = base64(nonce[12] + ciphertext + tag)
struct RemoteLink: Equatable {
    let relay: String
    let key: Data

    var text: String { "\(relay)#\(Base32.encode(key))" }

    private func mac(_ text: String) -> Data {
        Data(HMAC<SHA256>.authenticationCode(for: Data(text.utf8), using: SymmetricKey(data: key)))
    }

    var mailbox: String { mac("sid box").prefix(16).map { String(format: "%02x", $0) }.joined() }

    func url(_ kind: String) -> URL? { URL(string: "\(relay)/v1/\(mailbox)/\(kind)") }

    func seal(_ kind: String, _ message: Data, nonce: Data? = nil) -> String? {
        let n = nonce.flatMap { try? AES.GCM.Nonce(data: $0) } ?? AES.GCM.Nonce()
        guard let box = try? AES.GCM.seal(message, using: SymmetricKey(data: mac("sid seal")), nonce: n, authenticating: Data("sid/\(mailbox)/\(kind)".utf8)) else { return nil }
        return (Data(n) + box.ciphertext + box.tag).base64EncodedString()
    }

    /// Nil if the message wasn't sealed with this link's key for this kind.
    func open(_ kind: String, _ sealed: String) -> Data? {
        guard let b = Data(base64Encoded: sealed.trimmingCharacters(in: .whitespacesAndNewlines)), b.count >= 28,
              let box = try? AES.GCM.SealedBox(nonce: AES.GCM.Nonce(data: b.prefix(12)), ciphertext: b.dropFirst(12).dropLast(16), tag: b.suffix(16))
        else { return nil }
        return try? AES.GCM.open(box, using: SymmetricKey(data: mac("sid seal")), authenticating: Data("sid/\(mailbox)/\(kind)".utf8))
    }

    static func make(relay: String) -> RemoteLink {
        var bytes = [UInt8](repeating: 0, count: 32)
        _ = SecRandomCopyBytes(kSecRandomDefault, bytes.count, &bytes)
        return RemoteLink(relay: clean(relay), key: Data(bytes))
    }

    static func parse(_ text: String) -> RemoteLink? {
        let t = text.filter { !$0.isWhitespace }
        let parts = t.split(separator: "#", maxSplits: 1).map(String.init)
        guard parts.count == 2, problem(parts[0]) == nil,
              let key = Base32.decode(parts[1].uppercased().trimmingCharacters(in: CharacterSet(charactersIn: "="))), key.count == 32
        else { return nil }
        return RemoteLink(relay: clean(parts[0]), key: key)
    }

    static func clean(_ relay: String) -> String {
        var r = relay.trimmingCharacters(in: .whitespacesAndNewlines)
        while r.hasSuffix("/") { r.removeLast() }
        return r
    }

    /// Why a relay address can't be used, or nil if it's fine.
    static func problem(_ relay: String) -> String? {
        let r = clean(relay)
        if r.isEmpty { return "Enter the relay's address." }
        if !r.hasPrefix("https://") { return "The relay's address must start with https://" }
        if r.contains("#") || r.contains(" ") { return "That doesn't look like a web address." }
        return nil
    }
}
