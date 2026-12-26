import Foundation
import Testing
@testable import Caboose

/// What the evening notice asks, what the card compares and what an answer changes, from ahead-ask.json, which the Android app reads too.
@MainActor struct AheadAskTests {
    private let doc: JSON, zone: TimeZone, day: Day
    init() throws { doc = try vectors("ahead-ask"); zone = try #require(TimeZone(identifier: doc["zone"]?.text ?? "")); day = try #require(Day(doc["day"]?.text ?? "")) }
    private func s(_ j: JSON?, _ k: String) -> String { j?[k]?.text ?? "" }
    private func all(_ j: JSON, _ k: String) -> [String]? { j[k]?.items?.compactMap(\.text) }

    private func folder(_ c: JSON, _ store: Store) throws -> Folder {
        let f = Folder(name: "March", at: .distantPast); f.state = .kept; f.kindName = Folder.tripKind; f.said = Folder.none
        store.context.insert(f); store.number(f)
        f.mails = try (c["mails"]?.items ?? []).map { o in
            var m = FolderMail(); m.id = o["id"]?.count ?? 0; m.box = 1; m.uid = m.id; m.sender = "post@trip.example"; m.name = s(o, "name"); m.subject = s(o, "subject"); m.read = true
            m.at = try #require(ISO8601DateFormatter().date(from: s(o, "at"))); m.text = s(o, "text"); m.place = .inside
            if o["paper"]?.flag == true { m.paper = .mail }
            return m
        }
        f.entries = (c["entries"]?.items ?? []).map { o in var e = vectorEntry(o); e.fix = o["fix"]?.text.flatMap(FolderEntry.Fix.init); e.at = f.mails.first { $0.id == e.mail }?.at ?? e.at; return e }
        return f
    }
    private func evening(_ f: Folder, _ c: JSON) -> Ahead.Say? {
        let looked = Dictionary(uniqueKeysWithValues: (c["looked"]?.fields ?? []).map { (Int($0.key) ?? 0, $0.value.count ?? 0) })
        return Ahead.eveningOf(Ahead.of(FolderState(f.mails, f.entries, zone: zone), zone, hidden: c["hidden"]?.flag == true, looked: looked), day, zone)
    }
    private func words(_ s: Ahead.Say?) -> String { s.map { "\($0.title)\n\($0.text)" } ?? "" }

    @Test func itAsksOnceAndTheAnswerStands() async throws {
        let cases = doc["cases"]?.items ?? []
        #expect(cases.count == 13)
        for c in cases {
            let id = s(c, "id"), store = try Store.temporary(), f = try folder(c, store), say = evening(f, c), ask = say?.ask
            #expect(words(say) == s(c, "evening"), "\(id)")
            #expect(ask?.picks.map(\.label) ?? [] == all(c, "picks") ?? [], "\(id) picks")
            #expect((ask?.typed == true) == (c["typed"]?.flag == true), "\(id) typed")
            if let w = ask?.words, !w.isEmpty { #expect(say.map { ($0.locked + $0.lockedText).contains(w) } == false, "\(id): the locked iPhone shows no question") }
            let state = FolderState(f.mails, f.entries, zone: zone), note = say?.of.lazy.compactMap { BookingCompare.card($0.card, state) }.first
            #expect(note?.lines == all(c, "compare"), "\(id) compare")
            #expect(note?.choices.map(\.label) == all(c, "choices"), "\(id) choices")
            guard !s(c, "answer").isEmpty else { continue }
            let o = try #require(say?.asked, "\(id)"), a = try #require(ask), pick = a.typed ? AheadAsk.typed(a, o.card, try #require(AheadAsk.time(s(c, "answer")))) : try #require(a.picks.first { $0.label == s(c, "answer") })
            let w = FolderWork(store: store, mail: MailDesk(boxes: { [] }, works: { _ in false }, found: FoundAddresses(), open: { _ in fatalError("no mailbox") }), model: { FolderModel(room: 8_000) { _, _ in "{}" } }, now: { .distantPast }, zone: zone, language: "English")
            let old = await w.choose(f, a.entry.id, pick)
            #expect(words(evening(f, c)) == s(c, "then"), "\(id) then")
            await w.undo(f, entries: old)
            #expect(!old.isEmpty && words(evening(f, c)) == s(c, "evening"), "\(id) undo")
        }
    }

    @Test func aTypedTimeIsReadByCode() {
        for r in (doc["times"]?.items ?? []).map({ ($0.items ?? []).compactMap(\.text) }) { #expect(AheadAsk.time(r[0]) ?? "" == r[1], "\(r[0])") }
    }
}

/// The folder is looked through once for what a booking of the next two days lacks, and nobody is asked what a mail answers.
@MainActor final class AheadLookTests {
    private let store: Store, f: Folder, zone = TimeZone(identifier: "Europe/Berlin")!, day = Day("2026-03-17")!
    private var now: Date, asked = 0, answer: () throws -> String = { "{\"found\":[]}" }
    private lazy var work = FolderWork(store: store, mail: MailDesk(boxes: { [] }, works: { _ in false }, found: FoundAddresses(), open: { _ in fatalError("no mailbox") }),
                                       model: { [unowned self] in FolderModel(room: 8_000) { _, _ in try await self.said() } }, now: { [unowned self] in self.now }, zone: zone, language: "English")
    private func said() throws -> String { asked += 1; return try answer() }
    init() throws {
        store = try Store.temporary(); f = Folder(name: "March", at: .distantPast); now = When.date("2026-03-16T09:00", zone: zone)!
        f.state = .kept; f.kindName = Folder.tripKind; f.said = Folder.none
        store.context.insert(f); store.number(f)
        f.mails = [mail("Your table for two on 17 March 2026 is booked.\nWe expect you at 19:00.\n2 Mill Lane, telephone +49 30 5550 1234.")]
        f.entries = [FolderEntry(id: f.numbered(), kind: .plan, words: "Table for two", value: "2026-03-17", quote: "Your table for two on 17 March 2026 is booked.", mail: f.mails[0].id, at: f.mails[0].at,
                                 plan: Leg(type: Leg.table, name: "Gasthof Lind", booking: "GL-4471").text)]
    }
    private func mail(_ text: String) -> FolderMail {
        var m = FolderMail(); m.id = f.numbered(); m.box = 1; m.uid = m.id; m.sender = "post@trip.example"; m.name = "Gasthof Lind"; m.subject = "Your table"; m.read = true
        m.at = Date(timeIntervalSince1970: 1_770_000_000 + Double(m.id)); m.text = text; m.place = .inside
        return m
    }
    private func evening() throws -> Ahead.Say { try #require(Ahead.eveningOf(Ahead.of(FolderState(f.mails, f.entries, zone: zone), zone, looked: f.told.looked), day, zone)) }
    private func gives(_ l: [(field: String, value: String, quote: String)]) {
        answer = { "{\"found\":[" + l.map { "{\"mail\":\"1\",\"field\":\"\($0.field)\",\"value\":\"\($0.value)\",\"quote\":\"\($0.quote)\"}" }.joined(separator: ",") + "]}" }
    }
    private let line = "2 Mill Lane, telephone +49 30 5550 1234."

    @Test func aMailThatHasTheTimeIsReadAndNobodyIsAsked() async throws {
        gives([("time", "19:00", "We expect you at 19:00."), ("address", "2 Mill Lane", line), ("phone", "+49 30 5550 1234", line)])
        #expect(try evening().ask == nil, "not looked through yet")
        await work.lookAhead(f.id)
        let e = try evening()
        #expect(e.title == "Tomorrow 19:00: Table at Gasthof Lind" && e.ask == nil && e.of[0].card.phone == "+49 30 5550 1234" && e.of[0].card.address == "2 Mill Lane")
        await work.lookAhead(f.id)
        #expect(asked == 1, "nothing is missing any more")
    }

    @Test func nothingFoundAsksThePersonAndOnlyANewMailIsReadAgain() async throws {
        await work.lookAhead(f.id); await work.lookAhead(f.id)
        #expect(try asked == 1 && evening().ask?.words == AheadAsk.when)
        let new = mail("Table GL-4471 on 17 March 2026: please come at 20:30.")
        f.mails.append(new)
        #expect(try evening().ask == nil, "a new mail may say it")
        answer = { "{\"found\":[{\"mail\":\"2\",\"field\":\"time\",\"value\":\"20:30\",\"quote\":\"Table GL-4471 on 17 March 2026: please come at 20:30.\"}]}" }
        await work.lookAhead(f.id)
        #expect(try asked == 2 && evening().title == "Tomorrow 20:30: Table at Gasthof Lind")
        #expect(FolderState(f.mails, f.entries, zone: zone).planEntries.first { $0.value.contains("20:30") }?.mail == new.id, "the time stands with its mail")
    }

    @Test func whatDoesNotStandInTheMailIsNotKept() async throws {
        gives([("time", "18:00", "We expect you at 19:00."), ("time", "20:00", "We expect you at 20:00."), ("phone", "+49 30 1111 1111", line)])
        await work.lookAhead(f.id)
        #expect(try f.entries.map(\.value) == ["2026-03-17"] && evening().of[0].card.phone.isEmpty && evening().ask?.words == AheadAsk.when)
    }

    @Test func aServerThatIsAwayAsksNothingAndIsTriedAgain() async throws {
        answer = { throw URLError(.networkConnectionLost) }
        await work.lookAhead(f.id)
        #expect(try evening().ask == nil && f.told.looked.isEmpty)
        gives([("time", "19:00", "We expect you at 19:00.")])
        await work.lookAhead(f.id)
        #expect(try evening().title == "Tomorrow 19:00: Table at Gasthof Lind")
    }

    @Test func theCheckInOfARoomIsKept() async throws {
        f.entries[0].words = "Room"; f.entries[0].plan = Leg(type: Leg.stay, name: "Haus Brandt").text
        f.mails[0].text = "Haus Brandt\nYour room from 17 March 2026 to 19 March 2026.\nCheck-in from 15:00, check-out until 11:00."
        gives([("time", "15:00", "Check-in from 15:00, check-out until 11:00.")])
        await work.lookAhead(f.id)
        #expect(try evening().title == "Tomorrow from 15:00: check in")
    }

    /// Both apps read ahead-look.json.
    @Test func thePersonsOwnNumberAndOpeningHoursAreNotKept() throws {
        let all = try vectors("ahead-look")["cases"]?.items ?? []
        #expect(all.count == 32)
        for c in all {
            func s(_ k: String) -> String { c[k]?.text ?? "" }
            #expect(AheadLook.fits(s("field"), s("value"), s("quote"), s("text")) == (c["kept"]?.flag == true), "\(s("field")) \(s("value")) in: \(s("text"))")
        }
    }

    @Test func whatIsMoreThanTwoDaysAwayWaits() async { now -= 3 * 86_400; await work.lookAhead(f.id); #expect(asked == 0) }
}
