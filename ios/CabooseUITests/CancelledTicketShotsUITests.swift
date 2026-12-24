import XCTest

/// A mail that cancels the return trip of an invented rail order: the question with the tickets as answers, and the ticket that is marked,
/// with why and Undo. As CancelledTicketShotsUiTest on Android.
final class CancelledTicketShotsUITests: ScreenTest {
    private func shot(_ name: String) {
        let a = XCTAttachment(screenshot: XCUIScreen.main.screenshot()); a.name = "\(name)"; a.lifetime = .keepAlways; add(a)
    }
    private func label(_ text: String) -> XCUIElement { app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS %@", text)).firstMatch }
    private func reach(_ e: XCUIElement) {
        for _ in 0..<20 where !(e.exists && e.isHittable && e.frame.maxY < app.frame.height * 0.8) { app.swipeUp(velocity: .slow) }
    }
    private func open(_ seed: String, _ look: String, large: Bool) {
        XCUIDevice.shared.appearance = .light
        app.launchEnvironment["CABOOSE_SEED_NAV"] = seed
        app.launchEnvironment["CABOOSE_SEED_THEME"] = look
        app.launchArguments += textSize(large ? "largest" : "normal")
        app.launch()
        XCTAssert(label("Nordhafen by rail").waitForExistence(timeout: patience), "The trip did not open")
    }
    private func question(_ look: String, large: Bool) {
        open("tripcancelask", look, large: large)
        let none = app.buttons["It cancels none of these"]
        reach(none)
        XCTAssert(none.exists, "The question did not show")
        XCTAssert(label("Which ticket does this cancel?").exists)
        shot("cancel-ask-ios-\(look)-\(large ? "largest" : "normal")")
        XCTAssertFalse(label("Cancelled in:").exists, "No ticket is marked")
    }
    private func marked(_ look: String, large: Bool) {
        open("tripcancelled", look, large: large)
        let why = label("Cancelled in: Nordbahn, 5 Jan")
        reach(why)
        XCTAssert(why.exists, "The marked ticket does not say why")
        shot("cancelled-ios-\(look)-\(large ? "largest" : "normal")")
        XCTAssertFalse(label("Which ticket does this cancel?").exists, "Nothing is asked")
    }

    func testQuestionLight() { question("light", large: false) }
    func testQuestionDark() { question("dark", large: false) }
    func testQuestionLargest() { question("light", large: true) }
    func testMarkedLight() { marked("light", large: false) }
    func testMarkedDark() { marked("dark", large: false) }
    func testMarkedLargest() { marked("light", large: true) }

    /// The words of the button under a night without a stay stay inside it.
    func testNotBookedYetLargest() {
        open("tripcancelask", "light", large: true)
        let place = app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "I have a place: ")).firstMatch
        reach(place)
        shot("not-booked-ios-light-largest")
        XCTAssertGreaterThan(place.frame.height, 100, "Two lines of the largest text need more than the smallest button")
    }

    /// The person picks a ticket, takes it back on the ticket, and is asked again.
    func testAnAnswerMarksTheTicketAndUndoAsksAgain() {
        open("tripcancelask", "light", large: false)
        let pick = app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "It cancels: Nordhafen Hbf to Ammerfeld Hbf")).firstMatch
        reach(pick)
        pick.tap()
        let undo = app.buttons.matching(NSPredicate(format: "label CONTAINS %@", "is not cancelled")).firstMatch
        XCTAssert(undo.waitForExistence(timeout: patience), "The ticket is not marked")
        XCTAssert(label("You said so for: Nordbahn, 5 Jan").exists)
        undo.tap()
        XCTAssert(pick.waitForExistence(timeout: patience), "The question did not come back")
        XCTAssertFalse(label("You said so for:").exists)
    }
}
