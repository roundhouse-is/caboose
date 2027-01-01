import XCTest

/// Pictures of round 2a and the changed health screens, light and dark, normal and largest text.
final class Health2aShotsUITests: ScreenTest {
    private var folder: URL {
        let path = ProcessInfo.processInfo.environment["SHOTS_DIR"] ?? FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0].appending(path: "health2a-iphone-shots").path
        let url = URL(filePath: path, directoryHint: .isDirectory)
        try? FileManager.default.createDirectory(at: url, withIntermediateDirectories: true)
        return url
    }

    private func shot(_ name: String) {
        let image = XCUIScreen.main.screenshot()
        let a = XCTAttachment(screenshot: image); a.name = name; a.lifetime = .keepAlways; add(a)
        try? image.pngRepresentation.write(to: folder.appending(path: "\(name).png"))
    }

    private func reach(_ text: String) {
        let e = app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS %@", text)).firstMatch
        for _ in 0..<14 {
            if e.exists && e.frame.maxY > 160 && (e.frame.minY < app.frame.height - 250 || e.frame.maxY < app.frame.height - 90) { return }
            // A fast swipe carries the row past the screen, and then it is not drawn any more.
            app.swipeUp(velocity: .slow)
        }
        XCTAssert(e.exists, "\(text) is not on the screen")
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

    private func run(size: String) {
        func tag(_ look: String) -> String { "\(look)-\(size)" }

        launch("practice", size: size)
        tap("Care team")
        reach("The practice")
        reach("Flu jabs: ask at the desk")
        lightAndDark { shot("practice-part-\(tag($0))") }

        launch("practice-find", size: size)
        XCTAssertTrue(app.staticTexts["Praxis am Beispielplatz"].waitForExistence(timeout: patience))
        lightAndDark { shot("practice-find-results-\(tag($0))") }
        let one = app.buttons["This one Praxis Beispiel"].firstMatch
        if one.waitForExistence(timeout: patience) { one.tap() }
        seen("Use this page")
        lightAndDark { shot("practice-find-page-\(tag($0))") }

        launch("practice-card", size: size)
        seen("How it takes repeat orders")
        lightAndDark { shot("practice-card-\(tag($0))") }

        launch("order", size: size)
        XCTAssertTrue(app.buttons["Copy"].waitForExistence(timeout: patience))
        lightAndDark { shot("order-sheet-\(tag($0))") }

        launch("medicine", size: size)
        XCTAssertTrue(app.buttons["Save changes"].waitForExistence(timeout: patience))
        lightAndDark { shot("medicine-editor-\(tag($0))") }
        for _ in 0..<6 { app.swipeUp() }
        lightAndDark { shot("medicine-editor-end-\(tag($0))") }

        launch("page", size: size, region: "DE")
        tap("Medicines")
        reach("Pick up by")
        lightAndDark { shot("medicine-collect-\(tag($0))") }
    }

    func testNormal() { run(size: "normal") }
    func testLargest() { run(size: "largest") }
}
