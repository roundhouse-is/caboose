import Foundation
import Testing
@testable import Caboose

private final class EventCardBundle {}

/// The card that asks before `calendar_add`, with the cases of `event-card.json` that both phones run.
@MainActor struct EventCardTests {
    private let berlin: Calendar = { var c = Calendar(identifier: .gregorian); c.timeZone = TimeZone(identifier: "Europe/Berlin")!; return c }()
    private let shared: JSON
    private func at(_ s: String) -> Date { When.date(s, zone: berlin.timeZone)! }

    init() throws {
        let url = try #require(Bundle(for: EventCardBundle.self).url(forResource: "event-card", withExtension: "json"))
        shared = try #require(try JSON.parse(String(contentsOf: url, encoding: .utf8)))
    }
    private func card(_ events: JSON?, usual: Int? = nil) throws -> EventPlan {
        let there = (shared["there"]?.items ?? []).map { Occurrence(title: $0["title"]?.text ?? "", begin: at($0["start"]?.text ?? ""), end: at($0["end"]?.text ?? "")) }
        let list = try #require(events), call = try #require(Arguments(json: .obj(("events", list))))
        let p = try EventPlan(call, now: at(shared["now"]?.text ?? ""), calendar: berlin) { a, b in there.filter { $0.begin < b && $0.end > a } }
        p.usual = UsualReminder(timed: usual)
        return p
    }
    private func of(_ events: String) throws -> EventPlan { try card(JSON.parse(events)) }
    private func does(_ p: EventPlan, _ c: JSON) -> EventChanged { do { return p.change(try EventChange(c)) } catch { return .refused(error.told("")) } }
    /// The events of a call, field by field.
    private func written(_ a: Arguments) -> [[String: String]] {
        (a.json["events"]?.items ?? [a.json]).map { e in Dictionary((e.fields ?? []).filter { $0.key != "calendar" }.map { ($0.key, $0.value.word ?? "") }, uniquingKeysWith: { a, _ in a }) }
    }

    @Test func theSharedCases() async throws {
        for c in try #require(shared["cases"]?.items) {
            let say = c["say"]?.text ?? "", p = try card(c["events"], usual: c["usual"]?.count)
            await p.look()
            for x in c["changes"]?.items ?? [] {
                let events = p.events, revision = p.revision
                let got = does(p, .object((x.fields ?? []).filter { !["said", "no"].contains($0.key) }))
                if let no = x["no"]?.text { #expect(got == .refused(no) && p.events == events && p.revision == revision, "\(say): \(got)") } else {
                    guard case .taken(let said) = got else { Issue.record("\(say): \(got)"); continue }
                    if let want = x["said"]?.text { #expect(said == want, "\(say)") }
                }
                await p.lookAgain()
            }
            if let w = c["spoken"]?.text { #expect(p.spoken == w, "\(say)") }
            if let w = c["told"]?.text { #expect(p.told == w, "\(say)") }
            if let w = c["reminder"]?.text { #expect(p.reminder(p.events[0]) == w, "\(say)") }
            let call = p.add()
            guard let want = c["want"]?.items else { #expect(call == nil, "\(say)"); continue }
            let a = try #require(call, "\(say)")
            #expect(written(a) == want.map { e in Dictionary((e.fields ?? []).map { ($0.key, $0.value.word ?? "") }, uniquingKeysWith: { a, _ in a }) }, "\(say)")
            // What is written is what the card showed.
            let again = try EventPlan(a, now: at("2027-03-01T09:00"), calendar: berlin)
            #expect(again.open == 0 && again.events.map(\.span) == p.kept.map(\.span) && again.events.map(\.title) == p.kept.map(\.title) && again.events.map(\.notes) == p.kept.map(\.notes), "\(say)")
        }
    }
    /// The question where only two lines have room: with the day and the start when there is one new event, and as it is else.
    @Test func theBriefQuestionNamesTheDay() throws {
        let one = #"{"title":"Viewing","start":"2027-03-02T14:30"}"#
        let p = try of("[\(one)]"), day = p.name("2027-03-02")
        #expect(day.contains("2") && p.brief == "Add \(day), 14:30?")
        #expect(try of(#"[{"title":"Fair","start":"2027-03-06"}]"#).brief == "Add \(p.name("2027-03-06")), all day?")
        #expect(try of(#"[{"title":"Fair","start":"2027-03-06","end":"2027-03-08"}]"#).brief == "Add \(p.name("2027-03-06")) to \(p.name("2027-03-08"))?")
        let two = try of("[\(one),{\"title\":\"Fair\",\"start\":\"2027-03-06\"}]")
        #expect(two.brief == "Add 2 events to your calendar?")
        two.change(EventChange(event: two.events[1].id, out: true)); #expect(two.brief == "Add \(day), 14:30?")
        let waits = try of(#"[{"title":"Viewing","start":"2027-03-02T14:30","weekday":"Saturday"}]"#)
        #expect(waits.open == 1 && waits.brief == "Add this to your calendar?")
    }
    @Test func aYesCountsOnceAndOnlyForWhatWasHeard() throws {
        let p = try of(#"[{"title":"Dentist","start":"2027-03-05T10:00","end":"2027-03-05T11:00"}]"#), heard = p.revision
        p.change(EventChange(by: 60))
        #expect(p.add(revision: heard) == nil && !p.closed, "the card changed after the question")
        let call = try #require(p.add(revision: p.revision))
        #expect(p.change(EventChange(by: 60)) == .refused("This card is answered already.") && p.add()?.json == call.json)
        let no = try of(#"[{"title":"Dentist","start":"2027-03-05T10:00"}]"#)
        no.close(); #expect(no.add() == nil, "no yes after a no")
    }
    /// The other name of an event that is there would add it twice, and its people would not be told of.
    @Test func anEventThatIsThereIsNotEditedHere() async throws {
        let there = Occurrence(title: "Choir", begin: at("2027-03-04T18:00"), end: at("2027-03-04T19:00"), event: .init(id: "e1", facts: EventFacts()))
        let p = try EventPlan(#require(Arguments(#"{"title":"Choir","start":"2027-03-04T18:00","location":"Hall"}"#)), now: at("2027-03-01T09:00"), calendar: berlin) { _, _ in [there] }
        await p.look()
        #expect(p.events[0].fixed && p.askedAloud == "Shall I change it?")
        guard case .refused = p.change(EventChange(by: 15)) else { Issue.record("it was changed"); return }
        #expect(p.add() != nil)
    }
    /// What a CalDAV server states as the default of a calendar, and that our own alarm reads back as the same.
    @Test func theAlarmOfTheCalendar() throws {
        for c in try #require(shared["alarms"]?.items) { let a = c["alarm"]?.text ?? ""; #expect(IcalWrite.minutes(alarm: a) == c["minutes"]?.count, "\(a)") }
        func ics(_ m: Int?) -> String { IcalWrite.event(uid: "u", title: "Choir", begin: at("2027-03-04T18:00"), end: at("2027-03-04T19:00"), allDay: false, place: "", notes: "", zone: berlin.timeZone, remind: m) }
        for m in [15, 0, 1_440, -540] { #expect(IcalWrite.minutes(alarm: ics(m)) == m) }
        #expect(!ics(nil).contains("VALARM"))
        #expect(IcalWrite.usual(alarm: "BEGIN:VALARM\r\nACTION:NONE\r\nTRIGGER:-PT15M\r\nEND:VALARM") == EventPlan.none && IcalWrite.usual(alarm: "") == nil, "a calendar that says it gives none")
    }
    @Test func remindersInWords() {
        #expect([0, 15, 60, 120, 90, 1_440, 10_080].map { EventWords.before($0, allDay: false) } == ["At the start", "15 min before", "1 hour before", "2 hours before", "90 min before", "1 day before", "1 week before"])
        #expect([-540, 360, 900, 2_340].map { EventWords.before($0, allDay: true) } == ["On the day at 09:00", "The evening before", "The day before at 09:00", "2 days before at 09:00"])
    }
    /// What the person asked for in words stands on the card, and a reminder that cannot be read is told.
    @Test func whatWasAskedInTheChatIsOnTheCard() async throws {
        let c = ToolContext(draw: { _, _ in "" }, alarm: { _ in }, search: { _ in "" })
        let s = try await EventPlan.settle(#require(Arguments(#"{"events":[{"title":"Dentist","start":"2127-03-05T10:00","notes":"Upper left","reminder":"1 hour before","hide_title":true}]}"#)), c)
        let p = try #require(s.plan), e = p.events[0]
        #expect(p.reminder(e) == "1 hour before" && e.title == "Appointment" && e.notes.isEmpty && s.question.contains("Reminder: 1 hour before") && !s.question.contains("Dentist"))
        #expect(p.hides.contains("is private, as the user asked") && p.more(e) == ". Reminder: 1 hour before", "auto mode has no card, so the result says it")
        #expect(throws: ToolFault.self) { try of(#"[{"title":"Choir","start":"2127-03-05T10:00","reminder":"soon"}]"#) }
    }
    /// The title from before counts while the field is empty, and a look that is under way says nothing of clashes.
    @Test func onlyALookThatFailedIsTold() async throws {
        let p = try of(#"[{"title":"Dentist","start":"2027-03-05T10:00"}]"#)
        #expect(!p.looked && !p.blinded); await p.look(); p.change(EventChange(by: 15)); #expect(!p.looked && !p.blinded)
        let blind = try EventPlan(#require(Arguments(#"{"title":"Dentist","start":"2027-03-05T10:00"}"#)), calendar: berlin) { _, _ in nil }
        await blind.look(); #expect(blind.blinded)
    }
}
