import Foundation
import Synchronization
import Testing
import UserNotifications
@testable import Caboose

/// From a mail in the mailbox to one parcel, without a folder and without Your shopping. The mails of parcel-mails.json are those the Android app reads too.
@MainActor @Suite(.serialized) struct ParcelLookTests {
    private let app: AppModel, desk: ParcelDesk, doc: JSON, services: [ParcelService], zone = TimeZone.current
    init() throws {
        app = AppModel(store: try .temporary(), defaults: UserDefaults(suiteName: "parcel-\(UUID().uuidString)")!, secrets: Secrets(saved: false))
        desk = app.parcels
        doc = try #require(JSON.parse(Self.later(try vectors("parcel-mails").encoded))); services = try ParcelRulesTests.services()
        desk.fetch = { _, _ in nil }
    }
    /// A parcel goes from the list 60 days after its mail, and the mails are of January 2027. Later than that all their days are whole weeks later.
    private static let by: Int = {
        let most = Moment(Day("2027-01-07")!.plus(days: 35), 0).date(.current)
        return max(0, Int((Date.now.timeIntervalSince(most) / 604_800).rounded(.up)) * 7)
    }()
    private static func later(_ s: String) -> String {
        guard by > 0 else { return s }
        func day(_ n: Int) -> Day { Day(String(format: "2027-01-%02d", n))!.plus(days: by) }
        let months = ["Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"]
        return s.replacing(/2027-01-(\d\d)/) { day(Int($0.1)!).iso }
            .replacing(/(\d?\d) Jan 2027/) { let d = day(Int($0.1)!); return "\($0.1.count == 2 ? String(format: "%02d", d.day) : "\(d.day)") \(months[d.month - 1]) \(d.year)" }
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
            desk.fetch = { u, _ in await asked.get(u) }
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
        let server = Server(mails)
        desk.boxes = [(box(), server)]
        desk.ask = { _, _ in asks += 1; return said }
        #expect(app.store.shoppingFolder() == nil && app.store.folders.isEmpty)
        await desk.look(services: services); await desk.look(services: services)
        #expect(desk.all.count == 1 && asks == 1)
        // Of the mail that is known nothing is fetched a second time.
        #expect(server.state.withLock { $0.fetched } == [1, 1] && server.state.withLock { $0.asked.count } == 2 * ParcelRead.terms.count)
        // The reminder is the same parcel with an earlier end, and the code of the first mail stays.
        mails.append(mail(text(try raw("the provider writes"), "raw").replacing("<m1@", with: "<m2@").replacing("7 Kalendertage", with: "2 Kalendertage"), 2))
        server.state.withLock { $0.mails = mails }
        said = answer.replacing("7 Kalendertage", with: "2 Kalendertage").replacing(#/"count": ?7/#, with: "\"count\":2")
        await desk.look(services: services)
        let p = try #require(desk.all.first)
        #expect(desk.all.count == 1 && asks == 2 && p.until.day == Self.later("2027-01-13") && !p.picture.isEmpty && server.state.withLock { $0.fetched } == [1, 1, 2, 2])
    }
    private func json(_ j: JSON?) throws -> String { try #require(j).encoded }

    @Test func aMailStaysOnTheListWhileTheServerIsAway() async throws {
        let c = try raw("a large code"), m = mail(text(c, "raw")), answer = try json(c["answer"])
        var away = true
        desk.boxes = [(box(), Server([m]))]
        desk.ask = { _, _ in if away { throw URLError(.cannotConnectToHost) }; return answer }
        await desk.look(services: services); #expect(desk.all.isEmpty)
        away = false
        await desk.look(services: services); #expect(desk.all.count == 1)
    }

    /// A mailbox with a server of its own, which notes what is asked and fetched.
    nonisolated private final class Server: MailBackend {
        struct State { var mails: [Mail], away = false, asked: [String] = [], fetched: [Int] = [] }
        let state: Mutex<State>
        init(_ mails: [Mail]) { state = Mutex(State(mails: mails)) }
        private func see<T>(_ f: (inout State) -> T) throws -> T { try state.withLock { if $0.away { throw URLError(.cannotConnectToHost) }; return f(&$0) } }
        func list(all: Bool, _ criteria: String, _ limit: Int) async throws -> [Mail] { try see { $0.mails } }
        func uids(_ criteria: String) async throws -> (validity: Int, uids: [Int]) { try see { $0.asked.append(criteria); return (7, $0.mails.map(\.uid)) } }
        func starts(_ uids: [Int]) async throws -> [Mail] { try see { s in s.fetched += uids; return s.mails.filter { uids.contains($0.uid) } } }
        func get(all: Bool, _ uid: Int) async throws -> Mail? { try see { s in s.fetched.append(uid); return s.mails.first { $0.uid == uid } } }
        func file(all: Bool, _ uid: Int, _ a: Parsed.Attachment) async throws -> Data? { nil }
        func saveDraft(_ raw: Data) async throws {}
        func send(_ to: [String], _ raw: Data) async throws {}
    }
    @Test func aMailboxThatCouldNotBeAskedWasNotLookedAt() async throws {
        let c = try raw("a large code"), answer = try json(c["answer"]), here = Server([]), away = Server([mail(text(c, "raw"))])
        away.state.withLock { $0.away = true }
        var second = box(); second.id = 2
        desk.boxes = [(box(), here), (second, away)]; desk.ask = { _, _ in answer }
        await desk.look(services: services); #expect(desk.all.isEmpty)
        let first = here.state.withLock { $0.asked.first }
        // Now it answers. Its mails are looked for as far back as a parcel is kept, and those of the other only from its last look.
        away.state.withLock { $0.away = false }; here.state.withLock { $0.asked = [] }
        await desk.look(services: services); #expect(desk.all.count == 1)
        #expect(away.state.withLock { $0.asked.first } == first && here.state.withLock { $0.asked.first } != first)
    }
    @Test func aMailboxAddedLaterIsLookedAtFromTheStart() async throws {
        let c = try raw("a large code"), answer = try json(c["answer"]), old = Server([]), new = Server([mail(text(c, "raw"))])
        desk.ask = { _, _ in answer }; desk.boxes = [(box(), old)]
        await desk.look(services: services)
        var second = box(); second.id = 2
        desk.boxes = [(box(), old), (second, new)]
        await desk.look(services: services)
        #expect(desk.all.count == 1 && new.state.withLock { $0.asked.first } == old.state.withLock { $0.asked.first })
    }
    @Test func aWaitingParcelIsClosedOnlyWhenTwoLooksSaySo() async throws {
        let c = try raw("a large code"), waits = try json(c["answer"]), back = #"{"waits":"back","words":"Ihr Paket liegt im Paketshop bereit","carrier":"Parcelway","number":"551200987705"}"#
        func now(_ s: String) -> String { #"{"now":"\#(s)","words":"Ihr Paket liegt im Paketshop bereit"}"# }
        func after(_ said: String...) async throws -> Parcel {
            desk.change { _ in [] }; app.defaults.removeObject(forKey: "parcel.look.dealt")
            var left = [waits] + said
            desk.ask = { _, _ in left.removeFirst() }
            desk.boxes = [(box(), Server([mail(text(c, "raw")), mail(text(c, "raw").replacing("<m1@", with: "<m2@"), 2)]))]
            await desk.look(services: services)
            #expect(left.isEmpty && desk.all.count == 1)
            return try #require(desk.all.first)
        }
        #expect(try await after(back, now("back")).state == Parcel.back)
        // The second look finds it there, and so does the next reading.
        for (said, news) in [([back, now("waits"), waits], ""), ([back, now("waits"), back], Parcel.back)] { let p = try await after(said[0], said[1], said[2]); #expect(p.state == Parcel.waiting && p.news == news && p.mails.count == 2) }
        for s in [now("other"), now("back").replacing("Paketshop", with: "Lager")] { let p = try await after(back, s); #expect(p.state == Parcel.waiting && p.news == Parcel.back) }
    }
    @Test func itIsRealMakesItAParcelLikeAnyOther() async throws {
        let c = try raw("a name that the provider did not confirm"), m = mail(text(c, "raw"))
        await desk.take(box(), m, FolderWork.row(box(), m), try #require(c["answer"]), [], services)
        let p = try #require(desk.all.first), now = Moment(try #require(Day(Self.later("2027-01-08"))), 600)
        func button() -> String? { ParcelDesk.rows(desk.all, now, "", zone).first?.primaryButton }
        #expect(button() == "Look" && ParcelPlan.notices(p, "", zone).isEmpty)
        let undoReal = try #require(desk.real(p.id))
        let r = try #require(desk.one(p.id))
        #expect(button() == "Show number" && ParcelPlan.notices(r, "", zone).count == 2 && ParcelPlan.sender(r) == "You said that this one is real.")
        #expect(desk.real(p.id) == nil)
        // Undo via back exercises the guarded fallback branch, and the returned step does the same.
        desk.back(p.id)
        let reverted = try #require(desk.one(p.id))
        #expect(!reverted.real && button() == "Look" && ParcelPlan.notices(reverted, "", zone).isEmpty)
        _ = try #require(desk.real(p.id)); undoReal()
        #expect(desk.one(p.id)?.real == false)
        // Re-mark real for the backup check.
        desk.real(p.id)
        #expect(try JSONDecoder().decode(ParcelCopy.self, from: JSONEncoder().encode(desk.copy())).parcels == [r])
    }
    @Test func realUndoIgnoresReceivedParcelsAndClearsStaleSayUndo() throws {
        let f = Folder(name: "Voltwerk: lamp", at: .now)
        f.state = .kept
        app.store.context.insert(f)
        app.store.context.insert(ShopPage(folderId: f.id, role: "order")); try app.store.context.save()
        var p = try parcel(order: f.id.uuidString)
        p.id = "p_real"; p.trust = Parcel.unsure
        desk.change { _ in [p] }
        let undoReal = try #require(desk.real("p_real"))
        #expect(desk.one("p_real")?.real == true)
        // Marking the order received moves the parcel to picked; undoReal and back must not drop real.
        app.shop.markReceived(f)
        #expect(desk.one("p_real")?.state == Parcel.picked)
        #expect(desk.real("p_real") == nil)
        undoReal()
        #expect(desk.one("p_real")?.real == true && desk.one("p_real")?.state == Parcel.picked)
        desk.back("p_real")
        let waited = try #require(desk.one("p_real"))
        #expect(waited.state == Parcel.waiting && !waited.mine && waited.real)
        #expect(app.store.shopPage(for: f.id)?.receivedAt == nil)
        // say(picked) followed by notHere clears the stale say undo so back reverts real.
        desk.say("p_real", Parcel.picked)
        #expect(app.store.shopPage(for: f.id)?.receivedAt != nil)
        _ = try #require(app.shop.notHere(f))
        let reopened = try #require(desk.one("p_real"))
        #expect(reopened.state == Parcel.waiting && !reopened.mine && reopened.real)
        desk.back("p_real")
        #expect(desk.one("p_real")?.real == false)
        // A parcel that is no longer waiting cannot be marked real.
        desk.say("p_real", Parcel.notMine)
        #expect(desk.real("p_real") == nil)
        desk.back("p_real")
    }

    /// Sends /a on to /b on the same host, and /b on to another one.
    nonisolated private final class Net: URLProtocol, @unchecked Sendable {
        static let seen = Mutex<[String]>([])
        override class func canInit(with request: URLRequest) -> Bool { true }
        override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }
        override func stopLoading() {}
        override func startLoading() {
            let u = request.url!
            Self.seen.withLock { $0.append(u.absoluteString) }
            let to = u.path() == "/a" ? URL(string: "https://img.parcelway.example/b") : u.path() == "/b" ? URL(string: "https://count.example/c") : nil
            let r = HTTPURLResponse(url: u, statusCode: to == nil ? 200 : 302, httpVersion: "HTTP/1.1", headerFields: to.map { ["Location": $0.absoluteString] } ?? [:])!
            if let to { client?.urlProtocol(self, wasRedirectedTo: URLRequest(url: to), redirectResponse: r) }
            client?.urlProtocol(self, didReceive: r, cacheStoragePolicy: .notAllowed)
            client?.urlProtocol(self, didLoad: Data("code".utf8)); client?.urlProtocolDidFinishLoading(self)
        }
    }
    @Test func aLinkedPictureGoesToAnotherHostOnlyAfterATap() async {
        let a = "https://img.parcelway.example/a"
        #expect(await ParcelLink.load(a, tapped: false, types: [Net.self]) == nil)
        #expect(Net.seen.withLock { $0 } == [a, "https://img.parcelway.example/b"])
        #expect(await ParcelLink.load(a, tapped: true, types: [Net.self]) == Data("code".utf8))
        #expect(await ParcelLink.load("http://img.parcelway.example/c", tapped: true, types: [Net.self]) == nil)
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
        let missing = Date(timeIntervalSince1970: 1_798_000_000)
        page.missingAt = missing
        desk.say("p1", Parcel.picked)
        #expect(desk.one("p1")?.state == Parcel.picked && app.store.shopPage(for: f.id)?.receivedAt != nil && page.missingAt == nil)
        desk.back("p1")
        #expect(desk.one("p1")?.state == Parcel.waiting && app.store.shopPage(for: f.id)?.receivedAt == nil && page.missingAt == missing)
    }
    @Test func iHaveItOnTheOrderEndsTheWaitForItsParcels() throws {
        let f = Folder(name: "Voltwerk: lamp", at: .now)
        f.state = .kept
        app.store.context.insert(f)
        app.store.context.insert(ShopPage(folderId: f.id, role: "order")); try app.store.context.save()
        var l = [try parcel(order: f.id.uuidString), try parcel(order: f.id.uuidString), try parcel()]
        for i in l.indices { l[i].id = "p\(i + 1)"; l[i].number = "55120098770\(i)" }
        desk.change { _ in l }
        // Picked up on one parcel leaves the other one of the order alone.
        desk.say("p1", Parcel.picked)
        #expect(desk.all.map(\.state) == [Parcel.picked, Parcel.waiting, Parcel.waiting] && app.store.shopPage(for: f.id)?.receivedAt == nil); desk.back("p1")
        let undo = try #require(app.shop.markReceived(f))
        #expect(desk.all.map(\.state) == [Parcel.picked, Parcel.picked, Parcel.waiting])
        undo()
        #expect(desk.all.map(\.state) == [Parcel.waiting, Parcel.waiting, Parcel.waiting] && app.store.shopPage(for: f.id)?.receivedAt == nil)
        app.shop.markReceived(f)
        let back = try #require(app.shop.notHere(f))
        #expect(desk.all.map(\.state) == [Parcel.waiting, Parcel.waiting, Parcel.waiting] && app.store.shopPage(for: f.id)?.receivedAt == nil)
        back()
        #expect(desk.all.map(\.state) == [Parcel.picked, Parcel.picked, Parcel.waiting] && app.store.shopPage(for: f.id)?.receivedAt != nil)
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

    private func multi(_ name: String) throws -> JSON { try #require(doc["multi"]?.items?.first { text($0, "name").hasPrefix(name) }) }

    @Test func oneMailWithSeveralParcelsCreatesEachRowOnce() async throws {
        let cases = try #require(doc["multi"]?.items)
        #expect(cases.count == 5)
        for c in cases {
            let n = text(c, "name"), m = mail(text(c, "raw")), row = FolderWork.row(box(), m), answer = try #require(c["answer"])
            let asked = Asked(Data(base64Encoded: text(c, "fetch")))
            desk.change { _ in [] }
            desk.fetch = { u, _ in await asked.get(u) }
            let orders = (c["orders"]?.items ?? []).map { ParcelDesk.Order(id: "77", number: text($0, "number"), parcel: text($0, "parcel"), shop: text($0, "shop")) }
            await desk.take(box(), m, row, answer, orders, services)
            let first = desk.all, firstIds = first.map(\.id)
            let want = try #require(c["want"]?.items)
            #expect(first.count == want.count, "\(n)")
            if c["asked"] != nil { #expect(await asked.urls == c["asked"]?.items?.compactMap(\.text), "\(n)") }
            for (w, p) in zip(want, first) {
                for f in w.fields ?? [] {
                    switch f.key {
                    case "number": #expect(p.number == f.value.text, "\(n)")
                    case "shop": #expect(p.shop == f.value.text, "\(n)")
                    case "day": #expect(p.until.day == f.value.text, "\(n)")
                    case "order": #expect(p.order == (f.value.flag == true ? "77" : ""), "\(n)")
                    case "trust": #expect(p.trust == f.value.text, "\(n)")
                    case "code": #expect((desk.picture(p).flatMap(ParcelCode.read)?.value ?? "") == f.value.text, "\(n)")
                    case "link": #expect((!p.link.isEmpty) == f.value.flag, "\(n)")
                    case "state": #expect(p.state == f.value.text, "\(n)")
                    default: Issue.record("unknown \(f.key)")
                    }
                }
            }
            // Re-reading the same mail leaves the same rows with one mail entry each.
            await desk.take(box(), m, row, answer, orders, services)
            #expect(desk.all.map(\.id) == firstIds && desk.all.allSatisfy { $0.mails.count == 1 }, "\(n)")
        }
    }

    @Test func twoParcelsReadThroughLookStayTwoOnReminder() async throws {
        let c = try multi("two parcels in one mail"), answer = try json(c["answer"])
        var asks = 0, mails = [mail(text(c, "raw"))], said = answer
        let server = Server(mails)
        desk.boxes = [(box(), server)]
        desk.ask = { _, _ in asks += 1; return said }
        await desk.look(services: services); await desk.look(services: services)
        #expect(desk.all.map(\.number) == ["551200987705", "551200987799"] && asks == 1)
        #expect(!desk.all[0].picture.isEmpty && desk.all[1].picture.isEmpty)
        let reminder = text(c, "raw").replacing("<multi1@", with: "<multi1r@").replacing("10 Kalendertage", with: "5 Kalendertage")
        said = answer.replacing("10 Kalendertage", with: "5 Kalendertage").replacing(#/"count": ?10/#, with: "\"count\":5")
        mails.append(mail(reminder, 2))
        server.state.withLock { $0.mails = mails }
        await desk.look(services: services)
        #expect(asks == 2 && desk.all.map(\.number) == ["551200987705", "551200987799"])
        #expect(desk.all[0].until.day == Self.later("2027-01-13") && !desk.all[0].picture.isEmpty)
        #expect(desk.all[1].until.day == Self.later("2027-01-11") && desk.all[1].mails.count == 2)
    }

    @Test func mixedWaitingAndBackAnswerRunsCheckWithoutClosingEither() async throws {
        let text = "Parcel 551200987705 is ready at Corner News. Parcel 551200987799 went back to sender."
        let mixed = #"{"parcels":[{"waits":"yes","words":"is ready at Corner News","number":"551200987705","place":{"name":"Corner News"}},{"waits":"back","words":"went back to sender","number":"551200987799"}]}"#
        let singleBack = #"{"parcels":[{"waits":"back","words":"went back to sender","number":"551200987799"}]}"#
        let singleYes = #"{"parcels":[{"waits":"yes","words":"is ready at Corner News","number":"551200987705","place":{"name":"Corner News"}}]}"#
        func run(_ replies: String...) async throws -> (JSON?, Bool) {
            var left = replies
            let out = try await ParcelDesk.answer(text, "in") { _, _ in left.removeFirst() }
            #expect(left.isEmpty)
            return out
        }
        #expect(!(try await run(mixed, #"{"now":"back","words":"went back to sender"}"#)).1)
        #expect(!(try await run(mixed, #"{"now":"other","words":"not in mail"}"#)).1)
        #expect((try await run(singleBack, #"{"now":"back","words":"went back to sender"}"#)).1)
        let reopened = try await run(singleBack, #"{"now":"waits","words":"is ready at Corner News"}"#, singleYes)
        let reopenedData = try #require(reopened.0)
        #expect(!reopened.1 && ParcelRead.waits(reopenedData))
    }
}
