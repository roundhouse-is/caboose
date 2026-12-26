#if DEBUG
import Foundation

/// An invented trip with a packing list: `packing`, and `packingtrip` that stays on the page of the trip. The lookup and the forecast answer from here.
enum DebugPack {
    static let seeds: Set<String> = ["packing", "packingtrip"], things = [("Charger", true), ("Ear plugs", true), ("Swimwear", true), ("Hiking boots", false)]
    private nonisolated static let zone = "Europe/Oslo", spots = ["Selvhaven": Spot(lat: 60.39, lon: 5.32), "Kornmark": Spot(lat: 62.74, lon: 7.16)]

    static func seed(_ app: AppModel, _ seed: String) -> [Router.Page] {
        let ctx = app.store.context, at = Date(timeIntervalSince1970: 1_790_000_000)
        for old in app.store.everyFolder where old.name == "Spring in Nordmark" || old.isHealth { ctx.delete(old) }
        let made = things.map { t, on in let m = Memory(text: t, learned: false); m.topic = AboutMe.pack; m.pinned = on; ctx.insert(m); return m }
        let f = Folder(name: "Spring in Nordmark", at: .now)
        f.given = "Spring in Nordmark"; f.state = .kept; f.said = Folder.none; f.kindName = Folder.tripKind
        f.trip = TripData(stops: ["Selvhaven", "Kornmark"].map { TripStated(place: $0, source: TripStated.line) }, from: "2027-04-12", to: "2027-04-19", seen: ["Selvhaven", "Kornmark"])
        f.trip.pack = PackData().add("Tripod").takeOut(Packing.me + made[2].id.uuidString)
        ctx.insert(f); app.store.number(f)
        func booked(_ words: String, _ start: String, _ leg: Leg) -> FolderEntry { var e = FolderEntry(id: f.numbered(), kind: .plan, words: words, value: start, quote: "", mail: 0, at: at); e.plan = leg.text; return e }
        let selvhaven = TripSpot(name: "Selvhaven", zone: zone), kornmark = TripSpot(name: "Kornmark", zone: zone)
        f.entries = [
            booked("Flight NV 210", "2027-04-12T10:40", Leg(type: Leg.flight, number: "NV 210", name: "Nordvind", from: TripSpot(name: "Berlin", zone: "Europe/Berlin"), to: selvhaven, end: "2027-04-12T12:40")),
            booked("Pension Lind", "2027-04-12T15:00", Leg(type: Leg.stay, name: "Pension Lind", from: selvhaven, end: "2027-04-15T10:00")),
            booked("Rental car", "2027-04-15T09:30", Leg(type: Leg.car, name: "Kestrel Cars", from: selvhaven, to: kornmark, end: "2027-04-19T12:00")),
            booked("Hotel Brygga", "2027-04-15T15:00", Leg(type: Leg.stay, name: "Hotel Brygga", from: kornmark, end: "2027-04-19T11:00")),
        ]
        let h = Folder(name: "Your health", at: .now); h.kindName = Folder.healthKind; h.state = .kept
        ctx.insert(h); app.store.number(h)
        func medicine(_ name: String, _ words: String, _ plan: String) -> FolderEntry {
            var e = FolderEntry(id: h.numbered(), kind: .medicine, words: words, value: name, quote: "", mail: 0, at: at); e.plan = plan; e.fix = .mine; return e
        }
        h.entries = [medicine("Ramipril", "5 mg", #"{"per_day":1,"pack":28,"began":"2027-03-21"}"#), medicine("Ibuprofen", "400 mg", #"{"as_needed":true}"#), medicine("Loratadine", "10 mg", "{}")]
        if Debug.lockMode == "off" { app.settings.lockOn = false }
        var asks = PackSky.Asks()
        asks.folder = URL.temporaryDirectory.appending(path: "packing-\(UUID().uuidString)")
        asks.lookup = { spots[$0].map { [PackSky.Found(spot: $0, zone: zone, code: "NM")] } ?? [] }
        asks.land = { _ in "Nordmark" }; asks.online = { true }
        let now = PackDesk(app).now
        asks.sky = { s, _ in Met.Answer(body: forecast(now, cold: s.lat < 61), at: now, until: now + 3_600) }
        PackSky.asks = asks
        app.leave.eta = { _, _, _, _ in .nothing }
        try? ctx.save()
        return seed == "packing" ? [.folder(f.id), .pack(f.id)] : [.folder(f.id)]
    }
    /// Eight days: cold where it rains, and from mild to warm in the other town. The last day of the trip is not in it.
    private nonisolated static func forecast(_ now: Date, cold: Bool) -> Data {
        var cal = Calendar(identifier: .gregorian); cal.timeZone = TimeZone(identifier: zone)!
        let rows = (0..<(8 * 24)).map { h -> String in
            let t = Date(timeIntervalSince1970: (now.timeIntervalSince1970 / 3_600).rounded(.down) * 3_600 + Double(h) * 3_600), n = cal.component(.day, from: t), wet = cold && n == 13
            let high = cold ? Double(n) - 4 : n < 17 ? 16 : 24, temp = (11...17).contains(cal.component(.hour, from: t)) ? high : high - 6
            return "{\"time\":\"\(t.ISO8601Format())\",\"data\":{\"instant\":{\"details\":{\"air_temperature\":\(temp),\"wind_speed\":3}},\"next_1_hours\":{\"summary\":{\"symbol_code\":\"\(wet ? "rain" : "cloudy")\"},\"details\":{\"precipitation_amount\":0,\"probability_of_precipitation\":\(wet ? 80 : 10)}}}}"
        }
        return Data("{\"properties\":{\"timeseries\":[\(rows.joined(separator: ","))]}}".utf8)
    }
}
#endif
