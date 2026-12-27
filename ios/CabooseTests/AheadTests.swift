import Foundation
import SwiftUI
import Testing
import UserNotifications
@testable import Caboose

/// The two notices about bookings and the closings, in ahead.json, which the Android app reads too.
struct AheadTests {
    private func all(_ o: JSON, _ k: String) -> [String] { (o[k]?.items ?? []).compactMap(\.text) }
    private func s(_ o: JSON, _ k: String) -> String { o[k]?.text ?? "" }
    private func cases() throws -> [JSON] { try #require(try vectors("ahead")["cases"]?.items) }
    /// The rows of a case. What the person said has no mail, and the time of its word is in milliseconds.
    private func rows(_ c: JSON) -> [FolderEntry] {
        (c["entries"]?.items ?? []).map { o in
            var e = vectorEntry(o)
            e.doubt = o["doubt"]?.text.flatMap { .init(rawValue: $0) }
            if e.kind == .closed {
                e.mail = 0; e.message = UUID(); e.fix = .mine; e.at = Date(milliseconds: Int(o["at"]?.double ?? 0)); e.fixed = e.at
                if let text = o["plan"]?.text { e.plan = text }
            }
            return e
        }
    }

    @Test func aBirthdayIsNamedTheEveningBefore() throws {
        let b = try #require(try vectors("ahead")["birthdays"]), zone = try #require(TimeZone(identifier: s(b, "zone"))), blank = FolderEntry(kind: .date, quote: "", mail: 0, at: .distantPast)
        let list = Ahead.birthdays(try (b["birthdays"]?.items ?? []).map { People.Birthday(entry: Int($0["entry"]?.double ?? 0), who: blank, name: "", day: try #require(Day(s($0, "day"))), title: s($0, "title"), from: s($0, "from")) }, folder: nil, zone)
        for l in b["looks"]?.items ?? [] {
            let now = try #require(When.date(s(l, "now"), zone: zone)), named = Set(list.map(\.key).filter { k in all(l, "named").contains { k.hasPrefix($0) } })
            func same(_ k: String, _ got: Ahead.Say?) {
                guard let want = l.fields?.first(where: { $0.key == k })?.value else { return }
                #expect(got.map { [$0.title, $0.text, $0.locked, $0.lockedText] } == (want.fields == nil ? nil : ["title", "text", "locked", "lockedText"].map { s(want, $0) }), "\(s(l, "now")) \(k)")
            }
            same("evening", Ahead.eveningOf(list, Day(now, zone).plus(days: 1), zone)); same("today", Ahead.morning(list, now, zone, named: named, said: [], gone: [])); same("go", Ahead.go(list, now, zone))
            if l["next"] != nil { #expect(Ahead.next(list, now, zone, said: [], named: named).map { Moment($0, zone).iso } ?? "" == s(l, "next")) }
        }
    }

    @Test func eachLookGivesTheNoticesOfItsTime() throws {
        let cases = try cases()
        #expect(cases.count == 34)
        for c in cases {
            let zone = try #require(TimeZone(identifier: s(c, "zone"))), state = FolderState([], rows(c), zone: zone)
            let list = Ahead.of(state, zone, cards: Set(all(c, "cards")), ended: Set(all(c, "ended")), hidden: c["hidden"]?.flag == true)
            for l in c["looks"]?.items ?? [] {
                let now = try #require(When.date(s(l, "now"), zone: zone)), today = Day(now, zone), at = "\(s(c, "id")) \(s(l, "now"))"
                func same(_ k: String, _ got: Ahead.Say?) {
                    guard let want = l.fields?.first(where: { $0.key == k })?.value else { return }
                    guard want.fields != nil else { #expect(got == nil, "\(at) \(k): \(got?.title ?? "")"); return }
                    #expect(got.map { [$0.title, $0.text, $0.locked, $0.lockedText] } == ["title", "text", "locked", "lockedText"].map { s(want, $0) }, "\(at) \(k)")
                    if let q = want["quiet"]?.flag { #expect(got?.quiet == q, "\(at) \(k) quiet") }
                    if let u = want["until"]?.text { #expect(got?.until == When.date(u, zone: zone), "\(at) \(k) until") }
                    if let lead = want["lead"]?.text { #expect(got?.lead == lead, "\(at) \(k) lead") }
                }
                same("evening", Ahead.eveningOf(list, today.plus(days: 1), zone))
                func keys(_ k: String) -> Set<String> { Set(list.map(\.key).filter { key in all(l, k).contains { key.hasPrefix($0) } }) }
                same("go", Ahead.go(list, now, zone, gone: keys("gone"), said: keys("said"), named: keys("named")))
                same("today", Ahead.morning(list, now, zone, named: keys("named"), said: keys("said"), gone: keys("gone")))
                if l["next"] != nil { #expect(Ahead.next(list, now, zone, said: keys("said"), named: keys("named")).map { Moment($0, zone).iso } ?? "" == s(l, "next"), "\(at) next") }
                let trip = FolderTrip.of(state, zone, least: 1), terms = AgreementTerms.of(state.given, mails: [], zone: zone)
                if l["card"] != nil { #expect(MomentCard.of(try #require(trip), terms, now: now, today: today)?.title ?? "" == s(l, "card"), "\(at) card") }
                if l["after"] != nil { #expect(MomentCard.of(try #require(trip), terms, now: now, today: today)?.after ?? "" == s(l, "after"), "\(at) after") }
                if l["fuel"] != nil { #expect(MomentCard.of(try #require(trip), terms, now: now, today: today)?.fuel == s(l, "fuel"), "\(at) fuel") }
                if l["earlier"] != nil { #expect(MomentCard.earlier(try #require(trip), terms, now: now, today: today).map(\.title) == all(l, "earlier"), "\(at) earlier") }
            }
        }
    }

    /// What the person closed is no news for the model: the list that goes with a reading is the same as before.
    @Test func aClosingChangesNoPromptAndNoSentence() throws {
        let c = try #require(try cases().first { s($0, "id") == "picked-up-at-the-desk" }), list = rows(c), before = list.filter { $0.kind != .closed }, zone = try #require(TimeZone(identifier: "Europe/Berlin"))
        #expect(before.count < list.count)
        #expect(FolderRead.known(list) == FolderRead.known(before))
        #expect(FolderState([], list, zone: zone).timeline.map(\.id) == FolderState([], before, zone: zone).timeline.map(\.id))
        #expect(FolderState.settle(list, [], zone: zone) == list, "a reading drops nothing the person said")
    }

    /// A visit has only the clock of its mail, so a landing in another zone does not make it news.
    @Test func aVisitKeepsItsNameInEveryZone() throws {
        let row = FolderEntry(id: 1, kind: .appointment, words: "Blood test", value: "2027-03-16T09:20", quote: "x", mail: 1, at: .now)
        let keys = try ["Europe/Berlin", "Europe/Lisbon"].map { id in let z = try #require(TimeZone(identifier: id)); return Ahead.of(FolderState([], [row], zone: z), z).map(\.key) }
        #expect(keys[0].count == 1 && keys[0] == keys[1])
    }

    /// The time to go is an instant: the iPhone rings then in every time zone. The evening keeps the clock of the iPhone.
    @Test func theTimeToGoIsPlannedAsAnInstant() throws {
        let berlin = try #require(TimeZone(identifier: "Europe/Berlin")), at = try #require(When.date("2027-03-17T19:45", zone: berlin))
        var p = Planned(id: AheadBell.front + "go:1", at: at, content: .init())
        #expect((p.request.trigger as? UNCalendarNotificationTrigger)?.dateComponents.timeZone == nil)
        p.zone = TimeZone(identifier: "Asia/Tokyo")
        let parts = try #require((p.request.trigger as? UNCalendarNotificationTrigger)?.dateComponents)
        #expect(parts.timeZone == p.zone && parts.day == 18 && parts.hour == 3 && Calendar.current.date(from: parts) == at)
    }
}

/// From the folder in the store to the notice that iOS shows, locked and unlocked. No mailbox is set up and no server can be reached, and none
/// is needed. The clock of these tests is the one of the iPhone. Invented data.
@MainActor @Suite(.serialized) final class AheadNoticeTests {
    let kept = KeptNotices(), before = Notices.center, app: AppModel, router: Router, zone = TimeZone.current
    private final class Flag { var value = false }
    private let flag = Flag()
    init() async throws {
        Notices.center = kept
        // The lock of the iPhone is there. Each test says if it is on.
        app = AppModel(store: try Store.temporary(), defaults: UserDefaults(suiteName: "ahead-\(UUID().uuidString)")!, lock: AppLock(evaluate: { _ in true }, canEvaluate: { true }))
        app.lock.isOn = { [flag] in flag.value }
        app.settings.servers = [ModelServer(url: "http://127.0.0.1:1", name: "Example AI")]
        router = Router(app)
        router.takeWishes()
        await RunBell.plan([], keep: [])
    }
    isolated deinit { Notices.center = before }

    private func at(_ t: String) -> Date { When.date(t, zone: zone)! }
    private let car = Leg(type: Leg.car, name: "Kestrel Cars", booking: "KC-7719", from: TripSpot(name: "Kestrel Cars", address: "4 Harbour Road, Selvhaven"), end: "2027-03-20T17:00")
    /// The trip of the tests: a car from Tuesday 11:30 to Saturday 17:00, read from mail 1.
    private func trip(_ told: FolderTold = FolderTold()) throws -> Folder {
        let f = try folder("Selvhaven in March", Folder.tripKind)
        f.told = told
        f.entries = [entry(f, .plan, "Rental car", "2027-03-16T11:30", car)]
        try app.store.context.save()
        return f
    }
    private func folder(_ name: String, _ kind: String) throws -> Folder {
        let f = Folder(name: name, at: at("2027-03-01T10:00"))
        f.state = .kept; f.kindName = kind; f.said = Folder.none
        app.store.context.insert(f); app.store.number(f)
        f.mails = [mail(f)]
        return f
    }
    private func mail(_ f: Folder, _ later: Double = 0) -> FolderMail {
        var m = FolderMail()
        m.id = f.numbered(); m.sender = "bookings@kestrel.example"; m.name = "Kestrel Cars"; m.subject = "Booking"; m.at = at("2027-03-01T09:00") + later
        m.text = "Your booking KC-7719. The door code is 4471#."; m.place = .inside; m.read = true; m.readAt = m.at
        return m
    }
    private func entry(_ f: Folder, _ kind: FolderEntry.Kind, _ words: String, _ value: String, _ leg: Leg? = nil, later: Double = 0) -> FolderEntry {
        FolderEntry(id: f.numbered(), kind: kind, words: words, value: value, quote: words, mail: f.mails.first?.id ?? 1, at: at("2027-03-01T09:00") + later, plan: leg?.text)
    }
    /// The clock goes on to `t`: iOS shows by itself what is due, with Caboose closed, and gives it here. Then Caboose looks.
    @discardableResult private func goes(to t: String) async -> [UNNotificationRequest] {
        let rang = kept.ring(until: at(t)).filter { $0.identifier.hasPrefix(AheadBell.front) }
        app.folders.now = { [clock = at(t)] in clock }
        await PlannedNotices.fit()
        return rang
    }
    private func waits() -> [String] {
        kept.waiting.filter { $0.identifier.hasPrefix(AheadBell.front) }.compactMap { r in (r.trigger as? UNCalendarNotificationTrigger).flatMap { Calendar.current.date(from: $0.dateComponents) } }.sorted().map { Moment($0, zone).iso }
    }
    private var shown: [String] { kept.showing.filter { $0.hasPrefix(AheadBell.front) } }
    /// Title and text, then what stands in the place of the text while the iPhone is locked, then the buttons.
    private func words(_ r: UNNotificationRequest?) throws -> [String] {
        let r = try #require(r), kind = try #require(AheadBell.kinds.first { $0.identifier == r.content.categoryIdentifier })
        #expect(kind.options.contains(.hiddenPreviewsShowTitle) && kind.actions.allSatisfy { $0.options.contains(.authenticationRequired) })
        return [r.content.title, r.content.body, kind.hiddenPreviewsBodyPlaceholder] + kind.actions.map(\.title)
    }
    private func card(_ f: Folder, _ t: String) throws -> MomentCard.Card { try #require(try next(f, t)) }
    private func next(_ f: Folder, _ t: String) throws -> MomentCard.Card? {
        let s = FolderState(f.mails, f.entries, zone: zone), now = at(t)
        let trip = try #require(FolderTrip.of(s, zone, least: 1))
        return MomentCard.of(trip, AgreementTerms.of(s.given, mails: s.mails, zone: zone), now: now, today: Day(now, zone))
    }
    /// The pick-up is off the card at `t`, and the return comes up the day before it.
    private func returnWaits(_ f: Folder, _ t: String) throws -> Bool { try next(f, t) == nil && next(f, "2027-03-19T09:00")?.title == "Return the car" }
    private func tap(_ r: UNNotificationRequest?, _ act: String, _ t: String) async throws {
        let r = try #require(r)
        app.folders.now = { [clock = at(t)] in clock }
        await AheadBell.did(act, AheadBell.Info(r.content.userInfo), app)
        await PlannedNotices.fit()
    }

    private func seen(_ c: MomentCard.Card, _ t: String) { app.folders.now = { [clock = at(t)] in clock }; AheadBell.seen(c, app) }

    // MARK: The open page

    /// The waits of the clock of a page, which end when the test says so.
    @MainActor private final class Waits {
        private var held: [CheckedContinuation<Void, Never>] = []
        private(set) var all: [Double] = []
        func wait(_ s: Double) async throws { all.append(s); await withCheckedContinuation { held.append($0) }; try Task.checkCancellation() }
        func end() { let h = held; held = []; h.forEach { $0.resume() } }
    }
    private func open(_ f: Folder, _ waits: Waits) throws -> UIWindow {
        app.folders.wait = { try await waits.wait($0) }
        let scene = try #require(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first), window = UIWindow(windowScene: scene)
        window.rootViewController = UIHostingController(rootView: NavigationStack { FolderPage(id: f.id) }.environment(app).environment(router).environment(\.scenePhase, .active).modelContainer(app.store.container))
        window.makeKeyAndVisible()
        return window
    }
    private func comes(within s: Double = 20, _ it: () -> Bool) async throws -> Bool {
        let end = Date.now + s
        while !it() { if Date.now > end { return false }; try await Task.sleep(for: .milliseconds(20)) }
        return true
    }

    /// The title names the town for who may see it. While previews are hidden iOS shows neither, and says only what and when.
    @Test func aFlightNamesItsTownOnlyWherePreviewsAreShown() async throws {
        let f = try folder("Porto in March", Folder.tripKind)
        var leg = Leg(type: Leg.flight, number: "NV 0731", booking: "Q4RT7N", from: TripSpot(name: "Trondheim", code: "TRD", zone: zone.identifier), to: TripSpot(name: "Porto", code: "OPO"))
        leg.boards = "11:00"
        f.entries = [entry(f, .plan, "Flight", "2027-03-16", leg)]; try app.store.context.save()
        await goes(to: "2027-03-15T12:00")
        let eve = try #require(await goes(to: "2027-03-15T18:01").first), kind = try #require(AheadBell.kinds.first { $0.identifier == eve.content.categoryIdentifier })
        #expect(eve.content.title == "Tomorrow: flight to Porto" && eve.content.body.hasPrefix("Boarding 11:00 at Trondheim (TRD)."))
        #expect(kind.hiddenPreviewsBodyPlaceholder == "A flight tomorrow" && !kind.options.contains(.hiddenPreviewsShowTitle) && kind.options.contains(.customDismissAction))
        // The departure comes by mail after both notices: it stands in them, and nothing rings again.
        let go = await goes(to: "2027-03-16T08:05")
        #expect(go.count == 1)
        f.entries[0].value = "2027-03-16T11:40"; try app.store.context.save()
        let more = await goes(to: "2027-03-16T09:30")
        #expect(more.isEmpty && kept.showing.count { $0.hasPrefix(AheadBell.front + "go:") } == 1 && kept.posted.allSatisfy { $0.content.sound == nil }, "no second notice")
    }

    /// Nothing else is booked, so there is no card until the day before. The page is left open, and the iPhone sleeps.
    @Test(arguments: [true, false]) func aNoticeGoesOnlyWhenThePageShowsItsCard(stay: Bool) async throws {
        let f = try stay ? folder("Selvhaven in March", Folder.tripKind) : trip(), waits = Waits()
        if stay { f.entries = [entry(f, .plan, "Hotel", "2027-03-16T15:00", Leg(type: Leg.stay, name: "Casa Azulina", from: TripSpot(name: "Casa Azulina", address: "1 Quay Lane, Selvhaven"), end: "2027-03-20T17:00"))]; try app.store.context.save() }
        await goes(to: "2027-03-18T12:00")
        #expect(try next(f, "2027-03-18T12:00") == nil && next(f, "2027-03-19T00:00") != nil)
        let window = try open(f, waits); defer { window.isHidden = true; window.rootViewController = nil; waits.end() }
        // The page begins with the clock of the phone. On a day after those of the test it waits longer than any day lasts, and then takes the test's clock.
        #expect(try await comes { if waits.all.last.map({ $0 > 90_000 }) == true { waits.end() }; return waits.all.last == 43_200 }, "without a card the page waits for the day before, 12 hours away: \(waits.all)")
        let go = await goes(to: "2027-03-20T16:00")
        #expect(shown.count == 1 && go.count == 2, "the evening before and the time to go")
        // Back in the last half hour. The page still has the time of then, and no card.
        await goes(to: "2027-03-20T16:40"); f.checked = at("2027-03-20T16:40"); try app.store.context.save()
        #expect(try await !comes(within: 1) { shown.isEmpty }, "the page shows no card, so the notice stays")
        waits.end()
        #expect(try await comes { shown.isEmpty }, "the card is there, so the notice goes")
        #expect(try await comes { waits.all.last == 1_200 }, "it waits for the end of the booking: \(waits.all)")
        #expect(waits.all.count <= 4, "it does not poll: \(waits.all)")
    }

    // MARK: When it comes

    @Test func bothComeWithCabooseClosedAlsoWhenTheFolderSpokeAndThePageWasOpened() async throws {
        var told = FolderTold(); told.day = "2027-03-15"
        let f = try trip(told)
        await goes(to: "2027-03-15T15:00")
        app.folders.work.seen(f); seen(try card(f, "2027-03-15T15:00"), "2027-03-15T15:00")
        await goes(to: "2027-03-15T15:01")
        #expect(waits() == ["2027-03-15T18:00", "2027-03-16T10:30", "2027-03-19T18:00", "2027-03-20T16:00"] && shown.isEmpty)
        // From here on Caboose is closed: only iOS acts.
        let rang = kept.ring(until: at("2027-03-16T10:30")).filter { $0.identifier.hasPrefix(AheadBell.front) }
        #expect(rang.count == 2)
        #expect(try words(rang.first) == ["Tomorrow 11:30: pick up the car", "Kestrel Cars, 4 Harbour Road, Selvhaven.\nStill to pack: 1 thing", "Unlock to see where", "Open the list"])
        #expect(try words(rang.last) == ["Pick-up at 11:30", "Kestrel Cars, 4 Harbour Road, Selvhaven. Booking KC-7719.", "Unlock to see where", "Picked up", "Directions"])
        #expect(rang.allSatisfy { $0.content.sound != nil && !"\($0.content.title)\($0.content.body)".contains("4471") }, "it rings, and no code of a mail is in it")
        // The next start takes away what is over, and nothing comes twice.
        await PlannedNotices.fit(now: at("2027-03-16T10:40"))
        #expect(shown == [rang[1].identifier] && kept.posted.isEmpty && waits() == ["2027-03-19T18:00", "2027-03-20T16:00"])
        Bell.clear(); await Task.yield(); await PlannedNotices.fit(now: at("2027-03-16T10:41"))
        #expect(shown.count == 1, "opening Caboose leaves it")
        await goes(to: "2027-03-16T14:30")
        #expect(shown.isEmpty, "past")
    }

    @Test func aFolderWithoutRemindersAndAClosedOneSayNothing() async throws {
        var told = FolderTold(); told.off = true
        let f = try trip(told)
        await goes(to: "2027-03-15T17:00"); #expect(waits().isEmpty)
        f.told = FolderTold(); await goes(to: "2027-03-15T17:01"); #expect(waits().count == 4)
        f.state = .closed; await goes(to: "2027-03-15T17:02"); #expect(waits().isEmpty)
    }

    // MARK: The question of the evening

    @Test func oneOfTwoTimesIsTappedInTheNoticeAndUndoAsksAgain() async throws {
        let f = try folder("Selvhaven in March", Folder.tripKind)
        f.mails.append(mail(f)); f.mails[1].paper = .mail
        var second = entry(f, .plan, "Rental car", "2027-03-16T17:00", car); second.mail = f.mails[1].id
        f.entries = [entry(f, .plan, "Rental car", "2027-03-16T10:00", car), second]
        await goes(to: "2027-03-15T17:00")
        let rang = await goes(to: "2027-03-15T18:00")
        #expect(try words(rang.first) == ["Tomorrow 10:00 or 17:00: pick up the car", "Kestrel Cars, 4 Harbour Road, Selvhaven. Which time is right?".replacingOccurrences(of: ". Which", with: ".\nWhich") + "\nStill to pack: 1 thing", "Unlock to see where", "10:00", "17:00", "Open the list"], "the answers come before the packing list")
        try await tap(rang.first, AheadBell.pick + "17:00", "2027-03-15T18:05")
        let then = try #require(kept.posted.last { $0.identifier.hasPrefix(AheadBell.front) })
        #expect(try then.content.sound == nil && words(then) == ["Tomorrow 17:00: pick up the car", "Kestrel Cars, 4 Harbour Road, Selvhaven.\nStill to pack: 1 thing", "Unlock to see where", "Open the list"])
        let did = try #require(kept.posted.last { $0.identifier == AheadBell.done })
        #expect(did.content.title == "Set to 17:00")
        try await tap(did, AheadBell.undo, "2027-03-15T18:06")
        #expect(kept.posted.last { $0.identifier.hasPrefix(AheadBell.front) }?.content.title == "Tomorrow 10:00 or 17:00: pick up the car")
    }

    @Test func aMissingTimeIsTypedInTheNotice() async throws {
        let f = try folder("Selvhaven in March", Folder.tripKind)
        f.entries = [entry(f, .plan, "Table for two", "2027-03-16", Leg(type: Leg.table, name: "Gasthof Lind"))]
        await goes(to: "2027-03-15T17:00")
        let rang = try #require(await goes(to: "2027-03-15T18:00").first), kind = try #require(AheadBell.kinds.first { $0.identifier == rang.content.categoryIdentifier })
        #expect(kind.actions.count == 1 && kind.actions[0] is UNTextInputNotificationAction && rang.content.body.hasSuffix(AheadAsk.when))
        await AheadBell.did(AheadBell.typed, AheadBell.Info(rang.content.userInfo), app, words: "in the evening")
        #expect(kept.posted.last?.content.body.hasSuffix(AheadAsk.again) == true)
        await AheadBell.did(AheadBell.typed, AheadBell.Info(rang.content.userInfo), app, words: "19:30")
        await PlannedNotices.fit()
        #expect(kept.posted.last { $0.identifier.hasPrefix(AheadBell.front) }?.content.title == "Tomorrow 19:30: a table")
        #expect(waits().first == "2027-03-16T18:30", "the time to go is planned for it")
    }

    @Test func anAnswerOfTheNextDayCountsAndBringsNoOtherEvening() async throws {
        let f = try folder("Selvhaven in March", Folder.tripKind)
        f.entries = [entry(f, .plan, "Table for two", "2027-03-16", Leg(type: Leg.table, name: "Gasthof Lind")), entry(f, .plan, "Lunch", "2027-03-17T12:00", Leg(type: Leg.table, name: "Copper Pan"))]
        await goes(to: "2027-03-15T17:00")
        let rang = try #require(await goes(to: "2027-03-15T18:00").first), i = AheadBell.Info(rang.content.userInfo)
        await goes(to: "2027-03-16T00:10")
        await AheadBell.did(AheadBell.typed, i, app, words: "late")
        #expect(kept.posted.last?.content.title == "Today: a table" && kept.posted.last?.content.body.hasSuffix(AheadAsk.again) == true)
        await goes(to: "2027-03-16T09:00")
        let before = kept.posted.count
        await AheadBell.did(AheadBell.typed, i, app, words: "19:30")
        #expect(kept.posted.dropFirst(before).map(\.identifier) == [AheadBell.done], "nothing of the day after is said now")
        #expect(f.entries.contains { $0.value == "2027-03-16T19:30" })
        let did = try #require(kept.posted.last)
        await AheadBell.did(AheadBell.undo, AheadBell.Info(did.content.userInfo), app)
        #expect(!kept.posted.dropFirst(before).contains { $0.identifier.hasSuffix("2027-03-17") } && !f.entries.contains { $0.value == "2027-03-16T19:30" })
    }

    // MARK: Never wrong, never twice

    @Test func aMailThatMovesTheTimeLeavesOneNoticeWithTheNewTime() async throws {
        let f = try trip()
        await goes(to: "2027-03-15T17:00"); await goes(to: "2027-03-15T18:00"); #expect(shown.count == 1)
        func moves(_ value: String, _ later: Double) {
            f.mails.append(mail(f, later))
            let new = entry(f, .plan, "Rental car", value, car, later: later)
            f.entries = f.entries.map { var e = $0; e.replaced = new.id; return e } + [new]
        }
        moves("2027-03-16T12:00", 60)
        await goes(to: "2027-03-15T19:00")
        #expect(shown.count == 1 && kept.posted.count == 1 && kept.posted.last?.content.title == "Tomorrow 12:00: pick up the car" && kept.posted.last?.content.sound != nil, "the new time is news, so it rings")
        #expect(waits().first == "2027-03-16T11:00", "the old time is not planned any more")
        #expect(await goes(to: "2027-03-16T11:00").map(\.content.title) == ["Pick-up at 12:00"])
        moves("2027-03-16T15:00", 120)
        await goes(to: "2027-03-16T11:05"); #expect(shown.isEmpty && waits().first == "2027-03-16T14:00")
        #expect(await goes(to: "2027-03-16T14:00").map(\.content.title) == ["Pick-up at 15:00"])
        #expect(shown.count == 1)
    }

    @Test func aCancelledBookingAndAMailTakenOutTakeTheNoticeAway() async throws {
        let f = try trip(), was = f.entries
        await goes(to: "2027-03-15T17:00"); await goes(to: "2027-03-15T18:00"); #expect(shown.count == 1)
        var off = car; off.cancelled = true
        f.entries = was.map { var e = $0; e.plan = off.text; return e }
        await goes(to: "2027-03-15T18:01"); #expect(shown.isEmpty && waits().isEmpty)
        f.entries = was; await goes(to: "2027-03-16T10:20"); await goes(to: "2027-03-16T10:30"); #expect(shown.count == 1)
        f.mails = f.mails.map { var m = $0; m.place = .out; return m }
        await goes(to: "2027-03-16T10:31"); #expect(shown.isEmpty && waits().isEmpty)
    }

    @Test func theClockPutBackOrForwardLeavesOneRightNotice() async throws {
        _ = try trip()
        await goes(to: "2027-03-16T10:00"); await goes(to: "2027-03-16T10:30"); #expect(shown.count == 1)
        await goes(to: "2027-03-15T12:00")
        #expect(shown.isEmpty && waits() == ["2027-03-15T18:00", "2027-03-16T10:30", "2027-03-19T18:00", "2027-03-20T16:00"], "all of it is still to come")
        #expect(await goes(to: "2027-03-15T18:00").count == 1)
        await goes(to: "2027-03-16T10:45")
        #expect(shown.count == 1 && shown.first?.hasPrefix(AheadBell.front + "go:") == true, "the evening is over, and the time to go is said again")
    }

    @Test func aBookingFoundLateSpeaksUpAtOnceAndOnce() async throws {
        await goes(to: "2027-03-16T10:00")
        _ = try trip()
        await goes(to: "2027-03-16T11:00")
        #expect(shown.count == 1 && kept.posted.count == 1 && kept.posted.last?.content.sound != nil)
        await goes(to: "2027-03-16T11:01"); #expect(kept.posted.count == 1)
        kept.dropAllShown(); await goes(to: "2027-03-16T11:02"); #expect(shown.isEmpty, "a look alone does not say it twice")
    }

    @Test func whatTheLastVersionSaidThisEveningIsNotSaidOnceMore() async throws {
        // The last version planned its notice, iOS showed it with Caboose closed, and nobody has written down yet that it was said.
        let f = try trip()
        f.bells = [.init(id: FolderBell.name(f.id, try #require(Day("2027-03-15"))), at: at("2027-03-15T18:00"), keys: ["booking:1:2027-03-16T11:30:before"])]
        await goes(to: "2027-03-15T19:00"); #expect(shown.isEmpty && waits().first == "2027-03-16T10:30")
        #expect(await goes(to: "2027-03-16T10:30").count == 1, "the time to go is new")
    }

    // MARK: Read late

    private func flight(_ f: Folder) -> FolderEntry {
        entry(f, .plan, "Flight", "2027-03-16T06:10", Leg(type: Leg.flight, number: "NV 415", from: TripSpot(name: "Berlin", code: "BER"), to: TripSpot(name: "Lisbon"), end: "2027-03-16T08:35"))
    }
    private var table: Leg { Leg(type: Leg.table, name: "Gasthof Lind", from: TripSpot(name: "Gasthof Lind", address: "2 Mill Lane")) }
    private var train: Leg { Leg(type: Leg.train, number: "R 41", from: TripSpot(name: "Kornmark"), to: TripSpot(name: "Selvhaven")) }

    @Test func aBookingReadLateIsSaidAloudThatEveningAndOnce() async throws {
        let f = try trip()
        await goes(to: "2027-03-15T17:00"); await goes(to: "2027-03-15T18:00"); #expect(shown.count == 1)
        kept.dropAllShown()
        f.entries.append(flight(f))
        await goes(to: "2027-03-15T19:30")
        #expect(shown.count == 1 && kept.posted.last?.content.title == "Tomorrow 06:10: flight to Lisbon" && kept.posted.last?.content.sound != nil, "it is new, so it rings")
        await goes(to: "2027-03-15T19:31"); #expect(kept.posted.count == 1, "once")
        let go = try #require(await goes(to: "2027-03-16T03:10").first)
        #expect(go.content.title == "Flight at 06:10" && go.content.sound == nil, "it was said aloud, so the night stays quiet")
    }

    @Test func aFlightReadInTheNightRingsWhenItIsTimeToGo() async throws {
        let f = try trip()
        await goes(to: "2027-03-15T17:00"); await goes(to: "2027-03-15T18:00")
        f.entries.append(flight(f))
        await goes(to: "2027-03-15T22:30")
        #expect(shown.count == 1 && kept.posted.last?.content.title == "Tomorrow 06:10: flight to Lisbon" && kept.posted.last?.content.sound == nil, "worded anew without a sound")
        #expect(try #require(await goes(to: "2027-03-16T03:10").first).content.sound != nil, "nobody heard of it")
    }

    @Test func whatNoEveningNamedIsSaidOnceInTheMorning() async throws {
        let f = try folder("Selvhaven in March", Folder.tripKind)
        f.entries = [entry(f, .plan, "Table for two", "2027-03-16", table)]
        await goes(to: "2027-03-15T23:00"); #expect(shown.isEmpty && waits() == ["2027-03-16T07:00"])
        let rang = await goes(to: "2027-03-16T07:00")
        #expect(try words(rang.first) == ["Today: a table", "Table at Gasthof Lind. Gasthof Lind, 2 Mill Lane.", "Unlock to see where"] && rang.first?.content.sound != nil)
        await goes(to: "2027-03-16T07:05"); #expect(shown.count == 1 && kept.posted.isEmpty && waits().isEmpty)
        try await press(rang.first, UNNotificationDismissActionIdentifier, "2027-03-16T07:10"); #expect(shown.isEmpty, "swiped away, it stays away")
        f.entries.append(entry(f, .plan, "Harbour fair", "2027-03-16", Leg(type: Leg.other, name: "Harbour fair", from: TripSpot(name: "Pier 2"))))
        await goes(to: "2027-03-16T15:00")
        #expect(shown.count == 1 && kept.posted.last?.content.body == "Harbour fair. Pier 2." && kept.posted.last?.content.sound != nil, "read on its own day")
    }

    @Test func aFolderMadeWhenTheMomentIsOverDoesNotRing() async throws {
        let f = try folder("Selvhaven in March", Folder.tripKind)
        f.entries = [entry(f, .plan, "Train", "2027-03-16T09:00", train)]
        await goes(to: "2027-03-16T15:00"); await goes(to: "2027-03-16T15:05")
        #expect(shown.isEmpty && kept.posted.isEmpty)
    }

    // MARK: What a button takes with it

    /// iOS takes a notice away with every button of it.
    private func press(_ r: UNNotificationRequest?, _ act: String, _ t: String) async throws {
        kept.drop(shown: [try #require(r).identifier])
        try await tap(r, act, t)
    }

    @Test func checkedOutLeavesTheTrainThatStoodBesideIt() async throws {
        let f = try folder("Selvhaven in March", Folder.tripKind)
        f.entries = [entry(f, .plan, "Nordlys flat", "2027-03-14T15:00", Leg(type: Leg.stay, name: "Nordlys flat", from: TripSpot(name: "Nordlys flat"), end: "2027-03-16T11:00")), entry(f, .plan, "Train", "2027-03-16T11:20", train)]
        await goes(to: "2027-03-16T09:00")
        let go = await goes(to: "2027-03-16T10:00").first
        #expect(go?.content.title == "Check-out by 11:00, Train at 11:20")
        try await press(go, AheadBell.closed, "2027-03-16T10:40")
        let left = try #require(kept.posted.last { $0.identifier.hasPrefix(AheadBell.front) })
        #expect(shown.count == 1 && left.content.title == "Train at 11:20" && left.content.sound == nil)
        await goes(to: "2027-03-16T10:41"); #expect(shown.count == 1)
    }

    @Test func theWayThereLeavesTheNoticeWithItsButton() async throws {
        _ = try trip()
        await goes(to: "2027-03-16T10:00"); let go = await goes(to: "2027-03-16T10:30").first
        try await press(go, AheadBell.way, "2027-03-16T10:35")
        #expect(try shown.count == 1 && words(kept.posted.last).suffix(2) == ["Picked up", "Directions"] && kept.posted.last?.content.sound == nil)
        try await press(kept.posted.last, UNNotificationDismissActionIdentifier, "2027-03-16T10:36"); #expect(shown.isEmpty, "a swipe ends it")
    }

    @Test func doneOnOneOfTwoVisitsLeavesTheOther() async throws {
        let f = try folder("Your health", Folder.healthKind)
        f.entries = ["09:00", "17:00"].map { entry(f, .appointment, "Blood test", "2027-03-16T\($0)") }
        await goes(to: "2027-03-16T07:30"); let go = await goes(to: "2027-03-16T08:00").first
        try await press(go, AheadBell.closed, "2027-03-16T08:50")
        #expect(waits() == ["2027-03-16T16:00"])
        #expect(await goes(to: "2027-03-16T16:00").first?.content.title == "Appointment, 17:00")
    }

    /// The evening notice that 0.16 planned for a folder has a name of its own. The first look of this version takes it back.
    @Test func whatTheLastVersionPlannedIsTakenBack() async throws {
        let f = try trip(), c = UNMutableNotificationContent(), day = try #require(Day("2027-03-15"))
        c.title = "Selvhaven in March"; c.body = "Pick up the car tomorrow at 11:30"
        await Planned(id: FolderBell.name(f.id, day), at: at("2027-03-15T18:00"), content: c).add()
        #expect(kept.waiting.count == 1)
        await goes(to: "2027-03-15T12:00")
        #expect(kept.waiting.allSatisfy { $0.identifier.hasPrefix(AheadBell.front) } && waits().count == 4)
    }

    // MARK: Several in one notice

    /// Out of the hotel by 11:00, and a train at 11:20, five minutes after iOS said both. Another clock before it starts anew.
    private func joint(_ f: Folder) async throws -> UNNotificationRequest {
        await goes(to: "2027-03-16T09:00"); await goes(to: "2027-03-16T09:50")
        let go = try #require(await goes(to: "2027-03-16T10:00").last)
        #expect(go.content.title == "Check-out by 11:00, Train at 11:20" && go.content.sound != nil && shown.count == 1)
        return go
    }
    private func outAndAway() throws -> Folder {
        let f = try folder("Selvhaven in March", Folder.tripKind)
        f.entries = [entry(f, .plan, "Hotel", "2027-03-14T15:00", Leg(type: Leg.stay, name: "Casa Azulina", from: TripSpot(name: "Casa Azulina", address: "1 Quay Lane, Selvhaven"), end: "2027-03-16T11:00")), train(f, "11:20")]
        try app.store.context.save()
        return f
    }
    private func train(_ f: Folder, _ t: String) -> FolderEntry {
        entry(f, .plan, "Train", "2027-03-16T\(t)", Leg(type: Leg.train, number: "R \(t.filter(\.isNumber))", from: TripSpot(name: "Kornmark"), to: TripSpot(name: "Selvhaven")))
    }

    @Test func aLookLeavesAJointNoticeInPeace() async throws {
        _ = try await joint(try outAndAway())
        await goes(to: "2027-03-16T10:05"); #expect(shown.count == 1 && kept.posted.isEmpty)
        await goes(to: "2027-03-16T10:25"); #expect(shown.count == 1 && kept.posted.isEmpty)
    }
    @Test func aSwipeEndsBothOfAJointNotice() async throws {
        let go = try await joint(try outAndAway())
        kept.dropAllShown(); try await tap(go, UNNotificationDismissActionIdentifier, "2027-03-16T10:05"); #expect(shown.isEmpty && kept.posted.isEmpty)
        await goes(to: "2027-03-16T10:25"); #expect(shown.isEmpty && kept.posted.isEmpty)
    }
    @Test func aClosingLeavesTheOtherOfAJointNoticeWithoutASound() async throws {
        let go = try await joint(try outAndAway())
        kept.dropAllShown(); try await tap(go, AheadBell.closed, "2027-03-16T10:05")
        let left = kept.posted.filter { $0.identifier.hasPrefix(AheadBell.front) }
        #expect(shown.count == 1 && left.count == 1 && left.last?.content.title == "Train at 11:20" && left.last?.content.sound == nil)
        await goes(to: "2027-03-16T10:25"); #expect(shown.count == 1 && kept.posted.filter { $0.identifier.hasPrefix(AheadBell.front) }.count == 1)
    }
    @Test func aThirdOneComesInItsOwnTime() async throws {
        let f = try folder("Selvhaven in March", Folder.tripKind)
        f.entries = ["11:00", "11:20", "11:45"].map { train(f, $0) }
        await goes(to: "2027-03-16T09:50"); #expect(await goes(to: "2027-03-16T10:00").last?.content.title == "Train at 11:00, Train at 11:20")
        await goes(to: "2027-03-16T10:16"); #expect(shown.count == 1 && kept.posted.isEmpty && waits().first == "2027-03-16T10:45")
        #expect(await goes(to: "2027-03-16T10:45").last?.content.title == "Train at 11:45")
    }

    // MARK: The return in the chat

    @Test func aQuestionAboutTheReturnFindsTimePlaceAndTelephone() throws {
        let f = try folder("Selvhaven in March", Folder.tripKind)
        var leg = car; leg.from.phone = "+49 30 5550 7788"; leg.to = TripSpot(name: "Kestrel Cars Airport", address: "1 Terminal Road, Tindvik", phone: "+49 30 5550 9911")
        f.entries = [entry(f, .plan, "Rental car", "2027-03-16T11:30", leg)]
        let w = FolderWhole(f, zone: zone)
        for text in [FolderAsk.card(w, room: 2_000), FolderAsk.page(w, room: 8_000)] {
            for part in ["Saturday 20 March 2027 at 17:00", "+49 30 5550 7788", "returned at Kestrel Cars Airport, 1 Terminal Road, Tindvik, +49 30 5550 9911"] { #expect(text.contains(part), "\(part): \(text)") }
        }
    }

    @Test func aQuestionAboutTheCheckOutFindsTimePlaceAndTelephone() throws {
        let f = try folder("Selvhaven in March", Folder.tripKind)
        f.entries = [entry(f, .plan, "Hotel", "2027-03-16T15:00", Leg(type: Leg.stay, name: "Casa Azulina", booking: "ST-4410", from: TripSpot(name: "Casa Azulina", address: "1 Quay Lane, Selvhaven", phone: "+49 30 5550 2214"), end: "2027-03-20T11:00"))]
        let w = FolderWhole(f, zone: zone)
        for text in [FolderAsk.card(w, room: 2_000), FolderAsk.page(w, room: 8_000)] {
            for part in ["Saturday 20 March 2027 at 11:00", "1 Quay Lane, Selvhaven", "+49 30 5550 2214", "ST-4410"] { #expect(text.contains(part), "\(part): \(text)") }
        }
    }

    // MARK: Closing

    @Test func pickedUpFromTheNoticeThenUndo() async throws {
        let f = try trip(), was = f.entries
        await goes(to: "2027-03-16T10:00")
        let go = await goes(to: "2027-03-16T10:30").first
        try await tap(go, AheadBell.closed, "2027-03-16T11:20")
        #expect(try shown.isEmpty && returnWaits(f, "2027-03-16T11:20") && waits() == ["2027-03-19T18:00", "2027-03-20T16:00"])
        let did = try #require(kept.posted.last)
        #expect(did.identifier == AheadBell.done && did.content.title == "Picked up at 11:20" && did.content.body.isEmpty && !did.identifier.hasPrefix(AheadBell.front))
        try await tap(did, AheadBell.undo, "2027-03-16T11:21")
        #expect(f.entries == was, "exactly what was there")
        #expect(try !kept.showing.contains(AheadBell.done) && card(f, "2027-03-16T11:21").title == "Pick up the car" && shown.isEmpty, "the notice stays away")
    }

    /// Another mail told the same rental since, so its card rests on a newer entry than the button does.
    @Test func aButtonHoldsWhenTheRentalWasToldAnewSince() async throws {
        let f = try trip()
        await goes(to: "2027-03-16T10:00")
        let go = await goes(to: "2027-03-16T10:30").first
        var e = entry(f, .plan, "Rental car", "2027-03-16", Leg(type: Leg.car, name: car.name, booking: car.booking, from: TripSpot(name: "Selvhaven")))
        e.id = (f.entries.map(\.id).max() ?? 0) + 1; e.at += 60
        f.entries = f.entries.map { var o = $0; o.replaced = e.id; return o } + [e]
        try await tap(go, AheadBell.closed, "2027-03-16T11:20")
        #expect(try returnWaits(f, "2027-03-16T11:20") && kept.posted.last?.content.title == "Picked up at 11:20")
    }

    @Test func aWordFromThePageBeforeTheTimeTakesTheNoticeAwayAndUndoPlansItAgain() async throws {
        let f = try trip(), c = try card(f, "2027-03-16T10:00")
        await goes(to: "2027-03-16T10:00"); #expect(waits().first == "2027-03-16T10:30")
        let done = try #require(app.folders.closed(f, c))
        #expect(app.folders.closed(f, c) == nil, "twice is once")
        await goes(to: "2027-03-16T10:01"); #expect(waits() == ["2027-03-19T18:00", "2027-03-20T16:00"])
        done.undo()
        await goes(to: "2027-03-16T10:02"); #expect(waits().first == "2027-03-16T10:30")
        #expect(await goes(to: "2027-03-16T10:30").count == 1)
    }

    @Test func aNewReadingDoesNotUndoTheWordOfThePerson() async throws {
        let f = try trip(), work = app.folders.work
        #expect(work.close(f, try card(f, "2027-03-16T11:00")) != nil)
        // The mail is read again: its entries go, and the same booking comes with another number.
        var renamed = car; renamed.name = "Kestrel Cars Ltd"
        f.entries = f.entries.filter { $0.kind == .closed } + [entry(f, .plan, "Rental car", "2027-03-16T11:30", renamed)]
        f.settle(zone)
        #expect(try returnWaits(f, "2027-03-16T11:00"))
        f.mails.append(mail(f, 60)); f.entries.append(entry(f, .plan, "Rental car", "2027-03-16T11:30", car, later: 60)); f.settle(zone)
        #expect(try returnWaits(f, "2027-03-16T11:00"), "a later mail about it")
        await goes(to: "2027-03-16T10:30"); #expect(shown.isEmpty && waits() == ["2027-03-19T18:00", "2027-03-20T16:00"])
    }

    @Test func aSwipeAndTheOpenPageInTheLastHalfHourEndIt() async throws {
        let f = try trip()
        await goes(to: "2027-03-16T10:00"); let go = await goes(to: "2027-03-16T10:30").first
        seen(try card(f, "2027-03-16T10:45"), "2027-03-16T10:45"); #expect(shown.count == 1, "too early")
        seen(try card(f, "2027-03-16T11:05"), "2027-03-16T11:05"); #expect(shown.isEmpty)
        await goes(to: "2027-03-16T11:06"); #expect(shown.isEmpty)
        await goes(to: "2027-03-16T10:00"); await goes(to: "2027-03-16T10:30"); #expect(shown.count == 1)
        kept.dropAllShown(); try await tap(go, UNNotificationDismissActionIdentifier, "2027-03-16T10:31")
        #expect(shown.isEmpty && kept.posted.isEmpty)
    }

    @Test func aClosingIsInTheBackupAndGoesWithItsBooking() async throws {
        let f = try trip(), work = app.folders.work
        // The numbers of a copy are other ones.
        for _ in 0..<5 { _ = f.numbered() }
        #expect(work.close(f, try card(f, "2027-03-16T11:00")) != nil)
        let data = try JSONEncoder().encode(FolderCopy.of([f], [:]).copy), all = try JSONDecoder().decode(FolderCopy.self, from: data).all([:]), back = try #require(all.first)
        #expect(try returnWaits(back, "2027-03-16T11:00"))
        #expect(back.entries.compactMap(Closing.of).map(\.entries) == [back.entries.filter { $0.kind == .plan }.map(\.id)], "it names the booking by its new number")
        let other = try folder("Selvhaven again", Folder.tripKind)
        #expect(work.move(from: f, mails: f.mails.map(\.id), to: other) != nil)
        #expect(try !f.entries.contains { $0.kind == .closed } && returnWaits(other, "2027-03-16T11:00"))
        let third = try folder("Selvhaven in spring", Folder.tripKind)
        #expect(await work.join(keep: third, other: other) != nil)
        #expect(try returnWaits(third, "2027-03-16T11:00"))
    }

    // MARK: Health

    @Test func anAppointmentSaysLittleOnALockedPhoneAndNothingMoreWithTheHealthLock() async throws {
        let f = try folder("Your health", Folder.healthKind)
        f.entries = [entry(f, .appointment, "Blood test with Dr. Linde", "2027-03-16T09:20")]
        await goes(to: "2027-03-15T17:00")
        #expect(try words(await goes(to: "2027-03-15T18:00").first) == ["Tomorrow: appointment", "09:20, Blood test with Dr. Linde.", "Unlock to see more"])
        #expect(try words(await goes(to: "2027-03-16T08:20").first) == ["Appointment, 09:20", "Blood test with Dr. Linde.", "Unlock to see more", "Done"])
        flag.value = true
        #expect(app.lock.isEnabled)
        await goes(to: "2027-03-16T08:25")
        #expect(try shown.count == 1 && words(kept.posted.last) == ["Appointment, 09:20", "Open it to read more.", "Unlock to see more"], "the lock went on, so the details go, without a sound")
        #expect(kept.posted.last?.content.sound == nil)
    }
}
