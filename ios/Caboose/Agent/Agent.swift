import Foundation

/// A call that waits for the user.
struct Approval: Identifiable, Equatable {
    enum Answer { case once, always, no, stopped }
    let id = UUID()
    let step: Step, summary: String
}

/// What the turn loop tells the screen.
enum AgentEvent {
    case text(String)
    /// The last bytes of the text were thinking and not a part of the answer.
    case unsay(Int)
    case steps([Step])
    case remembered(String)
    /// Tools the chat carries from now on.
    case added([String])
    case usage(Usage)
    case finished(model: String?, cut: String?)
}

/// The turn loop: stream the model, run its tools and ask first where needed, feed the results back.
struct Agent {
    let backend: ChatBackend
    let model: String, session: String, budget: Budget
    let tools: [Tool]
    /// The tools of servers this chat already carries.
    var extra: [String] = []
    let context: (@escaping @MainActor (UUID) -> Void) -> ToolContext
    /// Read at every call, because an answer to an earlier approval can change it.
    let level: (Tool) -> Permission
    let autoMode: () -> Bool
    let ask: (Approval) async -> Approval.Answer

    /// `front` is the system message, the history and the newest message with its tail. `mustSearch` holds the answer back until a search ran, and gives the words for one that the model left out.
    func run(_ front: [JSON], mustSearch: (() async -> String)? = nil, emit: (AgentEvent) -> Void) async throws {
        var messages = front
        var steps: [Step] = []
        let kit = ToolKit(tools, budget, extra: extra, whole: ToolKit.fits(tools, budget))
        if !kit.added.isEmpty { emit(.added(kit.added)) }
        var spec = kit.next()
        var owes = tools.contains { $0.name == "web_search" } ? mustSearch : nil
        var served: String?, finish: String?
        var spoke = false, answered = false, counted = false
        var round = 0, rounds = budget.rounds
        while round < rounds {
            round += 1
            var text = "", calls: [ToolCall] = []
            let spokeBefore = spoke
            let ask = ChatRequest(model: model, messages: messages, tools: spec, session: session, maxOut: budget.maxOut)
            do {
                for try await e in backend.chat(ask) {
                    switch e {
                    case .text(let t):
                        text += t
                        if owes == nil { if !t.allSatisfy(\.isWhitespace) { spoke = true }; emit(.text(t)) }
                    case .unsaid:
                        if owes == nil { emit(.unsay(text.utf8.count)) }
                        text = ""; spoke = spokeBefore
                    case .calls(let c): calls = c
                    case .done(let f, let m): finish = f; served = m ?? served
                    case .usage(let u): if !counted { counted = true; emit(.usage(u)) }
                    case .reasoning: break
                    }
                }
                try Task.checkCancellation()
            } catch let e as ServerError where e.kind == .refused && text.isEmpty {
                if e.tooLong { throw ServerError(kind: .refused, code: e.code, message: "This chat no longer fits \(model)'s window. Start a new chat or pick a model with a larger one.") }
                // A model that cannot take tools: once more without them.
                guard e.code == 400, !spec.isEmpty, !PhotoRefusal.told(e) else { throw e }
                spec = []; owes = nil; round -= 1
                continue
            }
            if let question = owes {
                owes = nil
                if calls.isEmpty {
                    // The model answered from memory, so the app makes the search it left out.
                    text = ""
                    calls = [ToolCall(id: "search_\(round)", name: "web_search", arguments: JSON.obj(("query", .string(await question()))).encoded)]
                    try Task.checkCancellation()
                } else if !text.isEmpty { spoke = true; emit(.text(text)) }
            }
            if calls.isEmpty {
                if !spoke && steps.isEmpty { throw ServerError(kind: .refused, message: Self.empty(finish)) }
                // A picture answers on its own. Other steps with no words after them still need some.
                answered = !text.isEmpty || steps.allSatisfy { $0.tool == "image_generate" && $0.state == .done }
                break
            }
            messages.append(.obj(("role", .string("assistant")), ("content", text.isEmpty ? .null : .string(text)), ("tool_calls", .array(calls.map(Prompt.call)))))
            for c in calls {
                if kit.takes(c.name) {
                    // What it adds is in the block of the next round. One such round in a turn is extra.
                    if kit.answers == 0 { rounds += 1 }
                    messages.append(Prompt.result(c.id, kit.answer(c.name, c.arguments)))
                    emit(.added(kit.added))
                    continue
                }
                let result = try await perform(c, kit.find(c.name), &steps, emit)
                messages.append(Prompt.result(c.id, Prompt.cap(result, budget.resultChars)))
            }
            if spoke { emit(.text("\n\n")) }
            if !spec.isEmpty { spec = kit.next() }
        }
        if !answered {
            let end = try await close(messages, spec, steps, emit)
            served = end.model ?? served; finish = end.finish
        }
        emit(.finished(model: served, cut: Self.cut(finish)))
    }

    /// The tools stay in this request, because they sit at the head of the prompt and the server would read the whole chat again without them.
    private func close(_ messages: [JSON], _ spec: [JSON], _ steps: [Step], _ emit: (AgentEvent) -> Void) async throws -> (finish: String?, model: String?) {
        var said = "", finish: String?, model: String?
        let ask = ChatRequest(model: self.model, messages: messages + [Prompt.message(.user, Prompt.closing)], tools: spec, toolChoice: "none", session: session, maxOut: budget.maxOut)
        do {
            for try await e in backend.chat(ask) {
                switch e {
                case .text(let t): emit(.text(t))
                case .unsaid: emit(.unsay(said.utf8.count))
                case .done(let f, let m): finish = f; model = m
                default: break
                }
                said.collect(e)
            }
            try Task.checkCancellation()
        } catch let e as ServerError where said.isEmpty {
            // A server that does not know `tool_choice`: once more without the tools.
            if e.code == 400, !spec.isEmpty { return try await close(messages, [], steps, emit) }
            emit(.text(Self.fallback(steps, e.message))); return (nil, nil)
        }
        if said.isEmpty { emit(.text(Self.fallback(steps, ""))) }
        return (finish, model)
    }

    /// Runs one call, after the user's answer where it needs one, and returns what the model reads.
    private func perform(_ c: ToolCall, _ tool: Tool?, _ steps: inout [Step], _ emit: (AgentEvent) -> Void) async throws -> String {
        var step = Step(id: c.id, tool: c.name, arguments: c.arguments)
        if let tool, !tool.server.isEmpty { step.title = tool.label }
        let at = steps.count
        steps.append(step)
        func show(_ s: Step) { steps[at] = s; emit(.steps(steps)) }
        func end(_ state: Step.State, _ words: String) { step.state = state; step.result = String(words.prefix(400)); show(step) }

        guard let tool, level(tool) != .off else { end(.failed, "Tool is not available."); return "Error: that tool is not available." }
        guard let args = Arguments(c.arguments) else { end(.failed, "Bad arguments."); return "Error: the arguments were not valid JSON." }
        if level(tool) == .ask {
            if autoMode() { step.decision = .auto } else {
                step.state = .waiting; show(step)
                switch await ask(Approval(step: step, summary: tool.ask(args))) {
                case .once: step.decision = .once
                case .always: step.decision = .always
                case .no: step.decision = .skipped; end(.skipped, "You said no."); return "The user said no. Do not try it again unless they ask."
                case .stopped: step.decision = .skipped; end(.skipped, "Stopped."); throw CancellationError()
                }
            }
        }
        step.state = .running; show(step)
        let start = Date.now
        var alarm: UUID?
        do {
            let result = try await tool.run(args, context { alarm = $0 })
            try Task.checkCancellation()
            step.seconds = Date.now.timeIntervalSince(start); step.alarm = alarm
            end(.done, result)
            if tool.name == "memory_save" { emit(.remembered(args.text("text"))) }
            return result
        } catch {
            try Task.checkCancellation()
            step.seconds = Date.now.timeIntervalSince(start)
            end(.failed, error.localizedDescription)
            return "Error: \(error.localizedDescription)"
        }
    }

    // MARK: Words for what went wrong

    static func cut(_ finish: String?) -> String? {
        switch finish {
        case "length": "The answer reached the length limit of this model."
        case "content_filter": "A filter on the server stopped the answer."
        default: nil
        }
    }
    static func empty(_ finish: String?) -> String {
        finish == "length" ? "The model reached its length limit before it wrote an answer." : cut(finish) ?? "The model sent an empty answer."
    }
    static func fallback(_ steps: [Step], _ why: String) -> String {
        func names(_ s: [Step]) -> String { s.map(\.label).reduce(into: [String]()) { if !$0.contains($1) { $0.append($1) } }.joined(separator: ", ") }
        let ok = steps.filter { $0.state == .done }, not = steps.filter { $0.state != .done }
        return "I stopped before I had an answer." + (ok.isEmpty ? "" : " These steps ran: \(names(ok)).") + (not.isEmpty ? "" : " These did not: \(names(not)).")
            + (why.isEmpty ? "" : " The server said: \(why)") + " Ask me to go on."
    }
}
