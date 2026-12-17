/// Reads a table as programs write it: commas, semicolons or tabs, quotes around a cell that has one of them or a line break in it.
nonisolated enum Csv {
    static func rows(_ text: String) -> [[String]] {
        let sep = separator(text), c = Array(text)
        var rows: [[String]] = [], row: [String] = [], cell = "", quoted = false, i = 0
        func end() { row.append(cell.trimmingCharacters(in: .whitespacesAndNewlines)); cell = "" }
        func line() { end(); if row.contains(where: { !$0.isEmpty }) { rows.append(row) }; row = [] }
        while i < c.count {
            switch c[i] {
            case "\"" where quoted && i + 1 < c.count && c[i + 1] == "\"": cell.append("\""); i += 1
            case "\"" where quoted: quoted = false
            case let s where quoted: cell.append(s)
            // Only at the start of a cell: 5" is a length.
            case "\"" where cell.isBlank: cell = ""; quoted = true
            case sep: end()
            case "\n": line()
            case let s: cell.append(s)
            }
            i += 1
        }
        if !cell.isEmpty || !row.isEmpty { line() }
        let width = rows.map(\.count).max() ?? 0
        return rows.map { $0 + Array(repeating: "", count: width - $0.count) }
    }
    /// Writes `rows` as RFC 4180 CSV with standard commas and doubled-quote escaping.
    static func format(_ rows: [[String]]) -> String {
        rows.map { row in
            row.map { cell in
                cell.contains(where: { $0 == "," || $0 == "\"" || $0 == "\n" || $0 == "\r" })
                    ? "\"" + cell.replacing("\"", with: "\"\"") + "\""
                    : cell
            }.joined(separator: ",")
        }.joined(separator: "\r\n")
    }

    /// The sign that stands most often in the first line outside of quotes.
    private static func separator(_ text: String) -> Character {
        var quoted = false, n: [Character: Int] = [:]
        for c in text { if c == "\"" { quoted.toggle() } else if c == "\n", !quoted { break } else if !quoted { n[c, default: 0] += 1 } }
        return [",", ";", "\t"].reduce(",") { (n[$1] ?? 0) > (n[$0] ?? 0) ? $1 : $0 }
    }
}
