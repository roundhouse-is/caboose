import XCTest

/// A day of a trip that the person plans: adding a place, its row among the bookings, its page, its time and Undo. Light and dark, normal and
/// largest text. All data is invented.
final class TripStopShotsUITests: ScreenTest {
    private func shot(_ name: String) {
        lightAndDark { look in
            ground(isDark: look == "dark")
            let a = XCTAttachment(screenshot: XCUIScreen.main.screenshot()); a.name = "stops-ios-\(name)-\(look)-\(tag)"; a.lifetime = .keepAlways; add(a)
        }
    }
    private var tag = ""
    private func element(_ text: String) -> XCUIElement { app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS %@", text)).firstMatch }
    private func exactly(_ text: String) -> XCUIElement { app.buttons.matching(NSPredicate(format: "label == %@", text)).firstMatch }
    private func enter(_ seed: String, today: String, large: Bool) {
        tag = large ? "largest" : "normal"
        XCUIDevice.shared.appearance = .light
        app.launchEnvironment["CABOOSE_SEED_NAV"] = seed
        app.launchEnvironment["CABOOSE_SEED_TODAY"] = today
        app.launchEnvironment["CABOOSE_SEED_THEME"] = "light"
        app.launchArguments += textSize(tag)
        app.launch()
        XCTAssert(element("Coast trip").waitForExistence(timeout: patience), "the folder did not open")
    }
    /// Brings an element into the free middle of the page. A list makes only the rows near the screen.
    private func show(_ e: XCUIElement, up: Bool = true) {
        let from = CGVector(dx: 0.03, dy: up ? 0.7 : 0.35), to = CGVector(dx: 0.03, dy: up ? 0.35 : 0.7)
        for _ in 0..<30 where !(e.exists && e.isHittable && e.frame.midY > 140 && e.frame.midY < app.frame.height * 0.72) {
            let back = e.exists && e.frame.midY < 140
            app.coordinate(withNormalizedOffset: back ? to : from).press(forDuration: 0.05, thenDragTo: app.coordinate(withNormalizedOffset: back ? from : to))
        }
        XCTAssert(e.exists && e.isHittable, "not on the screen: \(e)")
    }
    private func press(_ text: String) {
        let b = app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", text)).firstMatch
        XCTAssert(b.waitForExistence(timeout: patience), "no button \(text)")
        b.tap()
    }
    /// A button under the form, which can be below the edge of the screen.
    private func below(_ text: String) {
        let b = app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", text)).firstMatch
        XCTAssert(b.waitForExistence(timeout: patience), "no button \(text)")
        for _ in 0..<4 where !b.isHittable { app.swipeUp() }
        b.tap()
    }
    private func type(_ field: String, _ text: String) {
        let f = app.descendants(matching: .any).matching(NSPredicate(format: "(elementType == %d OR elementType == %d) AND label == %@", XCUIElement.ElementType.textField.rawValue, XCUIElement.ElementType.textView.rawValue, field)).firstMatch
        XCTAssert(f.waitForExistence(timeout: patience), "no field \(field)")
        f.tap(); f.typeText(text)
    }

    private func walk(large: Bool) {
        enter("tripstops", today: "2027-04-13", large: large)
        let add = exactly("Add to Tuesday 13 April"), long = "Tarn Lighthouse and the old keeper's house at the end of the cliff path"
        show(add); shot("1-before"); add.tap()
        XCTAssert(element("A place to go").waitForExistence(timeout: patience)); shot("2-choice"); press("A place to go")
        XCTAssert(element("Address (optional)").waitForExistence(timeout: patience)); shot("3-form")
        type("Name", long); type("Address (optional)", "9 Cliff Road, Tarn")
        if !exactly("Save").isHittable { app.swipeUp() }
        press("Save")
        XCTAssert(element("Planned for").waitForExistence(timeout: patience), "no word that it is planned"); shot("4-day")
        show(exactly("Directions to \(long)")); shot("5-stops")
        show(exactly("Open the day in Maps, Tuesday 13 April")); shot("6-end")
        let mill = exactly("Edit Old mill"); show(mill); mill.tap()
        XCTAssert(exactly("Take it out").waitForExistence(timeout: patience)); shot("7-page"); below("Earlier: ")
        XCTAssert(exactly("Undo").waitForExistence(timeout: patience)); shot("8-undo"); press("Undo")
        let museum = exactly("Edit Glass Museum"); show(museum); museum.tap(); below("Later: ")
        XCTAssert(element("about 17:00").waitForExistence(timeout: patience), "it is not half an hour later")
        show(museum); museum.tap()
        XCTAssert(element("Change the place").waitForExistence(timeout: patience)); shot("9-change")
        let time = app.switches["Set a time"].firstMatch
        if !exactly("Save").isHittable { app.swipeUp() }
        shot("13-change-end")
        XCTAssert(time.waitForExistence(timeout: patience)); if !time.isHittable { app.swipeDown() }
        time.coordinate(withNormalizedOffset: CGVector(dx: 0.93, dy: 0.5)).tap(); below("Save")
        XCTAssert(element("Saved").waitForExistence(timeout: patience), "the time did not go"); XCTAssertFalse(element("about 17:00").exists)
        // Rain on Tuesday: the museum goes to another day, and back.
        show(museum); museum.tap()
        XCTAssert(element("Change the place").waitForExistence(timeout: patience))
        let day = exactly("Day, Tuesday 13 April")
        XCTAssert(day.waitForExistence(timeout: patience)); if !day.isHittable { app.swipeUp() }
        day.tap()
        let next = app.buttons["Wednesday 14 April"].firstMatch
        XCTAssert(next.waitForExistence(timeout: patience), "no 14 April in the days of the trip"); shot("15-days"); next.tap()
        XCTAssert(exactly("Day, Wednesday 14 April").waitForExistence(timeout: patience), "the day is not taken")
        if !exactly("Save").isHittable { app.swipeUp() }
        press("Save")
        XCTAssert(element("Moved to Wednesday 14 April").waitForExistence(timeout: patience), "it did not move"); shot("14-moved"); press("Undo")
        XCTAssert(element("Moved to Wednesday 14 April").waitForNonExistence(timeout: patience))
        show(museum); museum.tap(); below("Take it out")
        XCTAssert(element("Taken out").waitForExistence(timeout: patience)); XCTAssert(museum.waitForNonExistence(timeout: patience), "it is still there")
    }
    func testPlannedDayNormal() { walk(large: false) }
    func testPlannedDayLargest() { walk(large: true) }

    /// A trip that nothing is booked for yet, and a day that the trip does not have.
    func testNothingBookedYet() {
        enter("tripstopsempty", today: "2027-03-24", large: false)
        show(exactly("Add to Sunday 11 April")); shot("11-unbooked")
        show(element("Outside the days of the trip")); shot("10-loose")
    }
}
