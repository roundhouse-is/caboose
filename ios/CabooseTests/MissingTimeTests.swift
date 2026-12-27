import Foundation
import Testing
@testable import Caboose

/// A booking without its time, from missing-time.json, which the Android app reads too.
@MainActor struct MissingTimeTests {
    private let doc: JSON, zone: TimeZone
    init() throws { doc = try vectors("missing-time"); zone = try #require(TimeZone(identifier: s(doc, "zone"))) }

    @Test func whatIsMissingAndWhatIsAsked() throws {
        for c in doc["cases"]?.items ?? [] {
            let id = s(c, "id"), l = try #require(c["leg"].flatMap { Leg(text: $0.encoded) }), ask = MissingTime.of(l, s(c, "start"), s(c, "words"))
            #expect(ask?.says ?? "" == s(c, "says"), "\(id) says"); #expect(ask?.spoken ?? "" == s(c, "add"), "\(id) add")
            #expect(ask?.question ?? "" == s(c, "question"), "\(id) question"); #expect(ask?.whose ?? "" == s(c, "whose"), "\(id) whose")
            #expect(MissingTime.edit(l, s(c, "words")) == s(c, "edit"), "\(id) edit")
            if ask != nil { #expect(MissingTime.saved(l.type, 9 * 60 + 50) == s(c, "saved"), "\(id) saved") }
        }
    }

    @Test func theWrittenTimeCountsEverywhere() async throws {
        for c in doc["written"]?.items ?? [] {
            let id = s(c, "id"), now = try #require(When.date(s(c, "now"), zone: zone)), at = now.addingTimeInterval(-9 * 86_400), m = try #require(c["mail"]), leg = try #require(m["leg"]), minutes = try #require(FolderTrip.clock(s(c, "time")))
            let store = try Store.temporary(), f = Folder(name: "Lisbon", at: at)
            f.state = .kept; f.kindName = Folder.tripKind; f.said = Folder.none
            store.context.insert(f); store.number(f)
            func add(_ o: JSON, _ leg: JSON, _ at: Date) -> Int {
                var x = FolderMail(); x.id = f.numbered(); x.box = 1; x.uid = x.id; x.sender = "tickets@nordvind.example"; x.subject = "Your booking"; x.at = at; x.text = s(o, "text"); x.place = .inside; x.read = true; x.readAt = at
                f.mails.append(x)
                f.entries.append(FolderEntry(id: f.numbered(), kind: .plan, value: s(o, "value"), quote: s(o, "quote"), mail: x.id, at: at, plan: leg.encoded))
                return x.id
            }
            let mid = add(m, leg, at)
            let w = FolderWork(store: store, mail: MailDesk(boxes: { [] }, works: { _ in false }, found: FoundAddresses(), open: { _ in fatalError("no mailbox") }), model: { FolderModel(room: 8_000) { _, _ in "{}" } }, now: { now }, zone: zone, language: "English")
            func state() -> FolderState { FolderState(f.mails, f.entries, zone: zone) }
            func trip() throws -> FolderTrip { try #require(FolderTrip.of(state(), zone, least: 1)) }
            func card() throws -> MomentCard.Card { try #require(MomentCard.of(try trip(), AgreementTerms.of(f.entries, mails: f.mails, zone: zone), now: now, today: Day(now, zone))) }
            let before = try #require(c["before"]), after = try #require(c["after"]), first = try card()
            #expect(first.clock == s(before, "clock"), "\(id) before"); #expect(first.ask?.says == s(before, "says"), "\(id) says")
            if before["due"] != nil { #expect(Leave.due(first, zone) == nil, "\(id) leaves by a time that nobody knows") }
            let old = await w.writeTime(f, first.entryId, minutes)

            func holds(_ step: String) throws {
                let e = try #require(f.entries.first { $0.mail == mid && $0.kind == .plan }), stop = try #require(try trip().stops.first), l = stop.leg
                #expect(MissingTime.wrote(e), "\(id) \(step): not the word of the person"); #expect(stop.time == minutes, "\(id) \(step)"); #expect(MissingTime.of(stop) == nil, "\(id) \(step)"); #expect(stop.before.isEmpty, "\(id) \(step): nothing was changed"); #expect(try card().zone == "Munich time", "\(id) \(step)")
                #expect(l.people.map(\.seat) == [s(after, "seat")], "\(id) \(step) seat"); #expect(l.boards == s(after, "boards"), "\(id) \(step) boards"); #expect(l.closes == s(after, "closes"), "\(id) \(step) closes"); #expect(l.end == s(after, "end"), "\(id) \(step) end")
                let ahead = try #require(Ahead.of(state(), zone).first { $0.card.role == "departure" }).card
                #expect(ahead.clock == s(after, "clock"), "\(id) \(step) notice")
                if after["due"] != nil { #expect(Leave.due(ahead, zone).map { Moment($0, zone).iso } == s(after, "due"), "\(id) \(step) leave by") }
            }
            try holds("written")
            let t = try trip(); #expect(t.from(t.stops[0]).hasPrefix("From "), "\(id)")
            await w.undo(f, entries: old)
            let again = try card()
            #expect(again.clock == s(before, "clock"), "\(id) undo"); #expect(again.ask?.says == s(before, "says"), "\(id) undo")
            await w.writeTime(f, first.entryId, minutes)
            let later = try #require(c["later"]); _ = add(later, .object((leg.fields ?? []).filter { !["boards", "closes", "end"].contains($0.key) }), now.addingTimeInterval(3_600))
            f.settle(zone)
            try holds("another mail"); #expect(state().asks.map(\.value) == [s(later, "value")], "\(id): nobody is asked")
        }
    }

    /// A folder with the first flight of `written`, whose mail names no time, and what adds another mail about it.
    private func flight(_ now: Date) throws -> (f: Folder, w: FolderWork, add: (String, [String: JSON], Date) -> Void) {
        let m = try #require(doc["written"]?.items?.first?["mail"]), base = try #require(m["leg"]?.fields), zone = zone
        let store = try Store.temporary(), f = Folder(name: "Lisbon", at: now)
        f.state = .kept; f.kindName = Folder.tripKind; f.said = Folder.none
        store.context.insert(f); store.number(f)
        func add(_ value: String, _ more: [String: JSON], _ at: Date) {
            var x = FolderMail(); x.id = f.numbered(); x.box = 1; x.uid = x.id; x.sender = "tickets@nordvind.example"; x.subject = "Your booking"; x.at = at; x.text = s(m, "text"); x.place = .inside; x.read = true; x.readAt = at;
            f.mails.append(x)
            f.entries.append(FolderEntry(id: f.numbered(), kind: .plan, value: value, quote: s(m, "quote"), mail: x.id, at: at, plan: leg(base, more).encoded))
            f.settle(zone)
        }
        add(s(m, "value"), [:], now.addingTimeInterval(-9 * 86_400))
        return (f, FolderWork(store: store, mail: MailDesk(boxes: { [] }, works: { _ in false }, found: FoundAddresses(), open: { _ in fatalError("no mailbox") }), model: { FolderModel(room: 8_000) { _, _ in "{}" } }, now: { now }, zone: zone, language: "English"), add)
    }
    private func leg(_ base: [JSON.Field], _ more: [String: JSON]) -> JSON { .object(base.filter { more[$0.key] == nil } + more.map { .init($0.key, $0.value) }) }
    private var now: Date { get throws { try #require(When.date(s(doc["written"]?.items?.first, "now"), zone: zone)) } }

    /// Who filled in a time did not say that the flight goes.
    @Test func aCancellationNeedsNoAnswer() async throws {
        for c in doc["cancelled"]?.items ?? [] {
            let id = s(c, "id"), now = try now, (f, w, add) = try flight(now)
            #expect(await w.writeTime(f, try #require(f.entries.first).id, 9 * 60 + 50).count == 1, "\(id)")
            add(s(c, "value"), ["cancelled": .bool(true)], now.addingTimeInterval(3_600))
            let state = FolderState(f.mails, f.entries, zone: zone), stop = try #require(FolderTrip.of(state, zone, least: 1)?.stops.first)
            #expect(stop.leg.cancelled, "\(id) is not cancelled"); #expect(stop.start == s(c, "start"), "\(id)"); #expect(state.asks.isEmpty, "\(id)")
        }
    }

    @Test func whatHasToBeDecided() throws {
        let base = try #require(doc["written"]?.items?.first?["mail"]?["leg"]?.fields)
        for c in doc["differs"]?.items ?? [] {
            func e(_ v: String, _ off: Bool) -> FolderEntry { FolderEntry(id: 1, kind: .plan, value: v, quote: "", mail: 1, at: .now, plan: leg(base, ["cancelled": .bool(off)]).encoded) }
            #expect(MissingTime.differs(e(s(c, "theirs"), c["cancelled"] != nil), e(s(c, "mine"), false)) == s(c, "says"), "\(s(c, "id"))")
        }
    }
}

private func s(_ j: JSON?, _ k: String) -> String { j?[k]?.word ?? "" }
