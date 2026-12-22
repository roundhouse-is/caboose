import PDFKit
import UniformTypeIdentifiers

/// Turns a picked or shared file into words. All of it happens on the phone and beside the screen.
nonisolated enum FileReader {
    private static let most = 60 << 20, mostText = 8 << 20
    static let locked = "This file has a password. Save a copy without it and attach that."

    enum Kind { case pdf, word, open, sheet, rich, web, text }
    /// By its ending, and by what the phone says it is when that says nothing.
    static func kind(_ url: URL) -> Kind? {
        switch url.pathExtension.lowercased() {
        case "pdf": return .pdf
        case "docx", "dotx", "docm": return .word
        case "odt", "ott": return .open
        case "xlsx", "xltx", "xlsm": return .sheet
        case "rtf": return .rich
        case "html", "htm", "xhtml": return .web
        case "doc", "dot", "xls", "ppt", "pptx", "ods", "odp", "key", "pages", "numbers", "epub": return nil
        default:
            guard let t = UTType(filenameExtension: url.pathExtension), !t.identifier.hasPrefix("dyn.") else { return url.pathExtension.isEmpty || plain.contains(url.pathExtension.lowercased()) ? .text : nil }
            return t.conforms(to: .pdf) ? .pdf : t.conforms(to: .text) || t.conforms(to: .json) || t.conforms(to: .xml) || t.conforms(to: .yaml) ? .text : nil
        }
    }
    /// Text files that the phone has no type for.
    private static let plain: Set<String> = ["txt", "md", "markdown", "log", "csv", "tsv", "ini", "conf", "cfg", "toml", "yaml", "yml", "env", "srt", "ics", "vcf", "kt", "kts", "gradle", "rs", "go", "ts", "tsx", "jsx", "tex", "bib", "sql", "diff", "patch"]
    /// What can be picked.
    static let types: [UTType] = [.pdf, .text, .json, .xml, .yaml] + ["docx", "dotx", "docm", "odt", "ott", "xlsx", "xltx", "xlsm"].compactMap { UTType(filenameExtension: $0) } + plain.compactMap { UTType(filenameExtension: $0) }

    static func refusal(_ name: String) -> String {
        switch (name as NSString).pathExtension.lowercased() {
        case "doc", "dot": "\(name) is an old Word file. Save it as .docx or PDF and attach that."
        case "xls": "\(name) is an old Excel file. Save it as .xlsx or PDF and attach that."
        case "ods", "ppt", "pptx", "odp", "key", "pages", "numbers", "epub": "Caboose cannot read this kind of file on the iPhone. Save \(name) as PDF and attach that."
        default: "Caboose reads PDF, Word, Excel, OpenDocument, RTF, web and text files, and pictures. \(name) is none of those."
        }
    }

    /// How many pages go as pictures.
    private static let mostShown = 3

    /// The words, and the first pages without words as pictures. A file that has nothing else needs a chat model that `sees`. Nil: no picture can go along, whatever the model. `step` hears which page of how many is read.
    @concurrent static func read(_ url: URL, as name: String, sees: Bool?, eye: (@Sendable (Data) async -> String?)? = nil, step: @escaping @Sendable (Int, Int) async -> Void) async throws -> (text: FileText, pictures: [Data]) {
        guard let kind = kind(url) else { throw ToolFault(refusal(name)) }
        let size = try? url.resourceValues(forKeys: [.fileSizeKey]).fileSize
        guard let size else { throw ToolFault("\(name) could not be opened.") }
        guard size <= most else { throw ToolFault("\(name) is larger than 60 MB.") }
        do {
            var pictures: [Data] = []
            let text = switch kind {
            case .pdf: try await pdf(url, &pictures, eye, step)
            case .word: try WordFile.read(url)
            case .open: try OpenTextFile.read(url)
            case .sheet: try SheetFile.read(url)
            case .rich: try rich(url)
            case .web: FileText(lines: Web.text(html: decode(try head(url)), page: false).text)
            case .text: try plain(url, size)
            }
            guard sees == true && !pictures.isEmpty || text.parts.contains(where: { !$0.isBlank }) else { throw ToolFault(kind == .pdf ? "\(name) shows no words that Caboose could read" + (sees != false ? "." : ", and your chat model cannot read pictures.") : "\(name) has no words in it.") }
            return (text, pictures)
        } catch let e as ToolFault { throw ToolFault((e.errorDescription ?? "").replacingOccurrences(of: "This file", with: name)) }
    }

    private static func pdf(_ url: URL, _ pictures: inout [Data], _ eye: (@Sendable (Data) async -> String?)?, _ step: @Sendable (Int, Int) async -> Void) async throws -> FileText {
        guard let d = PDFDocument(url: url) else { throw ToolFault(Zip.broken) }
        guard !d.isLocked else { throw ToolFault(locked) }
        var pages: [String] = [], length = 0, eyed: Set<Int> = [], seen: [PaperReader] = []
        for i in 0..<d.pageCount {
            try Task.checkCancellation()
            if i % 10 == 0 { await step(i + 1, d.pageCount) }
            guard let page = d.page(at: i) else { pages.append(""); continue }
            var t = autoreleasepool { PdfText.words(page) }
            if !FileText.readable(t) {
                await step(i + 1, d.pageCount)
                let got = try await PageEye.wordsBy(page, eye: eye)
                t = got.text
                if let by = got.by { eyed.insert(pages.count); seen.append(by) }
            }
            length += t.utf16.count
            if length > FileText.most { break }
            pages.append(t)
        }
        var text = FileText(pages: pages, total: d.pageCount)
        text.eyed = eyed
        text.by = seen.isEmpty ? nil : seen.allSatisfy { $0 == .poor } ? .poor : seen.contains(.server) ? .server : .phone
        for p in text.bare where pictures.count < mostShown {
            try Task.checkCancellation()
            if let data = d.page(at: p - 1).flatMap(PageEye.picture) { pictures.append(data); text.shown.append(p) }
        }
        return text
    }
    private static func rich(_ url: URL) throws -> FileText {
        let d = try head(url)
        guard d.starts(with: Data("{\\rtf".utf8)), let t = try? NSAttributedString(data: d, options: [.documentType: NSAttributedString.DocumentType.rtf], documentAttributes: nil) else { throw ToolFault(Zip.broken) }
        return cut(t.string.replacingOccurrences(of: "\u{FFFC}", with: ""), more: false)
    }
    private static func plain(_ url: URL, _ size: Int) throws -> FileText { cut(decode(try head(url)), more: size > mostText) }
    private static func cut(_ t: String, more: Bool) -> FileText { let long = t.utf16.count > FileText.most; return FileText(lines: long ? String(t.prefix(FileText.most)) : t, more: more || long) }
    private static func head(_ url: URL) throws -> Data {
        guard let h = try? FileHandle(forReadingFrom: url) else { throw ToolFault(Zip.broken) }
        defer { try? h.close() }
        return (try? h.read(upToCount: mostText)) ?? Data()
    }

    /// Text in whatever encoding it was saved: marked, else UTF-8, else the one older Windows programs used.
    static func decode(_ d: Data) -> String {
        if d.starts(with: [0xEF, 0xBB, 0xBF]) { return String(decoding: d.dropFirst(3), as: UTF8.self) }
        if d.starts(with: [0xFF, 0xFE]) { return String(data: d.dropFirst(2), encoding: .utf16LittleEndian) ?? "" }
        if d.starts(with: [0xFE, 0xFF]) { return String(data: d.dropFirst(2), encoding: .utf16BigEndian) ?? "" }
        // A file that is too long was cut anywhere, also inside a letter.
        for end in 0..<(d.count < mostText ? 1 : 4) { if let s = String(data: d.dropLast(end), encoding: .utf8) { return s } }
        return String(data: d, encoding: .windowsCP1252) ?? String(decoding: d, as: UTF8.self)
    }
}
