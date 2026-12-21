import Foundation
import Testing
@testable import Caboose

/// A rental in a trip folder, from rental.json, which the Android app reads too: its reading, its words, Directions, the branch lookup and the
/// terms title.
@MainActor struct RentalTests {
    let doc: JSON
    let zone: TimeZone
    init() throws { doc = try vectors("rental"); zone = try #require(TimeZone(identifier: doc["zone"]?.text ?? "")) }
    func s(_ j: JSON?, _ k: String) -> String { j?[k]?.word ?? "" }
    func list(_ j: JSON?, _ k: String) -> [JSON] { j?[k]?.items ?? [] }
    func date(_ iso: String) -> Date { ISO8601DateFormatter().date(from: iso)! }

    func mail(_ c: JSON) -> FolderMail {
        var m = FolderMail(); m.id = 1; m.box = 1; m.uid = 1; m.sender = s(c, "sender"); m.name = s(c, "senderName"); m.subject = "Your booking"
        m.at = date(s(c, "at")); m.text = s(c, "text"); m.place = .inside
        return m
    }
    func place(_ j: JSON?) throws -> TripPlace? { try j.map { try JSONDecoder().decode(TripPlace.self, from: Data($0.encoded.utf8)) } }
    /// The entries the reading makes of the vector's reply, numbered.
    func read(_ c: JSON, _ m: FolderMail) throws -> [FolderEntry] {
        let reply = try #require(c["reply"])
        let all = try #require(FolderRead.parsed(reply.encoded, [.init(mail: m, text: m.text)], zone: zone))
        return all.enumerated().map { i, e in var e = e; e.id = i + 1; return e }
    }
    func trip(_ c: JSON) throws -> FolderTrip {
        let m = mail(c), p = try place(c["place"])
        let entries = try read(c, m).map { e in var e = e; e.place = p; return e }
        return try #require(FolderTrip.of(FolderState([m], entries, zone: zone), zone, least: 1))
    }

    @Test func aRentalIsReadWithItsBranchAndShownByIt() throws {
        let cases = list(doc, "reading")
        #expect(cases.count == 4)
        for c in cases {
            let id = s(c, "id"), x = c["expect"], t = try trip(c)
            try #require(t.stops.count == 1, "\(id)")
            let st = t.stops[0], l = st.leg
            #expect(l.type == Leg.car, "\(id)")
            #expect(l.name == s(x, "name") && l.booking == s(x, "booking"), "\(id) booking")
            #expect(st.start == s(x, "start") && l.end == s(x, "end"), "\(id) times")
            #expect(l.from.name == s(x, "branch") && l.from.address == s(x, "address") && l.from.hours == s(x, "hours"), "\(id) branch")
            #expect(l.pickUp() == s(x, "pickUp"), "\(id) pick up")
            #expect(l.giveBack() == s(x, "giveBack"), "\(id) give back")
            #expect(l.directions() == s(x, "directions") && l.directions(true) == s(x, "returnDirections"), "\(id) directions")
            #expect(t.from(st) == s(x, "source"), "\(id) source")
            #expect(RentalBranch.found(l.from) == s(x, "found"), "\(id) found")
            let next = (x?["next"]?.items ?? []).compactMap(\.word)
            #expect(t.next(date(s(doc, "now"))).first?.words == next[0], "\(id) next")
            #expect(t.next(date("2026-12-28T12:00:00Z")).first?.words == next[1], "\(id) then")
            #expect(t.next(date("2026-12-28T12:00:00Z")).first?.ends == true, "\(id) the return ends it")
            if let w = x?["wanted"]?.flag { #expect(RentalBranch.wanted(l, st.entry) == w, "\(id) wanted") }
        }
    }

    /// The search, the pages, the model and the place lookup, all from the vector: no real network.
    @MainActor final class Fake: RentalBranch.Web {
        let c: JSON
        var asked: [String] = [], read: [String] = []
        init(_ c: JSON) { self.c = c }
        private func s(_ j: JSON?, _ k: String) -> String { j?[k]?.word ?? "" }
        private var pages: [JSON.Field] { c["pages"]?.fields ?? [] }
        func search(_ q: String) async -> [RentalBranch.Hit] { asked.append(q); return (c["hits"]?.items ?? []).map { RentalBranch.Hit(url: s($0, "url"), title: s($0, "title")) } }
        func page(_ url: String) async -> String? { guard let p = c["pages"]?[url]?.text else { return nil }; read.append(url); return p }
        func ask(_ system: String, _ user: String) async -> String? {
            guard let url = pages.first(where: { $0.value.text == user })?.key else { return nil }
            return c["replies"]?[url]?.text
        }
        func country(_ town: String) async -> String? { let n = s(c, "country"); return n.isEmpty ? nil : n }
        func listings(_ q: String) async -> [RentalBranch.Listing] {
            (c["listings"]?.items ?? []).map { RentalBranch.Listing(name: s($0, "name"), address: s($0, "address"), lat: $0["lat"]?.double ?? 0, lon: $0["lon"]?.double ?? 0) }
        }
        func coords(_ address: String) async -> (lat: Double, lon: Double)? {
            guard let p = c["coords"]?[address]?.items, p.count == 2, let a = p[0].double, let b = p[1].double else { return nil }
            return (a, b)
        }
    }

    @Test func aBranchIsKeptOnlyFromTheCompanysOwnSiteOrAMapListing() async throws {
        let cases = list(doc, "lookup")
        #expect(cases.count == 3)
        for c in cases {
            let id = s(c, "id"), x = c["expect"], web = Fake(c)
            let got = await RentalBranch.find(s(c, "company"), s(c, "town"), s(c, "domain"), try #require(Day(s(c, "today"))), web)
            #expect(web.asked == [s(x, "query")], "\(id) query")
            #expect(web.read == (x?["read"]?.items ?? []).compactMap(\.word), "\(id) read")
            #expect(got == (try place(x?["place"])), "\(id) place")
            if x?["found"] != nil { #expect(RentalBranch.found(TripSpot(address: got.address, site: got.site, seen: got.on)) == s(x, "found"), "\(id) found") }
        }
    }

    @Test func aLookedForBranchIsStoredOnceOnTheBooking() async throws {
        let c = try #require(list(doc, "reading").first { s($0, "id") == "town-only" }), look = try #require(list(doc, "lookup").first { s($0, "id") == "own-site" })
        let store = try Store.temporary(), now = date(s(doc, "now"))
        let w = FolderWork(store: store, mail: MailDesk(boxes: { [] }, works: { _ in false }, found: FoundAddresses(), open: { _ in fatalError("no mailbox") }), model: { FolderModel(room: 8_000) { _, _ in "{}" } },
                           now: { now }, zone: zone, language: "English")
        let f = w.empty("Brightwater trip")
        f.kindName = Folder.tripKind
        let m = mail(c)
        f.mails = [m]
        f.entries = try read(c, m)
        let web = Fake(look)
        await w.branches(f.id, web); await w.branches(f.id, web)
        #expect(web.asked.count == 1, "one search for one booking, also when the look runs again")
        let t = try #require(FolderTrip.of(FolderState(f.mails, f.entries, zone: zone), zone, least: 1))
        #expect(t.stops.first?.leg.from.address == "4 Harbour Road, 7410 Brightwater")
        #expect(t.stops.first?.leg.pickUp() == "Pick up the car at Kestrel Cars, 4 Harbour Road")
    }

    @Test func ownedDomains() {
        for p in doc["owned"]?.items ?? [] { let a = (p.items ?? []).compactMap(\.word); #expect(RentalBranch.owned(a[0]) == a[1], "\(a[0])") }
    }

    @Test func theTermsCardIsNamedForItsKind() {
        for f in doc["terms"]?.fields ?? [] { #expect(TermsView.title(f.key) == f.value.word, "\(f.key)") }
    }

    @Test func theReadingAsksForTheRentalBranch() {
        let p = FolderRead.entries("English")
        #expect(p.contains("For a rental car: at is the rental company") && p.contains("to_address") && p.contains("hours"))
    }

    @Test func aPlaceStoredBeforeTheBranchFieldsStillReads() throws {
        let p = try #require(TripPlace.parse("{\"at\":\"Casa Azulina\",\"address\":\"Rua Nova 3\",\"town\":\"Fennick\",\"lat\":1.5,\"lon\":2.5}"))
        #expect(p == TripPlace(at: "Casa Azulina", address: "Rua Nova 3", town: "Fennick", lat: 1.5, lon: 2.5))
        #expect(FolderTrip.whose("Casa Azulina") == "Casa Azulina's" && FolderTrip.whose("Kestrel Cars") == "Kestrel Cars'")
    }
}
