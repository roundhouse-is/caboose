import Foundation

/// A document as one web page: headings as headings, tables as tables, no script, and a rule that nothing is loaded. The PDF is drawn from it.
nonisolated enum DocHtml {
    /// The classes `small` and `list` are for tables that are too wide for paper, see `DocPaper`.
    private static let style = """
    :root{color-scheme:light dark;--text:#141412;--soft:#57574e;--rule:#c8c5b9;--ground:#f2f0e9;--bg:#fff}
    @media screen and (prefers-color-scheme:dark){:root{--text:#f2f0e9;--soft:#b9b7a9;--rule:#57574e;--ground:#2a2a27;--bg:#1a1a18}}
    body{font:1.125rem/1.55 system-ui,sans-serif;color:var(--text);background:var(--bg);max-width:44rem;margin:2rem auto;padding:0 1rem;overflow-wrap:break-word}
    h1{font-size:1.9rem;line-height:1.2}h2{font-size:1.45rem;line-height:1.25;margin-top:2rem}h3,h4,h5,h6{font-size:1.15rem}
    a{color:inherit}img{display:block;max-width:100%;height:auto}figure{margin:1.5rem 0;padding:1rem;background:#fff;color:#141412}figcaption{font-weight:bold;margin-bottom:.6rem}figure.photo{padding:0;background:none;color:inherit;break-inside:avoid}.photo figcaption{font-weight:normal;margin:.4rem 0 0}
    .wide{overflow-x:auto}table{border-collapse:collapse}th,td{text-align:start;vertical-align:top;padding:.45rem .9rem .45rem 0;border-bottom:1px solid var(--rule);overflow-wrap:normal}th{border-bottom:2px solid var(--text)}.end{text-align:end}
    pre,code{font-family:ui-monospace,monospace;background:var(--ground)}code{font-size:.95em;padding:0 .2em}pre{font-size:1rem;padding:.8rem;white-space:pre-wrap}
    blockquote{margin:1rem 0;padding-inline-start:1rem;border-inline-start:3px solid var(--rule);color:var(--soft)}
    ul.box{list-style:none;padding-inline-start:.2rem}hr{border:0;border-top:1px solid var(--rule)}
    @media print{body{font-size:11pt;max-width:none;margin:0;padding:0}h1{font-size:20pt}h2{font-size:15pt}h3,h4,h5,h6{font-size:12pt}pre{font-size:9.5pt}h1,h2,h3,h4,h5,h6,figcaption{break-after:avoid}tr,figure,img{break-inside:avoid}figure{padding:0}section{border-top:1px solid var(--rule);margin-top:16pt}section p{font-size:9pt;margin:3pt 0;overflow-wrap:anywhere}h6{margin:8pt 0 4pt}.next{break-before:page}.wide{overflow:visible}
    .small table{font-size:8pt}.list table,.list tbody,.list tr,.list td{display:block}.list thead{display:none}.list tr{padding:6pt 0;border-bottom:1px solid var(--rule)}.list td{border:0;padding:1pt 0;text-align:start}.list td:empty{display:none}.list td[data-name]:before{content:attr(data-name) ": ";font-weight:bold}}
    """

    static func escaped(_ s: String) -> String { s.replacingOccurrences(of: "&", with: "&amp;").replacingOccurrences(of: "<", with: "&lt;").replacingOccurrences(of: ">", with: "&gt;").replacingOccurrences(of: "\"", with: "&quot;") }
    private static func lines(_ s: String) -> String { escaped(s).replacingOccurrences(of: "\n", with: "<br>") }
    private static func inline(_ s: String) -> String {
        Markdown.spans(s).map { r in
            var t = lines(r.text)
            if r.code { t = "<code>\(t)</code>" }
            if r.bold { t = "<strong>\(t)</strong>" }
            if r.italic { t = "<em>\(t)</em>" }
            // A link to another chat opens nothing outside of the app.
            return r.url.map { $0.hasPrefix("http") ? "<a href=\"\(escaped($0))\" rel=\"noreferrer\">\(t)</a>" : t } ?? t
        }.joined()
    }

    /// `picture` gives a picture of the chat by the name of its file. `chart` draws a chart and gives the bytes of a PNG. `paper` adds the addresses of the links at the end, and to each cell the name of its
    /// column, for a table that becomes a list.
    static func page(_ name: String, _ kind: DocKind, _ text: String, paper: Bool = false, picture: (String) -> PagePicture?, chart: (Card.Chart) -> Data?) -> String {
        func table(_ cols: [String], _ rows: [[String]], _ end: Set<Int>, _ cell: (String) -> String) -> String {
            func at(_ i: Int) -> String { end.contains(i) ? " class=\"end\"" : "" }
            func named(_ i: Int) -> String { paper && !cols[i].isBlank ? " data-name=\"\(escaped(Markdown.spans(cols[i]).map(\.text).joined()))\"" : "" }
            return "<div class=\"wide\"><table><thead><tr>" + cols.indices.map { "<th scope=\"col\" dir=\"auto\"\(at($0))>\(cell(cols[$0]))</th>" }.joined() + "</tr></thead>\n<tbody>"
                + rows.map { r in "<tr>" + cols.indices.map { "<td dir=\"auto\"\(at($0))\(named($0))>\(cell(r[$0]))</td>" }.joined() + "</tr>" }.joined(separator: "\n") + "</tbody></table></div>\n"
        }
        var body = ""
        func title(_ t: String) { body += "<h1 dir=\"auto\">\(escaped(t))</h1>\n" }
        switch kind {
        case .csv:
            title(name)
            let rows = Csv.rows(text)
            if let head = rows.first {
                let rest = Array(rows.dropFirst()), end = head.indices.filter { c in !rest.isEmpty && ChartNumbers.column(rest.map { $0[c] }).values.enumerated().allSatisfy { $1 != nil || rest[$0][c].isEmpty } }
                body += table(head, rest, Set(end), lines)
            }
        // It is a page already, and leaves through `PageSource.alone`.
        case .web: break
        case .text: title(name); body += "<pre dir=\"auto\">\(escaped(text))</pre>\n"
        case .markdown:
            let blocks = Markdown.blocks(DocExport.body(text, own: true))
            DocExport.title(name, kind, blocks).map(title)
            var lists: [(tag: String, depth: Int)] = []
            func close(to depth: Int) { while let l = lists.last, l.depth >= depth { body += "</li></\(l.tag)>\n"; lists.removeLast() } }
            for b in blocks {
                if case .item = b {} else { close(to: 0) }
                switch b {
                case .heading(let n, let t): body += "<h\(n) dir=\"auto\">\(inline(t))</h\(n)>\n"
                case .paragraph(let t): body += "<p dir=\"auto\">\(inline(t))</p>\n"
                // One from the web is a link by now.
                case .picture(let alt, let src):
                    if let p = picture(DocPictures.name(String(src.dropFirst(DocPictures.scheme.count)))) {
                        body += "<figure class=\"photo\"><img src=\"\(p.inside)\" alt=\"\(escaped(alt))\">" + (alt.isEmpty ? "" : "<figcaption dir=\"auto\">\(escaped(alt))</figcaption>") + "</figure>\n"
                    } else if !alt.isEmpty { body += "<p dir=\"auto\"><em>\(escaped(alt))</em></p>\n" }
                case .quote(let t): body += "<blockquote dir=\"auto\">\(inline(t))</blockquote>\n"
                case .rule: body += "<hr>\n"
                case .table(let cols, let rows, let end): body += table(cols, rows, end, inline)
                case .code(let t, let lang):
                    if let c = Cards.chart(lang, t), let p = chart(c) {
                        body += "<figure>" + (c.head.title.isEmpty ? "" : "<figcaption dir=\"auto\">\(escaped(c.head.title))</figcaption>") + "<img src=\"data:image/png;base64,\(p.base64EncodedString())\" width=\"\(Int(DocPaper.chartWidth))\" alt=\"\(escaped(Cards.summary(.chart(c))))\"></figure>\n"
                    } else { body += "<pre>\(escaped(t))</pre>\n" }
                case .item(let mark, let t, let depth):
                    let box = Markdown.box(t), tag = box == nil && mark.first?.isNumber == true ? "ol" : "ul"
                    close(to: depth + 1)
                    if let l = lists.last, l.depth == depth { if l.tag == tag { body += "</li>\n" } else { close(to: depth) } }
                    if lists.last?.depth != depth { lists.append((tag, depth)); body += tag == "ol" ? "<ol start=\"\(mark.dropLast())\">" : box == nil ? "<ul>" : "<ul class=\"box\">" }
                    body += "<li dir=\"auto\">" + (box.map { "<input type=\"checkbox\" \($0.on ? "checked " : "")disabled aria-label=\"\($0.on ? "Done" : "Open")\"> " } ?? "") + inline(box?.words ?? t)
                }
            }
            close(to: 0)
            let links = paper ? Markdown.links(blocks) : []
            if !links.isEmpty { body += "<section><h6>Links</h6>" + links.map { "<p>\(escaped($0.text)): \(escaped($0.url))</p>" }.joined(separator: "\n") + "</section>\n" }
        }
        return "<!DOCTYPE html>\n<html><head><meta charset=\"utf-8\"><meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">\n"
            + "<meta http-equiv=\"Content-Security-Policy\" content=\"default-src 'none'; img-src data:; style-src 'unsafe-inline'\"><meta name=\"referrer\" content=\"no-referrer\">\n"
            + "<title>\(escaped(name))</title>\n<style>\(style)</style></head>\n<body>\n\(body)</body></html>\n"
    }
}
