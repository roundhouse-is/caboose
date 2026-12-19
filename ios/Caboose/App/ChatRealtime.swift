import Foundation

/// What a realtime session of a chat is sent once when it opens, and what its calls need. Nothing of it changes in the session.
struct RealtimeSetup {
    var config: RealtimeTalk.Config
    /// The frozen system prompt of the chat, without the line for this session's instructions.
    var system: String
    var url: URL, key: String, model: String
    var budget: Budget
    /// The model reads pictures, so Look can stay with it.
    var sees: Bool
}

/// A Live in realtime writes into its chat as a Live of the loop does: the person's words, the answer with its steps, and the sound.
extension ChatModel {
    /// The frozen prompt, its history and the rest for a session with `m`. The voice model talks and the chat model acts: every session gets the
    /// one tool `ask`, which hands a question to the chat model with the chat's tools and approvals, whatever the voice model could take. Nil
    /// only when the prompt leaves the model no room to talk, so that Live takes the loop.
    func realtimeSetup(_ m: ServerModel) async -> RealtimeSetup? {
        let s = app.settings.of(.chat), server = app.client(s)
        guard let url = Realtime.endpoint(server.url, path: server.realtimePath, model: m.id) else { return nil }
        let budget = app.budget(of: m.id)
        let system = chat.map { !$0.system.isEmpty } == true ? sent : system("")
        let instructions = LiveText.inSession(system)
        let spec = [Realtime.askTool]
        // The answer needs room too, as much as one answer may take.
        let reserve = min(budget.maxOut, 4_096)
        let fixed = Budget.tokens(instructions) + Budget.tokens(JSON.array(spec).encoded) + reserve
        guard !budget.overflows(fixed) else { return nil }
        var history = live.filter { ($0.role == .user || $0.role == .assistant) && $0.kind == .text && !$0.text.isBlank }.map { (role: $0.role == .user ? "user" : "assistant", text: LiveText.shown($0.text)) }
        var size = history.reduce(0) { $0 + Budget.tokens($1.text) + 4 }
        // The oldest go first. The summary of what went before them is in the prompt.
        while budget.overflows(fixed + size), let first = history.first { size -= Budget.tokens(first.text) + 4; history.removeFirst() }
        let hears = app.settings.of(.hear).url == s.url && app.does(.hear) ? app.model(.hear) : ""
        let config = RealtimeTalk.Config(instructions: instructions, tools: spec, history: history, maxRounds: budget.rounds, transcribe: hears.isEmpty ? nil : hears)
        return RealtimeSetup(config: config, system: system, url: url, key: server.key, model: m.id, budget: budget, sees: m.vision == true)
    }

    /// Runs one call of the session: `ask`, also where the model wrote it into its words, or the line that it is the only tool.
    func realtimeRun(_ c: RealtimeTalk.Call, _ setup: RealtimeSetup, _ steps: inout [Step], heard: String = "") async -> String {
        let asks = c.name == Realtime.ask || c.written && String(c.name.lowercased().filter { $0.isLetter || $0.isNumber }) == Realtime.ask
        return asks ? await realtimeAsk(c, setup, &steps, heard: heard) : Realtime.onlyAsk
    }

    /// The chat model answers with every tool of the chat and the same gate. Its steps become the turn's own; what it made stays in the chat.
    private func realtimeAsk(_ c: RealtimeTalk.Call, _ setup: RealtimeSetup, _ steps: inout [Step], heard: String) async -> String {
        guard let question = Realtime.question(c.arguments) else { return "Error: say the question in the argument question." }
        let before = steps
        guard let got = await realtimeAsk(question, title: heard.isBlank ? question : heard, system: setup.system) else { return "Error: the chat model did not answer." }
        steps = before + got.steps
        self.steps = steps
        return got.words.isBlank ? "The chat model gave no answer in words. What it made is in the chat." : Prompt.cap(got.words, setup.budget.resultChars)
    }

    /// Writes one turn of the session into the chat. The first one makes the chat, with the prompt the session was sent. Returns the
    /// person's words, for words that are written down only after it.
    @discardableResult func realtimeKeep(_ t: RealtimeTalk.Turn, steps: [Step], _ setup: RealtimeSetup) -> Entry? {
        if chat == nil { begin(t.user, system: setup.system) }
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
        return asked
    }

    /// What the person said in a saved turn came after it was saved.
    func realtimeReheard(_ e: Entry, _ user: String) {
        e.text = user
        try? store.context.save()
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
