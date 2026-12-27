import XCTest

/// Pictures of About me in light and dark, at normal and largest text, with nothing, a few and many things.
final class AboutMeShotsUITests: ScreenTest {
    private func shot(_ name: String) { let a = XCTAttachment(screenshot: XCUIScreen.main.screenshot()); a.name = name; a.lifetime = .keepAlways; add(a) }
    private func launch(_ size: String, _ seed: String, undo: String = "40") {
        app.terminate()
        XCUIDevice.shared.appearance = .light
        app.launchArguments = textSize(size)
        app.launchEnvironment = ["CABOOSE_FRESH": "1", "CABOOSE_UNDO_SECONDS": undo, "CABOOSE_SEED_THEME": "light", "CABOOSE_SEED_SHELL": seed, "CABOOSE_SERVER_URL": server.url]
        app.launch()
        reach("About me").tap()
        seen("Also here", orScroll: true)
    }
    private func seen(_ text: String, orScroll: Bool) {
        let e = app.staticTexts[text].firstMatch
        for _ in 0..<8 where !e.waitForExistence(timeout: 2) { app.swipeUp() }
        for _ in 0..<8 { app.swipeDown() }
    }
    private func reach(_ start: String) -> XCUIElement {
        let b = button(start)
        _ = b.waitForExistence(timeout: 5)
        // One that only begins at the lower edge counts as hittable, and a tap on it goes beside it.
        for _ in 0..<12 where !b.exists || !b.isHittable || b.frame.midY > app.frame.height - 60 { app.swipeUp(velocity: .slow) }
        XCTAssert(b.exists, start)
        return b
    }
    private func close() { app.buttons["Close"].firstMatch.tap() }
    /// What was counted from trips and bills, and the line under an answer.
    private func counted(_ size: String) {
        launch(size, "aboutmefound")
        lightAndDark { shot("new-bill-\($0)-\(size)") }
        reach("You pay Tonwelle").tap(); seen("How much does it count?")
        lightAndDark { shot("found-bill-\($0)-\(size)") }
        app.swipeUp(); lightAndDark { shot("found-bill-end-\($0)-\(size)") }
        close(); reach("Keep").tap()
        app.navigationBars.buttons.firstMatch.tap(); for _ in 0..<4 { app.swipeDown() }
        reach("About me").tap(); XCTAssert(button("Trains to Kornmark").waitForExistence(timeout: patience))
        lightAndDark { shot("new-ticket-\($0)-\(size)") }
        reach("Trains to Kornmark").tap(); seen("How much does it count?")
        lightAndDark { shot("found-ticket-\($0)-\(size)") }
        close(); app.buttons["More for About me"].firstMatch.tap(); seen("What Caboose may keep")
        lightAndDark { shot("menu-counts-\($0)-\(size)") }
        launch(size, "aboutmefoundchat")
        for _ in 0..<6 { app.swipeDown() }
        lightAndDark { shot("found-all-\($0)-\(size)") }
        app.navigationBars.buttons.firstMatch.tap()
        reach("Train to Kornmark").tap(); XCTAssert(button("From About me").waitForExistence(timeout: patience))
        lightAndDark { ground(isDark: $0 == "dark"); shot("answer-\($0)-\(size)") }
        reach("From About me").tap(); seen("went to your server", part: true)
        lightAndDark { ground(isDark: $0 == "dark"); shot("went-\($0)-\(size)") }
        // What counts always stays when nothing is counted any more.
        launch(size, "aboutmefoundchat", undo: "2")
        reach("You pay Tonwelle").tap(); reach("Always").tap()
        if app.buttons["Close"].exists { close() }
        app.buttons["More for About me"].firstMatch.tap(); reach("Only what comes up in chats").tap()
        if app.buttons["Close"].exists { close() }
        // On About me the line stays until it is swiped away.
        let undo = app.buttons["Undo"].firstMatch
        if undo.waitForExistence(timeout: 2) { undo.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5)).press(forDuration: 0.05, thenDragTo: undo.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 3))) }
        XCTAssert(undo.waitForNonExistence(timeout: patience))
        for _ in 0..<6 { app.swipeDown() }
        reach("You pay Tonwelle"); lightAndDark { shot("stopped-\($0)-\(size)") }
        reach("You pay Tonwelle").tap(); seen("Counted until", part: true)
        lightAndDark { ground(isDark: $0 == "dark"); shot("stopped-bill-\($0)-\(size)") }
    }
    func testCountedNormal() { counted("normal") }
    func testCountedLargest() { counted("largest") }
    private func tour(_ size: String) {
        launch(size, "aboutme0")
        lightAndDark { shot("0-empty-\($0)-\(size)") }
        reach("Tell Caboose something").tap(); XCTAssert(app.buttons["Save"].waitForExistence(timeout: patience))
        lightAndDark { shot("0-write-\($0)-\(size)") }
        launch(size, "aboutme1")
        lightAndDark { shot("1-main-\($0)-\(size)") }
        launch(size, "aboutme")
        lightAndDark { shot("5-main-\($0)-\(size)") }
        reach("Not for me"); app.swipeUp()
        lightAndDark { shot("5-end-\($0)-\(size)") }
        reach("Not for me").tap(); seen("Caboose does not use these")
        lightAndDark { shot("not-for-me-\($0)-\(size)") }
        app.navigationBars.buttons.firstMatch.tap()
        for _ in 0..<8 { app.swipeDown() }
        reach("Eats no meat").tap(); seen("How much does it count?")
        lightAndDark { shot("thing-\($0)-\(size)") }
        if size == "largest" { app.swipeUp(); lightAndDark { shot("thing-end-\($0)-\(size)") } }
        reach("Change").tap(); seen("What is right?")
        lightAndDark { shot("change-\($0)-\(size)") }
        app.swipeDown(velocity: .fast); if app.staticTexts["What is right?"].exists { app.buttons["Close"].firstMatch.tap() }
        reach("Take it out").tap(); XCTAssert(app.buttons["Undo"].waitForExistence(timeout: patience))
        lightAndDark { shot("undo-\($0)-\(size)") }
        for _ in 0..<8 { app.swipeDown() }
        reach("Likes night trains").tap(); seen("How much does it count?")
        lightAndDark { shot("thing-long-\($0)-\(size)") }
        reach("Never").tap()
        lightAndDark { shot("undo-never-\($0)-\(size)") }
        app.buttons["More for About me"].firstMatch.tap(); seen("What Caboose may keep")
        lightAndDark { shot("menu-\($0)-\(size)") }
        reach("Delete everything").tap(); seen("Your chats stay", part: true)
        lightAndDark { shot("delete-all-\($0)-\(size)") }
        launch(size, "aboutme")
        app.buttons["More for About me"].firstMatch.tap()
        reach("Nothing").tap(); close(); seen("About me is off")
        lightAndDark { shot("off-\($0)-\(size)") }
        launch(size, "aboutmemem")
        lightAndDark { shot("mem-\($0)-\(size)") }
        for n in ["25", "300"] {
            launch(size, "aboutme" + n)
            lightAndDark { shot("\(n)-main-\($0)-\(size)") }
        }
        reach("Show all").tap(); _ = button("Takes the train").waitForExistence(timeout: patience)
        lightAndDark { shot("300-topic-\($0)-\(size)") }
    }
    private func seen(_ text: String, part: Bool) { XCTAssert(app.staticTexts.matching(NSPredicate(format: "label CONTAINS %@", text)).firstMatch.waitForExistence(timeout: patience), text) }
    func testNormal() { tour("normal") }
    func testLargest() { tour("largest") }
}
