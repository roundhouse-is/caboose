import XCTest

/// The setup of a trip: Where to? on step 3, Your calendar on step 2, and the card on top of the page with When? and its return. Light and
/// dark, normal and largest text.
final class TripSetupShotsUITests: ScreenTest {
    private func shot(_ name: String) {
        let a = XCTAttachment(screenshot: XCUIScreen.main.screenshot()); a.name = "trip-setup-ios-\(name)"; a.lifetime = .keepAlways; add(a)
    }
    private var calendarSwitch: XCUIElement { app.switches.matching(NSPredicate(format: "label CONTAINS %@", "Read your calendar")).firstMatch }

    private func run(large: Bool) {
        func tag(_ look: String) -> String { "\(look)-\(large ? "largest" : "normal")" }
        XCUIDevice.shared.appearance = .light
        app.launchEnvironment["CABOOSE_SEED_THEME"] = "light"
        app.launchEnvironment["CABOOSE_SEED_PLACES"] = "Selvhaven"
        app.launchArguments += textSize(large ? "largest" : "normal")

        app.launchEnvironment["CABOOSE_SEED_NAV"] = "tripwhere"
        app.launch()
        seen("Where to?")
        XCTAssertFalse(app.keyboards.firstMatch.exists, "a keyboard covers step 3")
        lightAndDark { shot("where-\(tag($0))") }
        // A place typed: the last button shows, and names what it does (no mailbox is on, so it makes the folder).
        let place = app.textFields["Where are you going?"].firstMatch
        place.tap(); place.typeText("Selvhaven\n")
        seen("Make the folder")
        lightAndDark { shot("where-typed-\(tag($0))") }
        tap("Make the folder")
        lightAndDark { shot("working-\(tag($0))") }
        _ = app.staticTexts["Selvhaven"].firstMatch.waitForExistence(timeout: patience)
        lightAndDark { shot("done-\(tag($0))") }
        app.terminate()

        // Step 2 of a trip with a place, as the tap on A trip to Selvhaven leaves it.
        app.launchEnvironment["CABOOSE_SEED_NAV"] = "tripcalendar"
        app.launch()
        seen("Step 2 of 2")
        seen("Read your calendar for the trip's days")
        // At the largest text the switch is below the first screen.
        if large { scrollTo(calendarSwitch) }
        lightAndDark { shot("calendar-\(tag($0))") }
        // On: iOS asks for the calendar on that tap, the first time.
        calendarSwitch.tap()
        // The app explains first, then iOS asks.
        let ask = app.alerts.buttons["Allow"].firstMatch
        if ask.waitForExistence(timeout: 5) { ask.tap() }
        if question("Allow Full Access").waitForExistence(timeout: 5) { allow("Allow Full Access") }
        lightAndDark { shot("calendar-on-\(tag($0))") }
        app.terminate()

        app.launchEnvironment["CABOOSE_SEED_NAV"] = "tripwhen"
        app.launch()
        seen("Pick the days")
        lightAndDark { shot("when-\(tag($0))") }
        tap("Pick the days")
        seen("Last day")
        lightAndDark { shot("days-\(tag($0))") }
        app.terminate()

        app.launch()
        seen("Pick the days")
        tap("Not sure yet")
        lightAndDark { shot("unsure-\(tag($0))") }
        app.terminate()

        app.launchEnvironment["CABOOSE_SEED_NAV"] = "tripknown"
        app.launch()
        seen("The days are now known")
        lightAndDark { shot("known-\(tag($0))") }
    }

    func testNormal() { run(large: false) }
    func testLargest() { run(large: true) }
}
