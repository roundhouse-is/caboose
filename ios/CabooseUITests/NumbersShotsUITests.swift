import XCTest

/// Numbers and people of an invented car hire trip: no case number from the terms, and one line for a paper read across its columns in
/// place of Compare on its row. As NumbersShotsUiTest on Android.
final class NumbersShotsUITests: ScreenTest {
    private func shot(_ name: String) {
        let a = XCTAttachment(screenshot: XCUIScreen.main.screenshot()); a.name = "numbers-ios-\(name)"; a.lifetime = .keepAlways; add(a)
    }
    private func label(_ text: String) -> XCUIElement { app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS %@", text)).firstMatch }
    /// Swipes until `e` stands in the upper half, so the rows under it are in the shot and the Message box covers nothing of it.
    private func reach(_ e: XCUIElement) {
        for _ in 0..<20 where !(e.exists && e.isHittable && e.frame.minY < app.frame.height * 0.45) { app.swipeUp(velocity: .slow) }
    }

    private func numbers(_ look: String, large: Bool) {
        let tag = "\(look)-\(large ? "largest" : "normal")"
        XCUIDevice.shared.appearance = .light
        app.launchEnvironment["CABOOSE_SEED_NAV"] = "tripnumbers"
        app.launchEnvironment["CABOOSE_SEED_THEME"] = look
        app.launchArguments += textSize(large ? "largest" : "normal")
        app.launch()
        XCTAssert(label("Nordhafen car hire").waitForExistence(timeout: patience), "The trip did not open")
        // A list draws only the rows on screen, and at the largest text the line is further down.
        let note = label("out of order")
        reach(note)
        XCTAssert(note.exists, "The line for the paper read across its columns did not show")
        shot(tag)
        let last = label("RA-77120")
        reach(last)
        shot("\(tag)-end")
        XCTAssertFalse(label("Case number").exists)
        XCTAssertFalse(app.buttons["This is right"].exists)
        XCTAssertFalse(label("Compare").exists)
    }

    func testLightNormal() { numbers("light", large: false) }
    func testDarkLargest() { numbers("dark", large: true) }
}
