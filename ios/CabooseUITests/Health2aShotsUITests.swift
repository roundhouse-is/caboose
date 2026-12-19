import XCTest

/// Pictures of round 2a and the changed health screens, light and dark, normal and largest text.
final class Health2aShotsUITests: ScreenTest {
    private var folder: URL {
        let path = ProcessInfo.processInfo.environment["SHOTS_DIR"] ?? FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0].appending(path: "health2a-iphone-shots").path
        let url = URL(filePath: path, directoryHint: .isDirectory)
        try? FileManager.default.createDirectory(at: url, withIntermediateDirectories: true)
        return url
    }

    private func shot(_ name: String) {
        let image = XCUIScreen.main.screenshot()
        let a = XCTAttachment(screenshot: image); a.name = name; a.lifetime = .keepAlways; add(a)
        try? image.pngRepresentation.write(to: folder.appending(path: "\(name).png"))
    }

    private func reach(_ text: String) {
        let e = app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS %@", text)).firstMatch
        for _ in 0..<14 {
            if e.exists && e.frame.maxY > 160 && (e.frame.minY < app.frame.height - 250 || e.frame.maxY < app.frame.height - 90) { return }
            app.swipeUp()
        }
        XCTAssert(e.exists, "\(text) is not on the screen")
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

    private func run(theme: String, size: String) {
        let tag = "\(theme)-\(size)"

        launch("practice", theme: theme, size: size)
        reach("The practice")
        reach("Flu jabs: ask at the desk")
        shot("practice-part-\(tag)")

        launch("practice-find", theme: theme, size: size)
        XCTAssertTrue(app.staticTexts["Praxis am Beispielplatz"].waitForExistence(timeout: patience))
        shot("practice-find-results-\(tag)")
        let one = app.buttons["This one Praxis Beispiel"].firstMatch
        if one.waitForExistence(timeout: patience) { one.tap() }
        seen("Use this page")
        shot("practice-find-page-\(tag)")

        launch("practice-card", theme: theme, size: size)
        seen("How it takes repeat orders")
        shot("practice-card-\(tag)")

        launch("order", theme: theme, size: size)
        XCTAssertTrue(app.buttons["Copy"].waitForExistence(timeout: patience))
        shot("order-sheet-\(tag)")

        launch("medicine", theme: theme, size: size)
        XCTAssertTrue(app.buttons["Save changes"].waitForExistence(timeout: patience))
        shot("medicine-editor-\(tag)")
        for _ in 0..<6 { app.swipeUp() }
        shot("medicine-editor-end-\(tag)")

        launch("page", theme: theme, size: size, region: "DE")
        reach("Pick up by")
        shot("medicine-collect-\(tag)")
    }

    func testLightNormal() { run(theme: "light", size: "normal") }
    func testDarkNormal() { run(theme: "dark", size: "normal") }
    func testLightLargest() { run(theme: "light", size: "largest") }
    func testDarkLargest() { run(theme: "dark", size: "largest") }
}
