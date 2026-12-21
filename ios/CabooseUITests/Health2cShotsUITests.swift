import XCTest

/// Pictures of round 2c.1 mail step, light and dark, normal and largest text.
final class Health2c1ShotsUITests: ScreenTest {
    private var folder: URL {
        let path = ProcessInfo.processInfo.environment["SHOTS_DIR"] ?? FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0].appending(path: "health2b-iphone-shots").path
        let url = URL(filePath: path, directoryHint: .isDirectory)
        try? FileManager.default.createDirectory(at: url, withIntermediateDirectories: true)
        return url
    }

    private func shot(_ name: String) {
        let image = XCUIScreen.main.screenshot()
        let a = XCTAttachment(screenshot: image); a.name = name; a.lifetime = .keepAlways; add(a)
        try? image.pngRepresentation.write(to: folder.appending(path: "\(name).png"))
    }

    private func launch(_ seed: String, size: String, region: String = "DE") {
        app.terminate()
        XCUIDevice.shared.appearance = .light
        app.launchArguments = textSize(size)
        app.launchEnvironment = [
            "CABOOSE_FRESH": "1", "CABOOSE_UNDO_SECONDS": "15",
            "CABOOSE_SEED_HEALTH": seed, "CABOOSE_SEED_THEME": "light", "CABOOSE_SEED_REGION": region,
            "CABOOSE_LOCK": "off",
        ]
        app.launch()
    }

    private func run2c1(size: String) {
        launch("mail-step", size: size)
        XCTAssertTrue(app.staticTexts["Look in your mail too?"].waitForExistence(timeout: patience))
        lightAndDark { shot("ios-mail-step-\($0)-\(size)") }
    }

    func test2c1Normal() { run2c1(size: "normal") }
    func test2c1Largest() { run2c1(size: "largest") }
}

/// Pictures of round 2c.2 someone else's health folder, light and dark, normal and largest text.
final class Health2c2ShotsUITests: ScreenTest {
    private var folder: URL {
        let path = ProcessInfo.processInfo.environment["SHOTS_DIR"] ?? FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0].appending(path: "health2b-iphone-shots").path
        let url = URL(filePath: path, directoryHint: .isDirectory)
        try? FileManager.default.createDirectory(at: url, withIntermediateDirectories: true)
        return url
    }

    private func shot(_ name: String) {
        let image = XCUIScreen.main.screenshot()
        let a = XCTAttachment(screenshot: image); a.name = name; a.lifetime = .keepAlways; add(a)
        try? image.pngRepresentation.write(to: folder.appending(path: "\(name).png"))
    }

    private func launch(_ seed: String, size: String, region: String = "DE", lock: String = "off") {
        app.terminate()
        XCUIDevice.shared.appearance = .light
        app.launchArguments = textSize(size)
        app.launchEnvironment = [
            "CABOOSE_FRESH": "1", "CABOOSE_UNDO_SECONDS": "15",
            "CABOOSE_SEED_HEALTH": seed, "CABOOSE_SEED_THEME": "light", "CABOOSE_SEED_REGION": region,
            "CABOOSE_LOCK": lock,
        ]
        app.launch()
    }

    private func scrollToButton(_ buttonLabel: String) {
        let scroll = app.scrollViews.firstMatch
        let btn = scroll.buttons[buttonLabel].firstMatch
        for _ in 0..<10 {
            if btn.exists && btn.isHittable && btn.frame.maxY < app.frame.height - 20 { break }
            if scroll.exists { scroll.swipeUp() } else { app.swipeUp() }
        }
        XCTAssertTrue(btn.waitForExistence(timeout: 4), "\(buttonLabel) not found after scrolling")
        XCTAssertTrue(btn.isHittable, "\(buttonLabel) not hittable after scrolling")
    }

    private func run2c2(size: String) {
        launch("someone-start", size: size)
        let row = app.buttons.matching(NSPredicate(format: "label CONTAINS[c] %@", "someone else")).firstMatch
        XCTAssertTrue(row.waitForExistence(timeout: patience))
        lightAndDark { shot("ios-someone-start-\($0)-\(size)") }

        launch("someone-whose", size: size, lock: "none")
        XCTAssertTrue(app.staticTexts["Whose health is it?"].waitForExistence(timeout: patience))
        lightAndDark { shot("ios-someone-whose-\($0)-\(size)") }
        if size == "largest" {
            switchLook("light")
            scrollToButton("Start")
            shot("ios-someone-whose-light-largest-end")
        }

        launch("someone-order", size: size)
        XCTAssertTrue(app.staticTexts["Say whose prescription it is: their name and date of birth."].waitForExistence(timeout: patience))
        lightAndDark { shot("ios-someone-order-\($0)-\(size)") }
        if size == "largest" {
            switchLook("light")
            scrollToButton("I ordered")
            shot("ios-someone-order-light-largest-end")
        }

        launch("new-step1-ready", size: size)
        XCTAssertTrue(app.staticTexts["STEP 1 OF 3"].waitForExistence(timeout: patience) || app.staticTexts["Step 1 of 3"].waitForExistence(timeout: 2))
        lightAndDark { shot("ios-new-step1-ready-\($0)-\(size)") }

        launch("new-step2", size: size)
        XCTAssertTrue(app.staticTexts["Fastmail"].waitForExistence(timeout: patience))
        lightAndDark { shot("ios-new-step2-\($0)-\(size)") }

        launch("new-step3", size: size)
        XCTAssertTrue(app.staticTexts["How far back?"].waitForExistence(timeout: patience) || app.staticTexts["HOW FAR BACK?"].waitForExistence(timeout: 2))
        lightAndDark { shot("ios-new-step3-\($0)-\(size)") }
    }

    func test2c2Normal() { run2c2(size: "normal") }
    func test2c2Largest() { run2c2(size: "largest") }
}

/// Pictures of round 2c.3 bring in papers, light and dark, normal and largest text.
final class Health2c3ShotsUITests: ScreenTest {
    private var folder: URL {
        let path = ProcessInfo.processInfo.environment["SHOTS_DIR"] ?? FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0].appending(path: "health2b-iphone-shots").path
        let url = URL(filePath: path, directoryHint: .isDirectory)
        try? FileManager.default.createDirectory(at: url, withIntermediateDirectories: true)
        return url
    }

    private func shot(_ name: String) {
        let image = XCUIScreen.main.screenshot()
        let a = XCTAttachment(screenshot: image); a.name = name; a.lifetime = .keepAlways; add(a)
        try? image.pngRepresentation.write(to: folder.appending(path: "\(name).png"))
    }

    private func launch(_ seed: String, size: String, region: String = "DE") {
        app.terminate()
        XCUIDevice.shared.appearance = .light
        app.launchArguments = textSize(size)
        app.launchEnvironment = [
            "CABOOSE_FRESH": "1", "CABOOSE_UNDO_SECONDS": "15",
            "CABOOSE_SEED_HEALTH": seed, "CABOOSE_SEED_THEME": "light", "CABOOSE_SEED_REGION": region,
            "CABOOSE_LOCK": "off",
        ]
        app.launch()
    }

    private func run2c3(size: String) {
        launch("bring-first", size: size)
        XCTAssertTrue(app.buttons["Add papers"].waitForExistence(timeout: patience))
        lightAndDark { shot("ios-bring-first-\($0)-\(size)") }

        launch("bring-busy", size: size)
        let busyLine = app.staticTexts["Reading 2 of 5"]
        let deadlineBusy = Date().addingTimeInterval(patience)
        var swipesBusy = 0
        while !busyLine.exists && Date() < deadlineBusy && swipesBusy < 12 {
            app.swipeUp()
            swipesBusy += 1
        }
        XCTAssertTrue(busyLine.waitForExistence(timeout: 4))
        lightAndDark { shot("ios-bring-busy-\($0)-\(size)") }

        launch("bring", size: size)
        let summary = app.staticTexts["2 papers added. 1 was already here."]
        let bringBtn = app.buttons["Add papers"]
        let deadline = Date().addingTimeInterval(patience)
        var swipes = 0
        while !(summary.exists && bringBtn.exists && bringBtn.isHittable && bringBtn.frame.maxY < app.frame.height - 20) && Date() < deadline && swipes < 12 {
            app.swipeUp()
            swipes += 1
        }
        XCTAssertTrue(summary.waitForExistence(timeout: 4))
        XCTAssertTrue(bringBtn.exists)
        lightAndDark { shot("ios-bring-\($0)-\(size)") }

        launch("page", size: size)
        XCTAssertTrue(app.buttons["Ask about this"].waitForExistence(timeout: patience))
        lightAndDark { shot("ios-page-\($0)-\(size)") }

        launch("page-diagnoses", size: size)
        XCTAssertTrue(app.navigationBars.firstMatch.waitForExistence(timeout: patience))
        let diagRow = app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS %@", "Arterielle Hypertonie")).firstMatch
        let deadlineDiag = Date().addingTimeInterval(patience)
        var swipesDiag = 0
        while !(diagRow.exists && diagRow.isHittable) && Date() < deadlineDiag && swipesDiag < 16 {
            app.swipeUp()
            swipesDiag += 1
        }
        XCTAssertTrue(diagRow.waitForExistence(timeout: 4))
        lightAndDark { shot("ios-page-diagnoses-\($0)-\(size)") }

        launch("missing", size: size)
        let missingLine = app.staticTexts["The file is no longer on this iPhone. Caboose still has its words."]
        let deadlineMissing = Date().addingTimeInterval(patience)
        var swipesMissing = 0
        while !missingLine.exists && Date() < deadlineMissing && swipesMissing < 12 {
            app.swipeUp()
            swipesMissing += 1
        }
        XCTAssertTrue(missingLine.waitForExistence(timeout: 4))
        lightAndDark { shot("ios-missing-\($0)-\(size)") }
    }

    func test2c3Normal() { run2c3(size: "normal") }
    func test2c3Largest() { run2c3(size: "largest") }
}
