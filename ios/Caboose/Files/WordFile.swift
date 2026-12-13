import Foundation

/// Collects the lines of a file and says when it has given all that is kept. What is still open, such as a paragraph or the rows around a
/// nested table, counts as well: repeated cells in nested tables multiply, and a tiny file would fill the memory.
nonisolated final class Lines {
    private(set) var text = ""
    private(set) var full = false
    private var length = 0, held = 0
    private let most: Int
    /// The open texts, outermost first. A file that stops inside them keeps their start.
    var open: () -> [String] = { [] }
    init(_ most: Int = FileText.most) { self.most = most }

    func add(_ line: String) {
        guard !full else { return }
        text += line + "\n"; length += line.utf16.count + 1
        if length > most { stop() }
    }
    /// Called before `n` characters are made that no line has yet. False when there is no room for them. `free` when they went into a line.
    func hold(_ n: Int) -> Bool {
        guard !full else { return false }
        held += n
        guard held > most else { return true }
        for t in open() where length < most { text += t.prefix(most - length) + " "; length = text.utf16.count }
        stop()
        return false
    }
    func free(_ n: Int) { held -= n }
    private func stop() { full = true; text = String(text.prefix(most)) }
    var file: FileText { FileText(lines: text, more: full) }
}

/// Tables as lines of cells. A table inside a cell becomes a part of the cell.
nonisolated final class Tables {
    /// What an open row or paragraph counts for besides its text.
    static let opened = 16
    private struct Row { var cells: [String] = [], cell: String?, held = 0 }
    private var rows: [Row] = []
    private let out: Lines
    init(_ out: Lines) { self.out = out }
    var inCell: Bool { rows.last?.cell != nil }
    var open: [String] { rows.flatMap { $0.cells + [$0.cell].compactMap(\.self) } }

    private func hold(_ n: Int) -> Bool { rows[rows.count - 1].held += n; return out.hold(n) }
    func startRow() { rows.append(Row()); _ = hold(Self.opened) }
    func startCell() { if !rows.isEmpty { rows[rows.count - 1].cell = "" } }
    func put(_ s: String) {
        guard let cell = rows.last?.cell, hold(s.utf16.count + 3) else { return }
        rows[rows.count - 1].cell = cell + (cell.isEmpty || s.isBlank ? "" : " / ") + s
    }
    func endCell(times: Int = 1) {
        guard let cell = rows.last?.cell else { return }
        let n = min(max(times, 1), 64)
        if hold((n - 1) * cell.utf16.count + n * 3) { rows[rows.count - 1].cells += Array(repeating: cell, count: n) }
        rows[rows.count - 1].cell = nil
    }
    /// The finished row, or nil when it went into the cell around it.
    func endRow() -> String? {
        guard let r = rows.popLast() else { return nil }
        out.free(r.held)
        guard r.cells.contains(where: { !$0.isBlank }) else { return nil }
        let line = r.cells.joined(separator: " | ")
        if inCell { put(line); return nil }
        return "| \(line) |"
    }
}

/// The numbers of Word, so that "see clause 4.2" finds a clause with that number: Word keeps the pattern and not the number.
nonisolated final class Numbering {
    struct Level { var format = "decimal", text = "", start = 1 }
    /// The highest number that Word starts a list with. A damaged file can ask for one that cannot be counted on from.
    static let most = 32_767
    var patterns: [String: [Int: Level]] = [:], used: [String: String] = [:]
    private var counts: [String: [Int?]] = [:]
    private static let place = Pattern("%([1-9])")

    func label(_ number: String, _ level: Int) -> String {
        guard let id = used[number], let levels = patterns[id], let l = levels[level], l.format != "bullet" else { return "-" }
        if l.format == "none" { return "" }
        var c = counts[id] ?? Array(repeating: nil, count: 9)
        c[level] = c[level].map { $0 + 1 } ?? l.start
        for i in (level + 1)..<9 { c[i] = nil }
        var out = "", at = 0
        let t = l.text as NSString
        for m in Self.place.each(l.text) {
            let i = Int(m.groups[1])! - 1, n = c[i] ?? levels[i]?.start ?? 1
            c[i] = n
            out += t.substring(with: NSRange(location: at, length: m.range.location - at)) + Self.sign(n, levels[i]?.format ?? "")
            at = m.range.upperBound
        }
        counts[id] = c
        return out + t.substring(from: at)
    }
    private static func sign(_ n: Int, _ format: String) -> String {
        switch format {
        case "lowerLetter": letters(n)
        case "upperLetter": letters(n).uppercased()
        case "lowerRoman": roman(n).lowercased()
        case "upperRoman": roman(n)
        case "decimalZero": n < 10 ? "0\(n)" : "\(n)"
        default: "\(n)"
        }
    }
    private static func letters(_ n: Int) -> String { (1...780).contains(n) ? String(repeating: String(Unicode.Scalar(UInt8(97 + (n - 1) % 26))), count: (n - 1) / 26 + 1) : "\(n)" }
    private static func roman(_ n: Int) -> String {
        guard (1...3_999).contains(n) else { return "\(n)" }
        var x = n, s = ""
        for (v, c) in [(1000, "M"), (900, "CM"), (500, "D"), (400, "CD"), (100, "C"), (90, "XC"), (50, "L"), (40, "XL"), (10, "X"), (9, "IX"), (5, "V"), (4, "IV"), (1, "I")] { while x >= v { s += c; x -= v } }
        return s
    }
}

/// Headings, lists, tables and notes of a Word file. Deleted text of tracked changes stays out.
nonisolated enum WordFile {
    static func read(_ url: URL) throws -> FileText {
        let zip = try Zip(url), styles = Styles(), numbers = Numbers(), out = Lines()
        guard zip.names.contains("word/document.xml") else { throw ToolFault(Zip.broken) }
        try zip.read("word/styles.xml", styles)
        try zip.read("word/numbering.xml", numbers)
        func body(_ name: String, _ out: Lines, notes: String = "") throws { if !out.full { try zip.read(name, Body(out, styles, numbers.all, notes)) } }
        try body("word/document.xml", out)
        try body("word/footnotes.xml", out, notes: "Note ")
        try body("word/endnotes.xml", out, notes: "End note ")
        // A letterhead is often only here. The same one on every page is written once.
        var edges: [String] = []
        for n in zip.names.filter({ edge.matches($0) }).sorted().prefix(50) where !out.full {
            let own = Lines(50_000)
            try body(n, own)
            let t = own.text.trimmingCharacters(in: .whitespacesAndNewlines)
            if t.contains(where: \.isLetter), !edges.contains(t) { edges.append(t) }
        }
        if !edges.isEmpty { out.add("\nTop and bottom of the pages:\n" + edges.joined(separator: "\n")) }
        return out.file
    }
    private static let edge = Pattern(#"^word/(header|footer)\d*\.xml$"#)

    private final class Styles: PartReader {
        private(set) var headings: [String: Int] = [:], lists: [String: (number: String, level: Int)] = [:]
        private var id = "", number = "", level = 0
        override func start(_ n: String, _ u: String, _ a: Fields) {
            switch n {
            case "style": id = a("styleId"); number = ""; level = 0
            case "name": let v = a("val").lowercased(); if v == "title" { headings[id] = 1 } else if v.hasPrefix("heading ") { headings[id] = Int(v.dropFirst(8)) }
            case "ilvl": level = WordFile.level(a("val"))
            case "numId": number = a("val")
            default: break
            }
        }
        override func end(_ n: String, _ u: String) { if n == "style", !number.isEmpty, number != "0" { lists[id] = (number, level) } }
    }
    private static func level(_ s: String) -> Int { min(max(Int(s) ?? 0, 0), 8) }

    private final class Numbers: PartReader {
        let all = Numbering()
        private var pattern = "", at: Int?, number = ""
        private func change(_ f: (inout Numbering.Level) -> Void) { if let at { f(&all.patterns[pattern, default: [:]][at, default: .init()]) } }
        override func start(_ n: String, _ u: String, _ a: Fields) {
            switch n {
            case "abstractNum": pattern = a("abstractNumId")
            case "lvl": at = Int(a("ilvl")).flatMap { (0...8).contains($0) ? $0 : nil }; change { $0 = .init() }
            case "start": change { $0.start = min(max(Int(a("val")) ?? 1, 0), Numbering.most) }
            case "numFmt": change { $0.format = a("val") }
            case "lvlText": change { $0.text = String(a("val").prefix(100)) }
            case "num": number = a("numId")
            case "abstractNumId": all.used[number] = a("val")
            default: break
            }
        }
        override func end(_ n: String, _ u: String) { if n == "lvl" { at = nil } }
    }

    private final class Body: PartReader {
        private struct Paragraph { var style = "", number: String?, level = 0, text = "" }
        private let out: Lines, styles: Styles, numbers: Numbering, notes: String, tables: Tables
        private var open: [Paragraph] = [], takes = false, skip = 0, note = ""
        init(_ out: Lines, _ styles: Styles, _ numbers: Numbering, _ notes: String) {
            self.out = out; self.styles = styles; self.numbers = numbers; self.notes = notes; tables = Tables(out)
            super.init()
            out.open = { [unowned self] in tables.open + open.map(\.text) }
        }
        private func put(_ t: String) { if !open.isEmpty, out.hold(t.utf16.count) { open[open.count - 1].text += t } }
        private func change(_ f: (inout Paragraph) -> Void) { if !open.isEmpty { f(&open[open.count - 1]) } }

        override func start(_ n: String, _ u: String, _ a: Fields) {
            // The same text again for old programs.
            if skip > 0 || n == "Fallback" { skip += 1; return }
            switch n {
            case "p" where u.contains("wordprocessingml"): if out.hold(Tables.opened) { open.append(Paragraph()) }
            case "pStyle": change { $0.style = a("val") }
            case "ilvl": change { $0.level = WordFile.level(a("val")) }
            case "numId": change { $0.number = a("val") }
            case "t": takes = true
            case "tab": if a.isEmpty { put(" ") }
            case "br", "cr": if a("type") != "page" { put("\n") }
            case "noBreakHyphen": put("-")
            case "footnoteReference": put(" [note \(a("id"))]")
            case "endnoteReference": put(" [end note \(a("id"))]")
            case "footnote", "endnote": note = a("type").isEmpty ? "\(notes)\(a("id")): " : ""
            case "tr": tables.startRow()
            case "tc": tables.startCell()
            default: break
            }
            if out.full { full() }
        }
        override func say(_ s: String) { if takes, skip == 0 { put(s); if out.full { full() } } }
        override func end(_ n: String, _ u: String) {
            if skip > 0 { skip -= 1; return }
            switch n {
            case "t": takes = false
            case "p" where u.contains("wordprocessingml"): if let p = open.popLast() { out.free(Tables.opened + p.text.utf16.count); line(p) }
            case "tc": tables.endCell()
            case "tr": if let r = tables.endRow() { out.add(r) }
            case "tbl": if !tables.inCell { out.add("") }
            default: break
            }
            if out.full { full() }
        }
        private func line(_ p: Paragraph) {
            let text = p.text.trimmingCharacters(in: .whitespacesAndNewlines)
            // A text box sits inside the paragraph it hangs on.
            guard !text.isEmpty else { return }
            let list = p.number.map { ($0, p.level) } ?? styles.lists[p.style].map { ($0.number, $0.level) } ?? ("0", 0)
            let mark = list.0 == "0" ? "" : numbers.label(list.0, list.1), label = mark.isEmpty ? "" : mark + " "
            if tables.inCell { return tables.put(label + text.replacingOccurrences(of: "\n", with: " ")) }
            if let h = styles.headings[p.style] { out.add("\n" + String(repeating: "#", count: min(max(h, 1), 6)) + " " + label + text) }
            else if list.0 != "0" { out.add(String(repeating: "  ", count: list.1) + label + text) }
            else { out.add(note + text + "\n") }
            note = ""
        }
    }
}
