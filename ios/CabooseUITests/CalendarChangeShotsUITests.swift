import XCTest

/// Events of a mail that are added, then get a place, another time or are taken out, in the calendar of the simulator. iOS asks as it asks a
/// person: first for adding, then for full access. Light and dark, normal and largest text.
final class CalendarChangeShotsUITests: ScreenTest {
    /// The year after this one, since a day that is over is not offered.
    private let year = Calendar(identifier: .gregorian).component(.year, from: .now) + 1
    private func new(_ month: String) -> String { #"{"events":[{"title":"Swimming","start":"2027-03-09T16:00"},{"title":"Dentist, Dr. Müller","start":"2027-03-11T09:00","end":"2027-03-11T09:45","location":"Hafenstraße 3, Kornmark"},{"title":"Coffee with Priya","start":"2027-03-12T15:00","end":"2027-03-12T16:00","location":"Café Birke"}]}"#.replacing("2027-03", with: month) }

    /// The calendar and what iOS allows both stay between runs, and an event that is there already is not added again.
    private func freshCalendar(_ month: String) {
        app.resetAuthorizationStatus(for: .calendar)
        let empty = XCTDarwinNotificationExpectation(notificationName: "is.roundhouse.caboose.debug.calendar.empty")
        app.launchEnvironment["CABOOSE_EMPTY_CALENDAR"] = month
        app.launch()
        allow("Allow Full Access")
        XCTAssertEqual(XCTWaiter.wait(for: [empty], timeout: patience), .completed, "the calendar was not emptied")
        app.launchEnvironment["CABOOSE_EMPTY_CALENDAR"] = nil
        app.resetAuthorizationStatus(for: .calendar)
    }

    private func run(_ size: String) {
        func shot(_ name: String) {
            app.keyboards.firstMatch.exists ? app.swipeDown() : ()
            lightAndDark { look in
                let folder = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0].appending(path: "calendar-change-shots", directoryHint: .isDirectory)
                try? FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
                try? XCUIScreen.main.screenshot().pngRepresentation.write(to: folder.appending(path: "ios-\(name)-\(look)-\(size).png"))
            }
        }
        /// The rest of a card that is taller than the screen, and back to its buttons.
        func higher(_ name: String) {
            guard size == "largest" else { return }
            for n in 1...3 { app.swipeDown(velocity: .slow); shot("\(name)-up\(n)") }
            for _ in 1...3 { app.swipeUp() }
        }
        let month = "\(year)-\(size == "largest" ? "05" : "03")"
        XCUIDevice.shared.appearance = .light
        app.launchEnvironment["CABOOSE_SEED_THEME"] = "light"
        app.launchArguments += textSize(size)
        freshCalendar(month)
        server.add(.call("calendar_add", new(month)), .words("All three are in your calendar. The mail gives no place for Swimming."))
        open(); say("Add the three appointments to my calendar")
        seen("Add 3 events to your calendar?")
        shot("1-add")
        higher("1-add")
        tap("Add 3 events")
        allow("Allow")
        seen("All three are in your calendar.")
        shot("2-added")
        let ids = server.chats[1].body.matches(of: /\{id: ([a-z0-9-]+)\}/).map { String($0.1) }
        XCTAssertEqual(ids.count, 3)
        server.add(.call("calendar_change", #"{"changes":[{"id":"\#(ids[0])","location":"Sports hall, Straße am See 4","end":"\#(month)-09T17:30"},{"id":"\#(ids[1])","start":"\#(month)-11T10:00"},{"id":"\#(ids[2])","remove":true}]}"#), .words("Swimming has its place, the dentist is an hour later and the coffee is out."))
        say("Swimming is in the sports hall until half past five, the dentist is an hour later, and coffee is off")
        allow("Allow Full Access")
        seen("and take \"Coffee with Priya\" out?")
        shot("3-change")
        higher("3-change")
        tap("Allow once")
        seen("Swimming has its place")
        shot("4-changed")
        // The card of the first answer has one of its own, which takes the events out as well.
        app.buttons.matching(NSPredicate(format: "label BEGINSWITH 'Undo all'")).allElementsBoundByIndex.last?.tap()
        seen("This change is taken back"); XCTAssertFalse(app.staticTexts["Taken out of your calendar again"].exists)
        shot("5-undone")
        server.add(.call("calendar_change", #"{"changes":[{"id":"\#(ids[1])","location":"Hafenstraße 3, Kornmark"}]}"#), .words("The address is there already."))
        say("Add the address of the dentist"); seen("The address is there already.")
        shot("6-nothing-new")
    }

    /// What stands in the chat while a turn runs, and the list that was looked up for it behind its step.
    private func turn(_ size: String) {
        func shot(_ name: String) {
            lightAndDark { look in
                let folder = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0].appending(path: "calendar-change-shots", directoryHint: .isDirectory)
                try? FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
                try? XCUIScreen.main.screenshot().pngRepresentation.write(to: folder.appending(path: "ios-\(name)-\(look)-\(size).png"))
            }
        }
        let month = "\(year)-\(size == "largest" ? "06" : "04")"
        XCUIDevice.shared.appearance = .light
        app.launchEnvironment["CABOOSE_SEED_THEME"] = "light"
        app.launchArguments += textSize(size)
        freshCalendar(month)
        open(); chatMenu("Auto mode"); app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.17)).tap()
        server.add(.call("calendar_add", #"{"title":"Cello lesson","start":"\#(month)-07T15:30","end":"\#(month)-07T16:15","location":"Room 2, Elm School"}"#), .words("The first lesson is in."))
        say("Add the usual lesson"); allow("Allow"); seen("The first lesson is in.")
        // The last round is slow, so that the turn still runs while the pictures are taken.
        var slow = StandIn.Reply.call("calendar_read", #"{"from":"\#(month)-14","to":"\#(month)-14"}"#, id: "c3"); slow.gap = size == "largest" ? 14 : 8
        server.add(.call("calendar_read", #"{"from":"\#(month)-01","to":"\#(month)-28"}"#, id: "c1"), .call("calendar_add", #"{"title":"Extra lesson","start":"\#(month)-14T16:15","end":"\#(month)-14T17:00","location":"Room 2, Elm School"}"#, id: "c2"), slow, .words("The extra lesson is in your calendar."))
        app.buttons["New chat"].firstMatch.tap(); say("Add an extra lesson, 16:15 to 17:00"); allow("Allow Full Access")
        seen("Extra lesson"); XCTAssertFalse(app.buttons["Undo"].exists, "the card has no buttons while the turn runs")
        shot("turn-runs")
        XCTAssert(app.staticTexts.matching(NSPredicate(format: "label CONTAINS 'The extra lesson is in your calendar.'")).firstMatch.waitForExistence(timeout: 60)); shot("turn-done")
        for _ in 0..<(size == "largest" ? 5 : 1) { app.swipeDown() }
        tap("3 steps"); shot("turn-steps")
        let show = app.buttons["Show what was looked up"].firstMatch
        // iOS calls a button hittable that is still under the message field.
        let floor = app.textFields["Message"].frame.minY
        for _ in 0..<6 where !(show.exists && show.isHittable && show.frame.maxY <= floor) { app.swipeUp(velocity: .slow) }
        show.tap(); XCTAssert(app.buttons["Hide what was looked up"].waitForExistence(timeout: patience))
        settled(app.buttons["Hide what was looked up"]); XCTAssert(app.buttons["Hide what was looked up"].isHittable, "the list opens where the finger is"); shot("turn-list")
        app.swipeUp(velocity: .slow); shot("turn-list-2")
    }
    func testTheTurnNormal() { turn("normal") }
    func testTheTurnLargest() { turn("largest") }

    func testNormal() { run("normal") }
    func testLargest() { run("largest") }
}
