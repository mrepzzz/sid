import Foundation
import Security
import UIKit

/// Remote control: takes new rules the parent sent from a computer, and sends
/// back what the phone is set to. Both go through the relay sealed with the
/// remote link's key. iOS lets SID check only while it's open and now and
/// then in the background, so changes from the computer can take a while.
enum Sync {
    private static let service = "com.sidcon.sid.child.remote"
    static let task = "com.sidcon.sid.child.sync"

    static var link: RemoteLink? {
        get {
            let q: [String: Any] = [kSecClass as String: kSecClassGenericPassword, kSecAttrService as String: service, kSecReturnData as String: true]
            var out: CFTypeRef?
            guard SecItemCopyMatching(q as CFDictionary, &out) == errSecSuccess, let d = out as? Data else { return nil }
            return RemoteLink.parse(String(decoding: d, as: UTF8.self))
        }
        set {
            SecItemDelete([kSecClass as String: kSecClassGenericPassword, kSecAttrService as String: service] as CFDictionary)
            guard let l = newValue else { return }
            SecItemAdd([
                kSecClass as String: kSecClassGenericPassword,
                kSecAttrService as String: service,
                kSecAttrAccessible as String: kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly,
                kSecValueData as String: Data(l.text.utf8),
            ] as CFDictionary, nil)
        }
    }

    static var relay: String {
        get { Shared.defaults.string(forKey: "relay") ?? "" }
        set { Shared.defaults.set(newValue, forKey: "relay") }
    }

    static var seq: Int64 {
        get { Int64(Shared.defaults.double(forKey: "remoteSeq")) }
        set { Shared.defaults.set(Double(newValue), forKey: "remoteSeq") }
    }

    static var lastSent: Date? {
        get { Shared.defaults.object(forKey: "remoteSent") as? Date }
        set { Shared.defaults.set(newValue, forKey: "remoteSent") }
    }

    static var problem: String? {
        get { Shared.defaults.string(forKey: "remoteProblem") }
        set { Shared.defaults.set(newValue, forKey: "remoteProblem") }
    }

    /// True if new rules were taken.
    @discardableResult
    static func run() async -> Bool {
        guard let link, let rulesURL = link.url("rules"), let statusURL = link.url("status") else { return false }
        var took = false
        do {
            if let sealed = try await get(rulesURL) {
                guard let plain = link.open("rules", sealed) else { throw Problem("A message on the relay isn't from your computer.") }
                took = try take(plain)
            }
            var status = status()
            status["at"] = Int64(Date().timeIntervalSince1970 * 1000)
            let body = try JSONSerialization.data(withJSONObject: status)
            guard let sealed = link.seal("status", body) else { throw Problem("Couldn't seal the status.") }
            try await put(statusURL, sealed)
            lastSent = Date()
            problem = nil
        } catch let p as Problem {
            problem = p.text
        } catch {
            problem = "Can't reach the relay right now. SID keeps trying."
        }
        return took
    }

    private static func take(_ plain: Data) throws -> Bool {
        guard let msg = try JSONSerialization.jsonObject(with: plain) as? [String: Any] else { throw Problem("The computer sent something this SID doesn't understand.") }
        let n = (msg["seq"] as? NSNumber)?.int64Value ?? 0
        guard n > seq else { return false }
        guard let r = msg["ios"] as? [String: Any] else { throw Problem("The computer sent rules for another kind of phone.") }
        var c = Shared.load()
        if let b = r["bedtime"] as? [String: Any] {
            c.bedtime = Bedtime(on: b["on"] as? Bool ?? false, from: (b["from"] as? NSNumber)?.intValue ?? c.bedtime.from, until: (b["until"] as? NSNumber)?.intValue ?? c.bedtime.until)
        }
        if let v = r["blockInstalls"] as? Bool { c.blockInstalls = v }
        if let limits = r["limits"] as? [[String: Any]] {
            // Apps can only be chosen on the phone; the computer changes minutes or removes limits.
            var minutes: [String: Int] = [:]
            for l in limits { if let id = l["id"] as? String, let m = (l["minutes"] as? NSNumber)?.intValue { minutes[id] = min(max(m, 5), 24 * 60) } }
            c.limits = c.limits.compactMap { l in minutes[l.id.uuidString].map { var x = l; x.minutes = $0; return x } }
        }
        if r["clearBlocked"] as? Bool == true { c.blocked = .init() }
        Shared.save(c)
        Enforce.apply(c)
        seq = n
        return true
    }

    static func status() -> [String: Any] {
        let c = Shared.load()
        return [
            "v": 1,
            "platform": "ios",
            "device": UIDevice.current.name,
            "seq": seq,
            "bedtime": ["on": c.bedtime.on, "from": c.bedtime.from, "until": c.bedtime.until],
            "blockInstalls": c.blockInstalls,
            "blocked": Rules.count(c.blocked),
            "limits": c.limits.map { ["id": $0.id.uuidString, "apps": Rules.count($0.selection), "minutes": $0.minutes] },
        ]
    }

    private struct Problem: Error {
        let text: String
        init(_ text: String) { self.text = text }
    }

    private static func get(_ url: URL) async throws -> String? {
        var r = URLRequest(url: url, cachePolicy: .reloadIgnoringLocalCacheData, timeoutInterval: 12)
        r.httpMethod = "GET"
        let (data, resp) = try await URLSession.shared.data(for: r)
        let code = (resp as? HTTPURLResponse)?.statusCode ?? 0
        if code == 404 { return nil }
        guard code == 200 else { throw Problem("The relay refused (error \(code)). Check its address.") }
        return String(decoding: data, as: UTF8.self)
    }

    private static func put(_ url: URL, _ body: String) async throws {
        var r = URLRequest(url: url, timeoutInterval: 12)
        r.httpMethod = "PUT"
        r.setValue("text/plain", forHTTPHeaderField: "content-type")
        r.httpBody = Data(body.utf8)
        let (_, resp) = try await URLSession.shared.data(for: r)
        let code = (resp as? HTTPURLResponse)?.statusCode ?? 0
        guard (200..<300).contains(code) else { throw Problem("The relay refused (error \(code)). Check its address.") }
    }
}
