import XCTest

/// Another model is asked the same question, from a list and then as the one that is set for it.
final class AskAnotherUITests: ScreenTest {
    func testAnotherModelIsPickedAndThenSet() {
        server.add(.words("Green tea."), .words("Black tea."), .words("Both are fine."), .words("White tea."))
        open()
        say("Which tea?")
        seen("Green tea.")
        app.buttons["More"].tap()
        tap("Ask another model")
        seen("The same question goes to one other model, once. Your first answer stays.")
        XCTAssertFalse(app.buttons["auto"].exists, "it has answered")
        tap("small-9b")
        seen("Black tea.")
        seen("Your next message goes to auto, as always. It reads both answers.")
        XCTAssert(app.staticTexts["Green tea."].exists)
        seen("Another answer, by")
        XCTAssertEqual(server.chats.map(\.model), ["auto", "small-9b"])
        say("Are you sure?")
        seen("Both are fine.")
        XCTAssertEqual(server.chats.last?.model, "auto")

        openSettings(); tap("Server")
        tap("Second opinion, Off")
        tap("small-9b")
        XCTAssert(app.buttons["Second opinion, small-9b"].waitForExistence(timeout: patience))
        app.buttons["Done"].tap()
        tap("Which tea?")
        seen("Both are fine.")
        app.buttons.matching(identifier: "More").allElementsBoundByIndex.last?.tap()
        tap("Ask another model")
        seen("White tea.")
        XCTAssertEqual(server.chats.last?.model, "small-9b")
    }
}

private extension StandIn.Request {
    var model: String? { (try? JSONSerialization.jsonObject(with: Data(body.utf8)) as? [String: Any])?["model"] as? String }
}
