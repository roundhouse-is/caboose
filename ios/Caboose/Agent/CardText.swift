import Foundation

/// Cards that a model wrote into its answer as JSON, in place of a call of `ui_show`. They go through the same checks as a call. Only an object
/// that has nothing but the fields of a card counts, so JSON that somebody asked for stays.
nonisolated enum CardText {
    /// `card` is the JSON, `at` where it stands with its fence or its call around it, in UTF-16.
    struct Hit { let at: Range<Int>, card: [JSON.Field] }

    private static let types = Cards.types.filter { $0 != "code" }
    private static let fields: Set = ["v", "type", "title", "alt", "rows", "cols", "text", "x", "y", "series", "kind", "unit", "facts", "actions", "detail", "status", "tool", "link", "multi", "more",
        "labels", "values", "data", "names", "categories", "low", "high", "items", "columns", "headers", "options", "chart_type"]
    private static let chart: Set = ["x", "labels", "series", "values", "rows", "y", "data", "names"]
    private static let before = Pattern(#"(<tool_call>\s*)?(ui[_.]show\s*\(?\s*)?\z"#), after = Pattern(#"^(\s*\);?)?(\s*</tool_call>)?"#)
    private static let fenceBefore = Pattern(#"```[a-zA-Z_]*[ \t]*\n\s*\z"#), fenceAfter = Pattern(#"^\s*\n?[ \t]*```"#), openFence = Pattern(#"\s*```[a-zA-Z_]*\s*`{0,2}\z"#)
    /// The start of a card that is still being written.
    private static let begun = Pattern(#"(```[a-zA-Z_]*[ \t]*\n\s*)?(ui[_.]show\s*\(\s*)?\{\s*["'](type|name)["']\s*:\s*["']("# + (types + [Cards.name]).joined(separator: "|") + #")["']"#)
    private static let lineEnds = Pattern(#"[ \t]+\n"#), gaps = Pattern(#"\n{3,}"#), lastComma = Pattern(#",\s*([}\]])"#)

    private static func ours(_ f: [JSON.Field]) -> Bool {
        let o = ChartData.Fields(f), keys = Set(f.map(\.key)), type = o["type"]?.word?.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        guard keys.isSubset(of: fields) else { return false }
        if type == "chart" || (ChartData.kind(of: type ?? o["kind"]?.word) != nil && type != "table") { return !keys.isDisjoint(with: chart) && !keys.contains("options") && o["data"]?.fields == nil }
        return type.map(types.contains) ?? false
    }
    /// `{"name": "ui_show", "arguments": {...}}`, the way a call looks when a server does not take it for one.
    private static func call(_ f: [JSON.Field]) -> [JSON.Field]? {
        let o = ChartData.Fields(f)
        guard o["name"]?.word?.replacingOccurrences(of: ".", with: "_") == Cards.name, let a = o["arguments"] ?? o["parameters"] else { return nil }
        return a.fields ?? a.word.flatMap(read)
    }
    private static func read(_ s: String) -> [JSON.Field]? { JSON.parse(s)?.fields ?? JSON.parse(python(s))?.fields }

    /// A Python dict as it is printed, with single quotes, None, True and False, as JSON.
    static func python(_ s: String) -> String {
        let c = Array(s.unicodeScalars)
        var out = String.UnicodeScalarView(), i = 0
        while i < c.count {
            var word = String.UnicodeScalarView()
            if c[i] == "'" || c[i] == "\"" {
                let quote = c[i]
                i += 1
                while i < c.count, c[i] != quote {
                    if c[i] == "\\", i + 1 < c.count { i += 1; word.append(c[i] == "n" ? "\n" : c[i] == "t" ? "\t" : c[i]) } else { word.append(c[i]) }
                    i += 1
                }
                out.append(contentsOf: JSON.string(String(word)).encoded.unicodeScalars); i += 1
            } else if c[i].properties.isAlphabetic {
                while i < c.count, c[i].properties.isAlphabetic { word.append(c[i]); i += 1 }
                let w = String(word)
                out.append(contentsOf: (["None": "null", "nan": "null", "NaN": "null", "True": "true", "False": "false"][w] ?? w).unicodeScalars)
            } else { out.append(c[i]); i += 1 }
        }
        return lastComma.replacing(String(out), with: "$1")
    }

    private static let brace = UInt16(ascii: "{")
    /// Where the object that starts at `from` ends, nil when it does not.
    private static func close(_ s: [UInt16], _ from: Int) -> Int? {
        var depth = 0, quote: UInt16?, i = from
        while i < s.count {
            if let q = quote { if s[i] == UInt16(ascii: "\\") { i += 1 } else if s[i] == q { quote = nil } } else {
                switch s[i] {
                case UInt16(ascii: "\""), UInt16(ascii: "'"): quote = s[i]
                case brace, UInt16(ascii: "["): depth += 1
                case UInt16(ascii: "}"), UInt16(ascii: "]"): depth -= 1; if depth == 0 { return i }
                default: break
                }
            }
            i += 1
        }
        return nil
    }

    static func find(_ text: String) -> [Hit] {
        guard text.contains("{") else { return [] }
        let s = Array(text.utf16), all = text as NSString
        var out: [Hit] = [], at = 0
        while let i = s[at...].firstIndex(of: brace) {
            at = i + 1
            guard let end = close(s, i), end - i < 6 * 1024, let f = read(all.substring(with: NSRange(location: i, length: end + 1 - i))) else { continue }
            let card = call(f) ?? f
            guard ours(card), case .shown = Cards.check(card, Cards.Trust()) else { continue }
            var a = before.first(all.substring(to: i))?.range.location ?? i
            var b = end + 1 + (after.first(all.substring(from: end + 1))?.range.length ?? 0)
            if let open = fenceBefore.first(all.substring(to: a)), let shut = fenceAfter.first(all.substring(from: b)) { a = open.range.location; b += shut.range.length }
            out.append(Hit(at: a..<b, card: card))
            at = b
        }
        return out
    }

    /// `text` without `hits`.
    static func without(_ text: String, _ hits: [Hit]) -> String {
        guard !hits.isEmpty else { return text }
        let t = NSMutableString(string: text)
        for h in hits.reversed() { t.deleteCharacters(in: NSRange(location: h.at.lowerBound, length: h.at.count)) }
        return gaps.replacing(lineEnds.replacing(t as String, with: "\n"), with: "\n\n").trimmingCharacters(in: .whitespacesAndNewlines)
    }

    /// The words of an answer that is still being written: no card in them, and no half of one.
    static func soFar(_ text: String) -> String {
        guard text.contains("{") else { return text }
        let hits = find(text)
        // The fence around a card closes a little later than the card.
        let t = hits.isEmpty ? text : openFence.replacing(without(text, hits), with: "")
        guard let m = begun.first(t) else { return t }
        var head = (t as NSString).substring(to: m.range.location)
        while head.last?.isWhitespace == true { head.removeLast() }
        return head
    }

    private static let mayBegin = Pattern(#"(<tool_call>\s*|ui[_.]show\s*\(?\s*)\z"#), object = Pattern(#"^\{\s*(["'].*)?\z"#, .dotMatchesLineSeparators)
    /// For a voice, which cannot take words back: `given` without its whole cards, and how many UTF-16 units of that can be said now. It
    /// waits at an object that is still open, as that may become a card. With `done` no more will come, and a card that was cut off is left out.
    static func sayable(_ given: String, done: Bool) -> (text: String, free: Int) {
        // It comes a little later than the card that it closes.
        let text = given.replacingOccurrences(of: "</tool_call>", with: "")
        if !text.contains("{"), !mayBegin.matches(text) { return (text, text.utf16.count) }
        func cut(_ s: String) -> String {
            let t = NSMutableString(string: s)
            for h in find(s).reversed() { t.replaceCharacters(in: NSRange(location: h.at.lowerBound, length: h.at.count), with: "\n") }
            return t as String
        }
        if done {
            let t = cut(text), all = begun.first(t).map { (t as NSString).substring(to: $0.range.location) } ?? t
            return (all, all.utf16.count)
        }
        // A card inside of one that is still open is not looked at before that one is whole.
        let s = Array(text.utf16), whole = text as NSString
        let open = s.indices.first { s[$0] == brace && object.matches(whole.substring(from: $0)) && close(s, $0) == nil } ?? s.count
        let head = cut(whole.substring(to: open))
        return (head + whole.substring(from: open), mayBegin.first(head)?.range.location ?? head.utf16.count)
    }
}

private extension UInt16 { nonisolated init(ascii c: Unicode.Scalar) { self = UInt16(c.value) } }
