import Foundation

/// The words of a mail laid out for reading: soft line breaks joined, and what it repeats of earlier mails set apart. Only the structure of the
/// mail decides, never a list of phrases, see "Quoted text" in docs/design/folder-many.md. The rules are those of Android.
nonisolated enum MailBody {
    /// The parts of a mail: its own words, and the history it carries, which may be empty.
    struct Split: Equatable { let own: String, quoted: String }

    static func quoted(_ line: some StringProtocol) -> Bool { line.drop { $0 == " " || $0 == "\t" }.hasPrefix(">") }
    /// A line as `From: Name` or `Sent: Monday`, in any language: a short name, a colon and a value.
    private static let field = Finder(#"^[^\s:][^:]{0,30}:\s*\S"#)
    private static let rule = Finder(#"^\s*[_\-]{8,}\s*$"#)
    private static let item = Finder(#"^\s*([-*•]|\d{1,3}[.)])\s"#)
    private static let space = Finder(#"\s+"#)

    private static func lines(_ s: String) -> [String] { s.split(separator: "\n", omittingEmptySubsequences: false).map(String.init) }
    private static func end(_ s: String) -> String { String(s.reversed().drop { $0.isWhitespace }.reversed()) }
    private static func blank(_ s: String) -> Bool { s.allSatisfy(\.isWhitespace) }

    /// Text of `format=flowed` (RFC 3676) with its soft breaks joined. Quoted lines keep their marks, as `> ` for each level.
    static func flowed(_ text: String, delSp: Bool) -> String {
        var out: [String] = [], open: String?, level = -1
        func close() { if let o = open { out.append((level > 0 ? String(repeating: ">", count: level) + " " : "") + o) }; open = nil; level = -1 }
        for line in lines(text.replacing("\r\n", with: "\n")) {
            let d = line.prefix { $0 == ">" }.count
            var rest = String(line.dropFirst(d))
            if rest.hasPrefix(" ") { rest.removeFirst() }
            let soft = rest.hasSuffix(" ") && rest != "-- "
            if soft, delSp { rest.removeLast() }
            if open == nil || d != level { close(); open = ""; level = d }
            open? += rest
            if !soft { close() }
        }
        close()
        return out.joined(separator: "\n")
    }

    /// Joins lines of a paragraph that a mail program broke at a fixed width: the first is so long that the next word would not have fit behind
    /// it. Only when the longest line is 60 to 80 signs and three lines come close to it. Lists, indented and short lines stay.
    static func reflow(_ text: String) -> String {
        let all = lines(text), plain = all.filter { !quoted($0) }.map { end($0).count }
        guard let width = plain.max(), (60...80).contains(width), plain.count(where: { $0 >= width - 12 }) >= 3 else { return text }
        var out: [String] = []
        for line in all {
            let next = line.trimmingCharacters(in: .whitespaces)
            if let last = out.last, !blank(last), !next.isEmpty, !quoted(last), !quoted(line), !item.hit(line), !line.hasPrefix("  "),
               end(last).count + 1 + (next.split(whereSeparator: \.isWhitespace).first?.count ?? 0) > width {
                out[out.count - 1] = end(last) + " " + next
            } else { out.append(line) }
        }
        return out.joined(separator: "\n")
    }

    /// `text` parted into its own words and the history it carries: a run of `>` lines to its end, with the paragraph before it when that ends
    /// in a colon, or the place where the words of one of `earlier` start, with the header block or rule line before it. A mail that is only
    /// history is not parted.
    static func split(_ text: String, earlier: [String] = []) -> Split {
        let whole = text.trimmingCharacters(in: .whitespacesAndNewlines), l = lines(whole), cut = cut(l, earlier)
        let own = l.prefix(cut).joined(separator: "\n").trimmingCharacters(in: .whitespacesAndNewlines)
        if own.isEmpty || cut >= l.count { return Split(own: whole, quoted: "") }
        return Split(own: own, quoted: l.dropFirst(cut).joined(separator: "\n").trimmingCharacters(in: .whitespacesAndNewlines))
    }

    /// The own words of `text` as `split` gives them, but blank for a mail that is only history, or only the line that says who wrote it.
    static func own(_ text: String, earlier: [String] = []) -> String {
        let l = lines(text.trimmingCharacters(in: .whitespacesAndNewlines))
        let own = l.prefix(cut(l, earlier)).joined(separator: "\n").trimmingCharacters(in: .whitespacesAndNewlines)
        return own.hasSuffix(":") && own.count(where: { $0 == "\n" }) < 2 && !own.contains("\n\n") && wrote.hit(own) ? "" : own
    }
    /// An address or a time, which a line such as "On 4 Jan 2027 at 09:12, Sam wrote:" has in any language.
    private static let wrote = Finder(#"\S@\S|\b\d{1,2}[:.h]\d{2}\b"#)

    private static func cut(_ l: [String], _ earlier: [String]) -> Int {
        var cut = l.count, i = l.count
        while i > 0, blank(l[i - 1]) || quoted(l[i - 1]) { i -= 1 }
        if let q = (i..<l.count).first(where: { quoted(l[$0]) }) { cut = attribution(l, q) }
        // All lines in one, and where each line starts in it, so that a needle is looked for once.
        var flat = "", starts: [Int: Int] = [:]
        for (k, line) in l.enumerated() {
            let b = bare(line)
            guard !b.isEmpty else { continue }
            if !flat.isEmpty { flat += " " }
            starts[flat.utf16.count] = k; flat += b
        }
        let ns = flat as NSString
        for e in earlier {
            let needle = String(bare(split(e).own).prefix(60))
            guard needle.count >= 24 else { continue }
            var from = ns.range(of: needle).location
            while from != NSNotFound, (starts[from] ?? 0) < 1 {
                let next = from + 1
                from = next < ns.length ? ns.range(of: needle, range: NSRange(location: next, length: ns.length - next)).location : NSNotFound
            }
            guard from != NSNotFound, let k = starts[from] else { continue }
            if k < cut { cut = header(l, k) }
        }
        return cut
    }

    private static func bare(_ s: String) -> String {
        space.replacing(lines(s).map { String($0.drop { $0 == ">" || $0 == " " }) }.joined(separator: " ")) { _ in " " }.trimmingCharacters(in: .whitespaces)
    }

    /// The paragraph of one or two lines before `at` that ends in a colon, where programs say who wrote what follows.
    private static func attribution(_ l: [String], _ at: Int) -> Int {
        var b = at
        while b > 0, blank(l[b - 1]) { b -= 1 }
        guard b > 0, end(l[b - 1]).hasSuffix(":") else { return at }
        let p = b >= 2 && !blank(l[b - 2]) && (b == 2 || blank(l[b - 3])) ? b - 2 : b - 1
        return p == 0 || blank(l[p - 1]) ? p : at
    }

    /// The header block of at least two fields, or the rule line, right before `at`.
    private static func header(_ l: [String], _ at: Int) -> Int {
        var b = at
        while b > 0, blank(l[b - 1]) { b -= 1 }
        var p = b
        while p > 0, b - p < 8, field.hit(l[p - 1]) { p -= 1 }
        if b - p < 2 { p = b }
        while p > 0, blank(l[p - 1]), p < b { p -= 1 }
        return p > 0 && rule.hit(l[p - 1]) ? p - 1 : p < b ? p : at
    }
}
