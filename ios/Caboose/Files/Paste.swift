import Foundation

/// A text too long to be read in a bubble rides in the message as a card, with its first words as the name.
nonisolated enum Paste {
    /// About one and a half screens of a phone. Past that a person scrolls over a bubble and does not read it.
    private static let lines = 50, width = 38, name = 40

    static func long(_ t: String) -> Bool { t.count > lines * width || t.split(separator: "\n", omittingEmptySubsequences: false).reduce(0) { $0 + $1.count / width + 1 } > lines }

    /// What came into the text box at once between `before` and `now`, when it is long. Typing never is.
    static func of(_ before: String, _ now: String) -> (rest: String, text: String)? {
        guard long(now) else { return nil }
        let head = now.commonPrefix(with: before, options: .literal), end = now.dropFirst(head.count)
        let same = zip(before.dropFirst(head.count).reversed(), end.reversed()).prefix { $0 == $1 }.count
        let text = String(end.dropLast(same))
        return long(text) ? (head + end.suffix(same), text) : nil
    }
    static func file(_ t: String) -> FileText { var f = FileText(lines: t); f.pasted = true; return f }
    static func text(_ f: FileText) -> String { f.parts.joined(separator: "\n") }
    static func title(_ t: String) -> String {
        let first = t.split(separator: "\n").first { $0.contains { $0.isLetter || $0.isNumber } } ?? ""
        let line = FileMessage.name(String(first.prefix(name * 4)))
        guard line.count > name else { return line }
        let cut = line.prefix(name), words = cut.lastIndex(of: " ").map { cut[..<$0] } ?? cut
        return String(words).trimmingCharacters(in: CharacterSet(charactersIn: ",;:. ")) + "\u{2026}"
    }
}
