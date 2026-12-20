import XCTest

/// The setup of a trip: Where to? on step 3, Your calendar on step 2, and the card on top of the page with When? and its return. Light and
/// dark, normal and largest text.
final class TripSetupShotsUITests: ScreenTest {
    private func shot(_ name: String) {
        let a = XCTAttachment(screenshot: XCUIScreen.main.screenshot()); a.name = "trip-setup-ios-\(name)"; a.lifetime = .keepAlways; add(a)
    }
    private var calendarSwitch: XCUIElement { app.switches.matching(NSPredicate(format: "label CONTAINS %@", "Read your calendar")).firstMatch }
    private func size(_ large: Bool) { app.launchArguments += ["-UIPreferredContentSizeCategoryName", large ? "UICTContentSizeCategoryAccessibilityXXXL" : "UICTContentSizeCategoryL"] }

    private func run(theme: String, large: Bool) {
        let tag = "\(theme)-\(large ? "largest" : "normal")"
        app.launchEnvironment["CABOOSE_SEED_THEME"] = theme
        app.launchEnvironment["CABOOSE_SEED_PLACES"] = "Selvhaven"
        size(large)

        app.launchEnvironment["CABOOSE_SEED_NAV"] = "tripwhere"
        app.launch()
        seen("Where to?")
        XCTAssertFalse(app.keyboards.firstMatch.exists, "a keyboard covers step 3")
        shot("where-\(tag)")
        // A place typed: the last button shows, and names what it does (no mailbox is on, so it makes the folder).
        let place = app.textFields["Where are you going?"].firstMatch
        place.tap(); place.typeText("Selvhaven\n")
        seen("Make the folder")
        shot("where-typed-\(tag)")
        tap("Make the folder")
        shot("working-\(tag)")
        _ = app.staticTexts["Selvhaven"].firstMatch.waitForExistence(timeout: 20)
        shot("done-\(tag)")
        app.terminate()

        // Step 2 of a trip with a place, as the tap on A trip to Selvhaven leaves it.
        app.launchEnvironment["CABOOSE_SEED_NAV"] = "tripcalendar"
        app.launch()
        seen("Step 2 of 2")
        seen("Read your calendar for the trip's days")
        // At the largest text the switch is below the first screen.
        if large { scrollTo(calendarSwitch) }
        shot("calendar-\(tag)")
        // On: iOS asks for the calendar on that tap, the first time.
        calendarSwitch.tap()
        // The app explains first, then iOS asks.
        let ask = app.alerts.buttons["Allow"].firstMatch
        if ask.waitForExistence(timeout: 5) { ask.tap() }
        if question("Allow Full Access").waitForExistence(timeout: 5) { allow("Allow Full Access") }
        shot("calendar-on-\(tag)")
        app.terminate()

        app.launchEnvironment["CABOOSE_SEED_NAV"] = "tripwhen"
        app.launch()
        seen("Pick the days")
        shot("when-\(tag)")
        tap("Pick the days")
        seen("Last day")
        shot("days-\(tag)")
        app.terminate()

        app.launch()
        seen("Pick the days")
        tap("Not sure yet")
        shot("unsure-\(tag)")
        app.terminate()

        app.launchEnvironment["CABOOSE_SEED_NAV"] = "tripknown"
        app.launch()
        seen("The days are now known")
        shot("known-\(tag)")
    }

    func testLightNormal() { run(theme: "light", large: false) }
    func testDarkNormal() { run(theme: "dark", large: false) }
    func testLightLargest() { run(theme: "light", large: true) }
    func testDarkLargest() { run(theme: "dark", large: true) }
}
