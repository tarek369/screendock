import Foundation
import Security

/// Paired tablets: the 32-byte pair secret lives in the login Keychain (one item per tablet id),
/// the display name in the item's label.
enum PairingStore {
    private static let service = "com.cressu.screendock.touch.pairing"

    struct Paired { let id: String; let name: String }

    static func secret(id: String) -> Data? {
        var out: CFTypeRef?
        let q: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: id,
            kSecReturnData as String: true,
            kSecMatchLimit as String: kSecMatchLimitOne,
        ]
        guard SecItemCopyMatching(q as CFDictionary, &out) == errSecSuccess else { return nil }
        return out as? Data
    }

    static func save(id: String, name: String, secret: Data) {
        remove(id: id)
        let q: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: id,
            kSecAttrLabel as String: name,
            kSecValueData as String: secret,
            kSecAttrAccessible as String: kSecAttrAccessibleAfterFirstUnlock,
        ]
        SecItemAdd(q as CFDictionary, nil)
    }

    static func remove(id: String) {
        let q: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: id,
        ]
        SecItemDelete(q as CFDictionary)
    }

    static func all() -> [Paired] {
        var out: CFTypeRef?
        let q: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecReturnAttributes as String: true,
            kSecMatchLimit as String: kSecMatchLimitAll,
        ]
        guard SecItemCopyMatching(q as CFDictionary, &out) == errSecSuccess,
              let items = out as? [[String: Any]] else { return [] }
        return items.compactMap { a in
            guard let id = a[kSecAttrAccount as String] as? String else { return nil }
            return Paired(id: id, name: a[kSecAttrLabel as String] as? String ?? "ScreenDock tablet")
        }.sorted { $0.name < $1.name }
    }

    /// This Mac's id (sent in hello so the tablet can find its stored secret).
    static var macId: String {
        if let id = UserDefaults.standard.string(forKey: "macId") { return id }
        let id = UUID().uuidString
        UserDefaults.standard.set(id, forKey: "macId")
        return id
    }
}
