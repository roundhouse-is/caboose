import XCTest

/// Step 1 with A trip to the place of the line, and the menu of a trip folder with Not a trip. Light and dark, normal and largest text.
final class TripKindShotsUITests: ScreenTest {
    private func shot(_ name: String) {
        let a = XCTAttachment(screenshot: XCUIScreen.main.screenshot()); a.name = "trip-kind-ios-\(name)"; a.lifetime = .keepAlways; add(a)
    }
    private func size(_ large: Bool) { app.launchArguments += ["-UIPreferredContentSizeCategoryName", large ? "UICTContentSizeCategoryAccessibilityXXXL" : "UICTContentSizeCategoryL"] }

    private func run(theme: String, large: Bool) {
        let tag = "\(theme)-\(large ? "largest" : "normal")"
        app.launchEnvironment["CABOOSE_SEED_PLACES"] = "Selvhaven"
        app.launchEnvironment["CABOOSE_SEED_THEME"] = theme
        size(large)
        server.add(.words("Hello."))
        open()
        app.navigationBars.buttons.firstMatch.tap()
        tap("New folder")
        let field = app.textFields["What it is about"].exists ? app.textFields["What it is about"] : app.textViews["What it is about"]
        XCTAssertTrue(field.waitForExistence(timeout: patience))
        field.tap(); field.typeText("Selvhaven Trip December 2026")
        let row = app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "A trip to Selvhaven")).firstMatch
        XCTAssertTrue(row.waitForExistence(timeout: patience))
        // Up until the whole row stands above the footer, or as far as the page goes.
        let footer = app.buttons["Start empty"].firstMatch
        for _ in 0..<6 where row.frame.maxY > footer.frame.minY {
            app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.45)).press(forDuration: 0.1, thenDragTo: app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.2)))
        }
        shot("start-\(tag)")
        app.terminate()

        app.launchEnvironment["CABOOSE_SEED_NAV"] = "trip"
        app.launch()
        XCTAssert(app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS %@", "Trip to Selvhaven")).firstMatch.waitForExistence(timeout: patience))
        let mail = app.buttons["Open the mail"].firstMatch
        for _ in 0..<10 where !(mail.exists && mail.isHittable) { app.swipeUp() }
        XCTAssertTrue(mail.exists, "the Next card has no Open the mail")
        shot("next-\(tag)")
        tap("More for this folder")
        seen("Not a trip")
        shot("menu-\(tag)")
    }

    func testLightNormal() { run(theme: "light", large: false) }
    func testDarkNormal() { run(theme: "dark", large: false) }
    func testLightLargest() { run(theme: "light", large: true) }
    func testDarkLargest() { run(theme: "dark", large: true) }
}
