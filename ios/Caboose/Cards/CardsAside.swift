import Foundation

/// The cards of an answer away from the screen: in a copy, a document, read aloud and in a search.
nonisolated enum CardsAside {
    /// The cards of `steps` by their place, since some servers give every round the same ids.
    static func drawn(_ steps: [Step]) -> [FactCards.Drawn] {
        steps.enumerated().filter { $0.element.state == .done }.flatMap { i, s in
            [s.weather.map { _ in FactCards.Drawn(id: "\(i)", kind: "weather", card: nil) }, s.card.map { FactCards.Drawn(id: "\(i)", kind: $0.kind, card: $0) }].compactMap(\.self)
        }
    }
    /// The cards of an answer that are shown, in their order. A list stands there only when it is the answer, and of each kind only the last look.
    /// What was looked up for something that the answer did is in the steps, see `behind`.
    static func placed(_ steps: [Step], _ said: String) -> [FactCards.Placed] {
        let all = drawn(steps), acts = DoneCheck.changed(steps)
        return FactCards.arrange(all.enumerated().filter { i, d in !list(d) || !acts && !all[(i + 1)...].contains { $0.kind == d.kind } }.map(\.element), said)
    }
    private static func list(_ d: FactCards.Drawn) -> Bool { [FactCard.day, FactCard.mails, FactCard.contacts].contains(d.kind) }
    /// The places of the steps whose list is not under the answer.
    static func behind(_ steps: [Step]) -> Set<Int> {
        let shown = Set(placed(steps, "").map(\.id))
        return Set(drawn(steps).filter { list($0) && !shown.contains($0.id) }.compactMap { Int($0.id) })
    }

    /// All cards under an answer as plain lines, also those that are folded: a copy cannot be opened. `locked` closes the rows of a health folder.
    static func lines(_ steps: [Step], _ said: String, locked: Bool, now: Date = .now, zone: TimeZone = .current, twelve: Bool = Weather.twelve()) -> String {
        placed(steps, said).compactMap { Int($0.id) }.map { i in
            let s = steps[i]
            let l = s.card.map { FactCards.lines(FactCards.seen($0, locked: locked), now: now, zone: zone) } ?? s.weather?.lines(seen: now, twelve: twelve) ?? []
            return l.joined(separator: "\n")
        }.joined(separator: "\n\n")
    }

    private static let marks: Set<Character> = ["*", "`", "[", "]", "<", ">", "#", "|"]
    /// `lines` where Markdown is read: every line stays a line, and a sign in a title marks nothing.
    static func markdown(_ lines: String) -> String {
        lines.isEmpty ? "" : lines.components(separatedBy: "\n").map { l in
            let w = l.filter { !marks.contains($0) }
            return w.isBlank || w.hasPrefix("- ") ? w : "- " + w
        }.joined(separator: "\n")
    }

    static func aloud(_ steps: [Step], _ said: String, locked: Bool) -> String {
        FactCards.aloud(placed(steps, said).filter(\.open).compactMap { Int($0.id) }.compactMap { steps[$0].card }.map { FactCards.seen($0, locked: locked) })
    }
    static func words(_ steps: [Step], locked: Bool) -> String { steps.compactMap(\.card).map { FactCards.words($0, locked: locked) }.joined(separator: "\n") }
    /// The answer with what follows it, apart by an empty line.
    static func with(_ text: String, _ more: String) -> String { [text, more].filter { !$0.isBlank }.joined(separator: "\n\n") }
}

nonisolated extension WeatherCard {
    /// What the card shows before it is opened, as plain lines, for a copy.
    func lines(seen: Date = .now, twelve: Bool = false) -> [String] {
        let s = shown(seen: seen, twelve: twelve)
        return [s.head + ". " + s.asOf, [s.temp, s.sky, s.feels].filter { !$0.isEmpty }.joined(separator: ", "), "\(s.dayLabel): " + s.today.replacing(" · ", with: ", "), "\(s.rainLabel): \(s.rain)", "Wind: \(s.wind)", s.credit]
    }
}
