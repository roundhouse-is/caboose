import Foundation

/// The words of one attached file: the pages of a PDF, or parts of about a page for a file that has none. The rules are those of the Android app.
nonisolated struct FileText: Equatable, Sendable {
    static let page = "page", part = "part"
    /// Characters kept of one file, some 700 pages of a letter.
    static let most = 2_000_000
    let unit: String, parts: [String]
    /// More than there are `parts` when the file is longer than what is kept.
    let total: Int
    /// It is no file but what the user put into the message.
    var pasted = false
    /// The pages without words that go with the message as pictures.
    var shown: [Int] = []

    var chars: Int { parts.reduce(0) { $0 + $1.utf16.count } }
    var empty: Int { parts.count(where: \.isBlank) }
    /// The numbers of the pages without words.
    var bare: [Int] { parts.indices.filter { parts[$0].isBlank }.map { $0 + 1 } }
    /// What stands under its name before anything is sent.
    var status: String {
        if pasted { return "Pasted text. Tap to read it" }
        if unit == Self.page {
            if parts.count < total { return "First \(parts.count) of \(total) pages read" }
            if !shown.isEmpty {
                let others = empty - shown.count
                return "\(total - empty) of \(total) pages read, \(LongText.names(shown, Self.page)) as \(shown.count == 1 ? "a picture" : "pictures")" + (others > 0 ? ", \(others) more \(others == 1 ? "has" : "have") no words" : "")
            }
            if empty > 0 { return "\(total - empty) of \(total) pages read, \(LongText.names(bare, Self.page)) \(empty == 1 ? "has" : "have") no words" }
            return total == 1 ? "The page is read" : "All \(total) pages read"
        }
        return parts.count < total ? "The start is read, it is too long" : "All of it read"
    }

    init(unit: String, parts: [String], total: Int) { self.unit = unit; self.parts = parts; self.total = total }
    /// Pages as they came. One with next to no letters, or with letters that no font table explains, has no words.
    init(pages raw: [String], total: Int? = nil) {
        self.init(unit: Self.page, parts: raw.map { let t = Self.clean($0); return Self.readable(t) ? t : "" }, total: total ?? raw.count)
    }
    /// The lines of a file without pages. `more` when the file goes on.
    init(lines: String, more: Bool = false) {
        let t = LongText(lines, more: more, size: 2_500)
        self.init(unit: Self.part, parts: t.parts, total: t.total)
    }

    /// How a PDF marks a word that goes on in the next line.
    private static let hyphen = Pattern("[\\x02\\x{FFFE}]\\s*")
    static func clean(_ raw: String) -> String { LongText.clean(hyphen.replacing(raw, with: "")) }
    static func readable(_ t: String) -> Bool {
        let letters = t.count { $0.isLetter || $0.isNumber }, broken = t.unicodeScalars.count { $0 == "\u{FFFD}" || (0xE000...0xF8FF).contains($0.value) }
        return letters >= 3 && broken * 4 < letters
    }

    // MARK: Keeping

    /// As one piece: what it is on the first line, then the parts with a form feed between them. No part has one.
    var data: Data { Data("\(unit) \(total)\(pasted ? " pasted" : "")\(shown.isEmpty ? "" : " shown:" + shown.map(String.init).joined(separator: ","))\n\(parts.joined(separator: "\u{c}"))".utf8) }
    init?(_ data: Data) {
        guard let s = String(data: data, encoding: .utf8), let end = s.firstIndex(of: "\n") else { return nil }
        let head = s[..<end].split(separator: " ")
        guard head.count >= 2, let total = Int(head[1]) else { return nil }
        self.init(unit: String(head[0]), parts: s[s.index(after: end)...].split(separator: "\u{c}", omittingEmptySubsequences: false).map(String.init), total: total)
        pasted = head.contains("pasted")
        shown = head.first { $0.hasPrefix("shown:") }?.dropFirst(6).split(separator: ",").compactMap { Int($0) } ?? []
    }
}
