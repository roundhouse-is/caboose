import Foundation

nonisolated enum DocKind: String, Codable, Sendable {
    case markdown, csv, text, web = "html"
    /// Nil for a kind that does not exist. Nothing at all is Markdown.
    static func of(_ s: String?) -> DocKind? {
        switch s?.trimmingCharacters(in: .whitespacesAndNewlines).lowercased() {
        case nil, "", "md", "markdown", "document", "report": .markdown
        case "csv", "table", "spreadsheet": .csv
        case "text", "txt", "plain", "code": .text
        case "html", "htm", "web", "page", "webpage", "web page": .web
        default: nil
        }
    }
    /// The words of a text that a person reads: a web page has tags too.
    func words(_ text: String) -> String { self == .web ? DocWeb.words(text) : text }
}

/// One change to a text: the words it replaces, the heading or number of a part, or an addition at the end.
nonisolated enum Change: Equatable {
    case find(String, put: String), part(String, put: String), end(put: String)
    var put: String { switch self { case .find(_, let p), .part(_, let p), .end(let p): p } }
}

/// What a call of `document_write` says. The rules and their tests are those of the Android app, see docs/architecture/written-documents.md.
nonisolated struct DocCall {
    var name = "", about = "", kind: DocKind? = .markdown, text: String?, changes: [Change] = []
    /// False when it ends in the middle.
    var closed = true

    /// Why it cannot be done, in words for the model. Nil when it can be tried.
    var fault: String? {
        if kind == nil { return "kind is markdown, csv, text or html" }
        if text == nil, changes.isEmpty { return "text is needed for a new document, text or change for one that exists" }
        return (text?.count ?? 0) > DocWrite.most ? "text: at most \(DocWrite.most) characters" : nil
    }

    /// The call as JSON that any server takes back. One that was cut off is refused as a part of the history.
    var json: JSON {
        var f: [JSON.Field] = [.init("name", .string(name))]
        if !about.isEmpty { f.append(.init("about", .string(about))) }
        if let kind, kind != .markdown { f.append(.init("kind", .string(kind.rawValue))) }
        if let text { f.append(.init("text", .string(text))) }
        if !changes.isEmpty {
            f.append(.init("change", .array(changes.map { c in
                let at: [JSON.Field] = switch c { case .find(let w, _): [.init("find", .string(w))]; case .part(let p, _): [.init("part", .string(p))]; case .end: [] }
                return .object(at + [.init("put", .string(c.put))])
            })))
        }
        return .object(f)
    }

    // MARK: Reading

    private static let nameChars = 80, aboutChars = 160

    /// Reads `raw`, whole or as far as it has come. Nil when it holds no object.
    static func read(_ raw: String) -> DocCall? {
        guard let (o, closed) = LooseJSON.read(raw) else { return nil }
        func first(_ keys: String...) -> JSON? { keys.lazy.compactMap { o[$0] }.first { $0 != .null } }
        let text = words(first("text", "content", "body", "markdown", "html")).map(tidy).flatMap { $0.isBlank ? nil : $0 }
        let given = first("change", "changes", "edits"), changes = (given?.items ?? [given].compactMap(\.self)).compactMap(change)
        let name = line(words(first("name", "title")), nameChars), page = text.map(DocWeb.looksLike) == true, kind = DocKind.of(first("kind", "type", "format")?.word)
        return DocCall(name: name.isEmpty ? text.map { page ? line(DocWeb.title($0), nameChars) : heading($0) } ?? "" : name, about: line(words(first("about", "summary", "description")), aboutChars),
                       kind: page && kind == .markdown ? .web : kind, text: text, changes: text == nil ? changes : [], closed: closed)
    }
    private static func change(_ o: JSON) -> Change? {
        func s(_ keys: String...) -> String? { keys.lazy.compactMap { words(o[$0]) }.first }
        guard o.fields != nil, let put = s("put", "new", "new_text", "replace", "text").map(tidy) else { return nil }
        if let f = s("find", "old", "old_text"), !f.isBlank { return .find(tidy(f), put: put) }
        if let p = s("part", "section", "heading"), !p.isBlank { return .part(p.trimmingCharacters(in: .whitespacesAndNewlines), put: put) }
        return put.isBlank ? nil : .end(put: put)
    }
    /// A list of lines is a text too.
    private static func words(_ e: JSON?) -> String? {
        switch e {
        case nil, .null: nil
        case .array(let l): l.map { $0.word ?? $0.encoded }.joined(separator: "\n")
        case .some(let v): v.word ?? v.encoded
        }
    }

    /// Its first heading and its first words, for an answer that becomes a document.
    static func title(of text: String) -> String? { let t = heading(text); return t.isEmpty ? nil : t }
    static func about(of text: String) -> String { line(text.components(separatedBy: "\n").first { l in l.contains(where: \.isLetter) && !l.hasPrefix("#") && !l.hasPrefix("|") }, 90) }

    private static func heading(_ t: String) -> String { t.split(separator: "\n").first { $0.hasPrefix("#") }.map { line(String($0.drop { $0 == "#" }), nameChars) } ?? "" }
    private static let marks = Pattern("[*`#]+"), gaps = Pattern(#"\s+"#)
    /// One line for a card. Marks of Markdown are not shown there.
    private static func line(_ s: String?, _ most: Int) -> String {
        let t = gaps.replacing(marks.replacing(clean(s ?? ""), with: ""), with: " ").trimmingCharacters(in: .whitespaces)
        guard t.count > most else { return t }
        let cut = t.prefix(most - 1)
        return (cut.lastIndex(of: " ").map { cut[..<$0] } ?? cut).trimmingCharacters(in: CharacterSet(charactersIn: " ,")) + "…"
    }

    private static let fence = Pattern(#"^```(?:markdown|md|csv|text|txt|html)?[ \t]*\n([\s\S]*?)\n?```$"#)
    /// Takes off a fence around all of it, and puts back line breaks that were escaped twice.
    private static func tidy(_ s: String) -> String {
        var t = clean(s)
        if !t.contains("\n"), t.components(separatedBy: "\\n").count > 2 { t = t.replacingOccurrences(of: "\\n", with: "\n").replacingOccurrences(of: "\\t", with: "\t").replacingOccurrences(of: "\\\"", with: "\"") }
        return fence.first(t.trimmingCharacters(in: .whitespacesAndNewlines))?.groups[1] ?? t
    }
    /// Signs that hide text or turn its direction go. Those that join letters in some scripts and in emoji stay.
    private static func clean(_ s: String) -> String {
        func stays(_ u: Unicode.Scalar) -> Bool {
            switch u.value { case 0x0A, 0x09: true; case 0...0x1F, 0x7F...0x9F, 0x202A...0x202E, 0x2066...0x2069, 0x200B, 0xFEFF: false; default: true }
        }
        return s.unicodeScalars.allSatisfy(stays) ? s : String(String.UnicodeScalarView(s.unicodeScalars.filter(stays)))
    }
}

/// Reads the arguments of a call that may not be whole or not quite right: cut off at the end, or with quotes inside a text that should
/// have been escaped. What is right is read by the usual reader.
nonisolated struct LooseJSON {
    private let s: NSString
    private var i = 0, cut = false

    /// The object in `raw`, and whether it was whole.
    static func read(_ raw: String) -> (JSON, Bool)? {
        var s = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        for _ in 0..<2 {
            switch JSON.parse(s) {
            case .some(.object(let f)): return (.object(f), true)
            case .some(.string(let t)): s = t.trimmingCharacters(in: .whitespacesAndNewlines)
            case .some: return nil
            case nil: break
            }
        }
        s = fence.replacing(s, with: "")
        guard s.hasPrefix("{") else { return nil }
        var r = LooseJSON(s: s as NSString)
        guard let o = r.value(32), o.fields != nil else { return nil }
        return (o, !r.cut)
    }
    private static let fence = Pattern(#"^```[a-zA-Z]*\s*|\s*```$"#)
    private init(s: NSString) { self.s = s }

    private func at(_ n: Int) -> Character? { n < s.length ? Unicode.Scalar(s.character(at: n)).map(Character.init) ?? "\u{FFFD}" : nil }
    private mutating func skip() { while let c = at(i), c.isWhitespace { i += 1 } }

    private mutating func value(_ depth: Int) -> JSON? {
        skip()
        guard depth > 0, let c = at(i) else { cut = true; return nil }
        return switch c { case "{": object(depth); case "[": array(depth); case "\"": .string(string(key: false)); default: bare() }
    }
    private mutating func object(_ depth: Int) -> JSON {
        var f: [JSON.Field] = []
        i += 1
        while !cut {
            skip()
            guard let c = at(i) else { cut = true; break }
            if c == "}" { i += 1; break }
            if c != "\"" { i += 1; continue }
            let k = string(key: true)
            skip()
            guard !cut, let next = at(i) else { cut = true; break }
            if next != ":" { continue }
            i += 1
            if let v = value(depth - 1) { f.removeAll { $0.key == k }; f.append(.init(k, v)) }
        }
        return .object(f)
    }
    private mutating func array(_ depth: Int) -> JSON {
        var l: [JSON] = []
        i += 1
        while !cut {
            skip()
            guard let c = at(i) else { cut = true; break }
            if c == "]" { i += 1; break }
            if [",", "}", ":"].contains(c) { i += 1; continue }
            if let v = value(depth - 1) { l.append(v) }
        }
        return .array(l)
    }
    private mutating func bare() -> JSON? {
        let from = i
        while let c = at(i), !",}] \n\t\r".contains(c) { i += 1 }
        if i == from { i += 1 }
        if i >= s.length { cut = true }
        return JSON.parse(s.substring(with: NSRange(location: from, length: min(i, s.length) - from))).flatMap { $0.nested ? nil : $0 }
    }
    private mutating func string(key: Bool) -> String {
        var out: [UInt16] = []
        i += 1
        while i < s.length {
            let c = s.character(at: i)
            if c == 0x22, ends(i + 1, key) { i += 1; return String(decoding: out, as: UTF16.self) }
            guard c == 0x5C else { out.append(c); i += 1; continue }
            guard let n = at(i + 1) else { break }
            if n == "u" {
                guard i + 6 <= s.length else { break }
                if let h = UInt16(s.substring(with: NSRange(location: i + 2, length: 4)), radix: 16) { out.append(h); i += 6 } else { out += [0x5C, 0x75]; i += 2 }
                continue
            }
            switch n { case "n": out.append(0x0A); case "t": out.append(0x09); case "r": out.append(0x0D); case "b": out.append(0x08); case "f": out.append(0x0C); default: out.append(s.character(at: i + 1)) }
            i += 2
        }
        i = s.length; cut = true
        // Half of a sign that takes two.
        if let l = out.last, UTF16.isLeadSurrogate(l) { out.removeLast() }
        return String(decoding: out, as: UTF16.self)
    }

    private static let after = try! NSRegularExpression(pattern: #"\s*(?:$|:|,\s*(?:$|[{\[]|"(?:\w*$|\w+"\s*(?:$|:)))|[}\]]\s*(?:$|[,}\]]))"#)
    /// Whether a quote before `from` ends its string: what follows has to go on as JSON does.
    private func ends(_ from: Int, _ key: Bool) -> Bool {
        guard let m = Self.after.firstMatch(in: s as String, options: .anchored, range: NSRange(location: from, length: s.length - from)) else { return false }
        let rest = s.substring(with: m.range).trimmingCharacters(in: .whitespacesAndNewlines)
        return key ? rest.isEmpty || rest.hasPrefix(":") : !rest.hasPrefix(":")
    }
}
