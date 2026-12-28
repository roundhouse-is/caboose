import Foundation

/// The shape of one mail's HTML, kept beside its text when the copy is made: headings, paragraphs, label/value rows,
/// small tables, lists, and one folded part for small print and links. It reads the same tokens and bounds as
/// `MailText.seen`, never follows a link, and its output is plain strings.
nonisolated enum MailLook {
    enum Block: Equatable, Sendable {
        case heading(String)
        case para(String)
        case row(String, String)
        case table(headers: [String], rows: [[String]])
        case list([String])
    }

    struct Look: Equatable, Sendable {
        var blocks: [Block] = []
        var smallPrint: [String] = []
    }

    private static let lookBytes = 20_000, lookBlocks = 200, lookLines = 200, maxNodes = 50_000
    /// So deep, the tree is walked by functions that call themselves, and a mail is read on a thread with 512 KB of stack. What lies deeper
    /// goes to the last element above that can hold words: they stay, its shape does not.
    private static let deepestNode = 200
    private static let wordless: Set = ["table", "thead", "tbody", "tfoot", "colgroup", "tr", "ul", "ol"]

    private final class TextNode {
        private var parts: [String] = []
        func append(_ t: String) { parts.append(t) }
        var s: String { parts.joined() }
    }

    private final class Node {
        let tag: String, href: String, small: Bool, footer: Bool, bold: Bool
        var children: [Any] = []
        init(tag: String, href: String = "", small: Bool = false, footer: Bool = false, bold: Bool = false) {
            self.tag = tag; self.href = href; self.small = small; self.footer = footer; self.bold = bold
        }
        func addText(_ s: String) {
            if s.isEmpty { return }
            if let last = children.last as? TextNode { last.append(s) } else { let t = TextNode(); t.append(s); children.append(t) }
        }
    }

    private struct Frame { let name: String, node: Node?, hides: Bool }
    private struct LinkInfo { let display: String, host: String, long: Bool, foldLine: String }
    private struct Cell { let text: String, fold: String, th: Bool, hrefs: [String] }
    private struct RowCells { let cells: [Cell], head: Bool }

    private final class InlineOut {
        var sb = "", fold = ""
        var hasContent = false, allBold = true, onlyLinks = true
        var links: [LinkInfo] = [], hrefs: [String] = []

        func addText(_ s: String, bold: Bool, linked: Bool) {
            if s.isEmpty { return }
            if s.contains(where: { !$0.isWhitespace }) {
                hasContent = true
                if !bold { allBold = false }
                if !linked, s.contains(where: { $0.isLetter || $0.isNumber || $0 == "@" }) { onlyLinks = false }
            }
            sb += s; fold += s
        }

        func addLink(body: String, foldLine: String, bold: Bool, info: LinkInfo, href: String) {
            if body.contains(where: { !$0.isWhitespace }) {
                hasContent = true
                if !bold { allBold = false }
            }
            links.append(info)
            if !href.isEmpty { hrefs.append(href) }
            sb += body; fold += foldLine
        }

        func newline() { sb += "\n"; fold += "\n" }
    }

    private struct Draft {
        let block: Block
        let text: String
        let foldLines: [String]
        var onlyLinks = false
        var linkLines: [String] = []
        var isRow = false
        let footer: Bool
        let small: Bool
        var hrefs: [String] = []
    }

    private static let fontSize = Finder(#"(?i)font-size\s*:\s*([0-9]+(?:\.[0-9]+)?)\s*px\b"#)
    private static let boldStyle = Finder(#"(?i)font-weight\s*:\s*(?:bold|bolder|[6-9]00)\b"#)
    private static let attr = Finder(#"([a-zA-Z_:][-a-zA-Z0-9_:.]*)\s*(?:=\s*(?:"([^"]*)"|'([^']*)'|([^\s"'>]+)))?"#)
    private static let htmlSpace = Finder(#"[ \t\r\n\u00a0]+"#)
    private static let lineSpace = Finder(#"[ \t\u00a0]+"#)
    private static let number = Finder(#"(?<![\p{L}\p{N}-])(?=[\p{L}\p{N}-]*\d)[\p{L}\p{N}-]{5,}(?![\p{L}\p{N}])"#)
    private static let phone = Finder(#"\+?\(?\d[\d\s()./-]{4,}\d"#)

    private static let headings: Set = ["h1", "h2", "h3"]
    private static let subheadings: Set = ["h4", "h5", "h6"]
    private static let containers: Set = ["div", "section", "article", "header", "footer", "main", "nav", "aside", "center", "address", "figure", "dl", "blockquote", "body", "html", "form"]

    private static func attributes(_ raw: String) -> [String: String] {
        if raw.isBlank { return [:] }
        var out: [String: String] = [:]
        for m in attr.groups(raw) {
            let k = (m[1] ?? "").lowercased()
            let v = m[2] ?? m[3] ?? m[4] ?? ""
            if !k.isEmpty { out[k] = MailText.entities(v) }
        }
        return out
    }

    private static func styleSmall(_ style: String) -> Bool {
        fontSize.groups(style).contains { m in m[1].flatMap(Double.init).map { $0 < 13 } ?? false }
    }

    private static func buildTree(_ html: String, until: Date) -> Node {
        let tStart = Date()
        let root = Node(tag: "root")
        var stack: [Frame] = []
        var hiding = 0, nodes = 0, visible = 0, tokens = 0
        let cleaned = MailText.seenOnly(String(html.prefix(MailText.mostHtml)))
        MailText.tag.until(cleaned) { m in
            tokens += 1
            if visible > MailText.most || nodes > maxNodes || (tokens % 16 == 0 && Date() > until) { return false }
            if let raw = m[4] {
                if hiding > 0 { return true }
                let t = htmlSpace.replacing(MailText.entities(raw)) { _ in " " }
                if t.isEmpty { return true }
                visible += t.count
                (stack.last?.node ?? root).addText(t)
                return true
            }
            guard let name = m[2]?.lowercased() else { return true }
            let closing = m[1] == "/"
            let attrs = m[3] ?? ""
            if closing {
                if let i = stack.lastIndex(where: { $0.name == name }) {
                    while stack.count > i {
                        let e = stack.removeLast()
                        if e.hides { hiding -= 1 }
                    }
                }
                return true
            }
            if MailText.empty.contains(name) || attrs.trimmingCharacters(in: .whitespaces).hasSuffix("/") {
                if hiding == 0, name == "br" || name == "hr" {
                    (stack.last?.node ?? root).addText("\n")
                    visible += 1
                }
                return true
            }
            if stack.count >= MailText.deepest { return true }
            let a = attributes(attrs)
            let hides = MailText.dropped.contains(name) || MailText.hiddenStyle.hit(attrs) || MailText.hiddenMark.hit(attrs)
            let parent = stack.last?.node ?? root
            var node: Node?
            if hiding == 0 && !hides, stack.count >= deepestNode {
                let holds = stack.last { f in f.node.map { !wordless.contains($0.tag) } ?? false }?.node ?? root
                holds.addText(MailText.blocks.contains(name) ? "\n" : MailText.cells.contains(name) ? " " : "")
                node = holds
            } else if hiding == 0 && !hides {
                nodes += 1
                let style = a["style"] ?? ""
                let href = name == "a" ? (a["href"] ?? "").trimmingCharacters(in: .whitespacesAndNewlines) : ""
                let n = Node(tag: name, href: href, small: parent.small || styleSmall(style), footer: parent.footer || name == "footer", bold: parent.bold || name == "b" || name == "strong" || boldStyle.hit(style))
                parent.children.append(n)
                node = n
            }
            stack.append(Frame(name: name, node: node, hides: hides))
            if hides { hiding += 1 }
            return true
        }
        return root
    }

    private static func hostOf(_ url: String) -> String {
        let t = url.trimmingCharacters(in: .whitespacesAndNewlines)
        if t.isEmpty { return "" }
        let u: String
        if t.lowercased().hasPrefix("http://") || t.lowercased().hasPrefix("https://") {
            u = t
        } else if t.contains("."), !t.contains(where: \.isWhitespace), !t.contains("@") {
            u = "https://" + t
        } else {
            return ""
        }
        return URLComponents(string: u)?.host?.lowercased() ?? ""
    }

    private static func looksAddress(_ s: String) -> Bool {
        let l = s.lowercased()
        return l.hasPrefix("http://") || l.hasPrefix("https://") || l.hasPrefix("www.") ||
            (!s.contains(where: \.isWhitespace) && s.contains("/") && s.contains(".") && !s.contains("@"))
    }

    private static func longLink(_ display: String) -> Bool { display.count > 30 || looksAddress(display) }

    private static func normalizeSpace(_ s: String) -> String { htmlSpace.replacing(s) { _ in " " } }

    private static func renderInlineChildren(_ node: Node, _ out: InlineOut, skipTables: Bool = false, skipLists: Bool = false) {
        for c in node.children {
            if let t = c as? TextNode { out.addText(t.s, bold: node.bold, linked: false) }
            else if let n = c as? Node { renderInlineNode(n, out, skipTables: skipTables, skipLists: skipLists) }
        }
    }

    private static func renderInlineNode(_ node: Node, _ out: InlineOut, skipTables: Bool = false, skipLists: Bool = false) {
        if skipTables && node.tag == "table" { return }
        if skipLists && (node.tag == "ul" || node.tag == "ol") { return }
        if node.tag == "br" || node.tag == "hr" {
            out.newline(); return
        }
        if ["img", "input", "area", "base", "col", "embed", "source", "wbr", "meta", "link"].contains(node.tag) { return }
        if node.tag == "a" {
            let href = node.href.trimmingCharacters(in: .whitespacesAndNewlines)
            let sub = InlineOut()
            renderInlineChildren(node, sub, skipTables: skipTables, skipLists: skipLists)
            let inner = normalizeSpace(sub.sb)
            let display = inner.trimmingCharacters(in: .whitespaces)
            if display.isEmpty { return }
            let h = hostOf(href)
            let host = h.isEmpty ? hostOf(display) : h
            let long = longLink(display)
            let body = long && !host.isEmpty ? "\(host)/…" : display
            let foldLine: String
            if long { foldLine = !host.isEmpty ? body : display }
            else if !host.isEmpty { foldLine = "\(display) (\(host))" } else { foldLine = display }
            let lead = inner.hasPrefix(" ") ? " " : "", trail = inner.hasSuffix(" ") ? " " : ""
            let info = LinkInfo(display: display, host: host, long: long, foldLine: foldLine)
            out.addLink(body: lead + body + trail, foldLine: lead + foldLine + trail, bold: sub.hasContent && sub.allBold, info: info, href: href)
            return
        }
        if MailText.blocks.contains(node.tag) {
            out.newline()
            renderInlineChildren(node, out, skipTables: skipTables, skipLists: skipLists)
            out.newline()
            return
        }
        renderInlineChildren(node, out, skipTables: skipTables, skipLists: skipLists)
    }

    private static func paragraphs(_ raw: String) -> [String] {
        if raw.isBlank { return [] }
        let lines = raw.components(separatedBy: "\n").map { lineSpace.replacing($0) { _ in " " }.trimmingCharacters(in: .whitespaces) }
        var out: [String] = [], cur: [String] = []
        func flush() {
            if cur.isEmpty { return }
            let t = MailText.clean(cur.joined(separator: "\n"))
            if !t.isBlank { out.append(t) }
            cur = []
        }
        for line in lines {
            if line.isEmpty { flush() } else { cur.append(line) }
        }
        flush()
        return out
    }

    private static func emitTextBlock(_ inline: InlineOut, footer: Bool, small: Bool) -> [Draft] {
        let paras = paragraphs(inline.sb)
        if paras.isEmpty { return [] }
        let foldParas = paragraphs(inline.fold)
        if inline.onlyLinks && !inline.links.isEmpty {
            let body = paras.joined(separator: "\n")
            let lines = inline.links.map(\.foldLine)
            return [Draft(block: .para(body), text: body, foldLines: lines, onlyLinks: true, linkLines: lines, footer: footer, small: small, hrefs: inline.hrefs)]
        }
        var out: [Draft] = []
        let bold = inline.allBold && inline.hasContent
        for (i, p) in paras.enumerated() {
            let foldLines = i < foldParas.count ? foldParas[i].components(separatedBy: "\n") : p.components(separatedBy: "\n")
            let lines = p.components(separatedBy: "\n")
            let matches = lines.map { MailTidy.row.groups($0).first }
            if !bold, !lines.isEmpty, matches.allSatisfy({ $0 != nil }) {
                for (j, line) in lines.enumerated() {
                    let m = matches[j]!
                    let label = (m[1] ?? "").trimmingCharacters(in: .whitespaces)
                    let value = (m[2] ?? "").trimmingCharacters(in: .whitespaces)
                    let foldLine = foldLines.count == lines.count ? foldLines[j] : line
                    out.append(Draft(block: .row(label, value), text: line, foldLines: [foldLine], isRow: true, footer: footer, small: small, hrefs: inline.hrefs))
                }
            } else if bold && p.count <= 60 {
                out.append(Draft(block: .heading(p), text: p, foldLines: foldLines, footer: footer, small: small, hrefs: inline.hrefs))
            } else {
                out.append(Draft(block: .para(p), text: p, foldLines: foldLines, footer: footer, small: small, hrefs: inline.hrefs))
            }
        }
        return out
    }

    private static func emitBlockNode(_ node: Node) -> [Draft] {
        let inline = InlineOut()
        renderInlineChildren(node, inline)
        return emitTextBlock(inline, footer: node.footer, small: node.small)
    }

    private static func emitHeading(_ node: Node) -> [Draft] {
        let inline = InlineOut()
        renderInlineChildren(node, inline)
        let paras = paragraphs(inline.sb)
        if paras.isEmpty { return [] }
        let text = paras.joined(separator: "\n")
        let folded = paragraphs(inline.fold).joined(separator: "\n")
        let fold = folded.isEmpty ? text : folded
        return [Draft(block: .heading(text), text: text, foldLines: fold.components(separatedBy: "\n"), footer: node.footer, small: node.small, hrefs: inline.hrefs)]
    }

    private static func hasBlockChild(_ node: Node) -> Bool {
        node.children.contains { c in
            guard let n = c as? Node else { return false }
            return n.tag == "table" || n.tag == "ul" || n.tag == "ol" || n.tag == "p" || headings.contains(n.tag) || subheadings.contains(n.tag) || containers.contains(n.tag) || ["pre", "dt", "dd", "figcaption", "li", "tr"].contains(n.tag)
        }
    }

    private static func walkChildren(_ node: Node) -> [Draft] {
        let tw = Date()
        var out: [Draft] = [], run: [Any] = []
        func flush() {
            if run.isEmpty { return }
            let inline = InlineOut()
            for c in run {
                if let t = c as? TextNode { inline.addText(t.s, bold: node.bold, linked: false) }
                else if let n = c as? Node { renderInlineNode(n, inline) }
            }
            if inline.hasContent || !inline.links.isEmpty { out.append(contentsOf: emitTextBlock(inline, footer: node.footer, small: node.small)) }
            run = []
        }
        for c in node.children {
            if let t = c as? TextNode { run.append(t); continue }
            guard let n = c as? Node else { continue }
            if n.tag == "table" { flush(); out.append(contentsOf: handleTable(n)) }
            else if n.tag == "ul" || n.tag == "ol" { flush(); out.append(contentsOf: handleList(n)) }
            else if headings.contains(n.tag) { flush(); out.append(contentsOf: emitHeading(n)) }
            else if subheadings.contains(n.tag) || ["p", "pre", "dt", "dd", "figcaption", "li", "tr"].contains(n.tag) {
                flush(); out.append(contentsOf: emitBlockNode(n))
            } else if containers.contains(n.tag) {
                flush()
                out.append(contentsOf: hasBlockChild(n) ? walkChildren(n) : emitBlockNode(n))
            } else {
                run.append(n)
            }
        }
        flush()
        return out
    }

    private static func collectRows(_ node: Node, _ out: inout [RowCells], head: Bool = false) {
        for c in node.children {
            guard let n = c as? Node else { continue }
            if n.tag == "table" { continue }
            if n.tag == "tr" {
                let cells = n.children.compactMap { $0 as? Node }.filter { $0.tag == "td" || $0.tag == "th" }.map { cell in
                    let inline = InlineOut()
                    renderInlineChildren(cell, inline)
                    let body = paragraphs(inline.sb).joined(separator: " ")
                    let f = paragraphs(inline.fold).joined(separator: " ")
                    return Cell(text: body, fold: f.isEmpty ? body : f, th: cell.tag == "th", hrefs: inline.hrefs)
                }
                out.append(RowCells(cells: cells, head: head || cells.contains { $0.th }))
            } else if ["thead", "tbody", "tfoot", "colgroup"].contains(n.tag) {
                var rows: [RowCells] = []
                collectRows(n, &rows, head: head || n.tag == "thead")
                out.append(contentsOf: rows)
            }
        }
    }

    private static func containsTable(_ node: Node) -> Bool {
        for c in node.children {
            guard let n = c as? Node else { continue }
            if n.tag == "table" || containsTable(n) { return true }
        }
        return false
    }

    private static func directNestedTables(_ node: Node) -> [Node] {
        var out: [Node] = []
        func walk(_ n: Node) {
            for c in n.children {
                guard let c = c as? Node else { continue }
                if c.tag == "table" { out.append(c) } else { walk(c) }
            }
        }
        walk(node)
        return out
    }

    private static func layoutTable(_ node: Node) -> [Draft] {
        var out: [Draft] = []
        func visit(_ n: Node) {
            for c in n.children {
                guard let c = c as? Node else { continue }
                if c.tag == "td" || c.tag == "th" {
                    let inline = InlineOut()
                    renderInlineChildren(c, inline, skipTables: true)
                    let paras = paragraphs(inline.sb)
                    if !paras.isEmpty {
                        let body = paras.joined(separator: "\n")
                        let f = paragraphs(inline.fold).joined(separator: "\n")
                        let fold = f.isEmpty ? body : f
                        out.append(Draft(block: .para(body), text: body, foldLines: fold.components(separatedBy: "\n"), onlyLinks: inline.onlyLinks && !inline.links.isEmpty, linkLines: inline.links.map(\.foldLine), footer: c.footer, small: c.small, hrefs: inline.hrefs))
                    }
                    for inner in directNestedTables(c) { out.append(contentsOf: layoutTable(inner)) }
                } else { visit(c) }
            }
        }
        visit(node)
        return out
    }

    private static func handleTable(_ node: Node) -> [Draft] {
        var rows: [RowCells] = []
        collectRows(node, &rows)
        let nonEmpty = rows.filter { r in r.cells.contains { !$0.text.isEmpty } }
        if nonEmpty.isEmpty { return [] }
        let first = nonEmpty[0]
        let cols = rows.map(\.cells.count).max() ?? 0
        if containsTable(node) || cols > 4 { return layoutTable(node) }
        if first.head, nonEmpty.count >= 2, (1...4).contains(first.cells.count) {
            let headers = first.cells.map(\.text)
            let data = nonEmpty.dropFirst().map { r in (0..<headers.count).map { j in j < r.cells.count ? r.cells[j].text : "" } }
            let text = ([headers.joined(separator: " ")] + data.map { $0.joined(separator: " ") }).joined(separator: "\n")
            let foldLines = [first.cells.map(\.fold).joined(separator: " ")] + nonEmpty.dropFirst().map { r in
                (0..<headers.count).map { j in j < r.cells.count ? r.cells[j].fold : "" }.joined(separator: " ")
            }
            let hrefs = nonEmpty.flatMap { r in r.cells.flatMap(\.hrefs) }
            return [Draft(block: .table(headers: headers, rows: data), text: text, foldLines: foldLines, footer: node.footer, small: node.small, hrefs: hrefs)]
        }
        let filled = nonEmpty.map { r in (r, r.cells.filter { !$0.text.isEmpty }) }
        if filled.allSatisfy({ $1.count == 2 && $1[0].text.count <= 40 }) {
            return filled.map { (r, c) in
                let label = c[0].text, value = c[1].text
                let fold = "\(c[0].fold): \(c[1].fold)"
                return Draft(block: .row(label, value), text: "\(label): \(value)", foldLines: [fold], isRow: true, footer: node.footer, small: node.small, hrefs: r.cells.flatMap(\.hrefs))
            }
        }
        return layoutTable(node)
    }

    private static func listItems(_ node: Node) -> [Node] {
        var out: [Node] = []
        for c in node.children {
            guard let n = c as? Node else { continue }
            if n.tag == "li" { out.append(n) } else if n.tag != "ul" && n.tag != "ol" { out.append(contentsOf: listItems(n)) }
        }
        return out
    }

    private static func nestedLists(_ node: Node) -> [Node] {
        var out: [Node] = []
        for c in node.children {
            guard let n = c as? Node else { continue }
            if n.tag == "ul" || n.tag == "ol" { out.append(n) } else { out.append(contentsOf: nestedLists(n)) }
        }
        return out
    }

    private static func handleList(_ node: Node) -> [Draft] {
        var items: [String] = [], folds: [String] = [], hrefs: [String] = [], nested: [Node] = []
        for li in listItems(node) {
            let inline = InlineOut()
            renderInlineChildren(li, inline, skipLists: true)
            let body = paragraphs(inline.sb).joined(separator: " ")
            if !body.isEmpty {
                items.append(body)
                let f = paragraphs(inline.fold).joined(separator: " ")
                folds.append(f.isEmpty ? body : f)
                hrefs.append(contentsOf: inline.hrefs)
            }
            nested.append(contentsOf: nestedLists(li))
        }
        var out: [Draft] = []
        if !items.isEmpty {
            out.append(Draft(block: .list(items), text: items.joined(separator: "\n"), foldLines: folds, footer: node.footer, small: node.small, hrefs: hrefs))
        }
        for n in nested { out.append(contentsOf: handleList(n)) }
        return out
    }

    private static func unsubscribeLinks(_ header: String) -> [String] {
        if header.isBlank { return [] }
        var out = Finder("<([^>]+)>").groups(header).compactMap { $0[1]?.trimmingCharacters(in: .whitespaces) }.filter { !$0.isEmpty }
        if out.isEmpty {
            out = Finder(#"(?i)https?://[^\s,>]+"#).groups(header).compactMap { m in
                guard let s = m[0] else { return nil }
                return s.trimmingCharacters(in: CharacterSet(charactersIn: ".,;>"))
            }
        }
        return out
    }

    private static func hasPhone(_ s: String) -> Bool {
        phone.groups(s).contains { m in (m[0] ?? "").filter { $0.isNumber }.count >= 7 }
    }

    private static func holdsFact(_ text: String) -> Bool {
        !FolderDates.find(text).isEmpty || MailTidy.amount.hit(text) || number.hit(text) || hasPhone(text)
    }

    private static func neverFold(_ text: String) -> Bool { holdsFact(text) || MailTidy.deadline(text) }

    private static func isFact(_ d: Draft) -> Bool {
        if d.isRow { return true }
        if case .table = d.block { return true }
        return holdsFact(d.text)
    }

    private static func fold(_ drafts: [Draft], _ unsubscribe: String) -> Look {
        let urls = unsubscribeLinks(unsubscribe)
        var lastFact = -1
        for (i, d) in drafts.enumerated() where isFact(d) && !MailTidy.deadline(d.text) { lastFact = i }
        var blocks: [Block] = [], small: [String] = []
        var foldAfter = -1
        for (i, d) in drafts.enumerated() {
            let holds = !urls.isEmpty && (d.hrefs.contains { h in urls.contains { $0 == h.trimmingCharacters(in: .whitespaces) } } || urls.contains { d.text.contains($0) })
            if holds { foldAfter = i }
            let afterUnsub = foldAfter >= 0 && i > foldAfter
            let structural = d.footer || d.small || holds || afterUnsub || d.onlyLinks || MailTidy.copyright.hit(d.text)
            let words = i > lastFact && MailTidy.anyWord(d.text, MailTidy.smallPrintPatterns)
            if (structural || words) && !neverFold(d.text) {
                if d.onlyLinks && !d.linkLines.isEmpty { small.append(contentsOf: d.linkLines) } else { small.append(contentsOf: d.foldLines) }
            } else { blocks.append(d.block) }
        }
        return capped(blocks, small)
    }

    private static func takeUtf8(_ s: String, _ budget: Int) -> (String, Int) {
        if budget <= 0 { return ("", 0) }
        var bytes = 0, out = ""
        for ch in s {
            let n = ch.utf8.count
            if bytes + n > budget { break }
            out.append(ch); bytes += n
        }
        return (out, bytes)
    }

    private static func capped(_ blocks: [Block], _ smallPrint: [String]) -> Look {
        var left = lookBytes
        func take(_ s: String, _ cap: Int = Int.max) -> String {
            if left <= 0 || s.isEmpty { return "" }
            let (t, n) = takeUtf8(s, min(left, cap))
            left -= n
            return t
        }
        var out: [Block] = []
        for b in blocks {
            if out.count >= lookBlocks || left <= 0 { break }
            var nb: Block?
            switch b {
            case .heading(let s): let t = take(s); nb = t.isEmpty ? nil : .heading(t)
            case .para(let s): let t = take(s); nb = t.isEmpty ? nil : .para(t)
            case .row(let l, let v):
                let label = take(l, 240)
                let value = take(v)
                nb = label.isEmpty ? nil : .row(label, value)
            case .table(let headers, let rows):
                var hs: [String] = []
                for h in headers.prefix(4) {
                    if left <= 0 { break }
                    let t = take(h, 200)
                    if !t.isEmpty { hs.append(t) }
                }
                var outRows: [[String]] = []
                for r in rows {
                    if outRows.count >= 100 || left <= 0 { break }
                    var cells: [String] = []
                    for c in r.prefix(4) {
                        if left <= 0 { break }
                        let t = take(c, 200)
                        if !t.isEmpty { cells.append(t) }
                    }
                    if !cells.isEmpty { outRows.append(cells) }
                }
                nb = hs.isEmpty ? nil : .table(headers: hs, rows: outRows)
            case .list(let items):
                var outItems: [String] = []
                for item in items {
                    if outItems.count >= 100 || left <= 0 { break }
                    let t = take(item, 400)
                    if !t.isEmpty { outItems.append(t) }
                }
                nb = outItems.isEmpty ? nil : .list(outItems)
            }
            if let nb { out.append(nb) }
        }
        var lines: [String] = []
        for line in smallPrint {
            if lines.count >= lookLines || left <= 0 { break }
            let t = take(line)
            if !t.isEmpty { lines.append(t) }
        }
        return Look(blocks: out, smallPrint: lines)
    }

    static func of(_ html: String, unsubscribe: String = "", seconds: Double = MailText.seconds) -> Look {
        if html.isBlank { return Look() }
        let until = Date().addingTimeInterval(seconds)
        let root = buildTree(html, until: until)
        let drafts = walkChildren(root)
        let look = fold(drafts, unsubscribe)
        return look
    }

    static func encode(_ look: Look) -> String {
        JSON.obj(
            ("blocks", .array(look.blocks.map { b -> JSON in
                switch b {
                case .heading(let s): return .obj(("heading", .string(s)))
                case .para(let s): return .obj(("para", .string(s)))
                case .row(let l, let v): return .obj(("row", .array([.string(l), .string(v)])))
                case .table(let h, let rows):
                    return .obj(("table", .obj(("headers", .array(h.map(JSON.string))), ("rows", .array(rows.map { .array($0.map(JSON.string)) })))))
                case .list(let items): return .obj(("list", .array(items.map(JSON.string))))
                }
            })),
            ("smallPrint", .array(look.smallPrint.map(JSON.string)))
        ).encoded
    }

    static func decode(_ raw: String) -> Look {
        guard !raw.isBlank, let root = JSON.parse(raw) else { return Look() }
        let blocks = (root["blocks"]?.items ?? []).compactMap { b -> Block? in
            if let s = b["heading"]?.text { return .heading(s) }
            if let s = b["para"]?.text { return .para(s) }
            if let row = b["row"]?.items, row.count >= 2, let l = row[0].text, let v = row[1].text { return .row(l, v) }
            if let t = b["table"] {
                let headers = (t["headers"]?.items ?? []).compactMap(\.text)
                let rows = (t["rows"]?.items ?? []).map { $0.items?.compactMap(\.text) ?? [] }
                return .table(headers: headers, rows: rows)
            }
            if let items = b["list"]?.items { return .list(items.compactMap(\.text)) }
            return nil
        }
        let sp = (root["smallPrint"]?.items ?? []).compactMap(\.text)
        return Look(blocks: blocks, smallPrint: sp)
    }
}
