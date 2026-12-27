import UIKit

/// The way to a place, or a search around the user, in the person's own maps app, see `app`. No address holds where the user is: Maps knows that itself.
enum MapLink {
    nonisolated static let name = "maps_open"
    nonisolated enum By: String { case driving, walking, cycling, transit
        var words: String { switch self { case .driving: "By car"; case .walking: "On foot"; case .cycling: "By bike"; case .transit: "By public transport" } }
        /// Its names in Google Maps and in the address of Apple Maps for apps, blank where there is none.
        fileprivate var google: String { self == .cycling ? "bicycling" : rawValue }
        fileprivate var apple: String { switch self { case .driving: "d"; case .walking: "w"; case .transit: "r"; case .cycling: "" } }
    }
    nonisolated static func by(_ s: String) -> By? {
        switch s.lowercased() {
        case "walk", "walking", "foot", "on foot": .walking
        case "bike", "bicycle", "bicycling", "cycling": .cycling
        case "transit", "bus", "train", "public transport": .transit
        case "drive", "driving", "car": .driving
        default: nil
        }
    }
    nonisolated static func directions(_ to: String, _ how: String) -> URL? {
        page("directions", [("destination", to)] + (by(how).map { [("mode", $0.rawValue)] } ?? []))
    }
    /// A way with a stop at each of `places`, the last of them as the end. A blank `from` is where the person is, and without `how` the app
    /// picks the way.
    nonisolated static func route(_ places: [String], from: String, _ how: String) -> URL? {
        guard let end = places.last else { return nil }
        let start = from.isEmpty ? [] : [("source", from)], stops = places.dropLast().map { ("waypoint", $0) }
        return page("directions", start + stops + [("destination", end)] + (by(how).map { [("mode", $0.rawValue)] } ?? []))
    }
    /// How many places a `route` takes before its end. Apple states no limit, so this one is ours.
    nonisolated static let most = 13
    nonisolated static func search(_ q: String) -> URL? { page("search", [("query", q)]) }
    /// A point that somebody else can open, for a message.
    nonisolated static func place(_ s: Spot) -> URL? { page("place", [("coordinate", PlaceText.coords(s).replacingOccurrences(of: " ", with: ""))]) }
    /// What `address`, made here, opens. Each map of the app goes through this one, so the person has one maps app everywhere.
    ///
    /// Where iOS lets the person choose a navigation app (since iOS 18.4 in the EU and iOS 26.2 in Japan) that one opens with geo-navigation:.
    /// Else Google Maps when it is there, else Apple Maps. The page of Apple Maps in the browser is the last way out.
    @MainActor static func app(_ address: URL) -> URL { app(address) { UIApplication.shared.canOpenURL($0) } }
    nonisolated static func app(_ address: URL, can: (URL) -> Bool) -> URL {
        guard let c = URLComponents(url: address, resolvingAgainstBaseURL: false), c.host == "maps.apple.com" else { return address }
        let fields = c.queryItems ?? []
        func has(_ k: String) -> String { fields.first { $0.name == k }?.value ?? "" }
        let to = has("destination"), stops = fields.filter { $0.name == "waypoint" }.compactMap(\.value), mode = By(rawValue: has("mode"))
        func open(_ s: String) -> Bool { URL(string: s).map(can) ?? false }
        let ways: [(String, () -> URL?)] = [
            ("geo-navigation://", { to.isEmpty ? link("geo-navigation:///place", [("address", has("query"))]) : link("geo-navigation:///directions", fields.compactMap { f in f.name == "mode" ? nil : (f.name, f.value ?? "") }) }),
            // Its address for apps has no place for stops on the way, and its page opens the app.
            ("comgooglemaps://", {
                if to.isEmpty { return link("comgooglemaps://", [("q", has("query"))]) }
                if !stops.isEmpty { return link("https://www.google.com/maps/dir/", [("api", "1"), ("origin", has("source")), ("destination", to), ("waypoints", stops.joined(separator: "|")), ("travelmode", mode?.google ?? "")]) }
                return link("comgooglemaps://", [("saddr", has("source")), ("daddr", to), ("directionsmode", mode?.google ?? "")])
            }),
            // Stops on the way and the bicycle are only in the address of the page, which the app takes too.
            ("maps://", { !stops.isEmpty || mode == .cycling ? address : to.isEmpty ? link("maps://", [("q", has("query"))]) : link("maps://", [("saddr", has("source")), ("daddr", to), ("dirflg", mode?.apple ?? "")]) }),
        ]
        return ways.first { open($0.0) }?.1() ?? address
    }
    private nonisolated static func link(_ start: String, _ fields: [(String, String)]) -> URL? {
        URL(string: start + "?" + fields.filter { !$0.1.isEmpty }.map { "\($0)=\(coded($1))" }.joined(separator: "&"))
    }
    private nonisolated static func page(_ path: String, _ fields: [(String, String)]) -> URL? {
        link("https://maps.apple.com/\(path)", fields)
    }
    private nonisolated static func coded(_ s: String) -> String {
        var free = CharacterSet.urlQueryAllowed
        free.remove(charactersIn: "&+=?#|")
        return s.addingPercentEncoding(withAllowedCharacters: free) ?? ""
    }

    static func open(_ to: String, _ by: String, _ search: String) async throws -> String {
        guard !to.isEmpty || !search.isEmpty else { throw ToolFault("Give to, or search.") }
        guard let u = to.isEmpty ? self.search(search) : directions(to, by), await UIApplication.shared.open(app(u)) else {
            throw ToolFault("Maps could not be opened. Caboose has to be on the screen for it.")
        }
        return to.isEmpty ? "Opened the maps app with a search for \(search) near the user. You do not see what it shows." : "Opened the maps app with the way to \(to). You do not see the route."
    }
}
