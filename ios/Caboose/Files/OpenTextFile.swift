import Foundation

/// OpenDocument text, as LibreOffice writes it.
nonisolated enum OpenTextFile {
    static func read(_ url: URL) throws -> FileText {
        let zip = try Zip(url), out = Lines()
        do {
            guard try zip.read("content.xml", Body(out)) else { throw ToolFault(Zip.broken) }
        } catch let e as ToolFault {
            // With a password every part is scrambled, and the list of the parts says so.
            let list = Manifest()
            _ = try? zip.read("META-INF/manifest.xml", list)
            throw list.locked ? ToolFault(FileReader.locked) : e
        }
        return out.file
    }

    private final class Manifest: PartReader {
        private(set) var locked = false
        override func start(_ n: String, _ u: String, _ a: Fields) { if n == "encryption-data" { locked = true } }
    }

    private final class Body: PartReader {
        private let out: Lines, tables: Tables
        private var open: [String] = [], skip = 0, list = 0, item = false, times = 1
        init(_ out: Lines) {
            self.out = out; tables = Tables(out)
            super.init()
            out.open = { [unowned self] in tables.open + open }
        }
        private func put(_ t: String) { if !open.isEmpty, out.hold(t.utf16.count) { open[open.count - 1] += t } }

        override func start(_ n: String, _ u: String, _ a: Fields) {
            if skip > 0 || ["tracked-changes", "annotation", "encryption-data"].contains(n) { skip += 1; return }
            func number(_ name: String, _ most: Int) -> Int { min(max(Int(a(name)) ?? 1, 1), most) }
            switch n {
            case "p", "h":
                guard out.hold(Tables.opened) else { break }
                open.append("")
                if n == "h" { put("\n" + String(repeating: "#", count: number("outline-level", 6)) + " ") }
            case "s": put(String(repeating: " ", count: number("c", 100)))
            case "tab": put(" ")
            case "line-break": put("\n")
            case "note": put(" [note ")
            case "list": list += 1
            case "list-item": item = true
            case "table-row": tables.startRow()
            case "table-cell": times = number("number-columns-repeated", 64); tables.startCell()
            default: break
            }
            if out.full { full() }
        }
        override func say(_ s: String) { if skip == 0 { put(s); if out.full { full() } } }
        override func end(_ n: String, _ u: String) {
            if skip > 0 { skip -= 1; return }
            switch n {
            case "p", "h": if let t = open.popLast() { out.free(Tables.opened + t.utf16.count); line(t, title: n == "h") }
            case "note": put("]")
            case "list": list -= 1
            case "table-cell": tables.endCell(times: times)
            case "table-row": if let r = tables.endRow() { out.add(r) }
            case "table": if !tables.inCell { out.add("") }
            default: break
            }
            if out.full { full() }
        }
        private func line(_ raw: String, title: Bool) {
            let t = raw.trimmingCharacters(in: .whitespacesAndNewlines)
            guard !t.isEmpty else { return }
            if !open.isEmpty { put(t) }
            else if tables.inCell { tables.put(t.replacingOccurrences(of: "\n", with: " ")) }
            else if list > 0 { out.add(String(repeating: "  ", count: min(list - 1, 20)) + (item ? "- " : "  ") + t); item = false }
            else { out.add(title ? raw : raw + "\n") }
        }
    }
}
