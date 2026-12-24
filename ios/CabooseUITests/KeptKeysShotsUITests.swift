import XCTest

/// The pages that name a saved key while the Keychain does not open, and a field with a wrongly copied key, light and dark, normal and largest text.
final class KeptKeysShotsUITests: ScreenTest {
    private func shot(_ name: String) {
        let image = XCUIScreen.main.screenshot()
        let a = XCTAttachment(screenshot: image); a.name = name; a.lifetime = .keepAlways; add(a)
        let folder = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0].appending(path: "kept-keys-shots", directoryHint: .isDirectory)
        try? FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        try? image.pngRepresentation.write(to: folder.appending(path: "\(name).png"))
    }
    private func both(_ page: String, _ size: String) { lightAndDark { shot("ios-\(page)-\($0)-\(size)") } }
    private func back() { app.buttons["BackButton"].firstMatch.tap() }

    private func shut(_ size: String) {
        app.launchArguments += textSize(size)
        open()
        app.terminate()
        app.launchEnvironment["CABOOSE_FRESH"] = nil
        app.launchEnvironment["CABOOSE_KEYCHAIN_SHUT"] = "1"
        open(); openSettings()
        both("settings", size)
        tap("Backup")
        for _ in 0..<6 where !button("Passphrase").isHittable { app.swipeUp() }
        seen("Does not open now"); both("backup", size)
        back()
        tap("Connections"); seen("cannot open the saved"); both("connections", size)
        app.swipeUp(); both("connections2", size); app.swipeDown()
        tap("Brave"); seen("Web search"); both("search", size)
        tap("Brave"); seen("Paste key"); both("brave", size)
    }
    func testShutNormal() { shut("normal") }
    func testShutLargest() { shut("largest") }

    private func badKey(_ size: String) {
        app.launchArguments += textSize(size)
        open(); openSettings()
        tap("Connections"); tap("On this phone")
        write("https://mem.example.org", into: app.textFields["Address"])
        let key = app.secureTextFields["Key"].firstMatch
        focus(key); key.typeText("sk-live-abc\u{2026}xyz\n")
        let save = button("Save and check")
        if save.exists, save.isHittable { save.tap() }
        seen("does not belong there"); both("badkey", size)
    }
    func testBadKeyNormal() { badKey("normal") }
    func testBadKeyLargest() { badKey("largest") }
}
