import XCTest

/// Pictures of every round 1 lock screen and state, light and dark, normal and largest text.
final class HealthLockShotsUITests: ScreenTest {
    private var folder: URL {
        let path = ProcessInfo.processInfo.environment["SHOTS_DIR"] ?? FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0].appending(path: "health1-iphone-shots").path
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
        for _ in 0..<12 {
            if e.exists && e.frame.minY > 70 && e.frame.maxY < app.frame.height - 70 { return }
            app.swipeUp()
        }
        XCTAssert(e.exists, "\(text) is not on the screen")
    }

    private func launch(_ seed: String, lock: String, theme: String, size: String) {
        app.terminate()
        XCUIDevice.shared.appearance = theme == "dark" ? .dark : .light
        app.launchArguments = ["-UIPreferredContentSizeCategoryName", size == "largest" ? "UICTContentSizeCategoryAccessibilityXXXL" : "UICTContentSizeCategoryL"]
        app.launchEnvironment = [
            "CABOOSE_FRESH": "1", "CABOOSE_UNDO_SECONDS": "15",
            "CABOOSE_SEED_HEALTH": seed, "CABOOSE_SEED_THEME": theme, "CABOOSE_SEED_REGION": "DE",
            "CABOOSE_LOCK": lock,
        ]
        app.launch()
    }

    private func settingsLock(_ state: String, theme: String, size: String, name: String) {
        launch("locked", lock: state, theme: theme, size: size)
        let settings = app.buttons["Settings"].firstMatch
        XCTAssert(settings.waitForExistence(timeout: patience), "Settings is not on the screen")
        settings.tap()
        // The lock section is the Lock page, a row of Settings since Tools moved into Settings.
        let row = app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Lock")).firstMatch
        XCTAssert(row.waitForExistence(timeout: patience), "Settings has no Lock row")
        row.tap()
        let label = state == "on" ? "On" : state == "off" ? "Off" : "No screen lock"
        let stateText = app.staticTexts["Lock: \(label)"].firstMatch
        for _ in 0..<40 {
            if stateText.exists {
                let y = stateText.frame.minY, height = app.frame.height
                if y <= 300 { break }
                let target: CGFloat = y > 300 ? 250 : 260
                let amount = min(0.32, max(0.04, abs(y - target) / height + 0.02))
                drag(y > 300 ? amount : -amount)
            } else {
                drag(0.25)
            }
        }
        XCTAssert(stateText.exists, "The lock section is not on the screen")
        if state == "none" {
            seen("Open settings")
            XCTAssertFalse(app.switches["Ask for the screen lock"].exists, "The switch is hidden without a screen lock")
        } else {
            seen("Ask for the screen lock")
        }
        shot(name)
    }

    private func drag(_ amount: CGFloat) {
        let from = app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5 + amount / 2))
        let to = app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5 - amount / 2))
        from.press(forDuration: 0.05, thenDragTo: to)
    }

    private func run(theme: String, size: String) {
        let tag = "\(theme)-\(size)"

        launch("locked-page", lock: "on", theme: theme, size: size)
        seen("Your health is locked")
        seen("Unlock")
        shot("locked-page-\(tag)")

        launch("locked-chat", lock: "on", theme: theme, size: size)
        seen("This chat is locked with Your health.")
        shot("locked-chat-\(tag)")

        launch("locked-explain-list", lock: "on", theme: theme, size: size)
        reach("Explain: locked report")
        shot("chats-list-locked-\(tag)")

        launch("locked", lock: "on", theme: theme, size: size)
        // Its order row stands in Your turn, so Chats leaves the folder to All folders.
        reach("All folders")
        app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "All folders")).firstMatch.tap()
        reach("Your health, locked")
        shot("shelf-locked-\(tag)")

        launch("card", lock: "on", theme: theme, size: size)
        reach("Your health asks for your screen lock. Change it in Settings, Lock.")
        shot("start-lock-on-\(tag)")

        launch("card", lock: "off", theme: theme, size: size)
        reach("Your health")
        seen("Start")
        shot("start-lock-off-\(tag)")

        launch("card", lock: "none", theme: theme, size: size)
        reach("Set a screen lock on this phone to lock your health.")
        reach("Open settings")
        shot("start-no-lock-\(tag)")

        settingsLock("on", theme: theme, size: size, name: "settings-lock-on-\(tag)")
        settingsLock("off", theme: theme, size: size, name: "settings-lock-off-\(tag)")
        settingsLock("none", theme: theme, size: size, name: "settings-no-lock-\(tag)")

        launch("locked-page", lock: "on", theme: theme, size: size)
        seen("Your health is locked")
        XCUIDevice.shared.press(.home)
        let cover = app.otherElements["lock-cover"]
        XCTAssertTrue(cover.waitForExistence(timeout: patience), "The cover is not over the window")
        let spring = XCUIApplication(bundleIdentifier: "com.apple.springboard")
        let start = spring.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.995))
        let end = spring.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.55))
        start.press(forDuration: 0.1, thenDragTo: end, withVelocity: .slow, thenHoldForDuration: 0.6)
        shot("cover-\(tag)")
        app.activate()
    }

    func testLightNormal() { run(theme: "light", size: "normal") }
    func testDarkNormal() { run(theme: "dark", size: "normal") }
    func testLightLargest() { run(theme: "light", size: "largest") }
    func testDarkLargest() { run(theme: "dark", size: "largest") }
}
