import Foundation

/// Makes the text of Nowledge Mem readable. Mem cites memories by id, which says nothing to a person and little to a model. The rules and
/// their tests are those of the Android app.
nonisolated enum MemText {
    private static let scheme = "nowledgemem://", uuid = Pattern("[0-9a-fA-F]{8}(-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}"), hex = Pattern("[0-9a-fA-F]{6,40}")
    private static let link = Pattern(Markdown.linkWords)

    /// A short hex word can be a real one ("facade"), so it must look like an id or be the start of the one in the address.
    private static func isId(_ label: String, _ address: String) -> Bool {
        let l = label.trimmingCharacters(in: CharacterSet(charactersIn: " `*#.\u{2026}")), last = (address.split(separator: "/").last.map(String.init) ?? "").lowercased(), low = l.lowercased()
        if l.isEmpty || uuid.isWhole(l) { return true }
        if hex.isWhole(l), last.hasPrefix(low) || l.count >= 8 && l.contains(where: \.isNumber) && l.contains(where: \.isLetter) { return true }
        return address.hasPrefix(scheme) && low == last && l.contains(where: \.isNumber)
    }

    /// Stands for a link that was taken out until what it leaves behind is gone too.
    private static let x = "\u{E000}", s = #"[ \t]*"#
    private static let bare = Pattern("<?\(scheme)[^\\s<>()\\[\\]]+>?")
    private static let marked = Pattern("(\\*{1,2}|`)\(s)\(x)\(s)\\1")
    private static func row(_ marks: String) -> Pattern { Pattern("\(x)(?:\(s)(?:[\(marks)]|and\\b)?\(s)\(x))+") }
    private static let words = row(",;/&|+"), cells = row(",;/&+")
    private static let alone = Pattern("\(s)(?:\\((?:see|refs?|sources?)?:?\(s)\(x)\(s)\\)|\\[\(s)\(x)\(s)\\])", .caseInsensitive)
    private static let after = Pattern("\(s)[,;]\(s)\(x)(?=\(s)(?:[,;.:)\\]]|$))")
    private static let before = Pattern("(?<=[(\\[])\(s)\(x)\(s)[,;:]?\(s)")
    private static let listed = Pattern("(?<=:)\(s)\(x)\(s)[,;]")
    private static let first = Pattern("^(\\s*(?:(?:[-*+]|\\d+[.)])\\s+|>\\s?)?)\(x)\(s)(?:[,;:]\(s)|[-\\u2013\\u2014]\\s+)?")
    private static let rest = Pattern("\(s)\(x)")
    private static let pointer = Pattern(#"^\s*(?:(?:[-*+]|\d+[.)])(?:\s+|$)|>\s?)?[*_]*(?:See(?: also)?|Refs?|Sources?)?[*_]*:?[*_]*[\s.,;]*$"#, .caseInsensitive)

    /// Without the links that only show an id, and without the brackets, commas and spaces they leave. A line that held nothing else goes too.
    static func clean(_ text: String) -> String {
        text.replacing(x, with: "").components(separatedBy: "\n").compactMap { line in
            let named = link.replacing(line) { m in isId(m.groups[1], m.groups[2]) ? x : m.groups[0] }, all = named as NSString
            let now = bare.replacing(named) { m in m.range.location >= 2 && all.substring(with: NSRange(location: m.range.location - 2, length: 2)) == "](" ? m.groups[0] : x }
            guard now.contains(x) else { return line }
            // A table row keeps its bars, so its cells stay where they are.
            var out = marked.replacing(now) { _ in x }
            out = (line.drop(while: \.isWhitespace).hasPrefix("|") ? cells : words).replacing(out) { _ in x }
            for p in [alone, after, before, listed] { out = p.replacing(out) { _ in "" } }
            out = rest.replacing(first.replacing(out) { $0.groups[1] }) { _ in "" }
            while out.last?.isWhitespace == true { out.removeLast() }
            return pointer.matches(out) ? nil : out
        }.joined(separator: "\n")
    }
    /// The same for the model: it cannot open a memory by its address, so a named one keeps its name only.
    static func forModel(_ text: String) -> String { link.replacing(clean(text)) { m in m.groups[2].hasPrefix(scheme) ? m.groups[1] : m.groups[0] } }

    // MARK: The card

    private static let longest = 90
    private static let reference = Pattern(#"^[\s\-*>]*(See|Refs?|Sources?):"#, .caseInsensitive)

    /// The bold words an item starts with, else its first sentence.
    private static func headline(_ md: String) -> String {
        func said(_ s: some Sequence<Span>) -> String { s.map(\.text).joined().split(whereSeparator: \.isWhitespace).joined(separator: " ") }
        let all = Markdown.spans(md), bold = all.prefix(while: \.bold), lead = said(bold), left = said(all.dropFirst(bold.count))
        let named = !bold.isEmpty && (left.isEmpty || ":-\u{2013}\u{2014}.(".contains(left.first!) || lead.hasSuffix(":"))
        let whole = said(all), t = named ? lead : whole.firstRange(of: /^.*?[.!?](?=\s|$)/).map { String(whole[$0]) } ?? whole
        return cut(String(t.reversed().drop { ":. ".contains($0) }.reversed()), longest)
    }
    /// What the card shows: the headline of each area Mem wrote about, in its order.
    static func headlines(_ text: String, _ most: Int = 3) -> [String] {
        let source = MemParse.untitled(clean(text)).components(separatedBy: "\n")
        // A line that only points at a memory says nothing here, where it cannot be opened.
        let told = source.filter { !reference.matches($0) }, all = Markdown.blocks((told.isEmpty ? source : told).joined(separator: "\n"))
        func level(_ b: Block) -> Int? { if case .heading(let n, _) = b { n } else { nil } }
        func heading(_ b: Block) -> String? { if case .heading(_, let t) = b { t } else { nil } }
        func of(_ l: [String]) -> [String] { l.map(headline).filter { $0.count > 2 } }
        var areas: [String] = []
        // Areas that are headings under a heading, with their details as lists.
        if let at = all.indices.dropLast().first(where: { i in level(all[i]).flatMap { a in level(all[i + 1]).map { $0 > a } } == true }), let n = level(all[at + 1]) {
            areas = all[(at + 1)...].prefix { (level($0) ?? n) >= n }.filter { level($0) == n }.compactMap(heading)
        }
        let heads = all.compactMap(heading)
        let items = all.compactMap { b -> String? in if case .item(_, let t, 0) = b { t } else { nil } }
        let lines = all.flatMap { b -> [String] in if case .paragraph(let t) = b { t.components(separatedBy: "\n") } else { [] } }
        let found = [areas.count > 1 ? areas : [], items, heads.count > 1 ? heads : [], lines].lazy.map(of).first { !$0.isEmpty }
        return Array((found ?? (heads + items + lines).map(headline).filter { !$0.isEmpty }).prefix(most))
    }
    /// At most `most` letters, cut after a word. A first word that is too long is returned whole.
    static func cut(_ s: String, _ most: Int) -> String {
        guard s.count > most, let end = s.indices.filter({ s[$0] == " " }).map({ i in String(s[..<i].reversed().drop { " ,;:.-".contains($0) }.reversed()) + "\u{2026}" }).last(where: { $0.count <= most }) else { return s }
        return end
    }
}
