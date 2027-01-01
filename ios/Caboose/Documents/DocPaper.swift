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
        PdfMetadata.strip(data, keepTitle: keepTitle)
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
