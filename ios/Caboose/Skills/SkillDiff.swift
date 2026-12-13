import Foundation

/// The lines of a skill before and after a change. `change` numbers the places that a person can keep or drop one by one.
nonisolated struct SkillDiff: Equatable {
    struct Line: Equatable { enum Kind { case same, added, removed }; var kind: Kind, text: String, change: Int? }
    var lines: [Line] = []
    var changes: Int { (lines.compactMap(\.change).max() ?? -1) + 1 }

    init(_ old: String, _ new: String) {
        func split(_ s: String) -> [String] { s.isEmpty ? [] : s.split(separator: "\n", omittingEmptySubsequences: false).map(String.init) }
        let a = split(old), b = split(new), diff = b.difference(from: a)
        let gone = Set(diff.removals.map { if case .remove(let i, _, _) = $0 { i } else { -1 } }), come = Set(diff.insertions.map { if case .insert(let i, _, _) = $0 { i } else { -1 } })
        var i = 0, j = 0, n = -1, open = false
        func add(_ kind: Line.Kind, _ text: String) { if !open { n += 1; open = true }; lines.append(.init(kind: kind, text: text, change: n)) }
        while i < a.count || j < b.count {
            if i < a.count, gone.contains(i) { add(.removed, a[i]); i += 1 } else if j < b.count, come.contains(j) { add(.added, b[j]); j += 1 } else { open = false; lines.append(.init(kind: .same, text: a[i], change: nil)); i += 1; j += 1 }
        }
    }
    /// The new text with the changes in `keep` only.
    func text(keeping keep: Set<Int>) -> String {
        lines.filter { l in switch l.kind { case .same: true; case .added: keep.contains(l.change ?? -1); case .removed: !keep.contains(l.change ?? -1) } }.map(\.text).joined(separator: "\n")
    }
}
