import XCTest

/// What a person does on About me.
final class AboutMeUITests: ScreenTest {
    private func launch(_ seed: String) {
        app.launchEnvironment = ["CABOOSE_FRESH": "1", "CABOOSE_UNDO_SECONDS": "15", "CABOOSE_SEED_THEME": "light", "CABOOSE_SEED_SHELL": seed, "CABOOSE_SERVER_URL": server.url]
        app.launch()
        tap("About me")
    }
    func testNeverHoldsUntilUseAgainAndDeleteIsTakenBack() {
        launch("aboutme1")
        let row = button("Eats no meat")
        XCTAssert(row.waitForExistence(timeout: patience)); row.tap()
        tap("Never")
        XCTAssert(row.waitForNonExistence(timeout: patience))
        tap("Not for me"); tap("Use again: Eats no meat")
        seen("Nothing is turned down.")
        app.navigationBars.buttons.firstMatch.tap()
        XCTAssert(row.waitForExistence(timeout: patience)); row.tap()
        tap("Delete")
        XCTAssert(row.waitForNonExistence(timeout: patience))
        tap("Undo")
        XCTAssert(row.waitForExistence(timeout: patience)); row.tap()
        tap("You said this on"); seen("I like night trains. Which one goes to Vienna?")
    }
    func testTheFirstVisitLeadsToTheFirstThing() {
        launch("aboutme0")
        tap("Tell Caboose something")
        write("I live near the Café")
        tap("Save")
        XCTAssert(button("I live near the Café").waitForExistence(timeout: patience))
    }
}
