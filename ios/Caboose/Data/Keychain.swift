import Foundation
import Security

/// What the app keeps secret. It can be read only on this phone and is in no backup.
nonisolated enum Keychain {
    enum Drawer: String, CaseIterable {
        case server = "server-key", search = "search-key", connection, backup, drive, mem = "mem-key", chatgpt, calendar = "calendar-links", kagi = "kagi-auth"
    }
    /// A scheduled run can begin while the phone is locked, and a sign-in that is renewed then has to be kept.
    private static var open: CFString { kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly }
    private static func query(_ account: String?, _ drawer: Drawer) -> [CFString: Any] {
        var q: [CFString: Any] = [kSecClass: kSecClassGenericPassword, kSecAttrService: "is.roundhouse.caboose.\(drawer.rawValue)", kSecUseDataProtectionKeychain: true]
        if let account { q[kSecAttrAccount] = account }
        return q
    }

    static func save(_ key: String, for account: String, in drawer: Drawer = .server) throws {
        guard !key.isEmpty else { return remove(account, in: drawer) }
        let q = query(account, drawer), new: [CFString: Any] = [kSecValueData: Data(key.utf8), kSecAttrAccessible: open]
        // In one step: a token that was just replaced is worthless, so the old entry may not go before the new one is there.
        var status = SecItemUpdate(q as CFDictionary, new as CFDictionary)
        if status == errSecItemNotFound { status = SecItemAdd(q.merging(new) { $1 } as CFDictionary, nil) }
        guard status == errSecSuccess else { throw ToolFault("This iPhone did not keep the key. Try again.") }
    }

    /// What came of a look: the text, nothing for good, or nothing just now, as when the Keychain of a phone that has just started is still shut.
    enum Found: Equatable { case text(String), gone, notNow }
    static func look(_ account: String, in drawer: Drawer = .server) -> Found {
        #if DEBUG
        if Debug.keychainShut { return .notNow }
        #endif
        var q = query(account, drawer)
        q[kSecReturnData] = true
        var out: CFTypeRef?
        switch SecItemCopyMatching(q as CFDictionary, &out) {
        case errSecSuccess: return (out as? Data).map { .text(String(decoding: $0, as: UTF8.self)) } ?? .notNow
        case errSecItemNotFound: return .gone
        default: return .notNow
        }
    }
    static func read(_ account: String, in drawer: Drawer = .server) -> String? { if case .text(let s) = look(account, in: drawer) { s } else { nil } }

    /// Keys that an older version kept for an unlocked phone only.
    static func reopen() { for d in Drawer.allCases { SecItemUpdate(query(nil, d) as CFDictionary, [kSecAttrAccessible: open] as CFDictionary) } }
    static func remove(_ account: String, in drawer: Drawer = .server) { SecItemDelete(query(account, drawer) as CFDictionary) }
    /// iOS keeps these entries when the app is deleted, so the first start after an install clears what an earlier one left.
    static func clear() { for d in Drawer.allCases { SecItemDelete(query(nil, d) as CFDictionary) } }
}
