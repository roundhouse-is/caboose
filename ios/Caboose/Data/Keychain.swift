import Foundation
import OSLog
import Security

/// What the app keeps secret. It can be read only on this phone and is in no backup.
nonisolated enum Keychain {
    enum Drawer: String, CaseIterable {
        case server = "server-key", search = "search-key", connection, backup, drive, mem = "mem-key", chatgpt, calendar = "calendar-links", kagi = "kagi-auth", computer, pick = "computer-pick"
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
        return found {
            var out: CFTypeRef?
            let status = SecItemCopyMatching(q as CFDictionary, &out)
            return (status, out as? Data)
        }
    }
    /// Any other answer than there and not there says nothing about the entry, so it is asked for once more at once.
    static func found(_ ask: () -> (OSStatus, Data?)) -> Found {
        var last = errSecSuccess
        for _ in 0..<2 {
            let (status, data) = ask()
            if status == errSecSuccess, let data { return .text(String(decoding: data, as: UTF8.self)) }
            if status == errSecItemNotFound { return .gone }
            last = status
        }
        // The number only: it says why, and nothing of what is kept.
        log.error("The Keychain did not open an entry: \(last, privacy: .public)")
        return .notNow
    }
    private static let log = Logger(subsystem: "is.roundhouse.caboose", category: "keychain")
    static func read(_ account: String, in drawer: Drawer = .server) -> String? { if case .text(let s) = look(account, in: drawer) { s } else { nil } }

    /// Whose entries a drawer has. Nil when iOS does not say.
    static func accounts(in drawer: Drawer) -> [String]? {
        var q = query(nil, drawer), out: CFTypeRef?
        q[kSecReturnAttributes] = true; q[kSecMatchLimit] = kSecMatchLimitAll
        let status = SecItemCopyMatching(q as CFDictionary, &out)
        if status == errSecItemNotFound { return [] }
        return status == errSecSuccess ? (out as? [[CFString: Any]])?.compactMap { $0[kSecAttrAccount] as? String } : nil
    }

    /// Keys that an older version kept for an unlocked phone only.
    static func reopen() { for d in Drawer.allCases { SecItemUpdate(query(nil, d) as CFDictionary, [kSecAttrAccessible: open] as CFDictionary) } }
    static func remove(_ account: String, in drawer: Drawer = .server) { SecItemDelete(query(account, drawer) as CFDictionary) }
    /// iOS keeps these entries when the app is deleted, so the first start after an install clears what an earlier one left.
    static func clear() { for d in Drawer.allCases { SecItemDelete(query(nil, d) as CFDictionary) } }
}
