import XCTest

/// The look a person picks holds for every window of the app, also for a sheet that is open already.
final class LookUITests: ScreenTest {
    func testSettingsTakesTheLookPickedInIt() {
        XCUIDevice.shared.appearance = .light
        app.launchEnvironment["CABOOSE_SEED_CALENDARS"] = "multi"
        app.launchEnvironment["CABOOSE_SEED_THEME"] = "light"
        app.launch()
        tap("Settings")
        tap("Look")
        ground(isDark: false)
        tap("Appearance")
        tap("Dark")
        ground(isDark: true)
        tap("Appearance")
        tap("Light")
        ground(isDark: false)
    }

    /// What `lightAndDark` stores is in the look it was asked for: the app answers when the look is drawn, and not when it was set.
    func testAPictureIsInTheLookItWasAskedFor() {
        XCUIDevice.shared.appearance = .light
        app.launchEnvironment["CABOOSE_SEED_THEME"] = "light"
        open()
        var wrong: [String] = []
        for round in 1...15 { lightAndDark { if (groundLight() < 0.5) != ($0 == "dark") { wrong.append("\(round) \($0)") } } }
        XCTAssertEqual(wrong, [])
    }

    func testAnOpenSheetOfYourShoppingFollows() {
        XCUIDevice.shared.appearance = .light
        for (seed, words) in [("shops", "Cheapest of 3 shops"), ("gift_calendars", "Which calendars hold the birthdays?"), ("find", "4 orders found in your mail")] {
            for start in ["light", "dark"] {
                app.launchEnvironment["CABOOSE_SEED_SHOP"] = seed
                app.launchEnvironment["CABOOSE_SEED_THEME"] = start
                app.launch()
                seen(words)
                ground(isDark: start == "dark")
                switchLook(start == "dark" ? "light" : "dark")
                ground(isDark: start != "dark")
                app.terminate()
            }
        }
    }
}
