import Foundation

/// Every sheet of an Excel file, row by row with the row's number. Formulas give the result that was saved, and dates are written as dates.
nonisolated enum SheetFile {
    /// More than a cell may hold in Excel, 32,767 characters.
    private static let cell = 40_000
    /// The last row that Excel has. A damaged file can name one that cannot be counted on from.
    private static let rows = 1_048_576

    static func read(_ url: URL) throws -> FileText {
        let zip = try Zip(url), book = Book(), places = Places(), words = Words(), styles = Styles(), out = Lines()
        guard try zip.read("xl/workbook.xml", book) else { throw ToolFault(Zip.broken) }
        try zip.read("xl/_rels/workbook.xml.rels", places)
        try zip.read("xl/sharedStrings.xml", words)
        guard !words.tooMany else { throw ToolFault("This table is too large to read on the phone.") }
        try zip.read("xl/styles.xml", styles)
        for s in book.sheets where !out.full {
            guard let at = places.all[s.id] else { continue }
            out.add("\n# Sheet: \(s.name)")
            try zip.read(at.hasPrefix("/") ? String(at.dropFirst()) : "xl/\(at)", Rows(out, words.all, styles.dated, from1904: book.from1904))
        }
        return out.file
    }

    private final class Book: PartReader {
        private(set) var sheets: [(name: String, id: String)] = [], from1904 = false
        override func start(_ n: String, _ u: String, _ a: Fields) {
            if n == "sheet", a("state") != "veryHidden" { sheets.append((a("name"), a("id"))) }
            if n == "workbookPr" { from1904 = ["1", "true"].contains(a("date1904")) }
        }
    }
    private final class Places: PartReader {
        private(set) var all: [String: String] = [:]
        override func start(_ n: String, _ u: String, _ a: Fields) { if n == "Relationship" { all[a("Id")] = a("Target") } }
    }

    /// The texts of the cells, which stand once in a part of their own.
    private final class Words: PartReader {
        private(set) var all: [String] = [], tooMany = false
        private var text = "", takes = false, sounds = 0, held = 0
        override func start(_ n: String, _ u: String, _ a: Fields) {
            switch n {
            case "si": text = ""
            case "rPh": sounds += 1
            case "t": takes = sounds == 0
            default: break
            }
        }
        override func say(_ s: String) { if takes, text.utf16.count < cell { text += s } }
        override func end(_ n: String, _ u: String) {
            switch n {
            case "t": takes = false
            case "rPh": sounds -= 1
            case "si": held += text.utf16.count + 40; all.append(text); if held > 4 * FileText.most { tooMany = true; full() }
            default: break
            }
        }
    }

    /// Which styles show a number as a date.
    private final class Styles: PartReader {
        private(set) var dated: [Bool] = []
        private var own: [Int: String] = [:], cells = false
        private static let quoted = Pattern(#""[^"]*"|\[[^\]]*]|\\."#)
        override func start(_ n: String, _ u: String, _ a: Fields) {
            switch n {
            case "numFmt": if let i = Int(a("numFmtId")) { own[i] = a("formatCode") }
            case "cellXfs": cells = true
            case "xf" where cells && dated.count < 100_000:
                let f = Int(a("numFmtId")) ?? 0
                dated.append((14...17).contains(f) || f == 22 || own[f].map { Self.quoted.replacing($0, with: "").contains { "yYdD".contains($0) } } == true)
            default: break
            }
        }
        override func end(_ n: String, _ u: String) { if n == "cellXfs" { cells = false } }
    }

    private final class Rows: PartReader {
        private let out: Lines, words: [String], dated: [Bool], first: Int
        private var cells: [String] = [], row = 0, type = "", style = 0, column = 0, value = "", takes = false, held = 0
        init(_ out: Lines, _ words: [String], _ dated: [Bool], from1904: Bool) {
            self.out = out; self.words = words; self.dated = dated
            // Days from the start of the table's calendar to 1970.
            first = from1904 ? 24_107 : 25_569
            super.init()
            out.open = { [unowned self] in cells }
        }
        override func start(_ n: String, _ u: String, _ a: Fields) {
            switch n {
            case "row": row = min(max(Int(a("r")) ?? row + 1, 1), SheetFile.rows); cells = []
            case "c": type = a("t"); style = Int(a("s")) ?? 0; value = ""; column = Self.column(a("r")) ?? cells.count
            case "v", "t": takes = true
            default: break
            }
        }
        override func say(_ s: String) { if takes, value.utf16.count < cell { value += s } }
        override func end(_ n: String, _ u: String) {
            switch n {
            case "v", "t": takes = false
            case "c" where !value.isEmpty && column < 512:
                while cells.count < column { cells.append("") }
                let t = shown, size = t.utf16.count + 3
                held += size
                if out.hold(size) { cells.append(t.replacingOccurrences(of: "\n", with: " ")) }
            case "row":
                out.free(held); held = 0
                if cells.contains(where: { !$0.isBlank }) { out.add("\(row): " + cells.joined(separator: " | ")) }
            default: break
            }
            if out.full { full() }
        }
        private var shown: String {
            switch type {
            case "s": Int(value).flatMap { words.indices.contains($0) ? words[$0] : nil } ?? ""
            case "b": value == "1" ? "true" : "false"
            case "", "n": dated.indices.contains(style) && dated[style] ? date : number
            default: value
            }
        }
        /// "C7" is column 2.
        private static func column(_ place: String) -> Int? {
            let l = place.unicodeScalars.prefix { ("A"..."Z").contains($0) }
            return (1...3).contains(l.count) ? l.reduce(0) { $0 * 26 + Int($1.value) - 64 } - 1 : nil
        }
        /// 0.1 + 0.2 is saved with all its digits.
        private var number: String {
            guard value.count > 15, !value.contains("E"), var d = Decimal(string: value, locale: Locale(identifier: "en_US_POSIX")), !d.isZero else { return value }
            let size = d.exponent + d.significand.description.count
            var r = Decimal()
            NSDecimalRound(&r, &d, 12 - size, .plain)
            return r.description
        }
        private var date: String {
            guard let d = Double(value), (1...2_958_465).contains(d) else { return value }
            let minute = Int(((d - d.rounded(.down)) * 1_440).rounded()), day = Date(timeIntervalSince1970: (d.rounded(.down) - Double(first)) * 86_400).formatted(.iso8601.year().month().day())
            return (1...1_439).contains(minute) ? "\(day) \(minute / 60 < 10 ? "0" : "")\(minute / 60):\(minute % 60 < 10 ? "0" : "")\(minute % 60)" : day
        }
    }
}
