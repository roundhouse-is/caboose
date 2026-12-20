import XCTest

/// Boarding pass and travel ticket shots on the day before departure: one pass, two swipeable passes, and full-screen white code view.
/// Light and dark, normal and largest text.
final class BoardingPassShotsUITests: ScreenTest {
    private func shot(_ name: String) {
        let a = XCTAttachment(screenshot: XCUIScreen.main.screenshot())
        a.name = "boarding-ios-\(name)"
        a.lifetime = .keepAlways
        add(a)
    }

    private func label(_ text: String) -> XCUIElement {
        app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS %@", text)).firstMatch
    }

    private func launch(_ seed: String, theme: String, large: Bool) {
        app.launchEnvironment["CABOOSE_SEED_NAV"] = seed
        app.launchEnvironment["CABOOSE_SEED_TODAY"] = "2026-12-22"
        app.launchEnvironment["CABOOSE_SEED_THEME"] = theme
        app.launchArguments += ["-UIPreferredContentSizeCategoryName", large ? "UICTContentSizeCategoryAccessibilityXXXL" : "UICTContentSizeCategoryL"]
        app.launch()
    }

    private func runOneAndFull(theme: String, large: Bool) {
        let tag = "\(theme)-\(large ? "largest" : "normal")"
        launch("tripboarding1", theme: theme, large: large)
        XCTAssert(label("Boarding pass").waitForExistence(timeout: patience), "Boarding pass card did not appear")
        XCTAssert(label("Flight NV 210 to Selvhaven").waitForExistence(timeout: patience), "Flight title missing")
        let fullBtn = app.buttons["Show full screen"]
        XCTAssert(fullBtn.waitForExistence(timeout: patience), "Show full screen button missing")
        let code = app.descendants(matching: .any).matching(NSPredicate(format: "label == %@", "The code to scan")).firstMatch
        XCTAssert(code.waitForExistence(timeout: patience), "Scanned code image did not load")
        shot("one-\(tag)")

        // Scroll slightly if needed at AX5 so the button is hittable.
        for _ in 0..<5 where !fullBtn.isHittable { app.swipeUp() }
        XCTAssert(fullBtn.isHittable, "Show full screen button not hittable")
        fullBtn.tap()

        let closeBtn = app.buttons["Close"]
        XCTAssert(closeBtn.waitForExistence(timeout: patience), "Full screen close button missing")
        XCTAssert(label("Open paper").waitForExistence(timeout: patience), "Open paper button missing")
        XCTAssert(code.waitForExistence(timeout: patience), "Full screen code image missing")
        shot("full-\(tag)")
    }

    private func runTwo(theme: String, large: Bool) {
        let tag = "\(theme)-\(large ? "largest" : "normal")"
        launch("tripboarding2", theme: theme, large: large)
        XCTAssert(label("1 of 2").waitForExistence(timeout: patience), "Two-pass counter 1 of 2 missing")
        let code = app.descendants(matching: .any).matching(NSPredicate(format: "label == %@", "The code to scan")).firstMatch
        XCTAssert(code.waitForExistence(timeout: patience), "First pass code missing")
        shot("two-\(tag)")

        let nextBtn = app.buttons["Next pass"]
        XCTAssert(nextBtn.waitForExistence(timeout: patience), "Next pass button missing")
        nextBtn.tap()
        XCTAssert(label("2 of 2").waitForExistence(timeout: patience), "Did not advance to 2 of 2")
        XCTAssert(label("Train R 41 to Kornmark").waitForExistence(timeout: patience), "Second pass train title missing")
        XCTAssert(label("Mia Berg, seat 42").waitForExistence(timeout: patience), "Second pass person missing")
        XCTAssert(code.waitForExistence(timeout: patience), "Second pass code missing")
        shot("two-p2-\(tag)")
    }

    func testOneAndFullLightNormal() { runOneAndFull(theme: "light", large: false) }
    func testOneAndFullDarkNormal() { runOneAndFull(theme: "dark", large: false) }
    func testOneAndFullLightLargest() { runOneAndFull(theme: "light", large: true) }
    func testOneAndFullDarkLargest() { runOneAndFull(theme: "dark", large: true) }
    func testTwoLightNormal() { runTwo(theme: "light", large: false) }
    func testTwoDarkNormal() { runTwo(theme: "dark", large: false) }
    func testTwoLightLargest() { runTwo(theme: "light", large: true) }
    func testTwoDarkLargest() { runTwo(theme: "dark", large: true) }
}
