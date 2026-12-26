@testable import Caboose
import Foundation
import SwiftData
import Testing

/// The packing list with its store: what is ticked, what the lock hides, and what is asked for. The lookup and the forecast answer from the test.
/// All data is invented.
@Suite(.serialized) @MainActor struct PackDeskTests {
    private nonisolated final class Log: @unchecked Sendable { var looked: [String] = [], asked = 0, fails = false, online = true }
    private let log = Log(), saved = PackSky.asks

    private func model(lock: AppLock? = nil) throws -> AppModel {
        let app = AppModel(store: try Store.temporary(), defaults: UserDefaults(suiteName: "pack-\(UUID().uuidString)")!, secrets: Secrets(saved: false), lock: lock ?? AppLock(evaluate: { _ in true }, canEvaluate: { false }))
        var a = PackSky.Asks(); let log = log, start = at("2027-04-10T08:00")
        a.folder = URL.temporaryDirectory.appending(path: "pack-\(UUID().uuidString)")
        a.lookup = { log.looked.append($0); return $0 == "Selvhaven" ? [.init(spot: Spot(lat: 60.39, lon: 5.32), zone: "Europe/Oslo", code: "NM")] : [] }
        a.land = { _ in "Nordmark" }; a.online = { log.online }
        a.sky = { _, _ in
            log.asked += 1
            if log.fails { throw ToolFault("away") }
            let rows = (0..<240).map { "{\"time\":\"\((start + Double($0) * 3_600).ISO8601Format())\",\"data\":{\"instant\":{\"details\":{\"air_temperature\":8,\"wind_speed\":2}},\"next_1_hours\":{\"summary\":{\"symbol_code\":\"cloudy\"},\"details\":{\"precipitation_amount\":0}}}}" }
            return Met.Answer(body: Data("{\"properties\":{\"timeseries\":[\(rows.joined(separator: ","))]}}".utf8), at: start, until: start + 3_600)
        }
        PackSky.asks = a
        return app
    }
    private nonisolated func at(_ s: String) -> Date { When.date(s, zone: .current)! }
    private func trip(_ app: AppModel, _ from: String = "2027-04-12", _ to: String = "2027-04-19") -> Folder {
        let f = Folder(name: "Coast trip", at: .now); f.kindName = Folder.tripKind; f.state = .kept
        f.trip = TripData(stops: [TripStated(place: "Selvhaven", source: TripStated.line)], from: from, to: to)
        app.store.context.insert(f); app.store.number(f)
        var e = FolderEntry(id: f.numbered(), kind: .plan, words: "Rental car", value: "2027-04-15T11:30", quote: "", mail: 0, at: .now)
        e.plan = Leg(type: Leg.car, name: "Kestrel Cars", from: TripSpot(name: "Selvhaven", zone: "Europe/Oslo"), end: "2027-04-18T12:00").text; f.entries = [e]
        try? app.store.context.save(); return f
    }
    @discardableResult private func health(_ app: AppModel) -> Folder {
        let h = Folder(name: "Your health", at: .now); h.kindName = Folder.healthKind; h.state = .kept
        app.store.context.insert(h); app.store.number(h)
        var e = FolderEntry(id: h.numbered(), kind: .medicine, words: "5 mg", value: "Ramipril", quote: "", mail: 0, at: .now); e.fix = .mine
        e.plan = #"{"per_day":1,"pack":28,"began":"2027-03-21"}"#; h.entries = [e]
        try? app.store.context.save(); return h
    }
    private func view(_ app: AppModel, _ f: Folder, _ t: String = "2027-04-09T12:00") async throws -> PackDesk.Held { try #require(await PackDesk(app).view(f, now: at(t))) }
    private func text(_ s: Packing.Sheet) -> String { "\(s)" }

    @Test func aTickStaysWithNewDatesAndUndoTakesItAway() async throws {
        defer { PackSky.asks = saved }
        let app = try model(), f = trip(app), line = try #require(try await view(app, f).sheet.group(.papers)?.lines.first)
        let old = PackDesk(app).change(f) { $0.tick(line) }
        #expect(try await view(app, f).sheet.group(.papers)?.lines.first?.ticked == true)
        // The page writes new dates from a copy that was read before the tick.
        app.folders.setTrip(f, TripData(stops: f.trip.stops, from: "2027-04-13", to: "2027-04-20"))
        let new = try await view(app, f)
        #expect(new.sheet.group(.papers)?.lines.first?.ticked == true && new.first == Day("2027-04-13"))
        PackDesk(app).change(f) { _ in old }
        #expect(try await view(app, f).sheet.group(.papers)?.lines.first?.ticked == false)
    }

    @Test func theLockHidesNameAndNumberAndTheTripKeepsNone() async throws {
        defer { PackSky.asks = saved }
        let app = try model(lock: AppLock(evaluate: { _ in true }, canEvaluate: { true })), f = trip(app); health(app)
        let shut = try await view(app, f)
        #expect(shut.sheet.locked && !text(shut.sheet).contains("Ramipril") && !text(shut.sheet).contains("5 m") && shut.sheet.runsOut.isEmpty)
        #expect(await app.lock.unlock()); let token = UUID(); app.lock.screenShowed(token)
        let open = try await view(app, f), line = try #require(open.sheet.group(.medicines)?.lines.first)
        #expect(line.title.contains("Ramipril") && !open.sheet.runsOut.isEmpty)
        PackDesk(app).change(f) { $0.tick(line) }
        let kept = String(decoding: f.tripData ?? Data(), as: UTF8.self)
        #expect(kept.contains(line.key) && !kept.contains("Ramipril") && !kept.contains("mg"))
    }

    @Test func theForecastIsAskedForOnlyByTheOpenList() async throws {
        defer { PackSky.asks = saved }
        let app = try model(), f = trip(app), t = "2027-04-10T08:00", now = at(t), asks = PackSky.asks, first = try await view(app, f, t)
        #expect(log.looked.isEmpty && log.asked == 0)
        #expect(await PackSky.places(asks, first.towns, now)); _ = await PackDesk(app).still(now)
        #expect(log.asked == 0, "the page and the notice look up the place and ask for no forecast")
        let near = try await view(app, f, t).near.compactMap { PackSky.place(PackSky.kept(asks), $0) }
        func ask(_ s: Double) async -> Packing.Net { await PackSky.ask(asks, near, base: "", now + s) }
        #expect(await ask(0) == .fine); #expect(log.asked == 1)
        #expect(try await view(app, f, t).sheet.group(.clothes)?.lines.isEmpty == false)
        _ = await ask(3_000); #expect(log.asked == 1, "not before it runs out")
        _ = await ask(3_700); #expect(log.asked == 2)
        log.fails = true; #expect(await ask(9_000) == .failed); #expect(try await view(app, f, t).sheet.group(.clothes)?.lines.isEmpty == false, "a failure keeps the clothes")
        log.online = false; #expect(await ask(9_000) == .offline)
        _ = await PackSky.places(asks, first.towns, now + 100); #expect(log.looked == ["Selvhaven"])
    }

    @Test func anOrderDayComesBeforeTheTripAndGoesBackWithIt() throws {
        defer { PackSky.asks = saved }
        let app = try model(), f = trip(app), h = health(app), today = try #require(Day("2027-03-29"))
        func by() -> Day? { HealthOrders.plan(name: "Ramipril", info: HealthOrders.parseInfo(h.entries[0]), region: "GB", closed: [], trips: PackDesk.away(app.store.folders, .current, today)).orderBy }
        #expect(by() == Day("2027-04-05"))
        app.folders.setTrip(f, TripData(stops: f.trip.stops, from: "2027-05-12", to: "2027-05-19")); f.entries = []
        #expect(by() == Day("2027-04-12"), "the trip moved, and so did the day")
        #expect(HealthOrders.parseInfo(h.entries[0]).earliest.isEmpty, "nothing of it is kept")
    }

    /// The numbers of a backup are others than those of the iPhone, so what is ticked goes by the numbers of the file.
    @Test func theListOfABackupHasItsTicks() async throws {
        defer { PackSky.asks = saved }
        let a = try model(); a.settings.lockOn = false
        let other = trip(a); other.name = "Other trip"
        let f = trip(a), h = health(a); h.entries.insert(FolderEntry(id: h.numbered(), kind: .notice, words: "A word", value: "", quote: "", mail: 0, at: .now), at: 0)
        a.about.add("Likes tea"); _ = a.about.pack("Charger")
        for l in try await view(a, f).sheet.groups.flatMap(\.lines) { PackDesk(a).change(f) { $0.tick(l) } }
        let count = try await view(a, f).sheet.groups.flatMap(\.lines).count
        #expect(count == 3)
        let file = URL.temporaryDirectory.appending(path: "pack-\(UUID().uuidString)/test.cbk")
        try FileManager.default.createDirectory(at: file.deletingLastPathComponent(), withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: file.deletingLastPathComponent()) }
        let b = try model(); b.settings.lockOn = false
        _ = try await BackupMake.write(a, pass: "a good passphrase", pictures: false, to: file); _ = try await BackupRestore.run(b, file, pass: "a good passphrase")
        let back = try #require(b.store.folders.first { $0.name == "Coast trip" }), lines = try await view(b, back).sheet.groups.flatMap(\.lines)
        #expect(lines.count == 3 && lines.allSatisfy(\.ticked), "\(lines.map { "\($0.key) \($0.ticked)" }) \(back.trip.pack)")
    }

    /// The numbers of Your health begin at 1 in each folder. A new one goes on after those that a trip still knows.
    @Test func aNewYourHealthTakesNoOldTick() async throws {
        defer { PackSky.asks = saved }
        let app = try model(), f = trip(app), h = health(app), line = try #require(try await view(app, f).sheet.group(.medicines)?.lines.first)
        PackDesk(app).change(f) { $0.tick(line) }
        app.store.erase(h); try app.store.context.save()
        let new = app.folders.work.startHealth(); var e = FolderEntry(id: new.numbered(), kind: .medicine, words: "10 mg", value: "Loratadine", quote: "", mail: 0, at: .now); e.fix = .mine
        e.plan = #"{"per_day":1}"#; new.entries = [e]; try app.store.context.save()
        let l = try #require(try await view(app, f).sheet.group(.medicines)?.lines.first)
        #expect(l.title.hasPrefix("Loratadine") && !l.ticked)
    }
    /// A tick of a medicine that is not in the file goes, for the next one gets its number.
    @Test func aFileLeavesNoTickForAnotherThing() throws {
        var r = TripData(from: "2027-04-12"); r.pack.ticks = ["med:7": 10, "me:3": 1, "me:4": 1]
        var c = FolderCopy(); let app = try model(), f = trip(app); c = FolderCopy.of([f], [:]).copy; c.folders[0].trip = r.text
        let id = UUID(); #expect(c.all([:], things: [3: id])[0].trip.pack.ticks == ["me:\(id.uuidString)": 1])
    }
    /// A file without a passphrase holds no folders: the trips stay, and the things of About me are new ones.
    @Test func aFileWithoutFoldersKeepsWhatWasTakenOut() async throws {
        defer { PackSky.asks = saved }
        let app = try model(); app.settings.lockOn = false
        let f = trip(app); _ = app.about.pack("Charger"); let swim = try #require(app.about.pack("Swimwear")); PackDesk(app).change(f) { $0.takeOut(Packing.me + swim.id.uuidString) }
        let file = URL.temporaryDirectory.appending(path: "pack-\(UUID().uuidString)/test.cbk")
        try FileManager.default.createDirectory(at: file.deletingLastPathComponent(), withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: file.deletingLastPathComponent()) }
        _ = try await BackupMake.write(app, pass: "", pictures: false, to: file); _ = try await BackupRestore.run(app, file, pass: "")
        let s = try await view(app, f).sheet
        #expect(s.group(.things)?.lines.map(\.title) == ["Charger"] && s.out.map(\.title) == ["Swimwear"])
    }

    @Test func alwaysPackIsOnTheListAndInNoFixedStart() async throws {
        defer { PackSky.asks = saved }
        let app = try model(), f = trip(app); app.about.add("Eats no meat"); app.about.set(app.about.all[0].id, .always)
        let before = AboutMe.start(app.about.all.map(\.thing), room: 40, tells: true).map(\.text)
        let done = try #require(app.about.pack("Charger")), boots = try #require(app.about.pack("Hiking boots")); app.about.set(boots.id, .fits)
        let s = try await view(app, f).sheet
        #expect(s.group(.things)?.lines.map(\.title) == ["Charger"] && s.group(.maybe)?.lines.map(\.title) == ["Hiking boots"])
        #expect(AboutMe.start(app.about.all.map(\.thing), room: 40, tells: true).map(\.text) == before && before == ["Eats no meat"])
        app.about.unpack(done); #expect(try await view(app, f).sheet.group(.things) == nil)
        app.settings.aboutOff = true; #expect(try await view(app, f).sheet.group(.maybe) == nil)
    }

    @Test func whatIsKnownOfADay() throws {
        func d(_ h: Double, _ l: Double) -> Packing.Air { .init(high: h, low: l, chance: nil, mm: 0, snow: false) }
        let m = PackSky.merged(["2027-04-10": d(9, 2), "2027-04-11": d(12, 5), "2027-04-12": d(1, 0)], ["2027-04-11": d(10, 7), "2027-04-12": d(8, 4)], try #require(Day("2027-04-11")))
        #expect(m == ["2027-04-10": d(9, 2), "2027-04-11": d(12, 5), "2027-04-12": d(8, 4)])
    }

    @Test func theNoticeOfTheEveningBeforeCountsWhatIsOpen() async throws {
        defer { PackSky.asks = saved }
        let app = try model(), f = trip(app), day = try #require(Day("2027-04-12")), eve = at("2027-04-11T18:00"); health(app)
        #expect(await PackDesk(app).still(eve) == [day: .init(folder: f.id, line: "Still to pack: 2 things")])
        PackDesk(app).change(f) { var d = $0; d.on = PackData.no; return d }
        #expect(await PackDesk(app).still(eve).isEmpty)
    }
}
