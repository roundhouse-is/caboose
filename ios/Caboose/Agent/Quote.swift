import Foundation

/// The part of an answer or a document that a message is about. It goes in front of the words, and every later turn sends the same.
nonisolated enum Quote {
    /// Characters that go along. A longer part is cut at a word.
    static let most = 1_000
    static func clip(_ part: String) -> String {
        let p = part.trimmingCharacters(in: .whitespacesAndNewlines)
        if p.count <= most { return p }
        let c = p.prefix(most)
        return (c.lastIndex(of: " ").map { c[..<$0] } ?? c).trimmingCharacters(in: .whitespacesAndNewlines) + "…"
    }
    private static let lead = "About this part of the answer:\n"
    static func join(_ part: String, _ typed: String) -> String {
        part.isEmpty ? typed : lead + part.components(separatedBy: "\n").map { "> \($0)" }.joined(separator: "\n") + "\n\n" + typed
    }
    /// What `join` put together.
    static func split(_ all: String) -> (part: String, typed: String) {
        guard all.hasPrefix(lead) else { return ("", all) }
        let lines = all.dropFirst(lead.count).components(separatedBy: "\n"), part = lines.prefix { $0.hasPrefix("> ") }
        guard !part.isEmpty, lines.count > part.count, lines[part.count].isEmpty else { return ("", all) }
        return (part.map { String($0.dropFirst(2)) }.joined(separator: "\n"), lines.dropFirst(part.count + 1).joined(separator: "\n"))
    }
}

/// A text as it is read, and where each of its parts stands in it.
nonisolated struct Parts: Equatable {
    var words = "", at: [NSRange] = []
    mutating func add(_ part: String, after mark: String = "", near: Bool = false) {
        if !part.isEmpty { words += (words.isEmpty ? "" : near ? "\n" : "\n\n") + mark }
        at.append(NSRange(location: words.utf16.count, length: part.utf16.count))
        words += part
    }
    func part(_ i: Int) -> String { at.indices.contains(i) ? (words as NSString).substring(with: at[i]) : "" }

    static func of(_ blocks: [Block]) -> Parts {
        func shown(_ s: String) -> String { Markdown.spans(s).map(\.text).joined() }
        var out = Parts(), list = false
        for b in blocks {
            let item = if case .item = b { true } else { false }
            switch b {
            case .code(let t, _): out.add(t)
            case .heading(_, let t), .paragraph(let t), .quote(let t): out.add(shown(t))
            case .item(let mark, let t, let depth): out.add(shown(Markdown.box(t)?.words ?? t), after: String(repeating: "  ", count: depth) + mark + " ", near: list)
            case .picture(let alt, let src): out.add(shown(Markdown.said(alt, src)))
            case .table(let cols, let rows, _): out.add(table(([cols] + rows).map { $0.map(shown) }))
            case .rule: out.add("")
            }
            list = item
        }
        return out
    }
    static func table(_ rows: [[String]]) -> String { rows.map { $0.map { $0.replacingOccurrences(of: "\n", with: " ") }.joined(separator: " | ") }.joined(separator: "\n") }
    /// Lines that follow each other, such as those of a text or the rows of a table.
    static func of(lines: [String]) -> Parts {
        var out = Parts()
        for (i, l) in lines.enumerated() {
            if i > 0 { out.words += "\n" }
            out.at.append(NSRange(location: out.words.utf16.count, length: l.utf16.count))
            out.words += l
        }
        return out
    }
}
