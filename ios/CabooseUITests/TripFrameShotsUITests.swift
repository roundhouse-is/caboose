import XCTest

/// The frame of a trip and Change the trip, on the invented trip of three stops. Light and dark, normal and largest text.
final class TripFrameShotsUITests: ScreenTest {
    private func shot(_ name: String) {
        let a = XCTAttachment(screenshot: XCUIScreen.main.screenshot()); a.name = "trip-frame-ios-\(name)"; a.lifetime = .keepAlways; add(a)
    }
    private func label(_ text: String) -> XCUIElement { app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS %@", text)).firstMatch }

    private func run(_ size: String) {
        XCUIDevice.shared.appearance = .light
        app.launchEnvironment["CABOOSE_SEED_NAV"] = "trip"
        // The trip is from 23 to 30 December 2026 and is looked at before it.
        app.launchEnvironment["CABOOSE_SEED_TODAY"] = "2026-12-20"
        app.launchEnvironment["CABOOSE_SEED_TRIP_SEEN"] = "new"
        app.launchEnvironment["CABOOSE_SEED_THEME"] = "light"
        app.launchArguments += textSize(size)
        app.launch()
        let frame = label("Trip to Selvhaven, Kornmark, Tindvik")
        XCTAssert(frame.waitForExistence(timeout: patience), "The frame did not show")
        XCTAssert(label("Kornmark added, from Pension Lind's mail of 4\u{00A0}Dec").waitForExistence(timeout: patience), "No receipt for the new stop")
        lightAndDark { shot("page-\($0)-\(size)") }
        let change = app.buttons["Change the trip"].firstMatch
        for _ in 0..<8 where !change.isHittable { app.swipeUp() }
        lightAndDark { shot("page-end-\($0)-\(size)") }
        tapFirst(change, until: app.staticTexts["Change the trip"].firstMatch)
        lightAndDark { shot("sheet-\($0)-\(size)") }
        let who = app.textFields["Who travels"].firstMatch
        for _ in 0..<12 where !(who.exists && who.isHittable) { app.swipeUp() }
        XCTAssert(who.exists, "Who travels is not in the sheet")
        lightAndDark { shot("sheet-end-\($0)-\(size)") }
        // Remove asks first.
        let remove = app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Remove Kornmark")).firstMatch
        scrollTo(remove, up: false)
        remove.tap()
        XCTAssert(app.alerts["Remove Kornmark?"].waitForExistence(timeout: patience), "No question before a stop goes")
        lightAndDark { shot("remove-\($0)-\(size)") }
        app.alerts.buttons["Keep it"].tap()
    }

    func testNormal() { run("normal") }
    func testLargest() { run("largest") }
}

extension ScreenTest {
    /// Scrolls the page until `el` is whole on the screen, above the footer (Save or home indicator) and below the bar.
    func scrollTo(_ el: XCUIElement, up: Bool = true, x: CGFloat = 0.5, _ file: StaticString = #filePath, _ line: UInt = #line) {
        let h = app.windows.firstMatch.frame.height
        let save = app.buttons["Save"].firstMatch
        let bottomBound = save.exists && save.frame.minY > 200 ? save.frame.minY - 8 : h - 60
        let topBound: CGFloat = 130
        var dragUp = up
        for _ in 0..<30 {
            if el.exists {
                if el.isHittable, el.frame.maxY < bottomBound, el.frame.minY > topBound { return }
                if el.frame.minY < topBound { dragUp = false }
                else if el.frame.maxY >= bottomBound { dragUp = true }
            }
            // Held at the end: a page that flies on lands elsewhere each time, and can jump over the place to and fro.
            app.coordinate(withNormalizedOffset: CGVector(dx: x, dy: dragUp ? 0.65 : 0.25)).press(forDuration: 0.1, thenDragTo: app.coordinate(withNormalizedOffset: CGVector(dx: x, dy: dragUp ? 0.25 : 0.65)), withVelocity: .default, thenHoldForDuration: 0.2)
        }
        XCTAssert(el.exists && el.isHittable, "\(el) did not come whole on the screen", file: file, line: line)
    }
}
