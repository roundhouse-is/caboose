import XCTest

/// Pictures of round 2c.1 mail step, light and dark, normal and largest text.
final class Health2c1ShotsUITests: ScreenTest {
    private var folder: URL {
        let path = ProcessInfo.processInfo.environment["SHOTS_DIR"] ?? FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0].appending(path: "health2b-iphone-shots").path
        let url = URL(filePath: path, directoryHint: .isDirectory)
        try? FileManager.default.createDirectory(at: url, withIntermediateDirectories: true)
        return url
    }

    private func shot(_ name: String) {
        let image = XCUIScreen.main.screenshot()
        let a = XCTAttachment(screenshot: image); a.name = name; a.lifetime = .keepAlways; add(a)
        try? image.pngRepresentation.write(to: folder.appending(path: "\(name).png"))
    }

    private func launch(_ seed: String, theme: String, size: String, region: String = "DE") {
        app.terminate()
        XCUIDevice.shared.appearance = theme == "dark" ? .dark : .light
        app.launchArguments = ["-UIPreferredContentSizeCategoryName", size == "largest" ? "UICTContentSizeCategoryAccessibilityXXXL" : "UICTContentSizeCategoryL"]
        app.launchEnvironment = [
            "CABOOSE_FRESH": "1", "CABOOSE_UNDO_SECONDS": "15",
            "CABOOSE_SEED_HEALTH": seed, "CABOOSE_SEED_THEME": theme, "CABOOSE_SEED_REGION": region,
        ]
        app.launch()
    }

    private func run2c1(theme: String, size: String) {
        let tag = "\(theme)-\(size)"
        launch("mail-step", theme: theme, size: size)
        XCTAssertTrue(app.staticTexts["Look in your mail too?"].waitForExistence(timeout: patience))
        shot("ios-mail-step-\(tag)")
    }

    func test2c1LightNormal() { run2c1(theme: "light", size: "normal") }
    func test2c1DarkNormal() { run2c1(theme: "dark", size: "normal") }
    func test2c1LightLargest() { run2c1(theme: "light", size: "largest") }
    func test2c1DarkLargest() { run2c1(theme: "dark", size: "largest") }
}
