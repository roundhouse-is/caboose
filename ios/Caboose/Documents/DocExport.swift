import Foundation
import UniformTypeIdentifiers

/// What a document can become outside the app. `line` says what it is good for.
nonisolated enum DocForm: String, Identifiable {
    case pdf, table, web, markdown, text
    var id: Self { self }
    var label: String { switch self { case .pdf: "PDF"; case .table: "Table"; case .web: "Web page"; case .markdown: "Markdown"; case .text: "Plain text" } }
    var line: String {
        switch self {
        case .pdf: "To read, print or send"
        case .table: "For Excel and other spreadsheets (CSV)"
        case .web: "Opens in any browser, and in Word"
        case .markdown: "Keeps headings and tables for other apps"
        case .text: "Only the words"
        }
    }
    var ext: String { switch self { case .pdf: "pdf"; case .table: "csv"; case .web: "html"; case .markdown: "md"; case .text: "txt" } }
    var type: UTType { switch self { case .pdf: .pdf; case .table: .commaSeparatedText; case .web: .html; case .markdown: UTType("net.daringfireball.markdown") ?? .plainText; case .text: .plainText } }
    static func of(_ kind: DocKind) -> [DocForm] { switch kind { case .csv: [.pdf, .table, .web]; case .text: [.pdf, .text, .web]; case .web: [.pdf, .web, .text]; case .markdown: [.pdf, .web, .markdown, .text] } }
}

/// A document as a file. It holds the words and links of the document and nothing of the chat, the model, the server or the phone. A picture
/// from the web leaves as a link, so it does not load by itself for the next reader.
nonisolated enum DocExport {
    /// The title where the text does not begin with one.
    static func title(_ name: String, _ kind: DocKind, _ blocks: [Block]) -> String? {
        if kind == .markdown, case .heading(1, _)? = blocks.first { return nil }
        return name
    }

    private static let picture = Pattern(#"!\[([^\]]*)\]\(\s*<?([^\s<>)]+)>?[^)]*\)"#), code = Pattern("`[^`]+`")
    private static func isFence(_ l: String) -> Bool { l.drop(while: \.isWhitespace).hasPrefix("```") }

    /// Pictures as their captions, or as links where they are on the web. `own` leaves those of the chat for `DocHtml`. `chart` gives what stands for a chart; nil leaves it as it is.
    static func body(_ text: String, own: Bool = false, chart: (Card.Chart) -> String? = { _ in nil }) -> String {
        let lines = text.replacingOccurrences(of: "\r", with: "").components(separatedBy: "\n")
        var out: [String] = [], i = 0
        while i < lines.count {
            if isFence(lines[i]) {
                let end = lines[(i + 1)...].firstIndex(where: isFence) ?? lines.count
                let lang = lines[i].trimmingCharacters(in: CharacterSet(charactersIn: "` \t"))
                if let c = Cards.chart(lang, lines[(i + 1)..<end].joined(separator: "\n")), let said = chart(c) { out.append(said) } else { out += lines[i..<min(end + 1, lines.count)] }
                i = end + 1; continue
            }
            let l = lines[i] as NSString, marked = code.each(lines[i]).map(\.range)
            var now = "", at = 0
            for m in picture.each(lines[i]) where !marked.contains(where: { $0.contains(m.range.location) }) {
                let alt = m.groups[1], src = m.groups[2]
                if own, !src.hasPrefix("http") { continue }
                now += l.substring(with: NSRange(location: at, length: m.range.location - at)) + (src.hasPrefix("http") ? "[\(alt.isBlank ? "Picture" : alt)](\(src))" : alt.isBlank ? "" : "*\(alt.trimmingCharacters(in: .whitespaces))*")
                at = m.range.upperBound
            }
            out.append(now + l.substring(from: at))
            i += 1
        }
        return out.joined(separator: "\n").trimmingCharacters(in: .whitespacesAndNewlines)
    }
    /// As it was written, with charts as tables: no other app knows the block.
    static func markdown(_ name: String, _ text: String) -> String {
        let body = body(text) { $0.markdown() }
        return (title(name, .markdown, Markdown.blocks(body)).map { "# \($0)\n\n" } ?? "") + body + "\n"
    }
    static func text(_ name: String, _ kind: DocKind, _ text: String) -> String {
        switch kind {
        case .text: String(text.reversed().drop(while: \.isWhitespace).reversed()) + "\n"
        case .web: DocWeb.words(text) + "\n"
        case .markdown, .csv: Markdown.plain(markdown(name, text)) + "\n"
        }
    }

    // MARK: A table

    private static let number = Pattern(#"^[-+]?[\d.,]*\d$"#), formula = Pattern(#"^\s*[=+\-@\t\r]"#)

    /// As Excel writes it in the country of the phone. `comma` is whether 1,5 is written there: then cells are divided by semicolons.
    /// A cell that a spreadsheet would run as a formula gets a mark in front, since the text may come from a web page.
    static func csv(_ text: String, comma: Bool = Locale.current.decimalSeparator == ",") -> String {
        let rows = Csv.rows(text), sep = comma ? ";" : ","
        let values = (rows.first ?? []).indices.map { c in ChartNumbers.column(rows.dropFirst().map { $0[c] }).values }
        func cell(_ s: String) -> String {
            let safe = formula.matches(s) && !number.matches(s) ? "'\(s)" : s
            return safe.contains { String($0) == sep || $0 == "\"" || $0.isNewline } ? "\"\(safe.replacingOccurrences(of: "\"", with: "\"\""))\"" : safe
        }
        // Excel takes a file for UTF-8 only with this sign at its start.
        return "\u{FEFF}" + rows.enumerated().map { r, row in
            row.enumerated().map { c, s in cell(r == 0 ? s : plain(s, values[c][r - 1], comma)) }.joined(separator: sep) + "\r\n"
        }.joined()
    }
    /// `cell` with the sign for decimals that is usual on this phone. One that is no plain number, or has no such sign, stays as it is.
    private static func plain(_ cell: String, _ value: Double?, _ comma: Bool) -> String {
        guard let value, number.matches(cell), cell.contains(where: { ".,".contains($0) }),
              let t = [cell.replacingOccurrences(of: ",", with: ""), cell.replacingOccurrences(of: ".", with: "").replacingOccurrences(of: ",", with: ".")].first(where: { Double($0) == value }) else { return cell }
        return comma ? t.replacingOccurrences(of: ".", with: ",") : t
    }

    /// A name that every system takes for a file, else `or`.
    static func fileName(_ name: String, or: String = "Document") -> String {
        let n = name.unicodeScalars.map { $0.properties.generalCategory == .control || "/\\:*?\"<>|".unicodeScalars.contains($0) ? " " : String($0) }.joined()
        let edge = CharacterSet(charactersIn: " .…"), short = String(n.split(whereSeparator: \.isWhitespace).joined(separator: " ").trimmingCharacters(in: edge).prefix(60)).trimmingCharacters(in: edge)
        return short.isEmpty ? or : short
    }
}
