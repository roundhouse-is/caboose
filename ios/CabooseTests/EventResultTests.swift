import EventKit
import Foundation
import Testing
@testable import Caboose

private final class EventResultBundle {}

/// What the calendar acts of a chat come to, by the cases that both apps read.
@MainActor struct EventResultTests {
    private let zone = TimeZone(identifier: "Europe/Berlin")!, all: JSON
    private var now: Date { ms("2026-12-28T12:00") }
    init() throws {
        let url = try #require(Bundle(for: EventResultBundle.self).url(forResource: "event-result", withExtension: "json"))
        all = try #require(JSON.parse(String(contentsOf: url, encoding: .utf8)))
    }
    private func ms(_ s: String) -> Date { When.date(s, zone: zone)! }
    private func seen(_ o: JSON?) -> EventSeen {
        EventSeen(title: o?["title"]?.text ?? "Cello lesson", begin: ms(o?["start"]?.text ?? "2027-01-07T16:15"), end: ms(o?["end"]?.text ?? "2027-01-07T17:00"), allDay: o?["allDay"]?.flag == true, place: o?["place"]?.text ?? "", remind: o?["remind"]?.count)
    }
    private func items(_ c: JSON) -> [EventResults.Item] {
        (c["rows"]?.items ?? []).map { r in
            let id = "\(r["id"]?.count ?? 0)"
            guard let made = r["made"]?.items else { return r["user"]?.flag == true ? .asked : r["kind"] != nil ? .stopped : .answered(id) }
            return .act(EventRow(id: id, made: made.map { o in
                let s = seen(o["seen"])
                return EventBack(how: o["how"]?.text.flatMap(EventBack.How.init) ?? .added, id: "\(o["id"]?.count ?? 0)", title: s.title, begin: s.begin, seen: s, from: o["from"].map { seen($0) }, instead: o["instead"]?.text)
            }, words: r["content"]?.text ?? "Words", on: made.first?["on"]?.count.map { "\($0)" }))
        }
    }
    private func rows(_ c: JSON) -> [EventRow] { items(c).compactMap { if case .act(let r) = $0 { r } else { nil } } }

    /// The same words as on Android, for one, two and three events on each side.
    @Test func theWordsOfAnUndoInPartAreThoseOfBothPhones() throws {
        for c in try #require(all["undoInPart"]?.items) {
            func l(_ k: String) -> [String] { (c[k]?.items ?? []).map { $0.text ?? "" } }
            #expect(EventChain.part(back: l("back"), stands: l("stands"), unreached: c["unreached"]?.flag == true) == c["want"]?.text, "\(c["name"]?.text ?? "")")
        }
    }

    @Test func oneCardForEachAnswer() throws {
        for c in try #require(all["groups"]?.items) {
            let got = EventResults.of(items(c)).map { g in "\(g.at ?? "-") \(g.rows.map(\.id)) \(g.step.map(\.id)) \(g.events.map(\.id)) \(g.whole)" }
            let want = (c["want"]?.items ?? []).map { w in
                func l(_ k: String) -> [String] { (w[k]?.items ?? []).map { $0.text ?? "\($0.count ?? 0)" } }
                return "\(w["at"]?.count.map { "\($0)" } ?? "-") \(l("rows")) \(l("step")) \(l("events")) \(w["whole"]?.flag == true)"
            }
            #expect(got == want, "\(c["name"]?.text ?? "")")
        }
    }

    /// A later answer made it the time that the source has: the card before it no longer says that the source has another one, and offers no tap for it.
    @Test func anOlderCardKeepsNoNoteOfATimeThatALaterAnswerSet() {
        var one = EventBack(how: .added, id: "1", title: "Cello lesson", begin: ms("2027-01-07T16:15"), seen: seen(nil))
        one.says = "The mail says 16:15."; one.better = [975]
        let e = EventGroup([EventRow(id: "older", made: [one], words: "Added", at: .now)], at: "a").events[0]
        var later = one; later.says = nil; later.better = nil
        #expect(e.says(later: one) == "The mail says 16:15." && e.says(later: nil) == "The mail says 16:15.")
        #expect(e.says(later: later) == nil)
    }

    @Test func theWordsOfAChange() throws {
        for c in try #require(all["changes"]?.items) {
            let a = seen(c["from"]), b = seen(c["to"])
            #expect(c["was"]?.text == EventResults.was(a, b, now, zone) && c["saved"]?.text == EventResults.saved(a, b, now, zone) && c["wanted"]?.text == EventResults.wanted(a, b, now, zone), "\(c.encoded)")
        }
        for c in try #require(all["did"]?.items) { #expect(c["words"]?.text == EventResults.did(try #require(EventResults.of(items(c)).first), auto: c["auto"]?.flag == true, now, zone)) }
    }

    @Test func whatIsTheSameStandsOnceOverALongList() throws {
        for c in try #require(all["alike"]?.items) {
            let l = (c["days"]?.items ?? []).compactMap(\.text).map { EventSeen(title: "Cello lesson", begin: ms("\($0)T16:15"), end: ms("\($0)T17:00")) }
            #expect(c["words"]?.text == EventResults.alike(l, now, zone))
        }
    }

    @Test func theNextMessageCarriesATapAlong() throws {
        for c in try #require(all["tail"]?.items) {
            // The name of the event is made from its number and its time, so the cases have none.
            func named(_ t: String) -> String {
                let at = ["16:30", "16:15"].first { t.contains("\($0) to") } ?? "16:15"
                return t.replacingOccurrences(of: "{id: ID}", with: "{id: \(EventId.of("phone:7", "Cello lesson", ms("2027-01-07T\(at)")))}")
            }
            let told = (c["told"]?.items ?? []).compactMap(\.text).map(named)
            #expect(named(c["says"]?.text ?? "") == EventResults.tail(rows(c), told: told, now, zone), "\(c["name"]?.text ?? "")")
        }
    }
}

/// The card of an event after it was written: what a tap saves, what one Undo takes back, and what it says when the world changed. In an
/// account, and on the phone where the simulator may write there.
extension CalendarChangeTests {
    @MainActor private final class Rig {
        static let fixedNow = When.date("2026-12-28T12:00")!
        let app: AppModel, chat: ChatModel, account: Bool, store = EKEventStore(), mark = String(UUID().uuidString.prefix(6))
        init(_ account: Bool) throws {
            self.account = account
            DavWeb.clear()
            app = AppModel(store: try .temporary(), defaults: UserDefaults(suiteName: UUID().uuidString)!, secrets: Secrets(saved: false), calendarClient: CalDavClient(protocols: [DavWeb.self]))
            chat = ChatModel(app)
            chat.events.clock = { Self.fixedNow }
            guard account else { return }
            let id = try app.mail.keep(Mailbox("me@example.test", Provider(name: "Other", imap: "imap.post.example", smtp: "smtp.post.example")), "app-pass")
            app.mail.change(id) { $0.caldavCalendars = [RemoteCalendar(id: "work", name: "Work", href: "https://imap.post.example/home/work/", account: "me@example.test")]; $0.calendarState = "found" }
        }
        var lesson: String { "Lesson \(mark)" }
        private var from: Date { When.date("2027-01-01T00:00")! }
        func events() async throws -> [Occurrence] {
            let to = from + 40 * 86_400
            if !account { store.reset(); return store.events(matching: store.predicateForEvents(withStart: from, end: to, calendars: nil)).filter { $0.title.contains(mark) || $0.notes?.contains(mark) == true }.map { CalendarRead().occurrence($0) } }
            return await (app.calendars.there(off: [])(from, to) ?? []).filter { !$0.event.entry.isEmpty }
        }
        func calendar() async throws -> [String] { try await events().map { "\($0.title) \(Moment($0.begin).iso) \($0.place)" }.sorted() }
        /// What the model did, as the loop keeps it.
        func act(_ tool: String, _ call: String) async throws -> Step {
            var s = Step(id: UUID().uuidString, tool: tool, arguments: call, state: .done, result: "Added to the calendar.", decision: .auto)
            var c = ToolContext(draw: { _, _ in "" }, alarm: { _ in }, search: { _ in "" }, calendars: account ? app.calendars : nil)
            c.events = { s.events = $0 }; c.adds = { s.adds = $0 }; c.here = { s.here = $0 }; c.setUndo = { s.undo = $0 }
            _ = try await #require(Tools.all.first { $0.name == tool }).run(try #require(Arguments(call)), c)
            return s
        }
        func lessons(_ at: String...) async throws -> Step {
            try await act(EventPlan.name, "{\"events\":[" + at.enumerated().map { i, t in "{\"title\":\"\(lesson)\(at.count > 1 ? " \(i + 1)" : "")\",\"start\":\"\(t)\",\"location\":\"Lindenweg 4\"}" }.joined(separator: ",") + "]\(to)}")
        }
        /// An iPhone calendar that takes events comes before that of an account, so the account is named.
        var to: String { account ? ",\"calendar\":\"Work\"" : "" }
        func answer(_ steps: [Step]) { chat.kept(asked: "The lesson", said: "Done.", steps: steps) }
        func group() async throws -> EventGroup { let g = try #require(chat.results.last); await chat.events.look(g); return g }
        func now(_ g: EventGroup) -> EventCardDesk.Now { chat.events.now[g.id] ?? .init() }
        func there(_ g: EventGroup) throws -> EventLook.There { try #require(now(g).looked[g.events[0].id]?.there) }
        func tap(_ c: EventChange) async throws { let g = try await group(); await chat.events.save(g, [g.events[0].id], c) }
        func foot(_ g: EventGroup) -> String { EventResults.did(g, auto: true, Self.fixedNow, .current) }
        func clear() async { if !account { store.reset(); for e in store.events(matching: store.predicateForEvents(withStart: from, end: from + 40 * 86_400, calendars: nil)) where e.title.contains(mark) || e.notes?.contains(mark) == true { try? store.remove(e, span: .thisEvent) } } }
    }
    nonisolated private static var both: [Bool] { CalendarRead.allowed ? [true, false] : [true] }

    @Test(arguments: both) func eachTapIsSavedAndEachUndoTakesBackOne(_ account: Bool) async throws {
        let r = try Rig(account)
        r.answer([try await r.lessons("2027-01-07T16:15")])
        let added = try await r.calendar()
        #expect(added == ["\(r.lesson) 2027-01-07T16:15 Lindenweg 4"])
        #expect(r.foot(try await r.group()) == "Added, auto mode")
        try await r.tap(EventChange(start: 990))
        var g = try await r.group()
        #expect(r.foot(g) == "Saved. It was 16:15" && r.now(g).fault == nil, "\(r.now(g).fault?.said ?? "")")
        #expect(try await r.calendar() == ["\(r.lesson) 2027-01-07T16:30 Lindenweg 4"])
        #expect(try r.there(g).event.begin == When.date("2027-01-07T16:30"))
        try await r.tap(EventChange(title: "Cello \(r.mark)")); try await r.tap(EventChange(place: "Studio 2")); try await r.tap(EventChange(day: "2027-01-14"))
        #expect(r.foot(try await r.group()) == "Saved. It was Thu 7 Jan 2027")
        #expect(try await r.calendar() == ["Cello \(r.mark) 2027-01-14T16:30 Studio 2"])
        // The model reads how it stands now, with the name that a call takes.
        let tail = EventResults.tail(EventResults.rows(r.chat.entries), told: [], Rig.fixedNow, .current), event = try #require(try await r.events().first)
        #expect(tail.contains("\"\(r.lesson)\" is now called \"Cello \(r.mark)\", Thu 14 Jan 2027, 16:30 to ") && tail.contains("at Studio 2") && tail.contains("{id: \(EventId.of(event))}"), "\(tail)")
        for _ in 0..<4 { #expect(await r.chat.events.back(try await r.group())) }
        g = try await r.group()
        #expect(try await r.calendar() == added)
        #expect(r.foot(g) == "Added, auto mode" && r.chat.entries.allSatisfy(\.taps.isEmpty))
        #expect(await r.chat.events.back(g))
        #expect(try await r.calendar().isEmpty && r.chat.results.allSatisfy(\.events.isEmpty))
        #expect(r.chat.entries.last?.steps.map(\.result) == [EventPlan.out])
        await r.clear()
    }

    @Test(arguments: both) func oneUndoTakesBackTheWholeAnswer(_ account: Bool) async throws {
        let r = try Rig(account)
        var steps = [try await r.lessons("2027-01-07T15:30", "2027-01-07T16:15", "2027-01-07T17:00")]
        func id(_ n: Int) async throws -> String { EventId.of(try #require(try await r.events().first { $0.title.hasSuffix(" \(n)") })) }
        steps.append(try await r.act(CalendarChange.name, "{\"changes\":[{\"id\":\"\(id(1))\",\"remove\":true},{\"id\":\"\(id(3))\",\"remove\":true}]}"))
        steps.append(try await r.act(CalendarChange.name, "{\"changes\":[{\"id\":\"\(id(2))\",\"end\":\"17:00\"}]}"))
        r.answer(steps)
        let g = try await r.group()
        #expect(g.events.map(\.last.title) == ["\(r.lesson) 2"] && g.step.count == 3)
        #expect(await r.chat.events.back(g))
        #expect(try await r.calendar().isEmpty)
        await r.clear()
    }

    /// Red while the first of three events was out, the calendar of the account went away for the second, and the card said only that
    /// something was changed since, as if none was out.
    @Test func anUndoThatGoesThroughInPartSaysWhichAreOutAndWhichStand() async throws {
        let r = try Rig(true)
        r.answer([try await r.lessons("2027-01-07T15:30", "2027-01-07T16:15", "2027-01-07T17:00")])
        let g = try await r.group()
        web.good = web.writes.count + 1
        #expect(!(await r.chat.events.back(g)))
        let said = try #require(r.now(g).fault?.said)
        #expect(said.hasPrefix("Taken back: \(r.lesson) 1. Not taken back: \(r.lesson) 2 and \(r.lesson) 3. The calendar of your mail account cannot be reached."), "\(said)")
        #expect(try await r.calendar().count == 2 && r.chat.events.parts[g.id] == said)
        // The first event went with the Undo and is not on the card any more: the sentence hangs on one that is, where it is shown.
        let left = try await r.group()
        #expect(left.events.count == 2 && left.events.contains { $0.id == r.now(g).fault?.key }, "\(r.now(g).fault?.key ?? "")")
        // The second try goes on with the two that stand, and then says nothing of a part.
        web.good = .max
        let rest = try await r.group()
        #expect(await r.chat.events.back(rest) && r.chat.events.parts[rest.id] == nil)
        #expect(try await r.calendar().isEmpty)
        await r.clear()
    }

    /// Red while the calendar was out of reach from the start, or at a second Undo, and the card said that it was changed since, though
    /// nothing was changed.
    @Test func anUndoThatCannotReachTheCalendarSaysThatNothingWasTakenBack() async throws {
        let r = try Rig(true)
        r.answer([try await r.lessons("2027-01-07T15:30", "2027-01-07T16:15")])
        let g = try await r.group()
        web.good = web.writes.count
        for _ in 0..<2 {
            #expect(!(await r.chat.events.back(g)))
            let said = try #require(r.now(g).fault?.said)
            #expect(said == "Nothing was taken back. The calendar of your mail account cannot be reached. Try Undo again when you are online.", "\(said)")
            #expect(try await r.calendar().count == 2)
        }
        // The step is as it was, so Undo is still there and goes through when the calendar can be reached.
        web.good = .max
        let again = try await r.group()
        #expect(again.events.count == 2 && r.chat.events.parts[again.id] != nil)
        #expect(await r.chat.events.back(again) && r.chat.events.parts[again.id] == nil)
        #expect(try await r.calendar().isEmpty)
        await r.clear()
    }

    /// Red while an Undo of a change through an account, with the calendar out of reach, said that it was changed since, though nobody did.
    @Test func anUndoOfAChangeThatCannotReachTheCalendarSaysSo() async throws {
        let r = try Rig(true)
        r.answer([try await r.lessons("2027-01-07T16:15")])
        _ = try await r.group()
        try await r.tap(EventChange(start: 990))
        let g = try await r.group()
        web.good = web.writes.count
        #expect(!(await r.chat.events.back(g)))
        let said = try #require(r.now(g).fault?.said)
        #expect(said == "Nothing was taken back. The calendar of your mail account cannot be reached. Try Undo again when you are online.", "\(said)")
        #expect(try await r.calendar() == ["\(r.lesson) 2027-01-07T16:30 Lindenweg 4"])
        web.good = .max
        #expect(await r.chat.events.back(try await r.group()))
        #expect(try await r.calendar() == ["\(r.lesson) 2027-01-07T16:15 Lindenweg 4"])
        await r.clear()
    }

    /// An event that somebody changed after the tap stays, and the card says that it was changed since, not that the calendar cannot be reached.
    @Test func anUndoOfAChangeThatSomebodyChangedSinceSaysSo() async throws {
        let r = try Rig(true)
        r.answer([try await r.lessons("2027-01-07T16:15")])
        _ = try await r.group()
        try await r.tap(EventChange(start: 990))
        let g = try await r.group(), (path, text) = try #require(web.events.first)
        web.set(path, text.replacingOccurrences(of: "Lindenweg 4", with: "Studio 2"))
        #expect(!(await r.chat.events.back(g)))
        #expect(r.now(g).fault?.said == EventCardDesk.stays && r.chat.events.parts[g.id] == nil)
        #expect(try await r.calendar() == ["\(r.lesson) 2027-01-07T16:30 Studio 2"])
        await r.clear()
    }

    @Test(arguments: both) func theReminderChangesAndComesBack(_ account: Bool) async throws {
        let r = try Rig(account)
        r.answer([try await r.lessons("2027-01-07T16:15")])
        func remind() async throws -> Int? { try r.there(try await r.group()).remind }
        #expect(try await remind() == EventPlan.none)
        try await r.tap(EventChange(reminder: 60))
        #expect(try await remind() == 60)
        #expect(r.foot(try await r.group()) == "Saved. It had no reminder")
        if account { #expect(web.events.values.contains { $0.contains("TRIGGER:-PT60M") }) }
        try await r.tap(EventChange(reminder: 15))
        #expect(try await remind() == 15)
        try await r.tap(EventChange(reminder: EventPlan.evening))
        #expect(try await remind() == 22 * 60 + 15)
        for want in [15, 60, EventPlan.none] { await r.chat.events.back(try await r.group()); #expect(try await remind() == want) }
        await r.clear()
    }

    @Test(arguments: both) func privateAndBack(_ account: Bool) async throws {
        let r = try Rig(account)
        r.answer([try await r.act(EventPlan.name, "{\"events\":[{\"title\":\"\(r.lesson)\",\"start\":\"2027-01-07T16:15\",\"notes\":\"Bring the new score\"}]\(r.to)}")])
        try await r.tap(EventChange(hidden: true))
        var e = try r.there(try await r.group()).event
        #expect(e.title == EventWords.appointment && e.notes.isEmpty)
        try await r.tap(EventChange(hidden: false))
        e = try r.there(try await r.group()).event
        #expect(e.title == r.lesson && e.notes == "Bring the new score")
        await r.clear()
    }

    @Test func whatIsNotSavedIsSaidAndTriedAgain() async throws {
        let r = try Rig(true)
        r.answer([try await r.lessons("2027-01-07T16:15")])
        _ = try await r.group()
        web.good = web.writes.count
        try await r.tap(EventChange(start: 990))
        let g = try #require(r.chat.results.last), f = try #require(r.now(g).fault)
        #expect(f.said.hasPrefix("16:30 is not saved. ") && f.again != nil && g.rows.count == 1, "\(f.said)")
        #expect(try await r.calendar() == ["\(r.lesson) 2027-01-07T16:15 Lindenweg 4"])
        web.good = .max
        try await r.tap(EventChange(start: 990))
        #expect(try await r.calendar() == ["\(r.lesson) 2027-01-07T16:30 Lindenweg 4"] && r.now(g).fault == nil)
    }

    @Test(arguments: both) func whatSomebodyChangedOrDeletedSinceIsShownAsItIs(_ account: Bool) async throws {
        let r = try Rig(account)
        r.answer([try await r.lessons("2027-01-07T16:15")])
        let g = try await r.group(), ref = g.events[0].last
        // The card on the screen still has the old time, so a tap says so and saves nothing.
        if account { let (p, i) = try #require(web.events.first); web.set(p, i.replacingOccurrences(of: "T171500", with: "T180000").replacingOccurrences(of: "T161500", with: "T170000")) } else {
            r.store.reset(); let e = try #require(r.store.event(withIdentifier: ref.id)); e.startDate += 2_700; e.endDate += 2_700; try r.store.save(e, span: .thisEvent)
        }
        await r.chat.events.save(g, [g.events[0].id], EventChange(by: 15))
        #expect(r.now(g).fault?.said == "It was changed in your calendar just now, so nothing is saved." && r.chat.results.last?.rows.count == 1)
        #expect(EventResultWords.changed(ref, try r.there(g), .now) == "Changed in your calendar since. It was 16:15.")
        if account { for p in web.events.keys { web.take(p) } } else { r.store.reset(); try r.store.remove(try #require(r.store.event(withIdentifier: ref.id)), span: .thisEvent) }
        let out = try await r.group()
        #expect(r.now(out).looked.values.first == .gone && EventResultWords.top(out, r.now(out), .now).0 == "Not in your calendar any more")
        await r.chat.events.putAgain(out, out.events[0])
        #expect(try await r.calendar() == ["\(r.lesson) 2027-01-07T16:15 Lindenweg 4"], "\(r.now(out).fault?.said ?? "")")
        let back = try await r.group()
        #expect(back.rows.count == 2 && back.events.count == 1 && r.foot(back) == "Added again" && EventResultWords.top(back, r.now(back), .now).0 == "In your calendar")
        #expect(await r.chat.events.back(back))
        #expect(try await r.calendar().isEmpty)
        await r.clear()
    }

    @Test func anEventWithOtherPeopleWaitsForTheYes() async throws {
        let r = try Rig(true), stamp = Date.ISO8601FormatStyle(timeZone: .gmt).year().month().day().dateSeparator(.omitted).time(includingFractionalSeconds: false).timeSeparator(.omitted)
        web.set("/home/work/choir.ics", ["BEGIN:VCALENDAR", "VERSION:2.0", "BEGIN:VEVENT", "UID:choir", "DTSTAMP:20260101T000000Z", "DTSTART:\(stamp.format(When.date("2027-01-08T19:00")!))Z", "DTEND:\(stamp.format(When.date("2027-01-08T20:00")!))Z", "SUMMARY:Choir", "ORGANIZER:mailto:me@example.test",
            "ATTENDEE;CN=Mara Quist:mailto:mara@example.test", "ATTENDEE;CN=Jonas Feld:mailto:jonas@example.test", "END:VEVENT", "END:VCALENDAR", ""].joined(separator: "\r\n"))
        r.answer([try await r.act(CalendarChange.name, "{\"changes\":[{\"id\":\"\(EventId.of(try #require(try await r.events().first)))\",\"location\":\"New hall\"}]}")])
        let was = try await r.calendar()
        try await r.tap(EventChange(start: 1_170))
        var g = try await r.group(), h = try #require(r.now(g).held)
        #expect(try await r.calendar() == was)
        #expect(EventResultWords.top(g, r.now(g), .now).0 == "Not saved yet" && h.was.event.event.people == ["Mara Quist", "Jonas Feld"], "\(h.was.event.event.people)")
        #expect(EventResultWords.until(EventResults.was(h.was.seen, EventSeen(h.now, remind: h.remind), .now, .current), 2) == "It is at 19:00 until you save. Your calendar may then write to both.")
        // Several changes, one mail.
        await r.chat.events.save(g, [g.events[0].id], EventChange(by: 15))
        h = try #require(r.now(g).held)
        #expect(h.now.begin == When.date("2027-01-08T19:45"))
        r.chat.events.leave(g)
        #expect(r.now(g).held == nil)
        try await r.tap(EventChange(start: 1_200))
        g = try await r.group()
        await r.chat.events.sendNow(g)
        #expect(try await r.calendar() == ["Choir 2027-01-08T20:00 New hall"])
    }

    @Test(arguments: both) func takenOutByATapAndPutBack(_ account: Bool) async throws {
        let r = try Rig(account)
        r.answer([try await r.lessons("2027-01-07T16:15")])
        let was = try await r.calendar()
        var g = try await r.group()
        await r.chat.events.save(g, [g.events[0].id], nil)
        g = try await r.group()
        #expect(try await r.calendar().isEmpty)
        #expect(r.foot(g) == "Taken out" && EventResultWords.top(g, r.now(g), .now).0 == "Taken out of your calendar")
        #expect(EventResults.tail(EventResults.rows(r.chat.entries), told: []).contains("is out of the calendar."))
        #expect(await r.chat.events.back(g))
        #expect(try await r.calendar() == was)
        #expect(r.foot(try await r.group()) == "Added, auto mode")
        await r.clear()
    }

    /// Red while one chat-wide Undo queue blocked another calendar's card and delayed its working state.
    @Test func anUndoOnAnotherCalendarDoesNotWaitForAHungOne() async throws {
        let r = try Rig(true), id = try #require(r.app.mail.all.first?.id)
        r.app.mail.change(id) {
            $0.caldavCalendars = [
                RemoteCalendar(id: "work", name: "Work", href: "https://imap.post.example/home/work/", account: "me@example.test"),
                RemoteCalendar(id: "home", name: "Home", href: "https://imap.post.example/home/home/", account: "me@example.test"),
            ]
        }
        r.answer([try await r.act(EventPlan.name, "{\"events\":[{\"title\":\"\(r.lesson) work\",\"start\":\"2027-01-07T16:15\"}],\"calendar\":\"Work\"}")])
        r.answer([try await r.act(EventPlan.name, "{\"events\":[{\"title\":\"\(r.lesson) home\",\"start\":\"2027-01-08T16:15\"}],\"calendar\":\"Home\"}")])
        let gWork = r.chat.results[0], gHome = r.chat.results[1]
        await r.chat.events.look(gWork); await r.chat.events.look(gHome)
        let started = DispatchSemaphore(value: 0), release = DispatchSemaphore(value: 0)
        web.gateFor = { req in
            guard req.url?.path(percentEncoded: true).contains("/home/work/") == true else { return nil }
            started.signal()
            return release
        }
        defer { release.signal(); web.gateFor = { _ in nil } }
        let workTask = Task { await r.chat.events.back(gWork) }
        let entered = await withCheckedContinuation { (continuation: CheckedContinuation<Bool, Never>) in
            DispatchQueue.global().async {
                continuation.resume(returning: started.wait(timeout: .now() + 5) == .success)
            }
        }
        #expect(entered)
        #expect(r.now(gWork).saving && r.now(gWork).undoing)
        #expect(await r.chat.events.back(gHome))
        #expect(r.now(gWork).saving && r.now(gWork).undoing)
        release.signal()
        #expect(await workTask.value)
        #expect(!r.now(gWork).saving && !r.now(gWork).undoing)
        #expect(try await r.calendar().isEmpty)
        await r.clear()
    }
}
