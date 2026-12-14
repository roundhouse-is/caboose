import Foundation
import Testing

struct ManifestTests {
    /// App Store Connect refuses an app that uses the preferences without saying why.
    @Test func thePrivacyManifestIsInEachProgram() throws {
        let app = Bundle.main.bundleURL
        for at in [app, app.appending(path: "PlugIns/Share.appex"), app.appending(path: "PlugIns/Widgets.appex")] {
            let plist = try PropertyListSerialization.propertyList(from: Data(contentsOf: at.appending(path: "PrivacyInfo.xcprivacy")), format: nil) as? [String: Any]
            let used = plist?["NSPrivacyAccessedAPITypes"] as? [[String: Any]]
            #expect(used?.compactMap { $0["NSPrivacyAccessedAPIType"] as? String } == ["UserDefaults", "DiskSpace", "FileTimestamp"].map { "NSPrivacyAccessedAPICategory\($0)" })
            #expect(plist?["NSPrivacyTracking"] as? Bool == false)
        }
    }
    /// Without the first, iOS stops Live when the screen goes off. The others are of the timetable.
    @Test func whatCabooseMayDoInTheBackground() {
        #expect(Set(Bundle.main.object(forInfoDictionaryKey: "UIBackgroundModes") as? [String] ?? []) == ["audio", "fetch", "processing"])
    }
    /// One question of iOS stands for the camera in a chat and for the one in Live.
    @Test func theCameraQuestionNamesBothUses() throws {
        let asks = try #require(Bundle.main.object(forInfoDictionaryKey: "NSCameraUsageDescription") as? String)
        #expect(asks.contains("pages you photograph") && asks.contains("Live") && asks.contains("your server"))
    }
}
