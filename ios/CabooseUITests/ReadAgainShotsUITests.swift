import XCTest

/// Screenshots of reading a kept file again and of a paper that a new picture took the place of, in light and dark, normal and largest text.
/// They go to `SHOTS_DIR`. The folder papers use the seeds of the shop page.
final class ReadAgainShotsUITests: ScreenTest {
    private func shot(_ name: String) {
        let image = XCUIScreen.main.screenshot()
        let a = XCTAttachment(screenshot: image); a.name = name; a.lifetime = .keepAlways; add(a)
        guard let dir = ProcessInfo.processInfo.environment["SHOTS_DIR"] else { return }
        let url = URL(filePath: dir, directoryHint: .isDirectory)
        try? FileManager.default.createDirectory(at: url, withIntermediateDirectories: true)
        try? image.pngRepresentation.write(to: url.appending(path: "\(name).png"))
    }

    private func launch(_ env: [String: String], _ size: String) {
        app.terminate()
        XCUIDevice.shared.appearance = .light
        app.launchArguments = textSize(size)
        app.launchEnvironment = ["CABOOSE_FRESH": "1", "CABOOSE_SEED_THEME": "light"].merging(env) { $1 }
        app.launch()
    }

    private func shots(_ size: String) {
        launch(["CABOOSE_SEED_PAGES": "library"], size)
        let chip = app.buttons.matching(NSPredicate(format: "label CONTAINS %@", "Lease.pdf")).firstMatch
        // The chat opens at its end, and in the largest text the question with the file is above the screen.
        XCTAssertTrue(app.buttons["Read aloud"].firstMatch.waitForExistence(timeout: patience) || chip.exists)
        // Under the strip about the server it counts as hittable, and a tap goes to the strip.
        let strip = app.buttons["Try again"].firstMatch
        for _ in 0..<6 where !(chip.exists && chip.isHittable && chip.frame.minY >= (strip.exists ? strip.frame.maxY : 0)) { app.swipeDown(velocity: .slow) }
        XCTAssertTrue(chip.waitForExistence(timeout: patience))
        chip.tap()
        XCTAssertTrue(app.buttons["Read it again"].waitForExistence(timeout: patience))
        lightAndDark { shot("library-file-read-it-again-\($0)-\(size)") }
        launch(["CABOOSE_SEED_SHOP": "paper_poor"], size)
        XCTAssertTrue(app.buttons["Take it again"].waitForExistence(timeout: patience))
        lightAndDark { shot("paper-poor-take-it-again-\($0)-\(size)") }
        launch(["CABOOSE_SEED_SHOP": "paper_server"], size)
        XCTAssertTrue(app.staticTexts.matching(NSPredicate(format: "label CONTAINS %@", "Read by your server")).firstMatch.waitForExistence(timeout: patience))
        lightAndDark { shot("paper-replaced-\($0)-\(size)") }
    }

    func testNormal() { shots("normal") }
    func testLargest() { shots("largest") }
}
