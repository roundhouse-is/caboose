import XCTest

/// On the ball step 1: the next booking first in a trip folder, and the folder of today first on Chats, light and dark, normal and largest.
final class OnBallShotsUITests: ScreenTest {
    private func noAlert() {
        let board = XCUIApplication(bundleIdentifier: "com.apple.springboard")
        let deny = board.buttons["Don't Allow"].firstMatch
        if deny.waitForExistence(timeout: 1) { deny.tap() }
        let allow = board.buttons["Allow"].firstMatch
        if allow.waitForExistence(timeout: 1) { allow.tap() }
        XCTAssertFalse(allow.exists || deny.exists, "a system alert covers the page")
    }
    private func shot(_ name: String) {
        noAlert()
        screenAtRest()
        let a = XCTAttachment(screenshot: XCUIScreen.main.screenshot())
        a.name = name; a.lifetime = .keepAlways
        add(a)
    }
    private func launch(_ nav: String, _ size: String) {
        app.terminate()
        app.launchEnvironment = ["CABOOSE_FRESH": "1", "CABOOSE_SEED_NAV": nav, "CABOOSE_SEED_THEME": "light"]
        app.launchArguments = textSize(size)
        app.launch()
    }
    private func launchExtra(_ nav: String, _ size: String, lock: String? = nil, today: String? = "2027-03-17") {
        app.terminate()
        var env = ["CABOOSE_FRESH": "1", "CABOOSE_SEED_NAV": nav, "CABOOSE_SEED_THEME": "light"]
        if let today { env["CABOOSE_SEED_TODAY"] = today }
        if let lock { env["CABOOSE_LOCK"] = lock }
        app.launchEnvironment = env
        app.launchArguments = textSize(size)
        app.launch()
    }
    private var nextCards: XCUIElementQuery { app.staticTexts.matching(NSPredicate(format: "label BEGINSWITH[c] %@", "Next:")) }
    private func holding(_ s: String) -> XCUIElementQuery { app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS %@", s)) }
    private func folder(_ size: String) {
        launch("onball", size)
        seen("Pick up the car")
        seen("KC-7719")
        seen("11:30")
        XCTAssertEqual(nextCards.count, 1, "the folder has one Next card")
        lightAndDark { shot("iphone-folder-\($0)-\(size)") }
        let terms = app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "All terms")).firstMatch
        for _ in 0..<10 where !(terms.exists && terms.isHittable) { app.swipeUp(velocity: .slow) }
        shot("iphone-folder-terms-\(size)")
    }
    private func chats(_ size: String) {
        launch("onballchats", size)
        let folder = app.staticTexts["Selvhaven in December"].firstMatch
        for _ in 0..<12 where !(folder.exists && folder.isHittable && folder.frame.maxY < app.frame.height - 140) { app.swipeUp() }
        XCTAssertTrue(folder.exists && folder.isHittable, "Selvhaven in December is not on the screen")
        seen("1 thing today")
        lightAndDark { shot("iphone-chats-\($0)-\(size)") }
    }
    private func extraFolder(_ nav: String, _ name: String, _ wait: String) {
        for size in ["normal", "largest"] {
            launchExtra(nav, size)
            seen(wait)
            lightAndDark { shot("iphone-\(name)-\($0)-\(size)") }
        }
    }
    private func lockedHealthSearch() {
        for size in ["normal", "largest"] {
            // The rows of Chats and of search count from the day of the phone.
            launchExtra("onballhealth", size, lock: "on", today: nil)
            // Chats says one thing of a locked health folder, and VoiceOver reads the same.
            let row = holding("Your health, locked. 1 thing today").firstMatch
            for _ in 0..<6 where !row.waitForExistence(timeout: 2) { app.swipeUp() }
            XCTAssertTrue(row.exists, "the locked row on Chats does not say 1 thing today")
            XCTAssertFalse(holding("2 things").firstMatch.exists, "the locked row says how much the folder holds")
            lightAndDark { shot("iphone-chats-locked-health-\($0)-\(size)") }
            app.swipeDown(velocity: .fast)
            let search = app.searchFields["Search chats, files, memory"].firstMatch
            XCTAssertTrue(search.waitForExistence(timeout: patience), "the search field is not on Chats")
            search.tap()
            write("Your health")
            let key = app.keyboards.buttons["Search"].firstMatch
            if key.exists { key.tap() } else { app.swipeDown() }
            _ = app.keyboards.firstMatch.waitForNonExistence(timeout: patience)
            seen("Your health, locked")
            XCTAssertTrue(holding("thing today").firstMatch.waitForNonExistence(timeout: patience), "search shows more of a locked folder than its name")
            lightAndDark { shot("iphone-search-locked-health-\($0)-\(size)") }
        }
    }
    /// The page stays open past the arrival of the first train. The wait ends with the change; the bound is one minute and the start of the app.
    func testTheCardMovesOnWhileThePageStaysOpen() {
        launchExtra("onballsoon", "normal", today: nil)
        seen("Arrives")
        XCTAssertTrue(app.staticTexts["Train RE 96 to Tindvik"].firstMatch.waitForExistence(timeout: 100), "the card stayed on a train that has arrived")
        XCTAssertFalse(app.staticTexts["Arrives"].firstMatch.exists)
    }
    /// The person reads the mail while the train arrives, and comes back to the page after that.
    func testTheCardMovesOnWhileAnotherPageIsOpen() throws {
        launchExtra("onballsoon", "normal", today: nil)
        seen("Arrives")
        let shown = app.staticTexts.matching(NSPredicate(format: "label MATCHES %@", "[0-9]{2}:[0-9]{2}")).firstMatch.label.split(separator: ":").compactMap { Int($0) }
        let arrives = try XCTUnwrap(Calendar.current.date(bySettingHour: shown[0], minute: shown[1], second: 0, of: .now))
        app.buttons["Open the mail"].firstMatch.tap()
        XCTAssertTrue(app.staticTexts["What this mail adds"].firstMatch.waitForExistence(timeout: patience), "the mail did not open")
        let passed = XCTNSPredicateExpectation(predicate: NSPredicate { _, _ in Date.now > arrives }, object: nil)
        XCTAssertEqual(XCTWaiter.wait(for: [passed], timeout: 100), .completed)
        app.buttons["BackButton"].firstMatch.tap()
        XCTAssertTrue(app.staticTexts["Train RE 96 to Tindvik"].firstMatch.waitForExistence(timeout: patience), "the card stayed on a train that has arrived")
        XCTAssertFalse(app.staticTexts["Arrives"].firstMatch.exists)
    }
    /// The person's correction brings the departure forward while the page is open. The wait ends with the change; the bound is one minute and a bit.
    func testTheCardFollowsATimeThatWasMovedForward() {
        launchExtra("onballmoved", "normal", today: nil)
        seen("Train R 41 to Kornmark")
        let old = app.staticTexts.matching(NSPredicate(format: "label MATCHES %@", "[0-9]{2}:[0-9]{2}")).firstMatch.label
        XCUIDevice.shared.press(.home)
        XCTAssertTrue(app.wait(for: .runningBackground, timeout: patience))
        app.activate()
        XCTAssertTrue(app.staticTexts[old].firstMatch.waitForNonExistence(timeout: patience), "the page did not take the corrected time")
        XCTAssertFalse(app.staticTexts["Arrives"].firstMatch.exists)
        XCTAssertTrue(app.staticTexts["Arrives"].firstMatch.waitForExistence(timeout: 100), "the card stayed on a train that has left")
    }
    func testATripWithEverythingCancelledSaysSo() {
        launchExtra("onballcancelled", "normal")
        seen("All bookings of this trip are cancelled.")
        XCTAssertEqual(nextCards.count, 0)
    }
    func testANoticeOfAnAppointmentOpensItsRow() {
        launchExtra("onballappointment", "normal")
        let row = holding("Dentist check").firstMatch
        XCTAssertTrue(row.waitForExistence(timeout: patience), "the row of the appointment is not on the screen")
        screenAtRest()
        XCTAssertTrue(row.isHittable)
    }
    func testANoticeOfAMergedBookingOpensTheCard() {
        launchExtra("onballmerged", "largest")
        seen("KC-7719")
        screenAtRest()
        XCTAssertTrue(nextCards.firstMatch.isHittable, "the page went to the day row and not to the card")
    }
    func testFolderNormal() { folder("normal") }
    func testFolderLargest() { folder("largest") }
    func testChatsNormal() { chats("normal") }
    func testChatsLargest() { chats("largest") }
    func testTrainsOneNumber() { extraFolder("onballtrains", "trains", "Train R 41 to Kornmark") }
    func testAfterTomorrow() { extraFolder("onballafter", "after", "After that, tomorrow") }
    func testReturnCard() {
        extraFolder("onballreturn", "return", "Return the car")
        XCTAssertFalse(app.staticTexts["Bring"].firstMatch.exists, "a return asks for the papers of the pick-up")
    }
    func testReturnFromAMailAndItsPaper() {
        launchExtra("onballpaper", "normal")
        seen("Return the car")
        XCTAssertTrue(app.staticTexts["4 Harbour Road, 7410 Selvhaven"].firstMatch.exists && app.buttons["Directions to Kestrel Cars, 4 Harbour Road, 7410 Selvhaven"].firstMatch.exists)
        shot("iphone-return-paper-light-normal")
    }
    func testOneWayReturn() { extraFolder("onballoneway", "oneway", "Oslo Airport") }
    func testHotelWithoutAnAddress() { extraFolder("onballhotel", "hotel", "Casa Azulina") }
    func testFlightDay() { extraFolder("onballflight", "flight", "Boarding") }
    func testTwoVisits() { extraFolder("onballvisits", "visits", "After that: Fortress tour at 14:00") }
    func testLockedHealthInSearch() { lockedHealthSearch() }
}
