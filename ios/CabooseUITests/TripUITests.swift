import XCTest

/// A folder of bookings, from the trip of folders.json and a stand-in for the mailbox, shows the trip by itself.
final class TripUITests: ScreenTest {
    private func shot(_ name: String) { let a = XCTAttachment(screenshot: app.screenshot()); a.name = name; a.lifetime = .keepAlways; add(a) }
    private var mail: MailStandIn!

    /// One mail of the trip: as it lies in the mailbox, and what a model reads in it.
    nonisolated private struct Case: @unchecked Sendable {
        let subject: String, day: String, raw: String, number: String, entries: [[String: Any]]
        init(_ m: [String: Any], subject: String, number: String) {
            func s(_ k: String) -> String { m[k] as? String ?? "" }
            let at = ISO8601DateFormatter().date(from: s("date"))!
            func written(_ format: String) -> String { let f = DateFormatter(); f.locale = Locale(identifier: "en_US_POSIX"); f.dateFormat = format; return f.string(from: at) }
            self.subject = subject; self.number = number; day = written("EEEE d MMMM yyyy")
            let head = "From: \(s("name")) <\(s("from"))>\nTo: alex@gmail.com\nSubject: \(subject)\nMessage-ID: <\(s("id"))@trip.example>\nDate: \(written("EEE, d MMM yyyy HH:mm:ss Z"))\n"
            raw = s("html").isEmpty ? head + "Content-Type: text/plain; charset=utf-8\n\n\(s("text"))\n"
                : head + "Content-Type: multipart/alternative; boundary=\"b1\"\n\n--b1\nContent-Type: text/plain; charset=utf-8\n\n\(s("text"))\n--b1\nContent-Type: text/html; charset=utf-8\n\n\(s("html"))\n--b1--\n"
            entries = m["entries"] as? [[String: Any]] ?? []
        }
    }
    /// The trip of folders.json is in March 2027. Once that is over, all its days are whole weeks later, so that the flight is ahead of the day of the run.
    nonisolated private enum Later {
        private static let plain: Calendar = { var c = Calendar(identifier: .gregorian); c.timeZone = .gmt; return c }()
        private static func at(_ year: Int, _ month: Int, _ day: Int) -> Date { plain.date(from: DateComponents(year: year, month: month, day: day))! }
        private static let by: Int = {
            let flight = at(2027, 3, 19), ahead = Date.now.addingTimeInterval(14 * 86_400), days = Int((ahead.timeIntervalSince(flight) / 86_400).rounded(.up))
            return max(0, (days + 6) / 7 * 7)
        }()
        private static func written(_ day: Date, _ format: String, _ language: String) -> String {
            let f = DateFormatter(); f.locale = Locale(identifier: language); f.timeZone = .gmt; f.dateFormat = format; return f.string(from: day)
        }
        private static func moved(_ month: Int, _ day: Int) -> Date { at(2027, month, day).addingTimeInterval(Double(by) * 86_400) }
        static func day(_ march: Int) -> String { written(moved(3, march), "d MMMM", "en_US_POSIX") }
        static func on(_ text: String) -> String {
            guard by > 0 else { return text }
            return text.replacing(/2027-(\d\d)-(\d\d)/) { written(moved(Int($0.1)!, Int($0.2)!), "yyyy-MM-dd", "en_US_POSIX") }
                .replacing(/(\d\d) March 2027/) { written(moved(3, Int($0.1)!), "d MMMM yyyy", "en_US_POSIX") }
                .replacing(/(\d\d)\. März 2027/) { written(moved(3, Int($0.1)!), "d. MMMM yyyy", "de_DE") }
                .replacing(/(\d\d) de março de 2027/) { written(moved(3, Int($0.1)!), "d 'de' MMMM 'de' yyyy", "pt_PT") }
        }
        static func on(_ part: Any) -> Any {
            if let s = part as? String { return on(s) as String }
            if let l = part as? [Any] { return l.map { on($0) as Any } }
            if let o = part as? [String: Any] { return o.mapValues { on($0) as Any } }
            return part
        }
    }
    nonisolated private static func reply(_ r: StandIn.Request, _ all: [Case]) -> StandIn.Reply {
        func json(_ o: Any) -> String { String(decoding: (try? JSONSerialization.data(withJSONObject: o)) ?? Data(), as: UTF8.self) }
        if r.body.contains("You read a chat between a person") { return .words(#"{"name":"Lisbon trip","search":["NordVia","Casa Azulina"]}"#) }
        if r.body.contains("You give the matter of a mail a name") { return .words(#"{"name":"Lisbon trip","number":""}"#) }
        if r.body.contains("You tell a person where") { return .words("Your trip to Lisbon is booked.") }
        let shown = r.body.components(separatedBy: "<email_data").dropFirst().compactMap { p in all.first { p.contains("subject: \($0.subject)\\n") && p.contains("date: \($0.day)\\n") } }
        func each(_ f: (Case) -> [[String: Any]]) -> [[String: Any]] { shown.enumerated().flatMap { i, c in f(c).map { $0.merging(["mail": "\(i + 1)"]) { a, _ in a } } } }
        if r.body.contains("You look through what a search found") { return .words(json(["mails": each { [["fits": "yes", "number": $0.number]] }]), chunk: 400) }
        if r.body.contains("You read mails for a folder") { return .words(json(["entries": each(\.entries)]), chunk: 400) }
        if !r.body.contains("Keep track of") { return .words("That sounds good.") }
        return r.body.contains(#""role":"tool""#) ? .words("I found the mails about it. Look at the card.") : .call("folder", #"{"action":"start","name":"Lisbon trip","search":"NordVia, Casa Azulina"}"#)
    }

    private func start() throws {
        let at = try XCTUnwrap(Bundle(for: Self.self).url(forResource: "folders", withExtension: "json")), doc = try XCTUnwrap(JSONSerialization.jsonObject(with: Data(contentsOf: at)) as? [String: Any])
        let mails = try XCTUnwrap(Later.on(try XCTUnwrap((doc["trips"] as? [String: Any])?["mails"])) as? [[String: Any]])
        let subjects = ["tickets": "Buchung NV8K2P", "hotel": "Reserva CA-5521", "moved": "Your flight NV 412 has changed"]
        let all = try subjects.keys.sorted().map { id in Case(try XCTUnwrap(mails.first { $0["id"] as? String == id }), subject: subjects[id]!, number: id == "hotel" ? "CA-5521" : "NV8K2P") }
        mail = try MailStandIn(password: "abcdefghijklmnop", mails: all.map(\.raw))
        app.launchEnvironment["CABOOSE_MAIL_PORTS"] = mail.ports
        // The page is looked at two days before the flight.
        app.launchEnvironment["CABOOSE_SEED_TODAY"] = Later.on("2027-03-17")
        server.on("/v1/chat/completions") { Self.reply($0, all) }
        open(); openSettings(); openAddMail()
        write("alex@gmail.com", into: mailAddressField); tap("Continue"); tap("I have one already")
        app.secureTextFields["App password"].tap(); app.typeText("abcd efgh ijkl mnop"); tap("Connect"); tapSheetDone()
        seen("Connected")
        app.buttons["Done"].tap(); app.buttons["New chat"].tap()
        say("Keep track of my Lisbon trip")
        seen("Not kept yet")
        find("Keep this folder").tap()
        seenNext()
        // The hotel is another sender, so the folder may ask whether its mail belongs.
        let hotel = button("Belongs here: Reserva"), there = button("Edit stay at Casa Azulina")
        var swiped = 0
        while !hotel.exists, !there.exists, swiped < 14 { app.swipeUp(velocity: .fast); swiped += 1 }
        if hotel.exists { hotel.tap() }
        // The mail that belongs here adds its stay to the days above, so back to the top by the card, not by the count. The name of
        // the folder is in the bar too, wherever the page stands.
        let card = app.staticTexts.matching(NSPredicate(format: "label BEGINSWITH %@", "Next: ")).firstMatch
        for _ in 0..<swiped + 8 where !(card.exists && card.isHittable) { app.swipeDown(velocity: .fast) }
    }

    /// The card on top: when the gate closes, of which flight, and where.
    private func seenNext(_ line: UInt = #line) {
        for words in ["Gate closes", "07:35", "Flight NV 412 to Lisbon", "Terminal 1, Gate B12"] {
            XCTAssert(app.staticTexts[words].firstMatch.waitForExistence(timeout: patience), "\(words) is not on the screen", line: line)
        }
    }

    /// Brings a row to the middle, away from the bars that would take the tap.
    private func find(_ start: String) -> XCUIElement {
        let b = button(start)
        for _ in 0..<14 { if b.exists, b.isHittable, b.frame.midY < app.frame.height * 0.8 { break }; app.swipeUp(velocity: .slow) }
        XCTAssert(b.isHittable, "\(start) is not on the screen")
        return b
    }
    private func text(_ start: String) {
        let t = app.staticTexts.matching(NSPredicate(format: "label BEGINSWITH %@", start)).firstMatch
        for step in 0..<16 {
            if t.waitForExistence(timeout: 2), t.isHittable, t.frame.midY < app.frame.height * 0.7 { break }
            if step < 8 { app.swipeUp(velocity: .slow) } else { app.swipeDown(velocity: .slow) }
        }
        XCTAssert(t.exists && t.isHittable, "\(start) is not on the screen")
    }

    func testATripShowsItselfAndGoesToTheCalendarAfterAYes() throws {
        try start()
        seenNext()
        seen("After that: Check in at Casa Azulina from 15:00")
        shot("trip-next")
        XCTAssertFalse(app.staticTexts["Your trip to Lisbon is booked."].exists, "the trip says by itself where it stands")
        text("Friday \(Later.day(19))")
        seen("From NordVia's mail of \(Later.day(16)). Check the board.")
        shot("trip-day")
        find("Edit flight NV 412").tap()
        find("Add to your calendar").tap()
        seen("Add this to your calendar?")
        seen("Booking NV8K2P")
        shot("trip-calendar-one")
        tap("Not now")
        // The way back leads to the page of the booking.
        seen("What is right?"); find("Cancel").tap()
        // The whole trip goes in from the button on the page, as on Android.
        let whole = app.buttons["Add the trip to your calendar"].firstMatch
        for _ in 0..<10 where !(whole.exists && whole.isHittable) { app.swipeUp() }
        whole.tap()
        seen("Add 3 events to your calendar?")
        shot("trip-calendar-all")
        tap("Not now")
        text("Tuesday \(Later.day(23))")
        shot("trip-back")
        // A booking that changes in its last day may speak up once more.
        let more = app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS %@", "one more when a booking changes on its last day")).firstMatch
        for _ in 0..<14 where !(more.exists && more.isHittable && more.frame.midY < app.frame.height * 0.8) { app.swipeUp(velocity: .slow) }
        XCTAssert(more.exists, "the switch says that a booking may speak up once more")
        shot("trip-switch")
    }

    func testATripCanBeReadInTheLargestText() throws {
        app.launchArguments += ["-UIPreferredContentSizeCategoryName", "UICTContentSizeCategoryAccessibilityXXXL"]
        try start()
        seenNext()
        shot("trip-next-largest")
        text("Friday \(Later.day(19))")
        shot("trip-day-largest")
        find("Edit flight NV 412").tap()
        find("Add to your calendar").tap()
        seen("Add this to your calendar?")
        shot("trip-calendar-largest")
        tap("Not now")
        seen("What is right?"); find("Cancel").tap()
        _ = find("Edit stay at Casa Azulina")
        shot("trip-hotel-largest")
    }
}
