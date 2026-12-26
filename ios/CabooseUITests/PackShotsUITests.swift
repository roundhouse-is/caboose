import XCTest

/// The packing list of a trip: its row, the ticks, the menus with Undo, the lock, and Always pack in About me. Light and dark, normal and largest
/// text. All data is invented.
final class PackShotsUITests: ScreenTest {
    private var tag = ""
    private func shot(_ name: String) {
        lightAndDark { look in
            ground(isDark: look == "dark")
            let a = XCTAttachment(screenshot: XCUIScreen.main.screenshot()); a.name = "pack-ios-\(name)-\(look)-\(tag)"; a.lifetime = .keepAlways; add(a)
        }
    }
    private func starts(_ text: String) -> XCUIElement { app.descendants(matching: .any).matching(NSPredicate(format: "label BEGINSWITH %@ AND (elementType == 9 OR elementType == 40 OR elementType == 41)", text)).firstMatch }
    private func text(_ t: String) -> XCUIElement { app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS %@", t)).firstMatch }
    private func enter(_ seed: String, large: Bool, lock: String = "off") {
        tag = large ? "largest" : "normal"
        XCUIDevice.shared.appearance = .light
        app.launchEnvironment["CABOOSE_SEED_NAV"] = seed
        app.launchEnvironment["CABOOSE_SEED_TODAY"] = "2027-04-10"; app.launchEnvironment["CABOOSE_SEED_TIME"] = "17:38"
        app.launchEnvironment["CABOOSE_SEED_THEME"] = "light"; app.launchEnvironment["CABOOSE_UNDO_SECONDS"] = "40"; app.launchEnvironment["CABOOSE_SEED_REGION"] = "DE"
        app.launchEnvironment["CABOOSE_LOCK"] = lock
        app.launchArguments += textSize(tag)
        app.launch()
    }
    /// Brings an element into the free middle of the page. A list makes only the rows near the screen.
    @discardableResult private func show(_ e: XCUIElement) -> XCUIElement {
        let low = CGVector(dx: 0.03, dy: 0.7), high = CGVector(dx: 0.03, dy: 0.35)
        for _ in 0..<40 where !(e.exists && e.isHittable && e.frame.midY > 140 && e.frame.midY < app.frame.height * 0.8) {
            let back = e.exists && e.frame.midY < 140
            app.coordinate(withNormalizedOffset: back ? high : low).press(forDuration: 0.05, thenDragTo: app.coordinate(withNormalizedOffset: back ? low : high))
        }
        XCTAssert(e.exists && e.isHittable, "not on the screen: \(e)")
        return e
    }
    private func press(_ t: String) { let b = starts(t); XCTAssert(b.waitForExistence(timeout: patience), "no button \(t)"); if !b.isHittable { show(b) }; b.tap() }
    private func sees(_ t: String) { XCTAssert(text(t).waitForExistence(timeout: patience), "missing: \(t)") }

    private func walk(large: Bool) {
        enter("packingtrip", large: large)
        XCTAssert(text("Spring in Nordmark").waitForExistence(timeout: patience)); show(starts("Packing list")); shot("1-trip"); press("Packing list")
        sees("Passport"); show(starts("More for Rain jacket")); app.navigationBars.buttons.element(boundBy: 0).tap(); sees("12 to pack"); show(starts("Packing list")); shot("1b-after"); press("Packing list")
        sees("Passport"); shot("2-list"); show(text("How many a day is not")); shot("2b-medicines"); show(starts("More for Rain jacket")); shot("3-clothes")
        show(starts("Not on this trip")); shot("4-things")
        show(starts("More for Tripod")).tap(); sees("Pack this every time"); shot("5-menu"); press("Pack this every time")
        sees("Tripod is on every trip from now on."); shot("6-undo"); press("Undo")
        let tripod = show(starts("Tripod")); tripod.tap(); XCTAssertEqual(tripod.value as? String, "Packed"); shot("7-ticked")
        show(starts("Not on this trip")).tap(); sees("Put it back on the list"); shot("8-out"); press("Swimwear")
        XCTAssert(text("Put it back on the list").waitForNonExistence(timeout: patience), "the sheet stays though nothing is out")
        press("Add to the packing list"); sees("Pack every time"); shot("9-add")
        app.typeText("Adapter\nRain cover")
        // The keyboard takes the lower half.
        let done = app.buttons["Add"].firstMatch, from = app.coordinate(withNormalizedOffset: CGVector(dx: 0.03, dy: 0.55)), to = app.coordinate(withNormalizedOffset: CGVector(dx: 0.03, dy: 0.2))
        for _ in 0..<5 where !done.isHittable || done.frame.midY > app.keyboards.firstMatch.frame.minY { from.press(forDuration: 0.05, thenDragTo: to) }
        done.tap(); XCTAssert(show(starts("Rain cover")).exists)
        press("More for the packing list"); sees("Untick everything"); shot("10-menu"); press("Take the list off this trip")
        sees("The list is off this trip."); press("Undo")
    }
    func testListNormal() { walk(large: false) }
    func testListLargest() { walk(large: true) }

    /// Under the lock the list names no medicine, and a pack that runs out is not said.
    func testLocked() {
        for large in [false, true] {
            app.terminate(); enter("packing", large: large, lock: "on")
            sees("Passport"); show(starts("Unlock Your health")); shot("14-locked")
            XCTAssertFalse(text("Ramipril").exists); press("Unlock Your health"); XCTAssert(text("Ramipril").waitForExistence(timeout: patience)); shot("15-open")
        }
    }

    private func always(large: Bool) {
        app.launchEnvironment["CABOOSE_SEED_SHELL"] = "aboutmepack"; enter("", large: large)
        press("About me"); sees("Always pack"); shot("11-about"); press("Always pack"); sees("These are on the packing list of your trips."); shot("12-always")
        show(starts("Hiking boots")).tap(); sees("When is it on the list?"); shot("13-thing"); press("Always"); sees("is on every list.")
    }
    func testAlwaysPackNormal() { always(large: false) }
    func testAlwaysPackLargest() { always(large: true) }
}
