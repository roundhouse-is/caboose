import Foundation

/// A point on the earth, in degrees.
nonisolated struct Spot: Equatable { let lat: Double, lon: Double }
/// One position. `within` is the radius in metres that iOS gives for it, `speed` is in metres a second. Both `speed` and `course` are below 0
/// when unknown, and `age` is in seconds.
nonisolated struct Fix { let spot: Spot, within: Double, age: Double; var speed = -1.0, course = -1.0 }
/// A place by name. `line` is the full address, `area` what is safe to put in a search: no street and no number.
nonisolated struct Place { let line: String, area: String }
/// Where an address is, with its time zone, which is blank when the lookup has none.
nonisolated struct Located: Equatable { let spot: Spot; var zone = "" }
/// A place somebody asked about: where it is and what the address lookup calls it.
nonisolated struct Target: Equatable { let spot: Spot, name: String }

/// The sums and the words of a position, as on Android. Models are poor at both, so they are done here.
nonisolated enum PlaceText {
    /// A position that is right to less than this names no street.
    static let rough = 1_000.0
    /// What coordinates are called, which have no name.
    static let point = "that point"
    /// Among places of the same name, one this close is the one that is meant.
    private static let near = 50_000.0
    private static let points = ["north", "north-east", "east", "south-east", "south", "south-west", "west", "north-west"]

    /// Great-circle distance in metres.
    static func distance(_ a: Spot, _ b: Spot) -> Double {
        let p1 = a.lat * .pi / 180, p2 = b.lat * .pi / 180
        let h = pow(sin((p2 - p1) / 2), 2) + cos(p1) * cos(p2) * pow(sin((b.lon - a.lon) * .pi / 360), 2)
        return 2 * 6_371_008.8 * asin(min(1, max(0, h)).squareRoot())
    }
    /// Where to look at the start to see `b`, in degrees from north.
    static func bearing(_ a: Spot, _ b: Spot) -> Double {
        let p1 = a.lat * .pi / 180, p2 = b.lat * .pi / 180, d = (b.lon - a.lon) * .pi / 180
        return (atan2(sin(d) * cos(p2), cos(p1) * sin(p2) - sin(p1) * cos(p2) * cos(d)) * 180 / .pi + 360).truncatingRemainder(dividingBy: 360)
    }
    static func compass(_ degrees: Double) -> String { points[Int((degrees / 45).rounded()) % 8] }

    /// Never finer than it is worth: 10 m steps, then 100 m, then whole kilometres.
    static func length(_ m: Double) -> String {
        if m < 10 { return "less than 10 m" }
        if m < 995 { return "\(Int((m / 10).rounded()) * 10) m" }
        return m < 99_950 ? String(format: "%.1f km", m / 1_000) : "\(Int((m / 1_000).rounded())) km"
    }
    static func age(_ seconds: Double) -> String {
        let s = Int(max(0, seconds))
        func n(_ v: Int, _ w: String) -> String { "\(v) \(w)\(v == 1 ? "" : "s") ago" }
        return s < 10 ? "just now" : s < 60 ? "\(s) seconds ago" : s < 3_600 ? n(s / 60, "minute") : s < 86_400 ? n(s / 3_600, "hour") : n(s / 86_400, "day")
    }
    /// As many decimals as the position is worth: five are a metre, two are a kilometre.
    static func coords(_ s: Spot, within: Double = 0) -> String { String(format: within >= rough ? "%.2f, %.2f" : "%.5f, %.5f", s.lat, s.lon) }

    /// "47.3769, 8.5417", or nil when `s` is the name of a place.
    static func spot(_ s: String) -> Spot? {
        let pair = /^\(?\s*(?:geo:)?([-+]?\d{1,3}(?:\.\d+)?)\s*[,; ]\s*([-+]?\d{1,3}(?:\.\d+)?)\s*\)?$/
        guard let m = s.trimmingCharacters(in: .whitespacesAndNewlines).firstMatch(of: pair), let lat = Double(m.1), let lon = Double(m.2), abs(lat) <= 90, abs(lon) <= 180 else { return nil }
        return Spot(lat: lat, lon: lon)
    }
    /// The nearest of the same name is meant when it is close by.
    static func pick(_ all: [Target], near: Spot?) -> Target? {
        if let near, let t = all.min(by: { distance(near, $0.spot) < distance(near, $1.spot) }), distance(near, t.spot) <= Self.near { return t }
        return all.first
    }
    /// Whether to stop looking. At first only a sharp position will do, later any that tells the street, at the end whatever there is.
    static func enough(_ within: Double, waited seconds: Double, precise: Bool) -> Bool { !precise || within <= (seconds < 7 ? 25 : seconds < 12 ? 60 : 200) }
    /// Addresses come from a lookup service, so they stay on one line.
    static func flat(_ s: String, _ most: Int = 160) -> String { CalendarRead.flat(s, most) }

    /// `late`: no new position came in time and `f` is the last one iOS had.
    static func here(_ f: Fix, _ p: Place?, precise: Bool, late: Bool, now: Date = .now, zone: TimeZone = .current) -> String {
        let blurred = !precise || f.within >= rough
        var out: [String] = []
        if late { out.append("No new position came in time, which is common indoors. This is the last one the phone had, from \(age(f.age)). Tell the user how old it is: they may have moved since.") }
        if let p {
            if !blurred, !p.line.isEmpty { out.append((f.within > 60 ? "Near: " : "Here: ") + p.line) }
            if !p.area.isEmpty { out.append("Area: \(p.area)") }
        } else { out.append("No address: this phone could not look one up. The coordinates are right.") }
        out.append("Position: \(coords(f.spot, within: blurred ? max(f.within, rough) : f.within)), right to about \(length(max(f.within, 10)))" + (late ? "." : ", \(age(f.age))."))
        if !precise { out.append("iOS gives Caboose only the approximate location, so the street is not known. That is enough for a search. The user can turn on the precise one in the Settings app under Caboose, Location.") }
        if f.speed >= 1.5, !late { out.append("Moving at about \(Int((f.speed * 3.6).rounded())) km/h" + (f.course >= 0 ? " towards the \(compass(f.course))." : ".")) }
        if !blurred, f.within <= 100, let link = MapLink.place(f.spot) { out.append("Link to share in a message: \(link.absoluteString)") }
        let day = DateFormatter()
        day.locale = Locale(identifier: "en_US_POSIX"); day.timeZone = zone; day.dateFormat = "EEE d MMM yyyy, HH:mm"
        out.append("Time: \(day.string(from: now)). In a web search or a page address use the town or area, not the coordinates.")
        return out.joined(separator: "\n")
    }
    /// `from` is nil for the user's own position, which is only right to `within` metres.
    static func way(from: String?, _ a: Spot, _ to: Target, within: Double = 0) -> String {
        let m = distance(a, to.spot)
        let sum = m <= within ? "It is within the \(length(within)) this position is right to, so the user is there or close by."
            : "\(length(m)) in a straight line from \(from ?? "here"), to the \(compass(bearing(a, to.spot))). By road it is longer. maps_open shows the route and the travel time."
        return "To \(to.name) (\(coords(to.spot))): \(sum)"
    }
}
