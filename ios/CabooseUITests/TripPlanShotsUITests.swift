import XCTest

/// The page of the invented trip of three stops before it, during it on a hop day and after it, with the days shown at the end. Light and dark, normal and largest text.
final class TripPlanShotsUITests: ScreenTest {
    private func shot(_ name: String) {
        let a = XCTAttachment(screenshot: XCUIScreen.main.screenshot()); a.name = "trip-plan-ios-\(name)"; a.lifetime = .keepAlways; add(a)
    }
    private func label(_ text: String) -> XCUIElement { app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS %@", text)).firstMatch }

    /// `today` is the day the page counts from, `line` what its frame says then.
    private func run(_ scene: String, today: String, line: String, large: Bool) {
        func tag(_ look: String) -> String { "\(scene)-\(look)-\(large ? "largest" : "normal")" }
        XCUIDevice.shared.appearance = .light
        app.launchEnvironment["CABOOSE_SEED_NAV"] = "trip"
        app.launchEnvironment["CABOOSE_SEED_TODAY"] = today
        app.launchEnvironment["CABOOSE_SEED_THEME"] = "light"
        app.launchArguments += textSize(large ? "largest" : "normal")
        app.launch()
        XCTAssert(label(line).waitForExistence(timeout: patience), "The line \(line) did not show")
        lightAndDark { shot("\(tag($0))-1") }
        for n in 2...3 { app.swipeUp(); RunLoop.current.run(until: .now + 0.5); lightAndDark { shot("\(tag($0))-\(n)") } }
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
        lightAndDark { shot("\(tag($0))-4") }
        // The calendar action, then the bottom: the papers, the mails and the reminder switch.
        let calendar = app.buttons.matching(NSPredicate(format: "label CONTAINS[c] %@", "calendar")).firstMatch
        for _ in 0..<10 where !(calendar.exists && calendar.isHittable) { app.swipeUp() }
        RunLoop.current.run(until: .now + 0.5)
        lightAndDark { shot("\(tag($0))-5") }
        let note = app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS %@", "Notices are off")).firstMatch
        for _ in 0..<10 where !(note.exists && note.isHittable) { app.swipeUp() }
        app.swipeUp()
        RunLoop.current.run(until: .now + 0.5)
        lightAndDark { shot("\(tag($0))-6") }
    }

    /// Two stops new since the last visit: the Undo rows on the trip card.
    private func added(large: Bool) {
        func tag(_ look: String) -> String { "added-\(look)-\(large ? "largest" : "normal")" }
        XCUIDevice.shared.appearance = .light
        app.launchEnvironment["CABOOSE_SEED_NAV"] = "trip"
        app.launchEnvironment["CABOOSE_SEED_TODAY"] = "2026-12-19"
        app.launchEnvironment["CABOOSE_SEED_THEME"] = "light"
        app.launchEnvironment["CABOOSE_SEED_TRIP_SEEN"] = "new"
        app.launchArguments += textSize(large ? "largest" : "normal")
        app.launch()
        XCTAssert(label("Kornmark added").waitForExistence(timeout: patience), "no receipt row for Kornmark")
        lightAndDark { shot("\(tag($0))-1") }
        let tindvik = label("Tindvik added")
        for _ in 0..<10 where !(tindvik.exists && tindvik.isHittable) { app.swipeUp() }
        lightAndDark { shot("\(tag($0))-2") }
    }

    func testBeforeNormal() { run("before", today: "2026-12-19", line: "Starts in 4 days", large: false) }
    func testBeforeLargest() { run("before", today: "2026-12-19", line: "Starts in 4 days", large: true) }
    func testDuringNormal() { run("during", today: "2026-12-28", line: "Day 6 of 8, Mon 28 Dec", large: false) }
    func testDuringLargest() { run("during", today: "2026-12-28", line: "Day 6 of 8, Mon 28 Dec", large: true) }
    func testAfterNormal() { run("after", today: "2026-12-31", line: "Trip to Selvhaven, Kornmark, Tindvik", large: false) }
    func testAfterLargest() { run("after", today: "2026-12-31", line: "Trip to Selvhaven, Kornmark, Tindvik", large: true) }
    func testAddedNormal() { added(large: false) }
    func testAddedLargest() { added(large: true) }
}
