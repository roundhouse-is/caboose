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
    private func launchExtra(_ nav: String, _ size: String, lock: String? = nil, today: String? = "2027-03-17", clock: String? = nil, minutes: String? = nil) {
        app.terminate()
        var env = ["CABOOSE_FRESH": "1", "CABOOSE_SEED_NAV": nav, "CABOOSE_SEED_THEME": "light", "CABOOSE_UNDO_SECONDS": "40"]
        if let today { env["CABOOSE_SEED_TODAY"] = today }
        if let lock { env["CABOOSE_LOCK"] = lock }
        if let clock { env["CABOOSE_SEED_CLOCK"] = clock }
        if let minutes { env["CABOOSE_TRAVEL_TIMES"] = minutes }
        app.launchEnvironment = env
        app.launchArguments = textSize(size)
        app.launch()
    }
    private var nextCards: XCUIElementQuery { app.staticTexts.matching(NSPredicate(format: "label BEGINSWITH[c] %@", "Next:")) }
    private func holding(_ s: String) -> XCUIElementQuery { app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS %@", s)) }
    private func folder(_ size: String) {
        // At ten in the morning of a fixed day. By the clock of the phone the pick-up is over from 11:30 on, and then nothing has the card.
        launchExtra("onball", size)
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
            let search = app.searchFields["Search chats, files, About me"].firstMatch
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
    /// Picked up and its Undo on the card, and the train of the early morning that nobody closed.
    func testPickedUpAndUndo() {
        for size in ["normal", "largest"] {
            launchExtra("onballearlier", size)
            seen("Pick up the car")
            lightAndDark { shot("iphone-earlier-card-\($0)-\(size)") }
            reach("On board: Train R 41 to Selvhaven")
            XCTAssertTrue(app.staticTexts["05:10 Train R 41 to Selvhaven"].firstMatch.exists)
            lightAndDark { shot("iphone-earlier-row-\($0)-\(size)") }
            reach("Picked up: Pick up the car", up: true)
            app.buttons["Picked up: Pick up the car"].firstMatch.tap()
            seen("Picked up at")
            XCTAssertTrue(nextCards.firstMatch.waitForNonExistence(timeout: patience), "the return is four days away, and nothing else is booked")
            for _ in 0..<6 { app.swipeDown(velocity: .slow) }
            lightAndDark { shot("iphone-pickedup-\($0)-\(size)") }
            app.buttons["Undo"].firstMatch.tap()
            XCTAssertTrue(app.buttons["Picked up: Pick up the car"].firstMatch.waitForExistence(timeout: patience))
            lightAndDark { shot("iphone-undone-\($0)-\(size)") }
        }
    }
    /// Two taps to the telephone: the other days, then the row of the return.
    func testTheReturnOpensFromItsDay() {
        for size in ["normal", "largest"] {
            launchExtra("onballearlier", size)
            seen("Pick up the car")
            reach("Show the other 4 days"); app.buttons["Show the other 4 days"].firstMatch.tap()
            reach("17:00 Return the car")
            lightAndDark { shot("iphone-return-row-\($0)-\(size)") }
            app.buttons["17:00 Return the car"].firstMatch.tap()
            XCTAssertTrue(app.buttons["Call +49 30 5550 7788"].firstMatch.waitForExistence(timeout: patience))
            for word in ["KC-7719", "4 Harbour Road, 7410 Selvhaven", "Bring it back with a full tank"] { XCTAssertTrue(app.staticTexts[word].firstMatch.exists, word) }
            XCTAssertTrue(app.buttons["Open the mail"].firstMatch.exists && holding("Directions to Kestrel Cars").firstMatch.exists)
            lightAndDark { shot("iphone-return-open-\($0)-\(size)") }
        }
    }
    /// After Checked in no card is left for four nights, and the check-out opens from its own day.
    func testTheCheckOutOpensFromItsDay() {
        for size in ["normal", "largest"] {
            launchExtra("onballstay", size)
            seen("Check in")
            reach("Checked in: Check in"); app.buttons["Checked in: Check in"].firstMatch.tap()
            seen("Checked in at")
            XCTAssertFalse(app.buttons["Checked out: Check out"].firstMatch.exists)
            reach("Show the other 4 days"); app.buttons["Show the other 4 days"].firstMatch.tap()
            reach("11:00 Check out")
            // Clear of the message bar, so that the shot shows it.
            if app.buttons["11:00 Check out"].firstMatch.frame.maxY > app.frame.height * 0.8 { app.swipeUp(velocity: .slow) }
            lightAndDark { shot("iphone-checkout-row-\($0)-\(size)") }
            app.buttons["11:00 Check out"].firstMatch.tap()
            XCTAssertTrue(app.buttons["Call +49 30 5550 2214"].firstMatch.waitForExistence(timeout: patience))
            for word in ["ST-4410", "1 Quay Lane, 7410 Selvhaven"] { XCTAssertTrue(app.staticTexts[word].firstMatch.exists, word) }
            XCTAssertTrue(app.buttons["Open the mail"].firstMatch.exists && holding("Directions to Casa Azulina").firstMatch.exists)
            lightAndDark { shot("iphone-checkout-open-\($0)-\(size)") }
        }
    }
    /// The page is left open with no card on it. The end of the stay comes up on the day before, stands under Earlier today when it is over,
    /// and is gone the day after. The return of a car does the same. A day lasts a minute here.
    func testAnOpenPageSeesTheDaysGoBy() {
        for (nav, name, title) in [("onballstay", "Selvhaven stay", "Check out"), ("onballearlier", "Brightwater pickup", "Return the car")] {
            launchExtra(nav, "normal", clock: "2027-03-18T12:00")
            let earlier = app.staticTexts["Earlier today"].firstMatch
            XCTAssertTrue(holding(name).firstMatch.waitForExistence(timeout: patience), "\(name) is not open")
            XCTAssertEqual(nextCards.count, 0, "\(nav): two days before")
            XCTAssertTrue(nextCards.firstMatch.waitForExistence(timeout: 120), "\(nav): no card on the day before")
            XCTAssertTrue(app.staticTexts[title].firstMatch.exists, title)
            shot("iphone-open-page-\(nav)")
            XCTAssertTrue(nextCards.firstMatch.waitForNonExistence(timeout: 180), "\(nav): the card stays after the end")
            XCTAssertTrue(earlier.waitForExistence(timeout: 10), "\(nav): it is not under Earlier today")
            XCTAssertTrue(earlier.waitForNonExistence(timeout: 90), "\(nav): Earlier today stands still")
        }
    }
    func testTheDayBeforeTheReturn() { extraFolder("onballeve", "eve", "Return the car") }
    /// Returned on the last day, after which nothing more is booked.
    func testReturnedAndUndo() {
        for size in ["normal", "largest"] {
            launchExtra("onballreturn", size)
            seen("Return the car")
            reach("Returned: Return the car")
            app.buttons["Returned: Return the car"].firstMatch.tap()
            seen("Returned at")
            for _ in 0..<4 { app.swipeDown(velocity: .slow) }
            XCTAssertEqual(nextCards.count, 0)
            lightAndDark { shot("iphone-returned-\($0)-\(size)") }
            app.buttons["Undo"].firstMatch.tap()
            XCTAssertTrue(app.staticTexts["Return the car"].firstMatch.waitForExistence(timeout: patience))
        }
    }
    private func reach(_ label: String, up: Bool = false) {
        let b = app.buttons[label].firstMatch
        for _ in 0..<24 where !(b.waitForExistence(timeout: 1) && b.isHittable) { if up { app.swipeDown(velocity: .slow) } else { app.swipeUp(velocity: .slow) } }
        XCTAssertTrue(b.isHittable, "\(label) cannot be reached")
    }

    /// The notices on the lock screen, as an unlocked iPhone shows them and as a locked one does. The simulator has no code and never hides, so
    /// Show Previews is set to Never for the second look, which takes the same way.
    func testNotices() throws { try locks { try notices("onballnotice", ["evening": "Tomorrow 11:30: pick up the car", "go": "Pick-up at 11:30"], open: "4 Harbour Road", $0, "Unlock to see where") } }
    func testNoticesOfAVisit() throws { try locks { try notices("onballnoticehealth", ["evening": "Tomorrow: appointment", "go": "Appointment, 09:30"], open: "Dr. Linde", $0, "Unlock to see more") } }
    func testNoticeOfToday() throws { try locks { try notices("onballnoticetoday", ["today": "Today: a booking"], open: "2 Castle Hill", $0, "Unlock to see where") } }
    /// The evening asks which of two times is right. For its buttons see `AheadTests`: the simulator shows none on its lock screen.
    func testNoticeThatAsks() throws { try locks { try notices("onballasknotice", ["ask": "Tomorrow 10:00 or 17:00: pick up the car"], open: "Which time is right?", $0, "Unlock to see where") } }
    func testNoticeThatAsksForATime() throws { try locks { try notices("onballasktime", ["asktime": "Tomorrow: "], open: "At what time is it?", $0, "Unlock to see where") } }
    /// The notice of the morning: one thing, a bill, and several with what can wait. The simulator writes "Notification" where the title is
    /// hidden, whatever placeholder the category has.
    func testMorningNotices() throws {
        try locks { hides in
            // While titles are hidden all have the same one, so the next must not come before those of the launch before are seen to be gone.
            try notices("morningone", ["one": hides ? "Caboose, Notification" : "Send the signed form today"], open: "Garden", hides, "Caboose, Notification", seconds: 45)
            try notices("morningbill", ["bill": hides ? "Caboose, Notification" : "Water works, 84.20 EUR, due today"], open: "Your bills", hides, "Caboose, Notification", secret: ["Water works"], seconds: 45)
            try notices("morningmore", ["more": hides ? "Caboose, Notification" : "Send the signed form today"], open: "4 more can wait", hides, "Caboose, Notification", secret: ["Water works", "Garden"], seconds: 45)
        }
    }
    /// Pulled open, one thing has its own button and several have one for all.
    func testMorningNoticesPulledOpen() {
        for (nav, title, own) in [("morningone", "Send the signed form today", "Done"), ("morningbill", "Water works, 84.20 EUR, due today", "I paid it"), ("morningmore", "Send the signed form today", "")] {
            app.terminate()
            app.launchEnvironment = ["CABOOSE_FRESH": "1", "CABOOSE_SEED_NAV": nav, "CABOOSE_SEED_THEME": "light", "CABOOSE_NOTICE_SECONDS": "12", "CABOOSE_LOCK": "none"]
            app.launchArguments = []; app.launch()
            if question("Allow").waitForExistence(timeout: 5) { allow("Allow") }
            XCUIDevice.shared.press(.home)
            let home = XCUIApplication(bundleIdentifier: "com.apple.springboard"), notice = home.descendants(matching: .any).matching(identifier: "NotificationShortLookView").firstMatch
            XCTAssertTrue(notice.waitForExistence(timeout: 40), home.debugDescription); XCTAssertTrue(notice.label.contains(title), notice.label)
            notice.press(forDuration: 1.5)
            XCTAssertTrue(home.buttons["Later"].firstMatch.waitForExistence(timeout: patience), home.debugDescription)
            for b in ["Done", "I paid it"] { XCTAssertEqual(home.buttons[b].firstMatch.exists, b == own, "\(b) \(nav)") }
            for (look, name) in [(XCUIDevice.Appearance.light, "light"), (.dark, "dark")] { XCUIDevice.shared.appearance = look; screenAtRest(); shotNow("iphone-notice-\(nav)-open-\(name)") }
            XCUIDevice.shared.appearance = .light; XCUIDevice.shared.press(.home)
        }
    }
    /// Pulled open on the Home Screen, the notice has the two times as buttons, and the tapped one is on the card.
    func testTheAnswerInTheNotice() {
        app.launchEnvironment = ["CABOOSE_FRESH": "1", "CABOOSE_SEED_NAV": "onballasknotice", "CABOOSE_SEED_THEME": "light", "CABOOSE_NOTICE_SECONDS": "15", "CABOOSE_LOCK": "none"]
        app.launch()
        if question("Allow").waitForExistence(timeout: 5) { allow("Allow") }
        seen("Compare the time")
        XCUIDevice.shared.press(.home)
        let home = XCUIApplication(bundleIdentifier: "com.apple.springboard")
        let notice = home.descendants(matching: .any).matching(identifier: "NotificationShortLookView").firstMatch
        XCTAssertTrue(notice.waitForExistence(timeout: 40), home.debugDescription)
        notice.press(forDuration: 1.5)
        let time = home.buttons["17:00"].firstMatch
        XCTAssertTrue(time.waitForExistence(timeout: patience), home.debugDescription)
        shotNow("iphone-notice-ask-open")
        time.tap()
        app.activate()
        XCTAssertTrue(holding("Compare the time").firstMatch.waitForNonExistence(timeout: patience), "the answer is in the folder")
        XCTAssertTrue(holding("17:00").firstMatch.exists)
    }
    /// Without an answer the card has both times with their mails.
    func testTheCardComparesTwoTimes() {
        for size in ["normal", "largest"] {
            launchExtra("onballasks", size); seen("Compare the time"); seen("Mail from Kestrel Cars")
            let use = app.buttons["17:00"].firstMatch
            lightAndDark { shot("iphone-card-compare-\($0)-\(size)") }
            for _ in 0..<12 where !(use.exists && use.isHittable) { app.swipeUp(velocity: .slow) }
            lightAndDark { shot("iphone-card-choices-\($0)-\(size)") }
            use.tap()
            XCTAssertTrue(app.buttons["Undo"].firstMatch.waitForExistence(timeout: patience)); XCTAssertFalse(use.exists, "one time is left")
            app.buttons["Undo"].firstMatch.tap(); XCTAssertTrue(app.buttons["17:00"].firstMatch.waitForExistence(timeout: patience))
        }
    }
    private func locks(_ look: (_ hides: Bool) throws -> Void) throws {
        // Settings has a page for the notices of an app that has asked for them.
        app.launchEnvironment = ["CABOOSE_FRESH": "1", "CABOOSE_SEED_NAV": "onballnotice", "CABOOSE_NOTICE_SECONDS": "600"]
        app.launch()
        if question("Allow").waitForExistence(timeout: 5) { allow("Allow") }
        defer { previews("Always") }
        for hides in [false, true] {
            previews(hides ? "Never" : "Always")
            try look(hides)
        }
    }
    private func previews(_ choice: String) {
        let settings = XCUIApplication(bundleIdentifier: "com.apple.Preferences")
        settings.terminate(); settings.launchArguments = textSize("normal"); settings.launch()
        func open(_ name: String) {
            let row = settings.descendants(matching: .any).matching(NSPredicate(format: "label BEGINSWITH %@ AND (elementType == 9 OR elementType == 75)", name)).firstMatch
            // A swipe can pass a row that a busy Mac fills in late, so the list is searched back up too.
            for step in 0..<12 where !(row.waitForExistence(timeout: 2) && row.isHittable) { if step < 6 { settings.swipeUp() } else { settings.swipeDown() } }
            XCTAssertTrue(row.exists, "\(name) is not in Settings: \(settings.debugDescription)"); row.tap()
        }
        open("Apps"); open("Caboose"); open("Notifications"); open("Show Previews"); open(choice)
        settings.terminate()
    }
    private func notices(_ nav: String, _ titles: KeyValuePairs<String, String>, open: String, _ hides: Bool, _ hidden: String, secret: [String] = [], seconds: Int = 20) throws {
        app.terminate()
        app.launchEnvironment = ["CABOOSE_FRESH": "1", "CABOOSE_SEED_NAV": nav, "CABOOSE_SEED_THEME": "light", "CABOOSE_NOTICE_SECONDS": "\(seconds)", "CABOOSE_LOCK": "none"]
        app.launchArguments = []
        app.launch()
        if question("Allow").waitForExistence(timeout: 5) { allow("Allow") }
        XCTAssertTrue(app.wait(for: .runningForeground, timeout: patience))
        XCUIDevice.shared.press(.home)
        XCUIDevice.shared.perform(NSSelectorFromString("pressLockButton"))
        let home = XCUIApplication(bundleIdentifier: "com.apple.springboard")
        func there(_ s: String) -> XCUIElement { home.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS %@", s)).firstMatch }
        if nav == "onballnoticetoday" {
            // What is due at once came while Caboose was open. iOS then keeps it below the new ones, where a swipe shows it, and the first
            // swipe can go to a screen that has gone dark.
            for _ in 0..<3 where !there(titles[0].value).waitForExistence(timeout: 3) {
                // A second press wakes it, since a swipe does nothing in the dark.
                XCUIDevice.shared.perform(NSSelectorFromString("pressLockButton"))
                home.swipeUp()
            }
        } else {
            // Those of the launch before go first.
            for (_, title) in titles { XCTAssertTrue(there(title).waitForNonExistence(timeout: 15), "\(title) of the launch before still stands") }
        }
        // Each new one lies on top of the one before. The look of the lock screen is that of the iPhone. The app stays asleep: awake it takes
        // back what is not due by the clock.
        for (which, title) in titles {
            XCTAssertTrue(there(title).waitForExistence(timeout: 60), "\(title) is not on the lock screen: \(home.debugDescription)")
            XCTAssertEqual(there(open).exists, !hides, "\(which) \(nav): \(home.debugDescription)"); XCTAssertEqual(there(hidden).exists, hides, "\(which) \(nav)")
            for s in secret { XCTAssertEqual(there(s).exists, !hides, "\(s), \(which) \(nav)") }
            for (look, name) in [(XCUIDevice.Appearance.light, "light"), (.dark, "dark")] {
                XCUIDevice.shared.appearance = look; screenAtRest()
                shotNow("iphone-notice-\(which)\(nav.hasSuffix("health") ? "-health" : "")-\(hides ? "locked" : "unlocked")-\(name)")
            }
            XCTAssertTrue(there(title).exists, "\(title) went away or the next one came")
        }
        XCUIDevice.shared.appearance = .light; app.activate()
    }
    private func shotNow(_ name: String) { let a = XCTAttachment(screenshot: XCUIScreen.main.screenshot()); a.name = name; a.lifetime = .keepAlways; add(a) }

    /// When to leave: from an answer, from the estimate, the question for the location, and the card after Not now.
    func testLeaveFromAnAnswer() { leaves("onballleave", "leave-answer", "Leave by 10:56", minutes: "24") { self.seen("24 min by public transport from Hotel Brygga") } }
    func testLeaveFromTheEstimate() {
        leaves("onballleave", "leave-about", "Leave by 11:00") { self.seen("About 20 min by public transport from Hotel Brygga"); XCTAssertFalse(self.app.buttons["Allow location"].firstMatch.exists, "a start is known") }
        app.buttons.matching(NSPredicate(format: "label CONTAINS %@", "from Hotel Brygga")).firstMatch.tap()
        XCTAssertTrue(app.buttons["On foot"].firstMatch.waitForExistence(timeout: patience)); XCTAssertFalse(app.buttons["By car"].firstMatch.exists, "nobody drives to the car")
        shot("iphone-leave-ways-dark-largest")
        app.buttons["On foot"].firstMatch.tap(); seen("on foot from Hotel Brygga")
    }
    func testLeaveAsksOnce() {
        leaves("onballleaveask", "leave-question", "Tell you when to leave?") { XCTAssertFalse(self.holding("Leave by").firstMatch.exists) }
        app.buttons["Not now"].firstMatch.tap()
        XCTAssertTrue(app.staticTexts["Tell you when to leave?"].firstMatch.waitForNonExistence(timeout: patience))
        XCTAssertTrue(app.staticTexts["Pick up the car"].firstMatch.exists)
        lightAndDark { shot("iphone-leave-nostart-\($0)-largest") }
    }
    func testLeaveForAVisit() { leaves("onballleavevisit", "leave-visit", "Leave by", today: nil, lock: "none") { self.seen("from Hotel Brygga"); XCTAssertTrue(self.holding("Directions to Praxis Linde").firstMatch.exists) } }
    /// A locked iPhone says neither when to leave nor from where. `testNotices` looks at the words that stand there instead.
    func testNoticeOfTheTimeToLeave() throws {
        try locks { hides in
            try notices("onballleavenotice", ["leave": "Pick-up at 11:30"], open: "Leave by 11:00", hides, hides ? "Pick-up at 11:30" : "Unlock to see where", secret: ["Brygga", "Harbour"])
        }
    }
    /// A train with a ticket whose code is kept. A long press for the buttons does nothing on the lock screen of the simulator, see `TicketNoticeTests` for them.
    func testNoticeWithTheTicket() throws {
        try locks { hides in
            try notices("ticketdaygo", ["ticket": "Train at 13:14"], open: "700100200300", hides, hides ? "Train at 13:14" : "Unlock to see where")
        }
    }
    /// The same for an appointment of Your health, with the lock on health folders off.
    func testNoticeOfTheTimeToLeaveForAVisit() throws {
        try locks { hides in
            try notices("onballleavenoticehealth", ["leave": "Appointment, 09:30"], open: "Leave by 09:00", hides, hides ? "Appointment, 09:30" : "Unlock to see more", secret: ["Brygga", "Linde", "Elm"])
        }
    }
    private func leaves(_ nav: String, _ name: String, _ wait: String, minutes: String? = nil, today: String? = "2027-03-17", lock: String? = nil, _ look: () -> Void) {
        for size in ["normal", "largest"] {
            launchExtra(nav, size, lock: lock, today: today, minutes: minutes)
            seen(wait); look()
            let from = app.buttons.matching(NSPredicate(format: "label CONTAINS %@", "from Hotel Brygga")).firstMatch
            for _ in 0..<4 where from.exists && from.frame.maxY > app.frame.height - 180 { app.swipeUp(velocity: .slow) }
            lightAndDark { shot("iphone-\(name)-\($0)-\(size)") }
        }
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

    /// The day in one list, on Chats and on the Timetable.
    func testOneListByDay() {
        for size in ["normal", "largest"] {
            launchExtra("onballday", size, today: nil)
            seen("Pick up the car")
            lightAndDark { shot("iphone-day-chats-\($0)-\(size)") }
            launchExtra("onballdaylist", size, today: nil)
            seen("Pick up the car")
            lightAndDark { shot("iphone-day-timetable-\($0)-\(size)") }
            for n in 1...(size == "largest" ? 4 : 2) { app.swipeUp(velocity: .slow); shot("iphone-day-timetable-down\(n)-\(size)") }
        }
    }
    /// The evening before a flight, and what comes later when it is opened.
    func testTheEveningBefore() {
        for size in ["normal", "largest"] {
            launchExtra("onballdayeve", size, today: nil)
            seen(size == "largest" ? "Sign the flat contract" : "NV 210")
            lightAndDark { shot("iphone-eve-chats-\($0)-\(size)") }
            if size == "largest" {
                for _ in 0..<4 where !app.buttons["Open Flight NV 210 to Oslo Airport"].firstMatch.isHittable { app.swipeUp(velocity: .slow) }
                shot("iphone-eve-chats-down-largest")
            }
            launchExtra("onballdayevelist", size, today: nil)
            seen(size == "largest" ? "Sign the flat contract" : "NV 210")
            lightAndDark { shot("iphone-eve-timetable-\($0)-\(size)") }
            let later = app.buttons.matching(NSPredicate(format: "label BEGINSWITH 'Later, '")).firstMatch
            for _ in 0..<8 where !(later.exists && later.isHittable) { app.swipeUp(velocity: .slow) }
            later.tap()
            app.swipeUp(velocity: .slow)
            lightAndDark { shot("iphone-later-\($0)-\(size)") }
        }
    }
    /// A train in two weeks that was cancelled, on Chats.
    func testACancelledTrainOnChats() {
        for size in ["normal", "largest"] {
            launchExtra("onballdaylost", size, today: nil)
            seen("ancelled")
            lightAndDark { shot("iphone-lost-chats-\($0)-\(size)") }
        }
    }
    /// One card for each kind of booking, and one that was cancelled.
    func testCardsByKind() {
        for (nav, name, wait) in [("onballflight", "flight", "Oslo"), ("onballhotel", "hotel", "Casa Azulina"), ("onballvisits", "visits", "Harbour museum"), ("onballcancelled", "cancelled", "ancelled")] {
            for size in ["normal", "largest"] {
                launchExtra(nav, size)
                XCTAssertTrue(holding(wait).firstMatch.waitForExistence(timeout: patience), "\(name): \(wait) is not on the screen")
                lightAndDark { shot("iphone-card-\(name)-\($0)-\(size)") }
            }
        }
    }
}
