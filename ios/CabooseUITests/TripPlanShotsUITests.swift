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
            // The page may be shorter than the swipes were, so look both ways.
            for _ in 0..<6 { app.swipeDown() }
            for _ in 0..<8 where !(more.isHittable && more.frame.midY > 150) { app.swipeUp() }
            // A tap on a list that is still settling can miss, so it is made again until the days are in.
            for _ in 0..<4 where more.exists {
                if more.isHittable { more.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5)).tap() } else { app.swipeDown() }
                let gone = XCTNSPredicateExpectation(predicate: NSPredicate(format: "exists == false"), object: more)
                _ = XCTWaiter().wait(for: [gone], timeout: 3)
            }
            XCTAssertFalse(more.exists, "The days did not show \(more.label) \(more.frame) \(more.isHittable) \(app.buttons.allElementsBoundByIndex.map(\.label))")
            // Back to the top, then half a screen down to the days where the button was.
            for _ in 0..<6 { app.swipeDown() }
            app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.8)).press(forDuration: 0.1, thenDragTo: app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.3)))
            RunLoop.current.run(until: .now + 0.5)
        } else { app.swipeUp() }
        shot("\(tag)-4")
        // The calendar action, then the bottom: the papers, the mails and the reminder switch.
        let calendar = app.buttons.matching(NSPredicate(format: "label CONTAINS[c] %@", "calendar")).firstMatch
        for _ in 0..<10 where !(calendar.exists && calendar.isHittable) { app.swipeUp() }
        RunLoop.current.run(until: .now + 0.5)
        shot("\(tag)-5")
        let note = app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS %@", "Notices are off")).firstMatch
        for _ in 0..<10 where !(note.exists && note.isHittable) { app.swipeUp() }
        app.swipeUp()
        RunLoop.current.run(until: .now + 0.5)
        shot("\(tag)-6")
    }

    /// Two stops new since the last visit: the Undo rows on the trip card.
    private func added(_ theme: String, large: Bool) {
        let tag = "added-\(theme)-\(large ? "largest" : "normal")"
        app.launchEnvironment["CABOOSE_SEED_NAV"] = "trip"
        app.launchEnvironment["CABOOSE_SEED_TODAY"] = "2026-12-19"
        app.launchEnvironment["CABOOSE_SEED_THEME"] = theme
        app.launchEnvironment["CABOOSE_SEED_TRIP_SEEN"] = "new"
        app.launchArguments += ["-UIPreferredContentSizeCategoryName", large ? "UICTContentSizeCategoryAccessibilityXXXL" : "UICTContentSizeCategoryL"]
        app.launch()
        XCTAssert(label("Kornmark added").waitForExistence(timeout: patience), "no receipt row for Kornmark")
        shot("\(tag)-1")
        let tindvik = label("Tindvik added")
        for _ in 0..<10 where !(tindvik.exists && tindvik.isHittable) { app.swipeUp() }
        shot("\(tag)-2")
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
    func testAddedLightNormal() { added("light", large: false) }
    func testAddedDarkNormal() { added("dark", large: false) }
    func testAddedLightLargest() { added("light", large: true) }
    func testAddedDarkLargest() { added("dark", large: true) }
}
