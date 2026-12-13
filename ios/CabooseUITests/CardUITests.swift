import XCTest

/// Cards and charts in a chat.
final class CardUITests: ScreenTest {
    func testAChartIsReadSortedAndSeenAsATable() {
        server.add(.call("ui_show", #"{"type":"chart","title":"Prices","x":["Harbour","Old Town","Airport"],"series":[{"y":[4,9,2.5]}],"unit":"EUR"}"#), .words("The airport is the cheapest."))
        open()
        say("Visualize the prices")
        seen("The airport is the cheapest.")
        // Numbers are written as the iPhone writes them.
        tap("Old Town, 9"); seen("EUR more than Airport")
        tap("By value"); XCTAssertEqual(app.buttons["By value"].value as? String, "Highest first")
        tap("Table"); seen("Value (EUR)")
        tap("Large"); XCTAssert(app.buttons["Share"].waitForExistence(timeout: patience)); app.buttons["Close"].tap()
        // The card is there when the chat is opened again, and the next turn sends the call and not the card.
        server.add(.words("You are welcome."))
        say("Thanks"); seen("You are welcome.")
        XCTAssert(server.chats.last!.body.contains(#""name":"ui_show","arguments""#) && !server.chats.last!.body.contains("From the assistant"))
    }
    func testARowIsPickedOnce() {
        server.add(.call("ui_show", #"{"type":"departures","title":"Trains","rows":[{"label":"Harbour","time":"08:15","value":"the 08:15"},{"label":"Airport","time":"09:05"}]}"#), .words("Which one?"), .words("The 08:15 it is."))
        open()
        say("When do trains leave?"); seen("Which one?")
        tap("08:15 Harbour"); seen("The 08:15 it is.")
        XCTAssert(server.chats.last!.body.contains("Picked: the 08:15"))
        XCTAssertFalse(app.buttons.matching(NSPredicate(format: "label BEGINSWITH '09:05 Airport'")).firstMatch.isEnabled)
    }
    func testACardInTheWordsIsDrawn() {
        server.add(.words("Here it is:\n\n```json\n{\"type\":\"chart\",\"x\":[\"Jan\",\"Feb\",\"Mar\",\"Apr\"],\"y\":[3,5,4,8]}\n```\n\nIt went up."))
        open()
        say("Show me how it went"); seen("It went up."); seen("Tap or drag to read a value.")
        XCTAssertFalse(app.staticTexts.matching(NSPredicate(format: "label CONTAINS '\"type\"'")).firstMatch.exists)
    }
}
