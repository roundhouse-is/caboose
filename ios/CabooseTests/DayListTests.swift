import Foundation
import Testing
@testable import Caboose

/// The one list by day against the cases that the Android app reads too. All data is invented.
struct DayListTests {
    private let home = UUID()
    private func board(_ rows: [JSON], _ now: Date, _ zone: TimeZone) throws -> ActionBoard {
        ActionRules.build(try rows.map { o in
            let t = (o["time"]?.text ?? "").split(separator: ":").compactMap { Int($0) }
            return ActionInput(id: o["id"]?.text ?? "", kind: try #require(ActionKind(rawValue: o["kind"]?.text ?? "")), title: o["title"]?.text ?? "", fromKind: "Folder", fromName: "Bike service", at: 0,
                               dueDay: o["due"]?.text.flatMap { Day($0) }, dueMinute: t.count == 2 ? t[0] * 60 + t[1] : nil,
                               target: o["pickup"] == nil ? .none : .pickup(id: o["id"]?.text ?? "", last: o["pickup"]?.text == "last", unsure: o["pickup"]?.text == "unsure"),
                               health: o["health"]?.text ?? "")
        }, today: Day(now, zone))
    }
    private func at(_ s: String, _ zone: TimeZone) throws -> Date { try #require(When.date(s.contains("T") ? s : s + "T12:00", zone: zone)) }
    private func one(_ o: JSON, _ zone: TimeZone) throws -> Ahead.One {
        let start = o["start"]?.text ?? "", d = try at(start, zone)
        var c = MomentCard.Card(day: Day(d, zone), title: o["title"]?.text ?? "")
        if start.contains("T") { c.time = String(start.suffix(5)) }
        c.booking = o["booking"]?.text ?? ""; c.place = o["place"]?.text ?? ""; c.entryId = o["entry"]?.count ?? 0; c.legType = o["type"]?.text ?? ""; c.role = o["role"]?.text ?? "start"
        c.at = d; c.past = try at(o["past"]?.text ?? "", zone); c.closed = o["closed"]?.flag ?? false; c.cancelled = o["cancelled"]?.flag ?? false; c.asks = o["asks"]?.flag ?? false
        return Ahead.One(card: c, hidden: o["hidden"]?.flag ?? false, covered: o["covered"]?.flag ?? false, folder: home)
    }
    private func name(_ i: DayList.Item) -> String { i.id.replacing("\(home.uuidString):", with: "") }
    private func order(_ b: DayList.Board) -> [String] { b.sections.flatMap { s in s.items.map { "\(s.part.rawValue):\(name($0))" } } }
    private func words(_ j: JSON?) -> [String] { (j?.items ?? []).compactMap(\.text) }

    @Test func everyCaseHasItsOrder() throws {
        let doc = try vectors("daylist"), zone = try #require(TimeZone(identifier: doc["zone"]?.text ?? "")), cases = try #require(doc["cases"]?.items)
        #expect(cases.count == 37)
        for c in cases {
            let id = c["id"]?.text ?? "", now = try at(c["now"]?.text ?? "", zone), want = try #require(c["want"])
            let plain = try board(c["rows"]?.items ?? [], now, zone)
            let b = DayList.build(plain, try (c["booked"]?.items ?? []).map { try one($0, zone) }, lost: try (c["lost"]?.items ?? []).map { try one($0, zone) }, now, zone)
            #expect(order(b) == words(want["order"]), "\(id)")
            #expect(b.card.map(name) ?? "" == want["hero"]?.text, "\(id): the card")
            let booked = try (c["booked"]?.items ?? []).map { try one($0, zone) }
            let midnight = Moment(Day(now, zone), 0).date(zone), parcels = (c["rows"]?.items ?? []).filter { $0["pickup"]?.text == "last" }.map { _ in TurnBadge.Next(words: "Pick up a parcel", from: midnight, until: midnight + 86_400) }
            #expect(TurnBadge.words(DayList.glances(DayList.glances(booked, now, zone), parcels: parcels, now), now) == want["glance"]?.text, "\(id): the home screen")
            if let near = want["near"] { #expect(DayList.near(b).map(name) == words(near), "\(id): on Chats") }
            #expect(b.count == want["count"]?.count && b.overdue == want["overdue"]?.count, "\(id): the count")
            let later = b.of(.later)
            #expect((later.isEmpty ? "" : DayList.later(later, now, zone)) == want["later"]?.text, "\(id): later")
            for f in want["then"]?.fields ?? [] { #expect(b.items.first { name($0) == f.key }?.then.map(\.card.entryId) == f.value.items?.compactMap(\.count), "\(id): then") }
            for f in want["titles"]?.fields ?? [] { #expect(b.items.first { name($0) == f.key }?.one.map(DayList.title) == f.value.text, "\(id): title") }
            for f in want["buttons"]?.fields ?? [] { #expect(b.items.first { name($0) == f.key }?.row?.button == f.value.text, "\(id): button") }
            // No step, button, menu or count is lost against the list as it was.
            func said(_ r: ActionRow) -> String { "\(r.id)|\(r.button)|\(r.menu)|\(r.group)" }
            #expect(Set(plain.rows.map(said)) == Set(b.items.compactMap(\.row).map(said)), "\(id): the steps")
            #expect(Set(b.items.map(\.id)).count == b.items.count, "\(id): each once")
            #expect(DayList.lines(b, zone).count == min(12, b.sections.filter { $0.part != .earlier }.flatMap(\.items).count), "\(id): spoken")
        }
    }

    @Test func aLockedFolderHasOneLineThatSaysNothing() throws {
        let doc = try vectors("daylist"), zone = try #require(TimeZone(identifier: doc["zone"]?.text ?? "")), cases = try #require(doc["shut"]?.items)
        #expect(cases.count == 4)
        for c in cases {
            let id = c["id"]?.text ?? "", now = try at(c["now"]?.text ?? "", zone)
            let b = DayList.build(try board(c["rows"]?.items ?? [], now, zone), [], lost: [], now, zone), shut = DayList.shut(b)
            #expect(order(shut) == words(c["want"]?["order"]), "\(id)")
            #expect(DayList.near(shut).map(name) == words(c["want"]?["near"]), "\(id): on Chats")
            #expect(shut.count == b.count && shut.overdue == b.overdue, "\(id): the count")
            let later = shut.of(.later)
            if !later.isEmpty { #expect(DayList.later(later, now, zone) == c["want"]?["later"]?.text, "\(id): later") }
        }
    }

    @Test func itHoldsStillWhileItIsLookedAt() throws {
        let doc = try vectors("daylist"), zone = try #require(TimeZone(identifier: doc["zone"]?.text ?? ""))
        for h in try #require(doc["hold"]?.items) {
            let id = h["id"]?.text ?? "", a = try at(h["first"]?.text ?? "", zone), z = try at(h["then"]?.text ?? "", zone), gone = (h["closed"]?.items ?? []).compactMap(\.count)
            let rows = h["rows"]?.items ?? [], changed = h["changed"]?.items ?? [], booked = try (h["booked"]?.items ?? []).map { try one($0, zone) }
            let was = DayList.build(try board(rows, a, zone), booked, lost: [], a, zone)
            let new = DayList.build(try board(rows.filter { r in !changed.contains { $0["id"] == r["id"] } } + changed + (h["late"]?.items ?? []), z, zone), booked.filter { !gone.contains($0.card.entryId) }, lost: [], z, zone), held = DayList.hold(was, new)
            #expect(order(held) == words(h["want"]?["order"]), "\(id)")
            #expect(held.card.map(name) ?? "" == h["want"]?["hero"]?.text, "\(id): the card")
            #expect(order(DayList.hold(nil, new)) == words(h["again"]), "\(id): on coming back")
        }
    }

    /// The answer to "what is next" is for the person, so it names what the display hides.
    @Test func anAnswerNamesTheVisitThatTheDisplayHides() throws {
        let doc = try vectors("daylist"), zone = try #require(TimeZone(identifier: "Europe/Berlin")), now = try at("2027-03-17T10:47", zone)
        let c = try #require(doc["cases"]?.items?.first { $0["id"]?.text == "health-says-only-that" }), o = try one(try #require(c["booked"]?.items?.first), zone)
        #expect(DayList.lines(DayList.build(try board([], now, zone), [o], lost: [], now, zone), zone) == ["- Today: 15:00 Dr. Wendel, blood test"])
    }

    /// The widget goes on by itself: each booking from when it comes up until it is past or gives way, by its kind, its day and its time only.
    @Test func theHomeScreenGoesOnByItself() throws {
        let doc = try vectors("daylist"), zone = try #require(TimeZone(identifier: doc["zone"]?.text ?? ""))
        for g in try #require(doc["glances"]?.items) {
            let all = DayList.glances(try (g["booked"]?.items ?? []).map { try one($0, zone) }, try at(g["now"]?.text ?? "", zone), zone)
            let want = try (g["want"]?.items ?? []).map { l in let t = words(l); return TurnBadge.Next(words: t[2], from: try at(t[0], zone), until: try at(t[1], zone)) }
            // When it is time to go is only for a parcel beside it.
            #expect(all.map { var n = $0; n.go = nil; return n } == want, "\(g["id"]?.text ?? "")")
            let store = try #require(UserDefaults(suiteName: "day-\(home)")); defer { store.removePersistentDomain(forName: "day-\(home)") }
            TurnBadge.write(next: all, to: store)
            #expect(TurnBadge.next(from: store) == all)
        }
    }
}
