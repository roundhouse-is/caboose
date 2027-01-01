import XCTest

final class ReportUITests: ScreenTest {
    /// The simulator has no mail app, so the button leads to the share sheet.
    func testAnAnswerIsReported() {
        server.add(.words("The turntable is 23 m long."))
        open()
        say("How long is the turntable?")
        seen("23 m long")
        app.buttons["More"].tap()
        app.buttons["Who wrote this"].tap()
        seen("Written by stand-in-9b.")
        app.buttons["Close"].tap()
        app.buttons["More"].tap()
        app.buttons["Report this answer"].tap()
        // The tests are built with the version of the app.
        let version = Bundle(for: Self.self).object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? "no version"
        seen("Caboose \(version), iPhone")
        seen("A chat")
        seen("The one you picked, 6 words")
        app.buttons["Show: Answer"].tap()
        seen("The turntable is 23 m long.")
        app.buttons["Send by mail"].tap()
        XCTAssert(app.otherElements["ActivityListView"].waitForExistence(timeout: patience))
    }

    /// From a page of Settings to the last row, with a key in the words.
    func testAProblemIsReportedFromSettings() {
        open()
        openSettings()
        app.buttons["Look, System"].tap()
        XCTAssert(app.navigationBars["Look"].waitForExistence(timeout: patience))
        app.navigationBars["Look"].buttons["BackButton"].tap()
        let row = app.buttons["Report a problem or a wish"]
        XCTAssert(row.waitForExistence(timeout: patience))
        row.tap()
        XCTAssert(app.navigationBars["Report"].waitForExistence(timeout: patience))
        XCTAssert(app.staticTexts["Look"].exists && !app.buttons["Send by mail"].isEnabled)
        app.textFields["What is wrong?"].tap()
        app.textFields["What is wrong?"].typeText("password: Lantern77 fails")
        seen("A key is taken out")
        app.buttons["It is not a key, put it back"].tap()
        XCTAssert(app.buttons["It is not a key, put it back"].waitForNonExistence(timeout: patience))
        app.buttons["Change: Page"].tap()
        app.buttons["A chat"].tap()
        XCTAssert(app.staticTexts["A chat"].waitForExistence(timeout: patience))
        app.buttons["I miss something"].tap()
        XCTAssert(app.staticTexts["A chat"].waitForNonExistence(timeout: patience))
        XCTAssert(app.buttons["Send by mail"].isEnabled)
    }

    /// An unsent report survives Done and a relaunch, and clears on Discard draft.
    func testDraftStaysAfterDoneAndRelaunchAndClearsOnDiscard() {
        func openReport() {
            openSettings()
            let row = app.buttons["Report a problem or a wish"]
            XCTAssert(app.navigationBars["Settings"].waitForExistence(timeout: patience))
            for _ in 0..<4 where !row.isHittable { app.swipeUp() }
            settled(row)
            row.tap()
            XCTAssert(app.navigationBars["Report"].waitForExistence(timeout: patience))
        }

        open()
        openReport()
        let field = app.textFields["What is wrong?"]
        field.tap()
        field.typeText("The Save button does nothing.")
        app.buttons["Done"].tap()

        openReport()
        XCTAssertEqual(app.textFields["What is wrong?"].value as? String, "The Save button does nothing.")
        XCTAssert(app.buttons["Send by mail"].isEnabled)

        app.terminate()
        app.launchEnvironment.removeValue(forKey: "CABOOSE_FRESH")
        app.launch()
        seen("What are we working on?")
        openReport()
        XCTAssertEqual(app.textFields["What is wrong?"].value as? String, "The Save button does nothing.")
        XCTAssert(app.buttons["Send by mail"].isEnabled)

        let discard = app.buttons["Discard draft"]
        for _ in 0..<3 where !discard.isHittable { app.swipeUp() }
        XCTAssert(discard.waitForExistence(timeout: patience))
        discard.tap()
        XCTAssert(!app.buttons["Send by mail"].isEnabled)
        app.buttons["Done"].tap()

        openReport()
        XCTAssert(!app.buttons["Send by mail"].isEnabled)
    }

    /// Answer report drafts from a temporary chat are never saved to disk.
    func testTemporaryAnswerDraftIsNotSaved() {
        server.add(.words("The turntable is 23 m long."))
        open()
        app.switches["Temporary chat"].tap()
        seen("Nothing is saved")
        say("How long is the turntable?")
        seen("23 m long")
        app.buttons["More"].tap()
        app.buttons["Report this answer"].tap()
        XCTAssert(app.navigationBars["Report"].waitForExistence(timeout: patience))
        let field = app.textFields["What is wrong with the answer?"]
        field.tap()
        field.typeText("Draft from temp chat.")
        app.buttons["Close"].tap()
        XCTAssert(app.navigationBars["Report"].waitForNonExistence(timeout: patience))
        app.buttons["More"].tap()
        app.buttons["Report this answer"].tap()
        XCTAssert(app.navigationBars["Report"].waitForExistence(timeout: patience))
        XCTAssert((app.textFields["What is wrong with the answer?"].value as? String ?? "").isEmpty)
    }

    /// At the largest text size, typing a multi-line draft keeps the field whole above the footer and keyboard, with Send by mail reachable.
    func testTheFieldStaysWholeAboveTheKeyboardAtTheLargestText() {
        app.launchArguments = textSize("largest")
        open()
        turnOn("Make a picture")
        say("A small red train")
        XCTAssert(app.buttons["A small red train"].waitForExistence(timeout: patience))
        tap("More")
        tap("Report this answer")
        XCTAssert(app.navigationBars["Report"].waitForExistence(timeout: patience))

        let nav = app.navigationBars["Report"]
        let send = app.buttons["Send by mail"]
        XCTAssert(send.waitForExistence(timeout: patience))
        settled(send)
        // Drag inside the scroll area above the pinned footer, since app.swipeUp() hits the footer buttons at AX5.
        func scrollUp() {
            let fromY = send.frame.minY - 24
            let toY = nav.frame.maxY + 24
            guard fromY > toY else { return }
            let start = app.coordinate(withNormalizedOffset: .zero).withOffset(CGVector(dx: app.frame.midX, dy: fromY))
            let end = app.coordinate(withNormalizedOffset: .zero).withOffset(CGVector(dx: app.frame.midX, dy: toY))
            start.press(forDuration: 0.05, thenDragTo: end)
        }

        let field = app.textFields["What is wrong with the answer?"]
        for _ in 0..<4 where !field.isHittable { scrollUp() }
        focus(field)
        let keys = app.keyboards.firstMatch
        XCTAssert(keys.waitForExistence(timeout: patience))
        let draft = "Save button did nothing on this page."
        write(draft)
        settled(field)

        XCTAssert(send.waitForExistence(timeout: patience) && send.isHittable && send.isEnabled, "Send by mail is not reachable while typing")
        XCTAssertLessThanOrEqual(send.frame.maxY, keys.frame.minY + 1, "Send by mail is covered by the keyboard")
        XCTAssertGreaterThanOrEqual(field.frame.minY, nav.frame.maxY - 1, "The top of the field is under the navigation bar")
        XCTAssertLessThanOrEqual(field.frame.maxY, send.frame.minY + 1, "The field is covered by the footer")
        XCTAssertLessThanOrEqual(field.frame.maxY, keys.frame.minY + 1, "The field is covered by the keyboard")
        // At AX5 two lines of body text plus padding are about 157 pt; one line is under 90 pt.
        XCTAssertGreaterThanOrEqual(field.frame.height, 150, "Only one or two lines of the field show above the keyboard")
        XCTAssertEqual(field.value as? String, draft)

        let top = app.coordinate(withNormalizedOffset: .init(dx: 0.5, dy: 0.3))
        top.press(forDuration: 0.1, thenDragTo: app.coordinate(withNormalizedOffset: .init(dx: 0.5, dy: 0.98)))
        XCTAssert(nav.exists, "The words are lost with the page")
        if keys.exists {
            let heading = app.staticTexts["This goes with it"]
            for _ in 0..<4 where keys.exists && !(heading.exists && heading.isHittable && heading.frame.midY < send.frame.minY) { scrollUp() }
            if keys.exists, heading.waitForExistence(timeout: 2), heading.isHittable, heading.frame.midY < send.frame.minY { heading.tap() }
        }
        XCTAssert(keys.waitForNonExistence(timeout: patience), "The keyboard did not close")
        let share = app.buttons["Share with the picture"]
        XCTAssert(share.waitForExistence(timeout: patience) && share.isHittable, "Share with the picture did not return after typing")
    }
}

/// Pictures of the row in Settings and of the page, light and dark, normal and largest text.
final class ReportShotsUITests: ScreenTest {
    private func shot(_ name: String) {
        let a = XCTAttachment(screenshot: XCUIScreen.main.screenshot()); a.name = name; a.lifetime = .keepAlways; add(a)
    }
    private func tour(_ size: String) {
        app.launchArguments = textSize(size)
        app.launchEnvironment["CABOOSE_SEED_THEME"] = "light"
        open()
        openSettings()
        let row = app.buttons["Report a problem or a wish"]
        XCTAssert(app.navigationBars["Settings"].waitForExistence(timeout: patience))
        for _ in 0..<4 where !row.isHittable { app.swipeUp() }
        settled(row)
        lightAndDark { shot("settings-\($0)-\(size)") }
        row.tap()
        XCTAssert(app.navigationBars["Report"].waitForExistence(timeout: patience))
        lightAndDark { shot("empty-\($0)-\(size)") }
        let field = app.textFields["What is wrong?"]
        field.tap()
        field.typeText("It does not take my key sk-abcdefghijklmnop1234 although I copied it.")
        lightAndDark { shot("typing-\($0)-\(size)") }
        let near = app.coordinate(withNormalizedOffset: .init(dx: 0.5, dy: 0.3))
        near.press(forDuration: 0.1, thenDragTo: app.coordinate(withNormalizedOffset: .init(dx: 0.5, dy: 0.98)))
        XCTAssert(app.navigationBars["Report"].exists, "The words are lost with the page")
        if app.keyboards.firstMatch.exists { app.staticTexts["A key is taken out"].tap() }
        XCTAssert(app.keyboards.firstMatch.waitForNonExistence(timeout: patience))
        lightAndDark { shot("key-\($0)-\(size)") }
        app.swipeUp()
        lightAndDark { shot("goes-\($0)-\(size)") }
    }
    func testNormal() { tour("normal") }
    func testLargest() { tour("largest") }
}
