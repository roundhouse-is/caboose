import XCTest

/// What the taps on the cards under an answer do. Invented data, and the reminders are a list in memory.
final class AnswerCardsUITests: ScreenTest {
    /// The buttons name the reminder too.
    private func named(_ start: String) -> XCUIElement { app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", start)).firstMatch }
    private func launch(_ seed: String) { app.launchEnvironment["CABOOSE_SEED_CARDS"] = seed; app.launch() }

    func testAReminderIsTakenOutAndSetAgain() {
        launch("reminder")
        XCTAssertTrue(app.descendants(matching: .any)["card-reminder"].waitForExistence(timeout: patience))
        named("Undo").tap()
        let again = named("Set it again")
        XCTAssertTrue(again.waitForExistence(timeout: patience))
        again.tap()
        XCTAssertTrue(named("Change the time").waitForExistence(timeout: patience))
    }

    func testFreeTimeGoesAboveTheTextBox() {
        launch("day")
        let free = app.buttons["Free until 13:00"].firstMatch
        XCTAssertTrue(free.waitForExistence(timeout: patience))
        free.tap()
        XCTAssertTrue(app.staticTexts.matching(NSPredicate(format: "label CONTAINS %@", "10:30 to 13:00")).firstMatch.waitForExistence(timeout: patience), app.debugDescription)
    }

    func testAFactOfAPhotoIsKeptOnlyWithATap() {
        launch("memory")
        XCTAssertTrue(app.descendants(matching: .any)["card-memory"].waitForExistence(timeout: patience))
        named("Keep, Pays").tap()
        let undo = named("Undo")
        XCTAssertTrue(undo.waitForExistence(timeout: patience), app.debugDescription)
        XCTAssertFalse(app.descendants(matching: .any)["card-memory"].exists)
        app.terminate(); launch("memory")
        XCTAssertTrue(app.descendants(matching: .any)["card-memory"].waitForExistence(timeout: patience))
        named("No, thanks, Pays").tap()
        XCTAssertTrue(app.descendants(matching: .any)["card-memory"].waitForNonExistence(timeout: patience))
    }

    /// It is the card of the trip page, with the time that a later mail gave.
    func testABookingShowsWhatAMailChanged() {
        launch("booking-moved")
        XCTAssertTrue(app.staticTexts.matching(NSPredicate(format: "label BEGINSWITH %@", "Moved, by a mail from today")).firstMatch.waitForExistence(timeout: patience), app.debugDescription)
        XCTAssertTrue(app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS %@", "10:15")).firstMatch.exists, app.debugDescription)
        let a = XCTAttachment(screenshot: XCUIScreen.main.screenshot())
        a.name = "iphone-booking-moved-light-normal"; a.lifetime = .keepAlways
        add(a)
    }
}
