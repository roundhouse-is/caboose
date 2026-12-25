import CoreLocation
import Foundation
import OSLog
import Testing
import UserNotifications
@testable import Caboose

/// From the folder in the store to "Leave by" in the notice that iOS has, with an address lookup and a travel service of the test. Apple Maps is
/// never asked. Invented data.
@MainActor @Suite(.serialized) final class LeaveNoticeTests {
    let kept = KeptNotices(), before = Notices.center, defaults = UserDefaults(suiteName: "leave-\(UUID().uuidString)")!, store: Store, zone = TimeZone.current
    var app: AppModel, router: Router
    private final class Service { var asked: [(from: Spot, to: Spot, due: Date, by: Leave.By)] = [], says: LeaveDesk.Reply = .found(minutes: 24, before: 27), reads = 0 }
    private let service = Service(), flag = Flag()
    private final class Flag { var value = false }
    private static let places = ["4 Harbour Road, Selvhaven": Spot(lat: 54.32, lon: 10.14), "1 Quay Lane, Selvhaven": Spot(lat: 54.336, lon: 10.14), "7 Elm Street": Spot(lat: 54.60, lon: 10.14)]

    init() async throws {
        Notices.center = kept; store = try Store.temporary()
        app = AppModel(store: store, defaults: defaults); router = Router(app)
        start()
        await RunBell.plan([], keep: [])
    }
    isolated deinit { Notices.center = before }
    /// The app starts anew on what is kept.
    private func start() {
        app = AppModel(store: store, defaults: defaults, lock: AppLock(evaluate: { _ in true }, canEvaluate: { true }))
        app.lock.isOn = { [flag] in flag.value }
        app.settings.servers = [ModelServer(url: "http://127.0.0.1:1", name: "Example AI")]
        app.position.coords = { Self.places[$0].map { Located(spot: $0) } }
        app.position.allowed = { false }; app.position.undecided = { true }
        app.position.now = { [service] in service.reads += 1; throw WhereTool.none }
        app.leave.live = true
        app.leave.eta = { [service] a, b, d, by in service.asked.append((a, b, d, by)); return service.says }
        router = Router(app); router.takeWishes()
    }

    private func at(_ t: String) -> Date { When.date("2027-03-16T\(t)", zone: zone)! }
    private let car = Leg(type: Leg.car, name: "Kestrel Cars", booking: "KC-7719", from: TripSpot(name: "Kestrel Cars", address: "4 Harbour Road, Selvhaven"), end: "2027-03-20T17:00")
    private let hotel = Leg(type: Leg.stay, name: "Hotel Brygga", from: TripSpot(name: "Hotel Brygga", address: "1 Quay Lane, Selvhaven"), end: "2027-03-18T11:00")
    private func folder(_ name: String = "Selvhaven in March", _ kind: String = Folder.tripKind) -> Folder {
        let f = Folder(name: name, at: at("00:00") - 9 * 86_400)
        f.state = .kept; f.kindName = kind; f.said = Folder.none
        store.context.insert(f); store.number(f)
        var m = FolderMail()
        m.id = f.numbered(); m.sender = "bookings@kestrel.example"; m.subject = "Booking"; m.at = at("00:00") - 9 * 86_400; m.text = "Your booking KC-7719."; m.place = .inside; m.read = true; m.readAt = m.at
        f.mails = [m]
        return f
    }
    private func entry(_ f: Folder, _ words: String, _ value: String, _ leg: Leg) -> FolderEntry {
        FolderEntry(id: f.numbered(), kind: .plan, words: words, value: value, quote: words, mail: f.mails[0].id, at: at("00:00") - 9 * 86_400, plan: leg.text)
    }
    @discardableResult private func trip(stay: Bool = true) throws -> Folder {
        let f = folder()
        f.entries = (stay ? [entry(f, "Hotel", "2027-03-15T15:00", hotel)] : []) + [entry(f, "Rental car", "2027-03-16T11:30", car)]
        try store.context.save()
        return f
    }
    /// iOS shows by itself what is due until `t`. Then Caboose looks, and learns what it lacks.
    @discardableResult private func goes(to t: String) async -> [UNNotificationRequest] {
        let rang = kept.ring(until: at(t)).filter { $0.identifier.hasPrefix(AheadBell.front) }
        app.folders.now = { [clock = at(t)] in clock }
        await PlannedNotices.fit()
        await app.leave.work?.value
        return rang
    }
    private func waits() -> [String] {
        kept.waiting.filter { $0.identifier.hasPrefix(AheadBell.front + "go") }.compactMap { r in (r.trigger as? UNCalendarNotificationTrigger).flatMap { Calendar.current.date(from: $0.dateComponents) } }.sorted().map { String(Moment($0, zone).iso.suffix(5)) }
    }
    private func card(_ f: Folder, _ t: String) throws -> MomentCard.Card {
        let s = FolderState(f.mails, f.entries, zone: zone)
        let trip = try #require(FolderTrip.of(s, zone, least: 1))
        return try #require(MomentCard.of(trip, AgreementTerms.of(s.given, mails: s.mails, zone: zone), now: at(t), today: Day(at(t), zone)))
    }
    private func stands(_ spot: Spot, _ t: String) { app.position.allowed = { true }; app.position.undecided = { false }; app.position.now = { [service] in service.reads += 1; return .init(at: Fix(spot: spot, within: 12, age: 0)) }; app.folders.now = { [clock = at(t)] in clock } }

    @Test func aStoredTripAsksOnceAndPlansTheNoticeWithTheTimeToLeave() async throws {
        let f = try trip()
        await goes(to: "08:00")
        #expect(service.asked.count == 1 && service.asked.first?.from == Spot(lat: 54.336, lon: 10.14) && service.asked.first?.to == Spot(lat: 54.32, lon: 10.14) && service.asked.first?.due == at("11:20") && service.asked.first?.by == .transit)
        #expect(waits().first == "10:30")
        // From here on Caboose is closed: only iOS acts.
        let go = try #require(kept.ring(until: at("10:30")).last)
        #expect(go.content.title == "Pick-up at 11:30", "a locked iPhone shows this line and not the start or the place")
        #expect(go.content.body == "Leave by 10:53. 24 min by public transport from Hotel Brygga. Kestrel Cars, 4 Harbour Road, Selvhaven. Booking KC-7719.")
        #expect(AheadBell.kinds.first { $0.identifier == go.content.categoryIdentifier }?.hiddenPreviewsBodyPlaceholder == "Unlock to see where")
        #expect(AheadBell.Info(go.content.userInfo).to.contains("mode=transit"))
        #expect(app.leave.plan(f, try card(f, "10:00"), at("10:00"))?.about == false)
    }

    @Test func aLongWayBringsTheNoticeSooner() async throws {
        try trip(); service.says = .found(minutes: 110, before: 120)
        await goes(to: "08:00")
        #expect(waits().first == "09:10")
        #expect(await goes(to: "09:10").last?.content.body.hasPrefix("Leave by 09:20. 1 h 50 min by public transport from Hotel Brygga.") == true)
    }

    @Test func oneRequestAlsoAfterAStartInTwoFoldersAndInTwoLooks() async throws {
        try trip(); try trip(); service.says = .nothing
        app.folders.now = { [clock = at("08:00")] in clock }
        async let a: Void = PlannedNotices.fit(), b: Void = PlannedNotices.fit()
        _ = await (a, b); await app.leave.work?.value
        #expect(service.asked.count == 1)
        start(); await goes(to: "08:30"); await goes(to: "10:00")
        #expect(service.asked.count == 1, "there is no way for it, so it is not asked again")
        #expect(waits().first == "10:30", "the estimate")
        #expect(await goes(to: "10:30").last?.content.body.hasPrefix("Leave by 11:00. About 20 min by public transport from Hotel Brygga.") == true)
    }

    @Test func aTapAsksAgainButNotTwiceInTenMinutes() async throws {
        let f = try trip(), c = try card(f, "08:40")
        await goes(to: "08:40"); #expect(service.asked.count == 1)
        app.folders.now = { [clock = at("08:45")] in clock }; await app.leave.choose(f, c, .foot)
        #expect(service.asked.count == 1 && app.leave.plan(f, c, at("08:45")).map { Leave.way($0, zone) } == "About 45 min on foot from Hotel Brygga")
        app.folders.now = { [clock = at("08:51")] in clock }; await app.leave.ask(f, c)
        #expect(service.asked.count == 2 && service.asked.last?.by == .foot)
    }

    @Test func aNewTravelTimeAfterTheNoticeDoesNotRingTwice() async throws {
        let f = try trip(); service.says = .found(minutes: 110, before: 110)
        await goes(to: "08:00"); #expect(waits().first == "09:20")
        #expect(await goes(to: "09:20").count == 1)
        service.says = .found(minutes: 20, before: 20)
        let posted = kept.posted.count
        app.folders.now = { [clock = at("09:40")] in clock }; await app.leave.ask(f, try card(f, "09:40"))
        await goes(to: "09:41")
        #expect(kept.posted.count == posted + 1 && kept.posted.last?.content.body.hasPrefix("Leave by 11:00. 20 min") == true && kept.posted.last?.content.sound == nil, "it says the new time without a sound")
        #expect(waits().first != "10:30"); kept.dropAllShown()
        await goes(to: "10:30"); #expect(kept.posted.count == posted + 1 && !kept.showing.contains { $0.hasPrefix(AheadBell.front + "go") })
    }

    @Test func withoutAStartItIsTheNoticeOfBeforeAndTheQuestionComesOnce() async throws {
        let f = try trip(stay: false), c = try card(f, "08:00")
        await goes(to: "08:00")
        #expect(service.asked.isEmpty && waits().first == "10:30" && service.reads == 0)
        #expect(await goes(to: "10:30").last?.content.body == "Kestrel Cars, 4 Harbour Road, Selvhaven. Booking KC-7719.")
        #expect(app.leave.wants(f, c, at("10:30"))); app.leave.answered(); start()
        #expect(!app.leave.wants(f, c, at("10:30")), "Not now is final")
    }
    @Test func aKnownStayNeedsNoQuestion() async throws {
        let f = try trip(); await goes(to: "09:00")
        #expect(!app.leave.wants(f, try card(f, "09:00"), at("09:00")))
        await app.leave.look(f, try card(f, "09:00")); #expect(service.reads == 0, "it is not allowed, so it is not read")
    }
    /// At the hotel a look finds nothing new, else the card on the screen would begin again and again.
    @Test func aLookAtTheHotelEnds() async throws {
        let f = try trip(); await goes(to: "09:00"); stands(Spot(lat: 54.336, lon: 10.14), "09:00")
        let c = try card(f, "09:00")
        await app.leave.look(f, c); await app.leave.work?.value; let news = app.leave.news, reads = service.reads
        for _ in 0..<3 { await app.leave.look(f, c) }
        #expect(app.leave.news == news && service.reads == reads && reads == 1)
        // A place that iOS had for a while is read again, and is no news either.
        app.position.now = { [service] in service.reads += 1; return .init(at: Fix(spot: Spot(lat: 54.336, lon: 10.14), within: 12, age: 1_200)) }; app.folders.now = { [clock = at("09:15")] in clock }
        await app.leave.look(f, c); let later = app.leave.news
        for _ in 0..<3 { await app.leave.look(f, c) }
        #expect(app.leave.news == later && service.reads == reads + 1)
    }
    /// An answer is for the place it was asked from: from another one there is an estimate, and Apple Maps is asked anew.
    @Test func whoMovedIsNotToldTheTravelTimeOfBefore() async throws {
        let f = try trip(stay: false)
        func way(_ t: String) throws -> String? { app.leave.plan(f, try card(f, t), at(t)).map { Leave.way($0, zone, at(t)) } }
        await goes(to: "08:38"); stands(Spot(lat: 54.35, lon: 10.14), "08:38"); await app.leave.look(f, try card(f, "08:38")); await goes(to: "08:40")
        #expect(service.asked.map(\.from.lat) == [54.35]); #expect(try way("08:41") == "24 min by public transport from where you are")
        // As far away as before, and on the other side of it.
        stands(Spot(lat: 54.29, lon: 10.14), "08:55"); await app.leave.look(f, try card(f, "08:55"))
        #expect(try way("08:55") == "About 30 min by public transport from where you are")
        await goes(to: "08:56"); #expect(service.asked.map(\.from.lat) == [54.35, 54.29]); #expect(try way("08:56") == "24 min by public transport from where you are")
        stands(Spot(lat: 54.2901, lon: 10.14), "09:07"); await app.leave.look(f, try card(f, "09:07"))
        #expect(try way("09:07") == "24 min by public transport from where you are", "a new look at the same place")
    }
    @Test func whoIsThereIsNotSentOff() async throws {
        let f = try trip(); service.says = .failed
        await goes(to: "10:20"); stands(Spot(lat: 54.3203, lon: 10.1402), "10:21")
        await app.leave.look(f, try card(f, "10:21"))
        #expect(app.leave.plan(f, try card(f, "10:21"), at("10:21"))?.there == true)
        await goes(to: "10:22")
        #expect(await goes(to: "10:30").last?.content.body.hasPrefix("You are there. Kestrel Cars") == true)
    }

    /// A trip with more places than the iPhone keeps: the page ends its work, asks for none twice while it is open, and knows them all.
    @Test func eachAddressIsLookedUpOnceForAVisit() async throws {
        let all = (1...75).map { "\($0) Harbour Road, Selvhaven" }, tried = LeaveDesk.Tried()
        var asked: [String] = [], spots: Set<String> = []
        app.position.coords = { a in
            asked.append(a)
            if asked.count > 200 { withUnsafeCurrentTask { $0?.cancel() } }
            return a.hasPrefix("7 ") ? nil : Located(spot: Spot(lat: 54.3, lon: 10.1), zone: "Europe/Berlin")
        }
        for _ in 0..<2 { await app.leave.locate(all, tried) { spots.formUnion($0.spots.keys) } }
        #expect(asked == all, "\(asked.count) lookups")
        #expect(spots == Set(all).subtracting(["7 Harbour Road, Selvhaven"]))
    }

    /// A place that an older version looked up has no zone. The page asks for it, and keeps the place while there is no answer.
    @Test func aPlaceOfBeforeGetsItsZone() async throws {
        let a = "4 Harbour Road, Selvhaven"
        defaults.set(Data(#"{"kept":{},"spots":{"\#(a)":{"at":1,"lat":54.32,"lon":10.14}},"asked":false,"tries":{},"none":[]}"#.utf8), forKey: "leave")
        app.position.coords = { _ in nil }
        await app.leave.locate([a], .init()) { _ in }
        #expect(app.leave.known().spots[a] == Spot(lat: 54.32, lon: 10.14) && app.leave.known().zones[a] == nil)
        app.position.coords = { _ in Located(spot: Spot(lat: 54.32, lon: 10.14), zone: "Europe/Berlin") }
        await app.leave.locate([a], .init()) { _ in }
        #expect(app.leave.known().zones[a] == "Europe/Berlin")
    }

    /// The position 47.123456, 8.654321 goes to the travel service to 100 m, and is in no log, no file, no notice and no prompt.
    @Test func aPositionIsFoundNowhereElse() async throws {
        let from = Date.now, f = try trip(stay: false)
        app.position.coords = { _ in Located(spot: Spot(lat: 47.2, lon: 8.7)) }
        await goes(to: "08:38"); stands(Spot(lat: 47.123456, lon: 8.654321), "08:38")
        await app.leave.look(f, try card(f, "08:38")); #expect(service.reads == 1)
        await app.leave.look(f, try card(f, "08:38")); #expect(service.reads == 1, "at most once in ten minutes")
        await goes(to: "08:40"); try store.context.save()
        #expect(service.asked.last?.from == Spot(lat: 47.123, lon: 8.654))
        let go = try #require(await goes(to: "10:30").last)
        #expect(go.content.body.hasPrefix("Leave by 10:53. About 24 min by public transport from where you were at 08:38."))
        let w = FolderWhole(f, zone: zone), logs = try OSLogStore(scope: .currentProcessIdentifier)
        var all = ["log": try logs.getEntries(at: logs.position(date: from)).map(\.composedMessage).joined(separator: "\n"), "defaults": "\(defaults.dictionaryRepresentation().mapValues { ($0 as? Data).map { String(decoding: $0, as: UTF8.self) } ?? "\($0)" })",
                   "notices": (kept.waiting + kept.posted + [go]).map { "\($0.content.title) \($0.content.body) \($0.content.userInfo)" }.joined(), "prompt": FolderAsk.card(w, room: 8_000) + FolderAsk.page(w, room: 8_000)]
        for u in files() { if let d = try? Data(contentsOf: u) { all[u.lastPathComponent] = String(decoding: d, as: UTF8.self) } }
        #expect(all["defaults"]?.contains("\"leave\"") == true || defaults.data(forKey: "leave") != nil)
        for (name, text) in all { for p in ["47.12", "8.654", "8.65"] { #expect(!text.contains(p), "\(p) in \(name)") } }
    }

    private func files() -> [URL] { (FileManager.default.enumerator(at: store.home, includingPropertiesForKeys: nil)?.allObjects ?? []).compactMap { $0 as? URL } }

    @Test func anAppointmentOfALockedFolderKeepsItsPlaceToItself() async throws {
        let t = folder(); t.entries = [entry(t, "Hotel", "2027-03-15T15:00", hotel)]; flag.value = true; service.says = .failed
        let f = folder("Your health", Folder.healthKind)
        var e = FolderEntry(id: f.numbered(), kind: .appointment, words: "Blood test with Dr. Linde", value: "2027-03-16T11:20", quote: "x", mail: 1, at: at("00:00") - 9 * 86_400)
        e.place = TripPlace(); e.place?.at = "Praxis Linde"; e.place?.address = "7 Elm Street"
        f.entries = [e]; try store.context.save()
        await goes(to: "08:00")
        let first = try #require(waits().first), go = try #require(await goes(to: first).last)
        #expect(go.content.title == "Appointment, 11:20" && go.content.body == "Open it to read more.")
        #expect(Moment((go.trigger as? UNCalendarNotificationTrigger).flatMap { Calendar.current.date(from: $0.dateComponents) } ?? .now, zone).iso.suffix(5) < "10:20", "the way moves the time and says nothing")
        #expect(AheadBell.Info(go.content.userInfo).to.isEmpty)
        app.near.phone.location = { .exact }; let hidden = try #require(app.folders.moments().first { $0.hidden }); await app.leave.follow(f, hidden.card)
        #expect(kept.waiting.last { $0.identifier.hasPrefix(AheadBell.arrived) }?.content.body == "")
        // One that was set while the lock was off says nothing more either, once it is on.
        flag.value = false; await app.leave.follow(f, hidden.card); #expect(kept.waiting.last { $0.identifier.hasPrefix(AheadBell.arrived) }?.content.body.contains("Praxis Linde") == true)
        flag.value = true; await goes(to: "10:21"); let there = kept.waiting.filter { $0.identifier.hasPrefix(AheadBell.arrived) }
        #expect(there.count == 1 && there[0].content.body == "" && there[0].trigger is UNLocationNotificationTrigger)
        // Once iOS showed it, only one that names the practice goes.
        let shown = kept.waiting.filter { $0.identifier.hasPrefix(AheadBell.arrived) }.map(\.identifier) + ["arrived:there:" + hidden.key]
        for id in shown { _ = await kept.add(UNNotificationRequest(identifier: id, content: UNNotificationContent(), trigger: nil)) }
        await goes(to: "10:22"); #expect(kept.showing.filter { $0.hasPrefix(AheadBell.arrived) } == [shown[0]])
        _ = app.folders.closed(f, hidden.card); await goes(to: "10:23"); #expect(!kept.showing.contains { $0.hasPrefix(AheadBell.arrived) })
    }

    @Test func iosSaysWhenThePersonIsThereAndNothingIsMarkedDone() async throws {
        let f = try trip(), was = f.entries, c = try card(f, "10:40")
        await goes(to: "10:40")
        app.near.phone.location = { .approximate }; await app.leave.follow(f, c); #expect(!kept.waiting.contains { $0.identifier.hasPrefix(AheadBell.arrived) })
        app.near.phone.location = { .exact }; await app.leave.follow(f, c); await app.leave.follow(f, c)
        let there = kept.waiting.filter { $0.identifier.hasPrefix(AheadBell.arrived) }, around = (there.first?.trigger as? UNLocationNotificationTrigger)?.region as? CLCircularRegion
        #expect(there.count == 1 && around?.radius == 200 && around?.center.latitude == 54.32 && around?.notifyOnEntry == true && around?.notifyOnExit == false && there[0].trigger?.repeats == false)
        #expect(there.first?.content.title == "You are there" && there.first?.content.body == "Kestrel Cars, 4 Harbour Road, Selvhaven. Booking KC-7719.")
        await goes(to: "10:41"); #expect(kept.waiting.contains { $0.identifier.hasPrefix(AheadBell.arrived) } && f.entries == was, "it waits, and nothing is marked")
        _ = app.folders.closed(f, c); await goes(to: "10:42")
        #expect(!kept.waiting.contains { $0.identifier.hasPrefix(AheadBell.arrived) }, "picked up, so iOS watches no longer")
    }
    /// It is over two hours after Directions, and half an hour after the booking began.
    @Test(arguments: [("08:00", "09:59", "10:01"), ("11:00", "11:59", "12:01")]) func iosDoesNotWatchForLong(_ from: String, _ still: String, _ over: String) async throws {
        let f = try trip(), c = try card(f, "08:00")
        await goes(to: from); app.near.phone.location = { .exact }; await app.leave.follow(f, c)
        func waits() -> Bool { kept.waiting.contains { $0.identifier.hasPrefix(AheadBell.arrived) } }
        await goes(to: still); #expect(waits())
        await goes(to: over); #expect(!waits())
        if from == "11:00" { await app.leave.follow(f, c); #expect(!waits(), "nor is it begun then") }
    }
}
