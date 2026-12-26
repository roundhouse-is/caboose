import Foundation
import SwiftData
import Testing
@testable import Caboose

/// What Caboose counts in trips and bills, from the cases that both phones share. Most of them must not become a thing.
struct InsightsTests {
    private let v: JSON
    init() throws { v = try vectors("insights") }
    private static func id(_ n: Int) -> UUID { UUID(uuidString: "00000000-0000-0000-0000-" + String(format: "%012d", n))! }
    private func s(_ c: JSON, _ k: String) -> String { c[k]?.text ?? "" }
    private func n(_ c: JSON, _ k: String) -> Int { Int(c[k]?.double ?? 0) }
    private func b(_ c: JSON, _ k: String) -> Bool { c[k]?.flag == true }
    private func words(_ c: JSON, _ k: String) -> [String] { c[k]?.items?.compactMap(\.text) ?? [] }
    private func ids(_ c: JSON, _ k: String) -> [UUID] { c[k]?.items?.map { Self.id(Int($0.double ?? 0)) } ?? [] }
    private func each(_ c: JSON, _ k: String) throws -> [JSON] { let l = try #require(c[k]?.items); #expect(!l.isEmpty); return l }
    private func fields(_ c: JSON, _ k: String) -> [(String, JSON)] { c[k]?.fields?.map { ($0.key, $0.value) } ?? [] }

    private func ride(_ t: String) -> Insights.Ride {
        let f = t.components(separatedBy: "|"), way = f[2].components(separatedBy: ">"), sum = f[6].components(separatedBy: " ")
        return Insights.Ride(trip: Self.id(Int(f[0])!), type: f[1], from: way[0], to: way[1], start: f[3], mail: Int(f[4])!, booked: f[5], cents: BillTotals.cents(sum[0]), currency: sum.count > 1 ? sum[1] : "", people: f[7].split(separator: ",").map(String.init))
    }
    private func charge(_ t: String) -> Insights.Charge {
        let f = t.components(separatedBy: "|"), sum = f[4].components(separatedBy: " ")
        return Insights.Charge(folder: Self.id(1), payee: f[0], kind: f[1], every: f[2], day: f[3], cents: BillTotals.cents(sum[0])!, currency: sum[1])
    }
    private let now = Date(timeIntervalSince1970: 1_000 * 86_400)
    private func ago(_ days: Int) -> Date { now.addingTimeInterval(-Double(days) * 86_400) }
    private func text(_ key: String) -> String { key == "train_time" ? "Trains after 8:00" : key == "trip_start" ? "Trips start at Nordheim Süd" : key }
    private func row(_ c: JSON) -> AboutThing {
        let found = s(c, "source") == "found"
        return AboutThing(id: Self.id(n(c, "id")), text: s(c, "text").isEmpty ? text(s(c, "key")) : s(c, "text"), learned: s(c, "source") == "learned", pinned: b(c, "pinned"), never: b(c, "never"), topic: "travel", created: ago(n(c, "days")),
            key: s(c, "key"), counted: found ? Insights.Counted(line: s(c, "line"), proof: "", until: s(c, "ended")).text : "", fresh: b(c, "fresh"), found: found)
    }

    @Test func whatBecomesAThingAndWhatDoesNot() throws {
        for c in try each(v, "find") {
            let say = s(c, "say"), kinds = words(c, "kinds"), today = try #require(Day(s(c, "today").isEmpty ? s(v, "today") : s(c, "today")))
            let gone = Dictionary(uniqueKeysWithValues: fields(c, "gone").map { ($0, Day($1.text ?? "")!) })
            let got = Insights.find(words(c, "rides").map(ride), words(c, "bills").map(charge), today: today, gone: gone, own: words(c, "own")).filter { kinds.isEmpty || kinds.contains($0.kind) }, want = c["found"]?.items ?? []
            #expect(got.map(\.key) == want.map { s($0, "key") }, "\(say)")
            for (w, g) in zip(want, got) {
                #expect([g.text, g.counted.line, g.counted.proof] == [s(w, "text"), s(w, "line"), s(w, "proof")], "\(say)")
                if w["groups"] != nil { #expect(g.counted.groups.map { "\($0.name): \($0.sum)" } == words(w, "groups"), "\(say)") }
                if w["from"] != nil { #expect(g.counted.from.map { f in ["\(f.day) \(f.name)", f.sum, f.note].filter { !$0.isEmpty }.joined(separator: ", ") } == words(w, "from"), "\(say)") }
                #expect((g.text + ". " + g.counted.line).count <= 200, "the whole of it goes along")
            }
        }
    }
    @Test func whoThePersonIsByTheirAddresses() throws {
        for c in try each(#require(v["along"]), "own") { #expect(Insights.own(words(c, "of")) == words(c, "own"), "\(s(c, "say"))") }
    }
    @Test func whatComesNextAndWhatGoes() throws {
        for c in try each(v, "next") {
            let found = words(c, "found").map { Insights.Finding(key: $0, topic: "travel", text: text($0), counted: .init(line: "", proof: "")) }
            let r = Insights.next(found, (c["rows"]?.items ?? []).map(row), gone: Dictionary(uniqueKeysWithValues: fields(c, "gone").map { ($0, ago(Int($1.double ?? 0))) }), now: now), say = s(c, "say")
            #expect(r.add?.key ?? "" == s(c, "add") && r.update.map(\.id) == ids(c, "update") && r.drop.map(\.id) == ids(c, "drop"), "\(say)")
            if let a = r.add { #expect(a.fresh && a.found && !a.learned && AboutMe.lever(a) == .fits) }
        }
    }
    @Test func whatStandsOnTopOfThePage() throws {
        for c in try each(v, "top") { #expect(Insights.top((c["rows"]?.items ?? []).map(row), now: now)?.id == (n(c, "top") == 0 ? nil : Self.id(n(c, "top"))), "\(s(c, "say"))") }
    }
    @Test func whatWasCountedGoesAlongWithItsNumbers() throws {
        let a = try #require(v["along"]), rows = (a["rows"]?.items ?? []).map(row)
        #expect(AboutMe.atEnd(AboutMe.words(rows[0])) == s(a, "words"))
        for c in try each(a, "start") { #expect(AboutMe.start(rows, room: n(c, "room"), tells: b(c, "tells")).map(\.id) == ids(c, "ids"), "\(s(c, "say"))") }
        for c in try each(a, "tail") { #expect(AboutMe.along(rows, s(c, "text"), fit: [:], room: 8).map(\.id) == ids(c, "ids"), "\(s(c, "say"))") }
        var old = rows[0]
        old.counted = Insights.Counted(line: try #require(Insights.counted(old)).line, proof: "", from: [.init(day: "2026-10-02", name: "A to B"), .init(day: "2026-12-04", name: "A to B")]).text
        old = Insights.ended(old)
        #expect(AboutMe.atEnd(AboutMe.words(old)) == s(a, "ended") && AboutMe.proof(old) == s(a, "endedProof") && Insights.ended(old) == old)
        for c in try each(a, "gone") {
            var now = s(c, "ended").isEmpty ? rows[0] : old; now.never = b(c, "never")
            #expect(AboutMe.gone([now], start: "", ends: "[Background. Also known: \(s(c, "words")).]") == words(c, "gone"), "\(s(c, "say"))")
            #expect(AboutMe.gone([now], start: "Hello.\nKnown about the user:\n- \(s(c, "words")).\n\nMore.", ends: "") == words(c, "gone"), "\(s(c, "say")), in the start")
        }
        for c in try each(a, "sent") { let l = AboutMe.sent(rows, s(c, "end")); #expect(l.map(\.id) == ids(c, "ids") && AboutMe.sentLine(l.count) == s(c, "line"), "\(s(c, "say"))") }
    }
    @Test func onlyMoneyIsAPrice() throws {
        for c in try each(v, "paid") { let p = Insights.paid(s(c, "text")); #expect(p?.cents ?? 0 == n(c, "cents") && p?.currency ?? "" == s(c, "currency"), "\(s(c, "text"))") }
    }
    @Test func anUnlockedBackupHasWhatCountsAlwaysAndWhatWasTurnedDown() throws {
        let c = Insights.Counted(line: "Line", proof: "Proof", from: [.init(day: "2026-12-04", name: "A to B", folder: UUID(), entry: 9)])
        let l = [AboutThing(text: "Trains after 8:00", learned: false, key: "train_time", counted: c.text, found: true), AboutThing(text: "Trips start at Nordheim Süd", learned: false, never: true, key: "trip_start", counted: c.text, found: true), AboutThing(text: "Eats no meat")]
        let all = Insights.carried(l, locked: true), some = Insights.carried(l, locked: false)
        #expect(all.map(\.id) == l.map(\.id) && Insights.counted(all[0])?.from == [.init(day: "2026-12-04", name: "A to B")] && !all[0].counted.contains("folder"), "a folder has another number on another phone")
        #expect(some.map(\.text) == [l[1].text, l[2].text] && some.allSatisfy(\.counted.isEmpty))
        var always = l[0]; always.pinned = true
        #expect(Insights.carried([always], locked: false).map(Insights.counted) == [Insights.Counted(line: "Line", proof: "Proof", until: "2026-12-04")], "what counts always is there with its day, and without the tickets")
        // As Android writes it, with the number of a folder of its own.
        let other = AboutThing(counted: #"{"line":"Line","proof":"Proof","from":[{"day":"2026-12-04","name":"A to B","folder":7,"entry":9}]}"#, found: true)
        #expect(Insights.counted(other)?.from == [.init(day: "2026-12-04", name: "A to B")])
    }
}

/// From the folders on the phone to a thing in About me.
@MainActor struct InsightDeskTests {
    private let zone = TimeZone.gmt
    private func at(_ day: String) -> Date { Moment(Day(day)!, 12 * 60).date(zone) }
    private var now: Date { at("2026-12-24") }
    private func look(_ a: AppModel) async { await a.countInsights(now: now, zone: zone) }
    private func found(_ a: AppModel) -> [AboutThing] { a.about.all.map(\.thing).filter(\.found) }
    private func mail(_ f: Folder, _ day: String) -> FolderMail { FolderMail(id: f.numbered(), box: 1, uid: Int(at(day).timeIntervalSince1970), sender: "tickets@rail.example", name: "Nordbahn", subject: "Ticket", at: at(day), text: "Your booking", place: .inside, read: true, readAt: at(day)) }

    /// A trip folder with one train out of a mail that says what was paid.
    @discardableResult private func trip(_ a: AppModel, _ start: String, _ booked: String, _ paid: String, state: Folder.State = .kept, cancelled: Bool = false, hotel: Bool = false) -> Folder {
        let f = Folder(name: "Kornmark \(start.prefix(10))", at: at(booked)); f.kindName = Folder.tripKind; f.state = state
        let m = mail(f, booked)
        func e(_ kind: FolderEntry.Kind, _ value: String, _ label: String = "", _ plan: String? = nil) -> FolderEntry { FolderEntry(id: f.numbered(), kind: kind, label: label, words: label, value: value, quote: "x", mail: m.id, at: m.at, plan: plan) }
        f.mails = [m]
        f.entries = [e(.plan, start, "", Leg(type: Leg.train, number: "ICE 1", from: TripSpot(name: "Nordheim Süd"), to: TripSpot(name: "Kornmark"), cancelled: cancelled).text), e(.money, paid, "paid")]
            + (hotel ? [e(.plan, start.prefix(10) + "T18:00", "", Leg(type: Leg.stay, name: "Hotel Ahorn", from: TripSpot(name: "Hotel Ahorn")).text)] : [])
        a.store.context.insert(f)
        return f
    }
    private func seven(_ a: AppModel, hotel: Bool = false) -> [Folder] {
        [("2026-12-04T09:12", "2026-12-03", "69.00 EUR"), ("2026-11-13T09:12", "2026-10-28", "29.00 EUR"), ("2026-10-17T09:42", "2026-10-15", "64.00 EUR"), ("2026-10-02T10:12", "2026-09-12", "31.00 EUR"),
         ("2026-08-21T09:12", "2026-08-20", "59.00 EUR"), ("2026-07-10T10:02", "2026-06-19", "33.00 EUR"), ("2026-06-05T11:02", "2026-05-20", "31.00 EUR")].enumerated().map { i, t in trip(a, t.0, t.1, t.2, state: i > 3 ? .closed : .kept, hotel: hotel) }
    }
    @discardableResult private func bills(_ a: AppModel, section: String = BillSections.subscriptions, kind: String? = "music") -> Folder {
        let f = Folder(name: "Your bills", at: at("2026-05-01")); f.kindName = Folder.bills; f.state = .kept
        for m in 5...12 {
            let day = String(format: "2026-%02d-03", m), l = mail(f, day)
            var i = FolderBill.Info(); i.payee = "Tonwelle"; i.amount = m < 9 ? "9.99" : "12.99"; i.currency = "EUR"; i.section = section; i.how = "model"; i.paper = BillPaper.debit; i.paid = day; i.sub.provider = "Tonwelle"; i.sub.what = "music"; i.sub.billing = "month"; i.sub.kind = kind
            f.mails.append(l)
            f.entries.append(FolderEntry(id: f.numbered(), kind: .step, label: FolderBill.pay, words: FolderBill.words(i), yours: true, quote: "x", mail: l.id, at: l.at, plan: FolderBill.write(i)))
        }
        a.store.context.insert(f)
        return f
    }
    private func app() throws -> AppModel { try saved(try StandIn()).0 }

    @Test func ticketsInFoldersBecomeOneThingAtATime() async throws {
        let a = try app(), f = seven(a)
        await look(a)
        let m = try #require(found(a).first), c = try #require(Insights.counted(m))
        #expect(found(a).count == 1 && m.text == "Trains to Kornmark cost less when you book early" && c.line == "31.00 EUR on average two weeks ahead or more, 64.00 EUR in the last three days.")
        #expect(m.topic == "travel" && m.fresh && AboutMe.proof(m) == "7 tickets in your trips")
        #expect(c.from.map(\.folder) == f.map(\.id) && c.from.allSatisfy { x in f.contains { $0.id == x.folder && $0.entries.contains { $0.id == x.entry && $0.kind == .plan } } }, "each ticket leads to its folder")
        await look(a)
        #expect(found(a).count == 1, "nothing more while it waits")
        a.about.hold(m.id); await look(a)
        #expect(Set(found(a).map(\.text)) == ["Trains after 9:00", m.text])
        a.store.context.delete(f[0]); await look(a)
        #expect(found(a).map(\.text) == ["Trains after 9:00"] && AboutMe.proof(found(a)[0]) == "Your last 6 trips", "a ticket went, so it holds no more")
    }
    @Test func whatIsNoTicketOfThePersonIsNotCounted() async throws {
        let a = try app(); _ = seven(a, hotel: true); await look(a)
        #expect(found(a).map(\.text) == ["Trains after 9:00"], "a hotel in the same mail")
        let b = try app(); for m in 1...5 { trip(b, "2026-0\(m)-05T09:12", "2026-0\(m)-01", "20.00 EUR", cancelled: true) }; await look(b)
        #expect(found(b).isEmpty, "a cancelled train")
        let c = try app(); for m in 1...5 { trip(c, "2026-0\(m)-05T09:12", "2026-0\(m)-01", "20.00 EUR", state: .offer) }; await look(c)
        #expect(found(c).isEmpty, "a folder that is not kept")
    }
    @Test func billsBecomeAThingAndOtherOnesDoNot() async throws {
        let a = try app(), f = bills(a); await look(a)
        let m = try #require(found(a).first)
        #expect(m.text == "You pay Tonwelle 3.00 EUR more a month since September" && AboutMe.proof(m) == "8 bills in Your bills" && Set(Insights.counted(m)?.from.map(\.folder) ?? []) == [f.id])
        let b = try app(); bills(b, section: BillSections.oneOff); await look(b)
        #expect(found(b).isEmpty, "only subscriptions")
        for k in [nil, BillSubs.other] { let c = try app(); bills(c, kind: k); await look(c); #expect(found(c).isEmpty, "kind \(k ?? "none")") }
    }
    /// An older version kept neither a kind nor a provider. The newest two were read again, see `FolderWork.kindsAgain`.
    @Test func billsThatWereReadBeforeCountWithTheKindOfTheNewestTwo() async throws {
        let a = try app(), f = bills(a, kind: nil)
        f.entries = f.entries.enumerated().map { n, e in
            var e = e, i = FolderBill.of(e)!
            if n < 6 { i.sub = .init() } else { i.sub.provider = "Tonwelle GmbH"; i.sub.kind = "music" }
            e.plan = FolderBill.write(i); return e
        }
        await look(a)
        #expect(found(a).map(\.text) == ["You pay Tonwelle GmbH 3.00 EUR more a month since September"] && AboutMe.proof(found(a)[0]) == "8 bills in Your bills")
    }
    @Test func turnedDownAndDeletedStayAwayAndUndoBringsBack() async throws {
        let a = try app(); bills(a); await look(a)
        let m = try #require(found(a).first), old = a.about.old([m.id])
        a.about.set(m.id, .never); await look(a)
        #expect(found(a).map(\.never) == [true])
        a.about.back(old)
        #expect(found(a) == [m])
        let gone = a.about.delete([m.id])
        #expect(Array(a.settings.aboutGone.keys) == [m.key]); await look(a); #expect(found(a).isEmpty)
        a.about.back(gone)
        #expect(a.settings.aboutGone.isEmpty); await look(a); #expect(found(a) == [m])
    }
    @Test func otherWordsOfThePersonCountAndAreNotCountedAgain() async throws {
        let a = try app(); bills(a); await look(a)
        a.about.change(try #require(found(a).first).id, "Tonwelle is worth it", topic: "other"); await look(a)
        let all = a.about.all.map(\.thing)
        #expect(all.count == 1 && all[0].text == "Tonwelle is worth it" && !all[0].found && all[0].counted.isEmpty && !all[0].fresh)
    }
    @Test func theCountingStopsAndBeginsAgain() async throws {
        let a = try app(); bills(a); await look(a)
        await a.countInsights(on: false); #expect(found(a).isEmpty); await look(a); #expect(found(a).isEmpty)
        a.settings.aboutCount = true; await look(a); #expect(found(a).count == 1)
        a.about.dropFound(); a.settings.aboutOff = true; await look(a); #expect(found(a).isEmpty, "off counts nothing")
    }
    @Test func whatCountsAlwaysStaysWhenTheCountingStopsOrItHoldsNoMore() async throws {
        let a = try app(), f = bills(a); await look(a)
        a.about.set(try #require(found(a).first).id, .always); await a.countInsights(on: false)
        #expect(found(a).map { AboutMe.proof($0) } == ["Counted until 3 Dec 2026"] && found(a)[0].pinned)
        a.settings.aboutCount = true; await look(a)
        #expect(found(a).map { AboutMe.proof($0) } == ["8 bills in Your bills"])
        a.store.context.delete(f); await look(a)
        let m = try #require(found(a).first)
        #expect(AboutMe.proof(m) == "Counted until 3 Dec 2026" && AboutMe.words(m).hasPrefix("Until 3 Dec 2026: You pay Tonwelle")); await look(a); #expect(found(a) == [m])
    }
    /// It goes along like other things, and nothing of it is turned into a list of numbers on the server.
    @Test func itGoesAlongAndIsNotEmbedded() async throws {
        let a = try app(); _ = seven(a); await look(a)
        let m = try #require(found(a).first), t = await a.about.tail("Which train to Kornmark?", start: "", ends: "", room: 8)
        #expect(t.known == [AboutMe.atEnd(AboutMe.words(m))] && t.known[0].hasSuffix("64.00 EUR in the last three days"))
        let texts = await Meanings.texts(in: a.store.container)
        #expect(!texts.contains { $0.words.contains("Kornmark") && $0.about.kind == .memory })
    }
}
