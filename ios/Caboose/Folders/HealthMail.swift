import Foundation

/// Pure helpers for health folder mail searches. No fixed word list: only the folder's own kept names.
nonisolated enum HealthMail {
    /// Distinct non-blank names for searching mail: folder name, kept practice, and other non-patient people.
    static func searchTerms(folderName: String, entries: [FolderEntry]) -> [String] {
        var seen = Set<String>()
        var out: [String] = []
        func add(_ raw: String) {
            let clean = raw.trimmingCharacters(in: .whitespacesAndNewlines)
            guard !clean.isEmpty else { return }
            let key = clean.lowercased()
            if seen.insert(key).inserted { out.append(clean) }
        }
        add(folderName)
        for e in entries where !e.gone {
            if e.kind == .person && e.label != "patient" {
                add(e.value)
            }
        }
        return out
    }

    /// Always looks back 2 calendar years on a health folder's first mail search (design review 2).
    static func sinceDate(today: Day) -> Day {
        today.plus(months: -24)
    }
}
