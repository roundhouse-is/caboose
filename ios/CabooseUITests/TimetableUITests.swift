import XCTest

/// A run is described, added and tried. Its result comes as a notice when Caboose is not on the screen, and the notice opens the chat.
final class TimetableUITests: ScreenTest {
    private static let chat = "/v1/chat/completions"
    func testARunIsDescribedAddedAndToldAbout() throws {
        server.add(.words("On weekdays, then."), .words(#"{"name":"Morning brief","prompt":"List my calendar and the weather in Bremen.","kind":"weekdays","hour":7,"minute":0,"tools":["web_search"],"needs_place":false}"#),
                   .words("Sunny all day, and nothing in your calendar before noon."))
        open()
        app.navigationBars.buttons.firstMatch.tap()
        tap("Timetable")
        seen("Nothing scheduled")
        tap("Describe a new run")
        app.descendants(matching: .any)["What to do, and when"].firstMatch.tap()
        write("Every weekday at 7, tell me my calendar and the weather")
        app.buttons["Draft it"].tap()
        seen("nothing runs until you add it")
        XCTAssertEqual(server.chats.count, 2, "an answer that is no plan is sent back once")
        XCTAssert(app.descendants(matching: .any).matching(NSPredicate(format: "value CONTAINS %@", "List my calendar and the weather in Bremen.")).firstMatch.waitForExistence(timeout: patience))
        app.buttons["Add to timetable"].tap()
        // iOS asks about notices once for each install, and another test may have been first.
        if question("Allow").waitForExistence(timeout: 5) { allow("Allow") }
        seen("Weekdays · next")
        tap("NEXT")
        seen("Weekdays at 07:00")
        seen("Read only. No sending.")
        seen("Has not run yet.")

        // A run that ends while the app is looked at has no notice, so its answer waits until the app is left.
        server.hold(Self.chat)
        tap("Run now")
        XCTAssert(app.buttons["Open chat"].waitForExistence(timeout: patience))
        XCUIDevice.shared.press(.home)
        XCTAssert(app.wait(for: .runningBackground, timeout: patience) || app.state == .runningBackgroundSuspended)
        server.release(Self.chat)
        let notice = XCUIApplication(bundleIdentifier: "com.apple.springboard").descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS 'Morning brief' AND label CONTAINS 'Sunny all day'")).firstMatch
        XCTAssert(notice.waitForExistence(timeout: patience), "the result is not told")
        notice.tap()
        seen("Sunny all day, and nothing in your calendar before noon.")
        XCTAssertEqual(server.chats.count, 3)
        XCTAssertTrue(try XCTUnwrap(server.chats.last).body.contains("web_search"))
        XCTAssertFalse(try XCTUnwrap(server.chats.last).body.contains("alarm_set"), "a run has the tools of its draft and no other")

        app.navigationBars.buttons.firstMatch.tap()
        seen("Morning brief")
        tap("Timetable")
        tap("NEXT")
        seen("· done")
        tap("Pause")
        seen("None while paused.")
        // The page has grown past the screen, so Delete this run is brought up before its tap.
        let delete = app.buttons["Delete this run"].firstMatch
        for _ in 0..<4 where !(delete.exists && delete.isHittable && delete.frame.maxY < app.frame.maxY) { app.swipeUp() }
        delete.tap()
        seen("Nothing scheduled"); seen("Deleted: ")
        tap("Undo")
        seen("Morning brief")
    }
}
