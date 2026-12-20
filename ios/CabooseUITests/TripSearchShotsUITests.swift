import XCTest

/// A trip folder whose search found a booking of the same town on other days: it waits under Not sure about with its question and
/// Start a folder for it. Light and dark, normal and largest text.
final class TripSearchShotsUITests: ScreenTest {
    private func shot(_ name: String) {
        let a = XCTAttachment(screenshot: XCUIScreen.main.screenshot()); a.name = "trip-search-ios-\(name)"; a.lifetime = .keepAlways; add(a)
    }
    private var startButton: XCUIElement { app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Start a folder for it")).firstMatch }

    private func run(theme: String, large: Bool) {
        app.launchEnvironment["CABOOSE_SEED_THEME"] = theme
        app.launchEnvironment["CABOOSE_SEED_NAV"] = "tripother"
        app.launchArguments += ["-UIPreferredContentSizeCategoryName", large ? "UICTContentSizeCategoryAccessibilityXXXL" : "UICTContentSizeCategoryL"]
        app.launch()
        // The page is long and its rows come as they are scrolled to; at the largest text the row is taller than the usual margins allow.
        for _ in 0..<30 where !(startButton.exists && startButton.isHittable) {
            app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.7)).press(forDuration: 0.1, thenDragTo: app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.35)))
        }
        XCTAssertTrue(startButton.isHittable, "Start a folder for it is not reachable")
        XCTAssertTrue(app.staticTexts["Another trip to Selvhaven, 4 to 8 May 2027?"].firstMatch.exists || app.staticTexts.matching(NSPredicate(format: "label CONTAINS %@", "Another trip to Selvhaven")).firstMatch.exists)
        shot("\(theme)-\(large ? "largest" : "normal")")
        startButton.tap()
        let line = app.descendants(matching: .any).matching(NSPredicate(format: "value CONTAINS %@ OR label CONTAINS %@", "Trip to Selvhaven, 4 to 8 May 2027", "Trip to Selvhaven, 4 to 8 May 2027")).firstMatch
        XCTAssert(line.waitForExistence(timeout: patience), "step 1 does not hold the line")
    }

    func testLightNormal() { run(theme: "light", large: false) }
    func testDarkNormal() { run(theme: "dark", large: false) }
    func testLightLargest() { run(theme: "light", large: true) }
    func testDarkLargest() { run(theme: "dark", large: true) }
}
