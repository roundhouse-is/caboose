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

    private func launch(_ env: [String: String], dark: Bool, largest: Bool) {
        app.terminate()
        XCUIDevice.shared.appearance = dark ? .dark : .light
        app.launchArguments = ["-UIPreferredContentSizeCategoryName", largest ? "UICTContentSizeCategoryAccessibilityXXXL" : "UICTContentSizeCategoryL"]
        app.launchEnvironment = ["CABOOSE_FRESH": "1", "CABOOSE_SEED_THEME": dark ? "dark" : "light"].merging(env) { $1 }
        app.launch()
    }

    func testShots() {
        for dark in [false, true] {
            for largest in [false, true] {
                let tag = "\(dark ? "dark" : "light")-\(largest ? "largest" : "normal")"
                launch(["CABOOSE_SEED_PAGES": "library"], dark: dark, largest: largest)
                let chip = app.buttons.matching(NSPredicate(format: "label CONTAINS %@", "Lease.pdf")).firstMatch
                XCTAssertTrue(chip.waitForExistence(timeout: patience))
                chip.tap()
                XCTAssertTrue(app.buttons["Read it again"].waitForExistence(timeout: patience))
                shot("library-file-read-it-again-\(tag)")
                launch(["CABOOSE_SEED_SHOP": "paper_poor"], dark: dark, largest: largest)
                XCTAssertTrue(app.buttons["Take it again"].waitForExistence(timeout: patience))
                shot("paper-poor-take-it-again-\(tag)")
                launch(["CABOOSE_SEED_SHOP": "paper_server"], dark: dark, largest: largest)
                XCTAssertTrue(app.staticTexts.matching(NSPredicate(format: "label CONTAINS %@", "Read by your server")).firstMatch.waitForExistence(timeout: patience))
                shot("paper-replaced-\(tag)")
            }
        }
    }
}
