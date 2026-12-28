import Foundation

/// What a chat template adds to a request with tools, beyond the app's estimate. Some templates wrap the tools in instructions of their own,
/// which weighs most where the window is smallest. It is learned for each server and model from the prompt tokens the server counted, see
/// `Learned.counted`, and until then a margin on the estimate stands in for it. See docs/design/small-windows.md.
nonisolated enum ToolRoom {
    /// What stands in before the first answer. A short block was measured up to 38% low, a block of all the app's tools 2% high or low, so a
    /// third of a short block and a sixteenth of a long one.
    static func margin(_ block: Int, all: Bool) -> Int { all ? block / 16 : block / 3 }
    /// Whether the base is the full set of the app's tools: below 128k the iPhone keeps main's third for every block.
    static func all(_ budget: Budget) -> Bool { budget.allBuiltIn && budget.window >= 128_000 }
    /// Below 128k the iPhone uses a third for every block, as main did. From 128k, where the base carries every built-in tool,
    /// it is a sixteenth; tool support that is unknown keeps a third.
    static func margin(_ block: Int, _ budget: Budget) -> Int { margin(block, all: all(budget)) }
    /// The margin for the block a chat starts with: its own tools, small connected services and `more_tools`.
    @MainActor static func margin(_ tools: [Tool], _ budget: Budget) -> Int { let s = ToolShape.of(tools, budget); return margin(s.coreCost + s.moreCost, budget) }

    /// The larger of what was known and what this answer showed: a short chat shows the most, since the estimate errs high on long text.
    static func learn(_ prev: Int?, real: Int, est: Int) -> Int { max(prev ?? 0, real - est, 0) }

    /// The reserve is bounded by the margin on the block, so one odd request cannot shut out every tool for a week.
    static func limit(_ reserve: Int, _ block: Int, all: Bool) -> Int { max(0, min(reserve, margin(block, all: all))) }

    /// Below 128k the full learned value stays, as on main; from 128k it is bounded to the margin on this block.
    static func limited(_ reserve: Int, _ block: Int, all: Bool, window: Int) -> Int { window >= 128_000 ? limit(reserve, block, all: all) : reserve }

    /// The estimate of a request as it is sent, made the same way as the estimate that decides when a chat is summed up.
    static func requestEst(_ messages: [JSON], _ tools: [JSON]) -> Int {
        messages.reduce(0) { sum, m in
            let content: Int = switch m["content"] {
            case .string(let s)?: Budget.tokens(s)
            case .array(let parts)?: parts.reduce(0) { $0 + ($1["type"]?.text == "text" ? Budget.tokens($1["text"]?.text ?? "") : Budget.photo) }
            default: 0
            }
            return sum + content + (m["tool_calls"].map { Budget.tokens($0.encoded) } ?? 0) + 4
        } + (tools.isEmpty ? 0 : Budget.tokens(JSON.array(tools).encoded))
    }

    /// The estimate to learn from, or nil for a request that says nothing about the tools: none, or a photo, whose real count is not known.
    static func counted(_ messages: [JSON], _ tools: [JSON]) -> Int? {
        guard !tools.isEmpty, !messages.contains(where: { $0["content"]?.items?.contains { $0["type"]?.text != "text" } == true }) else { return nil }
        return requestEst(messages, tools)
    }
}

/// The block a chat starts with, from the window and what is on offer, never from what was learned, so it keeps its bytes. The app's own tools
/// are cut from the end until the largest one that `more_tools` names fits beside them with the margin; `more_tools` names its groups only
/// when the names do not fit, and is left out where no tool could be added.
struct ToolShape {
    let core: [Tool], more: JSON?, coreCost: Int, moreCost: Int, listed: [Tool]
    var named = true

    /// This shape in a chat where the tools `away` gave way, see `ToolKit`. `more_tools` names them, so that they can be asked for again.
    func without(_ away: Set<String>, _ all: [Tool], _ budget: Budget) -> ToolShape {
        guard more != nil, all.contains(where: { t in away.contains(t.name) && !listed.contains { $0.name == t.name } }) else { return self }
        let left = core.filter { !away.contains($0.name) }, there = Set(listed.map(\.name)), rest = all.filter { there.contains($0.name) || away.contains($0.name) }
        let spec = MoreTools.spec(rest, budget.tier, named: named)
        return ToolShape(core: left, more: spec, coreCost: Self.cost(left, budget), moreCost: Budget.tokens(spec.encoded), listed: rest, named: named)
    }
    /// Tools a small set keeps whatever the window.
    private static let always: Set = ["web_search", "memory_save"]
    /// Non-mutating built-in core used while tool support is unknown or unrestrained.
    static let safeCore: Set = ["web_search", "web_fetch", "code_run", "memory_save", "memory_search", Cards.name, SkillTool.name]

    /// A connected service with one or two tools, such as Nowledge Mem, is a small service.
    static func small(_ t: Tool, _ all: [Tool]) -> Bool { !t.server.isEmpty && (1...2).contains(all.filter { $0.server == t.server }.count) }

    /// Tools of small connected services that join the base, in order, while their total cost stays within one eighth of the room.
    static func smallTools(_ all: [Tool], _ budget: Budget) -> [Tool] {
        let cap = budget.toolTokens / 8
        var used = 0, chosen = Set<String>()
        for t in all where small(t, all) && !chosen.contains(t.server) {
            let group = all.filter { $0.server == t.server }, c = cost(group, budget)
            if used + c <= cap { chosen.insert(t.server); used += c }
        }
        return all.filter { chosen.contains($0.server) }
    }

    /// `leaving`: tools the chat carries from the start in any case, which `more_tools` does not name.
    static func of(_ all: [Tool], _ budget: Budget, leaving: Set<String> = []) -> ToolShape {
        if budget.emptyBase { return ToolShape(core: [], more: nil, coreCost: 0, moreCost: 0, listed: []) }
        let own = all.filter { $0.server.isEmpty }, packed = budget.allBuiltIn && budget.window >= 128_000 // same as ToolRoom.all(budget)
        let first = packed ? own + smallTools(all, budget) : (budget.allBuiltIn ? own : own.filter { safeCore.contains($0.name) })
        let room = budget.toolTokens
        var core = first
        // Another tool is left out before the names are, as on Android: by its name it is one request away, without the names every tool is two.
        var named = budget.allBuiltIn && !packed
        while true {
            if let s = fitted(all, budget, core, leaving, room, onlyNamed: named) { return s }
            if packed {
                // Drop a small connected service before any built-in tool, and never a built-in tool for one.
                guard let drop = core.lastIndex(where: { !$0.server.isEmpty }) else {
                    return ToolShape(core: core, more: nil, coreCost: cost(core, budget), moreCost: 0, listed: [])
                }
                let server = core[drop].server
                core.removeAll { $0.server == server }
                continue
            }
            // Where every built-in tool is on, the one for the folders goes after all others that can be asked for.
            guard let drop = core.lastIndex(where: { budget.allBuiltIn && !always.contains($0.name) && $0.name != MailTools.folder }) ?? core.lastIndex(where: { !always.contains($0.name) }) else {
                guard named else { break }
                named = false; core = first
                continue
            }
            core.remove(at: drop)
        }
        // No tool can be added beside the smallest set: the set alone, without a way to ask for more.
        core = first
        while !core.isEmpty, cost(core, budget) + ToolRoom.margin(cost(core, budget), budget) > room { core.removeLast() }
        return ToolShape(core: core, more: nil, coreCost: cost(core, budget), moreCost: 0, listed: [])
    }

    private static func fitted(_ all: [Tool], _ budget: Budget, _ core: [Tool], _ leaving: Set<String>, _ room: Int, onlyNamed: Bool) -> ToolShape? {
        let names = Set(core.map(\.name)), rest = all.filter { !names.contains($0.name) && !leaving.contains($0.name) }
        let coreCost = cost(core, budget)
        // Nothing is left to ask for.
        if rest.isEmpty {
            return coreCost + ToolRoom.margin(coreCost, budget) <= room ? ToolShape(core: core, more: nil, coreCost: coreCost, moreCost: 0, listed: []) : nil
        }
        for named in onlyNamed ? [true] : [true, false] {
            let moreCost = Budget.tokens(MoreTools.spec(rest, budget.tier, named: named).encoded)
            let left = room - coreCost - moreCost - ToolRoom.margin(coreCost + moreCost, budget)
            let listed = rest.filter { cost([$0], budget) <= left }
            // Any of the app's own tools has to be one that can be added.
            guard !listed.isEmpty, rest.filter({ $0.server.isEmpty }).allSatisfy({ t in listed.contains { $0.name == t.name } }) else { continue }
            let more = MoreTools.spec(listed, budget.tier, named: named)
            return ToolShape(core: core, more: more, coreCost: coreCost, moreCost: Budget.tokens(more.encoded), listed: listed, named: named)
        }
        return nil
    }

    static func cost(_ tools: [Tool], _ budget: Budget) -> Int { tools.isEmpty ? 0 : tools.reduce(0) { $0 + $1.spec(budget.tier).encoded.count * 10 / 36 + 1 } }
}
