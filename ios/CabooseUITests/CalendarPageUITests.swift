import XCTest

/// Verifies that About Caboose never shows Calendars, and that Calendars under Look at this phone
/// shows mailbox labels or providers instead of email addresses across light/dark and normal/largest text.
final class CalendarPageUITests: ScreenTest {
    private var folder: URL {
        let url = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0].appending(path: "cal-page-shots", directoryHint: .isDirectory)
        try? FileManager.default.createDirectory(at: url, withIntermediateDirectories: true)
        return url
    }

    private func shot(_ name: String) {
        let data = XCUIScreen.main.screenshot().pngRepresentation
        try? data.write(to: folder.appending(path: "ios-\(name).png"))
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
        app.launchEnvironment["CABOOSE_SEED_CALENDARS"] = "multi"
        app.launchEnvironment["CABOOSE_SEED_THEME"] = theme
        app.launchArguments += ["-UIPreferredContentSizeCategoryName", large ? "UICTContentSizeCategoryAccessibilityXXXL" : "UICTContentSizeCategoryL"]
        app.launch()
        let settings = app.buttons["Settings"].firstMatch
        XCTAssert(settings.waitForExistence(timeout: patience), "Chats did not open")
        settings.tap()

        reach("What Caboose may do")
        tap("What Caboose may do")

        // About Caboose must never show Calendars or any calendar row.
        reach("About Caboose")
        tap("About Caboose")
        XCTAssert(app.navigationBars["About Caboose"].waitForExistence(timeout: patience), "About Caboose did not open")
        XCTAssertFalse(app.descendants(matching: .any).matching(NSPredicate(format: "label == %@", "Calendars")).firstMatch.exists, "Calendars appeared on About Caboose")
        XCTAssertFalse(app.staticTexts.matching(NSPredicate(format: "label CONTAINS %@", "@")).firstMatch.exists, "Email appeared on About Caboose")
        shot("about-caboose-\(tag)")
        back()

        // Look at this phone holds calendar_read and leads to Calendars without email addresses.
        let look = app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS %@", "Look at this phone")).firstMatch
        for _ in 0..<8 {
            if look.exists, look.isHittable { break }
            app.swipeDown()
        }
        XCTAssert(look.exists, "Look at this phone is not on the screen")
        look.tap()
        reach("Calendars")
        tap("Calendars")
        reach("From mail accounts and links")
        reach("Fastmail, alex")
        reach("Fastmail, sam")
        reach("Gmail, read only")
        let workCount = app.switches.matching(NSPredicate(format: "label CONTAINS %@", "Work")).count
        XCTAssertEqual(workCount, 2, "Expected two Work calendars told apart by mailbox label")
        XCTAssertFalse(app.staticTexts.matching(NSPredicate(format: "label CONTAINS %@", "@")).firstMatch.exists, "Email address appeared on Calendars")
        XCTAssertFalse(app.switches.matching(NSPredicate(format: "label CONTAINS %@", "@")).firstMatch.exists, "Email address appeared in switch label")
        shot("calendar-group-\(tag)")
        app.terminate()
    }

    func testLightNormal() { run(theme: "light", large: false, tag: "light") }
    func testDarkNormal() { run(theme: "dark", large: false, tag: "dark") }
    func testLightLargest() { run(theme: "light", large: true, tag: "light-large") }
    func testDarkLargest() { run(theme: "dark", large: true, tag: "dark-large") }
}
