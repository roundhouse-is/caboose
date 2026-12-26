import XCTest

/// A plan of a day from the page of a trip: asked for, used, on the day, in the rain, after a booking moved and without a web search. All data
/// is invented.
final class DayPlanShotsUITests: ScreenTest {
    private var tag = ""
    private func shot(_ name: String) {
        lightAndDark { look in
            ground(isDark: look == "dark")
            let a = XCTAttachment(screenshot: XCUIScreen.main.screenshot()); a.name = "plan-ios-\(name)-\(look)-\(tag)"; a.lifetime = .keepAlways; add(a)
        }
    }
    private func element(_ text: String) -> XCUIElement { app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS %@", text)).firstMatch }
    private func exactly(_ text: String) -> XCUIElement { app.buttons.matching(NSPredicate(format: "label == %@", text)).firstMatch }
    private var field: XCUIElement { app.descendants(matching: .any).matching(NSPredicate(format: "label == %@ AND (elementType == %d OR elementType == %d)", "What would you like to do?", XCUIElement.ElementType.textField.rawValue, XCUIElement.ElementType.textView.rawValue)).firstMatch }
    private func wait(_ text: String) { XCTAssert(element(text).waitForExistence(timeout: patience), "missing: \(text)") }
    private func enter(_ seed: String, large: Bool = false) {
        tag = large ? "largest" : "normal"
        XCUIDevice.shared.appearance = .light
        app.launchEnvironment["CABOOSE_SERVER_URL"] = server.url
        app.launchEnvironment["CABOOSE_SEED_NAV"] = seed
        app.launchEnvironment["CABOOSE_SEED_TODAY"] = "2027-04-13"
        app.launchEnvironment["CABOOSE_SEED_TIME"] = "08:05"
        app.launchEnvironment["CABOOSE_SEED_THEME"] = "light"
        app.launchArguments += textSize(tag)
        server.on("/v1/chat/completions") { _ in .words("The plan is on the card.") }
        app.launch()
        wait("Coast trip")
    }
    /// Brings an element into the free middle of the screen. A list makes only the rows near it.
    private func show(_ e: XCUIElement) {
        for _ in 0..<40 where !(e.exists && e.isHittable && e.frame.midY > 130 && e.frame.midY < app.frame.height * 0.8) {
            let up = !(e.exists && e.frame.midY < 130), low = app.keyboards.firstMatch.exists ? 0.5 : 0.7, from = CGVector(dx: 0.03, dy: up ? low : 0.3), to = CGVector(dx: 0.03, dy: up ? 0.3 : low)
            app.coordinate(withNormalizedOffset: from).press(forDuration: 0.05, thenDragTo: app.coordinate(withNormalizedOffset: to))
        }
        XCTAssert(e.exists && e.isHittable, "not on the screen: \(e)")
    }
    private func press(_ text: String) { let b = exactly(text); show(b); b.tap() }

    private func walk(large: Bool) {
        enter("tripday", large: large)
        let plan = "Plan Tuesday 13 April"
        show(exactly(plan)); shot("1-day"); exactly(plan).tap()
        wait("Caboose plans with this"); shot("2-wish")
        show(exactly("Add something that a plan goes by")); shot("3-goes-by")
        press("Change Eats vegetarian food"); wait("Instead of"); show(exactly("Only for this day")); shot("3-change"); press("Cancel")
        for _ in 0..<8 where !field.isHittable { app.swipeDown(velocity: .slow) }
        field.tap(); write("the coast and lunch at the harbour"); press("Make a plan")
        XCTAssert(exactly("Use this plan").waitForExistence(timeout: patience) || element("A plan for Tuesday").waitForExistence(timeout: patience), "no plan")
        for _ in 0..<12 where !(element("A plan for Tuesday").exists && element("A plan for Tuesday").isHittable) { app.swipeDown(velocity: .slow) }
        shot("4-proposal"); show(exactly("Use this plan")); shot("5-proposal-end")
        exactly("Use this plan").tap(); wait("On the day. Nothing is booked"); show(element("On the day. Nothing is booked")); shot("6-used")
        app.buttons["exchange-close"].firstMatch.tap()
        for _ in 0..<12 where !(element("Next, planned").exists && element("Next, planned").isHittable) { app.swipeDown(velocity: .slow) }
        wait("Next, planned"); shot("7-first")
        show(exactly("Clear the plan of Tuesday")); shot("8-day-planned")
        let stop = element("about 11:35, Fiskebrygga").frame, hours = element("Open 11:30 to 21:00").frame, end = exactly("Clear the plan of Tuesday").frame, next = exactly("Show the other 3 days").frame
        XCTAssertLessThanOrEqual(stop.maxY, hours.minY + 1, "the hours stand under the address")
        XCTAssertLessThan(next.minY - end.maxY, 60, "no empty space under the day")
        exactly("Clear the plan of Tuesday").tap()
        wait("The plan of Tuesday is off the day"); exactly("Undo").tap(); show(exactly("Clear the plan of Tuesday"))
    }
    func testNormal() { walk(large: false) }
    func testLargest() { walk(large: true) }

    func testBroken() { enter("tripdaybroken"); show(exactly("Plan Tuesday again")); shot("9-broken") }
    /// Rain while one is outside: one tap puts the day in an order that stays dry.
    func testRain() {
        enter("tripdayrain"); show(exactly("Leave the plan as it is")); shot("10-rain"); press("Change the plan"); wait("The plan is changed")
        XCTAssert(element("Rain from 10:00").waitForNonExistence(timeout: patience), "the rain still stands there")
    }
    /// The pages do not come: what stands there while one waits.
    private func waits(large: Bool) { enter("tripdaywait", large: large); press("Plan Tuesday 13 April"); show(exactly("Make a plan")); press("Make a plan"); wait("Searching: "); shot("3-wait") }
    func testWait() { waits(large: false) }
    func testWaitLargest() { waits(large: true) }
    /// No web search: the card says what is missing and what still works.
    func testWithoutTheWeb() { enter("tripdayweb"); press("Plan Tuesday 13 April"); press("Make a plan"); wait("No plan for Tuesday 13 April"); shot("11-no-web") }
}
