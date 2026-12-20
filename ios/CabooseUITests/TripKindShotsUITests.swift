import XCTest

/// Step 1 with A trip to the place of the line, and the menu of a trip folder with Not a trip. Light and dark, normal and largest text.
final class TripKindShotsUITests: ScreenTest {
    private func shot(_ name: String) {
        let a = XCTAttachment(screenshot: XCUIScreen.main.screenshot()); a.name = "trip-kind-ios-\(name)"; a.lifetime = .keepAlways; add(a)
    }
    private func size(_ large: Bool) { app.launchArguments += ["-UIPreferredContentSizeCategoryName", large ? "UICTContentSizeCategoryAccessibilityXXXL" : "UICTContentSizeCategoryL"] }

    private func run(theme: String, large: Bool) {
        let tag = "\(theme)-\(large ? "largest" : "normal")"
        app.launchEnvironment["CABOOSE_SEED_THEME"] = theme
        size(large)
        // Step 1 with the line already in it, so no keyboard covers the rows.
        app.launchEnvironment["CABOOSE_SEED_NAV"] = "tripstart"
        app.launch()
        let row = app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "A trip to Selvhaven")).firstMatch
        XCTAssertTrue(row.waitForExistence(timeout: patience), "no row A trip to Selvhaven")
        let footer = app.buttons["Start empty"].firstMatch
        for _ in 0..<12 where row.frame.maxY > min(footer.frame.minY, app.frame.maxY - 60) {
            app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.45)).press(forDuration: 0.1, thenDragTo: app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.2)))
        }
        XCTAssertFalse(app.keyboards.firstMatch.exists, "a keyboard covers step 1")
        shot("start-\(tag)")
        app.terminate()

        app.launchEnvironment["CABOOSE_SEED_NAV"] = "trip"
        app.launch()
        XCTAssert(app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS %@", "Trip to Selvhaven")).firstMatch.waitForExistence(timeout: patience))
        let notices = app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS %@", "Allow notices")).firstMatch
        if notices.waitForExistence(timeout: 3) { shot("notices-\(tag)") }
        let mail = app.buttons["Open the mail"].firstMatch
        scrollTo(mail)
        XCTAssertTrue(button("Map of").exists, "the Next card has no Map button")
        shot("next-card-\(tag)")
        let add = app.buttons["Add"].firstMatch, ask = app.buttons["Ask about this"].firstMatch
        scrollTo(add)
        XCTAssertTrue(ask.exists, "no Ask about this")
        shot("next-\(tag)")
        if !large {
            let day = app.buttons["Add to Wednesday 23 December"].firstMatch
            scrollTo(day)
            shot("days-\(tag)")
        }
        for _ in 0..<20 { app.swipeDown() }
        tap("More for this folder")
        seen("Not a trip")
        shot("menu-\(tag)")
        tap("Delete folder")
        // The app deletes at once and keeps the folder until the page is left, with an Undo; that page is the shot.
        seen("This folder is deleted")
        scrollTo(app.buttons["Undo"].firstMatch)
        shot("delete-\(tag)")
    }

    func testLightNormal() { run(theme: "light", large: false) }
    func testDarkNormal() { run(theme: "dark", large: false) }
    func testLightLargest() { run(theme: "light", large: true) }
    func testDarkLargest() { run(theme: "dark", large: true) }
}
