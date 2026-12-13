import Foundation

/// An answer as a voice says it. Every heading, list item, table row and line ends like a sentence, because a speech model does not see
/// a line break. Marks for the eye, code blocks and the numbers that point to sources are left out; the words stay as they are.
/// The rules and their tests are those of the Android app, see docs/architecture/speech.md.
nonisolated enum Speakable {
    private static let closing = "\"')]}\u{201D}\u{2019}\u{00BB}"
    private static let ends = ".!?:;,\u{2026}\u{3002}\u{FF01}\u{FF1F}\u{FF1A}\u{FF1B}\u{FF0C}\u{3001}\u{061F}\u{061B}\u{060C}\u{0964}"
    private static let cite = #"\s+\[\d{1,3}\](?=[\s.,;:!?)\[]|$)|(?<=[.,;:!?)\]])\[\d{1,3}\]"#
    private static let underscore = #"(?<![\p{L}\p{N}_])_{1,2}(?=[^\s_])|(?<=[^\s_])_{1,2}(?![\p{L}\p{N}_])"#

    /// `numbers` writes them as words. Nil when the language is not known.
    static func of(_ markdown: String, _ numbers: (any NumberWords)?) -> String { of(markdown).components(separatedBy: "\n").map { SpokenNumbers.of($0, numbers) }.joined(separator: "\n") }
    /// As it is written, also for the eye.
    static func of(_ markdown: String) -> String {
        withoutSources(markdown, Markdown.blocks(markdown)).flatMap { b -> [String?] in
            switch b {
            case .heading(_, let t): [sentence(t)]
            case .item(let mark, let t, _): [sentence(t).map { mark.first?.isNumber == true ? "\(mark) \($0)" : $0 }]
            case .quote(let t), .paragraph(let t): lines(t)
            case .table(let cols, let rows, _): ([cols] + rows).map(row)
            case .picture(let alt, _): [sentence(alt)]
            case .code, .rule: []
            }
        }.compactMap(\.self).joined(separator: "\n")
    }

    /// The numbered links at the end belong to the [1] in the text. Without such a mark a list of links is part of the answer.
    private static func withoutSources(_ source: String, _ blocks: [Block]) -> [Block] {
        var head = blocks
        while case .item(let mark, let t, _) = head.last, mark.first?.isNumber == true, t.drop(while: \.isWhitespace).hasPrefix("[") { head.removeLast() }
        guard head.count < blocks.count, head.count > 1, case .heading = head.last, source.range(of: cite, options: .regularExpression) != nil else { return blocks }
        return head.dropLast()
    }

    private static func row(_ cells: [String]) -> String? { sentence(cells.filter { !$0.allSatisfy(\.isWhitespace) }.joined(separator: ", ")) }

    /// A line that goes on in lower case was only wrapped.
    private static func lines(_ text: String) -> [String?] {
        var out: [String] = []
        for l in text.components(separatedBy: "\n").map({ $0.trimmingCharacters(in: .whitespaces) }) {
            if !out.isEmpty, l.first?.isLowercase == true { out[out.count - 1] += " " + l } else { out.append(l) }
        }
        // A table row that comes alone, as it does while an answer is still being written.
        return out.map { l in
            guard l.count > 2, l.hasPrefix("|"), l.hasSuffix("|") else { return sentence(l) }
            return row(l.trimmingCharacters(in: ["|"]).components(separatedBy: "|").map { $0.trimmingCharacters(in: .whitespaces) }.filter { $0.contains { $0.isLetter || $0.isNumber } })
        }
    }

    private static func sentence(_ s: String) -> String? {
        func drop(_ pattern: String, _ t: String) -> String { t.replacingOccurrences(of: pattern, with: "", options: .regularExpression) }
        let said = Markdown.spans(s.replacingOccurrences(of: "![", with: "[")).map { r -> String in
            if r.code { return r.text }
            if let u = r.url, r.text == Markdown.shown(u) {
                let host = u.range(of: "://").map { String(u[$0.upperBound...]) } ?? u
                return String((host.hasPrefix("www.") ? host.dropFirst(4) : host[...]).prefix { $0 != "/" && $0 != "?" })
            }
            if r.url != nil, r.text.allSatisfy(\.isNumber) { return "" }
            return drop(underscore, drop(cite, r.text).replacingOccurrences(of: "**", with: "").replacingOccurrences(of: "~~", with: ""))
        }.joined()
        let t = withoutPictures(said).replacingOccurrences(of: #"\s+"#, with: " ", options: .regularExpression).trimmingCharacters(in: .whitespaces)
        guard t.contains(where: { $0.isLetter || $0.isNumber }) else { return nil }
        return t.last { !closing.contains($0) }.map(ends.contains) == true ? t : t + "."
    }

    /// Emoji are pictures, not words. A joiner goes only with its emoji: some scripts need it inside a word.
    private static func withoutPictures(_ s: String) -> String {
        var out = String.UnicodeScalarView(), after = false
        for c in s.unicodeScalars {
            let picture = (c.value >= 0x1F000 || (0x2600...0x27BF).contains(c.value)) && [.otherSymbol, .modifierSymbol].contains(c.properties.generalCategory)
            after = picture || c.value == 0xFE0F || c.value == 0x20E3 || (after && c.value == 0x200D)
            if !after { out.append(c) }
        }
        return String(out)
    }

    /// For an answer that comes in pieces: a code block is left out from its first fence to its last, and the language of the numbers is told
    /// from all that was said so far, because one sentence is little to go by. `before` is what was said before the answer.
    struct Stream {
        private var code = false, heard: String, numbers: (any NumberWords)?
        private let words: (String) -> (any NumberWords)?
        init(before: String = "", _ words: @escaping (String) -> (any NumberWords)? = { _ in nil }) { heard = before; self.words = words }

        /// What is shown while it is heard, and what the voice gets.
        mutating func of(_ piece: String) -> (shown: String, said: String) {
            let fence = piece.drop(while: \.isWhitespace).hasPrefix("```")
            if fence { code.toggle() }
            if fence || code { return ("", "") }
            heard += " " + piece
            if numbers == nil, piece.contains(where: \.isNumber) { numbers = words(heard) }
            return (Speakable.of(piece), Speakable.of(piece, numbers))
        }
    }
}
