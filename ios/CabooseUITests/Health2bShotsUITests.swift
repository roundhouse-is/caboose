import XCTest

/// Pictures of round 2b screens, light and dark, normal and largest text.
final class Health2bShotsUITests: ScreenTest {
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

    private func scrollSheetToEnd(_ buttonLabel: String) {
        let scroll = app.scrollViews.firstMatch
        let btn = scroll.buttons[buttonLabel].firstMatch
        for _ in 0..<10 {
            if btn.exists && btn.isHittable && btn.frame.maxY < app.frame.height - 20 { break }
            if scroll.exists { scroll.swipeUp() } else { app.swipeUp() }
        }
        XCTAssertTrue(btn.waitForExistence(timeout: 4), "\(buttonLabel) not found after scrolling")
        XCTAssertTrue(btn.isHittable, "\(buttonLabel) not hittable after scrolling")
    }

    private func run2b1(theme: String, size: String) {
        let tag = "\(theme)-\(size)"

        launch("order-form", theme: theme, size: size)
        XCTAssertTrue(app.buttons["Open the form"].waitForExistence(timeout: patience))
        shot("ios-order-form-\(tag)")
        if theme == "light" && size == "largest" {
            scrollSheetToEnd("I ordered")
            shot("ios-order-form-light-largest-end")
        }

        launch("order-mail", theme: theme, size: size)
        XCTAssertTrue(app.buttons["Write to the practice"].waitForExistence(timeout: patience))
        shot("ios-order-mail-\(tag)")
        if theme == "light" && size == "largest" {
            scrollSheetToEnd("I ordered")
            shot("ios-order-mail-light-largest-end")
        }

        launch("order-mail-draft", theme: theme, size: size)
        XCTAssertTrue(app.staticTexts["Send this mail?"].waitForExistence(timeout: patience))
        shot("ios-order-mail-draft-\(tag)")
    }

    func test2b1LightNormal() { run2b1(theme: "light", size: "normal") }
    func test2b1DarkNormal() { run2b1(theme: "dark", size: "normal") }
    func test2b1LightLargest() { run2b1(theme: "light", size: "largest") }
    func test2b1DarkLargest() { run2b1(theme: "dark", size: "largest") }
}
