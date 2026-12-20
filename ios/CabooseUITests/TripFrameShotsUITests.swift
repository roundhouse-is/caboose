import XCTest

/// The frame of a trip and Change the trip, on the invented trip of three stops. Light and dark, normal and largest text.
final class TripFrameShotsUITests: ScreenTest {
    private func shot(_ name: String) {
        let a = XCTAttachment(screenshot: XCUIScreen.main.screenshot()); a.name = "trip-frame-ios-\(name)"; a.lifetime = .keepAlways; add(a)
    }
    private func label(_ text: String) -> XCUIElement { app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS %@", text)).firstMatch }

    private func run(theme: String, large: Bool) {
        let tag = "\(theme)-\(large ? "largest" : "normal")"
        app.launchEnvironment["CABOOSE_SEED_NAV"] = "trip"
        app.launchEnvironment["CABOOSE_SEED_TRIP_SEEN"] = "new"
        app.launchEnvironment["CABOOSE_SEED_THEME"] = theme
        app.launchArguments += ["-UIPreferredContentSizeCategoryName", large ? "UICTContentSizeCategoryAccessibilityXXXL" : "UICTContentSizeCategoryL"]
        app.launch()
        let frame = label("Trip to Selvhaven, Kornmark, Tindvik")
        XCTAssert(frame.waitForExistence(timeout: patience), "The frame did not show")
        XCTAssert(label("Kornmark added, from Pension Lind's mail of 4\u{00A0}Dec").waitForExistence(timeout: patience), "No receipt for the new stop")
        shot("page-\(tag)")
        let change = app.buttons["Change the trip"].firstMatch
        for _ in 0..<8 where !change.isHittable { app.swipeUp() }
        shot("page-end-\(tag)")
        tapFirst(change, until: app.staticTexts["Change the trip"].firstMatch)
        shot("sheet-\(tag)")
        let who = app.textFields["Who travels"].firstMatch
        for _ in 0..<12 where !(who.exists && who.isHittable) { app.swipeUp() }
        XCTAssert(who.exists, "Who travels is not in the sheet")
        shot("sheet-end-\(tag)")
        // Remove asks first.
        let remove = app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Remove Kornmark")).firstMatch
        scrollTo(remove, up: false)
        remove.tap()
        XCTAssert(app.alerts["Remove Kornmark?"].waitForExistence(timeout: patience), "No question before a stop goes")
        shot("remove-\(tag)")
        app.alerts.buttons["Keep it"].tap()
    }

    func testLightNormal() { run(theme: "light", large: false) }
    func testDarkNormal() { run(theme: "dark", large: false) }
    func testLightLargest() { run(theme: "light", large: true) }
    func testDarkLargest() { run(theme: "dark", large: true) }
}

extension ScreenTest {
    /// Scrolls the page until `el` is whole on the screen, above the footer (Save or home indicator) and below the bar.
    func scrollTo(_ el: XCUIElement, up: Bool = true, _ file: StaticString = #filePath, _ line: UInt = #line) {
        let h = app.windows.firstMatch.frame.height
        let save = app.buttons["Save"].firstMatch
        let bottomBound = save.exists && save.frame.minY > 200 ? save.frame.minY - 8 : h - 60
        let topBound: CGFloat = 130
        var dragUp = up
        for _ in 0..<30 {
            if el.exists {
                if el.isHittable, el.frame.maxY < bottomBound, el.frame.minY > topBound { return }
                if el.frame.minY < topBound { dragUp = false }
                else if el.frame.maxY >= bottomBound { dragUp = true }
            }
            app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: dragUp ? 0.65 : 0.25)).press(forDuration: 0.1, thenDragTo: app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: dragUp ? 0.25 : 0.65)))
        }
        XCTAssert(el.exists && el.isHittable, "\(el) did not come whole on the screen", file: file, line: line)
    }
}
