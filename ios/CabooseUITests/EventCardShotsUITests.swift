import XCTest

/// The card that asks before events are added, in each of its states, light and dark, normal and largest text.
final class EventCardShotsUITests: ScreenTest {
    private func run(_ size: String) {
        var n = 0
        func shot(_ name: String) {
            lightAndDark { look in
                let folder = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0].appending(path: "event-card-shots", directoryHint: .isDirectory)
                try? FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
                try? XCUIScreen.main.screenshot().pngRepresentation.write(to: folder.appending(path: "ios-event-card-\(name)-\(look)-\(size).png"))
            }
        }
        /// The whole card: from its top to its buttons.
        func whole(_ name: String) {
            for _ in 0..<(size == "largest" ? 5 : 1) { app.swipeDown() }
            for i in 1...(size == "largest" ? 5 : 2) { shot(i == 1 ? name : "\(name)-\(i)"); app.swipeUp(velocity: .slow) }
        }
        /// Each card has a chat of its own, so that it stands at the top.
        func ask(_ events: String, _ body: () -> Void) {
            n += 1
            if n > 1 { app.buttons["New chat"].tap(); XCTAssert(app.staticTexts["Not added, number \(n - 1)."].waitForNonExistence(timeout: patience)) }
            server.add(.call("calendar_add", #"{"events":[\#(events)]}"#), .words("Not added, number \(n)."))
            say("Add these, number \(n)" + (events.contains("weekday") ? ", on Thursday" : "")); body(); tap("Not now"); seen("Not added, number \(n).")
        }
        XCUIDevice.shared.appearance = .light
        app.launchEnvironment["CABOOSE_SEED_THEME"] = "light"
        app.launchArguments += textSize(size)
        // An access that is taken back ends the app, so this comes before the start.
        app.resetAuthorizationStatus(for: .calendar)
        open()
        // An event that is there, and the access to see it, for the card that says what is at the same time.
        server.add(.call("calendar_add", #"{"title":"Call with Ida","start":"2027-03-02T15:00","end":"2027-03-02T16:00"}"#), .words("Not added, number 0."))
        say("Call with Ida"); XCTAssert(app.buttons["Add"].firstMatch.waitForExistence(timeout: patience)); app.buttons["Add"].firstMatch.tap(); allow("Allow"); seen("Not added, number 0.")
        server.add(.call("calendar_read", #"{"from":"2027-03-02","to":"2027-03-02"}"#), .words("The call is there."))
        say("What is on that day?"); allow("Allow Full Access"); seen("The call is there.")
        app.buttons["New chat"].tap()
        ask(#"{"title":"Viewing the flat","start":"2027-03-02T14:30"}"#) {
            XCTAssert(app.staticTexts.matching(NSPredicate(format: "label CONTAINS 'At the same time: Call with Ida'")).firstMatch.waitForExistence(timeout: patience)); whole("clash")
        }
        let dentist = #"{"title":"Dentist","start":"2027-03-04T14:30"}"#
        ask(dentist) {
            seen("Add this to your calendar?"); whole("one")
            tap("14:30 to 15:30. Change the time"); whole("one-time")
        }
        ask(#"{"title":"Dentist, Dr. Müller","start":"2027-03-04T09:00","end":"2027-03-04T09:45","location":"Hafenstraße 3, Kornmark","notes":"Bring the insurance card"}"#) {
            let last = app.buttons.matching(NSPredicate(format: "label CONTAINS 'reminder up to the calendar'")).firstMatch
            XCTAssert(last.waitForExistence(timeout: patience)); last.tap(); whole("one-reminder")
            let hide = app.switches.matching(NSPredicate(format: "label BEGINSWITH 'Private'")).firstMatch
            for _ in 0..<4 where !(hide.exists && hide.isHittable) { app.swipeDown() }
            hide.tap(); whole("one-private")
        }
        ask(#"{"title":"Therapy","start":"2027-03-04T09:00","end":"2027-03-04T09:45","reminder":"2 hours before","hide_title":true}"#) {
            XCTAssert(app.buttons["Title, Appointment"].waitForExistence(timeout: patience))
            let last = app.buttons.matching(NSPredicate(format: "label CONTAINS '2 hours before'")).firstMatch
            XCTAssert(last.waitForExistence(timeout: patience)); last.tap(); whole("one-asked")
        }
        ask(#"{"title":"Fair in Kornmark","start":"2028-03-04","end":"2028-03-05"}"#) {
            seen("Add this to your calendar?"); whole("whole-day")
            let day = app.buttons.matching(NSPredicate(format: "label BEGINSWITH 'Day, '")).firstMatch
            for _ in 0..<5 where !(day.exists && day.isHittable) { app.swipeDown() }
            day.tap(); whole("one-day")
        }
        ask(#"\#(dentist),{"title":"Swimming","start":"2027-03-05T16:00","end":"2027-03-05T17:00","location":"Sports hall"},{"title":"Parents' evening","start":"2027-03-09T19:00","end":"2027-03-09T20:30","location":"Room 4, Elm School"}"#) {
            seen("Add 3 events to your calendar?")
            app.descendants(matching: .any).matching(NSPredicate(format: "label BEGINSWITH 'Swimming, Friday 5 March'")).firstMatch.tap()
            XCTAssert(app.buttons["Add 2 events"].waitForExistence(timeout: patience)); whole("several")
            for _ in 0..<5 { app.swipeDown() }
            app.buttons.matching(NSPredicate(format: "label CONTAINS 'Dentist' AND label CONTAINS '14:30'")).firstMatch.tap(); whole("several-open")
        }
        ask(#"{"title":"Swimming trip","start":"2027-03-10T09:00","weekday":"Thursday"},{"title":"Choir","start":"2027-03-11T19:00","end":"2027-03-11T20:30"}"#) { seen("Pick the day of 1 event first."); whole("doubt") }
    }

    func testNormal() { run("normal") }
    func testLargest() { run("largest") }
}
