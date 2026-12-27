import XCTest

/// What is taken out of About me can be brought back on every way in: the line with Undo is on the screen when the sheet has gone, above the
/// keyboard and the box of a chat. The same as `AboutMeUndoUiTest` of the Android app. All data is invented.
final class AboutMeUndoUITests: ScreenTest {
    private var size = "normal"
    private var undo: XCUIElement { app.buttons["Undo"].firstMatch }
    /// Light in normal text and dark in the largest are looked at.
    private func shot(_ name: String) {
        let look = size == "normal" ? "light" : "dark"
        switchLook(look)
        let a = XCTAttachment(screenshot: XCUIScreen.main.screenshot()); a.name = "ios-undo-\(name)-\(look)-\(size)"; a.lifetime = .keepAlways; add(a)
    }
    private func launch(_ seed: String, _ size: String = "normal", undo seconds: String = "40", _ more: [String: String] = [:]) {
        self.size = size
        XCUIDevice.shared.appearance = .light
        app.launchArguments = textSize(size)
        app.launchEnvironment = ["CABOOSE_FRESH": "1", "CABOOSE_UNDO_SECONDS": seconds, "CABOOSE_SEED_THEME": "light", "CABOOSE_SEED_SHELL": seed, "CABOOSE_SERVER_URL": server.url].merging(more) { $1 }
        app.launch()
    }
    private func takeOut(_ row: String) {
        tap(row)
        XCTAssert(button("Take it out").waitForExistence(timeout: patience)); tapInSheet("Take it out")
        XCTAssert(button("Take it out").waitForNonExistence(timeout: patience), "the sheet stays")
    }
    /// In the largest text the button stands half under the edge until the sheet is scrolled, and a tap goes to its middle.
    private func tapInSheet(_ name: String) {
        let b = button(name)
        for _ in 0..<4 where b.exists && b.frame.maxY > app.frame.maxY - 20 { app.swipeUp() }
        tap(name)
    }
    /// The line stands free: it can be tapped, and neither the keyboard nor the end of the screen covers it.
    private func offered(_ name: String, _ file: StaticString = #filePath, _ line: UInt = #line) {
        if !undo.waitForExistence(timeout: patience) { shot("missing-\(name)") }
        XCTAssert(undo.exists, "no Undo after \(name)", file: file, line: line)
        settled(undo, file, line); shot(name)
        XCTAssert(undo.isHittable, "Undo is covered after \(name)", file: file, line: line)
        let keys = app.keyboards.firstMatch
        XCTAssertLessThanOrEqual(undo.frame.maxY, keys.exists ? keys.frame.minY : app.frame.maxY - 20, "Undo is not free after \(name)", file: file, line: line)
    }
    private func back(_ row: String) {
        undo.tap()
        XCTAssert(undo.waitForNonExistence(timeout: patience))
        XCTAssert(button(row).waitForExistence(timeout: patience), "\(row) did not come back")
    }

    // MARK: The ways in

    private func page(_ size: String) { launch("aboutme1", size); tap("About me"); takeOut("Eats no meat"); offered("page"); back("Eats no meat") }
    func testOnThePage() { page("normal") }
    func testOnThePageInTheLargestText() { page("largest") }

    private func topic(_ size: String) {
        launch("aboutme25", size); tap("About me"); tap("Show all")
        let row = button("Takes the train to Müller's Café, number 1")
        XCTAssert(row.waitForExistence(timeout: patience)); let name = row.label
        takeOut(name); offered("topic"); back(name)
    }
    func testInATopic() { topic("normal") }
    func testInATopicInTheLargestText() { topic("largest") }

    private func search(_ size: String) {
        launch("aboutme1", size)
        app.searchFields["Search chats, files, About me"].firstMatch.tap(); write("meat")
        takeOut("Eats no meat"); offered("search"); back("Eats no meat")
    }
    func testInTheSearch() { search("normal") }
    func testInTheSearchInTheLargestText() { search("largest") }

    private func chat(_ size: String) {
        launch("aboutmefoundchat", size); tap("Train to Kornmark"); tap("From About me")
        takeOut("Trains after 9:00"); offered("chat")
        undo.tap(); XCTAssert(undo.waitForNonExistence(timeout: patience)); tap("From About me")
        XCTAssert(button("Trains after 9:00").waitForExistence(timeout: patience), "it did not come back")
    }
    func testInAChat() { chat("normal") }
    func testInAChatInTheLargestText() { chat("largest") }

    private func packing(_ size: String) {
        launch("", size, ["CABOOSE_SEED_NAV": "packing", "CABOOSE_SEED_TODAY": "2027-04-10", "CABOOSE_SEED_TIME": "17:38", "CABOOSE_SEED_REGION": "DE", "CABOOSE_LOCK": "off"])
        tap("More for Charger"); tap("Change in About me")
        seen("When is it on the list?"); tapInSheet("Take it out")
        XCTAssert(app.staticTexts["When is it on the list?"].waitForNonExistence(timeout: patience), "the sheet stays")
        offered("packing"); back("More for Charger")
    }
    func testOnThePackingList() { packing("normal") }
    func testOnThePackingListInTheLargestText() { packing("largest") }

    private func payee(_ size: String) {
        launch("aboutmepayee", size); tap("About me"); tap("Payees from your bills")
        XCTAssertFalse(button("Forget").exists, "one tap is enough to lose a payee")
        tap("Musterstrom GmbH"); shot("payee-sheet"); tapInSheet("Take it out"); offered("payee"); back("Musterstrom GmbH")
        // The second one is under the edge of the screen in the largest text.
        if size == "normal" { XCTAssertLessThan(button("Musterstrom GmbH").frame.minY, button("Stadtwerke").frame.minY, "the order changed") }
    }
    func testAPayee() { payee("normal") }
    func testAPayeeInTheLargestText() { payee("largest") }

    // MARK: How it goes

    /// A swipe only shows the button. The second one that goes takes the place of the first in the line.
    func testASwipeAloneTakesNoPayeeOutAndUndoIsForTheLast() {
        launch("aboutmepayee"); tap("About me"); tap("Payees from your bills")
        let row = button("Musterstrom GmbH"); XCTAssert(row.waitForExistence(timeout: patience)); settled(row)
        row.coordinate(withNormalizedOffset: CGVector(dx: 0.95, dy: 0.5)).press(forDuration: 0.05, thenDragTo: row.coordinate(withNormalizedOffset: CGVector(dx: -0.1, dy: 0.5)))
        let act = app.buttons["Take it out"].firstMatch
        XCTAssert(act.waitForExistence(timeout: patience), "a full swipe took it out"); XCTAssertFalse(undo.exists)
        act.tap(); offered("payee-swipe")
        takeOut("Stadtwerke Südhang"); XCTAssert(undo.waitForExistence(timeout: patience)); undo.tap()
        XCTAssert(button("Stadtwerke Südhang").waitForExistence(timeout: patience)); XCTAssertFalse(row.exists, "Undo is for the last one")
    }
    /// In the search it ends when the page is left, and does not begin anew when the person comes back.
    func testItDoesNotComeBackWithTheSearch() {
        launch("aboutmefoundchat"); app.searchFields["Search chats, files, About me"].firstMatch.tap(); write("Train")
        takeOut("Trains after 9:00"); XCTAssert(undo.waitForExistence(timeout: patience))
        tap("Train to Kornmark"); XCTAssert(undo.waitForNonExistence(timeout: patience))
        app.navigationBars.buttons.firstMatch.tap(); XCTAssert(button("Train to Kornmark").waitForExistence(timeout: patience)); XCTAssertFalse(undo.exists)
    }
    /// On About me it stays past its eight seconds, until the person leaves the page.
    func testItStaysUntilThePageIsLeft() {
        launch("aboutme", undo: "1"); tap("About me"); takeOut("Eats no meat"); XCTAssert(undo.waitForExistence(timeout: patience))
        // Longer than the time that such a line has elsewhere.
        XCTAssertFalse(undo.waitForNonExistence(timeout: 11), "it went by itself")
        tap("Not for me"); seen("Caboose does not use these"); XCTAssertFalse(undo.exists)
        app.navigationBars.buttons.firstMatch.tap(); XCTAssert(button("Not for me").waitForExistence(timeout: patience))
        XCTAssertFalse(undo.exists); XCTAssertFalse(button("Eats no meat").exists)
    }
}
