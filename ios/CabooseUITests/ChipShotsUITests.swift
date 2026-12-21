import XCTest

/// Pictures of chips in an answer, copied and held, light and dark, normal and largest text, for the UX review.
final class ChipShotsUITests: ScreenTest {
    private func shot(_ name: String) {
        let a = XCTAttachment(screenshot: XCUIScreen.main.screenshot()); a.name = name; a.lifetime = .keepAlways; add(a)
    }

    private func tour(_ theme: String, _ size: String) {
        XCUIDevice.shared.appearance = theme == "dark" ? .dark : .light
        app.launchArguments = ["-UIPreferredContentSizeCategoryName", size == "largest" ? "UICTContentSizeCategoryAccessibilityXXXL" : "UICTContentSizeCategoryL"]
        app.launchEnvironment["CABOOSE_SEED_THEME"] = theme
        server.add(.words(Trip.answer))
        open()
        say(Trip.question)
        let train = chip("IC 2417")
        XCTAssert(train.waitForExistence(timeout: patience))
        if app.keyboards.firstMatch.exists { app.swipeDown() }
        let tail = chip("42 Harbour Road")
        for _ in 0..<8 where !(tail.exists && tail.isHittable) { app.swipeUp() }
        settled(tail)
        shot("iphone-chips-\(theme)-\(size)")
        for _ in 0..<8 where !train.isHittable { app.swipeDown() }
        settled(train)
        train.tap()
        let note = app.descendants(matching: .any)["chip-copied"]
        XCTAssert(note.waitForExistence(timeout: patience))
        shot("iphone-copied-\(theme)-\(size)")
        XCTAssert(note.waitForNonExistence(timeout: patience))

        train.press(forDuration: 1.2)
        XCTAssert(app.buttons["Select text"].waitForExistence(timeout: patience))
        settled(app.buttons["Select text"])
        shot("iphone-held-code-\(theme)-\(size)")
        // Over the sheet, which closes on a tap beside it.
        app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.08)).tap()
        // At the largest text the sheet is full height, with nothing beside it: it is pulled down.
        if !app.buttons["Select text"].waitForNonExistence(timeout: 3) {
            app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.12)).press(forDuration: 0.1, thenDragTo: app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.95)))
        }
        XCTAssert(app.buttons["Select text"].waitForNonExistence(timeout: patience))

        for _ in 0..<8 where !(tail.exists && tail.isHittable) { app.swipeUp() }
        tail.press(forDuration: 1.2)
        XCTAssert(app.buttons["Select text"].waitForExistence(timeout: patience))
        settled(app.buttons["Select text"])
        shot("iphone-held-address-\(theme)-\(size)")
    }

    func testLightNormal() { tour("light", "normal") }
    func testDarkNormal() { tour("dark", "normal") }
    func testLightLargest() { tour("light", "largest") }
    func testDarkLargest() { tour("dark", "largest") }
}
