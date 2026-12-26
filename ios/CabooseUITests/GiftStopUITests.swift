import XCTest

/// A gift row in Your turn: its menu stops the person for good with Undo, and Gift ideas opens a chat with the question. Invented data.
final class GiftStopUITests: ScreenTest {
    private var shotsFolder: URL {
        let url = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0]
            .appending(path: "gift-shots", directoryHint: .isDirectory)
        try? FileManager.default.createDirectory(at: url, withIntermediateDirectories: true)
        return url
    }

    private func shot(_ name: String) {
        try? XCUIScreen.main.screenshot().pngRepresentation.write(to: shotsFolder.appending(path: "\(name).png"))
    }

    /// Launched light, as main's shot tests are; `lightAndDark` switches the look in place.
    private func launchSeed(_ seed: String, large: Bool = false) {
        XCUIDevice.shared.appearance = .light
        app.launchEnvironment["CABOOSE_FRESH"] = "1"
        app.launchEnvironment["CABOOSE_SEED_SHOP"] = seed
        app.launchEnvironment["CABOOSE_SEED_THEME"] = "light"
        app.launchArguments = textSize(large ? "largest" : "normal")
        app.launch()
    }

    private func text(_ label: String) -> XCUIElement {
        app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS %@", label)).firstMatch
    }

    /// The gift is some days ahead, so its row is under Later, which opens with a tap.
    private func openLater() {
        let later = app.buttons.matching(NSPredicate(format: "label BEGINSWITH 'Later, '")).firstMatch
        XCTAssert(later.waitForExistence(timeout: patience), "Later is not in Your turn")
        if later.value as? String == "Closed" { later.tap() }
    }

    private func openMenu() {
        openLater()
        let title = app.staticTexts.matching(NSPredicate(format: "label BEGINSWITH %@", "A gift: Mia's birthday")).firstMatch
        XCTAssert(title.waitForExistence(timeout: patience), "the gift row is not in Your turn")
        title.press(forDuration: 1.0)
        XCTAssert(app.buttons["No gifts for Mia"].waitForExistence(timeout: patience), "the row menu has no stop")
    }

    func testNoGiftsForMiaFromTheRowMenuEndsTheRowForGood() {
        launchSeed("gift_turn")
        openMenu()
        app.buttons["No gifts for Mia"].tap()
        seen("No more gift reminders for Mia")
        XCTAssert(app.staticTexts.matching(NSPredicate(format: "label BEGINSWITH %@", "A gift: Mia's birthday")).firstMatch.waitForNonExistence(timeout: patience),
                  "the stopped row is still in Your turn")
    }

    func testGiftIdeasOpensAChatWithTheQuestion() {
        launchSeed("gift_turn")
        openLater()
        seen("A gift: Mia's birthday")
        let ideas = app.buttons["Gift ideas"].firstMatch
        XCTAssert(ideas.waitForExistence(timeout: patience), "Gift ideas is not on the row")
        ideas.tap()
        seen("Gift ideas for ")
    }

    private func shots(large: Bool) {
        let size = large ? "largest" : "normal"
        launchSeed("gift_turn", large: large)
        lightAndDark { look in
            openMenu()
            shot("iphone-gift-menu-\(look)-\(size)")
            // Closes the menu before the look changes: a tap beside it lands on its backdrop and does nothing else.
            app.coordinate(withNormalizedOffset: CGVector(dx: 0.03, dy: 0.5)).tap()
            XCTAssert(app.buttons["No gifts for Mia"].waitForNonExistence(timeout: patience), "the row menu did not close")
        }
        launchSeed("gift_stopped", large: large)
        seen("Calendars for birthdays")
        // At the largest text the list starts below the screen, and a Form makes its rows only when they come near.
        let heading = text("No reminders for")
        for _ in 0..<8 { if heading.exists, heading.isHittable, heading.frame.minY < app.frame.height * 0.4 { break }; app.swipeUp() }
        XCTAssert(heading.exists, "No reminders for is not in Settings")
        lightAndDark { shot("iphone-gift-stopped-\($0)-\(size)") }
    }

    func testShotsNormal() { shots(large: false) }
    func testShotsLargest() { shots(large: true) }
}
