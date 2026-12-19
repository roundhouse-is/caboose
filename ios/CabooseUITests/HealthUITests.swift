import Vision
import XCTest

/// On-screen tests for the health folder, phase 1 + lock.
final class HealthUITests: ScreenTest {
    private func launchSeed(_ seed: String, region: String = "DE") {
        app.launchEnvironment["CABOOSE_SEED_HEALTH"] = seed
        app.launchEnvironment["CABOOSE_SEED_REGION"] = region
        app.launchEnvironment["CABOOSE_SEED_THEME"] = "light"
        if seed.hasPrefix("locked"), app.launchEnvironment["CABOOSE_LOCK"] == nil {
            app.launchEnvironment["CABOOSE_LOCK"] = "on"
        }
        app.launch()
    }

    func testStartCreatesHealthFolderAndShowsOpenRow() {
        app.launchEnvironment["CABOOSE_LOCK"] = "none"
        launchSeed("start")
        seen("Your health")
        tap("Start Your health")
        seen("Set a screen lock on this phone to lock Your health.")
        seen("Open settings")
        XCTAssertFalse(app.staticTexts["Lock this folder?"].exists)
        XCTAssertFalse(app.buttons["Lock it"].exists)
        tap("Start")
        seen("Medicines")
        seen("Diagnoses")
        // Navigate back to New folder and verify the row now offers Open Your health.
        app.navigationBars.buttons.element(boundBy: 0).tap()
        tap("New folder")
        seen("Open Your health")
    }

    func testOneLockUnlocksTheHealthFolderAndShowsTheSettingsSwitch() {
        app.launchEnvironment["CABOOSE_LOCK"] = "on"
        launchSeed("locked-page")
        seen("Your health is locked")
        seen("Unlock it to see its medicines, letters and reports.")
        tap("Unlock")
        seen("Ramipril")
        XCTAssertFalse(app.staticTexts["Your health is locked"].exists)

        app.navigationBars.buttons.element(boundBy: 0).tap()
        seen("Your health")
        app.buttons["Settings"].tap()
        for _ in 0..<10 where !app.switches["Ask for the screen lock"].exists { app.swipeUp() }
        seen("Lock")
        seen("Ask for the screen lock")
        for _ in 0..<3 where !app.staticTexts.matching(NSPredicate(format: "label CONTAINS %@", "For Your health.")).firstMatch.exists { app.swipeUp() }
        seen("For Your health. It stays open for 5 minutes after you leave it.")
        seen("On")
    }

    func testNoScreenLockHidesTheSwitchAndOffersSettings() {
        app.launchEnvironment["CABOOSE_LOCK"] = "none"
        launchSeed("locked")
        XCTAssertTrue(app.buttons["Settings"].firstMatch.waitForExistence(timeout: patience))
        app.buttons["Settings"].firstMatch.tap()
        for _ in 0..<10 where !app.staticTexts["Set a screen lock on this phone first"].exists { app.swipeUp() }
        seen("Set a screen lock on this phone first")
        for _ in 0..<3 where !app.buttons["Open settings"].isHittable { app.swipeUp() }
        seen("Open settings")
        XCTAssertFalse(app.switches["Ask for the screen lock"].exists)
    }

    func testAddMedicineOrderAndMarkOrdered() {
        app.launchEnvironment["CABOOSE_LOCK"] = "none"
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
        seen("Your health is locked")
        seen("Unlock it to see its medicines, letters and reports.")
        seen("Unlock")
        XCTAssertFalse(app.staticTexts["Ramipril"].exists)

        tap("Unlock")
        seen("Ramipril")
        app.navigationBars.buttons.element(boundBy: 0).tap()
        seen("Your health")
        XCTAssertFalse(app.staticTexts["Your health, locked"].exists)
    }

    func testAppSwitcherCoverHidesHealthPageWhenInactive() {
        launchSeed("locked-page")
        seen("Your health is locked")
        XCUIDevice.shared.press(.home)
        let cover = app.otherElements["lock-cover"]
        XCTAssertTrue(cover.waitForExistence(timeout: patience), "the cover is not over the window while inactive")
        app.activate()
    }

    func testYourTurnDateWrapsWithoutTruncationAtLargestText() async throws {
        app.launchArguments += ["-UIPreferredContentSizeCategoryName", "UICTContentSizeCategoryAccessibilityXXXL"]
        launchSeed("page")
        seen("Your turn")

        let title = app.staticTexts["Order Ramipril"].firstMatch
        let date = app.staticTexts.matching(NSPredicate(format: "label BEGINSWITH 'By ' OR label BEGINSWITH 'It was due by '")).firstMatch
        XCTAssert(title.waitForExistence(timeout: patience), "Order Ramipril is not on the screen")
        XCTAssert(date.waitForExistence(timeout: patience), "Your turn date is not on the screen")

        XCTAssertGreaterThan(
            date.frame.height,
            title.frame.height * 1.4,
            "date did not wrap (date height \(date.frame.height), title height \(title.frame.height), label '\(date.label)')"
        )

        let shot = date.screenshot().image
        let cgImage = try XCTUnwrap(shot.cgImage, "missing screenshot cgImage")
        let request = RecognizeTextRequest()
        let observations = try await request.perform(on: cgImage)
        let rendered = observations.compactMap { $0.topCandidates(1).first?.string }.joined(separator: " ")
        XCTAssertFalse(rendered.contains("..."), "date truncated in pixels: \(rendered)")
        XCTAssertFalse(rendered.contains("…"), "date truncated in pixels: \(rendered)")
        let words = date.label.split(whereSeparator: \.isWhitespace).map(String.init)
        for tail in words.suffix(2) {
            XCTAssertTrue(rendered.contains(tail), "rendered date '\(rendered)' missing '\(tail)' from '\(date.label)'")
        }
    }
}
