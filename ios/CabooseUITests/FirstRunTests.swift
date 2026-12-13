import XCTest

/// The way of a new user, on the real screens, with a stand-in for the server.
@MainActor final class FirstRunTests: XCTestCase {
    private var app: XCUIApplication!
    private var server: StandIn!

    override func setUp() async throws {
        continueAfterFailure = false
        server = try StandIn()
        app = XCUIApplication()
        app.launchEnvironment["CABOOSE_FRESH"] = "1"
    }

    private func seen(_ text: String, _ file: StaticString = #filePath, _ line: UInt = #line) {
        let found = app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS %@", text)).firstMatch
        XCTAssert(found.waitForExistence(timeout: 10), "\(text) is not on the screen", file: file, line: line)
    }
    private func say(_ text: String) {
        let box = app.textViews["Message"].exists ? app.textViews["Message"] : app.textFields["Message"]
        XCTAssert(box.waitForExistence(timeout: 10))
        box.tap(); box.typeText(text)
        app.buttons["Send"].tap()
    }
    private func connect() {
        app.launch()
        app.buttons["Get started"].tap()
        let address = app.textFields["Server address"]
        XCTAssert(address.waitForExistence(timeout: 5))
        address.tap(); address.typeText(server.url)
        app.buttons["Connect"].tap()
        seen("Connected, 5 models")
        app.buttons["Continue"].tap()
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
