import Foundation
import Testing

struct ManifestTests {
    /// App Store Connect refuses an app that uses the preferences without saying why.
    @Test func thePrivacyManifestIsInTheAppAndInTheShareExtension() throws {
        let app = Bundle.main.bundleURL
        for at in [app, app.appending(path: "PlugIns/Share.appex")] {
            let plist = try PropertyListSerialization.propertyList(from: Data(contentsOf: at.appending(path: "PrivacyInfo.xcprivacy")), format: nil) as? [String: Any]
            let used = plist?["NSPrivacyAccessedAPITypes"] as? [[String: Any]]
            #expect(used?.compactMap { $0["NSPrivacyAccessedAPIType"] as? String } == ["UserDefaults", "DiskSpace", "FileTimestamp"].map { "NSPrivacyAccessedAPICategory\($0)" })
            #expect(plist?["NSPrivacyTracking"] as? Bool == false)
        }
    }
}
