@testable import Caboose
import Foundation
import Testing

/// The shared cases of `packing.json`, which the Android app runs too, and what a tick keeps.
struct PackingTests {
    private final class Here {}
    private func cases(_ k: String) throws -> [JSON] {
        let url = try #require(Bundle(for: Here.self).url(forResource: "packing", withExtension: "json"))
        return try #require(JSON.parse(String(contentsOf: url, encoding: .utf8))?[k]?.items)
    }
    private func data(_ o: JSON) throws -> PackData { try o["data"].map { try JSONDecoder().decode(PackData.self, from: Data($0.encoded.utf8)) } ?? PackData() }
    private func day(_ o: JSON?) -> Day? { o?.text.flatMap { Day($0) } }
    private func list(_ o: JSON, _ k: String) -> [[JSON]] { (o[k]?.items ?? []).map { $0.items ?? [] } }
    private func info(_ o: JSON) -> MedicineInfo {
        var i = MedicineInfo()
        i.perDay = o["per_day"]?.text.flatMap { Double($0.replacing(",", with: ".")) }; i.asNeeded = o["as_needed"]?.flag ?? false
        i.pack = o["pack"]?.count; i.began = o["began"]?.text ?? ""; i.left = o["left"]?.count; i.counted = o["counted"]?.text ?? ""
        i.needs = o["needs"]?.count; i.stage = o["stage"]?.text ?? "order"; i.ordered = o["ordered"]?.text ?? ""; i.earliest = o["earliest"]?.text ?? ""
        return i
    }
    private func input(_ o: JSON) throws -> Packing.Input {
        let first = day(o["first"]), last = day(o["last"]), today = try #require(day(o["today"]))
        let stops = list(o, "stops").map { s in TripTown(place: s[0].text ?? "", from: s.count > 1 ? day(s[1]) : nil, to: s.count > 2 ? day(s[2]) : nil, source: "", bookings: [], cancelled: s.count > 3 && s[3].flag == true) }
        var i = Packing.Input(today: today, first: first, last: last, data: try data(o), home: o["home"]?.text ?? "")
        i.lands = list(o, "lands").map { .init(code: $0[0].text!, name: $0[1].text!) }; i.flight = o["flight"]?.flag ?? false
        i.cars = list(o, "cars").map { .init(entry: $0[0].count!, day: day($0[1])!) }
        i.brings = (o["brings"]?.items ?? []).map { .init(entry: $0["entry"]!.count!, booking: $0["booking"]!.count!, text: $0["text"]!.text!, what: $0["what"]!.text!, day: day($0["day"])!, from: $0["from"]?.text ?? "") }
        i.ways = list(o, "ways").map { .init(name: $0[0].text!, flight: $0[1].text == "flight", ticket: $0[2].flag!) }
        i.meds = (o["meds"]?.items ?? []).map { .init(id: $0["id"]!.count!, name: $0["name"]!.text!, strength: $0["strength"]?.text ?? "", info: info($0)) }
        i.closed = list(o, "closed").map { .init(from: day($0[0])!, to: day($0[1])!, words: "") }; i.locked = o["locked"]?.flag ?? false
        i.days = Packing.days(TripFrame(stops: stops, first: first, last: last, month: false, days: "", who: [], whoLine: "", compare: [], asks: [], today: today))
        i.skies = Dictionary(uniqueKeysWithValues: (o["sky"]?.fields ?? []).map { f in
            (f.key, Packing.Sky(found: f.value["found"]?.flag, at: f.value["at"]?.text.flatMap { try? Date($0, strategy: .iso8601) }, days: Dictionary(uniqueKeysWithValues: (f.value["days"]?.fields ?? []).map { d in
                let x = d.value.items ?? []
                return (Day(d.key)!, Packing.Air(high: x[0].double!, low: x[1].double!, chance: x.count > 2 ? x[2].count : nil, mm: x.count > 3 ? x[3].double ?? 0 : 0, snow: x.count > 4 && x[4].flag == true))
            })))
        })
        i.net = Packing.Net(rawValue: o["net"]?.text ?? "fine")!; i.units = WeatherCard.Units(rawValue: (o["units"]?.text ?? "metric").lowercased())!
        i.zone = TimeZone(identifier: o["zone"]?.text ?? "UTC")!
        i.things = list(o, "things").map { .init(id: $0[0].word!, text: $0[1].text!, always: $0[2].flag!) }
        return i
    }

    private func text(_ s: Packing.Sheet) -> [String] {
        Packing.Kind.allCases.flatMap { k -> [String] in
            let g = s.group(k)
            func info(_ i: Packing.Info?) -> [String] { i.map { ["> " + [$0.title, $0.note].filter { !$0.isEmpty }.joined(separator: ". ")] } ?? [] }
            var l = k == .medicines ? s.runsOut.map { ($0.collect ? "!c " : "! ") + "\($0.title). \($0.text)" } : k == .clothes ? info(s.early) : []
            l += (g?.lines ?? []).map { "[\($0.ticked ? "x" : " ")] \($0.key) \($0.number): " + [$0.title, $0.note].filter { !$0.isEmpty }.joined(separator: ". ") }
            if let f = g?.foot, !f.isEmpty { l.append("- \(f)") }
            l += k == .papers ? info(s.tickets) : k == .medicines ? s.locked ? ["> locked"] : info(s.abroad) : []
            return l.isEmpty ? [] : ["# " + s.title(k)] + l
        }
    }
    private func check(_ c: JSON) throws {
        let name = c["name"]?.text ?? "", s = Packing.of(try input(try #require(c["in"])))
        if let l = c["list"]?.items { #expect(text(s) == l.compactMap(\.text), "\(name)") }
        if let w = c["row"]?.text { #expect(s.row == w, "\(name)") }
        if let w = c["still"]?.text { #expect(s.still == w, "\(name)") }
        if let l = c["out"]?.items { #expect(s.out.map(\.title) == l.compactMap(\.text), "\(name)") }
        for f in c["spoken"]?.fields ?? [] { #expect(s.groups.flatMap(\.lines).first { $0.key == f.key }?.spoken == f.value.text, "\(name)") }
    }

    @Test func eachCaseHasItsLines() throws { for c in try cases("cases") { try check(c) } }
    @Test func tenTripsHaveTheirClothes() throws { for c in try cases("trips") { try check(c) } }

    @Test func theRowStandsWhereItBelongs() throws {
        for c in try cases("at") { #expect(Packing.at(try data(c), first: day(c["first"]), last: day(c["last"]), today: day(c["today"])!, dead: c["dead"]?.flag ?? false).rawValue == c["at"]?.text, "\(c["name"]?.text ?? "")") }
    }

    @Test func aTripMovesTheOrderDay() throws {
        for c in try cases("orders") {
            let trips = list(c, "trips").map { HealthOrders.Away(first: day($0[0])!, last: day($0[1])!) }, name = c["name"]?.text ?? ""
            let p = HealthOrders.plan(name: "Ramipril", info: info(try #require(c["medicine"])), region: "GB", trips: trips)
            #expect(p.orderBy?.iso ?? "" == c["order_by"]?.text ?? "", "\(name)")
            #expect(p.line ?? "" == c["line"]?.text ?? "", "\(name)")
        }
    }

    private func line(_ key: String, _ title: String, _ n: Int, _ ticked: Bool = false) -> Packing.Line { .init(key, title, "", number: n, ticked: ticked) }

    @Test func aTickKeepsItsNumberAndNoNameOfAMedicine() {
        let d = PackData().tick(line("wear:warm", "Warm clothes for 3 days", 3)).tick(line("med:7", "Ramipril 5 mg: 10", 10))
        #expect(d.ticks == ["wear:warm": 3, "med:7": 10]); #expect(d.words == ["wear:warm": "Warm clothes for 3 days"])
        var t = TripData(); t.pack = d
        #expect(!t.text.contains("Ramipril")); #expect(TripData.of(t.text).pack == d)
        #expect(d.tick(line("wear:warm", "", 3, true)).tick(line("med:7", "", 10, true)) == PackData())
    }

    @Test func aTripWithoutAListIsWrittenAsBefore() {
        #expect(TripData().text == ""); #expect(!TripData(from: "2027-04-12").text.contains("pack"))
        #expect(TripData.of(#"{"from":"2027-04-12"}"#).pack == PackData())
    }

    /// Undo takes back one step, and what was done since then stays.
    @Test func undoTakesBackOnlyItsStep() {
        let d = PackData().add("Tripod").tick(line("own:1", "Tripod", 1)), later = line("paper:id", "Passport or ID card", 1), same = d.tick(later)
        func back(_ act: (PackData) -> PackData, _ since: ((PackData) -> PackData)? = nil) -> PackData { (since ?? { $0.tick(later) })(act(d)).undo(d, act(d)) }
        #expect(back { $0.takeOut("own:1") } == same); #expect(back { var d = $0; d.on = PackData.no; return d } == same); #expect(back { $0.change(1, "Small tripod") } == same)
        #expect(back { $0.always(1, "44") } == same); #expect(back { var d = $0; d.ticks = [:]; d.words = [:]; return d } == same)
        let two = back({ $0.always(1, "44") }, { $0.add("Adapter") })
        #expect(two.own.map(\.text) == ["Adapter", "Tripod"]); #expect(Set(two.ticks.keys) == ["own:2"])
    }

    @Test func ownThingsKeepTheirNumbers() {
        let d = PackData().add("Tripod\n\n  Boots for Mia \n" + String(repeating: "x", count: 300))
        #expect(d.own == [.init(id: 1, text: "Tripod"), .init(id: 2, text: "Boots for Mia"), .init(id: 3, text: String(repeating: "x", count: 200))])
        let ticked = d.tick(line("own:1", "Tripod", 1)), changed = ticked.change(1, "Small tripod"), moved = ticked.always(1, "44")
        #expect(changed.own[0].text == "Small tripod"); #expect(changed.words["own:1"] == "Small tripod")
        #expect(moved.ticks == ["me:44": 1]); #expect(moved.words == ["me:44": "Tripod"]); #expect(moved.own.map(\.id) == [2, 3])
        #expect(d.takeOut("own:2").out == ["own:2"]); #expect(d.takeOut("own:2").bringBack("own:2") == d)
    }

    /// A backup gives entries other numbers. A tick goes with its thing or goes, and never stands on another one.
    @Test func ticksGoWithTheirThings() {
        var d = PackData()
        d.ticks = ["med:7": 10, "med:9": 0, "bring:41": 1, "me:a": 1, "me:b": 1, "own:1": 1, "wear:warm": 3]; d.words = ["bring:41": "Licence", "me:b": "Charger"]; d.out = ["me:a", "bring:50"]
        let r = d.renumbered(entry: { [41: 7][$0] }, medicine: { [7: 9][$0] }, thing: { ["a": "1"][$0] })
        #expect(r.ticks == ["med:9": 10, "bring:7": 1, "me:1": 1, "own:1": 1, "wear:warm": 3]); #expect(r.words == ["bring:7": "Licence"]); #expect(r.out == ["me:1"])
    }
}
