import XCTest

/// Numbers of a trip, grouped by booking: before the trip, with More opened, and on the travel day. Normal text in light, the largest in
/// dark. All data is invented.
final class TripNumbersUITests: ScreenTest {
    private func shot(_ name: String) {
        screenAtRest()
        let a = XCTAttachment(screenshot: XCUIScreen.main.screenshot()); a.name = "trip-numbers-ios-\(name)"; a.lifetime = .keepAlways; add(a)
    }
    private func any(_ text: String) -> XCUIElement { app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS %@", text)).firstMatch }
    /// Up until `e` stands in the upper part of the screen, under the title bar. Rows of a list are not always hittable, so it goes by the frame;
    /// once `e` is there the drags are short, so they do not take it past the bar.
    private func bring(_ e: XCUIElement) {
        let h = app.frame.height
        func placed() -> Bool { e.exists && e.frame.minY > 120 && e.frame.minY < h * 0.45 }
        for _ in 0..<40 where !placed() {
            let step = e.exists ? min(0.25, max(0.04, (e.frame.minY - h * 0.3) / h)) : 0.3
            let from = app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.7))
            from.press(forDuration: 0.05, thenDragTo: app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: e.exists && e.frame.minY < 120 ? 0.7 + step : 0.7 - step)))
        }
        XCTAssertTrue(placed(), "\(e) is not reachable: exists \(e.exists), at \(e.exists ? e.frame.debugDescription : "")")
    }
    private func open(_ today: String, _ size: String, _ look: String, seed: String = "tripbybooking", name: String = "Winter trip to Kornmark") {
        app.launchEnvironment["CABOOSE_SEED_THEME"] = "light"
        app.launchEnvironment["CABOOSE_SEED_NAV"] = seed
        app.launchEnvironment["CABOOSE_SEED_TODAY"] = today
        app.launchArguments += textSize(size)
        app.launch()
        seen(name)
        switchLook(look)
    }

    private func before(_ size: String, _ look: String) {
        open("2026-12-21", size, look)
        bring(any("Booking, Train IC 2417 to Kornmark"))
        shot("\(look)-\(size)-before")
        // The car's booking number shows; the driver ID and the branch wait behind More, which names them.
        XCTAssertTrue(any("Rental car, Kestrel Cars").exists)
        XCTAssertFalse(any("1404 2271").exists, "the driver ID is folded")
        XCTAssertFalse(any("Tap to copy").exists)
        let more = any("driver ID, branch phone")
        bring(more)
        more.coordinate(withNormalizedOffset: CGVector(dx: 0.3, dy: 0.5)).tap()
        XCTAssertTrue(any("1404 2271").waitForExistence(timeout: 5), "More opens the driver ID")
        XCTAssertTrue(any("Fewer").exists)
        bring(any("Booking, Rental car, Kestrel Cars"))
        shot("\(look)-\(size)-more")
    }

    private func day(_ size: String, _ look: String) {
        app.terminate()
        app.launchArguments = []
        open("2027-01-08", size, look)
        // On its day the train shows its seats and the line to call first.
        bring(any("Seats, Train IC 2417 to Kornmark"))
        XCTAssertTrue(any("0555 1100 40").exists, "the line if delayed")
        shot("\(look)-\(size)-day")
    }

    /// At the station, a day after the rental ended: its numbers wait in its own group, and what joins no booking is last.
    private func after(_ size: String, _ look: String) {
        open("2027-03-14", size, look, seed: "tripafterrental", name: "Days in Selvhaven")
        bring(any("Booking, Train RE 4417 to Velmora"))
        shot("\(look)-\(size)-after")
        XCTAssertFalse(any("27-64 J.").exists, "an age range is no order")
        XCTAssertFalse(any("2 BC25 5").exists, "a card with its count is no order")
        let over = any("1 booking that is over")
        bring(over)
        over.coordinate(withNormalizedOffset: CGVector(dx: 0.3, dy: 0.5)).tap()
        bring(any("Booking, Rental car, Kestrel Cars"))
        shot("\(look)-\(size)-after-open")
        let loose = app.descendants(matching: .any).matching(NSPredicate(format: "label == %@", "Not tied to a booking")).firstMatch
        for _ in 0..<12 where !(loose.exists && loose.frame.maxY < app.frame.height * 0.8) { app.swipeUp(velocity: .slow) }
        XCTAssertTrue(loose.exists, "what joins no booking")
        XCTAssertTrue(any("Policy, VM 3381 07").exists)
        shot("\(look)-\(size)-after-end")
    }

    func testAfterLight() { after("normal", "light") }
    func testAfterDark() { after("normal", "dark") }
    func testAfterLightLargest() { after("largest", "light") }
    func testAfterDarkLargest() { after("largest", "dark") }
    func testNormal() { before("normal", "light"); day("normal", "light") }
    func testLargest() { before("largest", "dark"); day("largest", "dark") }
}
