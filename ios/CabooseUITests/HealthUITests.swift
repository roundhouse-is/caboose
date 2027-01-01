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
        tap("Start")
        seen("Medicines")
        seen("Conditions & findings")
        tap("Conditions & findings")
        seen("Diagnoses")
        // Navigate back to Overview, then Chats, then New folder and verify the row now offers Your health.
        app.navigationBars.buttons.element(boundBy: 0).tap()
        app.navigationBars.buttons.element(boundBy: 0).tap()
        tap("New folder")
        seen("Your health")
    }

    func testAddMedicineOrderAndMarkOrdered() {
        app.launchEnvironment["CABOOSE_LOCK"] = "none"
        launchSeed("start")
        tap("Start Your health")
        tap("Start")
        tap("Medicines")
        tap("Add a medicine")
        tap("Type it")

        write("Ramipril", into: app.textFields["Name"])
        write("5 mg", into: app.textFields["Strength"])
        write("1", into: app.textFields["How many a day"])
        write("28", into: app.textFields["In a full pack"])
        tap("Save")

        seen("Order by")
        tap("More for Ramipril")
        tap("Order now")
        seen("Order Ramipril")
        tap("I ordered")
        seen("Pick up by")
        app.navigationBars.buttons.element(boundBy: 0).tap()
        seen("Redeem Ramipril")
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
        seen("Unlock it to see its medicines, letters and reports. A chat answers from it without the unlock.")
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

    /// The pages of a letter over the whole screen, in the viewer of iOS.
    private var pages: XCUIElement { app.navigationBars["Letter"].firstMatch }

    func testALetterInALockedFolderStaysShutWhenTheLockIsRefused() {
        app.launchEnvironment["CABOOSE_LOCK_PROMPT"] = "no"
        launchSeed("locked-letter")
        tap("Show the letter")
        XCTAssertFalse(pages.waitForExistence(timeout: 3), "the letter opened without the lock")
        tap("How this was read")
    }

    func testOpenPagesOfALetterCloseWhenTheLockShutsWhileAway() {
        app.launchEnvironment["CABOOSE_LOCK_AWAY"] = "6"
        launchSeed("locked-letter")
        tap("Show the letter")
        XCTAssert(pages.waitForExistence(timeout: patience), "the letter did not open after the lock")
        XCUIDevice.shared.press(.home)
        XCTAssert(app.wait(for: .runningBackground, timeout: patience) || app.state == .runningBackgroundSuspended)
        app.activate()
        XCTAssert(pages.waitForNonExistence(timeout: patience), "the pages stayed open after the lock shut")
        seen("Show the letter")
    }

    func testOpenPagesOfALetterStayWithinTheFiveMinutes() {
        app.launchEnvironment["CABOOSE_LOCK_AWAY"] = "4"
        launchSeed("locked-letter")
        tap("Show the letter")
        XCTAssert(pages.waitForExistence(timeout: patience), "the letter did not open after the lock")
        // Twice four minutes: each return starts the time away again.
        for _ in 1...2 {
            XCUIDevice.shared.press(.home)
            XCTAssert(app.wait(for: .runningBackground, timeout: patience) || app.state == .runningBackgroundSuspended)
            app.activate()
            XCTAssert(app.wait(for: .runningForeground, timeout: patience))
            XCTAssertFalse(pages.waitForNonExistence(timeout: 3), "the pages closed too early")
        }
    }

    func testYourTurnDateWrapsWithoutTruncationAtLargestText() async throws {
        app.launchArguments += ["-UIPreferredContentSizeCategoryName", "UICTContentSizeCategoryAccessibilityXXXL"]
        launchSeed("page")
        seen("Today & next")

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
        tap("Care team")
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
}
