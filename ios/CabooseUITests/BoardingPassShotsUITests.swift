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

    private func launch(_ seed: String, large: Bool) {
        XCUIDevice.shared.appearance = .light
        app.launchEnvironment["CABOOSE_SEED_NAV"] = seed
        app.launchEnvironment["CABOOSE_SEED_TODAY"] = "2026-12-22"
        app.launchEnvironment["CABOOSE_SEED_THEME"] = "light"
        app.launchArguments += textSize(large ? "largest" : "normal")
        app.launch()
    }

    private func runOneAndFull(large: Bool) {
        func tag(_ look: String) -> String { "\(look)-\(large ? "largest" : "normal")" }
        launch("tripboarding1", large: large)
        XCTAssert(label("Flight NV 210 to Selvhaven").waitForExistence(timeout: patience), "Flight title missing")
        // The pass of the next flight is on its card, with Show boarding pass in place of Show full screen.
        let fullBtn = app.buttons["Show the boarding pass for the 08:15 flight to Selvhaven"]
        XCTAssert(fullBtn.waitForExistence(timeout: patience), "Show boarding pass button missing")
        let code = app.descendants(matching: .any).matching(NSPredicate(format: "label == %@", "The code to scan")).firstMatch
        XCTAssert(code.waitForExistence(timeout: patience), "Scanned code image did not load")
        XCTAssertFalse(label("Open paper").exists, "A sharp code must not show Open paper on the card")
        lightAndDark { shot("one-\(tag($0))") }

        // Scroll slightly if needed at AX5 so the button is hittable.
        for _ in 0..<5 where !fullBtn.isHittable { app.swipeUp() }
        XCTAssert(fullBtn.isHittable, "Show boarding pass button not hittable")
        fullBtn.tap()

        let closeBtn = app.buttons["Close"]
        XCTAssert(closeBtn.waitForExistence(timeout: patience), "Full screen close button missing")
        XCTAssert(label("Open paper").waitForExistence(timeout: patience), "Open paper button missing")
        XCTAssert(code.waitForExistence(timeout: patience), "Full screen code image missing")
        lightAndDark { shot("full-\(tag($0))") }
    }

    private func runTwo(large: Bool) {
        func tag(_ look: String) -> String { "\(look)-\(large ? "largest" : "normal")" }
        launch("tripboarding2", large: large)
        // The pass of the next flight is on its card, and the ticket of the train on the ticket card. The full screen has both.
        let show = app.buttons["Show the boarding pass for the 08:15 flight to Selvhaven"]
        XCTAssert(show.waitForExistence(timeout: patience), "Show boarding pass button missing")
        let code = app.descendants(matching: .any).matching(NSPredicate(format: "label == %@", "The code to scan")).firstMatch
        XCTAssert(code.waitForExistence(timeout: patience), "First pass code missing")
        lightAndDark { shot("two-\(tag($0))") }

        for _ in 0..<5 where !show.isHittable { app.swipeUp() }
        show.tap()
        XCTAssert(label("Pass 1 of 2").waitForExistence(timeout: patience), "Two-pass counter 1 of 2 missing")
        let nextBtn = app.buttons["Next pass"]
        XCTAssert(nextBtn.waitForExistence(timeout: patience), "Next pass button missing")
        nextBtn.tap()
        XCTAssert(label("2 of 2").waitForExistence(timeout: patience), "Did not advance to 2 of 2")
        XCTAssert(label("Train R 41 to Kornmark").waitForExistence(timeout: patience), "Second pass train title missing")
        XCTAssert(label("Mia Berg, seat 42").waitForExistence(timeout: patience), "Second pass person missing")
        XCTAssert(code.waitForExistence(timeout: patience), "Second pass code missing")
        lightAndDark { shot("two-p2-\(tag($0))") }
    }

    private func runCutout(large: Bool) {
        func tag(_ look: String) -> String { "\(look)-\(large ? "largest" : "normal")" }
        launch("tripboardingcutout", large: large)
        XCTAssert(app.buttons["Show the boarding pass for the 08:15 flight to Selvhaven"].waitForExistence(timeout: patience), "The pass is not on the card of the flight")
        XCTAssert(label("Flight NV 210 to Selvhaven").waitForExistence(timeout: patience), "Flight title missing")
        XCTAssert(label("Open paper").waitForExistence(timeout: patience), "Open paper button missing beside the cut-out")
        let code = app.descendants(matching: .any).matching(NSPredicate(format: "label == %@", "The code to scan")).firstMatch
        XCTAssert(code.waitForExistence(timeout: patience), "Cut-out image did not load")
        lightAndDark { shot("cutout-\(tag($0))") }
    }

    func testOneAndFullNormal() { runOneAndFull(large: false) }
    func testOneAndFullLargest() { runOneAndFull(large: true) }
    func testTwoNormal() { runTwo(large: false) }
    func testTwoLargest() { runTwo(large: true) }
    func testCutoutNormal() { runCutout(large: false) }
    func testCutoutLargest() { runCutout(large: true) }
}
