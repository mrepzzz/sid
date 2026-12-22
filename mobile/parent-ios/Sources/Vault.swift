import Foundation
import Security

struct Computer: Identifiable, Codable, Equatable {
    var id: String
    var name: String
    var secret: Data
    var added: Date
}

/// The computers' keys, in the iPhone's Keychain. They stay on this phone
/// (no iCloud, no backups to other phones) and are erased by iOS if the
/// phone's passcode is turned off.
enum Vault {
    private static let service = "com.sidcon.sid.parent.keys"

    static func load() -> [Computer] {
        let q: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecReturnData as String: true,
            kSecMatchLimit as String: kSecMatchLimitAll,
        ]
        var out: CFTypeRef?
        guard SecItemCopyMatching(q as CFDictionary, &out) == errSecSuccess, let items = out as? [Data] else { return [] }
        return items.compactMap { try? JSONDecoder().decode(Computer.self, from: $0) }.sorted { $0.added < $1.added }
    }

    @discardableResult
    static func add(name: String, secret: Data) -> Bool {
        let c = Computer(id: UUID().uuidString, name: name, secret: secret, added: Date())
        guard let data = try? JSONEncoder().encode(c) else { return false }
        let q: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: c.id,
            kSecAttrAccessible as String: kSecAttrAccessibleWhenPasscodeSetThisDeviceOnly,
            kSecAttrSynchronizable as String: false,
            kSecValueData as String: data,
        ]
        return SecItemAdd(q as CFDictionary, nil) == errSecSuccess
    }

    static func remove(_ c: Computer) {
        let q: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: c.id,
        ]
        SecItemDelete(q as CFDictionary)
    }
}
