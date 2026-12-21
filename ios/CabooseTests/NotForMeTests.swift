import Foundation
import Testing
@testable import Caboose

/// Identity, the search filter, the tail line and the fold, by `not-for-me.json`, which the Android app runs too.
struct NotForMeTests {
    private func s(_ j: JSON?, _ k: String) -> String { j?[k]?.text ?? "" }
    private func cases(_ v: JSON, _ k: String) -> [JSON] { v[k]?.items ?? [] }
    private func place(_ o: JSON?) -> NotForMe.Place {
        NotForMe.Place(name: s(o, "name"), address: s(o, "address"), host: s(o, "host"), phone: s(o, "phone"), reason: s(o, "reason"), at: Int64(o?["at"]?.count ?? 0))
    }
    private func list(_ v: JSON) -> [NotForMe.Place] { cases(v, "list").map(place) }
    private func day(_ iso: String) -> Date? {
        guard !iso.isEmpty else { return nil }
        let f = DateFormatter(); f.locale = Locale(identifier: "en_US_POSIX"); f.dateFormat = "yyyy-MM-dd"
        return f.date(from: iso)
    }

    @Test func normalises() throws {
        let v = try vectors("not-for-me")
        #expect(!cases(v, "flat").isEmpty)
        for c in cases(v, "flat") { #expect(NotForMe.flat(s(c, "in")) == s(c, "want"), "\(s(c, "in"))") }
        for c in cases(v, "name") { #expect(NotForMe.name(s(c, "in")) == s(c, "want"), "\(s(c, "in"))") }
        for c in cases(v, "host") { #expect(NotForMe.host(s(c, "in")) == s(c, "want"), "\(s(c, "in"))") }
        for c in cases(v, "phone") { #expect(NotForMe.phone(s(c, "in")) == s(c, "want"), "\(s(c, "in"))") }
    }

    @Test func matchesByIdentity() throws {
        let v = try vectors("not-for-me")
        #expect(cases(v, "same").count == 8)
        for c in cases(v, "same") {
            let a = place(c["a"]), b = place(c["b"]), want = c["want"]?.flag ?? false
            #expect(NotForMe.same(a, b) == want, "\(s(c, "why"))")
            #expect(NotForMe.same(b, a) == want, "\(s(c, "why")), turned round")
        }
    }

    @Test func searchResultsLeaveOutThePlaces() throws {
        let v = try vectors("not-for-me")
        let hits = Array(cases(v, "hits").enumerated())
        let got = NotForMe.filter(hits, list(v), title: { s($0.element, "title") }, url: { s($0.element, "url") }, snippet: { s($0.element, "snippet") })
        let kept = Set(got.kept.map(\.offset))
        for (i, h) in hits { #expect(!kept.contains(i) == (h["out"]?.flag ?? false), "\(s(h, "why"))") }
        #expect(got.leftOut == (v["left_out"]?.items ?? []).compactMap(\.text))
        #expect(NotForMe.filter(hits, [], title: { s($0.element, "title") }, url: { s($0.element, "url") }, snippet: { s($0.element, "snippet") }).kept.count == hits.count)
        for c in cases(v, "left_out_line") { #expect(NotForMe.leftOutLine(c["n"]?.count ?? -1) == s(c, "want")) }
    }

    @Test func theTailNamesThemNewestFirst() throws {
        let v = try vectors("not-for-me")
        #expect(NotForMe.tail(list(v).reversed()) == s(v, "tail"))
        #expect(NotForMe.tail([]) == s(v, "tail_empty"))
        let many = (1...30).map { NotForMe.Place(name: "Place \($0)", at: Int64($0)) }
        let line = NotForMe.tail(many)
        #expect(line.filter { $0 == ";" }.count + 1 == v["tail_max"]?.count)
        #expect(line.contains("Place 30") && !line.contains("Place 10;"))
    }

    @Test func theWords() throws {
        let v = try vectors("not-for-me")
        let n = v["note"]
        #expect(NotForMe.note(s(n, "name")) == s(n, "want"))
        #expect(NotForMe.sheetLine(s(n, "name")) == s(n, "sheet"))
        let first = try #require(list(v).first)
        for c in cases(v, "receipt") { #expect(NotForMe.receipt(first, again: c["again"]?.flag ?? false) == s(c, "want")) }
        #expect(NotForMe.hiddenLine(v["hidden_line"]?["n"]?.count ?? 0) == s(v["hidden_line"], "want"))
        #expect(NotForMe.partTitle(v["part_title"]?["n"]?.count ?? 0) == s(v["part_title"], "want"))
    }

    @Test func farAndUnknownFoldIntoOneLastRow() throws {
        let v = try vectors("not-for-me")
        #expect(cases(v, "fold").count == 5)
        for c in cases(v, "fold") {
            let km = (c["km"]?.items ?? []).map(\.double)
            let f = NotForMe.fold(km, radiusKm: c["radius"]?.double ?? 0)
            #expect(f.shown == (c["shown"]?.items ?? []).compactMap(\.count), "\(km)")
            #expect(f.rest == (c["rest"]?.items ?? []).compactMap(\.count), "\(km)")
            #expect(f.restLine == s(c, "line"), "\(km)")
        }
        for c in cases(v, "radius") { #expect(NotForMe.radius(c["search"]?.double) == c["want"]?.double) }
        for c in cases(v, "km") { #expect(NotForMe.km(c["m"]?.double ?? 0) == s(c, "want")) }
    }

    @Test func aHeldChipFindsItsPlace() throws {
        let v = try vectors("not-for-me")
        let brenner = try #require(list(v).first)
        #expect(!cases(v, "chip_is").isEmpty)
        for c in cases(v, "chip_is") { #expect(NotForMe.chipIs(s(c, "chip"), brenner) == (c["want"]?.flag ?? false), "\(s(c, "chip"))") }
        let sources = cases(v, "sources").map { (title: s($0, "title"), url: s($0, "url")) }
        for c in cases(v, "chip_source") { #expect(NotForMe.chipSource(s(c, "chip"), sources) == c["want"]?.count, "\(s(c, "chip"))") }
        for c in cases(v, "title_name") { #expect(NotForMe.titleName(s(c, "title")) == s(c, "want")) }
    }

    @Test func anOpenedDoctorSaysWhatWasNotFoundOnce() throws {
        let v = try vectors("not-for-me")
        for c in cases(v, "not_found") {
            let got = NotForMe.notFoundLine(missing: (c["missing"]?.items ?? []).compactMap(\.text), pages: c["pages"]?.count ?? 0, flagged: c["flagged"]?.flag ?? false, read: day(s(c, "read")))
            #expect(got == s(c, "want"))
        }
        for c in cases(v, "folded") {
            #expect(NotForMe.foldedLine(distance: s(c, "distance"), facts: (c["facts"]?.items ?? []).compactMap(\.text), flag: s(c, "flag")) == s(c, "want"))
        }
    }

    @Test func theSearchStepLeavesThemOutAndSaysSo() {
        let text = "1. Dr Otto Brenner, Oberwiesen\n   https://praxis-brenner.example/team\n   Family doctor\n2. Dr Ines Varga\n   https://varga.example\n   Family doctor, Lindenweg 4"
        let trace = SearchTrace(sources: [SearchSource(title: "Dr Otto Brenner, Oberwiesen", url: "https://praxis-brenner.example/team", service: "Parallel"), SearchSource(title: "Dr Ines Varga", url: "https://varga.example", service: "Parallel")])
        let out = NotForMeSearch.apply(text, trace, [NotForMe.Place(name: "Dr Otto Brenner", host: "praxis-brenner.example")])
        #expect(out.leftOut == ["Dr Otto Brenner"])
        #expect(out.text.hasPrefix("1. Dr Ines Varga\n") && !out.text.contains("praxis-brenner"))
        #expect(out.trace?.sources.map(\.url) == ["https://varga.example"])
        #expect(SearchLine.text(out.trace?.sources ?? [], leftOut: 1) == "Searched with Parallel \u{00B7} 1 result \u{00B7} \(NotForMe.leftOutLine(1))")
        #expect(NotForMeSearch.apply(text, trace, []).text == text)
    }

    @Test func theToolReceiptIsItsFirstPart() {
        #expect(NotForMeTool.receipt("Not suggested\nDr Otto Brenner\nToo far\n\nIt is left out.") == "Not suggested: Dr Otto Brenner, Too far")
    }
}

/// The list on the phone: a place is there once, newest, Suggest again takes it out, and Undo puts back what was.
@MainActor struct NotSuggestedStoreTests {
    private let brenner = NotForMe.Place(name: "Dr Otto Brenner", address: "Kirchgasse 17, Oberwiesen", host: "https://www.praxis-brenner.example/", phone: "0555 2290 75", reason: "Too far")
    private let lind = NotForMe.Place(name: "Hausarztpraxis Lind", address: "Rosengasse 2, Altbruck")

    @Test func aPlaceIsListedOnceNewestFirst() throws {
        let store = try Store.temporary(); defer { store.discard() }
        let list = NotSuggestedStore(context: store.context)
        list.add(brenner, now: Date(timeIntervalSince1970: 100))
        list.add(lind, now: Date(timeIntervalSince1970: 200))
        #expect(list.all.map(\.name) == ["Hausarztpraxis Lind", "Dr Otto Brenner"])
        #expect(list.all.last?.host == "praxis-brenner.example")
        let undo = list.add(NotForMe.Place(name: "Otto Brenner", address: "Kirchgasse 17"), now: Date(timeIntervalSince1970: 300))
        #expect(list.all.map(\.address) == ["Kirchgasse 17", "Rosengasse 2, Altbruck"])
        undo()
        #expect(list.all.map(\.address) == ["Rosengasse 2, Altbruck", "Kirchgasse 17, Oberwiesen"])
        #expect(list.all.last?.reason == "Too far")
    }

    @Test func suggestAgainTakesItOutAndUndoPutsItBack() throws {
        let store = try Store.temporary(); defer { store.discard() }
        let list = NotSuggestedStore(context: store.context)
        list.add(brenner, now: Date(timeIntervalSince1970: 100))
        list.add(lind, now: Date(timeIntervalSince1970: 200))
        let row = try #require(list.all.first { $0.name == "Dr Otto Brenner" })
        let undo = list.remove(row)
        #expect(list.all.map(\.name) == ["Hausarztpraxis Lind"])
        undo()
        #expect(list.all.map(\.name) == ["Hausarztpraxis Lind", "Dr Otto Brenner"])
    }

    @Test func aBackupCarriesTheList() throws {
        let store = try Store.temporary(); defer { store.discard() }
        let list = NotSuggestedStore(context: store.context)
        list.add(brenner, now: Date(timeIntervalSince1970: 100))
        list.add(lind, now: Date(timeIntervalSince1970: 200))
        let copy = list.copy
        let text = try #require(String(data: JSONEncoder().encode(copy), encoding: .utf8))
        let back = try JSONDecoder().decode([BackupDoc.Unsuggested].self, from: Data(text.utf8))
        let other = try Store.temporary(); defer { other.discard() }
        let there = NotSuggestedStore(context: other.context)
        there.add(NotForMe.Place(name: "Cafe Lumen", host: "cafe-lumen.example"))
        there.replace(back)
        #expect(there.all == list.all)
        let android = #"[{"id":4,"name":"Marktplatz Practice","at":200000}]"#
        there.replace(try JSONDecoder().decode([BackupDoc.Unsuggested].self, from: Data(android.utf8)))
        #expect(there.all.map(\.name) == ["Marktplatz Practice"])
    }
}
