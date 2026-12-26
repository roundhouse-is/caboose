import XCTest

/// A document from the card to an earlier version.
final class DocumentUITests: ScreenTest {
    private func call(_ arguments: String) -> StandIn.Reply { .call("document_write", arguments) }

    /// No model is asked for it.
    func testAnAnswerBecomesADocumentAndIsSaved() {
        server.add(.words("# Trains\n\nThe first one leaves at seven."))
        open()
        say("When does it leave?"); seen("leaves at seven")
        app.buttons["More"].tap(); tap("Make it a document")
        let share = app.buttons["Share or save"]
        XCTAssert(share.waitForExistence(timeout: patience)); share.tap()
        for form in ["Plain text", "PDF"] {
            tap(form)
            XCTAssert(app.buttons["Save"].wait(for: \.isEnabled, toEqual: true, timeout: patience), form)
        }
        XCTAssert(app.buttons["Print"].exists)
        XCTAssertEqual(server.chats.count, 1)
    }

    /// The link opens nothing by itself: its address is shown first.
    /// The address is in the message, as a link that nobody gave loses its address, see AnswerLinks.
    func testAWebPageIsShownAndItsLinkAsks() {
        server.add(call(#"{"name":"Hours","kind":"html","text":"<h1>Opening hours</h1><p><a href='https://example.org/hours'>The whole plan</a></p>"}"#), .words("The hours as a page."))
        open()
        say("Make a page of the hours with https://example.org/hours"); seen("The hours as a page.")
        tap("Document. Hours")
        let link = app.webViews.links["The whole plan"]
        XCTAssert(link.waitForExistence(timeout: patience)); link.tap()
        seen("Open this in your browser?"); seen("https://example.org/hours")
        XCTAssert(app.buttons["Open"].exists)
    }

    /// Nothing is asked of the site before the tap. The person gives the address, as in the test above.
    func testAPictureFromTheWebIsShownAfterATap() {
        let dot = Data(base64Encoded: "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8DwHwAFBQIAX8jx0gAAAABJRU5ErkJggg==")!
        server.on("/pots.png") { _ in .init(type: "image/png", pieces: [dot]) }
        server.add(call("{\"name\":\"Pots\",\"text\":\"Two of them.\\n\\n![Two pots](\(server.url)/pots.png)\"}"), .words("The pots are in it."))
        open()
        say("Write about the pots with \(server.url)/pots.png"); seen("The pots are in it.")
        tap("Document. Pots"); seen("Picture from 127.0.0.1, not loaded")
        XCTAssertFalse(server.paths.contains("/pots.png"))
        tap("Show")
        XCTAssert(app.images["Two pots"].waitForExistence(timeout: patience))
        XCTAssertEqual(server.paths.filter { $0 == "/pots.png" }.count, 1)
    }

    func testAPartOfADocumentIsChanged() {
        server.add(call(##"{"name":"Trip","text":"# Trip\n\nTwo nights by the lake.\n\nBring a stove."}"##), .words("The plan is there."),
                   call(#"{"name":"Trip","change":[{"find":"Two nights","put":"Three nights"}]}"#), .words("Three nights now."))
        open()
        say("Plan the trip"); seen("The plan is there.")
        tap("Document. Trip"); seen("Two nights by the lake.")
        app.staticTexts["Two nights by the lake."].press(forDuration: 1)
        tap("Change this"); seen("About this part")
        XCTAssert(app.keyboards.firstMatch.waitForExistence(timeout: patience))
        send("One more night"); seen("Three nights by the lake.")
        XCTAssert(server.chats[2].body.contains("> Two nights by the lake.\\n\\nOne more night"))
    }

    func testADocumentIsReadTickedChangedAndDeleted() {
        server.add(call(##"{"name":"Packing","about":"For two nights","text":"# Packing\n\n- [ ] Tent\n- [ ] Stove"}"##), .words("It has two items."),
                   call(#"{"name":"Packing","change":[{"find":"- [ ] Stove","put":"- [ ] Lamp"}]}"#), .words("The stove is a lamp now."))
        open()
        // Typing into a start screen that still moves makes the simulator lose the end of an animation, and then each step waits a minute.
        say("Write a packing list"); seen("It has two items.")
        tap("Document. Packing. For two nights")
        let tent = app.switches["Tent"]
        XCTAssert(tent.waitForExistence(timeout: patience)); tent.tap()
        let ask = app.descendants(matching: .any).matching(NSPredicate(format: "label == 'Ask for a change' AND (elementType == 49 OR elementType == 52)")).firstMatch
        XCTAssert(ask.waitForExistence(timeout: patience)); ask.tap(); send("No stove, a lamp")
        seen("The stove is a lamp now."); XCTAssert(app.switches["Lamp"].exists)
        tap("Undo")
        XCTAssert(app.switches["Stove"].waitForExistence(timeout: patience))
        XCTAssert(tent.value as? String == "1", "the tick stays")
        app.buttons["More for this document"].tap(); tap("Versions"); tap("Version 2")
        seen("Version 2, not the newest"); tap("Go back to it")
        XCTAssert(app.switches["Lamp"].waitForExistence(timeout: patience))
        app.buttons["More for this document"].tap(); tap("Delete")
        seen("Document deleted"); tap("Undo")
        XCTAssert(app.buttons["Document. Packing. For two nights"].waitForExistence(timeout: patience))
    }
}
