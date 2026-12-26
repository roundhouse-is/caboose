import CoreLocation
import Foundation

/// The town the iPhone is in, for the end of each message, so that an answer fits where the person is. Only from a position iOS already
/// has, when it may be read: nothing is asked, nothing is measured and an answer never waits for it. Not while Caboose is off the screen. The town and the country, no street
/// and no coordinates. Whoever needs more reads the position with the tool.
final class TownNow {
    /// Older than this the person may be in another town, in seconds.
    static let age = 3_600.0
    /// A position that is less exact than this does not say which town it is.
    static let within = 10_000.0
    /// As long as the phone moved less than this, the town is the one that was looked up.
    static let moved = 3_000.0

    /// The country is empty when the lookup has none.
    struct Town: Equatable { let name: String; var country = "" }
    /// A message goes without the town after this. The lookup goes on, for the next one.
    var wait = Duration.milliseconds(300)
    private var kept: (at: Spot, tongue: String, town: Town)?, looking: (at: Spot, work: Task<Town?, Never>)?

    /// Empty when it may not be told, is not known, or is not known yet.
    func line(_ p: Position) async -> String {
        guard p.allowed(), p.shown(), let at = p.last(), at.age <= Self.age, at.within >= 0, at.within <= Self.within, let t = await town(at.spot, p) else { return "" }
        return Self.words(t, age: at.age)
    }
    nonisolated static func words(_ t: Town, age: Double) -> String {
        "The phone is in or near \(t.country.isBlank || t.country == t.name ? t.name : "\(t.name), \(t.country)") (\(PlaceText.age(age)))."
    }

    // The town is not a fact about the person.

    nonisolated private static let told = try! NSRegularExpression(pattern: #"The phone is in or near (.{1,130}?) \((?:just now|\d+ \w+ ago)\)\."#)
    nonisolated private static let keeps = ["memory_save": "text", MemTools.save: "content"]
    /// What these found is about the town because the model gave it to them.
    nonisolated private static let here: Set = ["weather", "web_search", "web_fetch", "maps_open"]

    /// What is wrong with a fact the model wants to keep about the person, or nil. Models made "loves living in Selvhaven" of "I love it here": a
    /// town or country that only the end of a message named, and no word of the person and nothing that was read, is not kept. `messages`:
    /// what the model was sent.
    nonisolated static func slip(_ tool: String, _ arguments: String, _ messages: [JSON]) -> String? {
        guard let field = keeps[tool], let fact = Arguments(arguments)?.text(field) else { return nil }
        var names: [String: String] = [:], places: [String] = [], said = ""
        for m in messages {
            for c in m["tool_calls"]?.items ?? [] { if let id = c["id"]?.text { names[id] = c["function"]?["name"]?.text } }
            let role = m["role"]?.text, text = m["content"]?.text ?? (m["content"]?.items ?? []).compactMap { $0["text"]?.text }.joined(separator: "\n"), all = NSRange(text.startIndex..., in: text)
            if role == "assistant" || m["tool_call_id"]?.text.flatMap({ names[$0] }).map(here.contains) == true { continue }
            if role == "user" { for t in told.matches(in: text, range: all) { places += Range(t.range(at: 1), in: text).map { text[$0].components(separatedBy: ", ") } ?? [] } }
            said += told.stringByReplacingMatches(in: text, range: all, withTemplate: "") + "\n"
        }
        func named(_ place: String, _ text: String) -> Bool {
            text.range(of: "(?<!\\p{L})" + NSRegularExpression.escapedPattern(for: place) + "(?!\\p{L})", options: [.regularExpression, .caseInsensitive]) != nil
        }
        guard let slip = places.first(where: { !$0.isBlank && named($0, fact) && !named($0, said) }) else { return nil }
        return "\(slip) is only where the phone is now, and the user did not name it. Save the fact without it."
    }

    private func town(_ s: Spot, _ p: Position) async -> Town? {
        let tongue = Locale.current.identifier
        if let kept, kept.tongue == tongue, PlaceText.distance(kept.at, s) < Self.moved { return kept.town }
        let work: Task<Town?, Never>
        if let looking, PlaceText.distance(looking.at, s) < Self.moved { work = looking.work } else {
            work = Task { [weak self] in
                let t = await p.townHere(s)
                if let t { self?.kept = (s, tongue, t) }
                self?.looking = nil
                return t
            }
            looking = (s, work)
        }
        return await first(within: wait) { await work.value } ?? nil
    }
}
