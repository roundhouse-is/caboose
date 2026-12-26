import Foundation
import Testing
@testable import Caboose

/// The plan of a day, in day-maker.json, which the Android app reads too.
struct DayMakerTests {
    private func doc(_ k: String) throws -> [JSON] { let l = try #require(try vectors("day-maker")[k]?.items); #expect(!l.isEmpty); return l }
    private func s(_ o: JSON, _ k: String) -> String { o[k]?.text ?? o[k]?.count.map { "\($0)" } ?? "" }
    private func words(_ o: JSON?) -> [String] { (o?.items ?? []).compactMap(\.text) }
    private func rows(_ c: JSON, _ k: String) -> [FolderEntry] { (c[k]?.items ?? []).map { o in var e = vectorEntry(o); e.fix = o["fix"]?.text.flatMap { .init(rawValue: $0) }; return e } }
    private let oslo = TimeZone(identifier: "Europe/Oslo")!
    /// A value of the file, which leaves out what is as usual.
    private func read<T: Codable>(_ o: JSON?, _ usual: T) throws -> T {
        let all = try #require(JSON.parse(String(decoding: try JSONEncoder().encode(usual), as: UTF8.self))?.fields), given = o?.fields ?? []
        return try JSONDecoder().decode(T.self, from: Data(JSON.object(all.filter { a in !given.contains { $0.key == a.key } } + given).encoded.utf8))
    }
    private func place(_ o: JSON) throws -> DayPlace { try read(o, DayPlace(name: "", lat: 0, lon: 0)) }
    private func day(_ c: JSON) throws -> Day { try #require(Day(s(c, "day"))) }

    @Test func hoursSayWhetherADayIsOpen() throws {
        for c in try doc("hours") {
            let o = OpenHours.of(s(c, "text"), try #require(Day(s(c, "on"))), holiday: s(c, "holiday") == "2")
            let got = !o.known ? "?" + (o.about.map { ", between \(FolderTrip.shown($0.from)) and" + ($0.to <= 1_440 ? " \(FolderTrip.shown($0.to))" : "") } ?? "") + (o.shuts ? ", shut" : "") : o.closed ? "closed" : o.words + (o.last.map { ", last \(FolderTrip.shown($0))" } ?? "")
            #expect(got == s(c, "got"), "\(s(c, "text")) on \(s(c, "on"))")
        }
    }

    @Test func aHolidayIsOneOfTheCountry() throws {
        for c in try doc("holidays").compactMap(\.items) { #expect(Holidays.near(c[0].text ?? "", try #require(Day(c[1].text ?? ""))) == c[2].count, "\(c)") }
    }

    @Test @MainActor func thePersonsOwnWordsComeFirst() throws {
        let l = try doc("about_me").map { o in
            AboutThing(text: s(o, "text"), pinned: o["pinned"]?.flag == true, topic: s(o, "topic"), created: Date(timeIntervalSince1970: o["at"]?.double ?? 0), key: s(o, "key"), found: s(o, "source") == "found")
        }
        #expect(DayDesk.goesBy(l).map(DayDesk.words) == words(try vectors("day-maker")["about_lines"]))
    }

    /// What is not read stands on the card in the words of the page, on three lines at most.
    @Test func theWordsOfAPageStayShort() throws {
        for q in try doc("quotes").map({ words($0) }) { #expect(PlanCard.hours(q[0], q[1], try #require(Day("2027-04-13"))) == q[2]) }
    }

    private func plan(_ c: JSON) throws -> TripStops.DayPlan {
        let day = try day(c), trip = FolderState([], rows(c, "bookings") + rows(c, "stops"), zone: oslo).dayTrip
        var spots: [String: Spot] = [:]
        for f in try vectors("day-maker")["spots"]?.fields ?? [] { let p = (f.value.items ?? []).compactMap(\.double); spots[f.key] = Spot(lat: p[0], lon: p[1]) }
        return TripStops.day(day, trip?.days.first { $0.day == day }?.rows ?? [], TripStops.of(rows(c, "stops")), trip, Leave.Known(spots: spots, last: Leave.By(rawValue: s(c, "last"))), s(c, "town"))
    }
    private func now(_ c: JSON) -> Int? { s(c, "now").hasPrefix(s(c, "day")) ? FolderTrip.clock(String(s(c, "now").dropFirst(11).prefix(5))) : nil }
    private func wet(_ c: JSON) -> Set<Int> { Set((c["wet"]?.items ?? []).compactMap(\.count)) }

    @Test func eachDayGetsItsPlan() throws {
        for c in try doc("days") {
            let wish = try read(c["wish"], DayWish()), f = DayMaker.frame(try plan(c), wish, now: now(c), wet: wet(c)), pool = try (c["pool"]?.items ?? []).map(place), most = Int(s(c, "most")) ?? 0
            let made = DayMaker.make(f, pool, most: most > 0 ? most : DayMaker.most, was: (c["was"]?.items ?? []).compactMap(\.count), core: c["core"]?.count), card = PlanCard.of(7, f, wish, pool, made), name = s(c, "name")
            #expect(DayMaker.faults(f, DayMaker.stands(made, pool), strict: true) == [], "a clash in \(name)")
            var lines: [String] = []
            for l in card.lines {
                if !l.way.isEmpty { lines.append("  \(l.way)") }
                lines.append("\(l.time) \(l.name)\(l.booked ? " (booked)" : "")".trimmingCharacters(in: .whitespaces))
                if !l.booked { lines += l.said.map { "    \($0)" } }
            }
            #expect(lines == words(c["lines"]), "\(name)")
            #expect(card.left.map { "\($0.name): \($0.why)" } == words(c["left"]), "\(name)")
            #expect([card.sum, card.why] == [s(c, "sum"), s(c, "why")], "\(name)")
            #expect(card.notes + card.unmet == words(c["notes"]), "\(name)")
        }
    }

    /// Any day with any bookings and places: the check, which goes another way than the maker, finds nothing.
    @Test func noPlanHasAClash() throws {
        struct Dice: RandomNumberGenerator { var x: UInt64 = 232; mutating func next() -> UInt64 { x = x &* 6_364_136_223_846_793_005 &+ 1_442_695_040_888_963_407; return x ^ x >> 32 } }
        var r = Dice(), stops = 0
        let hours = ["", "daily 10-17", "Tue-Sun 11:00-16:00, last entry 15:30", "Tue 9-12, 14-18", "by appointment", "Tue 17:00-23:00"], on = try #require(Day("2027-04-13"))
        func p() -> Spot { Spot(lat: 62 + Double(Int.random(in: 0..<300, using: &r)) / 1_000, lon: 7 + Double(Int.random(in: 0..<300, using: &r)) / 1_000) }
        for n in 0..<200 {
            var t = Int.random(in: 540..<900, using: &r), fixed: [DayMaker.Fixed] = []
            let car = Bool.random(using: &r)
            for i in 0..<Int.random(in: 0..<4, using: &r) {
                let at = t, until = at + Int.random(in: 20..<120, using: &r), s = Int.random(in: 0..<8, using: &r) > 0 ? p() : nil
                t = until + Int.random(in: 0..<300, using: &r)
                if (570..<1_300).contains(at) { fixed.append(DayMaker.Fixed(name: "Booking \(i)", at: at, until: min(until, 1_440), into: s, out: s, hard: Int.random(in: 0..<4, using: &r) > 0, margin: 30, carTo: car, carOn: car)) }
            }
            let f = DayMaker.Frame(day: on, start: 570, end: 1_110, begin: p(), fixed: fixed, sunset: 1_200, last: nil, car: car)
            let pool = (0..<Int.random(in: 1..<7, using: &r)).map { i in let s = p(); return DayPlace(name: "Place \(i)", lat: s.lat, lon: s.lon, stay: Int.random(in: 4..<30, using: &r) * 5, meal: Int.random(in: 0..<5, using: &r) == 0, outside: Bool.random(using: &r), hours: hours.randomElement(using: &r)!) }
            let made = DayMaker.make(f, pool)
            stops += made.stops.count
            #expect(DayMaker.faults(f, DayMaker.stands(made, pool), strict: true) == [], "run \(n)")
        }
        #expect(stops > 200)
    }

    /// A plan that is on the day: what no longer fits, rain, what is next, long drives, and what stands over the button.
    @Test func aPlanInUseIsLookedAfter() throws {
        for c in try doc("held") {
            let d = try plan(c), now = now(c), name = s(c, "name")
            #expect(DayMaker.broken(d).map { "\($0.stop.name): \($0.why)" } == words(c["broken"]), "\(name)")
            let rain = DayMaker.rain(d, wet(c), now: now).map { r in "\(r.stop.name) \(r.hour): " + r.times.sorted { $0.value < $1.value }.map { t in "\(d.items.first { $0.stop?.id == t.key }?.name ?? "") \(t.value)" }.joined(separator: ", ") }
            #expect(rain ?? "" == s(c, "rain"), "\(name)")
            #expect(now.flatMap { DayMaker.next(d, $0, booked: FolderTrip.clock(s(c, "booked")))?.name } ?? "" == s(c, "next"), "\(name)")
            #expect(DayMaker.drives(d).map { "\($0.name) \($0.km)" } == words(c["drives"]), "\(name)")
            #expect(DayMaker.electric(d, FolderState([], rows(c, "bookings"), zone: oslo).dayTrip?.stops ?? []) == c["electric"]?.flag, "\(name)")
            #expect(DayMaker.gap(DayMaker.frame(d, DayWish(), now: now), booked: d.items.contains { $0.row != nil }) == s(c, "gap"), "\(name)")
            #expect(DayMaker.begun(d) == s(c, "begun"), "\(name)")
        }
    }

    private func on(_ about: [String] = [], booked: [PlaceAlike.Booking] = []) throws -> DayFinder.On {
        DayFinder.On(day: try #require(Day("2027-04-13")), town: "Kornmark", near: Spot(lat: 62.737, lon: 7.16), far: 25_000, about: about, food: about + ["Celiac disease"], today: try #require(Day("2027-04-10")), booked: booked)
    }

    @Test func whatTheModelReadsIsCheckedAgainstTheWords() throws {
        for c in try doc("asks") { #expect(DayFinder.ask(c["raw"]?.text, s(c, "words"), try on(words(c["about"])), words(c["plan"])) == (try read(c["got"], DayFinder.Ask())), "\(s(c, "name"))") }
    }

    /// The web of the cases. A search that they do not have is a fault of the test.
    private final class Web: DayFinder.Web {
        let w: JSON; var asked: [String] = []
        init(_ w: JSON) { self.w = w }
        func find(_ q: String) async throws -> [RentalBranch.Hit] {
            asked.append(q)
            return try #require(w["searches"]?[q]?.items, "no search \(q)").map { h in RentalBranch.Hit(url: h.items?[0].text ?? "", title: h.items?[1].text ?? "") }
        }
        func search(_ q: String) async -> [RentalBranch.Hit] { [] }
        func progress(_ line: String) async {}
        func page(_ url: String) async -> String? { w["pages"]?[url]?.text }
        func ask(_ system: String, _ user: String) async -> String? {
            asked.append("\(system)\n\(user)")
            return w["answers"]?.items?.compactMap { $0.items?.compactMap(\.text) }.first { system.contains($0[0]) && ($0[1].isEmpty || user.contains($0[1])) }?[2]
        }
        func sure(_ question: String, _ state: JSON) async -> Double? { w["sures"]?.items?.compactMap(\.items).first { question.contains($0[0].text ?? "?") && state.encoded.contains($0[1].text ?? "?") }?[2].double }
        func country(_ town: String) async -> String? { w["country"]?.text }
        func listings(_ q: String) async -> [RentalBranch.Listing] { (w["listings"]?[q]?.items ?? []).compactMap(\.items).map { RentalBranch.Listing(name: $0[0].text ?? "", address: $0[1].text ?? "", lat: $0[2].double ?? 0, lon: $0[3].double ?? 0) } }
        func coords(_ address: String) async -> (lat: Double, lon: Double)? { w["coords"]?[address]?.items.map { ($0[0].double ?? 0, $0[1].double ?? 0) } }
    }

    @Test func aPlaceCountsOnlyWhenAPageNamesItAndTheMapKnowsIt() async throws {
        for c in try doc("finds") {
            let web = Web(try #require(try vectors("day-maker")["web"]))
            let legs = (c["booked"]?.items ?? []).compactMap { Leg(text: $0.encoded) }
            let got = try await DayFinder.find(try read(c["ask"], DayFinder.Ask()), try on(booked: legs.map { PlaceAlike.Booking(leg: $0, words: $0.name) }), web, had: words(c["had"]).map { DayPlace(name: $0, lat: 62.738, lon: 7.158) })
            let pool = got.pool.map { p in [p.name, p.address, ["\(p.stay)", p.meal ? "eat" : "", p.outside ? "outside" : "", p.must ? "must" : ""].filter { !$0.isEmpty }.joined(separator: " "), p.hours, p.site].joined(separator: " | ") }
            #expect(web.asked.filter { $0.contains("Celiac") }.allSatisfy { $0.contains("names places in") }, "an illness goes to the model that reads a page about places, and into no search")
            #expect(pool == words(c["pool"]), "\(s(c, "name"))")
            #expect(got.lost == words(c["lost"]), "\(s(c, "name"))")
            #expect(got.none == words(c["none"]), "\(s(c, "name"))")
        }
    }

    /// One place under two names is found, and two places in one house stay two. What the rules cannot tell they leave to the decision model.
    @Test func aBookingIsFoundUnderAnotherName() throws {
        for c in try doc("same").compactMap(\.items) {
            func p(_ i: Int) -> Spot? { c[i].items.map { Spot(lat: $0[0].double ?? 0, lon: $0[1].double ?? 0) } }
            func t(_ i: Int) -> String { c[i].text ?? "" }
            let b = PlaceAlike.Booking(leg: Leg(type: t(6), name: t(3), from: TripSpot(address: t(4))), words: t(3), at: p(5))
            #expect("\(b.says(t(0), t(1), p(2)))".uppercased() == t(7), "\(c.map(\.encoded))")
        }
    }

    /// Code says what a change did and what it did not do.
    @Test func theChatSaysWhatHappened() throws {
        for c in try doc("told") {
            let day = try #require(try doc("days").first { s($0, "name") == s(c, "day") }), f = DayMaker.frame(try plan(day), try read(day["wish"], DayWish()), now: now(day), wet: wet(day)), pool = try (day["pool"]?.items ?? []).map(place)
            var card = PlanCard.of(7, f, DayWish(), pool, DayMaker.make(f, pool))
            let here = card.stops.map { (name: card.pool[$0.place].name, time: $0.about) }, was = s(c, "was") == "same" ? here : c["was"]?.items?.map { l in let w = words(l); return (name: w[0], time: w[1]) }
            card.notes += words(c["none"]).map { "Nothing was found for \"\($0)\"." }
            if let was { card.changes = PlanCard.changes(was, here); if card.changes.isEmpty { card.changes = [PlanCard.same] } }
            #expect(card.told(try read(c["ask"], DayFinder.Ask()), s(c, "words"), had: was?.map(\.name), f.fixed, silent: c["silent"]?.flag == true) == s(c, "want"), "\(s(c, "name"))")
        }
    }

    /// "museum" as a name beside a search for museums is a kind of place. Its own name stays, and when nobody can say it stays too.
    @Test func aKindOfPlaceIsNoNameThatIsMissed() async throws {
        struct Judge: DayFinder.Web {
            var p: Double?
            func find(_ q: String) async throws -> [RentalBranch.Hit] { [] }
            func search(_ q: String) async -> [RentalBranch.Hit] { [] }
            func page(_ url: String) async -> String? { nil }
            func ask(_ system: String, _ user: String) async -> String? { nil }
            func country(_ town: String) async -> String? { nil }
            func listings(_ q: String) async -> [RentalBranch.Listing] { [] }
            func coords(_ address: String) async -> (lat: Double, lon: Double)? { nil }
            func progress(_ line: String) async {}
            func sure(_ question: String, _ state: JSON) async -> Double? { state["name"]?.text == "Net Loft" ? 0.9 : p }
        }
        var ask = DayFinder.Ask()
        ask.search = ["museums Kornmark"]; ask.places = ["museum", "Net Loft"]
        let d = try on()
        #expect(await DayFinder.named(ask, d, Judge(p: 0.1)).places == ["Net Loft"])
        #expect(await DayFinder.named(ask, d, Judge(p: 0.9)) == ask)
        #expect(await DayFinder.named(ask, d, Judge(p: nil)) == ask)
        ask.search = ["lunch Kornmark"]
        #expect(await DayFinder.named(ask, d, Judge(p: 0.1)).search == ["lunch Kornmark", "museum Kornmark"])
    }

    /// Wikipedia alone is no answer of the web search, so the card can say that it does not answer.
    @Test func aRefusedSearchIsNoEmptyOne() throws {
        let hit = WebHit(title: "Kornmark", url: "https://kornmark.example/", snippet: "")
        #expect(try DayDesk.answered(WebFound(hits: [hit])).count == 1 && DayDesk.answered(WebFound(hits: [])).isEmpty)
        #expect(throws: SearchRefused.self) { try DayDesk.answered(WebFound(hits: [hit], wikipedia: true)) }
    }

    @Test func aChangeKeepsWhatNobodySpokeOf() throws {
        for c in try doc("next") {
            func l(_ k: String) -> [DayPlace] { words(c[k]).map { DayPlace(name: $0, lat: 62.738, lon: 7.158) } }
            let n = PlanCard.next(try read(c["ask"], DayFinder.Ask()), "", try read(c["wish"], DayWish()), now: l("now"), rest: l("rest"), found: l("found"), from: s(c, "from"))
            #expect(n.pool.map { $0.name + ($0.must ? "!" : "") } == words(c["pool"]), "\(s(c, "name"))")
            #expect([n.wish.start, "\(n.most)", "\(n.core)"] == [s(c, "start"), s(c, "most"), s(c, "core")] && n.was == (c["was"]?.items ?? []).compactMap(\.count), "\(s(c, "name"))")
        }
    }

    /// What the card says goes to the folder and comes back as the same places, and what the person had put there keeps its entry.
    @Test func aPlanGoesIntoTheFolderAndComesBack() throws {
        let c = try doc("days")[0], f = DayMaker.frame(try plan(c), try read(c["wish"], DayWish()), now: now(c), wet: wet(c))
        var pool = try (c["pool"]?.items ?? []).map(place); pool[2].own = 44
        let card = PlanCard.of(7, f, DayWish(), pool, DayMaker.make(f, pool))
        #expect(PlanCard.of(card.text) == card)
        let rows = card.entries(at: .now).enumerated().map { i, e in var e = e; e.id = 60 + i; return e }
        #expect(rows.map(\.words) == ["Tarn Lighthouse", "Grenna Point"] && card.times == [44: card.stops[2].about])
        let back = PlanCard.places(TripStops.of(rows)) { s in pool.first { $0.name == s.name }?.spot }
        #expect(back == pool.prefix(2).map { p in var p = p; p.url = ""; return p })
    }
}
