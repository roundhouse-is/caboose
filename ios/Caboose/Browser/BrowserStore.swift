import Foundation
import Observation
import WebKit

/// The agent browser's own cookie jar. It is persistent and separate from `DrawnPage`'s store in memory, and its folder is kept out of backups.
enum BrowserJar {
    private static let identifier = UUID(uuidString: "7E3B6A9C-4A0D-4B3E-9D7C-0C0A3A2B1F10")!
    static let store: WKWebsiteDataStore = WKWebsiteDataStore(forIdentifier: identifier)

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
    private(set) var sites: Set<String>
    private(set) var trustedSites: Set<String>

    init(defaults: UserDefaults = .standard) {
        self.defaults = defaults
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

    private func fits(_ host: String, _ name: String) -> Bool {
        let h = host.lowercased().trimmingCharacters(in: CharacterSet(charactersIn: "."))
        let n = name.lowercased().trimmingCharacters(in: CharacterSet(charactersIn: "."))
        return !h.isEmpty && !n.isEmpty && (n == h || n.hasSuffix("." + h))
    }

    /// Whether the jar holds any cookie for `host`. iOS can say whether a cookie exists, not whether it is a real session.
    func hasCookies(_ host: String) async -> Bool {
        let records = (try? await BrowserJar.store.dataRecords(ofTypes: [WKWebsiteDataTypeCookies])) ?? []
        return records.contains { fits(host, $0.displayName) }
    }

    /// Hosts for which the agent's browser holds cookies, sorted, host only.
    func signedInSites() async -> [String] {
        let records = (try? await BrowserJar.store.dataRecords(ofTypes: [WKWebsiteDataTypeCookies])) ?? []
        let names = records.map { $0.displayName.lowercased().trimmingCharacters(in: CharacterSet(charactersIn: ".")) }
        return Array(Set(names.filter { !$0.isEmpty })).sorted()
    }

    func signOut(_ host: String) async {
        let records = (try? await BrowserJar.store.dataRecords(ofTypes: WKWebsiteDataStore.allWebsiteDataTypes())) ?? []
        let mine = records.filter { fits(host, $0.displayName) }
        if !mine.isEmpty { await BrowserJar.store.removeData(ofTypes: WKWebsiteDataStore.allWebsiteDataTypes(), for: mine) }
    }

    func clearAll() async {
        await BrowserJar.store.removeData(ofTypes: WKWebsiteDataStore.allWebsiteDataTypes(), modifiedSince: .distantPast)
    }
}
