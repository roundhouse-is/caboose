import XCTest

/// The way of a new user, on the real screens, with a stand-in for the server.
final class FirstRunTests: ScreenTest {
    private func connect() {
        app.launch()
        getStarted()
        other("Type an address", until: app.textFields["Server address"])
        write(server.url, into: app.textFields["Server address"])
        app.buttons["Connect"].tap()
        seen("Connected to 127.0.0.1.")
        seen("What are we working on?")
    }

    /// Connected opens the chat with one green line; What works opens the old list as a sheet, gone after the first answer.
    func testConnectedOpensChatWithWhatWorks() {
        server.add(.words("Hello there."))
        connect()
        XCTAssert(button("What works").waitForExistence(timeout: patience))
        tap("What works")
        seen("Caboose uses your server at 127.0.0.1.")
        seen("Chat")
        tap("Done")
        seen("What are we working on?")
        say("Hi")
        seen("Hello there.")
        XCTAssertFalse(app.staticTexts["Connected to 127.0.0.1."].exists)
    }

    /// The first question shows three ways and folds ChatGPT, plans, typed address and example under Other ways.
    func testOtherWaysFoldsTheQuestion() {
        app.launch()
        getStarted()
        XCTAssertFalse(button("Type an address").exists)
        XCTAssertFalse(button("See an example").exists)
        XCTAssertFalse(button("Continue with ChatGPT").exists)
        XCTAssertFalse(button("I have an AI plan already").exists)
        tap("Other ways")
        seen("Type an address")
        seen("See an example")
        seen("Continue with ChatGPT")
        seen("I have an AI plan already")
    }

    /// A names-only list is probed with one word per model, and the first that answers becomes the chat model.
    func testANamesOnlyListIsProbed() {
        server.models(#"{"data":[{"id":"first"},{"id":"second"}]}"#)
        server.on("/v1/chat/completions") { r in
            r.body.contains(#""model":"first""#) ? .json(400, #"{"error":{"message":"no chat"}}"#) : .words("It answers.")
        }
        app.launch()
        getStarted()
        other("Type an address", until: app.textFields["Server address"])
        write(server.url, into: app.textFields["Server address"])
        app.buttons["Connect"].tap()
        seen("Connected, 2 models")
        seen("Chats now use second.")
        XCTAssertEqual(server.chats.count, 2)
        XCTAssertTrue(server.chats.allSatisfy { $0.body.contains(#""content":"OK""#) })
        tap("Continue")
        seen("Connected to 127.0.0.1.")
        tap("What works")
        seen("Model: second")
    }

    /// A names-only list says which model chats before the chat opens, with no job to pick.
    func testNamesOnlyServerSaysWhichModelChats() {
        server.models(#"{"data":[{"id":"first"},{"id":"second"}]}"#)
        server.on("/v1/chat/completions") { r in
            r.body.contains(#""model":"first""#) ? .json(400, #"{"error":{"message":"no chat"}}"#) : .words("It answers.")
        }
        app.launch()
        getStarted()
        other("Type an address", until: app.textFields["Server address"])
        write(server.url, into: app.textFields["Server address"])
        app.buttons["Connect"].tap()
        seen("Chats now use second.")
        XCTAssertFalse(button("Pick a model").exists)
        tap("Continue")
        seen("What are we working on?")
        tap("What works")
        seen("Your server does not say which model does this. Name one in Settings, Server, if it has one.")
        tap("Done")
    }

    /// The welcome offers the backup before the server, as it did before.
    func testAReturningPersonRestoresAtTheWelcome() {
        app.launch()
        XCTAssert(button("I used Caboose before").waitForExistence(timeout: patience))
        getStarted()
        seen("Do you have an AI server?")
    }

    func testSetupChatApprovalAndHistory() {
        server.add(.words("A **turntable** turns engines."), .call("timer_set", #"{"seconds_n":1200}"#), .words("No timer then."))
        connect()
        say("What is a turntable?")
        seen("turns engines.")
        say("Set a 20 minute timer")
        seen("Needs your OK")
        app.buttons["Not now"].tap()
        seen("No timer then.")
        seen("Skipped. Start a timer")

        app.navigationBars.buttons.firstMatch.tap()
        seen("What is a turntable?")
        app.buttons["More for What is a turntable?"].tap()
        app.buttons["Pin chat"].tap()
        seen("Pinned")
        app.buttons["More for What is a turntable?"].tap()
        app.buttons["Delete chat"].tap()
        seen("Chat deleted")
        app.buttons["Undo"].tap()
        app.buttons.matching(NSPredicate(format: "label BEGINSWITH 'What is a turntable?'")).firstMatch.tap()
        seen("No timer then.")
    }

    func testATemporaryChatIsNotInTheHistory() {
        server.add(.words("This stays here."))
        connect()
        app.switches["Temporary chat"].tap()
        seen("Nothing is saved")
        say("A secret plan")
        seen("This stays here.")
        app.navigationBars.buttons.firstMatch.tap()
        seen("No chats yet.")
        XCTAssertFalse(app.staticTexts["A secret plan"].exists)
    }
}
