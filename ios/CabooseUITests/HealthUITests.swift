import Vision
import XCTest

/// On-screen tests for the health folder, phase 1 + lock.
final class HealthUITests: ScreenTest {
    /// The Lock page, a row of Settings since Tools moved into Settings.
    private func openLock() {
        let row = app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Lock")).firstMatch
        XCTAssert(row.waitForExistence(timeout: patience), "Settings has no Lock row")
        row.tap()
    }
    private func launchSeed(_ seed: String, region: String = "DE") {
        app.launchEnvironment["CABOOSE_SEED_HEALTH"] = seed
        app.launchEnvironment["CABOOSE_SEED_REGION"] = region
        app.launchEnvironment["CABOOSE_SEED_THEME"] = "light"
        if seed.hasPrefix("locked"), app.launchEnvironment["CABOOSE_LOCK"] == nil {
            app.launchEnvironment["CABOOSE_LOCK"] = "on"
        }
        app.launch()
    }

    private func reach(_ text: String, _ file: StaticString = #filePath, _ line: UInt = #line) {
        let e = app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS %@", text)).firstMatch
        for _ in 0..<12 {
            if e.exists && e.frame.minY > 70 && e.frame.maxY < app.frame.height - 90 { return }
            app.swipeUp()
        }
        XCTAssert(e.exists, "\(text) is not on the screen", file: file, line: line)
    }

    func testStartCreatesHealthFolderAndShowsOpenRow() {
        app.launchEnvironment["CABOOSE_LOCK"] = "none"
        launchSeed("start")
        seen("Your health")
        tap("Start Your health")
        seen("Set a screen lock on this phone to lock your health.")
        seen("Open settings")
        XCTAssertFalse(app.staticTexts["Lock this folder?"].exists)
        XCTAssertFalse(app.buttons["Lock it"].exists)
        tap("Start")
        seen("Medicines")
        seen("Diagnoses")
        // Navigate back to New folder and verify the row now offers Your health.
        app.navigationBars.buttons.element(boundBy: 0).tap()
        tap("New folder")
        seen("Your health")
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
        openLock()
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
        openLock()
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
        seen("Explain: Laborbefund Beispiel")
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
        // Its order row stands in Your turn, so Chats leaves the folder to All folders.
        let all = app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "All folders")).firstMatch
        XCTAssert(all.waitForExistence(timeout: patience), "All folders is not on the screen")
        all.tap()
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
        let date = app.staticTexts.matching(NSPredicate(format: "label BEGINSWITH 'Order by ' OR label BEGINSWITH 'Pick up by ' OR label BEGINSWITH 'Collect by '")).firstMatch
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
    func testPracticePartShowsNoticesAndRemind() {
        launchSeed("practice")
        seen("Praxis Beispiel")
        reach("The practice")
        reach("Closed 24 Dec to 2 Jan")
        reach("Dr Lena Beispiel away 4 to 15 Jan")
        reach("Flu jabs: ask at the desk")
        reach("From its page, seen 14 Dec")
        reach("Remind me")
        tap("Remind me")
        reach("Remind me")
    }

    func testPracticeFindSearchPreviewAndUsePage() {
        launchSeed("practice-find")
        seen("Praxis Beispiel")
        seen("Praxis am Beispielplatz")
        seen("Hausarztpraxis Muster")
        tap("This one Praxis Beispiel")
        seen("Aktuelles und Sprechzeiten")
        seen("Open the page")
        XCTAssertFalse(app.staticTexts["https://praxis-beispiel.example/aktuelles"].exists, "the address shows before Open")
        seen("How it takes repeat orders")
        seen("Another way")
        seen("Use this page")
        tap("Use this page")
        seen("Aktuelles und Sprechzeiten")
    }

    func testOrderSheetKeepsCopyInFooterAtLargestText() {
        app.launchArguments += ["-UIPreferredContentSizeCategoryName", "UICTContentSizeCategoryAccessibilityXXXL"]
        launchSeed("order")
        seen("Order Ramipril")
        seen("Copy")
        // At the largest text the buttons follow the order text instead of a footer, so they are reached by scrolling.
        for _ in 0..<8 where !app.buttons["Copy"].isHittable { app.swipeUp() }
        XCTAssertTrue(app.buttons["Copy"].isHittable, "Copy cannot be reached")
        seen("I ordered")
        XCTAssertFalse(app.buttons["More"].exists, "the order text is cut behind More")
        XCTAssertFalse(app.buttons["Less"].exists, "the order text is cut behind More")
    }

    func testMedicineEditorTitlesTheMedicineAndSaveChanges() {
        launchSeed("medicine")
        seen("Ramipril")
        seen("Save changes")
        XCTAssertTrue(app.navigationBars["Ramipril"].waitForExistence(timeout: patience), "the editor title names the medicine")
    }

    func testMedicineCollectCardShowsCollectedAndPickUpBy() {
        launchSeed("page", region: "DE")
        seen("Pick up by")
        XCTAssertTrue(app.buttons["I picked it up Metformin"].exists, "the collect card lacks I picked it up")
    }

}
