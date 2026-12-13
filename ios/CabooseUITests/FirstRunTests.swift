import XCTest

/// The way of a new user, on the real screens, with a stand-in for the server.
final class FirstRunTests: ScreenTest {
    private func connect() {
        app.launch()
        app.buttons["Get started"].tap()
        tap("Type an address")
        let address = app.textFields["Server address"]
        XCTAssert(address.waitForExistence(timeout: 5))
        address.tap(); address.typeText(server.url)
        app.buttons["Connect"].tap()
        seen("Connected, 5 models")
        app.buttons["Continue"].tap()
        seen("Caboose uses your server at 127.0.0.1.")
        app.buttons["Send a first message"].tap()
        seen("What are we working on?")
    }

    func testSetupChatApprovalAndHistory() {
        server.add(.words("A **turntable** turns engines."), .call("timer_set", #"{"minutes_n":20}"#), .words("No timer then."))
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
        seen("Chat deleted.")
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
