import Foundation

/// What a realtime session of a chat is sent once when it opens, and what its calls need. Nothing of it changes in the session.
struct RealtimeSetup {
    var config: RealtimeTalk.Config
    /// The frozen system prompt of the chat, without the line for this session's instructions.
    var system: String
    var url: URL, key: String, model: String
    var serverURL: String
    var budget: Budget
    /// The model reads pictures, so Look can stay with it.
    var sees: Bool
}

/// A Live in realtime writes into its chat as a Live of the loop does: the person's words, the answer with its steps, and the sound.
extension ChatModel {
    /// The frozen prompt, its history and the rest for a session with `m`. The voice model talks and the chat model acts: every session gets the
    /// one tool `ask`, which hands a question to the chat model with the chat's tools and approvals, whatever the voice model could take. Nil
    /// only when the prompt leaves the model no room to talk, so that Live takes the loop.
    func realtimeSetup(_ m: ServerModel, on routeServer: ModelServer? = nil) async -> RealtimeSetup? {
        let s = routeServer ?? app.settings.of(.live), server = app.client(s)
        guard let url = Realtime.endpoint(server.url, path: server.realtimePath, model: m.id) else { return nil }
        let budget = app.budget(of: m.id, on: s)
        let system = chat.map { !$0.system.isEmpty } == true ? sent : system("")
        // A session hears a message only after it was sent, so nothing can be matched to it. What is not in the frozen prompt goes beside it once.
        let mems = temporary || app.mem.active && !(chat.map(app.mem.sync.offline) ?? false)
        let instructions = LiveText.inSession(system + (mems ? "" : app.about.beside(start: system, ends: live.map(\.tail).joined(separator: "\n"), room: budget.memories)))
        let spec = [Realtime.askTool]
        // The answer needs room too, as much as one answer may take.
        let reserve = min(budget.maxOut, 4_096)
        let fixed = Budget.tokens(instructions) + Budget.tokens(JSON.array(spec).encoded) + reserve
        guard !budget.overflows(fixed) else { return nil }
        // The date stands before the person's words only, so that the model does not learn to say one.
        var history = live.filter { ($0.role == .user || $0.role == .assistant) && $0.kind == .text && !$0.text.isBlank }
            .map { (role: $0.role == .user ? "user" : "assistant", text: ($0.role == .user ? Prompt.saidOn($0.created) : "") + LiveText.shown($0.text)) }
        var size = history.reduce(0) { $0 + Budget.tokens($1.text) + 4 }
        // The oldest go first. The summary of what went before them is in the prompt.
        while budget.overflows(fixed + size), let first = history.first { size -= Budget.tokens(first.text) + 4; history.removeFirst() }
        let hears = app.settings.of(.hear).url == s.url && app.does(.hear) ? app.model(.hear) : ""
        let config = RealtimeTalk.Config(instructions: instructions, tools: spec, history: history, maxRounds: budget.rounds, transcribe: hears.isEmpty ? nil : hears)
        return RealtimeSetup(config: config, system: system, url: url, key: server.key, model: m.id, serverURL: s.url, budget: budget, sees: m.vision == true)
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
        let title = heard.isBlank ? question : heard
        let made = await Unasked.$now.withValue(c.person.map(Unasked.init)) { await LiveText.$own.withValue(heard) { await LiveText.$retold.withValue(true) { await realtimeAsk(question, title: title, system: setup.system) } } }
        guard let got = made else { return "Error: the chat model did not answer." }
        steps = before + got.steps
        self.steps = steps
        return got.words.isBlank ? "The chat model gave no answer in words. What it made is in the chat." : Self.withDone(Prompt.cap(got.words, setup.budget.resultChars), got.steps)
    }

    /// The answer and what the tools really set, sent or changed. After "I set a reminder" alone a voice model told of six days that only its own question had.
    static func withDone(_ answer: String, _ steps: [Step]) -> String {
        let done = DoneCheck.earlier(steps)
        let lines = Set(answer.split(separator: "\n"))
        return done.split(separator: "\n").allSatisfy(lines.contains) ? answer : answer + "\n" + done
    }

    /// The answer as the app says it itself, without a session: what the tools did is on the card, and only the voice model needs it in words.
    static func aloud(_ answer: String, _ steps: [Step]) -> String {
        let done = Set(DoneCheck.earlier(steps).split(separator: "\n")), said = answer.hasPrefix("Error: ") ? String(answer.dropFirst(7)) : answer
        let left = said.split(separator: "\n", omittingEmptySubsequences: false).filter { $0.isEmpty || !done.contains($0) }.joined(separator: "\n")
        return left.isBlank ? said : left
    }

    /// What the person meant with `said`, spoken while `asked` was worked on. Both ways of Live ask it here.
    func liveMeant(_ asked: String, _ said: String) async -> Meant {
        await RealtimeMeant.ask(asked, said) { await app.decide($0, $1, seconds: $2) } word: { await liveWord($0, $1, $2) }
    }
    func liveWord(_ question: String, _ data: String, _ seconds: Double) async -> DecideWord? {
        let chats = app.settings.of(.chat)
        return await app.client(chats).decideWord(app.states[chats.url].list?.helper ?? app.model(.chat), question: question, data: data, seconds: seconds)
    }

    /// Writes one turn of the session into the chat. The first one makes the chat, with the prompt the session was sent. Returns the
    /// person's words, for words that are written down only after it. One turn at a time, see `RealtimeVoice.save`.
    @discardableResult func realtimeKeep(_ t: RealtimeTalk.Turn, steps: [Step], _ setup: RealtimeSetup) async -> Entry? {
        if chat == nil { begin(t.user, system: setup.system) }
        let asked = Entry(order: 0, role: .user, text: t.user)
        let done = t.calls.filter { $0.output != nil }
        if !done.isEmpty { asked.kept = KeptTurn(rounds: [KeptRound("", done.map { KeptCall(id: $0.id, name: $0.name, arguments: $0.arguments, result: Kept.result($0.name, $0.output ?? "")) })]) }
        add(asked)
        if !t.assistant.isEmpty || !steps.isEmpty {
            // It was only heard so far. Its links are judged like those of a written answer, before it is saved.
            // What the chat model answered is judged already, by what its tools said.
            let said = await AnswerLinks.of(t.app ? Self.aloud(t.assistant, steps) : t.assistant) { await self.foundLinks(now: steps, read: done.compactMap(\.output)) }
            let e = Entry(order: 0, role: .assistant, text: said)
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
}
