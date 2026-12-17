import Foundation

/// Text of a model made fit for a notice. iOS draws a notice without styles, so the marks of markdown go: a list item starts with its
/// bullet, a heading is a line, a link is its words and code is plain text. Nothing is cut in the middle of a word. The rules are those of
/// `NoticeText` in the Android app.
nonisolated enum NoticeText {
    /// About what a notice shows when it is pulled open. A tap opens the whole.
    static let most = 1_200
    private static let more = "…"

    /// Without its marks, cut to `most` characters at most.
    static func plain(_ md: String, most: Int = most) -> String {
        func words(_ s: String) -> String { Markdown.spans(s).map(\.text).joined() }
        let lines = Markdown.blocks(CalendarText.shown(md)).compactMap { b -> String? in
            let said = switch b {
            case .heading(_, let t), .paragraph(let t): words(t)
            case .item(let mark, let t, let depth):
                String(repeating: "  ", count: depth) + (Markdown.box(t).map { "\($0.on ? "✓" : "•") \(words($0.words))" } ?? "\(mark) \(words(t))")
            case .quote(let t): t.components(separatedBy: "\n").map(words).joined(separator: "\n")
            case .code(let t, _): t
            case .table(let cols, let rows, _): ([cols] + rows).map { $0.map { words($0).replacingOccurrences(of: "\n", with: " ") }.joined(separator: " | ") }.joined(separator: "\n")
            case .picture(let alt, _): alt
            case .rule: ""
            }
            // A block that says nothing, such as a rule, leaves no empty line.
            return said.isEmpty ? nil : said
        }
        return cut(lines.joined(separator: "\n").trimmingCharacters(in: .whitespacesAndNewlines), most)
    }

    /// `s` in `most` characters at most, cut between words and ended with "…".
    static func cut(_ s: String, _ most: Int) -> String {
        guard s.count > most else { return s }
        let room = max(most - more.count, 1), head = s.prefix(room)
        // A word longer than half the room, such as an address, is cut where the room ends rather than leave almost nothing.
        let at = head.lastIndex { $0 == " " || $0 == "\n" || $0 == "\t" }.flatMap { head.distance(from: head.startIndex, to: $0) >= room / 2 ? $0 : nil } ?? head.endIndex
        var kept = String(head[..<at])
        while let l = kept.last, l.isWhitespace || ",;:-|•".contains(l) { kept.removeLast() }
        return kept + more
    }
}
