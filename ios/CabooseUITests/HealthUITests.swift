import XCTest

/// On-screen tests for the health folder, phase 1 + lock.
final class HealthUITests: ScreenTest {
    private func launchSeed(_ seed: String, region: String = "DE") {
        app.launchEnvironment["CABOOSE_SEED_HEALTH"] = seed
        app.launchEnvironment["CABOOSE_SEED_REGION"] = region
        app.launchEnvironment["CABOOSE_SEED_THEME"] = "light"
        app.launch()
    }

    func testStartCreatesHealthFolderAndShowsOpenRow() {
        launchSeed("start")
        seen("Your health")
        tap("Start Your health")
        seen("Lock this folder?")
        let hasLock = app.buttons["Lock it"].exists
        if hasLock {
            seen("Not now")
        } else {
            seen("Set a screen lock on this phone first")
        }
        tap("Start")
        seen("Medicines")
        seen("Diagnoses")
        // Navigate back to New folder and verify the row now offers Open Your health.
        app.navigationBars.buttons.element(boundBy: 0).tap()
        tap("New folder")
        seen("Open Your health")
    }

    func testAddMedicineOrderAndMarkOrdered() {
        launchSeed("start")
        tap("Start Your health")
        tap("Start")
        tap("Add a medicine")

        write("Ramipril", into: app.textFields["Name"])
        write("5 mg", into: app.textFields["Strength"])
        write("1", into: app.textFields["How many a day"])
        write("28", into: app.textFields["In a full pack"])
        tap("Save")

        seen("Order by")
        tap("Order now")
        seen("Order Ramipril")
        tap("I ordered")
        seen("Redeem Ramipril")
    }

    func testKeepWaitingItemMovesToMedicines() {
        launchSeed("check")
        seen("Check these")
        seen("Bisoprolol")
        tap("Keep: Bisoprolol")
        seen("Bisoprolol 2.5 mg")
        XCTAssertFalse(app.buttons["Keep: Bisoprolol"].waitForExistence(timeout: 2))
    }

    func testExplainChatShowsReportAndCallCard() {
        launchSeed("explain", region: "DE")
        seen("Explain: Befund Radiologie.pdf")
        seen("Explain this report.")
        let callCard = app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS %@", "WHOM TO CALL")).firstMatch
        for _ in 0..<4 {
            if callCard.exists || app.staticTexts["Whom to call"].exists { break }
            app.swipeUp()
        }
        seen("112")
        seen("116117")
        seen("Open the report")
    }

    func testLockedFolderShelfRowAndGateHideContent() {
        launchSeed("locked")
        seen("Your health, locked")
        XCTAssertFalse(app.staticTexts["Ramipril"].exists)

        app.terminate()
        launchSeed("locked-page")
        seen("Your health, locked")
        seen("Unlock")
        XCTAssertFalse(app.staticTexts["Ramipril"].exists)
    }
}
