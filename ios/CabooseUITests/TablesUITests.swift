import XCTest

/// Tables of an answer: a list where the text is long, its taps, and the way to a table and back.
final class TablesUITests: ScreenTest {
    static let hotels = "| Hotel | A night | Walk to the ferry | Good to know |\n|---|---|---|---|\n| **[Harbour House](https://example.com/harbour)** | 89 € | 4 min | Breakfast from 6:30, so you can eat before the first ferry |\n| [The Lantern](https://example.com/lantern) | 104 € | 9 min | Quiet rooms at the back, the front looks on the tram |\n| [Pier Rooms](https://example.com/pier) | 76 € | 15 min | No lift, and after 20:00 the key is in a box |"
    private func answer(_ said: String, _ type: String = "UICTContentSizeCategoryL") {
        app.terminate()
        app.launchArguments = ["-UIPreferredContentSizeCategoryName", type]
        app.launchEnvironment["CABOOSE_SERVER_URL"] = server.url
        app.launchEnvironment["CABOOSE_SEED_CARDS"] = "answer"
        app.launchEnvironment["CABOOSE_SEED_ANSWER"] = said
        app.launch()
    }
    private func row(_ start: String) -> XCUIElement { app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", start)).firstMatch }

    func testALongTableIsAListAndCanBeATable() {
        answer("For the first ferry I would take Harbour House.\n\n" + Self.hotels)
        let first = row("Harbour House. A night: 89 €. Walk to the ferry: 4 min. Good to know: Breakfast from 6:30")
        XCTAssert(first.waitForExistence(timeout: patience), app.debugDescription)
        first.tap()
        // The whole address comes first.
        seen("Open this in your browser?"); seen("https://example.com/harbour")
        app.buttons["Close"].firstMatch.tap()
        XCTAssert(app.staticTexts["Open this in your browser?"].firstMatch.waitForNonExistence(timeout: patience))
        tap("Show as a table")
        XCTAssert(app.buttons["Show as a list"].waitForExistence(timeout: patience)); XCTAssertFalse(row("Harbour House. A night").exists)
        tap("Show as a list"); XCTAssert(first.waitForExistence(timeout: patience))
    }
    func testACodeInARowThatOpensKeepsItsOwnTap() {
        answer("Your room.\n\n| Hotel | A night | Good to know |\n|---|---|---|\n| [Harbour House](https://example.com/harbour) | 89 € | `KQ7R2M` opens the door, and breakfast is from 6:30, so you can eat well before the first ferry leaves |")
        let first = row("Harbour House. A night: 89 €")
        XCTAssert(first.waitForExistence(timeout: patience), app.debugDescription)
        // The code stands after the name of its column, on the second line.
        first.coordinate(withNormalizedOffset: CGVector(dx: 0.38, dy: 0.45)).tap()
        XCTAssertFalse(app.staticTexts["Open this in your browser?"].waitForExistence(timeout: 2), "the code has its own tap")
        first.coordinate(withNormalizedOffset: CGVector(dx: 0.3, dy: 0.2)).tap()
        seen("Open this in your browser?")
    }
    func testLargeTextHasNoWayToATable() {
        answer(Self.hotels, "UICTContentSizeCategoryAccessibilityXXXL")
        XCTAssert(row("Harbour House. A night: 89 €").waitForExistence(timeout: patience), app.debugDescription)
        for _ in 0..<4 { app.swipeUp() }
        XCTAssertFalse(app.buttons["Show as a table"].exists)
    }
    func testAShortTableStaysOneAndACardFollowsTheSameRule() {
        server.add(.call("ui_show", #"{"type":"table","title":"Hotels","cols":["Hotel","A night","Area","Good to know"],"rows":[["Harbour House",89,"Old harbour","Breakfast from 6:30, so you can eat before the ship leaves"],["Pier Rooms",76,"",""]]}"#), .words("Two of them.\n\n| Day | Open |\n|---|---|\n| Saturday | 10:00 to 14:00 |"))
        open()
        say("Compare two hotels"); seen("Saturday. Open: 10:00 to 14:00")
        seen("Pier Rooms. A night: 76"); XCTAssertEqual(app.buttons.matching(NSPredicate(format: "label == 'Show as a table'")).count, 1)
    }
}
