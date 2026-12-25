import UIKit

/// The way to a place, or a search around the user, in the maps app. No address holds where the user is: Maps knows that itself.
enum MapLink {
    nonisolated static let name = "maps_open"
    nonisolated enum By: String { case driving, walking, cycling, transit
        var words: String { switch self { case .driving: "By car"; case .walking: "On foot"; case .cycling: "By bike"; case .transit: "By public transport" } }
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
    /// Apple Maps with a stop at each of `places`, the last of them as the end. A blank `from` is where the person is, and without `how` the app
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
    private nonisolated static func page(_ path: String, _ fields: [(String, String)]) -> URL? {
        var free = CharacterSet.urlQueryAllowed
        free.remove(charactersIn: "&+=?#")
        return URL(string: "https://maps.apple.com/\(path)?" + fields.map { "\($0)=\($1.addingPercentEncoding(withAllowedCharacters: free) ?? "")" }.joined(separator: "&"))
    }

    static func open(_ to: String, _ by: String, _ search: String) async throws -> String {
        guard !to.isEmpty || !search.isEmpty else { throw ToolFault("Give to, or search.") }
        guard let u = to.isEmpty ? self.search(search) : directions(to, by), await UIApplication.shared.open(u) else {
            throw ToolFault("Maps could not be opened. Caboose has to be on the screen for it.")
        }
        return to.isEmpty ? "Opened the maps app with a search for \(search) near the user. You do not see what it shows." : "Opened the maps app with the way to \(to). You do not see the route."
    }
}
