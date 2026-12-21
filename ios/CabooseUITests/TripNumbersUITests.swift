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
    private func open(_ today: String, _ size: String, _ look: String) {
        app.launchEnvironment["CABOOSE_SEED_THEME"] = "light"
        app.launchEnvironment["CABOOSE_SEED_NAV"] = "tripbybooking"
        app.launchEnvironment["CABOOSE_SEED_TODAY"] = today
        app.launchArguments += textSize(size)
        app.launch()
        seen("Winter trip to Kornmark")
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

    func testNormal() { before("normal", "light"); day("normal", "light") }
    func testLargest() { before("largest", "dark"); day("largest", "dark") }
}
