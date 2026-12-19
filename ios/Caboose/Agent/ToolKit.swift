import Foundation

/// The way a chat model gets a tool of a server its chat does not carry yet. The names of all of them stand in the description, and asking
/// for one adds it from the next round on. The text depends only on what is on offer and on the window, not on what was added, so it is
/// the same bytes for the whole chat.
enum MoreTools {
    nonisolated static let name = "more_tools"
    /// A server with more tools than this is added by name and not as a whole.
    static let wholeGroup = 8
    /// Under which name a tool is listed. The app's own are there only when a small window has no room for all of them.
    static func group(_ t: Tool) -> String { t.server.isEmpty ? "Caboose" : t.server }

    /// Nil when the chat has everything from the start.
    static func spec(_ rest: [Tool], _ tier: Budget.Tier) -> JSON? {
        guard !rest.isEmpty else { return nil }
        let most = tier == .minimal ? 900 : 2_000
        var used = 0, groups: [String] = []
        for t in rest where !groups.contains(group(t)) { groups.append(group(t)) }
        // A long list is shortened to its server: asking for the server then tells the names.
        let list = groups.map { g in
            let l = rest.filter { group($0) == g }, names = "\(g): " + l.map(\.name).joined(separator: ", ")
            guard used + names.count <= most else { return "\(g): \(l.count) tools, ask for \"\(g)\"" }
            used += names.count
            return names
        }
        let names = JSON.obj(("type", .string("array")), ("items", .obj(("type", .string("string")))), ("description", .string("Names from the list")))
        return .obj(("type", .string("function")), ("function", .obj(
            ("name", .string(name)),
            ("description", .string("Get tools you do not have yet. Call it before you tell the user that something cannot be done. These can be added: \(list.joined(separator: "; ")).")),
            ("parameters", .obj(("type", .string("object")), ("properties", .obj(("names", names))), ("required", .array([.string("names")])))))))
    }

    /// The names in a call. Small models also send one string or a list with commas.
    static func asked(_ arguments: String) -> [String] {
        (JSON.parse(arguments)?.fields ?? []).flatMap { $0.value.items ?? [$0.value] }.compactMap(\.text)
            .flatMap { $0.split(separator: ",") }.map { $0.trimmingCharacters(in: .whitespaces) }.filter { !$0.isEmpty }
    }
}

/// The tools of one turn. They can grow between two rounds and never shrink, and a tool can be called only once the model has seen its
/// parameters, so `find` answers from the block that was sent last. The app's own tools are at its front, see `core`.
final class ToolKit {
    private let all: [Tool], budget: Budget, core: [Tool], rest: [Tool], more: JSON?
    /// The other tools the chat carries, in the order they came.
    private var extra: [String]
    private var sent: [Tool] = []
    private(set) var tools: [Tool] = []
    /// What the chat model added in this turn.
    private(set) var added: [String] = []
    /// How many calls it has answered in this turn.
    private(set) var answers = 0

    /// With `whole` the chat has the tools of all servers from the start, see `fits`.
    init(_ all: [Tool], _ budget: Budget, extra: [String] = [], whole: Bool = false) {
        let servers = all.filter { !$0.server.isEmpty }
        self.all = all; self.budget = budget
        core = Self.core(all, budget)
        let always = Set(core.map(\.name))
        rest = all.filter { !always.contains($0.name) && !(whole && !$0.server.isEmpty) }
        self.extra = extra + (whole ? servers.map(\.name).filter { !extra.contains($0) } : [])
        more = MoreTools.spec(rest, budget.tier)
        tools = plan()
        if whole { added = servers.map(\.name).filter { !extra.contains($0) } }
    }

    /// The tools to ask about, at most `Sensor.most`, in their order. Past it each group takes its turn, one tool at a time, so that a group late in
    /// the list, such as a mailbox, is asked about too.
    static func asked(_ tools: [Tool]) -> [Tool] {
        guard tools.count > Sensor.most else { return tools }
        var queues: [[Tool]] = [], keys: [String] = []
        for t in tools { let g = family(t); if let i = keys.firstIndex(of: g) { queues[i].append(t) } else { keys.append(g); queues.append([t]) } }
        var picked = Set<String>(), at = 0
        while picked.count < Sensor.most { for i in queues.indices where picked.count < Sensor.most && at < queues[i].count { picked.insert(queues[i][at].name) }; at += 1 }
        return tools.filter { picked.contains($0.name) }
    }
    /// A server, the mail, or the app.
    static func family(_ t: Tool) -> String { !t.server.isEmpty ? t.server : MailTools.names.contains(t.name) ? "Email" : "Caboose" }

    /// The tools that a chat starts its turn with.
    static func of(_ all: [Tool], _ budget: Budget, extra: [String]) -> ToolKit { ToolKit(all, budget, extra: extra, whole: fits(all, budget)) }
    /// About what the block takes of the window.
    var tokens: Int { next().reduce(0) { $0 + Budget.tokens($1.encoded) } }

    /// The tools of the servers take no more than half of the room there is. A model often leaves a tool alone that it has to ask for first,
    /// so a chat carries them all when that is cheap.
    static func fits(_ all: [Tool], _ budget: Budget) -> Bool {
        let servers = all.filter { !$0.server.isEmpty }
        return servers.count <= budget.serverTools && cost(servers, budget) <= min(budget.toolTokens / 2, budget.toolTokens - cost(core(all, budget), budget))
    }
    /// The app's own tools that every chat has. With servers they leave a quarter of the room to them: in a small window the last ones of the
    /// list, which are needed least, then have to be asked for too.
    private static func core(_ all: [Tool], _ budget: Budget) -> [Tool] {
        var own = all.filter { $0.server.isEmpty }
        let most = own.count == all.count ? budget.toolTokens : budget.toolTokens * 3 / 4
        while cost(own, budget) > most { own.removeLast() }
        return own
    }
    private static func cost(_ tools: [Tool], _ budget: Budget) -> Int { tools.reduce(0) { $0 + $1.spec(budget.tier).encoded.count * 10 / 36 + 1 } }

    /// The tools the chat does not carry and has room for, so that a full chat is not asked about.
    var missing: [Tool] {
        let has = Set(tools.map(\.name)), room = budget.toolTokens - Self.cost(tools, budget)
        return tools.count - core.count >= budget.serverTools ? [] : rest.filter { !has.contains($0.name) && Self.cost([$0], budget) <= room }
    }
    /// Adds tools before the model is asked, and returns those that found room.
    func add(_ names: [String]) -> [String] {
        let had = Set(tools.map(\.name))
        extra += names.filter { !extra.contains($0) }
        tools = plan()
        return tools.map(\.name).filter { !had.contains($0) }
    }

    /// Each tool is taken or left by what came before it, so a later one never pushes out one that is already carried. The result keeps the
    /// order of `all`.
    private func plan() -> [Tool] {
        var keep = Set(core.map(\.name)), room = budget.toolTokens - Self.cost(core, budget), left = budget.serverTools
        for t in extra.compactMap({ n in all.first { $0.name == n } }) where !keep.contains(t.name) && left > 0 {
            let c = Self.cost([t], budget)
            if c <= room { keep.insert(t.name); room -= c; left -= 1 }
        }
        return all.filter { keep.contains($0.name) }
    }

    /// The block for the next request.
    func next() -> [JSON] { sent = tools; return tools.map { $0.spec(budget.tier) } + (more.map { [$0] } ?? []) }
    func find(_ name: String) -> Tool? { sent.first { $0.name == name } }
    /// This call is for the kit: it asks for tools, or calls one by name that the model only knows from the list.
    func takes(_ name: String) -> Bool { more != nil && find(name) == nil && (name == MoreTools.name || all.contains { $0.name == name }) }

    /// Adds what a call asked for and returns the text for the model.
    func answer(_ name: String, _ arguments: String) -> String {
        answers += 1
        let direct = name != MoreTools.name
        var want: [String] = [], tell: [String] = []
        func same(_ a: String, _ b: String) -> Bool { a.caseInsensitiveCompare(b) == .orderedSame }
        for a in direct ? [name] : MoreTools.asked(arguments) {
            let ends = all.filter { $0.name.lowercased().hasSuffix("__\(a.lowercased())") }, group = rest.filter { same(MoreTools.group($0), a) }
            if let one = all.first(where: { same($0.name, a) }) ?? (ends.count == 1 ? ends[0] : nil) { want.append(one.name) }
            else if (1...MoreTools.wholeGroup).contains(group.count) { want += group.map(\.name) }
            else if !group.isEmpty { tell.append("\(a) has these, ask for the ones you need by name:\n" + group.map { "\($0.name): \($0.description.prefix(80))" }.joined(separator: "\n")) }
            else { tell.append("There is no tool \"\(a.prefix(60))\".") }
        }
        let had = Set(tools.map(\.name))
        extra += want.filter { !extra.contains($0) }
        tools = plan()
        let has = Set(tools.map(\.name))
        added += tools.map(\.name).filter { !had.contains($0) }
        // What found no room is not kept, so that it cannot turn up in a later turn.
        extra.removeAll { want.contains($0) && !has.contains($0) }
        let ready = want.filter(has.contains), full = want.filter { !has.contains($0) }
        if !ready.isEmpty { tell.insert(direct ? "\(name) is added now. Call it again, with its parameters." : "Ready: \(ready.joined(separator: ", ")). Call what you need now.", at: 0) }
        // A new chat has the base and this tool, nothing else the chat has gathered.
        let later = full.filter { n in ToolKit(all, budget, extra: [n]).tools.contains { $0.name == n } }, big = full.filter { !later.contains($0) }
        if !later.isEmpty { tell.append("No room in this chat for: \(later.joined(separator: ", ")). Tell the user that a new chat has room for it.") }
        if !big.isEmpty { tell.append("\(big.joined(separator: ", ")) is too big for this model's window, in any chat. Tell the user that, and that a model with a larger window could carry it.") }
        if tell.isEmpty { tell.append("Name the tools you need, from the list in the description of \(MoreTools.name).") }
        else if ready.isEmpty, full.isEmpty { tell.append("Use names from the list in the description of \(MoreTools.name). If none fits, tell the user.") }
        return tell.joined(separator: "\n")
    }
}

/// What a person reads for the tool of a server.
nonisolated enum ToolWords {
    /// "read_wiki_structure" and "readWikiStructure" as "Read wiki structure".
    static func plain(_ name: String) -> String { let w = split(name); return w.isEmpty ? name : w.prefix(1).uppercased() + w.dropFirst() }
    /// One short line: an approval shows it, so it must not be able to push the server's name or the values out of sight.
    static func title(_ t: MCPTool) -> String {
        let own = line(t.title).prefix(60)
        return own.isEmpty ? plain(t.name) : String(own)
    }
    /// One line for each value of a call.
    static func values(_ a: JSON) -> String {
        (a.fields ?? []).map { f in
            let v = f.value.text.map { time(line($0)) } ?? f.value.encoded, k = split(f.key)
            return "\(k.prefix(1).uppercased() + k.dropFirst()): \(v.count > 200 ? v.prefix(200) + "…" : v)"
        }.joined(separator: "\n")
    }
    private static func time(_ s: String) -> String { s.wholeMatch(of: /\d{4}-\d\d-\d\d(T\d\d:\d\d(:\d\d)?)?/) == nil ? s : When.words(s) }
    private static func line(_ s: String) -> String { s.split(whereSeparator: \.isWhitespace).joined(separator: " ") }
    private static func split(_ name: String) -> String {
        name.replacing(/[_-]+/, with: " ").replacing(/([a-z0-9])([A-Z])(?=[a-z])/) { "\($0.1) \($0.2.lowercased())" }.trimmingCharacters(in: .whitespaces)
    }
}
