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
            drag(0.72, to: 0.55)
        }
    }

    private func drag(_ from: Double, to: Double, hold: Double = 0) {
        let a = app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: from)), b = app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: to))
        if hold == 0 { a.press(forDuration: 0.1, thenDragTo: b) } else { a.press(forDuration: 0.1, thenDragTo: b, withVelocity: .default, thenHoldForDuration: hold) }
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
        // The flight stands under Numbers too. The picture is to have the title of the row that has the doubt, so the row is moved up or
        // down until both show. A drag that is let go in motion carries the page on by more than the room there is, so it is held first.
        let titles = app.staticTexts.matching(NSPredicate(format: "label CONTAINS %@", "Flight NV421 to Kornmark"))
        var whole = false
        for _ in 0..<50 where !whole {
            let foot = doubt.exists ? doubt.frame : .null
            if foot.isNull { drag(0.72, to: 0.55); continue }
            let top = titles.allElementsBoundByIndex.map(\.frame).last { $0.maxY <= foot.minY }?.minY ?? 0
            whole = top >= 130 && foot.maxY <= winH - 120
            if !whole { top < 130 && foot.maxY <= winH - 120 ? drag(0.5, to: 0.6, hold: 0.3) : drag(0.6, to: 0.5, hold: 0.3) }
        }
        XCTAssertTrue(whole, "the doubt and the flight it is about should show together")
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
