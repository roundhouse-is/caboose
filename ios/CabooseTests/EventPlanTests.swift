import Foundation
import Testing
@testable import Caboose

/// Several events with one OK: what the card says, and the rules that check what the model read.
@MainActor struct EventPlanTests {
    private static func calendar(_ zone: String) -> Calendar { var c = Calendar(identifier: .gregorian); c.timeZone = TimeZone(identifier: zone)!; return c }
    private let berlin = calendar("Europe/Berlin")
    private func at(_ s: String, _ c: Calendar? = nil) -> Date { When.date(s, zone: (c ?? berlin).timeZone)! }
    /// Monday 14 December 2026, 10:00.
    private func plan(_ events: String..., there: EventPlan.Look? = { _, _ in [] }, in c: Calendar? = nil) throws -> EventPlan {
        try EventPlan(#require(Arguments("{\"events\":[\(events.joined(separator: ","))]}")), now: at("2026-12-14T10:00"), calendar: c ?? berlin, there: there)
    }
    private func looked(_ events: String..., there: @escaping EventPlan.Look) async throws -> EventPlan {
        let p = try EventPlan(#require(Arguments("{\"events\":[\(events.joined(separator: ","))]}")), now: at("2026-12-14T10:00"), calendar: berlin, there: there)
        await p.look()
        return p
    }
    private func one(_ start: String, _ more: String = "") -> String { #"{"title":"Trip","start":"\#(start)"\#(more)}"# }
    private func fault(_ f: () throws -> Void) -> String { do { try f(); return "" } catch { return error.told("") } }

    @Test func everyEventIsOnTheCardInTheOrderOfTheDays() throws {
        let p = try plan(#"{"title":"School play","start":"2027-01-21T18:00","end":"2027-01-21T19:30","location":"Main hall","notes":"Bring a cushion"}"#, #"{"title":"Swimming","start":"2026-12-17","weekday":"Thursday"}"#)
        #expect(p.events.map(\.title) == ["Swimming", "School play"] && p.open == 0 && p.title == "Add 2 events to your calendar?")
        for w in ["School play", "Main hall", "Bring a cushion", "Thu", "2027", "all day"] { #expect(p.summary.contains(w), "\(w)") }
        #expect(!p.when(p.events[0]).contains("2026"), "only another year is named")
    }
    @Test func oneEventAndAListThatCameAsWordsWorkToo() throws {
        #expect(try EventPlan(#require(Arguments(#"{"title":"Dentist","start":"2027-01-12T09:00"}"#))).events.map(\.title) == ["Dentist"])
        #expect(try EventPlan(#require(Arguments(#"{"events":"[{\"title\":\"A\",\"start\":\"2027-01-12\"},{\"title\":\"A\",\"start\":\"2027-01-12\"}]"}"#))).events.count == 1, "the same one twice is one")
        #expect(fault { _ = try plan() } == "There was no event to add.")
        #expect(fault { _ = try plan(one("2027-01-12"), one("soon")) }.contains("\"soon\" of \"Trip\""))
        #expect(fault { _ = try EventPlan(Arguments("{\"events\":[\((0...40).map { one("2027-01-12T09:\(10 + $0)") }.joined(separator: ","))]}")!) }.hasPrefix("40 events at most"))
    }

    // MARK: The weekday

    @Test(arguments: [("Thursday", 5), ("Donnerstag,", 5), ("Do.", 5), ("jeudi", 5), ("Mi\u{e9}rcoles", 4), ("thurs", 5), ("am Samstag", 7), ("\u{6728}\u{66dc}\u{65e5}", 5)])
    func weekdaysAreReadInManyLanguages(_ word: String, _ day: Int) { #expect(Weekday.named(word).contains(day) && Weekday.named(word).count < 4) }
    @Test func otherWordsAreNoWeekday() { for w in ["", "weekly", "14", "x"] { #expect(Weekday.named(w).isEmpty, "\(w)") } }

    @Test func aWeekdayThatDoesNotFitIsAsked() throws {
        let p = try plan(one("2026-12-18T15:00", #","end":"2026-12-18T16:00","weekday":"Thursday""#), one("2026-12-19", #","weekday":"Sat""#))
        #expect(p.open == 1 && p.events[0].days == ["2026-12-18", "2026-12-17"])
        #expect(p.notes(p.events[0]).first == "The source says Thursday, but the date is a Friday. Which day is it?")
        p.pick(0, "2026-12-30"); #expect(p.open == 1, "only one of its days")
        p.pick(0, "2026-12-17")
        #expect(p.open == 0 && p.events[0].span.start == at("2026-12-17T15:00") && p.events[0].span.end == at("2026-12-17T16:00") && p.notes(p.events[0]).isEmpty)
        let sent = p.settled(try #require(Arguments("{}"))), again = try EventPlan(sent, now: at("2026-12-14T10:00"), calendar: berlin)
        #expect(again.open == 0 && again.events.map(\.span) == p.events.map(\.span), "what is written is what was on the card")
        p.pick(0, "2026-12-18"); #expect(p.events[0].span.start == at("2026-12-18T15:00"))
    }
    /// The usual mistake after a page that names no year.
    @Test func theSameDateInAnotherYearIsOffered() throws {
        let p = try plan(one("2026-01-14T19:00", #","weekday":"Thursday""#))
        #expect(p.events[0].days == ["2026-01-14", "2027-01-14"] && p.name("2027-01-14").contains("2027"))
        #expect(try plan(one("2026-02-03")).notes(try plan(one("2026-02-03")).events[0]) == ["This is over."])
    }
    @Test func anOpenDayIsAskedInAutoModeToo() async throws {
        let c = ToolContext(draw: { _, _ in "" }, alarm: { _ in }, search: { _ in "" })
        let s = try await EventPlan.settle(#require(Arguments(#"{"title":"Trip","start":"2026-12-18","weekday":"Thursday"}"#)), c)
        #expect(s.plan?.open == 1)
    }

    // MARK: Times

    @Test func timesStayRightWhenTheClockChanges() throws {
        let p = try plan(one("2027-03-28T01:30", #","end":"2027-03-28T03:30""#), one("2027-03-28"), one("2027-10-31T09:00"))
        let night = try #require(p.events.first { !$0.span.allDay }), day = try #require(p.events.first { $0.span.allDay })
        #expect(night.span.end.timeIntervalSince(night.span.start) == 3_600 && day.span.range(berlin).upperBound == at("2027-03-29"))
        #expect(berlin.component(.hour, from: p.events[2].span.start) == 9)
        // A day that is moved over the change keeps its time on the clock.
        let q = try plan(one("2027-03-28T09:00", #","weekday":"Saturday""#))
        q.pick(0, "2027-03-27"); #expect(q.events[0].span.start == at("2027-03-27T09:00"))
    }
    /// The weekday of the source is that of the place, also when it is another day here.
    @Test func aTimeElsewhereIsShownHereAndThere() throws {
        let p = try plan(one("2026-12-19T23:30-05:00", #","weekday":"Saturday""#)), e = p.events[0]
        #expect(p.open == 0 && e.span.start == at("2026-12-20T05:30") && p.when(e).contains("Sun") && p.notes(e).first?.contains("Where it is: Sat") == true && p.notes(e).first?.hasSuffix("23:30") == true)
        #expect(try plan(one("2026-12-19T23:30+01:00")).notes(try plan(one("2026-12-19T23:30+01:00")).events[0]).isEmpty)
    }
    @Test func aWholeDayIsTheSameDayEverywhere() throws {
        for z in ["Pacific/Kiritimati", "Pacific/Pago_Pago", "America/Sao_Paulo"] {
            let c = Self.calendar(z), p = try plan(one("2026-12-19", #","end":"2026-12-20","weekday":"Saturday""#), in: c)
            #expect(p.open == 0 && p.events[0].span.range(c) == at("2026-12-19", c)..<at("2026-12-21", c))
        }
    }

    // MARK: Clashes

    @Test func clashesAreNamedAndWhatIsInNobodysWayIsNot() async throws {
        func there(_ t: String, _ b: String, _ e: String, allDay: Bool = false, free: Bool = false, answer: Occurrence.Answer? = nil) -> Occurrence { Occurrence(title: t, begin: at(b), end: at(e), allDay: allDay, free: free, answer: answer) }
        let all = [there("Dentist", "2026-12-17T15:30", "2026-12-17T16:30"), there("Before", "2026-12-17T14:00", "2026-12-17T15:00"), there("Holiday", "2026-12-17", "2026-12-18", allDay: true, free: true),
                   there("No", "2026-12-17T15:00", "2026-12-17T16:00", answer: .declined), there("Away", "2026-12-17", "2026-12-19", allDay: true)]
        let p = try await looked(one("2026-12-17T15:00"), one("2026-12-17"), there: { _, _ in all })
        let day = try #require(p.events.first { $0.span.allDay }), timed = try #require(p.events.first { !$0.span.allDay })
        #expect(timed.clashes?.count == 2 && timed.clashes?.contains { $0.hasPrefix("Dentist, ") } == true && day.clashes == ["Away, all day"])
        let trip = there("trip", "2026-12-17T15:00", "2026-12-17T16:00")
        #expect(try await looked(one("2026-12-17T15:00"), there: { _, _ in [trip] }).summary.contains("already in your calendar"))
        #expect(try await looked(one("2026-12-17"), there: { _, _ in nil }).summary.hasSuffix(EventPlan.blind), "it does not claim that there is room")
    }
    /// The look before the card leaves the main thread, and a calendar that does not answer holds the card for one bound, not one per event.
    @Test func aCalendarThatStallsLeavesTheCardBlindInTime() async throws {
        let held = DispatchSemaphore(value: 0), asked = Count(), start = ContinuousClock.now
        defer { for _ in 0..<3 { held.signal() } }
        let p = try await done("the look", within: .seconds(20)) {
            try await self.looked(self.one("2026-12-17T15:00"), self.one("2026-12-18T15:00"), self.one("2026-12-19T15:00")) { _, _ in
                asked.add()
                return try? await CalendarRead.bounded(within: .milliseconds(300)) { () -> [Occurrence]? in held.wait(); return [] }
            }
        }
        #expect(!p.looked && p.summary.hasSuffix(EventPlan.blind) && asked.n == 1 && ContinuousClock.now - start < .seconds(3))
    }

    // MARK: Taking back

    @Test func theNextTurnReadsThatItWasTakenBack() {
        let t = KeptTurn(rounds: [KeptRound("", [KeptCall(id: "c1", name: "calendar_add", arguments: "{}", result: "Added")])])
        #expect(t.answering("c1", "Gone")?.rounds[0].calls[0].result == "Gone" && t.answering("c2", "Gone") == nil)
    }
}
