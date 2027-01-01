import PDFKit
import SwiftUI
import WebKit

/// Draws a document on pages: always dark on white, with words that stay words. The engine of the web page lays it out, with no script of the page and
/// nothing to load, so both look alike.
enum DocPaper {
    nonisolated static let chartWidth: CGFloat = 440
    /// What a printer has in the country of the phone.
    static var sheet: CGSize { ["US", "CA", "MX", "PH", "CO", "CL"].contains(Locale.current.region?.identifier) ? CGSize(width: 612, height: 792) : CGSize(width: 595, height: 842) }
    private nonisolated static let edge: CGFloat = 54, foot: CGFloat = 24
    /// WebKit lays a page out this much wider than the paper and draws it smaller.
    private static let fine: CGFloat = 1.25

    static func pdf(_ name: String, _ kind: DocKind, _ text: String, on sheet: CGSize = DocPaper.sheet, picture: (String) -> PagePicture?) async throws -> Data {
        let lying = CGSize(width: sheet.height, height: sheet.width)
        // A table that is too wide gets a page on its side when it is all there is, then smaller letters. In the end each row is a short list.
        let ways: [(CGSize, String)] = kind == .csv ? [(sheet, ""), (lying, ""), (lying, "small"), (sheet, "list")] : [(sheet, ""), (sheet, "small"), (sheet, "list")]
        let c = WKWebViewConfiguration()
        c.defaultWebpagePreferences.allowsContentJavaScript = false
        c.websiteDataStore = .nonPersistent()
        let web = WKWebView(frame: CGRect(x: 0, y: 0, width: (sheet.width - 2 * edge) * fine, height: sheet.height * fine), configuration: c)
        web.mediaType = "print"; web.overrideUserInterfaceStyle = .light
        try await Loading().load(DocHtml.page(name, kind, text, paper: true, picture: picture, chart: chart), into: web)
        var size = sheet
        for (s, look) in ways {
            size = s
            web.frame.size.width = (s.width - 2 * edge) * fine
            let over = try await web.callAsyncJavaScript("document.body.className = look; return Math.max(0, ...Array.from(document.querySelectorAll('table'), t => t.scrollWidth)) - wide", arguments: ["look": look, "wide": web.frame.width], contentWorld: .defaultClient)
            if (over as? Double ?? 0) > 1 { continue }
            if kind == .csv, look != "list" { _ = try await web.callAsyncJavaScript(parted, arguments: ["high": (s.height - 2 * edge - foot) * fine * 0.98], contentWorld: .defaultClient) }
            break
        }
        try Task.checkCancellation()
        let draw = drawing(name, size, web)
        let plain = draw(nil)
        // Where the headings and the addresses came to stand is known only now.
        guard kind == .markdown, let m = PDFDocument(data: plain).map({ Marks($0, Markdown.blocks(DocExport.body(text))) }), m.outline != nil || !m.links.isEmpty else { return plain }
        return draw(m)
    }

    /// A web page, as it looks on paper.
    static func pdf(_ page: PageSource) async throws -> Data {
        let sheet = sheet, web = LockedWeb(page, .paper)
        web.web.frame = CGRect(x: 0, y: 0, width: (sheet.width - 2 * edge) * fine, height: sheet.height * fine)
        web.web.mediaType = "print"; web.web.overrideUserInterfaceStyle = .light
        let end = await web.load(within: nil)
        try Task.checkCancellation()
        guard end == .shown else { throw CocoaError(.fileWriteUnknown) }
        return drawing(page.title, sheet, web.web)(nil)
    }

    private static func drawing(_ name: String, _ size: CGSize, _ web: WKWebView) -> (Marks?) -> Data {
        let pages = Pages(size, edge, web.viewPrintFormatter()), format = UIGraphicsPDFRendererFormat()
        format.documentInfo = [kCGPDFContextTitle as String: name]
        let bounds = CGRect(origin: .zero, size: size)
        return { marks in
            let raw = UIGraphicsPDFRenderer(bounds: bounds, format: format).pdfData { c in
                if let o = marks?.outline { CGPDFContextSetOutline(c.cgContext, o as CFDictionary) }
                for i in 0..<pages.numberOfPages {
                    c.beginPage(); UIColor.white.setFill(); c.fill(bounds); pages.drawPage(at: i, in: bounds)
                    for l in marks?.links ?? [] where l.page == i { c.setURL(l.url, for: l.place) }
                }
            }
            return Self.stripMetadata(raw, keepTitle: true)
        }
    }

    /// Scrubs PDF Info entries (optionally keeping `/Title`) and XMP `/Metadata` streams in place
    /// using ASCII spaces so all xref byte offsets stay valid. Skips binary `stream ... endstream`
    /// payloads to avoid corrupting content or image streams.
    nonisolated static func stripMetadata(_ data: Data, keepTitle: Bool = false) -> Data {
        guard data.count >= 5, data.prefix(5).elementsEqual([0x25, 0x50, 0x44, 0x46, 0x2D]) else { return data }
        var bytes = [UInt8](data)
        PdfMetaScrub.scrubInPlace(&bytes, keepTitle: keepTitle)
        return Data(bytes)
    }

    private nonisolated enum PdfMetaScrub {
        private struct DictEntry { let key: String; let keyStart: Int; let valStart: Int; let valEnd: Int }
        private struct ObjRef { let objNum: Int; let end: Int }
        private struct InfoRef { let objNum: Int; let entryStart: Int; let entryEnd: Int }

        private static let space: UInt8 = 0x20
        private static func isWs(_ c: UInt8) -> Bool { c == 0x00 || c == 0x09 || c == 0x0A || c == 0x0C || c == 0x0D || c == 0x20 }
        private static func isDelim(_ c: UInt8) -> Bool {
            c == 0x28 || c == 0x29 || c == 0x3C || c == 0x3E ||
            c == 0x5B || c == 0x5D || c == 0x7B || c == 0x7D || c == 0x2F || c == 0x25
        }
        private static func isSep(_ c: UInt8) -> Bool { isWs(c) || isDelim(c) }
        private static func isDigit(_ c: UInt8) -> Bool { c >= 0x30 && c <= 0x39 }
        private static func ascii(_ b: [UInt8], _ start: Int, _ end: Int) -> String {
            guard end > start else { return "" }
            return String(decoding: b[start..<end], as: UTF8.self)
        }
        private static func matchesAt(_ b: [UInt8], _ pos: Int, _ s: [UInt8]) -> Bool {
            guard pos >= 0, pos + s.count <= b.count else { return false }
            for i in 0..<s.count where b[pos + i] != s[i] { return false }
            return true
        }
        private static let kwDictOpen: [UInt8] = [0x3C, 0x3C]
        private static let kwDictClose: [UInt8] = [0x3E, 0x3E]
        private static let kwObj: [UInt8] = Array("obj".utf8)
        private static let kwStream: [UInt8] = Array("stream".utf8)
        private static let kwEndstream: [UInt8] = Array("endstream".utf8)
        private static let kwEndobj: [UInt8] = Array("endobj".utf8)
        private static let kwTrailer: [UInt8] = Array("trailer".utf8)

        private static func skipWsAndComments(_ b: [UInt8], _ from: Int) -> Int {
            var i = from
            while i < b.count {
                let c = b[i]
                if isWs(c) {
                    i += 1
                } else if c == 0x25 {
                    i += 1
                    while i < b.count {
                        let e = b[i]; i += 1
                        if e == 0x0A || e == 0x0D { break }
                    }
                } else {
                    return i
                }
            }
            return i
        }

        private static func parseUint(_ b: [UInt8], _ from: Int) -> (Int, Int)? {
            var i = from
            guard i < b.count, isDigit(b[i]) else { return nil }
            var v = 0
            while i < b.count, isDigit(b[i]) {
                let d = Int(b[i] - 0x30)
                guard v <= (Int.max - d) / 10 else { return nil }
                v = v * 10 + d
                i += 1
            }
            return (v, i)
        }

        private static func skipLiteralString(_ b: [UInt8], _ start: Int) -> Int {
            var i = start + 1
            var depth = 1
            while i < b.count {
                let c = b[i]
                if c == 0x5C {
                    i += (i + 1 < b.count) ? 2 : 1
                } else if c == 0x28 {
                    depth += 1; i += 1
                } else if c == 0x29 {
                    depth -= 1; i += 1
                    if depth == 0 { return i }
                } else {
                    i += 1
                }
            }
            return -1
        }

        private static func skipHexString(_ b: [UInt8], _ start: Int) -> Int {
            var i = start + 1
            while i < b.count {
                if b[i] == 0x3E { return i + 1 }
                i += 1
            }
            return -1
        }

        private static func skipName(_ b: [UInt8], _ start: Int) -> Int {
            var i = start + 1
            while i < b.count, !isSep(b[i]) { i += 1 }
            return i
        }

        private static func findDictEnd(_ b: [UInt8], _ start: Int) -> Int {
            guard matchesAt(b, start, kwDictOpen) else { return -1 }
            var i = start + 2
            var depth = 1
            while i < b.count {
                let c = b[i]
                if c == 0x25 {
                    i += 1
                    while i < b.count {
                        let e = b[i]; i += 1
                        if e == 0x0A || e == 0x0D { break }
                    }
                } else if c == 0x28 {
                    let next = skipLiteralString(b, i)
                    guard next >= 0 else { return -1 }
                    i = next
                } else if c == 0x3C && i + 1 < b.count && b[i + 1] == 0x3C {
                    depth += 1; i += 2
                } else if c == 0x3E && i + 1 < b.count && b[i + 1] == 0x3E {
                    depth -= 1; i += 2
                    if depth == 0 { return i }
                } else if c == 0x3C {
                    let next = skipHexString(b, i)
                    guard next >= 0 else { return -1 }
                    i = next
                } else {
                    i += 1
                }
            }
            return -1
        }

        private static func skipArray(_ b: [UInt8], _ start: Int) -> Int {
            var i = start + 1
            var depth = 1
            while i < b.count {
                let c = b[i]
                if c == 0x25 {
                    i += 1
                    while i < b.count {
                        let e = b[i]; i += 1
                        if e == 0x0A || e == 0x0D { break }
                    }
                } else if c == 0x28 {
                    let next = skipLiteralString(b, i)
                    guard next >= 0 else { return -1 }
                    i = next
                } else if c == 0x3C && i + 1 < b.count && b[i + 1] == 0x3C {
                    let next = findDictEnd(b, i)
                    guard next >= 0 else { return -1 }
                    i = next
                } else if c == 0x3C {
                    let next = skipHexString(b, i)
                    guard next >= 0 else { return -1 }
                    i = next
                } else if c == 0x5B {
                    depth += 1; i += 1
                } else if c == 0x5D {
                    depth -= 1; i += 1
                    if depth == 0 { return i }
                } else {
                    i += 1
                }
            }
            return -1
        }

        private static func readRef(_ b: [UInt8], _ start: Int) -> ObjRef? {
            guard let obj = parseUint(b, start) else { return nil }
            let ws1 = skipWsAndComments(b, obj.1)
            guard ws1 > obj.1, let gen = parseUint(b, ws1) else { return nil }
            let ws2 = skipWsAndComments(b, gen.1)
            guard ws2 > gen.1, ws2 < b.count, b[ws2] == 0x52 else { return nil }
            let end = ws2 + 1
            if end < b.count && !isSep(b[end]) { return nil }
            return ObjRef(objNum: obj.0, end: end)
        }

        private static func readValueEnd(_ b: [UInt8], _ start: Int) -> Int {
            guard start < b.count else { return -1 }
            let c = b[start]
            if matchesAt(b, start, kwDictOpen) { return findDictEnd(b, start) }
            if c == 0x3C { return skipHexString(b, start) }
            if c == 0x28 { return skipLiteralString(b, start) }
            if c == 0x5B { return skipArray(b, start) }
            if c == 0x2F { return skipName(b, start) }
            if isDigit(c), let ref = readRef(b, start) { return ref.end }
            var i = start
            while i < b.count, !isSep(b[i]) { i += 1 }
            return i
        }

        private static func parseDictEntries(_ b: [UInt8], _ dictStart: Int, _ dictEnd: Int) -> [DictEntry] {
            let limit = dictEnd - 2
            var out: [DictEntry] = []
            var i = skipWsAndComments(b, dictStart + 2)
            while i < limit {
                guard b[i] == 0x2F else { break }
                let keyEnd = skipName(b, i)
                let key = ascii(b, i, keyEnd)
                let valStart = skipWsAndComments(b, keyEnd)
                let valEnd = readValueEnd(b, valStart)
                guard valEnd > valStart, valEnd <= limit else { break }
                out.append(DictEntry(key: key, keyStart: i, valStart: valStart, valEnd: valEnd))
                i = skipWsAndComments(b, valEnd)
            }
            return out
        }

        private static func matchObjHeader(_ b: [UInt8], _ start: Int) -> (Int, Int)? {
            guard let obj = parseUint(b, start) else { return nil }
            let ws1 = skipWsAndComments(b, obj.1)
            guard ws1 > obj.1, let gen = parseUint(b, ws1) else { return nil }
            let ws2 = skipWsAndComments(b, gen.1)
            guard ws2 > gen.1, matchesAt(b, ws2, kwObj) else { return nil }
            let end = ws2 + 3
            if end < b.count && !isSep(b[end]) { return nil }
            return (obj.0, end)
        }

        private static func findStreamBounds(_ b: [UInt8], _ afterDict: Int, _ directLength: Int?) -> (Int, Int, Int)? {
            guard matchesAt(b, afterDict, kwStream) else { return nil }
            let e = afterDict + kwStream.count
            let streamStart: Int
            if e + 1 < b.count && b[e] == 0x0D && b[e + 1] == 0x0A {
                streamStart = e + 2
            } else if e < b.count && (b[e] == 0x0A || b[e] == 0x0D) {
                streamStart = e + 1
            } else {
                return nil
            }
            if let len = directLength, len >= 0, streamStart <= b.count - len {
                var k = streamStart + len
                while k < b.count && (b[k] == 0x20 || b[k] == 0x09 || b[k] == 0x0D || b[k] == 0x0A) { k += 1 }
                if matchesAt(b, k, kwEndstream) && (k + kwEndstream.count >= b.count || isSep(b[k + kwEndstream.count])) {
                    return (streamStart, streamStart + len, k + kwEndstream.count)
                }
            }
            var i = streamStart
            while i + kwEndstream.count <= b.count {
                if matchesAt(b, i, kwEndstream) && (i + kwEndstream.count >= b.count || isSep(b[i + kwEndstream.count])) {
                    let atStart = i == streamStart || b[i - 1] == 0x0A || b[i - 1] == 0x0D
                    let followedByEndObj: Bool
                    if atStart {
                        followedByEndObj = false
                    } else {
                        let after = skipWsAndComments(b, i + kwEndstream.count)
                        followedByEndObj = matchesAt(b, after, kwEndobj) && (after + kwEndobj.count >= b.count || isSep(b[after + kwEndobj.count]))
                    }
                    if atStart || followedByEndObj {
                        var streamEnd = i
                        if streamEnd > streamStart && b[streamEnd - 1] == 0x0A { streamEnd -= 1 }
                        if streamEnd > streamStart && b[streamEnd - 1] == 0x0D { streamEnd -= 1 }
                        return (streamStart, streamEnd, i + kwEndstream.count)
                    }
                }
                i += 1
            }
            return nil
        }

        private static func blank(_ b: inout [UInt8], _ start: Int, _ end: Int) {
            let from = max(0, min(start, b.count))
            let to = max(from, min(end, b.count))
            guard to > from else { return }
            for i in from..<to { b[i] = space }
        }

        private static func collectDictMetadata(
            _ b: [UInt8],
            _ dictStart: Int,
            _ dictEnd: Int,
            metadataObjNums: inout Set<Int>,
            blankRanges: inout [(Int, Int)],
            infoRefs: inout [InfoRef]?,
            inlineInfoDicts: inout [(Int, Int)]?
        ) {
            for entry in parseDictEntries(b, dictStart, dictEnd) {
                if entry.key == "/Metadata" {
                    if let ref = readRef(b, entry.valStart), ref.end == entry.valEnd {
                        metadataObjNums.insert(ref.objNum)
                        blankRanges.append((entry.keyStart, entry.valEnd))
                    } else if matchesAt(b, entry.valStart, kwDictOpen) {
                        blankRanges.append((entry.keyStart, entry.valEnd))
                    }
                } else if entry.key == "/Info", infoRefs != nil, inlineInfoDicts != nil {
                    if let ref = readRef(b, entry.valStart), ref.end == entry.valEnd {
                        infoRefs?.append(InfoRef(objNum: ref.objNum, entryStart: entry.keyStart, entryEnd: entry.valEnd))
                    } else if matchesAt(b, entry.valStart, kwDictOpen) {
                        inlineInfoDicts?.append((entry.valStart, entry.valEnd))
                    }
                } else if matchesAt(b, entry.valStart, kwDictOpen) {
                    var noInfo: [InfoRef]? = nil
                    var noInline: [(Int, Int)]? = nil
                    collectDictMetadata(b, entry.valStart, entry.valEnd, metadataObjNums: &metadataObjNums, blankRanges: &blankRanges, infoRefs: &noInfo, inlineInfoDicts: &noInline)
                }
            }
        }

        static func scrubInPlace(_ b: inout [UInt8], keepTitle: Bool) {
            var dictRangesByObj: [Int: [(Int, Int)]] = [:]
            var stringRangesByObj: [Int: [(Int, Int)]] = [:]
            var streamsByObj: [Int: [(Int, Int)]] = [:]
            var metadataObjNums: Set<Int> = []
            var blankRanges: [(Int, Int)] = []
            var infoRefs: [InfoRef]? = []
            var inlineInfoDicts: [(Int, Int)]? = []

            var pos = 0
            while pos < b.count {
                let c = b[pos]
                if c == 0x25 {
                    pos += 1
                    while pos < b.count {
                        let e = b[pos]; pos += 1
                        if e == 0x0A || e == 0x0D { break }
                    }
                    continue
                }
                if isDigit(c) && (pos == 0 || isSep(b[pos - 1])) {
                    if let header = matchObjHeader(b, pos) {
                        let (objNum, afterObj) = header
                        let body = skipWsAndComments(b, afterObj)
                        if matchesAt(b, body, kwDictOpen) {
                            let dictEnd = findDictEnd(b, body)
                            if dictEnd > body {
                                dictRangesByObj[objNum, default: []].append((body, dictEnd))
                                let entries = parseDictEntries(b, body, dictEnd)
                                let isMetadata = entries.contains { $0.key == "/Type" && ascii(b, $0.valStart, $0.valEnd) == "/Metadata" }
                                let isXRef = entries.contains { $0.key == "/Type" && ascii(b, $0.valStart, $0.valEnd) == "/XRef" }
                                if isMetadata { metadataObjNums.insert(objNum) }
                                if isXRef {
                                    collectDictMetadata(b, body, dictEnd, metadataObjNums: &metadataObjNums, blankRanges: &blankRanges, infoRefs: &infoRefs, inlineInfoDicts: &inlineInfoDicts)
                                } else {
                                    var noInfo: [InfoRef]? = nil
                                    var noInline: [(Int, Int)]? = nil
                                    collectDictMetadata(b, body, dictEnd, metadataObjNums: &metadataObjNums, blankRanges: &blankRanges, infoRefs: &noInfo, inlineInfoDicts: &noInline)
                                }
                                let directLength = entries.first { $0.key == "/Length" }.flatMap { e -> Int? in
                                    guard let parsed = parseUint(b, e.valStart), parsed.1 == e.valEnd else { return nil }
                                    return parsed.0
                                }
                                let afterDict = skipWsAndComments(b, dictEnd)
                                if let stream = findStreamBounds(b, afterDict, directLength) {
                                    streamsByObj[objNum, default: []].append((stream.0, stream.1))
                                    pos = stream.2
                                } else {
                                    pos = dictEnd
                                }
                                continue
                            }
                        } else if body < b.count && b[body] == 0x28 {
                            let end = skipLiteralString(b, body)
                            if end > body + 1 {
                                stringRangesByObj[objNum, default: []].append((body + 1, end - 1))
                                pos = end
                                continue
                            }
                        } else if body < b.count && b[body] == 0x3C && !matchesAt(b, body, kwDictOpen) {
                            let end = skipHexString(b, body)
                            if end > body + 1 {
                                stringRangesByObj[objNum, default: []].append((body + 1, end - 1))
                                pos = end
                                continue
                            }
                        }
                        pos = afterObj
                        continue
                    }
                    while pos < b.count && isDigit(b[pos]) { pos += 1 }
                    continue
                }
                if c == 0x74 && (pos == 0 || isSep(b[pos - 1])) && matchesAt(b, pos, kwTrailer) &&
                    (pos + kwTrailer.count >= b.count || isSep(b[pos + kwTrailer.count]))
                {
                    let dictStart = skipWsAndComments(b, pos + kwTrailer.count)
                    if matchesAt(b, dictStart, kwDictOpen) {
                        let dictEnd = findDictEnd(b, dictStart)
                        if dictEnd > dictStart {
                            collectDictMetadata(b, dictStart, dictEnd, metadataObjNums: &metadataObjNums, blankRanges: &blankRanges, infoRefs: &infoRefs, inlineInfoDicts: &inlineInfoDicts)
                            pos = dictEnd
                            continue
                        }
                    }
                    pos += kwTrailer.count
                    continue
                }
                pos += 1
            }

            var infoStringObjs: Set<Int> = []
            func scrubInfoDict(_ data: inout [UInt8], _ dictStart: Int, _ dictEnd: Int, _ stringObjs: inout Set<Int>) {
                for entry in parseDictEntries(data, dictStart, dictEnd) {
                    if keepTitle && entry.key == "/Title" { continue }
                    if let ref = readRef(data, entry.valStart), ref.end == entry.valEnd {
                        stringObjs.insert(ref.objNum)
                    }
                    blank(&data, entry.keyStart, entry.valEnd)
                }
            }

            for (start, end) in blankRanges { blank(&b, start, end) }
            for objNum in metadataObjNums {
                for (start, end) in streamsByObj[objNum] ?? [] { blank(&b, start, end) }
            }
            for (start, end) in inlineInfoDicts ?? [] { scrubInfoDict(&b, start, end, &infoStringObjs) }
            for ref in infoRefs ?? [] {
                if let dicts = dictRangesByObj[ref.objNum], !dicts.isEmpty {
                    for (start, end) in dicts { scrubInfoDict(&b, start, end, &infoStringObjs) }
                } else if !keepTitle {
                    blank(&b, ref.entryStart, ref.entryEnd)
                }
            }
            for objNum in infoStringObjs {
                for (start, end) in stringRangesByObj[objNum] ?? [] { blank(&b, start, end) }
            }
        }
    }

    /// The names of the columns stand on every page, which the engine does not do by itself: a long table becomes one for each page.
    private static let parted = """
    const first = document.querySelector('table');
    if (!first) return;
    const head = first.tHead.offsetHeight, widths = Array.from(first.tHead.rows[0].cells, c => c.getBoundingClientRect().width);
    const rows = Array.from(first.tBodies[0].rows, r => [r, r.getBoundingClientRect().height]);
    let body = first.tBodies[0], used = first.getBoundingClientRect().top + scrollY + head, place = first.parentNode;
    const set = t => Array.from(t.tHead.rows[0].cells).forEach((c, i) => { c.style.boxSizing = 'border-box'; c.style.width = widths[i] + 'px' });
    set(first);
    for (const [row, tall] of rows) {
        if (used + tall > high && body.rows.length) {
            const part = document.createElement('div'), table = document.createElement('table');
            part.className = 'wide next';
            table.append(first.tHead.cloneNode(true), document.createElement('tbody'));
            part.append(table); place.after(part);
            place = part; body = table.tBodies[0]; used = head;
        }
        body.append(row); used += tall;
    }
    """

    private static func chart(_ c: Card.Chart) -> Data? { ChartPicture.png(c, width: chartWidth) }

    private final class Loading: NSObject, WKNavigationDelegate {
        private var done: CheckedContinuation<Void, Error>?
        func load(_ html: String, into web: WKWebView) async throws {
            web.navigationDelegate = self
            try await withCheckedThrowingContinuation { done = $0; web.loadHTMLString(html, baseURL: nil) }
        }
        private func end(_ e: Error?) { if let e { done?.resume(throwing: e) } else { done?.resume() }; done = nil }
        func webView(_ w: WKWebView, didFinish: WKNavigation!) { end(nil) }
        func webView(_ w: WKWebView, didFail: WKNavigation!, withError e: Error) { end(e) }
        func webView(_ w: WKWebView, didFailProvisionalNavigation: WKNavigation!, withError e: Error) { end(e) }
        func webViewWebContentProcessDidTerminate(_ w: WKWebView) { end(CocoaError(.fileWriteUnknown)) }
    }

    private nonisolated final class Pages: UIPrintPageRenderer {
        private let size: CGSize, edge: CGFloat
        init(_ size: CGSize, _ edge: CGFloat, _ text: UIPrintFormatter) {
            self.size = size; self.edge = edge
            super.init()
            footerHeight = foot
            addPrintFormatter(text, startingAtPageAt: 0)
        }
        override var paperRect: CGRect { CGRect(origin: .zero, size: size) }
        override var printableRect: CGRect { paperRect.insetBy(dx: edge, dy: edge) }
        override func drawFooterForPage(at i: Int, in r: CGRect) {
            guard numberOfPages > 1 else { return }
            let t = NSAttributedString(string: "\(i + 1) / \(numberOfPages)", attributes: [.font: UIFont.systemFont(ofSize: 9), .foregroundColor: UIColor.darkGray])
            t.draw(at: CGPoint(x: r.midX - t.size().width / 2, y: r.maxY - t.size().height))
        }
    }

    /// The headings as a list to jump from, and the addresses at the end as links.
    private struct Marks {
        private(set) var outline: [CFString: Any]?, links: [(page: Int, place: CGRect, url: URL)] = []

        init(_ pdf: PDFDocument, _ blocks: [Block]) {
            var last: PDFSelection?
            func next(_ words: String, _ fits: (PDFSelection) -> Bool) -> PDFSelection? {
                var found = last == nil ? pdf.findString(words, withOptions: []).first : pdf.findString(words, fromSelection: last, withOptions: [])
                while let f = found, !fits(f) { found = pdf.findString(words, fromSelection: f, withOptions: []) }
                if found != nil { last = found }
                return found
            }
            final class Item { let level: Int, title: String, page: Int; var under: [Item] = []; init(_ l: Int, _ t: String, _ p: Int) { level = l; title = t; page = p } }
            let root = Item(0, "", 0)
            var open = [root]
            for case .heading(let level, let t) in blocks {
                let words = Markdown.spans(t).map(\.text).joined()
                // A heading is a line of its own, so a word in the text before it is not taken for it.
                guard !words.isBlank, let page = next(words, { f in
                    guard let line = f.copy() as? PDFSelection else { return false }
                    line.extendForLineBoundaries()
                    return line.string?.trimmingCharacters(in: .whitespacesAndNewlines) == f.string
                })?.pages.first else { continue }
                let item = Item(level, words, pdf.index(for: page))
                while open.last!.level >= level { open.removeLast() }
                open.last!.under.append(item); open.append(item)
            }
            func written(_ i: Item) -> [CFString: Any] {
                var d: [CFString: Any] = [kCGPDFOutlineTitle: i.title, kCGPDFOutlineDestination: i.page + 1]
                if !i.under.isEmpty { d[kCGPDFOutlineChildren] = i.under.map(written) }
                return d
            }
            if !root.under.isEmpty { outline = [kCGPDFOutlineChildren: root.under.map(written)] }
            for l in Markdown.links(blocks) {
                guard let url = URL(string: l.url), let found = next(l.url, { _ in true }) else { continue }
                for part in found.selectionsByLine() {
                    guard let page = part.pages.first else { continue }
                    let r = part.bounds(for: page)
                    links.append((pdf.index(for: page), CGRect(x: r.minX, y: page.bounds(for: .mediaBox).height - r.maxY, width: r.width, height: r.height), url))
                }
            }
        }
    }
}
