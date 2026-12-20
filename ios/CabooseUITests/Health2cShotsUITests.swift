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
            "CABOOSE_LOCK": "off",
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

/// Pictures of round 2c.2 someone else's health folder, light and dark, normal and largest text.
final class Health2c2ShotsUITests: ScreenTest {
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

    private func launch(_ seed: String, theme: String, size: String, region: String = "DE", lock: String = "off") {
        app.terminate()
        XCUIDevice.shared.appearance = theme == "dark" ? .dark : .light
        app.launchArguments = ["-UIPreferredContentSizeCategoryName", size == "largest" ? "UICTContentSizeCategoryAccessibilityXXXL" : "UICTContentSizeCategoryL"]
        app.launchEnvironment = [
            "CABOOSE_FRESH": "1", "CABOOSE_UNDO_SECONDS": "15",
            "CABOOSE_SEED_HEALTH": seed, "CABOOSE_SEED_THEME": theme, "CABOOSE_SEED_REGION": region,
            "CABOOSE_LOCK": lock,
        ]
        app.launch()
    }

    private func scrollToButton(_ buttonLabel: String) {
        let scroll = app.scrollViews.firstMatch
        let btn = scroll.buttons[buttonLabel].firstMatch
        for _ in 0..<10 {
            if btn.exists && btn.isHittable && btn.frame.maxY < app.frame.height - 20 { break }
            if scroll.exists { scroll.swipeUp() } else { app.swipeUp() }
        }
        XCTAssertTrue(btn.waitForExistence(timeout: 4), "\(buttonLabel) not found after scrolling")
        XCTAssertTrue(btn.isHittable, "\(buttonLabel) not hittable after scrolling")
    }

    private func run2c2(theme: String, size: String) {
        let tag = "\(theme)-\(size)"
        launch("someone-start", theme: theme, size: size)
        let row = app.buttons.matching(NSPredicate(format: "label CONTAINS[c] %@", "someone else")).firstMatch
        XCTAssertTrue(row.waitForExistence(timeout: patience))
        shot("ios-someone-start-\(tag)")

        launch("someone-whose", theme: theme, size: size, lock: "none")
        XCTAssertTrue(app.staticTexts["Whose health is it?"].waitForExistence(timeout: patience))
        shot("ios-someone-whose-\(tag)")
        if theme == "light" && size == "largest" {
            scrollToButton("Start")
            shot("ios-someone-whose-light-largest-end")
        }

        launch("someone-order", theme: theme, size: size)
        XCTAssertTrue(app.staticTexts["Say whose prescription it is: their name and date of birth."].waitForExistence(timeout: patience))
        shot("ios-someone-order-\(tag)")
        if theme == "light" && size == "largest" {
            scrollToButton("I ordered")
            shot("ios-someone-order-light-largest-end")
        }

        launch("new-step1-ready", theme: theme, size: size)
        XCTAssertTrue(app.staticTexts["STEP 1 OF 3"].waitForExistence(timeout: patience) || app.staticTexts["Step 1 of 3"].waitForExistence(timeout: 2))
        shot("ios-new-step1-ready-\(tag)")

        launch("new-step2", theme: theme, size: size)
        XCTAssertTrue(app.staticTexts["Fastmail"].waitForExistence(timeout: patience))
        shot("ios-new-step2-\(tag)")

        launch("new-step3", theme: theme, size: size)
        XCTAssertTrue(app.staticTexts["How far back?"].waitForExistence(timeout: patience) || app.staticTexts["HOW FAR BACK?"].waitForExistence(timeout: 2))
        shot("ios-new-step3-\(tag)")
    }

    func test2c2LightNormal() { run2c2(theme: "light", size: "normal") }
    func test2c2DarkNormal() { run2c2(theme: "dark", size: "normal") }
    func test2c2LightLargest() { run2c2(theme: "light", size: "largest") }
    func test2c2DarkLargest() { run2c2(theme: "dark", size: "largest") }
}
