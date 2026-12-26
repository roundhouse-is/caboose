import XCTest

/// A trip with a rental whose mail named only the town: the Next card and the day say where to pick the car up, with the branch the company's
/// site gave, where that came from, its hours, and Directions beside Open the mail. The terms card is named for a rental. All data is invented.
final class TripRentalShotsUITests: ScreenTest {
    private func shot(_ name: String) {
        screenAtRest()
        let a = XCTAttachment(screenshot: XCUIScreen.main.screenshot())
        a.name = "iphone-rental-\(name)"
        a.lifetime = .keepAlways
        add(a)
    }

    private func any(_ s: String) -> XCUIElementQuery { app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS[c] %@", s)) }
    private func has(_ s: String) -> XCUIElement { any(s).firstMatch }
    /// The title of a day, and not the trip card that names the same day.
    private func day(_ s: String) -> XCUIElement { app.staticTexts.matching(NSPredicate(format: "label == %@", s)).firstMatch }

    /// Swipes until `e` stands in the upper half of the screen, so what follows it is in the shot too.
    private func bring(_ e: XCUIElement) {
        let winH = app.windows.firstMatch.frame.height
        for _ in 0..<36 where !(e.exists && e.isHittable && e.frame.minY <= winH * 0.45 && e.frame.minY >= 100) {
            // As far as it still has to go: a drag of one length can jump over the place to and fro.
            let way = e.exists ? min(max((e.frame.minY - winH * 0.28) / winH, -0.3), 0.3) : 0.3
            let a = app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.57 + way / 2)), b = app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.57 - way / 2))
            a.press(forDuration: 0.1, thenDragTo: b, withVelocity: .default, thenHoldForDuration: 0.2)
        }
        XCTAssertTrue(e.exists && e.isHittable, "\(e) did not come into view")
    }

    private func open(theme: String, large: Bool) {
        app.launchEnvironment["CABOOSE_SEED_THEME"] = theme
        app.launchEnvironment["CABOOSE_SEED_NAV"] = "triprental"
        app.launchEnvironment["CABOOSE_SEED_TODAY"] = "2026-12-26"
        app.launchArguments += textSize(large ? "largest" : "normal")
        app.launch()
        XCTAssertTrue(has("Next: ").waitForExistence(timeout: patience), "the rental did not show")
    }

    private func shots(_ tag: String) {
        // In the order of the page: the terms card, the Next card, the days.
        bring(has("What to bring and the rules"))
        shot("\(tag)-terms")
        bring(has("Next: "))
        shot("\(tag)-next")
        // At the largest text the Next card is taller than the screen: its buttons get a shot of their own.
        let directions = app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Directions")).firstMatch
        if !(directions.exists && directions.isHittable) { bring(directions); shot("\(tag)-next-actions") }
        bring(day("Sunday 27 December"))
        XCTAssertTrue(has("Pick up the car at Kestrel Cars, 4\u{00a0}Harbour Road").exists, "the day says where")
        shot("\(tag)-days")
        // The row's own words and its two text actions, when the day's title left no room for them.
        // By number it could be the button of the Next card, which is above the screen by now.
        let rows = app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Directions")).allElementsBoundByIndex
        if let row = rows.last, !rows.contains(where: \.isHittable) { bring(row); shot("\(tag)-days-actions") }
    }

    func testRentalLightNormal() {
        open(theme: "light", large: false)
        // The card says it in lines of their own, the day in one.
        for line in ["Pick up the car", "Kestrel Cars", "Harbour Road, 7410 Brightwater"] { XCTAssertTrue(has(line).exists, "Next says \(line)") }
        XCTAssertTrue(has("Opening hours: Mon-Sat 08:00-18:00").exists)
        XCTAssertTrue(has("Address found on kestrelcars.example on 21 December, not in the mail. Check before you go.").exists)
        XCTAssertFalse(has("Pick up:").exists)
        XCTAssertFalse(has("Infos's").exists)
        XCTAssertFalse(has("What your ticket allows").exists)
        let directions = app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Directions"))
        XCTAssertTrue(directions.firstMatch.exists, "Directions on the Next card")
        XCTAssertTrue(app.buttons["Open the mail"].firstMatch.exists)
        XCTAssertFalse(app.buttons["Map"].firstMatch.exists, "a rental offers no Map beside Directions")
        XCTAssertFalse(app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Call")).firstMatch.exists, "nor Call")
        shots("light-normal")
        XCTAssertTrue(has("From Kestrel Cars' mail of 21 December.").exists, "whose mail: " + any("mail of").allElementsBoundByIndex.map(\.label).joined(separator: " | "))
    }

    func testRentalDarkLargest() {
        open(theme: "dark", large: true)
        shots("dark-largest")
    }
}
