import Foundation
import Security

/// What the app keeps secret. It can be read only on this phone and is in no backup.
nonisolated enum Keychain {
    enum Drawer: String, CaseIterable {
        case server = "server-key", search = "search-key", connection, backup, drive, mem = "mem-key"
    }
    /// A scheduled run can begin while the phone is locked, and a sign-in that is renewed then has to be kept.
    private static var open: CFString { kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly }
    private static func query(_ account: String?, _ drawer: Drawer) -> [CFString: Any] {
        var q: [CFString: Any] = [kSecClass: kSecClassGenericPassword, kSecAttrService: "is.roundhouse.caboose.\(drawer.rawValue)", kSecUseDataProtectionKeychain: true]
        if let account { q[kSecAttrAccount] = account }
        return q
    }

    static func save(_ key: String, for account: String, in drawer: Drawer = .server) throws {
        remove(account, in: drawer)
        guard !key.isEmpty else { return }
        var q = query(account, drawer)
        q[kSecValueData] = Data(key.utf8)
        q[kSecAttrAccessible] = open
        let status = SecItemAdd(q as CFDictionary, nil)
        guard status == errSecSuccess else { throw ToolFault("This iPhone did not keep the key. Try again.") }
    }

    static func read(_ account: String, in drawer: Drawer = .server) -> String? {
        var q = query(account, drawer)
        q[kSecReturnData] = true
        var out: CFTypeRef?
        guard SecItemCopyMatching(q as CFDictionary, &out) == errSecSuccess, let d = out as? Data else { return nil }
        return String(decoding: d, as: UTF8.self)
    }

    /// Keys that an older version kept for an unlocked phone only.
    static func reopen() { for d in Drawer.allCases { SecItemUpdate(query(nil, d) as CFDictionary, [kSecAttrAccessible: open] as CFDictionary) } }
    static func remove(_ account: String, in drawer: Drawer = .server) { SecItemDelete(query(account, drawer) as CFDictionary) }
    /// iOS keeps these entries when the app is deleted, so the first start after an install clears what an earlier one left.
    static func clear() { for d in Drawer.allCases { SecItemDelete(query(nil, d) as CFDictionary) } }
}
