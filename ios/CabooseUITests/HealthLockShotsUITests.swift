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

    private func launch(_ seed: String, lock: String, size: String) {
        app.terminate()
        XCUIDevice.shared.appearance = .light
        app.launchArguments = textSize(size)
        app.launchEnvironment = [
            "CABOOSE_FRESH": "1", "CABOOSE_UNDO_SECONDS": "15",
            "CABOOSE_SEED_HEALTH": seed, "CABOOSE_SEED_THEME": "light", "CABOOSE_SEED_REGION": "DE",
            "CABOOSE_LOCK": lock,
        ]
        app.launch()
    }

    private func settingsLock(_ state: String, size: String, name: String) {
        launch("locked", lock: state, size: size)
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
        lightAndDark { shot("\(name)-\($0)-\(size)") }
    }

    private func drag(_ amount: CGFloat) {
        let from = app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5 + amount / 2))
        let to = app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5 - amount / 2))
        from.press(forDuration: 0.05, thenDragTo: to)
    }

    private func run(size: String) {
        launch("locked-page", lock: "on", size: size)
        seen("Your health is locked")
        seen("Unlock")
        lightAndDark { shot("locked-page-\($0)-\(size)") }

        launch("locked-chat", lock: "on", size: size)
        seen("This chat is locked with Your health.")
        lightAndDark { shot("locked-chat-\($0)-\(size)") }

        launch("locked-answers", lock: "on", size: size)
        seen("What am I allergic to?")
        lightAndDark { shot("chat-answers-\($0)-\(size)") }

        launch("locked-explain-list", lock: "on", size: size)
        reach("Explain: locked report")
        lightAndDark { shot("chats-list-locked-\($0)-\(size)") }

        launch("locked", lock: "on", size: size)
        // Its order row stands in Your turn, so Chats leaves the folder to All folders.
        reach("All folders")
        app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "All folders")).firstMatch.tap()
        reach("Your health, locked")
        lightAndDark { shot("shelf-locked-\($0)-\(size)") }

        launch("card", lock: "on", size: size)
        reach("Your health asks for your screen lock. Change it in Settings, Lock.")
        lightAndDark { shot("start-lock-on-\($0)-\(size)") }

        launch("card", lock: "off", size: size)
        reach("Your health")
        seen("Start")
        lightAndDark { shot("start-lock-off-\($0)-\(size)") }

        launch("card", lock: "none", size: size)
        reach("Set a screen lock on this phone to lock your health.")
        reach("Open settings")
        lightAndDark { shot("start-no-lock-\($0)-\(size)") }

        settingsLock("on", size: size, name: "settings-lock-on")
        settingsLock("off", size: size, name: "settings-lock-off")
        settingsLock("none", size: size, name: "settings-no-lock")

        launch("locked-page", lock: "on", size: size)
        seen("Your health is locked")
        // The app is in the background for this picture, so each look is set while it is in front.
        for look in ["light", "dark"] {
            switchLook(look)
            // From the bottom edge and held in the middle: the app switcher, which shows the cover in place of the page.
            let start = app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.999)), end = app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5))
            start.press(forDuration: 0.05, thenDragTo: end, withVelocity: .slow, thenHoldForDuration: 1)
            let spring = XCUIApplication(bundleIdentifier: "com.apple.springboard")
            XCTAssertTrue(spring.otherElements.matching(NSPredicate(format: "identifier CONTAINS 'AppSwitcher' OR identifier CONTAINS 'card:'")).firstMatch.waitForExistence(timeout: patience), "The app switcher is not open: \(spring.debugDescription.prefix(6000))")
            shot("cover-\(look)-\(size)")
            app.activate()
        }
    }

    /// The Timetable names no medicine, doctor or paper while the lock is shut, for no day.
    private func timetable(size: String) {
        launch("locked-timetable", lock: "on", size: size)
        seen("1 thing today")
        for word in ["clinic", "blood", "Metformin"] {
            XCTAssertFalse(app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS %@", word)).firstMatch.exists, "\(word) is read without the lock")
        }
        lightAndDark { shot("timetable-locked-\($0)-\(size)") }
    }
    func testTimetableNormal() { timetable(size: "normal") }
    func testTimetableLargest() { timetable(size: "largest") }

    func testNormal() { run(size: "normal") }
    func testLargest() { run(size: "largest") }
}
