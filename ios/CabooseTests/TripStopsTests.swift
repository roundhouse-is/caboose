import Foundation
import Testing
@testable import Caboose

/// The planned stops of a day, in stops.json, which the Android app reads too.
struct TripStopsTests {
    private func s(_ o: JSON, _ k: String) -> String { o[k]?.text ?? "" }
    private func rows(_ c: JSON, _ k: String) -> [FolderEntry] { (c[k]?.items ?? []).map { o in var e = vectorEntry(o); e.fix = o["fix"]?.text.flatMap { .init(rawValue: $0) }; return e } }
    private func oslo() throws -> TimeZone { try #require(TimeZone(identifier: "Europe/Oslo")) }

    @Test func eachDayHasItsOrderWaysAndRoutes() throws {
        let cases = try #require(try vectors("stops")["days"]?.items)
        #expect(cases.count == 27)
        for c in cases {
            let phone = try #require(TimeZone(identifier: s(c, "phone"))), now = try #require(When.date(s(c, "now"), zone: try oslo())), day = try #require(Day(s(c, "day"))), town = s(c, "town"), name = s(c, "name")
            let state = FolderState([], rows(c, "bookings") + rows(c, "stops"), zone: phone), trip = state.dayTrip
            var spots: [String: Spot] = [:]
            for f in c["spots"]?.fields ?? [] { let p = (f.value.items ?? []).compactMap(\.double); spots[f.key] = Spot(lat: p[0], lon: p[1]) }
            var zones: [String: String] = [:]
            for f in c["zones"]?.fields ?? [] { zones[f.key] = f.value.text }
            var ways: [String: Leave.Go] = [:]
            for f in c["ways"]?.fields ?? [] { ways[f.key] = Leave.Go(minutes: f.value["minutes"]?.count ?? 0, before: f.value["before"]?.count ?? 0) }
            let d = TripStops.day(day, trip?.days.first { $0.day == day }?.rows ?? [], TripStops.of(rows(c, "stops")), trip, Leave.Known(spots: spots, last: Leave.By(rawValue: s(c, "last")), zones: zones, ways: ways), town)
            var lines: [String] = []
            for i in d.items {
                if let w = i.way { lines.append("  " + w.words) }
                let time = i.stop.map { $0.about.map { "about \(FolderTrip.shown($0))" } } ?? i.row.flatMap { ($0.ends ? $0.stop.endTime : $0.stop.time).map(FolderTrip.shown) }
                lines.append([time, i.name, d.past(i, now, phone) ? "(past)" : nil].compactMap(\.self).joined(separator: " "))
            }
            #expect(lines == (c["lines"]?.items ?? []).compactMap(\.text), "\(name)")
            #expect(d.sunset().map(FolderTrip.shown) ?? "" == s(c, "sunset"), "\(name)")
            for x in d.items.compactMap(\.stop) { #expect([d.step(x.id, later: false), d.step(x.id, later: true)] == (c["steps"]?["\(x.id)"]?.items ?? []).compactMap(\.text), "\(name) \(x.name)") }
            let routes = d.routes(now, phone, most: c["most"]?.count ?? 0, town: town).map { r in "\(r.first) \(r.by.isEmpty ? "any" : r.by): " + ((r.from.isEmpty ? [] : ["from \(r.from)"]) + r.places).joined(separator: " > ") }
            #expect(routes == (c["routes"]?.items ?? []).compactMap(\.text), "\(name)")
        }
    }

    @Test func theSunSetsAsTheAlmanacSays() throws {
        let cases = try #require(try vectors("stops")["sunsets"]?.items)
        #expect(cases.count == 10)
        for c in cases {
            let at = TripStops.sunset(try #require(Day(s(c, "day"))), Spot(lat: c["lat"]?.double ?? 0, lon: c["lon"]?.double ?? 0), try #require(TimeZone(identifier: s(c, "zone"))))
            #expect(at.map(FolderTrip.shown) ?? "" == s(c, "at"), "\(s(c, "day")) \(s(c, "zone"))")
        }
    }

    private func stored() throws -> JSON { try #require(try vectors("stops")["stored"]) }
    private func texts(_ k: String) throws -> [String] { (try stored()[k]?.items ?? []).compactMap(\.text) }
    private func restored() throws -> Folder {
        let copy = try #require(try stored()["copy"])
        return try #require(try JSONDecoder().decode(FolderCopy.self, from: Data(copy.encoded.utf8)).all([:]).first)
    }
    private func desk() throws -> (Store, FolderWork, Folder) {
        let store = try Store.temporary(), f = try restored()
        store.context.insert(f); store.number(f)
        try store.context.save()
        let mail = MailDesk(boxes: { [] }, works: { _ in true }, found: FoundAddresses(), open: { _ in FolderTidyTests.NothingBox() })
        return (store, FolderWork(store: store, mail: mail, model: { FolderModel(room: 8_000) { _, _ in "{}" } }, now: { Date(timeIntervalSince1970: 1_790_000_100) }, zone: try oslo(), language: "English"), f)
    }

    /// What version 0.20.0 does with a planned stop in a backup: it knows the kind and reads nothing else of it, so a stop is an address among
    /// the numbers. It is no booking, has no moment and no notice. A stop kept as a booking with one more mark had all three there.
    @Test func anOlderVersionShowsAnAddressThatNeverRings() throws {
        let rows = try restored().entries, zone = try oslo()
        #expect(rows.count == 3)
        // What the app writes now has the form of the backup above, so what holds for those rows holds for each stop.
        func form(_ e: FolderEntry) -> [String?] { [e.kind.rawValue, e.label, e.words, e.value, e.quote, e.plan] }
        let kept = try #require(rows.first { $0.id == 10 }), now = TripStops.entry("Tarn Lighthouse", "9 Cliff Road, Tarn", try #require(Day("2027-04-13")), about: "11:10", at: .now)
        #expect(form(now) == form(kept))
        // It does not know the mark, so it stands here without it.
        let older = rows.map { e in var e = e; if e.kind != .plan { e.plan = nil }; return e }, s = FolderState([], older, zone: zone)
        #expect(s.numbers.map { "\($0.words): \($0.value)" }.sorted() == (try texts("numbers")).sorted())
        #expect(rows.filter { $0.kind == .number }.allSatisfy { NumberFor.of($0) == NumberFor() })
        #expect(Ahead.of(s, zone).map(\.card.title) == ["Table at Tangmoor"])
        #expect(s.dayTrip?.stops.count == 1)
        #expect(FolderState.settle(older, [], zone: zone).allSatisfy { $0.replaced == nil && $0.sure }, "a second address is no doubt when the person wrote it")
    }

    @Test func aBackupKeepsTheStopsAsBothPhonesWriteThem() throws {
        let f = try restored(), stops = TripStops.of(f.entries)
        #expect(stops.map(\.name) == ["Tarn Lighthouse", "Old mill"])
        #expect(stops.map(\.address) == ["9 Cliff Road, Tarn", ""])
        let again = try #require(try JSONDecoder().decode(FolderCopy.self, from: JSONEncoder().encode(FolderCopy.of([f], [:]).copy)).all([:]).first)
        #expect(again.entries.map(\.plan) == f.entries.map(\.plan) && TripStops.of(again.entries).map(\.mark) == stops.map(\.mark))
        let plans = try texts("plans")
        #expect(stops.map(\.entry.plan) == plans && stops.map(\.mark.text) == plans)
    }

    /// Only the days of the trip show a stop: no number, no timeline, no frame, no search, no notice, no booking and nothing for the model.
    @Test func nothingOfTheTripFollowsFromAPlannedStop() throws {
        let rows = try restored().entries, zone = try oslo(), a = FolderState([], rows, zone: zone), b = FolderState([], rows.filter { $0.kind == .plan }, zone: zone)
        #expect(a.given == b.given && a.numbers.isEmpty && a.timeline == b.timeline)
        let today = try #require(Day("2027-04-01")), f = a.frame(TripData(), line: "Olsund trip", today: today), g = b.frame(TripData(), line: "Olsund trip", today: today)
        #expect(f?.first == g?.first && f?.last == g?.last && f?.places == g?.places)
        #expect(Ahead.of(a, zone).map(\.key) == Ahead.of(b, zone).map(\.key))
        #expect(a.dayTrip?.stops.count == 1)
        #expect(FolderState([], rows.filter { $0.kind != .plan }, zone: zone).dayTrip == nil)
    }

    /// A mail with the same address stays a number of its own, and the stop stays on its day.
    @Test func aMailWithTheSameAddressTakesNothingFromTheStop() throws {
        let rows = try restored().entries, zone = try oslo()
        let said = FolderEntry(id: 20, kind: .number, label: "address", words: "Lighthouse office", value: "9 Cliff Road, Tarn", quote: "9 Cliff Road, Tarn", mail: 0, message: UUID(), at: Date(timeIntervalSince1970: 1_790_000_200))
        let l = FolderState.settle(rows + [said], [], zone: zone)
        #expect(FolderState([], l, zone: zone).numbers.map(\.id) == [20])
        #expect(TripStops.of(l).map(\.entry) == TripStops.of(rows).map(\.entry))
    }

    @Test func foldersPutTogetherAndMovedKeepTheStops() async throws {
        let (store, w, f) = try desk(), all = TripStops.of(f.entries).map(\.mark)
        let other = Folder(name: "Kornmark trip", at: .now), third = Folder(name: "Tarn trip", at: .now)
        for x in [other, third] { x.state = .kept; store.context.insert(x); store.number(x) }
        try store.context.save()
        #expect(await w.join(keep: other, other: f) != nil)
        #expect(TripStops.of(other.entries).map(\.mark) == all && all.count == 2)
        let one = try #require(TripStops.of(other.entries).first)
        #expect(w.move(from: other, entries: [one.id], to: third) != nil)
        #expect(TripStops.of(third.entries).map(\.mark) == Array(all.prefix(1)) && TripStops.of(other.entries).map(\.mark) == Array(all.dropFirst()))
    }

    @Test func aStepAndAnotherTimeCanBeUndone() async throws {
        let (store, w, f) = try desk(); w.settle(f)
        let before = f.entries, s = try #require(TripStops.of(before).first)
        var mark = s.mark; mark.about = "12:40"
        let old = w.plan(f, [s.id: mark])
        #expect(TripStops.of(f.entries).map(\.mark.about) == ["12:40", ""] && old.count == 1)
        await w.undo(f, entries: old)
        #expect(f.entries == before, "\(f.entries.filter { !before.contains($0) }) \(before.filter { !f.entries.contains($0) })")
        let out = await w.takeOut(f, s.id)
        #expect(TripStops.of(f.entries).map(\.name) == ["Old mill"])
        await w.undo(f, entries: out)
        #expect(f.entries == before, "\(f.entries.filter { !before.contains($0) }) \(before.filter { !f.entries.contains($0) })")
        #expect(w.plan(f, [4: mark]).isEmpty, "nothing else of the folder is changed by it")
        withExtendedLifetime(store) {}
    }

    /// A plan of a day goes on it, takes the place of an earlier one, and comes off again. What the person put there stays.
    @Test func aPlanGoesOnTheDayAndComesOffIt() async throws {
        let (store, w, f) = try desk(); w.settle(f)
        let before = f.entries, day = try #require(Day("2027-04-13"))
        func made(_ name: String, _ about: String) -> FolderEntry { var e = TripStops.entry(name, "", day, about: about, at: .now); e.plan = StopMark(on: day.iso, about: about, made: true, stay: 45).text; return e }
        func names() -> Set<String> { Set(TripStops.of(f.entries).map { "\($0.mark.about) \($0.name)".trimmingCharacters(in: .whitespaces) }) }
        let mill = try #require(TripStops.of(before).first { $0.name == "Old mill" }).id
        let one = w.usePlan(f, day, [made("Grenna Point", "09:30")], [mill: "12:20"])
        #expect(names() == ["09:30 Grenna Point", "11:10 Tarn Lighthouse", "12:20 Old mill"])
        let two = w.usePlan(f, day, [made("Glass Museum", "15:00")], [:])
        #expect(names() == ["15:00 Glass Museum", "11:10 Tarn Lighthouse", "12:20 Old mill"])
        // The card of the first plan has nothing to take back while the second one is on the day.
        var first = PlanCard(folder: 7, day: day.iso)
        first.state = .used; first.added = one.added; first.old = one.entries
        var second = first, gone = first, other = PlanCard(folder: 7, day: "2027-04-14")
        second.added = two.added; second.old = two.entries; gone.state = .newer; gone.added = []; gone.old = []; other.state = .used
        #expect(first.replaced(f.entries) && !second.replaced(f.entries))
        #expect(first.after(second) == gone && other.after(second) == nil && gone.after(second) == nil)
        let off = w.clearPlan(f, day)
        #expect(names() == ["11:10 Tarn Lighthouse", "12:20 Old mill"])
        await w.undo(f, entries: off)
        #expect(names() == ["15:00 Glass Museum", "11:10 Tarn Lighthouse", "12:20 Old mill"])
        w.undoWas(f, two)
        #expect(names() == ["09:30 Grenna Point", "11:10 Tarn Lighthouse", "12:20 Old mill"])
        w.undoWas(f, one)
        #expect(f.entries == before)
        withExtendedLifetime(store) {}
    }

    /// A chat about the folder and the lookup of a day know what is planned, and that it is not booked.
    @Test func aChatKnowsWhatIsPlanned() throws {
        let (store, _, f) = try desk(), told = try #require(try vectors("stops")["told"]), w = FolderWhole(f, zone: try oslo())
        #expect(FolderAsk.page(w, room: 8_000).components(separatedBy: "\n").filter { $0.contains("planned by the user") } == (told["page"]?.items ?? []).compactMap(\.text))
        #expect(DayLookup.entries([w], zone: try oslo()).filter { $0.kind == "planned" }.map { "\($0.words) | \($0.value) | \($0.shown)" } == (told["days"]?.items ?? []).compactMap(\.text))
        withExtendedLifetime(store) {}
    }

    /// The tap on **Make a plan** is a call that the app makes, so no model has to understand it.
    @Test func theCallOfTheTapHasTheDayAndTheWish() throws {
        let day = try #require(Day("2027-04-13")), c = FolderTool.planCall(day, FolderTool.planWords(day, " the coast: slowly "))
        let a = try #require(JSON.parse(c.arguments))
        #expect([a["action"]?.text, a["day"]?.text, a["words"]?.text] == ["plan", "2027-04-13", "the coast: slowly"] && c.name == "folder")
        #expect(JSON.parse(FolderTool.planCall(day, FolderTool.planWords(day, "")).arguments)?["words"]?.text == "")
        let slip = FolderSlip(UUID(), PlanCard(folder: 3, day: "2027-04-13", sum: "a\nb", call: "x"))
        #expect(FolderSlip(slip.text)?.plan == slip.plan)
    }

    @Test func aChangeKeepsWhatThePersonDidNotTouch() throws {
        let cases = try vectors("stops")["changes"]?.items ?? []
        #expect(cases.count == 7)
        for c in cases {
            var e = FolderEntry(id: 10, kind: .number, label: "address", words: s(c, "words"), value: s(c, "value"), quote: "", mail: 0, at: .now)
            e.plan = s(c, "plan")
            let stop = try #require(TripStops.of([e]).first), to = try #require(c["to"])
            let new = TripStops.changed(stop, s(to, "name"), s(to, "address"), try #require(Day(s(to, "day"))), about: s(to, "about"), stands: c["stands"]?.count)
            #expect([new.words, new.value, new.plan] == (c["got"]?.items ?? []).map(\.text), "\(s(c, "name"))")
            #expect(TripStops.said(stop, new) == s(c, "said"), "\(s(c, "name"))")
        }
    }

    @Test func anotherDayCanBeUndone() async throws {
        let (store, w, f) = try desk(); w.settle(f)
        let before = f.entries, stop = try #require(TripStops.of(before).first), day = try #require(Day("2027-04-14"))
        let old = await w.correct(f, TripStops.changed(stop, "Tarn Light", "", day, about: "", stands: 40_200)), now = try #require(TripStops.of(f.entries).first { $0.id == stop.id })
        #expect([now.name, now.address, now.day.iso] == ["Tarn Light", "", "2027-04-14"])
        #expect(FolderState([], f.entries, zone: try oslo()).numbers.isEmpty)
        await w.undo(f, entries: old)
        #expect(f.entries == before, "\(f.entries.filter { !before.contains($0) }) \(before.filter { !f.entries.contains($0) })")
        withExtendedLifetime(store) {}
    }

    @Test func aTripWithNothingBookedHasItsDays() throws {
        let zone = try oslo(), today = try #require(Day("2027-03-20"))
        func plan(_ l: [String], _ from: String, _ to: String) throws -> TripPlan {
            TripPlan.bare(try #require(FolderState([], [], zone: zone).frame(TripData(stops: l.map { TripStated(place: $0) }, from: from, to: to), line: "Coast trip", today: today)))
        }
        let one = try plan(["Kornmark"], "2027-04-11", "2027-04-13").sections
        #expect(one.map(\.title) == ["Kornmark, Sun 11 to Tue 13 Apr"])
        #expect(one.first?.days.map(\.day.day) == [11, 12, 13])
        #expect(try plan(["Kornmark", "Olsund"], "2027-04-11", "2027-04-13").sections.map(\.title) == ["Sun 11 to Tue 13 Apr"])
        #expect(try plan(["Kornmark"], "", "").sections.isEmpty)
    }

    @Test func theMapsAppGetsTheStopsInOrder() throws {
        let links = try vectors("stops")["links"]?.items ?? []
        #expect(links.count == 2)
        for c in links {
            #expect(MapLink.route((c["places"]?.items ?? []).compactMap(\.text), from: c["from"]?.text ?? "", c["by"]?.text ?? "")?.absoluteString == c["apple"]?.text)
        }
    }
}
