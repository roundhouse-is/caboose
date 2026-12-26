import Foundation

/// A tool call that a model wrote in its text instead of through the tool interface.
nonisolated struct WrittenCall: Equatable, Sendable { let name: String, arguments: JSON }

/// Tool calls written as text: as `name(key="value")`, as JSON with a name and arguments, in `<tool_call>` or `<function=...>` tags, or in
/// DeepSeek's DSML markup. A text is taken for calls only when it holds nothing else, so that an answer that shows code is left as it is. The
/// forms and the rules are those of `TextCalls` on Android.
nonisolated enum TextCalls {
    /// A chance of at least this from the decision model that a written name means a tool.
    static let meansAt = 0.6, seconds = 3.0
    private static let none = "none", asked = "answer"
    private static let name = #"[A-Za-z_][A-Za-z0-9_.\-]*"#
    private static let fence = Pattern(#"^```[A-Za-z]*\s*\n?(.*?)\n?```$"#, .dotMatchesLineSeparators)
    private static let bar = "[|｜]"
    private static let dsmlInvoke = Pattern(#"<\#(bar)DSML\#(bar)invoke\s+name="([^"]+)"\s*>(.*?)</\#(bar)DSML\#(bar)invoke>"#, .dotMatchesLineSeparators)
    private static let dsmlParam = Pattern(#"<\#(bar)DSML\#(bar)parameter\s+name="([^"]+)"(?:\s+string="(true|false)")?\s*>(.*?)</\#(bar)DSML\#(bar)parameter>"#, .dotMatchesLineSeparators)
    private static let dsmlWrap = Pattern(#"</?\#(bar)DSML\#(bar)function_calls>"#)
    private static let function = Pattern(#"<function=(\#(name))>(.*?)(?:</function>|$)"#, .dotMatchesLineSeparators)
    private static let parameter = Pattern(#"<parameter=([^>]+)>(.*?)</parameter>"#, .dotMatchesLineSeparators)
    private static let tagged = Pattern(#"<tool_call>(.*?)(?:</tool_call>|$)"#, .dotMatchesLineSeparators)
    private static let bare = Pattern(#"^\s*(\#(name))\s*\((.*)\)\s*;?\s*$"#, .dotMatchesLineSeparators)
    private static let named = Pattern("^\(name)$")

    private static func trim(_ s: String) -> String { s.trimmingCharacters(in: .whitespacesAndNewlines) }

    /// The blocks of written calls, and what is left of one whose beginning did not come. `end`: where a block that is not closed ends.
    private static func blocks(_ end: String) -> Pattern {
        Pattern(#"<tool_call>.*?(?:</tool_call>\#(end))|<function=\#(name)>.*?(?:</function>\#(end))|<\#(bar)DSML\#(bar)function_calls>.*?(?:</\#(bar)DSML\#(bar)function_calls>\#(end))|"#
            + #"(?:(?:\#(name))?>\s*)?<parameter=[^>]*>.*?(?:</function>(?:\s*</tool_call>)?|</tool_call>\#(end))|</parameter>|</function>|</tool_call>"#, .dotMatchesLineSeparators)
    }
    private static let block = blocks("|$"), closed = blocks("")
    private static let openers = ["<tool_call>", "<function=", "<|DSML|function_calls>", "<｜DSML｜function_calls>", "<parameter="]
    private static let tags = openers + ["</parameter>", "</function>", "</tool_call>"]
    private static let gap = "\u{0}", gaps = Pattern(#"\s*\x{0}[\s\x{0}]*"#)

    /// The words of an answer that the model wrote calls into, as a model that speaks writes them into its transcript: the blocks of the calls
    /// are taken out, with the calls in them. A block that is not closed yet, and the start of a tag at the end, go too, so that no markup shows
    /// while it streams. The same as `TextCalls.lift` on Android.
    static func lift(_ text: String) -> (text: String, calls: [WrittenCall]) {
        guard text.contains("<") else { return (text, []) }
        var calls: [WrittenCall] = []
        var t = block.replacing(text) { m in calls += parse(m.groups[0]); return gap }
        if let lt = t.range(of: "<", options: .backwards), tags.contains(where: { $0.hasPrefix(String(t[lt.lowerBound...])) }) { t = String(t[..<lt.lowerBound]) + gap }
        guard t.contains(gap) else { return (text, calls) }
        return (trim(gaps.replacing(t, with: " ")), calls)
    }

    /// Words that come in pieces, without the calls written into them. What may still become one waits for the next piece.
    struct Unmarked {
        private var held = ""
        mutating func add(_ piece: String) -> String {
            held += piece
            guard held.contains("<") else { defer { held = "" }; return held }
            let t = closed.replacing(held, with: "")
            var at = openers.compactMap { t.range(of: $0)?.lowerBound }.min() ?? t.endIndex
            if at == t.endIndex, let lt = t.range(of: "<", options: .backwards)?.lowerBound, tags.contains(where: { $0.hasPrefix(String(t[lt...])) }) { at = lt }
            held = String(t[at...])
            return String(t[..<at])
        }
        /// Nothing more comes: a sign that became no tag is a word, and a block that nobody closed is none.
        mutating func end() -> String { defer { held = "" }; return openers.contains(where: held.hasPrefix) ? "" : held }
    }

    /// The calls when `text` holds nothing but calls, else none.
    static func parse(_ text: String) -> [WrittenCall] {
        var t = trim(text)
        if let m = fence.first(t), m.range.location == 0, m.range.length == t.utf16.count { t = trim(m.groups[1]) }
        if t.count > 1, t.hasPrefix("`"), t.hasSuffix("`") { t = trim(String(t.dropFirst().dropLast())) }
        if t.isEmpty { return [] }
        if let d = dsml(t) { return d }
        if let x = xml(t) { return x }
        if let j = json(t) { return j }
        return lines(t)
    }

    private static func dsml(_ t: String) -> [WrittenCall]? {
        let found = dsmlInvoke.each(t)
        if found.isEmpty { return nil }
        if !trim(dsmlWrap.replacing(dsmlInvoke.replacing(t, with: ""), with: "")).isEmpty { return [] }
        return found.map { m in
            WrittenCall(name: trim(m.groups[1]), arguments: .object(dsmlParam.each(m.groups[2]).map { p in
                JSON.Field(p.groups[1], p.groups[2] == "false" ? value(trim(p.groups[3])) : .string(p.groups[3]))
            }))
        }
    }

    private static func xml(_ t: String) -> [WrittenCall]? {
        let inner = tagged.each(t)
        var body = t
        if !inner.isEmpty {
            if !trim(tagged.replacing(t, with: "")).isEmpty { return [] }
            body = inner.map { trim($0.groups[1]) }.joined(separator: "\n")
        }
        let fns = function.each(body)
        if fns.isEmpty {
            if inner.isEmpty { return nil }
            var out: [WrittenCall] = []
            for m in inner { guard let c = JSON.parse(trim(m.groups[1])).flatMap(call) else { return [] }; out.append(c) }
            return out
        }
        if !trim(function.replacing(body, with: "")).isEmpty { return [] }
        var out: [WrittenCall] = []
        for m in fns {
            let b = trim(m.groups[2]), params = parameter.each(b)
            if params.isEmpty {
                guard let o = object(b) else { return [] }
                out.append(WrittenCall(name: m.groups[1], arguments: o))
            } else {
                out.append(WrittenCall(name: m.groups[1], arguments: .object(params.map { JSON.Field(trim($0.groups[1]), value(trim($0.groups[2]))) })))
            }
        }
        return out
    }

    private static func json(_ t: String) -> [WrittenCall]? {
        guard t.hasPrefix("{") || t.hasPrefix("["), let e = JSON.parse(t) else { return nil }
        var out: [WrittenCall] = []
        for item in e.items ?? [e] { guard let c = call(item) else { return [] }; out.append(c) }
        return out
    }

    /// `{"name": ..., "arguments": ...}`, also inside `{"function": ...}`, with arguments as an object or as a string of one.
    static func call(_ e: JSON) -> WrittenCall? {
        guard e.fields != nil else { return nil }
        let o = e["function"]?.fields != nil ? e["function"]! : e
        guard let n = o["name"]?.text, named.matches(n) else { return nil }
        let a = o["arguments"] ?? o["parameters"] ?? o["args"] ?? .object([])
        if a.fields != nil { return WrittenCall(name: n, arguments: a) }
        if let s = a.text, let p = object(s) { return WrittenCall(name: n, arguments: p) }
        return nil
    }

    /// One `name(...)` per line, with JSON or keyword arguments.
    private static func lines(_ t: String) -> [WrittenCall] {
        var out: [WrittenCall] = []
        for l in t.split(separator: "\n").map(String.init) where !trim(l).isEmpty {
            guard let m = bare.first(l), m.range.length == l.utf16.count else { return [] }
            let inside = trim(m.groups[2])
            guard let a = inside.isEmpty ? .object([]) : object(inside) ?? keywords(inside) else { return [] }
            out.append(WrittenCall(name: m.groups[1], arguments: a))
        }
        return out
    }

    private static func object(_ s: String) -> JSON? { JSON.parse(s).flatMap { $0.fields != nil ? $0 : nil } }

    /// `query="a, b", since="2026-09-15", limit=10`. Nil when it is not that.
    private static func keywords(_ s: String) -> JSON? {
        let c = Array(s)
        var i = 0, out: [JSON.Field] = []
        func skip() { while i < c.count, c[i].isWhitespace || c[i] == "," { i += 1 } }
        skip()
        while i < c.count {
            guard c[i].isLetter || c[i] == "_" else { return nil }
            var key = ""
            while i < c.count, c[i].isLetter || c[i].isNumber || c[i] == "_" { key.append(c[i]); i += 1 }
            while i < c.count, c[i].isWhitespace { i += 1 }
            guard i < c.count, c[i] == "=" || c[i] == ":" else { return nil }
            i += 1
            while i < c.count, c[i].isWhitespace { i += 1 }
            guard i < c.count else { return nil }
            if c[i] == "\"" || c[i] == "'" {
                let q = c[i]; i += 1
                var b = ""
                while i < c.count, c[i] != q { if c[i] == "\\", i + 1 < c.count { i += 1 }; b.append(c[i]); i += 1 }
                guard i < c.count else { return nil }
                i += 1
                out.append(JSON.Field(key, .string(b)))
            } else {
                var b = ""
                while i < c.count, c[i] != "," { b.append(c[i]); i += 1 }
                out.append(JSON.Field(key, value(trim(b))))
            }
            skip()
        }
        return .object(out)
    }

    private static func value(_ s: String) -> JSON {
        switch s.lowercased() {
        case "true": return .bool(true)
        case "false": return .bool(false)
        case "none", "null": return .null
        default: break
        }
        if let n = Int(s) { return .int(n) }
        if Double(s) != nil { return .number(s) }
        if let j = JSON.parse(s), j.nested { return j }
        return .string(s)
    }

    /// The tool a written name is, when it is one by its name or label, apart from case and the signs between words.
    static func exact(_ name: String, _ tools: [Tool]) -> Tool? {
        func key(_ s: String) -> String { String(s.lowercased().filter { $0.isLetter || $0.isNumber }) }
        return tools.first { key($0.name) == key(name) || key($0.label) == key(name) }
    }

    static func question(_ tools: [Tool]) -> Question {
        Question(name: asked, words: "The text is a call to a tool that a model wrote out. Which of these tools did it mean? Pick none when it meant none of them.",
                 options: tools.map { ($0.name, String($0.description.prefix(120))) } + [(none, "None of these tools")])
    }
    static func state(_ c: WrittenCall) -> JSON { .obj(("call", .string("\(c.name)(\(String(c.arguments.encoded.prefix(300))))"))) }

    /// The tool `c` means: by its name, else as the decision model reads it. Nil when neither says.
    static func resolve(_ c: WrittenCall, _ tools: [Tool], _ decide: ([Question], JSON, Double) async -> Scored) async -> Tool? {
        if tools.isEmpty { return nil }
        if let t = exact(c.name, tools) { return t }
        guard let odds = await decide([question(tools)], state(c), seconds).odds(asked), let best = odds.max(by: { $0.value < $1.value }) else { return nil }
        return best.key != none && best.value >= meansAt ? tools.first { $0.name == best.key } : nil
    }

    /// Told to a model that wrote calls as text, once in a turn.
    static func nudge(_ tools: Bool) -> String {
        tools ? "Your last answer was a tool call written as text, and nothing ran. Call the tool through the tool interface, with the name of a tool you have, or answer in words."
            : "Your last answer was a tool call written as text, and nothing ran: you have no tools in this chat. Answer in words, and say plainly what you could not do."
    }
    /// Shown in place of an answer that was only a written call, a second time.
    static let shown = "The model wrote a tool call instead of an answer, and nothing ran. Try again, or pick another model in Settings."
}
