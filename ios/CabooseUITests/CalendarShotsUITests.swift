import XCTest

/// Screens for the CalDAV calendars and the Proton link: the account page, the calendar list, an event from CalDAV in a Timetable run,
/// and the Proton link in Connections. Invented data, light and dark, normal and largest text.
final class CalendarShotsUITests: ScreenTest {
    private var folder: URL {
        let url = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0].appending(path: "caldav-shots", directoryHint: .isDirectory)
        try? FileManager.default.createDirectory(at: url, withIntermediateDirectories: true)
        return url
    }
    private func shot(_ name: String) {
        let data = XCUIScreen.main.screenshot().pngRepresentation
        try? data.write(to: folder.appending(path: "caldav-ios-\(name).png"))
    }
    private func reach(_ text: String) {
        let el = app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS %@", text)).firstMatch
        for _ in 0..<10 {
            if el.exists, el.isHittable { return }
            app.swipeUp()
        }
        XCTAssert(el.exists, "\(text) is not on the screen")
    }
    private func back() {
        let b = app.buttons["BackButton"].firstMatch
        if b.exists { b.tap() } else { app.navigationBars.buttons.firstMatch.tap() }
    }

    private func run(theme: String, large: Bool, tag: String) {
        app.launchEnvironment["CABOOSE_FRESH"] = "1"
        app.launchEnvironment["CABOOSE_SEED_CALENDARS"] = "demo"
        app.launchEnvironment["CABOOSE_SEED_THEME"] = theme
        app.launchArguments += ["-UIPreferredContentSizeCategoryName", large ? "UICTContentSizeCategoryAccessibilityXXXL" : "UICTContentSizeCategoryL"]
        app.launch()
        let settings = app.buttons["Settings"].firstMatch
        XCTAssert(settings.waitForExistence(timeout: patience), "Chats did not open")
        settings.tap()

        // 1. The account page with the calendars its app password found, under Connections since Tools moved into Settings.
        tap("Connections")
        reach("alex@example.com")
        tap("alex@example.com")
        reach("Work")
        shot("account-\(tag)")
        back()
        back()

        // 2. The calendar list in Tools, with the account's calendars and the Proton link under Calendars.
        reach("What Caboose may do")
        tap("What Caboose may do")
        tap("Look at this phone")
        tap("Calendars")
        reach("From mail accounts and links")
        shot("list-\(tag)")

        // 4. The Proton calendar added by its link, labelled beside the calendars it shares a name with.
        reach("Proton calendar · read only, by its link")
        shot("proton-\(tag)")
        back()
        back()
        tap("Done")

        // 3. A Timetable run whose last result read the event from CalDAV, named plainly and without ids.
        tap("Timetable")
        let run = app.buttons.matching(NSPredicate(format: "label CONTAINS %@", "What is on today?")).firstMatch
        for _ in 0..<8 { if run.exists, run.isHittable { break }; app.swipeUp() }
        XCTAssert(run.waitForExistence(timeout: patience), "The seeded run is not on the screen")
        run.tap()
        reach("Standup")
        reach("in Work")
        XCTAssertFalse(app.staticTexts.matching(NSPredicate(format: "label CONTAINS %@", "{id:")).firstMatch.exists, "event id shown")
        XCTAssertFalse(app.staticTexts.matching(NSPredicate(format: "label CONTAINS %@", "[Work]")).firstMatch.exists, "bracket tag shown")
        shot("timetable-\(tag)")
        app.terminate()
    }

    func testLightNormal() { run(theme: "light", large: false, tag: "light") }
    func testDarkNormal() { run(theme: "dark", large: false, tag: "dark") }
    func testLightLargest() { run(theme: "light", large: true, tag: "light-large") }
    func testDarkLargest() { run(theme: "dark", large: true, tag: "dark-large") }
}
