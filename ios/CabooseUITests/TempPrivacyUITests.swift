import XCTest

/// UI happy-path and AX5 legibility tests for temporary chat privacy (#478, #479, #480, #482, #483, #484).
@MainActor final class TempPrivacyUITests: ScreenTest {
    func testPrivacySheetSwitchesProviderAndMemorySummaryFlow() {
        open()
        app.switches["Temporary chat"].tap()
        seen("Nothing is saved here.")

        let status = app.staticTexts["temp-status-line"].firstMatch
        XCTAssert(status.waitForExistence(timeout: patience))
        XCTAssertTrue(status.label.contains("No save"))
        XCTAssertTrue(status.label.contains("Web on"))

        let privacyBtn = app.buttons["temp-privacy-button"].firstMatch
        XCTAssert(privacyBtn.waitForExistence(timeout: patience))
        XCTAssertGreaterThanOrEqual(privacyBtn.frame.height, 44)
        XCTAssertGreaterThanOrEqual(privacyBtn.frame.width, 44)
        privacyBtn.tap()

        seen("Temporary chat privacy")
        seen("Stays on this phone")
        seen("Can leave this phone")
        seen("Still limited")

        tap("What is hidden?")
        seen("Hidden first")
        seen("Still leaves")

        tap("Switches for this chat")
        seen("Changes apply here only.")
        let webSwitch = app.switches.matching(NSPredicate(format: "label BEGINSWITH %@", "Web search")).firstMatch
        XCTAssert(webSwitch.waitForExistence(timeout: patience))
        webSwitch.tap()
        seen("Web off")
        seen("Use Private mode")

        app.navigationBars.buttons.firstMatch.tap()
        tap("Search provider")
        seen("Recommended")
        seen("Free page readers: Off.")
        seen("visible without a proxy")

        app.navigationBars.buttons.firstMatch.tap()
        tap("Memory summary and reset")
        seen("About me")
        seen("Nowledge Mem")
        seen("Past-chat search")
        seen("Reset memory")
        seen("Earlier ordinary chats sent to your AI provider may still exist there.")
        tap("Individual switches")
        seen("Lets ordinary chats search earlier chats.")
    }

    func testRedactionReviewLocalRestoreAndCopyWarningFlow() {
        server.add(.words("Hi [NAME_1], got [EMAIL_1]."))
        open()
        app.switches["Temporary chat"].tap()
        seen("Nothing is saved here.")

        say("Contact Nora Lind at nora.lind@example.test")
        seen("Hide 2 details before send?")
        app.buttons["What is hidden?"].firstMatch.tap()
        seen("Hidden first")

        app.buttons["Send with placeholders"].firstMatch.tap()
        seen("Contact [NAME_1] at [EMAIL_1]")
        seen("2 details hidden before send")
        seen("Hi Nora Lind, got nora.lind@example.test.")
        seen("Restored on this phone")

        let copyBtn = app.buttons["Copy"].firstMatch
        XCTAssert(copyBtn.waitForExistence(timeout: patience))
        copyBtn.tap()
        seen("Copy outside chat?")
        app.buttons["Cancel"].firstMatch.tap()
        XCTAssert(app.staticTexts["Copy outside chat?"].waitForNonExistence(timeout: patience))
    }

    func testLargestTextPrivacyControlsStayReadable() {
        app.launchArguments = textSize("largest")
        open()
        app.switches["Temporary chat"].tap()
        seen("Nothing is saved here.")

        let status = app.staticTexts["temp-status-line"].firstMatch
        let privacyBtn = app.buttons["temp-privacy-button"].firstMatch
        XCTAssert(status.waitForExistence(timeout: patience))
        XCTAssert(privacyBtn.waitForExistence(timeout: patience))
        XCTAssertGreaterThanOrEqual(privacyBtn.frame.height, 44)
        XCTAssertLessThanOrEqual(privacyBtn.frame.maxX, app.frame.maxX + 0.5)
        XCTAssertLessThanOrEqual(status.frame.maxX, app.frame.maxX + 0.5)

        privacyBtn.tap()
        seen("Temporary chat privacy")
        seen("Stays on this phone")
        for _ in 0..<4 where !app.staticTexts["Still limited"].exists { app.swipeUp() }
        seen("Still limited")
    }
}
