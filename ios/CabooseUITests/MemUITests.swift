import XCTest

/// Nowledge Mem from its page to a chat, against a small one on this computer.
final class MemUITests: ScreenTest {
    func testConnectChatAndKeep() throws {
        let mem = try StandMem()
        server.add(.words("The rope is 40 m long. Order it before Friday."))
        open()
        openSettings(); tap("Connections"); tap("On this phone")
        tapFirst(app.textFields["Address"], until: app.keyboards.firstMatch)
        write(mem.url)
        app.secureTextFields["Key"].tap()
        app.secureTextFields["Key"].typeText("nmem_test")
        tap("Save and check")
        reach("Connected")
        shot("page")
        tap("Space"); tap("Harbour work")
        let sync = app.switches.matching(NSPredicate(format: "label BEGINSWITH %@", "Sync chats")).firstMatch
        for _ in 0..<8 where !(sync.exists && sync.isHittable) { app.swipeUp(velocity: .slow) }
        sync.switches.firstMatch.exists ? sync.switches.firstMatch.tap() : sync.tap()
        reach("Nothing synced yet.")
        shot("sync")
        app.buttons["BackButton"].firstMatch.tap(); reach("Add a service")
        shot("services")
        // Skills are under More, on the Settings page before Connections, since Tools moved into Settings.
        app.buttons["BackButton"].firstMatch.tap()
        let more = app.buttons.matching(NSPredicate(format: "label == 'More' OR label BEGINSWITH 'More,'")).firstMatch
        XCTAssert(more.waitForExistence(timeout: patience), "Settings has its More row")
        more.tap(); tap("Skills"); reach("harbour-report")
        tap("harbour-report"); reach("Name the crane.")
        shot("skill")
        app.terminate()
        app.launchEnvironment["CABOOSE_FRESH"] = nil
        app.launch()
        reach("Harbour crane")
        shot("card"); app.swipeUp()
        tapFirst(button("Harbour crane"), until: app.buttons["Close"])
        reach("oil the hinges"); shot("whole")
        app.buttons["Close"].tap()
        say("How long is the rope?")
        seen("Order it before Friday")
        tap("More"); tap("Save as decision")
        reach("This sends the text to your Mem at 127.0.0.1.")
        shot("decision")
        tap("Save to Mem"); reach("Saved to Mem as a decision.")
        tap("Undo"); reach("Save to Mem")
        XCTAssertEqual(mem.asked("/memories/new-1").map(\.method), ["DELETE"])
        XCTAssert(server.chats.last?.body.contains("Working memory from the user's Nowledge Mem") == true)
        app.buttons["Close"].tap()
        app.navigationBars.buttons.firstMatch.tap()
        tap("More for "); reach("Do not sync this chat")
        shot("chats")
    }
    /// At the largest text size it can be further down, where a list has not made it yet.
    /// What was reached last, which a picture shows.
    private var last: XCUIElement?
    private func reach(_ text: String, _ file: StaticString = #filePath, _ line: UInt = #line) {
        let found = app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS %@", text)).firstMatch
        last = found
        for _ in 0..<6 { if found.waitForExistence(timeout: 3) { return }; app.swipeUp(velocity: .slow) }
        seen(text, file, line)
    }
    private func shot(_ n: String) {
        guard let d = ProcessInfo.processInfo.environment["SHOTS"] else { return }
        // The picture is taken once what was reached has come to rest where it can be tapped.
        if let last { XCTAssertEqual(XCTWaiter.wait(for: [XCTNSPredicateExpectation(predicate: NSPredicate(format: "hittable == true"), object: last)], timeout: 10), .completed, "\(n): it is not on the screen") }
        try? XCUIScreen.main.screenshot().pngRepresentation.write(to: URL(filePath: "\(d)-\(n).png"))
    }
}
