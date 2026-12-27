import Foundation

/// Where the article of a page stands. It works on the markup that `Web` has cleaned: simple tags, nothing hidden, and an `<input>` for
/// each field that a person fills in. The Android app finds the same part (`agent/MainPart.kt`, cases in `read-articles.json`).
nonisolated enum MainPart {
    /// `region`: the markup that the part stands in, for its links. `text`: the same without forms and menus.
    struct Part { let region: String, text: String }

    /// Running text of a short article. With less of it nothing is taken for the article, so that a price list or a contact page stays whole.
    private static let shortArticle = 400
    /// An article or main element with fewer characters is a shell.
    private static let shell = 200
    /// A form has few words for each of its fields.
    private static let formWords = 200, fieldWords = 100
    /// Deeper elements stand beside each other, as in a browser.
    private static let depth = 512
    /// A table with so many cells tells something: a part without it is not the whole.
    private static let tableCells = 6

    private static let menu: Set<String> = ["nav", "header", "footer", "aside", "form"]
    private static let inline: Set<String> = ["a", "code"]
    /// What can hold an article.
    private static let holds: Set<String> = ["div", "section", "article", "main", "table", "tr", "td", "form", "header"]
    private static let cell: Set<String> = ["td", "th", "table"]
    private static let table: Set<String> = ["table", "tr", "td", "th"]

    private struct Node {
        let name: String, parent: Int, start: Int, from: Int
        var to: Int, end: Int
        /// The node after the last one inside this one.
        var next = 0
        var words = 0, running = 0, fields = 0, personal = 0, cells = 0, choices = false, title = false, gone = false
        init(_ name: String, _ parent: Int, _ start: Int, _ from: Int) { self.name = name; self.parent = parent; self.start = start; self.from = from; to = from; end = from }
    }

    private struct Tree {
        let html: [UInt16]
        var nodes = [Node("", -1, 0, 0)]
        private var open = [0], chars = 0, linked = 0, links = 0, lists = 0

        private mutating func flush() {
            let at = open.last { !inline.contains(nodes[$0].name) } ?? 0
            nodes[at].words += chars - linked
            if chars >= RunningText.least && linked * 2 <= chars { nodes[at].running += chars }
            chars = 0; linked = 0
        }
        private mutating func close(_ at: Int, _ to: Int, _ end: Int) {
            while open.count > at {
                let n = open.removeLast()
                if nodes[n].name == "a" { links -= 1 }
                if nodes[n].choices { lists -= 1 }
                nodes[n].to = to; nodes[n].end = open.count == at ? end : to; nodes[n].next = nodes.count
            }
        }
        /// The place in `open` of the nearest of `names`, not looking past one of `until`.
        private func nearest(_ names: Set<String>, _ until: Set<String>) -> Int? {
            for i in open.indices.dropFirst().reversed() {
                let n = nodes[open[i]].name
                if names.contains(n) { return i }
                if until.contains(n) { return nil }
            }
            return nil
        }
        /// Elements whose end tag may be left out end where the next one begins.
        private func ends(_ name: String) -> Int? {
            switch name {
            case "li": nearest(["li"], cell.union(["ul", "ol"]))
            case "dt", "dd": nearest(["dt", "dd"], cell.union(["dl"]))
            case "td", "th": nearest(["td", "th"], ["tr", "table"])
            case "tr": nearest(["tr"], ["table"])
            case "a", "code": nil
            default: open.count > 1 && nodes[open[open.count - 1]].name == "p" ? open.count - 1 : nil
            }
        }

        init(_ source: String) {
            html = Array(source.utf16)
            let n = html.count
            var i = 0
            while i < n {
                var lt = i
                while lt < n && html[lt] != 60 { lt += 1 }
                count(i, lt)
                if lt == n { break }
                let closing = lt + 1 < n && html[lt + 1] == 47
                let at = closing ? lt + 2 : lt + 1
                guard at < n, html[at] >= 97, html[at] <= 122 else { i = lt + 1; continue }
                var gt = at
                while gt < n && html[gt] != 62 { gt += 1 }
                if gt == n { i = lt + 1; continue }
                var e = at
                while e < gt, (html[e] >= 97 && html[e] <= 122) || (html[e] >= 48 && html[e] <= 57) { e += 1 }
                tag(String(decoding: html[at..<e], as: UTF16.self), closing, lt, gt + 1, bare: e == gt)
                i = gt + 1
            }
            flush()
            close(0, n, n)
            for k in nodes.indices.dropFirst().reversed() { add(nodes[k].parent, k, 1) }
        }

        private static func space(_ c: UInt16) -> Bool { c == 32 || (c >= 9 && c <= 13) || c == 0xa0 }
        private mutating func count(_ from: Int, _ to: Int) {
            // Choices are no words of the page: a form full of them stays a form.
            if lists > 0 { return }
            var i = from, n = 0
            while i < to {
                let c = html[i]
                if c == 38 { var k = i + 1; while k < min(i + 10, to) { if html[k] == 59 { i = k; break }; k += 1 } }
                if !Self.space(c) { n += RunningText.weight(c) } else if i > from && !Self.space(html[i - 1]) { n += 1 }
                i += 1
            }
            chars += n
            if links > 0 { linked += n }
        }

        private mutating func tag(_ name: String, _ closing: Bool, _ start: Int, _ end: Int, bare: Bool) {
            if name == "img" { return }
            if name == "input" {
                let at = open[open.count - 1]
                nodes[at].fields += 1
                // Only a field for an address or a password keeps its type.
                if !bare { nodes[at].personal += 1 }
                return
            }
            let flows = inline.contains(name)
            if !flows { flush() }
            if name == "br" || name == "hr" { return }
            if closing {
                let at = flows ? (open.count > 1 && nodes[open[open.count - 1]].name == name ? open.count - 1 : nil) : nearest([name], table.contains(name) ? [] : cell)
                if let at { close(at, start, end) }
                return
            }
            if let at = ends(name) { close(at, start, start) }
            if open.count > depth { close(open.count - 1, start, start) }
            nodes.append(Node(name, open[open.count - 1], start, end))
            open.append(nodes.count - 1)
            switch name {
            case "a": links += 1
            case "h1": nodes[nodes.count - 1].title = true
            case "td", "th": nodes[nodes.count - 1].cells = 1
            // The choices of a list, as the reader writes them.
            case "ul": if start >= 7, html[(start - 7)..<start].elementsEqual("<input>".utf16) { nodes[nodes.count - 1].choices = true; lists += 1 }
            default: break
            }
        }

        private mutating func add(_ to: Int, _ n: Int, _ sign: Int) {
            nodes[to].words += sign * nodes[n].words; nodes[to].running += sign * nodes[n].running
            nodes[to].fields += sign * nodes[n].fields; nodes[to].personal += sign * nodes[n].personal
            nodes[to].cells += sign * nodes[n].cells
            if sign > 0 && nodes[n].title { nodes[to].title = true }
            if sign > 0 && nodes[n].choices { nodes[to].choices = true }
        }
        mutating func leaveOut(_ i: Int) {
            nodes[i].gone = true
            var p = nodes[i].parent
            while p >= 0 { add(p, i, -1); p = nodes[p].parent }
        }
        /// The nodes right inside `i` that are still there.
        func inside(_ i: Int) -> [Int] {
            var out: [Int] = [], j = i + 1
            while j < nodes[i].next { if !nodes[j].gone { out.append(j) }; j = nodes[j].next }
            return out
        }
        func hidden(_ i: Int) -> Bool { var p = i; while p >= 0 { if nodes[p].gone { return true }; p = nodes[p].parent }; return false }
        func region(_ i: Int) -> String { String(decoding: html[nodes[i].from..<nodes[i].to], as: UTF16.self) }
        func text(_ i: Int) -> String {
            var out: [UInt16] = [], pos = nodes[i].from, j = i + 1
            while j < nodes[i].next {
                let n = nodes[j]
                if n.gone { out += html[pos..<n.start]; pos = n.end; j = n.next } else { j += 1 }
            }
            out += html[pos..<max(pos, nodes[i].to)]
            return String(decoding: out, as: UTF16.self)
        }
    }

    /// The main part of `body`. `read` makes the plain text of markup. `facts`: a page read for its hours or prices, of which only menus and
    /// forms are left out.
    static func of(_ body: String, facts: Bool = false, _ read: (String) -> String) -> Part {
        var t = Tree(body)
        let whole = t.nodes[0].running
        var i = 1
        while i < t.nodes.count {
            let n = t.nodes[i]
            // Some sites put the whole page into one form or header.
            let holdsPage = (n.name == "form" || n.name == "header") && n.running >= shortArticle && n.running * 2 >= whole
            // The choices of a product, and a booking or a questionnaire: there the form is what the page is about.
            let isPage = n.name == "form" && (n.choices && n.personal == 0 || n.words * 2 >= t.nodes[0].words && t.nodes[0].running - n.running < shortArticle)
            if menu.contains(n.name) && !holdsPage && !isPage { t.leaveOut(i); i = n.next } else { i += 1 }
        }
        i = 1
        while !facts, i < t.nodes.count {
            if t.nodes[i].gone { i = t.nodes[i].next } else if isForm(t, i) { t.leaveOut(i); i = t.nodes[i].next } else { i += 1 }
        }
        var article = t.nodes.indices.first { t.nodes[$0].name == "article" && !t.hidden($0) }
        if let a = article {
            // One of a list of stories or answers is not the page.
            let others = t.inside(t.nodes[a].parent).filter { $0 != a && t.nodes[$0].name == "article" }.reduce(0) { $0 + t.nodes[$1].running }
            if others > t.nodes[a].running { article = nil }
        }
        let main = t.nodes.indices.first { t.nodes[$0].name == "main" && !t.hidden($0) }
        for n in [article, main].compactMap(\.self) {
            let text = t.text(n)
            if read(text).count >= shell { return Part(region: t.region(n), text: text) }
        }
        let best = facts ? 0 : byRunningText(t), text = t.text(best)
        return Part(region: t.region(best), text: !read(text).isEmpty || read(body).isEmpty ? text : body)
    }

    /// A form that no `<form>` marks: fields in several of its parts, one of them for an address or a password, few words, and an article elsewhere.
    private static func isForm(_ t: Tree, _ i: Int) -> Bool {
        let n = t.nodes[i]
        return n.personal > 0 && n.fields > 1 && !n.title && n.words <= formWords + fieldWords * n.fields &&
            t.nodes[0].running - n.running >= shortArticle && t.inside(i).count { t.nodes[$0].fields > 0 } != 1
    }

    /// The smallest part that holds the title, most of the running text and a third of all words, or half of them when no title marks it, and
    /// the tables.
    private static func byRunningText(_ t: Tree) -> Int {
        let whole = t.nodes[0]
        if whole.running < shortArticle { return 0 }
        let titled = t.inside(0).contains { t.nodes[$0].title }
        var at = 0
        while let next = t.inside(at).first(where: { i in
            let n = t.nodes[i]
            return holds.contains(n.name) && n.running * 10 >= whole.running * 7 && n.words * (titled ? 3 : 2) >= whole.words && whole.cells - n.cells < tableCells && (n.title || !titled)
        }) { at = next }
        return at
    }
}

/// Sentences, as against menus, choices, fields and tables.
nonisolated enum RunningText {
    /// A paragraph has at least so many characters.
    static let least = 80
    /// Characters of a line, on average. A menu or a list of choices has shorter ones.
    private static let line = 40
    private static let apart = ["- ", "|", "#", "![", "```"]

    /// A character of Chinese, Japanese or Korean says as much as three others.
    static func weight(_ c: UInt16) -> Int { (0x3040...0x30ff).contains(c) || (0x3400...0x9fff).contains(c) || (0xac00...0xd7af).contains(c) ? 3 : 1 }

    /// The characters of `text` that stand in paragraphs.
    static func of(_ text: String) -> Int { text.components(separatedBy: "\n\n").reduce(0) { $0 + paragraph($1) } }

    private static func paragraph(_ p: String) -> Int {
        var sum = 0, chars = 0, lines = 0
        func flush() { if chars >= least && chars / lines >= line { sum += chars }; chars = 0; lines = 0 }
        for l in p.components(separatedBy: "\n") {
            if apart.contains(where: l.hasPrefix) { flush() }
            if l.hasPrefix("|") || l.hasPrefix("#") || l.hasPrefix("![") { continue }
            chars += l.utf16.reduce(0) { $0 + weight($1) }; lines += 1
        }
        flush()
        return sum
    }

    /// The first `most` characters of `text` from where its running text stands, so that a menu or a form before the article is not taken for it.
    static func best(_ text: String, _ most: Int) -> String {
        if text.utf16.count <= most { return text }
        let parts = text.components(separatedBy: "\n\n"), run = parts.map(paragraph)
        var at = [0]
        for p in parts { at.append(at[at.count - 1] + p.utf16.count + 2) }
        var held: [Int] = [], to = 0, sum = 0
        for i in parts.indices {
            while to < parts.count && at[to] < at[i] + most { sum += run[to]; to += 1 }
            held.append(min(sum, most)); sum -= run[i]
        }
        let top = held.max() ?? 0
        let from = top == 0 ? 0 : held.firstIndex { $0 * 10 >= top * 8 } ?? 0
        return String(parts[from...].joined(separator: "\n\n").prefix(most))
    }
}
