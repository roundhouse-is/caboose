import Foundation
import Observation
import WebKit

/// The agent browser's own cookie jar. It is persistent and separate from `DrawnPage`'s store in memory, and its folder is kept out of backups.
enum BrowserJar {
    private static let identifier = UUID(uuidString: "7E3B6A9C-4A0D-4B3E-9D7C-0C0A3A2B1F10")!
    static let store: WKWebsiteDataStore = WKWebsiteDataStore(forIdentifier: identifier)

    static let timeout: Duration = .seconds(5)

    struct Cookie: Sendable, Equatable {
        let name: String
        let value: String
        let domain: String
    }

    static func bounded<T: Sendable>(
        within: Duration = timeout,
        fallback: T,
        _ work: @escaping @MainActor @Sendable () async -> T
    ) async -> T {
        await first(within: within) { await work() } ?? fallback
    }

    static func recordNames(
        ofTypes types: Set<String>,
        in store: WKWebsiteDataStore = store,
        within: Duration = timeout
    ) async -> [String] {
        await bounded(within: within, fallback: []) {
            let records = await store.dataRecords(ofTypes: types)
            return records.map(\.displayName)
        }
    }

    static func removeRecords(
        ofTypes types: Set<String>,
        matching: @escaping @Sendable (String) -> Bool,
        in store: WKWebsiteDataStore = store,
        within: Duration = timeout
    ) async {
        await bounded(within: within, fallback: ()) {
            let records = await store.dataRecords(ofTypes: types)
            let mine = records.filter { matching($0.displayName) }
            if !mine.isEmpty { await store.removeData(ofTypes: types, for: mine) }
        }
    }

    static func removeAll(
        from store: WKWebsiteDataStore = store,
        within: Duration = timeout
    ) async {
        await bounded(within: within, fallback: ()) {
            await store.removeData(ofTypes: WKWebsiteDataStore.allWebsiteDataTypes(), modifiedSince: .distantPast)
        }
    }

    @discardableResult
    static func setCookie(
        _ cookie: HTTPCookie,
        in store: WKWebsiteDataStore = store,
        within: Duration = timeout
    ) async -> Bool {
        nonisolated(unsafe) let c = cookie
        return await bounded(within: within, fallback: false) {
            await store.httpCookieStore.setCookie(c)
            return true
        }
    }

    static func allCookies(
        in store: WKWebsiteDataStore = store,
        within: Duration = timeout
    ) async -> [Cookie] {
        await bounded(within: within, fallback: []) {
            let all = await store.httpCookieStore.allCookies()
            return all.map { Cookie(name: $0.name, value: $0.value, domain: $0.domain) }
        }
    }

    /// Names the folders that hold the jar as excluded from backups. iOS keeps WebKit's persistent stores under Library/WebKit and its cookies beside it.
    static func prepare() {
        let fm = FileManager.default
        guard let library = fm.urls(for: .libraryDirectory, in: .userDomainMask).first else { return }
        for name in ["WebKit", "Cookies"] {
            let url = library.appending(path: name, directoryHint: .isDirectory)
            try? fm.createDirectory(at: url, withIntermediateDirectories: true)
            var target = url
            var values = URLResourceValues()
            values.isExcludedFromBackup = true
            try? target.setResourceValues(values)
        }
    }

    /// True when both folders that can carry cookies are marked as excluded from backups.
    static func keptOutOfBackups() -> Bool {
        let fm = FileManager.default
        guard let library = fm.urls(for: .libraryDirectory, in: .userDomainMask).first else { return false }
        for name in ["WebKit", "Cookies"] {
            let url = library.appending(path: name)
            if !((try? url.resourceValues(forKeys: [.isExcludedFromBackupKey]).isExcludedFromBackup) ?? false) { return false }
        }
        return true
    }
}

/// The sites the agent may drive, and those the user trusted for sensitive controls.
@Observable final class BrowserStore {
    static let shared = BrowserStore()

    private let defaults: UserDefaults
    private let timeout: Duration
    private let fetchCookieHosts: @MainActor @Sendable () async -> [String]
    private let removeHostData: @MainActor @Sendable (@escaping @Sendable (String) -> Bool) async -> Void
    private let removeAllData: @MainActor @Sendable () async -> Void
    private(set) var sites: Set<String>
    private(set) var trustedSites: Set<String>

    init(
        defaults: UserDefaults = .standard,
        timeout: Duration = BrowserJar.timeout,
        fetchCookieHosts: @escaping @MainActor @Sendable () async -> [String] = {
            await BrowserJar.store.dataRecords(ofTypes: [WKWebsiteDataTypeCookies]).map(\.displayName)
        },
        removeHostData: @escaping @MainActor @Sendable (@escaping @Sendable (String) -> Bool) async -> Void = { matches in
            let types = WKWebsiteDataStore.allWebsiteDataTypes()
            let records = await BrowserJar.store.dataRecords(ofTypes: types)
            let mine = records.filter { matches($0.displayName) }
            if !mine.isEmpty { await BrowserJar.store.removeData(ofTypes: types, for: mine) }
        },
        removeAllData: @escaping @MainActor @Sendable () async -> Void = {
            await BrowserJar.store.removeData(ofTypes: WKWebsiteDataStore.allWebsiteDataTypes(), modifiedSince: .distantPast)
        }
    ) {
        self.defaults = defaults
        self.timeout = timeout
        self.fetchCookieHosts = fetchCookieHosts
        self.removeHostData = removeHostData
        self.removeAllData = removeAllData
        sites = Set(defaults.stringArray(forKey: "browser.sites") ?? [])
        trustedSites = Set(defaults.stringArray(forKey: "browser.trusted") ?? [])
    }

    func add(_ host: String) {
        sites.insert(host)
        defaults.set(sites.sorted(), forKey: "browser.sites")
    }
    func remove(_ host: String) {
        sites.remove(host)
        defaults.set(sites.sorted(), forKey: "browser.sites")
    }
    func trusted(_ host: String) -> Bool {
        SiteList.allows(trustedSites, host.components(separatedBy: ":").first ?? host)
    }
    func trust(_ host: String) {
        trustedSites.insert(host.components(separatedBy: ":").first ?? host)
        defaults.set(trustedSites.sorted(), forKey: "browser.trusted")
    }
    func untrust(_ host: String) {
        trustedSites.remove(host.components(separatedBy: ":").first ?? host)
        defaults.set(trustedSites.sorted(), forKey: "browser.trusted")
    }

    nonisolated private static func fits(_ host: String, _ name: String) -> Bool {
        let h = host.lowercased().trimmingCharacters(in: CharacterSet(charactersIn: "."))
        let n = name.lowercased().trimmingCharacters(in: CharacterSet(charactersIn: "."))
        return !h.isEmpty && !n.isEmpty && (n == h || n.hasSuffix("." + h))
    }

    /// Whether the jar holds any cookie for `host`. iOS can say whether a cookie exists, not whether it is a real session.
    func hasCookies(_ host: String) async -> Bool {
        let fetch = fetchCookieHosts
        let names = await BrowserJar.bounded(within: timeout, fallback: []) { await fetch() }
        return names.contains { Self.fits(host, $0) }
    }

    /// Hosts for which the agent's browser holds cookies, sorted, host only.
    func signedInSites() async -> [String] {
        let fetch = fetchCookieHosts
        let raw = await BrowserJar.bounded(within: timeout, fallback: []) { await fetch() }
        let names = raw.map { $0.lowercased().trimmingCharacters(in: CharacterSet(charactersIn: ".")) }
        return Array(Set(names.filter { !$0.isEmpty })).sorted()
    }

    func signOut(_ host: String) async {
        let remove = removeHostData
        await BrowserJar.bounded(within: timeout, fallback: ()) {
            await remove { Self.fits(host, $0) }
        }
    }

    func clearAll() async {
        let removeAll = removeAllData
        await BrowserJar.bounded(within: timeout, fallback: ()) { await removeAll() }
    }
}
