import XCTest

/// The frame of a trip and What is right?, on the invented trip of three stops. Light and dark, normal and largest text.
final class TripFrameShotsUITests: ScreenTest {
    private func shot(_ name: String) {
        let a = XCTAttachment(screenshot: XCUIScreen.main.screenshot()); a.name = "trip-frame-ios-\(name)"; a.lifetime = .keepAlways; add(a)
    }
    private func label(_ text: String) -> XCUIElement { app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS %@", text)).firstMatch }

    private func run(theme: String, large: Bool) {
        let tag = "\(theme)-\(large ? "largest" : "normal")"
        app.launchEnvironment["CABOOSE_SEED_NAV"] = "trip"
        app.launchEnvironment["CABOOSE_SEED_THEME"] = theme
        app.launchArguments += ["-UIPreferredContentSizeCategoryName", large ? "UICTContentSizeCategoryAccessibilityXXXL" : "UICTContentSizeCategoryL"]
        app.launch()
        let frame = label("Trip to Selvhaven, Kornmark, Tindvik")
        XCTAssert(frame.waitForExistence(timeout: patience), "The frame did not show")
        XCTAssert(label("Kornmark added, from Pension Lind's mail of 4 Dec").waitForExistence(timeout: patience), "No receipt for the new stop")
        shot("page-\(tag)")
        let change = app.buttons["Change the trip"].firstMatch
        for _ in 0..<8 where !change.isHittable { app.swipeUp() }
        if large { shot("page-end-\(tag)") }
        tapFirst(change, until: app.staticTexts["What is right?"].firstMatch)
        shot("sheet-\(tag)")
        let who = app.textFields["Who travels"].firstMatch
        for _ in 0..<12 where !(who.exists && who.isHittable) { app.swipeUp() }
        XCTAssert(who.exists, "Who travels is not in the sheet")
        shot("sheet-end-\(tag)")
    }

    func testLightNormal() { run(theme: "light", large: false) }
    func testDarkNormal() { run(theme: "dark", large: false) }
    func testLightLargest() { run(theme: "light", large: true) }
    func testDarkLargest() { run(theme: "dark", large: true) }
}
