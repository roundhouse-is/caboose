import Foundation

/// What `ui_show` can put into a chat. The contract is docs/architecture/generative-ui.md.
nonisolated enum Card: Equatable, Sendable {
    /// Beside a receipt or code. `none` is hollow and reads REPORTED: the model said so and nothing confirmed it.
    enum Lamp: String, Sendable { case green = "Green", red = "Red", amber = "Amber", none = "None" }
    struct Head: Equatable, Sendable {
        var title = "", alt = ""
        /// Rows or points that did not fit, shown as `+N more`.
        var more = 0
    }
    struct Link: Equatable, Sendable { let label: String, url: String, shown: String, warn: Bool }
    struct Pick: Equatable, Sendable { let label: String, time: String, meta: String, value: String }
    struct Cell: Equatable, Sendable { let text: String, number: Bool }
    struct Series: Equatable, Sendable { let name: String, y: [Double?] }
    struct Action: Equatable, Sendable { let label: String, value: String }
    struct Fact: Equatable, Sendable { let key: String, value: String }

    struct Departures: Equatable, Sendable { var head: Head; let rows: [Pick], multi: Bool }
    struct Table: Equatable, Sendable { var head: Head; let cols: [String], rows: [[Cell]], caption: String }
    struct Code: Equatable, Sendable { var head: Head; let text: String, lang: String, exit: Int?, lamp: Lamp, tool: String }
    struct Chart: Equatable, Sendable {
        enum Kind: String, CaseIterable, Sendable { case bar, line, pie, point, range }
        var head: Head
        let kind: Kind, x: [String], series: [Series], unit: String
        /// A dashed reference line, such as the shop's stated 30-day lowest. Nil for none.
        var reference: Double? = nil
    }
    struct Note: Equatable, Sendable { var head: Head; let text: String, facts: [Fact], actions: [Action]; var link: Link? }
    struct Receipt: Equatable, Sendable { var head: Head; let detail: String, status: String, tool: String; var link: Link?; let lamp: Lamp }

    case departures(Departures), table(Table), code(Code), chart(Chart), note(Note), receipt(Receipt)

    var head: Head {
        get { switch self { case .departures(let c): c.head; case .table(let c): c.head; case .code(let c): c.head; case .chart(let c): c.head; case .note(let c): c.head; case .receipt(let c): c.head } }
        set {
            switch self {
            case .departures(var c): c.head = newValue; self = .departures(c)
            case .table(var c): c.head = newValue; self = .table(c)
            case .code(var c): c.head = newValue; self = .code(c)
            case .chart(var c): c.head = newValue; self = .chart(c)
            case .note(var c): c.head = newValue; self = .note(c)
            case .receipt(var c): c.head = newValue; self = .receipt(c)
            }
        }
    }
    var type: String { switch self { case .departures: "departures"; case .table: "table"; case .code: "code"; case .chart: "chart"; case .note: "card"; case .receipt: "receipt" } }
}

nonisolated extension String {
    var isBlank: Bool { allSatisfy(\.isWhitespace) }
    /// Cut to `most` with `...` at its end.
    func cut(_ most: Int) -> String { count <= most ? self : prefix(most - 3) + "..." }
}

/// The rules of `ui_show`: the model sends data, never layout, and what does not check out becomes plain text. Nothing here runs, fetches or
/// opens what the model wrote. `cards.json` holds what both apps make of the same calls.
nonisolated enum Cards {
    static let name = "ui_show"
    private static let version = 1, mostArguments = 6 * 1024, most = 3, mostStored = 12 * 1024
    static let types = ["departures", "table", "code", "chart", "card", "receipt"]

    /// The words and the schema of the Android app. They sit at the head of the prompt, so they never change between turns. A model with little
    /// room gets the first 80 or 120 characters only, so those say when to call it.
    static let description = "Show a chart, table or card; the only way to visualize, plot or compare numbers. Call it, do not write its JSON. Still answer in text. "
        + "chart: x has the names, y the numbers, kind range has two series, low and high. Other types: table (cols, rows), departures (rows to pick one from), card, code, receipt."
    static let schema: JSON = {
        func type(_ t: String, items: JSON? = nil, choices: [String]? = nil) -> JSON {
            .object([.init("type", .string(t))] + (items.map { [.init("items", $0)] } ?? []) + (choices.map { [.init("enum", .array($0.map(JSON.string)))] } ?? []))
        }
        let line = JSON.obj(("type", .string("object")), ("properties", .obj(("name", type("string")), ("y", type("array", items: type("number"))))))
        return .obj(("type", .string("object")), ("required", .array([.string("type")])), ("properties", .obj(
            ("type", type("string", choices: types)), ("title", type("string")), ("alt", type("string")), ("rows", type("array")), ("cols", type("array", items: type("string"))),
            ("text", type("string")), ("lang", type("string")), ("exit", type("integer")), ("x", type("array", items: type("string"))), ("series", type("array", items: line)),
            ("kind", type("string", choices: Card.Chart.Kind.allCases.map(\.rawValue))), ("unit", type("string")), ("facts", type("array")), ("actions", type("array")), ("detail", type("string")),
            ("status", type("string")), ("tool", type("string")), ("link", type("object")), ("multi", type("boolean")))))
    }()

    /// For a small window: the fields of a chart, a table and a card, the kinds its short text names. A call with more is still read.
    static let lean: JSON = {
        func type(_ t: String, items: JSON? = nil) -> JSON { .object([.init("type", .string(t))] + (items.map { [.init("items", $0)] } ?? [])) }
        let line = JSON.obj(("type", .string("object")), ("properties", .obj(("name", type("string")), ("y", type("array", items: type("number"))))))
        return .obj(("type", .string("object")), ("required", .array([.string("type")])), ("properties", .obj(
            ("type", type("string")), ("title", type("string")), ("x", type("array", items: type("string"))), ("series", type("array", items: line)),
            ("cols", type("array", items: type("string"))), ("rows", type("array")), ("text", type("string")))))
    }()

    enum Checked: Equatable {
        /// `issue` is a repair the model should hear about once, such as a dropped link. The card still shows.
        case shown(Card, issue: String? = nil)
        case invalid(path: String, reason: String, text: String)
        case unknown(text: String)
    }

    /// Which tool calls of this turn finished, so that a receipt can be believed. The call of `ui_show` itself never counts.
    struct Trust {
        private var done: Set<String> = [], failed: Set<String> = []
        init(_ steps: [Step] = []) {
            for s in steps where Cards.same(s.tool) != Cards.name { if s.state == .done { done.insert(Cards.same(s.tool)) } else if s.state == .failed { failed.insert(Cards.same(s.tool)) } }
        }
        func did(_ tool: String) -> Bool { !tool.isEmpty && done.contains(Cards.same(tool)) }
        func failed(_ tool: String) -> Bool { !tool.isEmpty && failed.contains(Cards.same(tool)) }
    }
    private static let others = Pattern("[^a-z0-9]+")
    private static func same(_ s: String) -> String { others.replacing(s.lowercased(), with: "_").trimmingCharacters(in: CharacterSet(charactersIn: "_")) }

    // MARK: Reading the arguments

    private static let fence = Pattern(#"^```[a-zA-Z]*\s*"#), fenceEnd = Pattern(#"\s*```$"#), twoCommas = Pattern(#",\s*(?=,)"#), lastComma = Pattern(#",\s*([}\]])"#)
    private static func repair(_ s: String) -> String {
        let t = fenceEnd.replacing(fence.replacing(s.trimmingCharacters(in: .whitespacesAndNewlines), with: ""), with: "").replacingOccurrences(of: "\u{201C}", with: "\"").replacingOccurrences(of: "\u{201D}", with: "\"")
        return lastComma.replacing(twoCommas.replacing(t, with: ""), with: "$1")
    }

    /// The first object in `s`, with the brackets that are missing at its end. Nil when a word or a number is cut off, since then data is missing.
    private static func whole(_ s: String) -> String? {
        let c = Array(s.unicodeScalars)
        guard let from = c.firstIndex(of: "{") else { return nil }
        func text(_ r: ArraySlice<Unicode.Scalar>) -> String { var v = String.UnicodeScalarView(); v.append(contentsOf: r); return String(v) }
        var open: [Unicode.Scalar] = [], quoted = false, i = from
        while i < c.count {
            if quoted { if c[i] == "\\" { i += 1 } else if c[i] == "\"" { quoted = false } } else {
                switch c[i] {
                case "\"": quoted = true
                case "{": open.append("}")
                case "[": open.append("]")
                case "}", "]":
                    guard open.popLast() == c[i] else { return nil }
                    if open.isEmpty { return text(c[from...i]) }
                default: break
                }
            }
            i += 1
        }
        let rest = text(c[from...]).trimmingCharacters(in: .whitespacesAndNewlines)
        return !quoted && (rest.hasSuffix("]") || rest.hasSuffix("}")) ? rest + text(open.reversed()[...]) : nil
    }

    /// An object, or a string that holds one, with a code fence, trailing commas and curly quotes forgiven.
    static func read(_ raw: String) -> (fields: [JSON.Field]?, reason: String) {
        if raw.utf8.count > mostArguments { return (nil, "too large") }
        var s = raw
        for _ in 0..<2 {
            var found = JSON.parse(s)
            if found == nil {
                let r = repair(s)
                found = JSON.parse(r) ?? whole(r).flatMap(JSON.parse) ?? JSON.parse(CardText.python(r)).flatMap { $0.fields == nil ? nil : $0 }
            }
            if let f = found?.fields { return (f, "") }
            guard let inner = found?.text else { break }
            s = inner
        }
        return (nil, "bad JSON")
    }

    // MARK: Checking

    private static let aliases = ["list": "departures", "options": "departures", "choices": "departures", "picker": "departures", "grid": "table", "graph": "chart", "plot": "chart",
        "output": "code", "result": "code", "summary": "card", "done": "receipt"]

    private static func clean(_ s: String, lines: Bool = false) -> String {
        var out = String.UnicodeScalarView()
        for u in s.unicodeScalars {
            switch u.value {
            // What is not seen and turns or joins the text around it.
            case 0x202A...0x202E, 0x2066...0x2069, 0x200B...0x200F, 0x2060, 0xFEFF, 0x0D: break
            case 0x0A, 0x09: out.append(lines ? u : " ")
            case _ where u.properties.generalCategory == .control: break
            default: out.append(u)
            }
        }
        let t = String(out)
        return lines ? t.trimmingCharacters(in: .whitespacesAndNewlines) : t.split(whereSeparator: \.isWhitespace).joined(separator: " ")
    }
    private static func text(_ e: JSON?, _ most: Int, lines: Bool = false) -> String? { e?.word.map { clean($0, lines: lines).cut(most) } }
    private static func full(_ e: JSON?, _ most: Int) -> String? { text(e, most).flatMap { $0.isEmpty ? nil : $0 } }
    private static func number(_ e: JSON?) -> Double? { (e?.text.flatMap(ChartNumbers.one) ?? e?.double).flatMap { $0.isFinite ? $0 : nil } }
    private static func joined(_ parts: String...) -> String { parts.filter { !$0.isEmpty }.joined(separator: "\n") }

    /// Only http and https. The address is what counts and not the label, so it is shown too, with a mark when a part of it is made to mislead.
    private static func link(_ e: JSON?) -> (Card.Link?, String?) {
        guard let e, e.fields != nil else { return (nil, nil) }
        guard let s = e["url"]?.word.map({ clean($0) }), s.count <= 300, var u = URLComponents(string: s), let scheme = u.scheme?.lowercased(), ["http", "https"].contains(scheme), let host = u.encodedHost?.lowercased(), !host.isEmpty else { return (nil, "link.url: scheme") }
        u.scheme = scheme; u.encodedHost = host
        if u.path.isEmpty { u.path = "/" }
        guard let url = u.string else { return (nil, "link.url: scheme") }
        var path = u.percentEncodedPath
        while path.hasSuffix("/") { path.removeLast() }
        return (Card.Link(label: full(e["label"], 40) ?? host, url: url, shown: (host + path).cut(80), warn: u.user?.isEmpty == false || u.password?.isEmpty == false || host.split(separator: ".").contains { $0.hasPrefix("xn--") }), nil)
    }

    private static let charts = ["chart", "graph", "plot"]
    private static let frames = ["arguments", "parameters", "args", "input", "props", "spec", "card"] + charts
    private static let framed: Set = ["x", "y", "series", "labels", "rows", "cols", "values", "data", "text", "facts"]
    /// `{"chart": {...}}` or `{"name": "ui_show", "arguments": {...}}`: the card with one more frame around it.
    private static func unframed(_ o: [JSON.Field]) -> ChartData.Fields {
        var out = ChartData.Fields(o)
        guard !o.contains(where: { framed.contains($0.key) }), let k = frames.first(where: { out[$0]?.fields != nil }), let inner = out[k]?.fields else { return out }
        out[k] = nil
        if charts.contains(k) { out["type"] = out["type"] ?? .string("chart") }
        inner.forEach { out[$0.key] = $0.value }
        return out
    }
    private static let chartWord = Pattern(#"[\s_-]*(chart|graph|plot|diagram)$"#)

    private typealias LampOf = (_ kind: String, _ status: String, _ exit: Int?, _ tool: String) -> Card.Lamp

    /// All that a row says, in the order it came, whatever its fields are called.
    private static func said(_ e: JSON) -> [String] {
        let parts = e.fields.map { $0.flatMap { said($0.value) } } ?? e.items.map { $0.flatMap(said) } ?? full(e, 60).map { [$0] } ?? []
        return parts.enumerated().filter { i, p in !parts[..<i].contains(p) }.map(\.element)
    }

    /// `lamp` decides the lamps, so that what was kept shows what the app had decided.
    private static func build(_ raw: [JSON.Field], _ lamp: LampOf) -> Checked {
        let o = unframed(raw)
        func first(_ keys: String...) -> JSON? { keys.lazy.compactMap { o[$0] }.first { $0 != .null } }
        func words(_ most: Int, lines: Bool = true) -> String { text(first("text", "body", "content", "message"), most, lines: lines) ?? "" }
        /// Models leave the type out where the other fields say it all.
        func guessed() -> String {
            if ChartData.kind(of: text(o["kind"], 16)) != nil || (o["x"]?.items != nil || o["labels"]?.items != nil) && ["y", "series", "values", "data", "datasets"].contains(where: { o[$0] != nil }) { return "chart" }
            if first("cols", "columns", "headers")?.items != nil, first("rows", "items", "data")?.items != nil { return "table" }
            return text(o["kind"], 16).map { $0.lowercased() }.flatMap { types.contains($0) ? $0 : nil } ?? ""
        }
        var type = full(o["type"], 40)?.lowercased() ?? guessed()
        let hint = ChartData.kind(of: type) ?? ChartData.kind(of: chartWord.replacing(type, with: ""))
        type = hint != nil ? "chart" : aliases[type] ?? type
        if !types.contains(type), guessed() == "chart" { type = "chart" }
        let alt = text(o["alt"], 400) ?? ""
        var head = Card.Head(title: text(o["title"], 60) ?? "", alt: alt.count <= 200 && !alt.contains { "[]*`<>".contains($0) } ? alt : "")

        switch type {
        case "departures":
            guard let all = first("rows", "items", "options", "choices")?.items else { return .invalid(path: "rows", reason: "need 2 or more", text: "") }
            let rows: [Card.Pick] = all.prefix(12).compactMap { e in
                if let label = full(e["label"], 60) {
                    let rest = JSON.object((e.fields ?? []).filter { !["label", "time", "value"].contains($0.key) })
                    let meta = text(["meta", "subtitle", "sub"].lazy.compactMap { e[$0] }.first { $0 != .null }, 60) ?? said(rest).joined(separator: ", ").cut(60)
                    return Card.Pick(label: label, time: text(e["time"], 12) ?? "", meta: meta, value: full(e["value"], 80) ?? label)
                }
                // Two rows may begin alike, so what is picked is all of it.
                let all = said(e)
                return all.first.map { Card.Pick(label: $0, time: "", meta: all.dropFirst().joined(separator: ", ").cut(60), value: all.joined(separator: ", ").cut(80)) }
            }
            head.more = max(0, all.count - 12)
            let card = Card.departures(.init(head: head, rows: rows, multi: o["multi"]?.word?.lowercased() == "true"))
            return rows.count < 2 ? .invalid(path: "rows", reason: "need 2 or more", text: rows.isEmpty ? "" : Cards.words(of: card)) : .shown(card)
        case "table":
            let cols = first("cols", "columns", "headers")?.items?.prefix(6).compactMap { full($0, 24) } ?? [], all = first("rows", "items", "values", "data")?.items ?? []
            guard !cols.isEmpty else { return .invalid(path: "cols", reason: "need 1 to 6", text: "") }
            let rows = all.prefix(min(30, 120 / cols.count)).compactMap { r in
                r.items.map { cells in
                    cols.indices.map { i -> Card.Cell in
                        guard i < cells.count else { return .init(text: "", number: false) }
                        if let d = cells[i].double { return .init(text: d.isFinite ? ChartNumbers.plain(d) : "", number: d.isFinite) }
                        return .init(text: text(cells[i], 60) ?? "", number: false)
                    }
                }
            }
            guard !rows.isEmpty else { return .invalid(path: "rows", reason: "need 1 or more", text: "") }
            head.more = max(0, all.count - rows.count)
            return .shown(.table(.init(head: head, cols: cols, rows: rows, caption: words(120, lines: false))))
        case "code":
            let body = words(8000), exit = number(o["exit"]).flatMap { Int(exactly: $0) }, tool = text(o["tool"], 48) ?? ""
            guard !body.isEmpty else { return .invalid(path: "text", reason: "required", text: "") }
            return .shown(.code(.init(head: head, text: body, lang: text(o["lang"], 16) ?? "", exit: exit, lamp: lamp("code", "", exit, tool), tool: tool)))
        case "chart":
            let asked = ChartData.kind(of: text(first("kind", "chart_type", "chartType"), 16)) ?? hint
            guard let r = ChartData.read(o.list, asked, clean: { clean($0).cut($1) }) else { return .invalid(path: "x and series", reason: "need 2 or more names in x and a number for each in y", text: "") }
            let found = clean(r.unit)
            head.more = r.more
            return .shown(.chart(.init(head: head, kind: ChartData.kind(asked, r), x: r.x, series: r.series, unit: full(o["unit"], ChartData.mostUnit) ?? (found.count <= ChartData.mostUnit ? found : ""))))
        case "card":
            guard !head.title.isEmpty else { return .invalid(path: "title", reason: "required", text: "") }
            // A fact in one string has its name before the colon. One without is a line of the text.
            let lines = o["facts"]?.items?.compactMap { f in f.word?.contains(": ") == false ? text(f, 120) : nil } ?? []
            let body = ([words(600)] + lines).filter { !$0.isEmpty }.joined(separator: "\n").cut(600)
            let facts: [Card.Fact] = o["facts"]?.items?.prefix(8).compactMap { f in
                if let s = f.word {
                    guard let colon = s.range(of: ": ") else { return nil }
                    let k = clean(String(s[..<colon.lowerBound])).cut(24)
                    return k.isEmpty ? nil : .init(key: k, value: clean(String(s[colon.upperBound...])).cut(60))
                }
                let pair = f.items.map { ($0.first, $0.dropFirst().first) } ?? (["key", "label"].lazy.compactMap { f[$0] }.first { $0 != .null }, f["value"])
                guard let k = full(pair.0, 24), let v = text(pair.1, 60) else { return nil }
                return .init(key: k, value: v)
            } ?? []
            let actions: [Card.Action] = o["actions"]?.items?.prefix(3).compactMap { a in full(a.fields == nil ? a : a["label"], 24).map { .init(label: $0, value: full(a["value"], 80) ?? $0) } } ?? []
            let (to, issue) = link(o["link"])
            return .shown(.note(.init(head: head, text: body, facts: facts, actions: actions, link: to)), issue: issue)
        case "receipt":
            guard !head.title.isEmpty else { return .invalid(path: "title", reason: "required", text: "") }
            let status = switch text(o["status"], 12)?.lowercased() { case "fail", "failed", "error": "fail"; case "pending", "running": "pending"; default: "ok" }
            let tool = text(o["tool"], 48) ?? "", (to, issue) = link(o["link"])
            let detail = text(o["detail"], 120) ?? (o["rows"]?.items ?? []).map { said($0).joined(separator: " ") }.joined(separator: ", ").cut(120)
            return .shown(.receipt(.init(head: head, detail: detail, status: status, tool: tool, link: to, lamp: lamp("receipt", status, nil, tool))), issue: issue)
        case "": return .invalid(path: "type", reason: "required", text: joined(head.title, words(600)))
        default: return .unknown(text: joined(head.title, words(600)))
        }
    }

    /// Reads what a model sent. The lamps come from `trust` and never from its words.
    static func check(_ o: [JSON.Field], _ trust: Trust) -> Checked {
        build(o) { kind, status, exit, tool in
            if kind == "receipt" { return status == "pending" ? .amber : status == "ok" && trust.did(tool) ? .green : status == "fail" && trust.failed(tool) ? .red : .none }
            return exit != nil && same(tool) == "code_run" && trust.did(tool) ? (exit == 0 ? .green : .red) : .none
        }
    }

    /// The chart in a block of code of a document, which goes through the checks of a card. Nil when it is none: then it is shown as written.
    static func chart(_ lang: String, _ code: String) -> Card.Chart? {
        guard lang.lowercased() == "chart" || (lang.lowercased() == "json" && code.contains("\"series\"")), let f = read(code).fields,
              case .shown(.chart(let c), issue: _) = check(f.filter { $0.key != "type" } + [.init("type", .string("chart"))], Trust([])) else { return nil }
        return c
    }

    // MARK: Keeping

    /// The card as it is kept. Reading it back goes through `load`, the same code.
    static func json(_ c: Card) -> JSON {
        func some(_ k: String, _ v: String) -> [JSON.Field] { v.isEmpty ? [] : [.init(k, .string(v))] }
        func link(_ l: Card.Link?) -> [JSON.Field] { l.map { [.init("link", .obj(("label", .string($0.label)), ("url", .string($0.url))))] } ?? [] }
        let more: [JSON.Field] = c.head.more > 0 ? [.init("more", .int(c.head.more))] : []
        let body: [JSON.Field] = switch c {
        case .departures(let d):
            [.init("rows", .array(d.rows.map { r in .object([.init("label", .string(r.label))] + some("time", r.time) + some("meta", r.meta) + [.init("value", .string(r.value))]) }))] + (d.multi ? [.init("multi", .bool(true))] : []) + more
        case .table(let t):
            [.init("cols", .array(t.cols.map(JSON.string))), .init("rows", .array(t.rows.map { .array($0.map { $0.number ? .number($0.text) : .string($0.text) }) }))] + some("text", t.caption) + more
        case .code(let k): [.init("text", .string(k.text))] + some("lang", k.lang) + (k.exit.map { [.init("exit", .int($0))] } ?? []) + some("tool", k.tool) + [.init("lamp", .string(k.lamp.rawValue))]
        case .chart(let h):
            [.init("kind", .string(h.kind.rawValue))] + more + [.init("x", .array(h.x.map(JSON.string)))] + some("unit", h.unit) + [.init("series", .array(h.series.map { s in .object(some("name", s.name) + [.init("y", .array(s.y.map { $0.map(JSON.of) ?? .null }))]) }))]
        case .note(let n):
            some("text", n.text) + (n.facts.isEmpty ? [] : [.init("facts", .array(n.facts.map { .array([.string($0.key), .string($0.value)]) }))])
                + (n.actions.isEmpty ? [] : [.init("actions", .array(n.actions.map { .obj(("label", .string($0.label)), ("value", .string($0.value))) }))]) + link(n.link)
        case .receipt(let r): some("detail", r.detail) + [.init("status", .string(r.status))] + some("tool", r.tool) + link(r.link) + [.init("lamp", .string(r.lamp.rawValue))]
        }
        return .object([.init("v", .int(version)), .init("type", .string(c.type))] + some("title", c.head.title) + some("alt", c.head.alt) + body)
    }

    enum Loaded: Equatable { case shown(Card), text(String) }
    /// Checks what was kept once more. A card that is broken, unknown or from a later version is text, never a gap or a crash.
    static func load(_ kept: String) -> Loaded {
        guard let f = JSON.parse(kept)?.fields else { return .text("") }
        let o = ChartData.Fields(f)
        if o["type"]?.text == "text" { return .text(o["text"]?.word ?? "") }
        guard o["v"]?.count == version else { return .text(joined(text(o["title"], 60) ?? "", text(o["text"] ?? o["body"], 600, lines: true) ?? "")) }
        let lamp = o["lamp"]?.text.flatMap(Card.Lamp.init) ?? .none
        switch build(f, { _, _, _, _ in lamp }) {
        case .shown(var c, _):
            if let n = o["more"]?.count, n > 0 { c.head.more = n }
            return .shown(c)
        case .invalid(_, _, let t), .unknown(let t): return .text(t)
        }
    }
    static func kept(_ text: String) -> String { JSON.obj(("v", .int(version)), ("type", .string("text")), ("text", .string(text))).encoded }

    // MARK: In words

    /// Made by the app from the checked card, never from what the model wrote.
    static func words(of c: Card) -> String {
        let title = c.head.title
        switch c {
        case .departures(let d): return "Options:\n" + d.rows.map { [$0.time, $0.label].filter { !$0.isEmpty }.joined(separator: " ") + ($0.meta.isEmpty ? "" : " (\($0.meta))") }.joined(separator: "\n")
        case .table(let t): return "```\n" + t.cols.joined(separator: " | ") + "\n" + t.rows.map { $0.map(\.text).joined(separator: " | ") }.joined(separator: "\n") + "\n```"
        case .code(let k): return "```\n\(k.text)\n```"
        case .chart(let h):
            return (title.isEmpty ? "Chart" : title) + ": " + (h.series[0].name.isEmpty ? "values" : h.series[0].name) + ", " + zip(h.x, h.series[0].y).prefix(12).map { $0 + " " + ($1.map(ChartNumbers.plain) ?? "-") }.joined(separator: ", ")
        case .note(let n): return ([title, n.text].filter { !$0.isEmpty } + n.facts.map { "\($0.key): \($0.value)" }).joined(separator: "\n")
        case .receipt(let r): return (r.status == "fail" ? "Failed: " : "Done: ") + title + "." + (r.detail.isEmpty ? "" : " \(r.detail)")
        }
    }

    /// One spoken line for each card. A plain `alt` of the model takes its place.
    static func summary(_ c: Card, picked: [Int] = []) -> String {
        if !c.head.alt.isEmpty { return c.head.alt }
        func title(_ other: String) -> String { c.head.title.isEmpty ? other : c.head.title }
        switch c {
        case .departures(let d):
            return title("Options") + ". \(d.rows.count) options." + (picked.first.map { " \($0 < d.rows.count ? d.rows[$0].label : "") picked." } ?? " " + d.rows[0].label + (d.rows[0].time.isEmpty ? "" : ", " + d.rows[0].time) + ".")
        case .table(let t): return title("Table") + ". Table, \(t.rows.count) rows, \(t.cols.count) columns: \(t.cols.joined(separator: ", "))."
        case .code(let k): return title("Code") + ". \(k.text.components(separatedBy: "\n").count) lines." + (k.exit.map { " Exit \($0)." } ?? "")
        case .chart(let h):
            let said = switch h.kind { case .bar: "bar chart"; case .line: "line chart"; case .pie: "chart of shares"; case .point: "point chart"; case .range: "chart of ranges" }
            let points = h.series.flatMap { s in zip(h.x, s.y).compactMap { x, y in y.map { (x, $0) } } }
            // The first of equals, as `max(by:)` gives the last.
            let high = points.reduce(points.first) { $1.1 > $0!.1 ? $1 : $0 }, low = points.min { $0.1 < $1.1 }
            return title("Chart") + ". \(said), \(h.series.count) series, \(h.x.count * h.series.count) points." + (high.flatMap { h in low.map { " Highest \(h.0) \(ChartNumbers.plain(h.1)), lowest \($0.0) \(ChartNumbers.plain($0.1))." } } ?? "")
        case .note(let n):
            return c.head.title + "." + (n.text.isEmpty ? "" : " \(n.text)") + (n.facts.isEmpty ? "" : " " + n.facts.map { "\($0.key) \($0.value)" }.joined(separator: ". ") + ".") + (n.actions.isEmpty ? "" : " \(n.actions.count) actions.")
        case .receipt(let r):
            let word = switch r.lamp { case .green: "Done"; case .red: "Failed"; case .amber: "Pending"; case .none: "Reported" }
            return "\(word): \(c.head.title)." + (r.detail.isEmpty ? "" : " \(r.detail)")
        }
    }

    /// The message that a pick sends, made here from the card. Nil when nothing was picked that can be.
    static func picked(_ c: Card, _ picks: [Int]) -> String? {
        switch c {
        case .departures(let d):
            let all = Set(picks).sorted().filter(d.rows.indices.contains).map { d.rows[$0].value }
            return all.isEmpty || (all.count > 1 && !d.multi) ? nil : "Picked: \(all.joined(separator: "; "))".cut(300)
        case .note(let n): return picks.count == 1 && n.actions.indices.contains(picks[0]) ? "Chose: \(n.actions[picks[0]].value)".cut(300) : nil
        default: return nil
        }
    }

    // MARK: One answer

    /// What came out of one call: what the model hears, and the card to keep, or words that are shown instead.
    struct Out: Equatable {
        let result: String
        var kept: String?, text: String?
    }
    /// The shortest chart there is, for a model whose own one could not be read.
    static let example = #"{"type":"chart","x":["Jan","Feb"],"series":[{"name":"Weight","y":[82.4,81.9]}],"unit":"kg"}"#
    private static let chartLike = Pattern(#"\b(chart|series|labels|datasets)\b"#)

    /// Counts the calls of one answer: three cards at most, one more try for a bad one, then words.
    struct Turn {
        private var calls = 0, warned = false, drawn: [Card.Chart] = []
        /// The addresses that real sources gave in this chat. A card shows no button for another one.
        var found = FoundLinks.Known([])
        private(set) var failures = 0
        /// A chart was sent that could not be drawn.
        private(set) var failedChart = false
        /// The last table that was shown, whose numbers a chart could have.
        private(set) var table: Card.Table?
        /// A chart was drawn.
        var charts: Bool { !drawn.isEmpty }

        private mutating func fail(_ path: String, _ reason: String, _ text: String) -> Out {
            failures += 1
            let why = path.isEmpty ? reason : "\(path): \(reason)"
            if failures == 1, failedChart { return Out(result: "error: \(why). Send ui_show again, like \(Cards.example)") }
            if failures == 1 { return Out(result: String("error: \(why). Send ui_show again or answer in text.".prefix(160))) }
            return Out(result: "error: not shown. Answer in text.", text: text.isEmpty ? nil : text)
        }

        private func sourced(_ c: Checked) -> Checked {
            guard case .shown(let card, _) = c else { return c }
            let issue = "link.url: no search, page or message of this chat gave this address"
            switch card {
            case .note(var n): guard let l = n.link, found.pick(l.url) == nil else { return c }; n.link = nil; return .shown(.note(n), issue: issue)
            case .receipt(var r): guard let l = r.link, found.pick(l.url) == nil else { return c }; r.link = nil; return .shown(.receipt(r), issue: issue)
            default: return c
            }
        }

        mutating func handle(_ raw: String, _ trust: Trust) -> Out {
            let (fields, reason) = Cards.read(raw), checked = fields.map { sourced(Cards.check($0, trust)) }
            // The app may have drawn it already, from the words of the answer.
            if case .shown(.chart(let c), _) = checked, drawn.contains(where: { $0.x == c.x && $0.series == c.series }) { return Out(result: "shown") }
            calls += 1
            if calls > Cards.most { return Out(result: "error: limit \(Cards.most) cards per reply.") }
            switch checked {
            case nil:
                if Cards.chartLike.matches(raw) { failedChart = true }
                return fail("", reason, "")
            case .invalid(let path, let reason, let text):
                if path == "x and series" { failedChart = true }
                return fail(path, reason, text)
            // The model must not say that there is a card.
            case .unknown(let text): return Out(result: "not shown as a card, only its title and text.", text: text.isEmpty ? nil : text)
            case .shown(let card, let issue):
                let kept = Cards.json(card).encoded
                if kept.utf8.count > Cards.mostStored { return fail("", "too large", Cards.words(of: card)) }
                if case .table(let t) = card { table = t }
                if case .chart(let c) = card { drawn.append(c) }
                guard let issue, !warned else { return Out(result: "shown", kept: kept) }
                warned = true
                return Out(result: "error: \(issue). Card shown without the link.", kept: kept)
            }
        }
    }
}
