import XCTest

/// A run that was cut while it sent a mail: its row in Chats, and the step in its chat, light and dark, in normal and largest text.
final class CutStepShotsUITests: ScreenTest {
    private func shoot(_ size: String) throws {
        app.launchEnvironment["CABOOSE_SEED_THEME"] = "light"
        app.launchEnvironment["CABOOSE_SERVER_URL"] = server.url
        app.launchEnvironment["CABOOSE_SEED_CUT_STEP"] = "1"
        app.launchArguments += textSize(size)
        app.launch()
        func shot(_ name: String) { let a = XCTAttachment(screenshot: XCUIScreen.main.screenshot()); a.name = "cut-step-ios-\(name)-\(size)"; a.lifetime = .keepAlways; add(a) }
        let row = app.buttons.matching(NSPredicate(format: "label CONTAINS 'Needs a look' AND label CONTAINS 'Friday lunch'")).firstMatch
        for _ in 0..<12 where !row.isHittable { app.swipeUp() }
        XCTAssert(row.waitForExistence(timeout: patience), "Chats does not say that the run needs a look")
        lightAndDark { shot("chats-\($0)") }
        row.tap()
        let again = app.buttons["Do it again"]
        XCTAssert(again.waitForExistence(timeout: patience), "The step has no button to do it again")
        app.swipeDown()
        for _ in 0..<8 where !again.isHittable { app.swipeUp() }
        lightAndDark { shot("chat-\($0)") }
    }
    func testNormal() throws { try shoot("normal") }
    func testLargest() throws { try shoot("largest") }
}
