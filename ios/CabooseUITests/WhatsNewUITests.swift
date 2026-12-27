import XCTest

/// The line on Chats after an update, and the page it opens.
final class WhatsNewUITests: ScreenTest {
    private let line = "Caboose was updated. What's new"

    private func launch(had: String?) {
        app.terminate()
        app.launchArguments = textSize("normal")
        app.launchEnvironment = ["CABOOSE_FRESH": "1", "CABOOSE_SEED_THEME": "light", "CABOOSE_SEED_SHELL": "home18", "CABOOSE_SERVER_URL": server.url]
        if let had { app.launchEnvironment["CABOOSE_NEWS_HAD"] = had }
        app.launch()
        XCTAssert(app.staticTexts["chats-title"].waitForExistence(timeout: patience))
    }

    func testTheCrossEndsTheLineAndNothingMoves() {
        launch(had: "0.17.0")
        XCTAssert(app.buttons[line].waitForExistence(timeout: patience))
        let memory = button("About me"), at = memory.frame
        app.buttons["Close: Caboose was updated"].tap()
        XCTAssert(app.buttons[line].waitForNonExistence(timeout: patience))
        screenAtRest()
        XCTAssertEqual(memory.frame, at)
    }

    func testTheLineOpensThePageWithTheRuleOnce() {
        launch(had: "0.17.0")
        app.buttons[line].tap()
        XCTAssert(app.navigationBars["What's new"].waitForExistence(timeout: patience))
        seen("You had 0.17.0 before")
        app.buttons["Done"].firstMatch.tap()
        XCTAssert(app.staticTexts["chats-title"].waitForExistence(timeout: patience))
        XCTAssert(app.buttons[line].waitForNonExistence(timeout: patience))
        openSettings()
        // The row of Settings, not "More for" of a chat behind the sheet.
        let more = app.buttons.matching(NSPredicate(format: "label == 'More' OR label BEGINSWITH 'More,'")).firstMatch
        XCTAssert(more.waitForExistence(timeout: patience))
        more.tap()
        tap("What's new")
        XCTAssert(app.navigationBars["What's new"].waitForExistence(timeout: patience))
        XCTAssert(app.staticTexts["0.17.0"].waitForExistence(timeout: patience))
        XCTAssertFalse(app.staticTexts["You had 0.17.0 before"].exists)
    }

    func testAFirstInstallHasNoLine() {
        launch(had: nil)
        XCTAssert(button("About me").waitForExistence(timeout: patience))
        XCTAssertFalse(app.buttons[line].exists)
    }
}

/// Pictures of the line on Chats, the row under More and the page, light and dark, normal and largest text.
final class WhatsNewShotsUITests: ScreenTest {
    private var folder: URL {
        let f = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0].appending(path: "whats-new-shots", directoryHint: .isDirectory)
        try? FileManager.default.createDirectory(at: f, withIntermediateDirectories: true)
        return f
    }

    private func shot(_ name: String) {
        let image = XCUIScreen.main.screenshot()
        let a = XCTAttachment(screenshot: image); a.name = name; a.lifetime = .keepAlways; add(a)
        try? image.pngRepresentation.write(to: folder.appending(path: "ios-\(name).png"))
    }

    private func tour(_ size: String) {
        app.terminate()
        XCUIDevice.shared.appearance = .light
        app.launchArguments = textSize(size)
        app.launchEnvironment = ["CABOOSE_FRESH": "1", "CABOOSE_SEED_THEME": "light", "CABOOSE_SEED_SHELL": "home18", "CABOOSE_SERVER_URL": server.url, "CABOOSE_NEWS_HAD": "0.17.0"]
        app.launch()
        let line = app.buttons["Caboose was updated. What's new"]
        XCTAssert(line.waitForExistence(timeout: patience))
        lightAndDark { shot("chats-\($0)-\(size)") }
        line.tap()
        XCTAssert(app.navigationBars["What's new"].waitForExistence(timeout: patience))
        lightAndDark { shot("page-\($0)-\(size)") }
        for n in 1...(size == "normal" ? 1 : 4) {
            app.swipeUp()
            lightAndDark { shot("page-\(n)-\($0)-\(size)") }
        }
        // The bar of Chats is behind the sheet.
        app.navigationBars["What's new"].buttons.firstMatch.tap()
        // Not "About me" of the page behind the sheet.
        let about = app.buttons["About"].firstMatch
        for _ in 0..<4 where !(about.waitForExistence(timeout: 2) && about.isHittable) { app.swipeUp() }
        XCTAssert(about.isHittable)
        lightAndDark { shot("more-\($0)-\(size)") }
        app.buttons["Done"].firstMatch.tap()
        XCTAssert(line.waitForNonExistence(timeout: patience))
        lightAndDark { shot("chats-after-\($0)-\(size)") }
    }

    func testNormal() { tour("normal") }
    func testLargest() { tour("largest") }
}
