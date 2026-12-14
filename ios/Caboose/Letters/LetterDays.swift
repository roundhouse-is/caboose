import Foundation

/// A length of time as a letter gives it.
nonisolated struct Period: Hashable, Sendable, CustomStringConvertible {
    enum Unit: String { case day, week, month, year, workday }
    let n: Int, unit: Unit
    var description: String { "\(n) \(unit == .workday ? "working day" : unit.rawValue)\(n == 1 ? "" : "s")" }
}
nonisolated extension Period {
    private static let form = Finder(#"^(\d{1,3}) (working day|day|week|month|year)s?$"#)
    /// From "1 month", as it is asked of the model and kept.
    init?(_ s: String) {
        guard let m = Self.form.groups(s.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()).first, let n = m[1].flatMap({ Int($0) }), n > 0, let u = m[2] else { return nil }
        self.init(n: n, unit: u == "working day" ? .workday : Unit(rawValue: u) ?? .day)
    }
}

/// How one country counts the days of a letter, see docs/architecture/letters.md for the laws. Where two readings are possible the earlier day
/// is taken, so days in the post are never added and a last day on a weekend is not moved.
nonisolated struct DayRule: Sendable {
    /// `name` as it stands in a sentence, and `how` the day of the letter counts, for the card.
    let country: String, name: String, how: String, less: Int
    /// The last day of `p`, which runs from the letter of `from`. Nil for what depends on the holidays of a place.
    func last(_ p: Period, _ from: Day) -> Day? {
        switch p.unit {
        case .day: from.plus(days: p.n - less)
        case .week: from.plus(days: 7 * p.n - less)
        // A month without such a day ends on its last one.
        case .month: from.plus(months: p.n).plus(days: -less)
        case .year: from.plus(months: 12 * p.n).plus(days: -less)
        case .workday: nil
        }
    }
}

/// Finds periods in a sentence and knows the countries whose rules are kept. No model counts anything.
nonisolated enum LetterDays {
    static let rules = [
        DayRule(country: "DE", name: "Germany", how: "The day of the letter itself does not count (sections 187 and 188 BGB).", less: 0),
        // Laws there say both "after" and "beginning with" a day, and the second ends one day earlier.
        DayRule(country: "GB", name: "the UK", how: "The day of the letter counts as the first one.", less: 1),
    ]
    static func rule(_ country: String) -> DayRule? { rules.first { $0.country == country } }

    /// Numbers as letters write them out. One that is not here is not guessed.
    private static let numbers: [String: Int] = {
        let all: [(String, Int)] = [
            ("ein|eine|einer|eines|einem|einen|a|an|one|un|une|uno|una|een|één", 1), ("zwei|two|deux|dos|due|twee", 2), ("drei|three|trois|tres|tre|drie", 3), ("vier|four|quatre|cuatro|quattro", 4),
            ("fünf|five|cinq|cinco|cinque|vijf", 5), ("sechs|six|seis|sei|zes", 6), ("sieben|seven|sept|siete|sette|zeven", 7), ("acht|eight|huit|ocho|otto", 8), ("neun|nine|neuf|nueve|nove|negen", 9),
            ("zehn|ten|dix|diez|dieci|tien", 10), ("zwölf|twelve|douze|doce|dodici|twaalf", 12), ("vierzehn|fourteen|quatorze|catorce|quattordici|veertien", 14), ("quinze|quince|quindici|fifteen|vijftien", 15),
            ("zwanzig|twenty|vingt|veinte|venti|twintig", 20), ("einundzwanzig|twenty-one", 21), ("achtundzwanzig|twenty-eight", 28), ("dreißig|dreissig|thirty|trente|treinta|trenta|dertig", 30), ("sechzig|sixty|soixante|sesenta|sessanta|zestig", 60), ("neunzig|ninety|noventa|novanta|negentig", 90),
        ]
        return Dictionary(all.flatMap { w, n in w.split(separator: "|").map { (String($0), n) } }) { one, _ in one }
    }()
    private static let units: [(Period.Unit, String)] = [
        (.workday, "werktage?n?|arbeitstage?n?|(?:working|business) days?|jours ouvr(?:és|ables)|días hábiles|giorni lavorativi|werkdagen"),
        (.day, "(?:calendar |clear |kalender)?days?|(?:kalender)?tage?n?s?|tägigen?|jours?|días?|giorn[oi]|dag(?:en)?"),
        (.week, "weeks?|wochen?|wöchigen?|semaines?|semanas?|settiman[ae]|we(?:ek|ken)"), (.month, "months?|monate?n?s?|monatigen?|mois|mes(?:es)?|mes[ei]|maand(?:en)?"),
        (.year, "years?|jahre?n?s?|ans?|années?|años?|ann[oi]|jaar"),
    ]
    // "zwei (2) Wochen", "14-day", "two full weeks".
    private static let span = Finder(#"(?i)(?<![\p{L}\d.,])(\d{1,3}|"# + numbers.keys.sorted { ($0.count, $0) > ($1.count, $1) }.joined(separator: "|") + #")(?:\s*\((?:\d{1,3}|\p{L}+)\))?[\s-]+(?:vollen? |volle[rs] |full |whole )?(?:"#
        + units.map { "(\($0.1))" }.joined(separator: "|") + #")(?!\p{L})"#)

    static func find(_ text: String) -> [Period] {
        span.groups(text).reduce(into: []) { out, m in
            let word = (m[1] ?? "").lowercased()
            guard let n = Int(word) ?? numbers[word], n > 0, let u = units.indices.first(where: { m[$0 + 2] != nil }) else { return }
            let p = Period(n: n, unit: units[u].0)
            if !out.contains(p) { out.append(p) }
        }
    }
}
