import SwiftData
import SwiftUI

/// An answer, the pages its searches found and the places the person said were not for them, for the chips and items of that answer.
struct AnswerPlaces {
    let answer: String, sources: [(title: String, url: String)], notForMe: [NotForMe.Place]
    /// An item whose chip is a place not for the person greys, with a tag. The stored answer stays as it was.
    func greys(_ text: String) -> Bool { !notForMe.isEmpty && Chips.of(text).contains { c in notForMe.contains { NotForMe.chipIs(c, $0) } } }
}

private struct AnswerPlacesKey: EnvironmentKey { static let defaultValue: AnswerPlaces? = nil }
extension EnvironmentValues {
    var answerPlaces: AnswerPlaces? { get { self[AnswerPlacesKey.self] } set { self[AnswerPlacesKey.self] = newValue } }
}

/// Gives an answer what its chips need to know about places.
struct WithAnswerPlaces<Content: View>: View {
    let answer: String, steps: [Step]
    @ViewBuilder let content: () -> Content
    @Query(sort: [SortDescriptor(\NotSuggested.at, order: .reverse), SortDescriptor(\NotSuggested.number, order: .reverse)]) private var listed: [NotSuggested]
    var body: some View {
        var seen = Set<String>()
        let sources = steps.flatMap { $0.sources ?? [] }.filter { seen.insert($0.url).inserted }.map { (title: $0.title, url: $0.url) }
        content().environment(\.answerPlaces, AnswerPlaces(answer: answer, sources: sources, notForMe: listed.map(\.place)))
    }
}

/// The words of an item that is not for the person, greyed, with its tag under them.
struct NotForMeItem<Words: View>: View {
    @ViewBuilder let words: () -> Words
    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            words().foregroundStyle(Ink.soft)
            Text(NotForMe.notForMe).voice(.smallStrong, Ink.soft).padding(.horizontal, 6).padding(.vertical, 1)
                .overlay { RoundedRectangle(cornerRadius: 4).stroke(Ink.edge, lineWidth: 1) }
        }
        .accessibilityElement(children: .combine)
    }
}

/// Which page of an answer's sources a held chip belongs to, for the Not for me row of its sheet.
enum NotForMeChip {
    /// A pick of the decision model counts only above this.
    private static let at = 0.6, none = "none"

    static func place(_ chip: String, _ source: (title: String, url: String), kind: Chips.Kind?) -> NotForMe.Place {
        let c = chip.trimmingCharacters(in: .whitespacesAndNewlines)
        return NotForMe.Place(name: NotForMe.titleName(source.title), address: kind == .address ? c : "", host: NotForMe.host(source.url), phone: kind == .phone ? c : "")
    }

    /// Code first; when code cannot tell, the decision model picks among the titles or none. Nil means no row: nothing rather than a guess.
    @MainActor static func find(_ app: AppModel, _ chip: String, _ places: AnswerPlaces) async -> (title: String, url: String)? {
        let sources = places.sources
        if sources.isEmpty { return nil }
        if let i = NotForMe.chipSource(chip, sources) { return sources[i] }
        guard app.list?.decider != nil else { return nil }
        var options = sources.prefix(12).enumerated().map { ("s\($0.offset)", String($0.element.title.prefix(120))) }
        options.append((none, "None of these: the text is not of a place one of these pages is about"))
        let q = Question(name: "source", words: "The person holds the text \"\(chip.prefix(160))\" in this answer. Which page found for the answer is about the place, business or person this text belongs to?", options: options)
        let said = await app.decide([q], .obj(("text", .string(String(chip.prefix(160)))), ("answer", .string(String(places.answer.prefix(1_500))))), seconds: 3)
        guard let best = said.odds("source")?.max(by: { $0.value < $1.value }), best.key != none, best.value >= at, let i = Int(best.key.dropFirst()), sources.indices.contains(i) else { return nil }
        return sources[i]
    }
}
