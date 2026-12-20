import XCTest

/// The page of the invented trip of three stops before it, during it on a hop day and after it, with the days shown at the end. Light and dark, normal and largest text.
final class TripPlanShotsUITests: ScreenTest {
    private func shot(_ name: String) {
        let a = XCTAttachment(screenshot: XCUIScreen.main.screenshot()); a.name = "trip-plan-ios-\(name)"; a.lifetime = .keepAlways; add(a)
    }
    private func label(_ text: String) -> XCUIElement { app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS %@", text)).firstMatch }

    /// `today` is the day the page counts from, `line` what its frame says then.
    private func run(_ scene: String, today: String, line: String, theme: String, large: Bool) {
        let tag = "\(scene)-\(theme)-\(large ? "largest" : "normal")"
        app.launchEnvironment["CABOOSE_SEED_NAV"] = "trip"
        app.launchEnvironment["CABOOSE_SEED_TODAY"] = today
        app.launchEnvironment["CABOOSE_SEED_THEME"] = theme
        app.launchArguments += ["-UIPreferredContentSizeCategoryName", large ? "UICTContentSizeCategoryAccessibilityXXXL" : "UICTContentSizeCategoryL"]
        app.launch()
        XCTAssert(label(line).waitForExistence(timeout: patience), "The line \(line) did not show")
        shot("\(tag)-1")
        for n in 2...3 { app.swipeUp(); RunLoop.current.run(until: .now + 0.5); shot("\(tag)-\(n)") }
        // Where the days are folded, the last shot has them shown.
        let more = app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Show the")).firstMatch
        if more.waitForExistence(timeout: 2) {
            scrollTo(more)
            more.tap()
            RunLoop.current.run(until: .now + 0.5)
        } else { app.swipeUp() }
        shot("\(tag)-4")
    }

    func testBeforeLight() { run("before", today: "2026-12-19", line: "Starts in 4 days", theme: "light", large: false) }
    func testBeforeDark() { run("before", today: "2026-12-19", line: "Starts in 4 days", theme: "dark", large: false) }
    func testBeforeLightLargest() { run("before", today: "2026-12-19", line: "Starts in 4 days", theme: "light", large: true) }
    func testBeforeDarkLargest() { run("before", today: "2026-12-19", line: "Starts in 4 days", theme: "dark", large: true) }
    func testDuringLight() { run("during", today: "2026-12-28", line: "Day 6 of 8, Mon 28 Dec", theme: "light", large: false) }
    func testDuringDark() { run("during", today: "2026-12-28", line: "Day 6 of 8, Mon 28 Dec", theme: "dark", large: false) }
    func testDuringLightLargest() { run("during", today: "2026-12-28", line: "Day 6 of 8, Mon 28 Dec", theme: "light", large: true) }
    func testDuringDarkLargest() { run("during", today: "2026-12-28", line: "Day 6 of 8, Mon 28 Dec", theme: "dark", large: true) }
    func testAfterLight() { run("after", today: "2026-12-31", line: "Trip to Selvhaven, Kornmark, Tindvik", theme: "light", large: false) }
    func testAfterDark() { run("after", today: "2026-12-31", line: "Trip to Selvhaven, Kornmark, Tindvik", theme: "dark", large: false) }
    func testAfterLightLargest() { run("after", today: "2026-12-31", line: "Trip to Selvhaven, Kornmark, Tindvik", theme: "light", large: true) }
    func testAfterDarkLargest() { run("after", today: "2026-12-31", line: "Trip to Selvhaven, Kornmark, Tindvik", theme: "dark", large: true) }
}
