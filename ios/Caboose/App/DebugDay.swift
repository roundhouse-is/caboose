#if DEBUG
import Foundation

/// The invented trip that a day is planned on: `tripday`, with rain on it `tripdayrain`, with a booking that moved onto the plan `tripdaybroken`,
/// without a web search `tripdayweb`, and with pages that do not come `tripdaywait`. Everything that a plan asks for is answered here.
enum DebugDay {
    static let seeds: Set<String> = ["tripday", "tripdayrain", "tripdaybroken", "tripdayweb", "tripdaywait"]
    private static let zone = "Europe/Oslo"
    private nonisolated static let spots = ["2 Quay Street, Kornmark": Spot(lat: 62.74, lon: 7.16), "Kornmark": Spot(lat: 62.738, lon: 7.158), "8 Mill Lane, Kornmark": Spot(lat: 62.742, lon: 7.17),
                                            "1 Shore Path, Kornmark": Spot(lat: 62.78, lon: 7.05), "12 Harbour Street, Kornmark": Spot(lat: 62.739, lon: 7.15), "3 Church Road, Kornmark": Spot(lat: 62.736, lon: 7.165)]

    static func seed(_ app: AppModel, _ seed: String) -> UUID {
        let ctx = app.store.context
        for old in app.store.everyFolder where old.name == "Coast trip" { ctx.delete(old) }
        if !app.about.all.contains(where: { $0.text == "Eats vegetarian food" }) { app.about.add("Eats vegetarian food") }
        for m in app.about.all { m.pinned = true; m.topic = "food" }
        let f = Folder(name: "Coast trip", at: .now), at = Date(timeIntervalSince1970: 1_790_000_000), day = Day("2027-04-13")!
        f.given = "Coast trip"; f.state = .kept; f.said = Folder.none; f.kindName = Folder.tripKind
        f.trip = TripData(stops: [TripStated(place: "Kornmark", source: TripStated.line)], from: "2027-04-11", to: "2027-04-16", seen: ["Kornmark"])
        ctx.insert(f); app.store.number(f)
        func booked(_ words: String, _ start: String, _ leg: Leg) -> FolderEntry {
            var e = FolderEntry(id: f.numbered(), kind: .plan, words: words, value: start, quote: "", mail: 0, at: at); e.plan = leg.text; return e
        }
        func stop(_ name: String, _ address: String, _ about: String, _ stay: Int, _ hours: String, outside: Bool) -> FolderEntry {
            var e = TripStops.entry(name, address, day, about: about, at: at + 60)
            e.id = f.numbered(); e.plan = StopMark(on: day.iso, about: about, made: true, stay: stay, hours: hours, outside: outside).text; return e
        }
        let home = TripSpot(name: "Kornmark", address: "2 Quay Street, Kornmark", zone: zone), planned = seed == "tripdayrain" || seed == "tripdaybroken"
        f.entries = [
            booked("Fjord Rooms", "2027-04-11T15:00", Leg(type: Leg.stay, name: "Fjord Rooms", from: home, end: "2027-04-16T11:00")),
            booked("Rental car", "2027-04-11T12:00", Leg(type: Leg.car, number: "Compact, electric", name: "Nordic Wheels", from: home, to: home, end: "2027-04-16T12:00")),
            booked("Table at Tangmoor", seed == "tripdaybroken" ? "2027-04-13T11:30" : "2027-04-13T19:00", Leg(type: Leg.table, name: "Tangmoor", from: TripSpot(address: "8 Mill Lane, Kornmark", zone: zone))),
        ] + (planned ? [stop("Grenna Point", "1 Shore Path, Kornmark", "10:00", 45, "", outside: true), stop("Glass Museum", "3 Church Road, Kornmark", "11:30", 60, "Tuesday to Sunday 11:00-17:00", outside: false)] : [])
        func rows(_ wet: ClosedRange<Int>) -> String {
            (0..<24).map { h in "{\"time\":\"2027-04-13T\(h < 10 ? "0" : "")\(h):00:00Z\",\"data\":{\"instant\":{\"details\":{\"air_temperature\":6}},\"next_1_hours\":{\"summary\":{\"symbol_code\":\"rain\"},\"details\":{\"precipitation_amount\":\(wet.contains(h) ? 1.5 : 0)}}}}" }.joined(separator: ",")
        }
        let rain = seed == "tripdayrain" ? "{\"properties\":{\"timeseries\":[\(rows(8...9))]}}" : "{}"
        app.position.coords = { spots[$0].map { Located(spot: $0, zone: zone) } }
        app.leave.eta = { _, _, _, _ in .nothing }
        app.leave.live = true
        DayDesk.web = { _, _, says in Answers(refuses: seed == "tripdayweb", waits: seed == "tripdaywait", says: says) }
        DayDesk.forecast = { _ in Data(rain.utf8) }
        try? ctx.save()
        return f.id
    }

    private struct Answers: DayFinder.Web {
        let refuses: Bool, waits: Bool, says: (String) -> Void
        func find(_ q: String) async throws -> [RentalBranch.Hit] {
            if refuses { throw ToolFault("The web search does not answer.") }
            if q.contains("church") { return [] }
            if !q.contains("opening hours") { return [RentalBranch.Hit(url: "https://visit-kornmark.example/day", title: "A day in Kornmark")] }
            return q.contains("Glass") ? [RentalBranch.Hit(url: "https://glassmuseum-kornmark.example/visit", title: "Glass Museum Kornmark")]
                : q.contains("Fiskebrygga") ? [RentalBranch.Hit(url: "https://fiskebrygga.example/", title: "Fiskebrygga")] : []
        }
        func search(_ q: String) async -> [RentalBranch.Hit] { (try? await find(q)) ?? [] }
        func page(_ url: String) async -> String? {
            // Until the chat is closed.
            if waits { try? await Task.sleep(for: .seconds(3_600)); return nil }
            let (text, n) = url.contains("visit-korn") ? ("A day in Kornmark. Grenna Point has a wide view over the sound. The Glass Museum shows two hundred years of glass. Fiskebrygga serves the catch of the day at the harbour. ", 3)
                : url.contains("glass") ? ("Glass Museum, 3 Church Road, Kornmark. Opening hours: Tuesday to Sunday 11:00-17:00. ", 4) : ("Fiskebrygga, 12 Harbour Street, Kornmark. Open daily 11:30-21:00. ", 4)
            return String(repeating: text, count: n)
        }
        func ask(_ system: String, _ user: String) async -> String? {
            if system.contains("what a person wants to do") { return user.contains("end by 16:00") ? #"{"end":"16:00"}"# : user.contains("church") ? #"{"search":["churches Kornmark"]}"# : user.contains("later") ? #"{"later":60}"# : #"{"search":["coast walks Kornmark"]}"# }
            if system.contains("names places in") {
                return #"{"places":[{"name":"Grenna Point","eat":false,"outside":true,"minutes":45},{"name":"Fiskebrygga","eat":true,"outside":false,"minutes":60},{"name":"Glass Museum","eat":false,"outside":false,"minutes":90}]}"#
            }
            return system.contains("Glass") ? #"{"address":"3 Church Road, Kornmark","hours":"Tuesday to Sunday 11:00-17:00"}"# : #"{"address":"12 Harbour Street, Kornmark","hours":"Open daily 11:30-21:00"}"#
        }
        func country(_ town: String) async -> String? { "Norway" }
        func listings(_ q: String) async -> [RentalBranch.Listing] {
            let (name, address) = q.contains("Grenna") ? ("Grenna Point", "1 Shore Path, Kornmark") : q.contains("Glass") ? ("Glass Museum", "3 Church Road, Kornmark") : ("Fiskebrygga", "12 Harbour Street, Kornmark")
            return spots[address].map { [RentalBranch.Listing(name: name, address: address, lat: $0.lat, lon: $0.lon)] } ?? []
        }
        func coords(_ address: String) async -> (lat: Double, lon: Double)? { spots[address].map { ($0.lat, $0.lon) } }
        func progress(_ line: String) async { says(line) }
        func sure(_ question: String, _ state: JSON) async -> Double? { nil }
    }
}
#endif
