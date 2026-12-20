import Foundation

/// What a chat template adds to a request with tools, beyond the app's estimate. Some templates wrap the tools in instructions of their own,
/// which weighs most where the window is smallest. It is learned for each server and model from the prompt tokens the server counted, see
/// `Learned.counted`, and until then a margin on the estimate stands in for it. See docs/design/small-windows.md.
nonisolated enum ToolRoom {
    /// What stands in before the first answer. A short block was measured up to 38% low, a block of all the app's tools 2% high or low, so a
    /// third of a short block and a sixteenth of a long one.
    static func margin(_ block: Int, all: Bool) -> Int { all ? block / 16 : block / 3 }
    /// The margin for the block a chat starts with: its own tools and `more_tools`.
    @MainActor static func margin(_ tools: [Tool], _ budget: Budget) -> Int { let s = ToolShape.of(tools, budget); return margin(s.coreCost + s.moreCost, all: false) }

    /// The larger of what was known and what this answer showed: a short chat shows the most, since the estimate errs high on long text.
    static func learn(_ prev: Int?, real: Int, est: Int) -> Int { max(prev ?? 0, real - est, 0) }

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
    /// Tools a small set keeps whatever the window.
    private static let always: Set = ["web_search", "memory_save"]
    /// Non-mutating built-in core used while tool support is unknown or unrestrained.
    private static let safeCore: Set = ["web_search", "web_fetch", "code_run", "memory_save", "memory_search", Cards.name, SkillTool.name]

    /// `leaving`: tools the chat carries from the start in any case, which `more_tools` does not name.
    static func of(_ all: [Tool], _ budget: Budget, leaving: Set<String> = []) -> ToolShape {
        if budget.emptyBase { return ToolShape(core: [], more: nil, coreCost: 0, moreCost: 0, listed: []) }
        let own = all.filter { $0.server.isEmpty }
        let first = budget.allBuiltIn ? own : own.filter { safeCore.contains($0.name) }
        let room = budget.toolTokens
        var core = first
        while true {
            if let s = fitted(all, budget, core, leaving, room) { return s }
            guard let drop = core.lastIndex(where: { !always.contains($0.name) }) else { break }
            core.remove(at: drop)
        }
        // No tool can be added beside the smallest set: the set alone, without a way to ask for more.
        core = first
        while !core.isEmpty, cost(core, budget) + ToolRoom.margin(cost(core, budget), all: false) > room { core.removeLast() }
        return ToolShape(core: core, more: nil, coreCost: cost(core, budget), moreCost: 0, listed: [])
    }

    private static func fitted(_ all: [Tool], _ budget: Budget, _ core: [Tool], _ leaving: Set<String>, _ room: Int) -> ToolShape? {
        let names = Set(core.map(\.name)), rest = all.filter { !names.contains($0.name) && !leaving.contains($0.name) }
        let coreCost = cost(core, budget)
        // Nothing is left to ask for.
        guard !rest.isEmpty else { return coreCost + ToolRoom.margin(coreCost, all: false) <= room ? ToolShape(core: core, more: nil, coreCost: coreCost, moreCost: 0, listed: []) : nil }
        for named in [true, false] {
            let moreCost = Budget.tokens(MoreTools.spec(rest, budget.tier, named: named).encoded)
            let left = room - coreCost - moreCost - ToolRoom.margin(coreCost + moreCost, all: false)
            let listed = rest.filter { cost([$0], budget) <= left }
            // Any of the app's own tools has to be one that can be added.
            guard !listed.isEmpty, rest.filter({ $0.server.isEmpty }).allSatisfy({ t in listed.contains { $0.name == t.name } }) else { continue }
            let more = MoreTools.spec(listed, budget.tier, named: named)
            return ToolShape(core: core, more: more, coreCost: coreCost, moreCost: Budget.tokens(more.encoded), listed: listed)
        }
        return nil
    }

    static func cost(_ tools: [Tool], _ budget: Budget) -> Int { tools.isEmpty ? 0 : tools.reduce(0) { $0 + $1.spec(budget.tier).encoded.count * 10 / 36 + 1 } }
}
