import Foundation

/// What a realtime session of a chat is sent once when it opens, and what its calls need. Nothing of it changes in the session.
struct RealtimeSetup {
    var config: RealtimeTalk.Config
    var url: URL, key: String, model: String
    var budget: Budget, tools: [Tool]
    /// The model reads pictures, so Look can stay with it.
    var sees: Bool
    /// Its one tool is `ask`, which hands a question to the chat model, see `Realtime.askTool`.
    var asks = false
}

/// A Live in realtime writes into its chat as a Live of the loop does: the person's words, the answer with its steps, and the sound.
extension ChatModel {
    /// The frozen prompt, the chat's tool block, its history and the rest for a session with `m`. The chat's own tools where the model takes
    /// tools and they fit, else the one tool `ask`. Nil only when the prompt alone leaves the model no room to talk, so that Live takes the loop.
    func realtimeSetup(_ m: ServerModel) async -> RealtimeSetup? {
        let s = app.settings.of(.chat), server = app.client(s)
        guard let url = Realtime.url(server.url, model: m.id) else { return nil }
        let budget = app.budget(of: m.id)
        let instructions = chat.map { !$0.system.isEmpty } == true ? sent : system("")
        let caps = app.caps(of: m.id)
        var tools: [Tool] = [], spec: [JSON] = []
        if m.tools != false, let offered = try? await offered(caps, (chat?.id ?? id).uuidString.lowercased()) {
            let kit = ToolKit.of(offered, budget, extra: carried)
            spec = kit.next().compactMap(Realtime.tool).filter { $0["name"]?.text != MoreTools.name }
            tools = kit.tools
        }
        // The answer needs room too, as much as one answer may take.
        let reserve = min(budget.maxOut, 4_096), own = !spec.isEmpty && !budget.overflows(Budget.tokens(instructions) + Budget.tokens(JSON.array(spec).encoded) + reserve)
        if !own { spec = [Realtime.askTool]; tools = [] }
        let fixed = Budget.tokens(instructions) + Budget.tokens(JSON.array(spec).encoded) + reserve
        guard !budget.overflows(fixed) else { return nil }
        var history = live.filter { ($0.role == .user || $0.role == .assistant) && $0.kind == .text && !$0.text.isBlank }.map { (role: $0.role == .user ? "user" : "assistant", text: $0.text) }
        var size = history.reduce(0) { $0 + Budget.tokens($1.text) + 4 }
        // The oldest go first. The summary of what went before them is in the prompt.
        while budget.overflows(fixed + size), let first = history.first { size -= Budget.tokens(first.text) + 4; history.removeFirst() }
        let hears = app.settings.of(.hear).url == s.url && app.does(.hear) ? app.model(.hear) : ""
        let config = RealtimeTalk.Config(instructions: instructions, tools: spec, history: history, maxRounds: budget.rounds, transcribe: hears.isEmpty ? nil : hears)
        return RealtimeSetup(config: config, url: url, key: server.key, model: m.id, budget: budget, tools: tools, sees: m.vision == true, asks: !own)
    }

    /// The tail of the context engine as a message of the person: the time, memories that fit, and the rest. `heard` is what they said last.
    func realtimeTail(_ heard: String, _ setup: RealtimeSetup) -> String {
        Prompt.tail(heard, system: setup.config.instructions, memories: temporary ? [] : app.memories.all.map(\.text), now: .now)
    }

    /// Runs one call of the session through the same gate as a call of a chat, and returns what the model reads.
    func realtimeRun(_ c: RealtimeTalk.Call, _ setup: RealtimeSetup, _ steps: inout [Step], heard: String = "") async -> String {
        if setup.asks, c.name == Realtime.ask { return await realtimeAsk(c, setup, &steps, heard: heard) }
        let tool = setup.tools.first { $0.name == c.name }, id = chat?.id ?? self.id, budget = setup.budget
        let agent = Agent(backend: app.chatBackend(of: setup.model), model: setup.model, session: id.uuidString.lowercased(), budget: budget, tools: setup.tools,
            context: { [unowned self] alarm in
                ToolContext(memories: temporary ? nil : app.memories, draw: { _, _ in throw ToolFault("Pictures are drawn in the chat, not in Live.") }, alarm: alarm,
                            search: { [app] in try await app.searching().text($0) }, room: budget.pageChars, calendarsOff: app.settings.calendarsOff, position: app.position, near: app.near,
                            chat: id, mail: temporary ? nil : app.mail.desk, mem: temporary ? nil : app.mem, audio: { [unowned self] in try await audio($0) })
            },
            level: { [app] in app.settings.level($0) }, autoMode: { [app] in app.settings.autoMode }, ask: { [unowned self] in await ask($0) })
        do {
            let r = try await agent.perform(ToolCall(id: c.id, name: c.name, arguments: c.arguments), tool, &steps) { [unowned self] e in
                if case .steps(let s) = e { self.steps = s }
                if case .remembered(let t) = e, !temporary { add(Entry(order: 0, role: .system, kind: .memory, text: t)) }
            }
            return Web.fenced(c.name, Prompt.cap(r, budget.resultChars), server: tool?.server ?? "")
        } catch {
            return "Error: the user stopped it."
        }
    }

    /// The chat model answers with every tool of the chat and the same gate. Its steps become the turn's own; what it made stays in the chat.
    private func realtimeAsk(_ c: RealtimeTalk.Call, _ setup: RealtimeSetup, _ steps: inout [Step], heard: String) async -> String {
        guard let question = Realtime.question(c.arguments) else { return "Error: say the question in the argument question." }
        let before = steps
        guard let got = await realtimeAsk(question, title: heard.isBlank ? question : heard, system: setup.config.instructions) else { return "Error: the chat model did not answer." }
        steps = before + got.steps
        self.steps = steps
        return got.words.isBlank ? "The chat model gave no answer in words. What it made is in the chat." : Prompt.cap(got.words, setup.budget.resultChars)
    }

    /// Writes one turn of the session into the chat. The first one makes the chat, with the prompt the session was sent.
    func realtimeKeep(_ t: RealtimeTalk.Turn, steps: [Step], _ setup: RealtimeSetup) {
        if chat == nil { begin(t.user, system: setup.config.instructions) }
        let asked = Entry(order: 0, role: .user, text: t.user)
        let done = t.calls.filter { $0.output != nil }
        if !done.isEmpty { asked.kept = KeptTurn(rounds: [KeptRound("", done.map { KeptCall(id: $0.id, name: $0.name, arguments: $0.arguments, result: Kept.result($0.name, $0.output ?? "")) })]) }
        add(asked)
        if !t.assistant.isEmpty || !steps.isEmpty {
            let e = Entry(order: 0, role: .assistant, text: t.assistant)
            e.steps = steps; e.model = setup.model; e.asked = setup.model
            add(e)
        }
        self.steps = []
    }

    /// Keeps the sound of the answers of a session as one card, in AAC as Read aloud keeps its own.
    func realtimeKeep(sound wave: GrowingWave) async {
        guard chat != nil, wave.bytes > 0 else { try? FileManager.default.removeItem(at: wave.url); return }
        let e = put(audio: AudioNote(title: RealtimeVoice.soundTitle))
        guard var n = e.audio else { return }
        n.file = wave.url.lastPathComponent; n.seconds = wave.seconds; e.audio = n
        try? store.context.save()
        let small = wave.url.deletingPathExtension().appendingPathExtension("m4a")
        do {
            try await AudioFiles.compress(wave.url, to: small)
            n.file = small.lastPathComponent; e.audio = n
            try? store.context.save()
            try? FileManager.default.removeItem(at: wave.url)
        } catch { try? FileManager.default.removeItem(at: small) }
    }
}
