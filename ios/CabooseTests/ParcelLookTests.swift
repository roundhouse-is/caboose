import Foundation
import Testing
import UserNotifications
@testable import Caboose

/// From a mail in the mailbox to one parcel, without a folder and without Your shopping. The mails of parcel-mails.json are those the Android app reads too.
@MainActor @Suite(.serialized) struct ParcelLookTests {
    private let app: AppModel, desk: ParcelDesk, doc: JSON, services: [ParcelService], zone = TimeZone.current
    init() throws {
        app = AppModel(store: try .temporary(), defaults: UserDefaults(suiteName: "parcel-\(UUID().uuidString)")!, secrets: Secrets(saved: false))
        desk = app.parcels
        doc = try vectors("parcel-mails"); services = try ParcelRulesTests.services()
        desk.fetch = { _ in nil }
    }
    private func text(_ o: JSON?, _ k: String) -> String { o?[k]?.word ?? "" }
    private func box() -> Mailbox { { var b = Mailbox(text(doc, "address"), Provider(name: text(doc, "provider"), imap: "imap.home.example", smtp: "smtp.home.example")); b.id = 1; return b }() }
    private func mail(_ raw: String, _ uid: Int = 1) -> Mail { Mail(ImapClient.Fetched(uid: uid, flags: "", arrived: nil, data: Data(raw.replacingOccurrences(of: "\n", with: "\r\n").utf8))) }
    private func raw(_ name: String) throws -> JSON { try #require(doc["cases"]?.items?.first { text($0, "name").hasPrefix(name) }) }
    private func at(_ s: String) throws -> Date { Moment(try #require(Day(String(s.prefix(10)))), try #require(ActionRules.parseMinute(String(s.suffix(5))))).date(zone) }

    @Test func eachMailBecomesWhatItsSenderAndItsWordsBearOut() async throws {
        let cases = try #require(doc["cases"]?.items)
        #expect(cases.count == 18)
        for c in cases {
            let n = text(c, "name"), m = mail(text(c, "raw")), asked = Asked(Data(base64Encoded: text(c, "fetch")))
            desk.change { _ in [] }
            desk.fetch = { await asked.get($0) }
            let orders = (c["orders"]?.items ?? []).map { ParcelDesk.Order(id: "77", number: text($0, "number"), parcel: text($0, "parcel"), shop: text($0, "shop")) }
            await desk.take(box(), m, FolderWork.row(box(), m), try #require(c["answer"]), orders, services)
            let p = desk.all.first
            guard let want = c["want"]?.fields else { #expect(p == nil, "\(n)"); continue }
            for (k, v) in want.map({ ($0.key, $0.value) }) {
                switch k {
                case "code": #expect((p.flatMap(desk.picture).flatMap(ParcelCode.read)?.value ?? "") == v.text, "\(n)")
                case "poor":
                    #expect(p?.poor == v.flag, "\(n)")
                    if let p, p.poor { #expect(TravelCodeScanner.redraw(raw: try #require(Data(base64Encoded: p.raw)), format: p.format) != nil, "\(n)") }
                case "link": #expect((p?.link.isEmpty == false) == v.flag, "\(n)")
                case "order": #expect(p?.order == "77", "\(n)")
                case "day": #expect(p?.until.day == v.text, "\(n)")
                case "asked": #expect(await asked.urls == v.items?.compactMap(\.text), "\(n)")
                case "sender": #expect(p.map(ParcelPlan.sender) == v.text, "\(n)")
                case "trust": #expect(p?.trust == v.text, "\(n)")
                case "relay": #expect(p?.relay == v.text, "\(n)")
                case "asks": #expect(p?.asks == v.text, "\(n)")
                default: Issue.record("unknown \(k)")
                }
            }
        }
    }
    private actor Asked {
        let answer: Data?
        var urls: [String] = []
        init(_ d: Data?) { answer = d }
        func get(_ u: String) -> Data? { urls.append(u); return answer }
    }

    @Test func itIsFoundWithoutAFolderReadOnceAndKeptOnce() async throws {
        let first = try raw("a large code"), answer = try json(first["answer"])
        var asks = 0, mails = [mail(text(first, "raw"))], said = answer
        desk.lookMail = { [self] terms in #expect(terms == ParcelRead.terms); return (mails.map { (box(), $0) }, []) }
        desk.whole = { _, uid in mails.first { $0.uid == uid } }
        desk.ask = { _, _ in asks += 1; return said }
        #expect(app.store.shoppingFolder() == nil && app.store.folders.isEmpty)
        await desk.look(services: services); await desk.look(services: services)
        #expect(desk.all.count == 1 && asks == 1)
        // The reminder is the same parcel with an earlier end, and the code of the first mail stays.
        mails.append(mail(text(try raw("the provider writes"), "raw").replacing("<m1@", with: "<m2@").replacing("7 Kalendertage", with: "2 Kalendertage"), 2))
        said = answer.replacing("7 Kalendertage", with: "2 Kalendertage").replacing(#/"count": ?7/#, with: "\"count\":2")
        await desk.look(services: services)
        let p = try #require(desk.all.first)
        #expect(desk.all.count == 1 && asks == 2 && p.until.day == "2027-01-13" && !p.picture.isEmpty)
    }
    private func json(_ j: JSON?) throws -> String { try #require(j).encoded }

    @Test func aMailStaysOnTheListWhileTheServerIsAway() async throws {
        let c = try raw("a large code"), m = mail(text(c, "raw")), answer = try json(c["answer"])
        var away = true
        desk.lookMail = { [self] _ in ([(box(), m)], []) }
        desk.whole = { _, _ in m }
        desk.ask = { _, _ in if away { throw URLError(.cannotConnectToHost) }; return answer }
        await desk.look(services: services); #expect(desk.all.isEmpty)
        away = false
        await desk.look(services: services); #expect(desk.all.count == 1)
    }

    private func parcel(order: String = "") throws -> Parcel {
        var p = Parcel()
        p.id = "p1"; p.carrier = "Parcelway"; p.number = "551200987705"; p.place = "Kiosk Lindenblatt"; p.order = order; p.until = ParcelUntil(day: "2027-01-13", basis: ParcelUntil.counted); p.hours = Array(repeating: "08:00-18:30", count: 7)
        p.mails = [ParcelMail(at: Int(try at("2027-01-07T09:00").timeIntervalSince1970 * 1000))]
        return p
    }
    @Test func pickedUpMakesTheOrderReceivedAndUndoTakesBothBack() throws {
        let f = Folder(name: "Voltwerk: lamp", at: .now)
        f.state = .kept
        app.store.context.insert(f)
        let page = ShopPage(folderId: f.id, role: "order")
        app.store.context.insert(page); try app.store.context.save()
        let p = try parcel(order: f.id.uuidString)
        desk.change { _ in [p] }
        desk.say("p1", Parcel.picked)
        #expect(desk.one("p1")?.state == Parcel.picked && app.store.shopPage(for: f.id)?.receivedAt != nil)
        desk.back("p1")
        #expect(desk.one("p1")?.state == Parcel.waiting && app.store.shopPage(for: f.id)?.receivedAt == nil)
    }
    @Test func aSingleParcelRingsTwiceAtMostAndNotAfterPickedUp() throws {
        let p = try parcel(), early = try at("2027-01-07T09:01")
        desk.change { _ in [p] }
        let l = ParcelBell.planned(desk, named: true, now: early)
        #expect(l.map(\.content.title) == ["Tomorrow: pick up your parcel", "Your parcel: the shop closes at 18:30"])
        #expect(l.map(\.at) == [try at("2027-01-12T18:00"), try at("2027-01-13T16:30")])
        #expect(ParcelBell.planned(desk, named: false, now: early).allSatisfy { !$0.content.title.contains("Kiosk") && $0.content.body == "Unlock to see where" })
        // What iOS has is not said a second time by the app itself, and stays planned until it comes.
        ParcelBell.planned(Set(l.map(\.id)), desk)
        #expect(ParcelBell.planned(desk, named: true, now: early).count == 2)
        #expect(ParcelBell.planned(desk, named: true, now: try at("2027-01-12T18:30")).count == 1)
        desk.say("p1", Parcel.picked)
        #expect(ParcelBell.planned(desk, named: true, now: early).isEmpty)
    }
    @Test func theBackupBringsTheCodesBack() async throws {
        let c = try raw("a large code"), m = mail(text(c, "raw"))
        await desk.take(box(), m, FolderWork.row(box(), m), try #require(c["answer"]), [], services)
        let was = desk.all, copy = try JSONEncoder().encode(desk.copy())
        desk.change { _ in [] }
        #expect(desk.all.isEmpty)
        desk.replace(try JSONDecoder().decode(ParcelCopy.self, from: copy), [])
        let first = try #require(was.first)
        #expect(desk.all == was && desk.picture(first) != nil)
        // What the other app leaves out is empty here.
        let other = try JSONDecoder().decode(ParcelCopy.self, from: Data(#"{"parcels":[{"id":"x","carrier":"Parcelway","mails":[{"at":5}]}]}"#.utf8))
        #expect(other.parcels[0].state == Parcel.waiting && other.parcels[0].kind == Parcel.shop && other.parcels[0].mails[0].at == 5)
    }
}
