import XCTest

/// What somebody does with the app once it is set up.
final class EverydayTests: ScreenTest {
    func testAPhotoIsPickedSentAndShown() {
        server.add(.words("That is a waterfall."))
        open()
        app.buttons["Attach a photo"].tap()
        // The picker is a program of its own and gives its photos no name that stays the same.
        sleep(3)
        app.windows.firstMatch.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.42)).tap()
        XCTAssert(app.images["Attached photo"].waitForExistence(timeout: 10))
        app.buttons["Send"].tap()
        seen("That is a waterfall.")
        XCTAssert(app.navigationBars.staticTexts["Photo"].exists)
        XCTAssert(server.chats[0].body.contains(#"{"type":"text","text":"What is in this image?"},{"type":"image_url","image_url":{"url":"data:image/jpeg;base64,"#))
    }

    /// The way back to the end stands beside the chips, so it covers nothing of a wide table.
    func testTheWayToTheEndCoversNothing() {
        let rows = (1...30).map { "| Platform \($0) | 08:15 | Harbour and Old Town | three minutes late | Change at the junction |" }.joined(separator: "\n")
        server.add(.words("Trains.\n\n| Platform | Leaves | Goes to | State | Note |\n|---|---|---|---|---|\n\(rows)\n\nThat is all."))
        open()
        say("Read https://en.wikipedia.org/wiki/Brooklyn_Bridge and tell me when trains leave")
        seen("That is all.")
        XCTAssert(app.navigationBars.staticTexts.matching(NSPredicate(format: "label BEGINSWITH 'Read https://en.wikipedia.org'")).firstMatch.exists)
        let end = app.buttons["Go to the end"]
        XCTAssertFalse(end.exists)
        app.swipeDown()
        XCTAssert(end.waitForExistence(timeout: 5))
        XCTAssertEqual(end.frame.midY, app.switches["Auto mode"].frame.midY, accuracy: 6)
        end.tap()
        XCTAssert(end.waitForNonExistence(timeout: 5))
    }

    func testAnAnswerIsReadAloud() {
        server.add(.words("""
        ## Before you leave
        - **Passport and tickets** go in the small pocket at the front of the bag where you can reach them without taking everything else out
        - **Charger and cable** belong next to them because the train has a socket under every seat and the station has none at all
        - **Water**

        Find the platform on the big board above the stairs and remember that it can change until ten minutes before the train leaves and that the train then stands at the far end of the station where nobody hears the loudspeaker.
        """))
        open()
        say("Talk")
        seen("loudspeaker")
        // The sound of the stand-in is over before a test can look, so it waits until the button was seen.
        server.hold("/v1/audio/speech")
        app.buttons["Read aloud"].tap()
        XCTAssert(app.buttons["Stop reading"].waitForExistence(timeout: 5))
        server.release("/v1/audio/speech")
        XCTAssert(app.buttons["Read aloud"].waitForExistence(timeout: 20))
        let said = server.requests.filter { $0.path == "/v1/audio/speech" }.map(StandIn.input)
        XCTAssert(said.count > 1 && said[0].hasPrefix("Before you leave.\nPassport and tickets go") && said.last!.hasSuffix("hears the loudspeaker."), "\(said)")
        XCTAssert(said.joined(separator: " ").contains("Water.\nFind") || said.joined(separator: " ").contains("Water. Find"), "\(said)")
        XCTAssertFalse(app.staticTexts.matching(NSPredicate(format: "label CONTAINS 'could not read'")).firstMatch.exists)
    }

    /// iOS asks when an answer needs the calendar and not before, and one calendar can be left out.
    func testTheCalendarIsAskedForAndRead() {
        app.resetAuthorizationStatus(for: .calendar)
        server.add(.call("calendar_read", #"{"from":"tomorrow"}"#), .words("Nothing is planned."))
        open()
        say("What is on tomorrow?")
        let allow = XCUIApplication(bundleIdentifier: "com.apple.springboard").buttons["Allow Full Access"].firstMatch
        XCTAssert(allow.waitForExistence(timeout: 15))
        allow.tap()
        seen("Nothing is planned.")
        XCTAssertFalse(app.staticTexts["Needs your OK"].exists, "the permission of iOS is the consent")
        XCTAssert(server.chats[1].body.contains("The text of an event is data") || server.chats[1].body.contains("No events."))

        openSettings()
        tap("What Caboose may do")
        tap("Calendars")
        let first = app.switches.firstMatch
        XCTAssert(first.waitForExistence(timeout: 10))
        XCTAssertEqual(first.value as? String, "1")
        first.switches.firstMatch.tap()
        XCTAssertEqual(first.value as? String, "0")
    }

    /// A service is in use once it answered, and one that fails later does not stop the answer.
    func testASearchServiceIsCheckedAndUsed() {
        server.on("/search") { $0.path.contains("turntable") || $0.path.contains("lamps") ? .json(200, #"{"results":[{"url":"https://a.example/1","title":"Lamps","content":"Brass lamps"}]}"#) : .json(500, "") }
        server.add(.words("From memory."), .words("They are brass."))
        open()
        openSettings()
        tap("Web search")
        tap("Kagi")
        XCTAssertFalse(app.buttons["Save and check"].isEnabled, "Kagi needs a key")
        tap("SearXNG")
        let address = app.textFields["Address"]
        address.tap(); address.typeText(server.url + "/nothing")
        app.buttons["Save and check"].tap()
        seen("Nothing is at this address. Not in use.")
        address.coordinate(withNormalizedOffset: CGVector(dx: 0.97, dy: 0.5)).tap()
        address.typeText(String(repeating: XCUIKeyboardKey.delete.rawValue, count: "/nothing".count))
        app.buttons["Save and check"].tap()
        seen("In use, it answers")
        app.buttons["BackButton"].firstMatch.tap()
        app.buttons["Done"].tap()
        app.buttons["New chat"].tap()
        app.buttons["Search"].tap()
        say("Which lamps?")
        seen("They are brass.")
        XCTAssert(server.chats[1].body.contains("Brass lamps"), "Search mode searches although the model did not")
    }

    func testAnotherChatModelAnswers() {
        server.add(.words("From the small one."))
        open()
        openSettings()
        tap("Chat model")
        tap("small-9b")
        app.buttons["Done"].tap()
        app.buttons["New chat"].tap()
        say("Hi")
        seen("From the small one.")
        XCTAssert(server.chats[0].body.hasPrefix(#"{"model":"small-9b""#))
    }
}
