import XCTest

/// Screenshots of a trip folder made from two screenshots of boarding passes: the terminal without its word twice, and a flight whose day the
/// paper does not name, which says so and offers no This is right. All data is invented.
final class TripPassShotsUITests: ScreenTest {
    private func shot(_ name: String) {
        let a = XCTAttachment(screenshot: XCUIScreen.main.screenshot())
        a.name = "ios-pass-\(name)"
        a.lifetime = .keepAlways
        add(a)
    }

    private func swipeUntil(_ test: () -> Bool) {
        for _ in 0..<36 where !test() {
            let a = app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.72))
            let b = app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.55))
            a.press(forDuration: 0.1, thenDragTo: b)
        }
    }

    private func has(_ s: String) -> XCUIElement { app.staticTexts.matching(NSPredicate(format: "label CONTAINS %@", s)).firstMatch }

    private func run(theme: String, large: Bool) {
        let size = large ? "largest" : "normal"
        app.launchEnvironment["CABOOSE_FRESH"] = "1"
        app.launchEnvironment["CABOOSE_SEED_THEME"] = theme
        app.launchEnvironment["CABOOSE_SEED_NAV"] = "trippass"
        // The trip is from 21 to 27 December 2026 and is looked at before it.
        app.launchEnvironment["CABOOSE_SEED_TODAY"] = "2026-12-19"
        app.launchArguments += ["-UIPreferredContentSizeCategoryName", large ? "UICTContentSizeCategoryAccessibilityXXXL" : "UICTContentSizeCategoryL"]
        app.launch()
        seen("Tindvik trip")
        shot("\(theme)-\(size)-top")
        let terminal = has("terminal 1"), winH = app.windows.firstMatch.frame.height
        swipeUntil { terminal.exists && terminal.isHittable && terminal.frame.minY <= winH * 0.5 }
        XCTAssertTrue(terminal.exists, "the terminal should show")
        XCTAssertFalse(has("terminal Terminal").exists, "the word terminal should show once")
        shot("\(theme)-\(size)-terminal")
        let doubt = has("The paper does not name this day.")
        let title = has("Flight NV421 to Kornmark")
        swipeUntil { doubt.exists && doubt.isHittable && title.exists && title.frame.minY >= 150 && doubt.frame.maxY <= winH - 120 }
        XCTAssertTrue(doubt.exists, "the doubtful flight should say that the paper names no day")
        XCTAssertFalse(has("in the mail").exists, "no mail is connected")
        XCTAssertFalse(has("Paper of").exists, "the day a paper was added is not its own day")
        XCTAssertTrue(has("Paper added").exists, "a row says when its paper was added")
        XCTAssertFalse(app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "This is right: Flight NV421")).firstMatch.exists, "a guessed day is not offered as right")
        shot("\(theme)-\(size)-doubt")
    }

    func testPassLightNormal() { run(theme: "light", large: false) }
    func testPassDarkNormal() { run(theme: "dark", large: false) }
    func testPassLightLargest() { run(theme: "light", large: true) }
    func testPassDarkLargest() { run(theme: "dark", large: true) }
}
