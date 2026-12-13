import Foundation

/// The text of a document that is a web page: one file of HTML. It is shown by `LockedPage`, which runs no script and loads nothing. The rules
/// are those of the Android app.
nonisolated enum DocWeb {
    private static let begins = Pattern(#"^\s*(?:<!doctype html|<(?:html|head|body|style)\b)"#, .caseInsensitive)
    /// No other kind of text begins like this.
    static func looksLike(_ text: String) -> Bool { begins.matches(String(text.prefix(400))) }

    private static let across: NSRegularExpression.Options = [.dotMatchesLineSeparators, .caseInsensitive]
    private static let hidden = Pattern(#"<!--.*?(?:-->|\z)|<(style|script|title|template)\b.*?(?:</\1\s*>|\z)"#, across), gaps = Pattern(#"\s+"#), spaces = Pattern("[ \u{a0}]+")
    private static let cell = Pattern(#"</t[dh]\s*>\s*(?=<t[dh]\b)"#, .caseInsensitive)
    private static let line = Pattern(#"<br\b[^>]*>|</?(?:p|h[1-6]|li|tr|div|section|article|header|footer|main|ul|ol|table|blockquote|pre|figure|figcaption|dt|dd|hr)\b[^>]*>"#, .caseInsensitive)
    private static let tag = Pattern(#"</?[a-z!][^>]*(?:>|\z)"#, .caseInsensitive)
    private static let entity = Pattern(#"&(?:#(\d{1,7})|#x([0-9a-f]{1,6})|([a-z]{2,8}));"#, .caseInsensitive)
    private static let names = ["amp": "&", "lt": "<", "gt": ">", "quot": "\"", "apos": "'", "nbsp": " ", "ndash": "\u{2013}", "mdash": "\u{2014}", "hellip": "\u{2026}", "euro": "\u{20ac}", "pound": "\u{a3}", "copy": "\u{a9}",
                                "middot": "\u{b7}", "bull": "\u{2022}", "deg": "\u{b0}", "times": "\u{d7}", "rarr": "\u{2192}", "larr": "\u{2190}", "laquo": "\u{ab}", "raquo": "\u{bb}", "auml": "\u{e4}", "ouml": "\u{f6}", "uuml": "\u{fc}", "szlig": "\u{df}", "eacute": "\u{e9}"]

    /// What a person would read on the page, one line for each block. Also of a page that is still being written.
    static func words(_ html: String) -> String {
        let t = tag.replacing(line.replacing(cell.replacing(gaps.replacing(hidden.replacing(html, with: " "), with: " "), with: ", "), with: "\n"), with: "")
        return plain(t).components(separatedBy: "\n").map { spaces.replacing($0, with: " ").trimmingCharacters(in: .whitespaces) }.filter { !$0.isEmpty }.joined(separator: "\n")
    }
    private static func plain(_ s: String) -> String {
        let all = s as NSString
        var out = "", at = 0
        for m in entity.each(s) {
            let code = UInt32(m.groups[1]) ?? UInt32(m.groups[2], radix: 16)
            let sign = code.map { Unicode.Scalar($0).map { String(Character($0)) } ?? "" } ?? names[m.groups[3]] ?? names[m.groups[3].lowercased()] ?? m.groups[0]
            out += all.substring(with: NSRange(location: at, length: m.range.location - at)) + sign
            at = m.range.upperBound
        }
        return out + all.substring(from: at)
    }

    private static let heading = Pattern(#"<h([1-6])\b[^>]*>(.*?)</h\1\s*>"#, across), titled = Pattern(#"<title\b[^>]*>(.*?)</title"#, across)
    /// Headings with their level and where their tag begins, as a place of signs.
    static func headings(_ html: String) -> [(title: String, level: Int, from: Int)] {
        heading.each(html).map { m in (words(m.groups[2]).replacingOccurrences(of: "\n", with: " "), Int(m.groups[1]) ?? 1, (html as NSString).substring(to: m.range.location).count) }
    }
    static func title(_ html: String) -> String {
        let t = titled.first(html).map { plain($0.groups[1]).trimmingCharacters(in: .whitespacesAndNewlines) } ?? ""
        return t.isEmpty ? headings(html).first?.title ?? "" : t
    }

    private static let ends = Pattern(#"(?:\s*</(?:body|html)\s*>)+\s*\z"#, .caseInsensitive)
    /// The tags that close a page. What is added goes in front of them.
    static func end(_ html: String) -> String { ends.first(html)?.groups[0] ?? "" }

    private static let script = Pattern(#"<script\b|<[a-z][^>]*\son[a-z]+\s*="#, .caseInsensitive)
    /// Without script a button does nothing by itself, and a form cannot send.
    private static let form = Pattern(#"<(?:form|button)\b|<input\b[^>]*\btype\s*=\s*["']?(?:submit|button|image)\b"#, .caseInsensitive)
    /// What of the page a person will not get, in words for the model. Empty when all of it is there.
    static func missing(_ html: String) -> String {
        let out = PageSource(html: html, title: "").leftOut
        let l = [script.matches(html) ? "Script does not run in it, so nothing may depend on it." : "",
                 form.matches(html) ? "Its forms and buttons do nothing. Use a link with mailto: or leave them out." : "",
                 out == 0 ? "" : out == 1 ? "1 thing from the web is left out, because the page loads nothing." : "\(out) things from the web are left out, because the page loads nothing."].filter { !$0.isEmpty }
        return l.isEmpty ? "" : " \(l.joined(separator: " ")) Change that if the page needs it."
    }
}
