import Foundation

/// What a second reading of a health paper does to the values that the first one gave. Pure, see health-again.json, which the Android app runs too.
nonisolated enum HealthAgain {
    private static func plain(_ s: String) -> String { s.trimmingCharacters(in: .whitespacesAndNewlines).lowercased() }
    private static func named(_ e: FolderEntry, _ name: String) -> Bool {
        let n = plain(name)
        return !n.isEmpty && (plain(e.value) == n || plain(e.was ?? "") == n)
    }

    /// The strength of a medicine is in its words, and one reading writes "5mg" where the other has "5 mg".
    private static func strength(_ e: FolderEntry) -> String { e.words.filter { !$0.isWhitespace }.replacing(",", with: ".").lowercased() }
    private static func strong(_ a: FolderEntry, _ b: FolderEntry) -> Bool { strength(a) == strength(b) }
    private static func quoted(_ a: FolderEntry, _ b: FolderEntry) -> Bool { !a.quote.isBlank && a.quote == b.quote }

    /// How an old entry is found for a new one, the surest way first.
    private static let ways: [@Sendable (FolderEntry, FolderEntry) -> Bool] = [
        { old, new in quoted(old, new) && named(old, new.value) && strong(old, new) },
        { old, new in quoted(old, new) && named(old, new.value) },
        { old, new in named(old, new.value) && strong(old, new) },
        // Taken out at 5 mg, a medicine says nothing of the same one at 10 mg.
        { old, new in named(old, new.value) && (!old.gone || old.kind != .medicine || strength(old).isEmpty || strength(new).isEmpty) },
        { old, new in quoted(old, new) },
    ]

    /// For each of `news` the entry of `had` that it gives again, or nil: of the same paper and kind, with the same name now or before the person
    /// changed it, or with the same sentence. An entry answers for one new value, so a second dose of a medicine is a value of its own. One that
    /// was removed answers for as many as have its name, and of a medicine only for its own strength.
    static func known(_ had: [FolderEntry], _ news: [FolderEntry]) -> [FolderEntry?] {
        var out = [FolderEntry?](repeating: nil, count: news.count), met = Set<Int>()
        for way in ways {
            for (i, new) in news.enumerated() where out[i] == nil {
                let hits = had.filter {
                    $0.kind == new.kind && $0.label == new.label && !$0.said && !$0.added && $0.mail == new.mail && (!met.contains($0.id) || $0.gone && named($0, new.value)) && way($0, new)
                }
                guard let old = hits.first(where: { !$0.gone }) ?? hits.first else { continue }
                out[i] = old; met.insert(old.id)
            }
        }
        for i in news.indices where out[i] == nil { out[i] = out[first(news, i)] }
        return out
    }

    /// Where the value at `i` stands first in `news`: twice in one answer is one value. A dose is the same with another sentence too.
    static func first(_ news: [FolderEntry], _ i: Int) -> Int {
        let new = news[i]
        return news.firstIndex {
            $0.kind == new.kind && $0.label == new.label && ($0.value == new.value && $0.words == new.words && $0.quote == new.quote || new.kind == .medicine && named($0, new.value) && strong($0, new))
        } ?? i
    }

    /// `old` as `new` has it, while the person has done nothing with it yet. Nil when it stays as it is.
    static func renewed(_ old: FolderEntry, _ new: FolderEntry) -> FolderEntry? {
        guard !old.gone, !old.mine, !old.confirmed, old.doubt == .awaits, named(old, new.value) else { return nil }
        let byPerson: Bool = switch old.kind {
        case .medicine: HealthOrders.parseInfo(old).links.contains { $0.by == "person" }
        case .diagnosis: HealthRead.parseInfo(old).chronic == "person"
        default: false
        }
        guard !byPerson else { return nil }
        var o = old
        o.value = new.value; o.words = new.words; o.quote = new.quote; o.at = new.at; o.plan = new.plan
        return o == old ? nil : o
    }
}
