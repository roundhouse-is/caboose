import XCTest

/// A booking without its time: the word for it, the clock, Undo, a new start of the app, and Edit beside each booking. All data is invented.
final class TripEditUITests: ScreenTest {
    private var tag = ""
    private let add = "Add the time, flight XQ 418 to Lisbon", edit = "Edit flight XQ 418 to Lisbon"
    private func shot(_ name: String) {
        let a = XCTAttachment(screenshot: XCUIScreen.main.screenshot()); a.name = "trip-edit-ios-\(name)-\(tag)"; a.lifetime = .keepAlways; self.add(a)
    }
    private func exactly(_ text: String) -> XCUIElement { app.buttons.matching(NSPredicate(format: "label == %@", text)).firstMatch }
    private func element(_ text: String) -> XCUIElement { app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS %@", text)).firstMatch }
    private func there(_ e: XCUIElement, _ what: String) { XCTAssert(e.waitForExistence(timeout: patience), "\(what) is not there") }
    private func enter(_ seed: String, dark: Bool, large: Bool, today: String? = "2027-02-10") {
        tag = "\(dark ? "dark" : "light")-\(large ? "largest" : "normal")"
        XCUIDevice.shared.appearance = dark ? .dark : .light
        app.launchEnvironment["CABOOSE_SEED_NAV"] = seed
        app.launchEnvironment["CABOOSE_SEED_TODAY"] = today
        app.launchEnvironment["CABOOSE_SEED_THEME"] = dark ? "dark" : "light"
        if app.launchArguments.isEmpty || !app.launchArguments.contains("-UIPreferredContentSizeCategoryName") { app.launchArguments += textSize(large ? "largest" : "normal") }
        app.launch()
    }
    /// Brings an element into the free middle of the page.
    private func show(_ e: XCUIElement) {
        let low = CGVector(dx: 0.03, dy: 0.7), high = CGVector(dx: 0.03, dy: 0.35)
        for _ in 0..<30 where !(e.exists && e.isHittable && e.frame.midY > 140 && e.frame.midY < app.frame.height * 0.78) {
            let back = e.exists && e.frame.midY < 140
            app.coordinate(withNormalizedOffset: back ? high : low).press(forDuration: 0.05, thenDragTo: app.coordinate(withNormalizedOffset: back ? low : high))
        }
        XCTAssert(e.exists && e.isHittable, "not on the screen: \(e)")
    }
    private func set() {
        let wheels = app.pickerWheels
        there(wheels.element(boundBy: 1), "the clock")
        wheels.element(boundBy: 0).adjust(toPickerWheelValue: "09"); wheels.element(boundBy: 1).adjust(toPickerWheelValue: "50")
    }
    private func save() {
        let b = exactly("Save")
        for _ in 0..<3 where !b.isHittable { app.swipeUp() }
        b.tap(); there(element("Leaves at 09:50"), "the word that it is saved")
    }

    private func walk(dark: Bool, large: Bool) {
        enter("tripedit", dark: dark, large: large)
        there(element("No departure time yet"), "the missing time"); show(exactly(add)); shot("1-card")
        exactly(add).tap(); there(element("When does it leave?"), "the question"); there(element("Friday 12 February, time in Munich"), "whose time"); shot("2-clock")
        set(); shot("3-set"); save(); shot("4-undo"); exactly("Undo").tap()
        there(element("No departure time yet"), "the missing time after Undo")
        show(exactly(add)); exactly(add).tap(); set(); save()
        // A new start has what was written.
        app.terminate(); app.launchEnvironment["CABOOSE_FRESH"] = nil; enter("tripeditagain", dark: dark, large: large)
        there(element("09:50"), "the written time"); XCTAssertFalse(element("No departure time yet").exists)
        show(exactly(edit)); shot("5-after"); there(element("You wrote the time"), "whose word it is")
        exactly(edit).tap(); there(element("What is right?"), "the page"); show(exactly("Add to your calendar")); shot("6-edit")
        exactly("Cancel").exists ? () : app.swipeUp()
        for _ in 0..<3 where !exactly("Cancel").isHittable { app.swipeUp() }
        exactly("Cancel").tap()
        show(exactly("Add the time, table at Casa Lumi")); shot("7-table"); show(exactly("Edit car from Kestrel Cars")); shot("8-car"); XCTAssertFalse(exactly("Call +351 21 555 0142").exists)
        show(exactly("Show the other 2 days")); exactly("Show the other 2 days").tap(); show(exactly("Edit flight XQ 419 to Munich")); shot("9-boarding"); there(exactly("Add the time, flight XQ 419 to Munich"), "the calm way")
        // The dots are those of the folder and of its lists, never of a booking.
        for kind in ["Flight", "Table", "Car"] { XCTAssertFalse(app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "More for \(kind)")).firstMatch.exists) }
        XCTAssertGreaterThanOrEqual(exactly("Edit flight XQ 419 to Munich").frame.height, 44)
    }
    func testLightNormal() { walk(dark: false, large: false) }
    func testDarkLargest() { walk(dark: true, large: true) }

    /// The card on Chats asks for the time too.
    private func chats(dark: Bool, large: Bool) {
        enter("tripeditchats", dark: dark, large: large, today: nil)
        there(element("No departure time yet"), "the missing time"); show(exactly(add)); shot("10-chats"); exactly(add).tap(); set(); save(); shot("11-chats-undo"); exactly("Undo").tap()
        there(element("No departure time yet"), "the missing time after Undo")
    }
    func testChatsLightNormal() { chats(dark: false, large: false) }
    func testChatsDarkLargest() { chats(dark: true, large: true) }

    func testOnItsDayTheBranchIsOneTapAway() {
        enter("tripedit", dark: false, large: false, today: "2027-02-13")
        show(exactly("Edit car from Kestrel Cars")); shot("12-car-day"); XCTAssert(app.buttons.matching(NSPredicate(format: "label == %@", "Call +351 21 555 0142")).count > 0)
    }
}
