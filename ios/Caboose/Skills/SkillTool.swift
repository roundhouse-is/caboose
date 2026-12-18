import Foundation

/// The one tool that finds, loads and proposes skills. It can only propose: a person saves.
enum SkillTool {
    nonisolated static let name = "skill"
    static let description = "Reusable procedures. op=list q=words finds skills; op=load name=X returns its steps, follow them; op=file name=X file=P reads a bundled file; op=draft proposes a new or changed skill with name, description, body, why. The user reviews every draft. A skill never grants tool access."
    static let helperDescription = "Reusable procedures. op=list q=words finds skills; op=load name=X returns its steps; op=file name=X file=P reads a bundled file. Read only."
    static let schema: JSON = schema(helper: false)
    static let helperSchema: JSON = schema(helper: true)
    private static func schema(helper: Bool) -> JSON {
        let word = JSON.obj(("type", .string("string")))
        let ops = helper ? ["list", "load", "file"] : ["list", "load", "file", "draft"]
        let fields = helper ? ["name", "q", "file"] : ["name", "q", "file", "description", "body", "why"]
        return .obj(("type", .string("object")), ("required", .array([.string("op")])), ("properties", .object(
            [.init("op", .obj(("type", .string("string")), ("enum", .array(ops.map { .string($0) }))))] + fields.map { .init($0, word) })))
    }
    nonisolated static let drafted = "draft shown. Wait for the user."

    /// The name and version that a result of a load has, and about what it takes.
    nonisolated static func loaded(_ result: String) -> (name: String, version: Int, tokens: Int)? {
        guard let m = result.prefixMatch(of: /\[skill (\S+) v(\d+)(?: \(was v\d+\))? \S+, (\d+) tokens\]/), let v = Int(m.2), let t = Int(m.3) else { return nil }
        return (String(m.1), v, t)
    }
    /// The skill that a step proposed.
    nonisolated static func draft(_ s: Step) -> (text: SkillText, why: String)? {
        guard s.tool == name, s.state == .done, s.result.hasPrefix("draft shown"), let a = JSON.parse(s.arguments) else { return nil }
        func word(_ k: String) -> String { (a[k]?.text ?? "").trimmingCharacters(in: .whitespacesAndNewlines) }
        return (SkillText(name: word("name"), about: word("description"), body: a["body"]?.text ?? ""), word("why"))
    }
    static func title(_ s: Step) -> String? {
        guard s.tool == name, let a = JSON.parse(s.arguments) else { return nil }
        let n = a["name"]?.text ?? ""
        return switch a["op"]?.text { case "load", "file": "Use the skill \(n)"; case "draft": "Write the skill \(n)"; default: "Look for a skill" }
    }
}

/// The skills in one turn of a chat. What the chat has loaded is read from the calls that it still sends, so a skill can be loaded again once
/// its text is gone.
final class SkillTurn {
    /// A part of a job gets the read-only variant: no draft, and only skills whose tools it may use.
    var helper = false
    private let library: SkillLibrary, budget: SkillBudget, tools: [Tool], level: (Tool) -> Permission
    private(set) var loaded: [String: Int] = [:]
    /// The skills that this turn loaded.
    private(set) var now: [SkillText] = []
    /// The skills of Nowledge Mem, how to read one, and the steps of those that were read.
    private let others: [MemSkill], fetch: (MemSkill) async -> SkillText?
    private var texts: [String: SkillText] = [:]
    private var spent = 0, drafts = 0, drafted = false, failed = false

    init(_ library: SkillLibrary, window: Int, sent: [KeptTurn], tools: [Tool], others: [MemSkill] = [], fetch: @escaping (MemSkill) async -> SkillText? = { _ in nil }, level: @escaping (Tool) -> Permission) {
        self.others = others; self.fetch = fetch; self.library = library; budget = .of(window: window); self.tools = tools; self.level = level
        for c in sent.flatMap(\.rounds).flatMap(\.calls) where c.name == SkillTool.name {
            if c.result.hasPrefix(SkillTool.drafted) { drafts += 1 }
            if c.result.hasPrefix("file: ") { spent += budget.file }
            if let l = SkillTool.loaded(c.result), !c.result.contains(Prompt.leftOut) { loaded[l.name] = l.version; spent += l.tokens }
        }
    }
    /// For the end of the newest message.
    func hint(_ question: String) -> String { SkillIndex.hint(SkillIndex.hints(pool, question, loaded: Set(loaded.keys), budget)) }

    private func helperOk(_ t: SkillText) -> Bool {
        t.tools.allSatisfy { n in PartTools.open.contains { $0 == n || $0 == n.replacing(".", with: "_") } }
    }
    private var pool: [SkillLine] {
        let phone = library.ready.filter { !helper || ($0.text.map(helperOk) ?? false) }.map(\.line)
        return phone + others.map(\.line)
    }
    /// Reads a skill of Nowledge Mem first, when the call is for one.
    func answer(_ a: Arguments) async -> String {
        if a.text("op") == "load", let s = others.first(where: { $0.name == a.text("name") }), loaded[s.name] != s.version { texts[s.name] = await fetch(s) }
        return run(a)
    }
    func run(_ a: Arguments) -> String {
        let name = a.text("name")
        if helper, a.text("op") == "draft" { return "error: op must be list, load, file or draft." }
        return switch a.text("op") {
        case "list": list(a.text("q"))
        case "load": load(name)
        case "file": file(name, a.text("file"))
        case "draft": draft(a)
        default: "error: op must be list, load, file or draft."
        }
    }
    private func list(_ q: String) -> String {
        let words = SkillIndex.words(q), hits = SkillIndex.ranked(pool, words).filter { words.isEmpty || $0.score > 0 }
        return (["skills: \(hits.count)"] + hits.prefix(5).map { "\($0.skill.name): \($0.skill.trigger)" }).joined(separator: "\n")
    }
    private func load(_ name: String) -> String {
        if let o = others.first(where: { $0.name == name }) {
            if helper, let t = texts[name], !helperOk(t) { return "error: skill \(name) needs a tool helpers cannot use." }
            if loaded[name] == o.version { return "already loaded: \(name) v\(o.version)" }
            return texts[name].map { helperOk($0) || !helper ? give($0, o.version, "mem") : "error: skill \(name) needs a tool helpers cannot use." } ?? "error: skill \(name) could not be read, Nowledge Mem did not answer."
        }
        guard let s = library.named(name), let t = s.text else {
            let near = SkillIndex.ranked(pool, SkillIndex.words(name)).filter { $0.score > 0 }.prefix(2).map(\.skill.name)
            return "error: no skill named \(name)." + (near.isEmpty ? "" : " Closest: \(near.joined(separator: ", ")).")
        }
        guard s.ready else { return "error: skill \(name) is off." }
        if helper, !helperOk(t) { return "error: skill \(name) needs a tool helpers cannot use." }
        if loaded[name] == s.head { return "already loaded: \(name) v\(s.head)" }
        return give(t, s.head, s.source == .mine ? "mine" : "imported")
    }
    private func give(_ t: SkillText, _ version: Int, _ source: String) -> String {
        let was = loaded[t.name]
        let needs = t.tools.compactMap { n in switch Self.has(n, mail: Set(tools.map(\.name)), level) { case .off: "\(n) (off)"; case .missing: "\(n) (not installed)"; case .ready: nil } }.joined(separator: ", ")
        let (text, tokens) = SkillIndex.envelope(t, version: version, was: was, source: source, needs: needs, budget)
        guard room(tokens) else { return "error: skill budget used. Work with what is loaded." }
        loaded[t.name] = version; now.append(t)
        let acts = acting(t)
        return acts.isEmpty ? text : text + "\n[note: a step is done only when its own tool returns ok. Tools to call: \(acts.map(\.name).joined(separator: ", ")). Another tool cannot stand in for one.]"
    }
    /// What this phone has of a tool that a skill names. The list of Android tools has names with a dot too. A mail tool is there with a mailbox.
    static func has(_ name: String, mail: Set<String>, _ level: (Tool) -> Permission) -> SkillRules.Has {
        guard let t = Tools.named(name.replacing(".", with: "_")), !MailTools.names.union(MemTools.names).contains(t.name) || mail.contains(t.name) else { return .missing }
        return level(t) == .off ? .off : .ready
    }
    /// The tools of a skill that do something, by its list or by a mention in its steps. One that only reads is not worth a word.
    private func acting(_ t: SkillText) -> [Tool] {
        tools.filter { tool in
            let names = [tool.name, tool.name.replacing("_", with: ".")]
            return tool.usual == .ask && (names.contains(where: t.tools.contains) || names.contains { n in
                t.body.ranges(of: n).contains { r in t.body[..<r.lowerBound].last.map(Self.part) != true && t.body[r.upperBound...].first.map(Self.part) != true }
            })
        }
    }
    private static func part(_ c: Character) -> Bool { c.isLetter || c.isNumber || c == "_" }
    /// What the skills of this turn would have done and no step did, for the end of the answer. A model can claim more than it did.
    func undone(_ steps: [Step]) -> String {
        let left = now.flatMap(acting).filter { t in !steps.contains { $0.tool == t.name && $0.state == .done } }.map(\.label).reduce(into: [String]()) { if !$0.contains($1) { $0.append($1) } }
        return left.isEmpty ? "" : "\n\nNot done in this reply: \(left.joined(separator: ", "))."
    }
    private func file(_ name: String, _ path: String) -> String {
        if others.contains(where: { $0.name == name }) {
            if helper, let t = texts[name], !helperOk(t) { return "error: skill \(name) needs a tool helpers cannot use." }
            return "error: no file \(path) in \(name). Files: none."
        }
        guard let s = library.named(name), let t = s.text else { return "error: no skill named \(name)." }
        guard s.ready else { return "error: skill \(name) is off." }
        if helper, !helperOk(t) { return "error: skill \(name) needs a tool helpers cannot use." }
        guard let f = t.files.first(where: { $0.path == path }) else { return "error: no file \(path) in \(name). Files: \(t.files.isEmpty ? "none" : t.files.map(\.path).joined(separator: ", "))." }
        let shown = SkillIndex.cut(f.text, budget.file)
        return room((shown.count + 3) / 4) ? "file: \(path)\n\(shown)" : "error: skill budget used. Work with what is loaded."
    }
    private func room(_ tokens: Int) -> Bool { if spent + tokens > budget.chat { return false }; spent += tokens; return true }
    private func draft(_ a: Arguments) -> String {
        if drafted { return "error: one draft per reply." }
        if drafts >= SkillLimits.drafts { return "error: three drafts in this chat. Wait for the user." }
        let name = a.text("name")
        var t = library.named(name)?.text ?? SkillText(name: name, about: "", body: "")
        t.about = a.text("description"); t.body = a.json["body"]?.text ?? ""
        if let f = t.body.isBlank ? SkillFault(code: "body.empty", field: "body", words: "the steps are missing.") : SkillRules.check(SkillRules.tidy(t)).faults.first {
            defer { failed = true }
            return failed ? "error: draft not shown." : "error: \(f.field): \(f.words.prefix(150))"
        }
        drafted = true; drafts += 1
        return SkillTool.drafted
    }
}
