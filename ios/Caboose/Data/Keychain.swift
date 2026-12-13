import Foundation
import Security

/// The key of the server. It can be read only on this phone while it is unlocked and is in no backup.
enum Keychain {
    private static let service = "is.roundhouse.caboose.server-key"
    private static func query(_ account: String) -> [CFString: Any] {
        [kSecClass: kSecClassGenericPassword, kSecAttrService: service, kSecAttrAccount: account, kSecUseDataProtectionKeychain: true]
    }

    static func save(_ key: String, for account: String) throws {
        remove(account)
        guard !key.isEmpty else { return }
        var q = query(account)
        q[kSecValueData] = Data(key.utf8)
        q[kSecAttrAccessible] = kSecAttrAccessibleWhenUnlockedThisDeviceOnly
        let status = SecItemAdd(q as CFDictionary, nil)
        guard status == errSecSuccess else { throw ToolFault("This iPhone did not keep the key (\(status)).") }
    }

    static func read(_ account: String) -> String? {
        var q = query(account)
        q[kSecReturnData] = true
        var out: CFTypeRef?
        guard SecItemCopyMatching(q as CFDictionary, &out) == errSecSuccess, let d = out as? Data else { return nil }
        return String(decoding: d, as: UTF8.self)
    }

    static func remove(_ account: String) { SecItemDelete(query(account) as CFDictionary) }
}
