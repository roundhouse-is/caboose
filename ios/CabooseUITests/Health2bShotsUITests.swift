import XCTest

/// Pictures of round 2b screens, light and dark, normal and largest text.
final class Health2bShotsUITests: ScreenTest {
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
        ]
        app.launch()
    }

    private func scrollSheetToEnd(_ buttonLabel: String) {
        let scroll = app.scrollViews.firstMatch
        let btn = scroll.buttons[buttonLabel].firstMatch
        for _ in 0..<10 {
            if btn.exists && btn.isHittable && btn.frame.maxY < app.frame.height - 20 { break }
            if scroll.exists { scroll.swipeUp() } else { app.swipeUp() }
        }
        XCTAssertTrue(btn.waitForExistence(timeout: 4), "\(buttonLabel) not found after scrolling")
        XCTAssertTrue(btn.isHittable, "\(buttonLabel) not hittable after scrolling")
    }

    private func run2b1(size: String) {

        launch("order-form", size: size)
        XCTAssertTrue(app.buttons["Open the form"].waitForExistence(timeout: patience))
        lightAndDark { shot("ios-order-form-\($0)-\(size)") }
        if size == "largest" {
            switchLook("light")
            scrollSheetToEnd("I ordered")
            shot("ios-order-form-light-largest-end")
        }

        launch("order-mail", size: size)
        XCTAssertTrue(app.buttons["Write to the practice"].waitForExistence(timeout: patience))
        lightAndDark { shot("ios-order-mail-\($0)-\(size)") }
        if size == "largest" {
            switchLook("light")
            scrollSheetToEnd("I ordered")
            shot("ios-order-mail-light-largest-end")
        }

        launch("order-mail-draft", size: size)
        XCTAssertTrue(app.staticTexts["Send this mail?"].waitForExistence(timeout: patience))
        lightAndDark { shot("ios-order-mail-draft-\($0)-\(size)") }
    }

    func test2b1Normal() { run2b1(size: "normal") }
    func test2b1Largest() { run2b1(size: "largest") }
}

/// Pictures of round 2b.2 redeem screens, light and dark, normal and largest text.
final class Health2b2ShotsUITests: ScreenTest {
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
        ]
        app.launch()
    }

    private func scrollTo(_ el: XCUIElement, swipes: Int = 8) -> Bool {
        if el.waitForExistence(timeout: 5) {
            for _ in 0..<4 where !el.isHittable { app.swipeUp() }
            return true
        }
        for _ in 0..<swipes {
            app.swipeUp()
            if el.exists {
                for _ in 0..<2 where !el.isHittable { app.swipeUp() }
                return true
            }
        }
        return false
    }

    private func run2b2(size: String) {

        launch("redeem-ask", size: size)
        XCTAssertTrue(app.navigationBars.firstMatch.waitForExistence(timeout: patience))
        tap("Medicines")
        let askEl = app.staticTexts["How do you redeem a prescription?"]
        XCTAssertTrue(scrollTo(askEl))
        lightAndDark { shot("ios-redeem-ask-\($0)-\(size)") }

        launch("redeem", size: size)
        XCTAssertTrue(app.navigationBars.firstMatch.waitForExistence(timeout: patience))
        tap("Medicines")
        let openEl = app.buttons["Open the E-Rezept app"]
        XCTAssertTrue(scrollTo(openEl))
        lightAndDark { shot("ios-redeem-app-\($0)-\(size)") }

        launch("redeem-card", size: size)
        XCTAssertTrue(app.navigationBars.firstMatch.waitForExistence(timeout: patience))
        tap("Medicines")
        let cardEl = app.staticTexts["Take your card to the pharmacy."]
        XCTAssertTrue(scrollTo(cardEl))
        lightAndDark { shot("ios-redeem-card-\($0)-\(size)") }
    }

    func test2b2Normal() { run2b2(size: "normal") }
    func test2b2Largest() { run2b2(size: "largest") }
}

/// Pictures of round 2b.3 covered-code paper line, light and dark, normal and largest text.
final class Health2b3ShotsUITests: ScreenTest {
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
        ]
        app.launch()
    }

    private func scrollTo(_ el: XCUIElement, swipes: Int = 14) -> Bool {
        if el.waitForExistence(timeout: 5) {
            for _ in 0..<4 where !el.isHittable { app.swipeUp() }
            return true
        }
        for _ in 0..<swipes {
            app.swipeUp()
            if el.exists {
                for _ in 0..<2 where !el.isHittable { app.swipeUp() }
                return true
            }
        }
        return false
    }

    private func run2b3(size: String) {
        launch("covered", size: size)
        XCTAssertTrue(app.navigationBars.firstMatch.waitForExistence(timeout: patience))
        tap("Documents")
        let coveredLine = app.staticTexts["Barcodes are hidden before upload."]
        XCTAssertTrue(scrollTo(coveredLine))
        lightAndDark { shot("ios-covered-\($0)-\(size)") }
    }

    func test2b3Normal() { run2b3(size: "normal") }
    func test2b3Largest() { run2b3(size: "largest") }
}
