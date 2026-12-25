import XCTest

/// A way out of something half done, to Settings or a mailbox, comes back to it with everything chosen and typed.
final class DetourUITests: ScreenTest {
    private func gone(_ text: String, _ file: StaticString = #filePath, _ line: UInt = #line) {
        let e = app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS %@", text)).firstMatch
        XCTAssert(e.waitForNonExistence(timeout: patience), "\(text) is still on the screen", file: file, line: line)
    }
    private func health(_ seed: String) {
        app.launchEnvironment["CABOOSE_SEED_HEALTH"] = seed
        app.launchEnvironment["CABOOSE_SEED_THEME"] = "light"
        app.launchEnvironment["CABOOSE_LOCK"] = "on"
        app.launch()
    }

    func testYourHealthIsThereAgainAfterTheLock() {
        health("card")
        seen("Your health asks for your screen lock")
        tap("Open settings")
        let lock = app.switches["Ask for the screen lock"].firstMatch
        XCTAssert(lock.waitForExistence(timeout: patience), "Open settings leads to the lock")
        lock.switches.firstMatch.tap()
        tap("Done")
        seen("Keep your medicines, letters and reports")
        gone("Your health asks for your screen lock")
    }

    func testWhoseHealthKeepsTheName() {
        health("someone-whose")
        tap("Open settings")
        XCTAssert(app.switches["Ask for the screen lock"].firstMatch.waitForExistence(timeout: patience), "Open settings leads to the lock")
        tap("Done")
        XCTAssertEqual(app.textFields["Whose health is it?"].firstMatch.value as? String, "Mum")
    }

    func testYourBillsIsThereAgainAfterAMailbox() {
        app.launchEnvironment["CABOOSE_SEED_BILL"] = "start-mail-out"
        app.launchEnvironment["CABOOSE_SEED_THEME"] = "light"
        app.launch()
        seen("Where to look?")
        tap("Sign in again")
        XCTAssert(app.buttons["Close"].firstMatch.waitForExistence(timeout: patience), "the sign-in is on the screen")
        app.buttons.matching(NSPredicate(format: "label == 'Close'")).allElementsBoundByIndex.last(where: \.isHittable)?.tap()
        gone("Mail address")
        seen("Where to look?")
        XCTAssertEqual(app.switches.matching(NSPredicate(format: "label BEGINSWITH 'Posteo'")).firstMatch.value as? String, "1", "the chosen mailbox stays chosen")
    }
}
