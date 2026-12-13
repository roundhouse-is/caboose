import SwiftUI
import SwiftData

/// One open chat: its thread, the answer that is being written and the approval that waits.
@Observable final class ChatModel: Identifiable {
    enum Mode { case text, search, image }
    let id = UUID()
    let app: AppModel
    let store: Store
    private(set) var chat: Chat?
    private(set) var entries: [Entry] = []

    var draft = ""
    var photo: Data?
    var mode = Mode.text
    /// One line over the message box, such as why a shared picture is not in it.
    var hint: String?
    /// Set when a Shortcut asked for Live. The screen of the chat takes it once.
    @ObservationIgnored var startsLive = false

    private(set) var work: Task<Void, Never>?
    private(set) var streaming = ""
    private(set) var steps: [Step] = []
    private(set) var approval: Approval?
    private(set) var drawing = false
    /// The model whose answer is on its way, when it was asked as another one.
    private(set) var asking: String?
    /// What an answer that has not begun waits for, when it is worth a line.
    private(set) var waitsFor: String?
    /// Read out once by VoiceOver when an answer is whole.
    private(set) var finished = 0
    @ObservationIgnored private var waiting: CheckedContinuation<Approval.Answer, Never>?
    @ObservationIgnored private var full = ""
    @ObservationIgnored private var rounds: [KeptRound] = []
    /// What this turn has cost so far.
    @ObservationIgnored private var meter = CostMeter()
    @ObservationIgnored private var flush: Task<Void, Never>?
    /// Live listens to the words as they come.
    @ObservationIgnored var heard: ((String) -> Void)?
    /// The words it heard in this turn were thinking.
    @ObservationIgnored var unheard: (() -> Void)?

    init(_ app: AppModel, store: Store? = nil, chat: Chat? = nil) {
        self.app = app; self.store = store ?? app.store; self.chat = chat
        entries = chat?.ordered ?? []
    }

    var temporary: Bool { store.temporary }
    var busy: Bool { work != nil }
    var title: String { temporary ? "Temporary" : chat?.title ?? "New chat" }
    var empty: Bool { entries.isEmpty && !busy }
    var canSend: Bool { !busy && (!draft.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty || (photo != nil && mode != .image)) }

    // MARK: Sending

    func send() {
        guard canSend else { return }
        let text = draft.trimmingCharacters(in: .whitespacesAndNewlines), mode = mode
        let file = mode == .image ? nil : photo.flatMap { try? store.keep($0, as: "jpg") }
        draft = ""; photo = nil; hint = nil; self.mode = .text
        submit(text, file: file, mode: mode)
    }

    func submit(_ text: String, file: String? = nil, mode: Mode = .text) {
        guard !busy else { return }
        begin(text.isEmpty && file != nil ? "Photo" : text)
        let e = Entry(order: 0, role: .user, text: text, file: file)
        e.search = mode == .search
        add(e)
        start(mode)
    }

    /// Drops everything after the newest question and answers it again.
    func regenerate() {
        // One that was added is asked for again in its place. The answer above it stays.
        if let another = entries.last?.another { return ask(another: another) }
        guard !busy, let at = entries.lastIndex(where: { $0.role == .user }) else { return }
        let old = Array(entries[(at + 1)...])
        let drew = old.contains { $0.kind == .picture } && !old.contains { $0.role == .assistant && $0.kind == .text }
        entries.removeSubrange((at + 1)...)
        // The new answer does not start from what the old one had found.
        entries[at].tail = ""; entries[at].kept = nil
        store.delete(old)
        try? store.context.save()
        start(drew ? .image : entries[at].search ? .search : .text)
    }

    /// Puts the newest question to `model` too, once. Its answer goes to the end, and the chat stays with its own model.
    func ask(another model: String) {
        guard !busy, let question = entries.last(where: { $0.role == .user }) else { return }
        let old = Array(entries.reversed().prefix { $0.another == model })
        entries.removeLast(old.count)
        store.delete(old)
        try? store.context.save()
        start(question.search ? .search : .text, another: model)
    }

    /// Writes the system prompt and the title. From here on the prompt of this chat does not change.
    private func begin(_ first: String) {
        guard chat == nil else { return }
        let new = Chat(title: chatTitle(first), system: system())
        store.context.insert(new)
        chat = new
    }
    private func system() -> String {
        let known = temporary ? [] : app.memories.all.prefix(app.budget.memories).map(\.text).reversed()
        return Prompt.system(
            tier: app.budget.tier, temporary: temporary, roundhouse: app.list?.roundhouse ?? true,
            instructions: app.settings.instructions, memories: Array(known), now: .now)
    }

    private func add(_ e: Entry) {
        e.order = (entries.last?.order ?? -1) + 1
        e.another = asking
        store.context.insert(e)
        e.chat = chat
        chat?.updated = .now
        entries.append(e)
        try? store.context.save()
    }

    private func start(_ mode: Mode, another: String? = nil) {
        streaming = ""; full = ""; steps = []; rounds = []; hint = nil; asking = another
        let meter = CostMeter()
        self.meter = meter
        work = Task {
            // Leaving the app ends an answer unless iOS is asked for a little more time.
            let grace = UIApplication.shared.beginBackgroundTask { self.stop() }
            await CostMeter.$current.withValue(meter) { mode == .image ? await drawOnly() : await answer(search: mode == .search) }
            UIApplication.shared.endBackgroundTask(grace)
            flush?.cancel(); flush = nil
            streaming = ""; full = ""; steps = []; drawing = false; asking = nil
            work = nil
            finished += 1
        }
    }

    func stop() { work?.cancel() }
    func wait() async { await work?.value }

    private func answer(search: Bool) async {
        guard let chat else { return }
        var served: String?, why: String?, service: ServiceFault?
        let another = asking, model = another ?? app.model(.chat), caps = app.caps(of: model)
        let at = entries.lastIndex { $0.role == .user } ?? 0, above = entries[at...].dropFirst().filter { $0.kind == .text && !$0.text.isEmpty }
        do {
            if model.isEmpty { throw Job.chat.unnamed }
            let before = app.budget.tier
            try await app.startModel(model) { waitsFor = $0 }
            let budget = app.budget(of: model)
            // Nothing of this chat was sent yet, so its prompt may still follow the window that the model got just now.
            if entries.count == 1, budget.tier != before { chat.system = system() }
            try Task.checkCancellation()
            let asked = entries.last { $0.role == .user }, question = asked?.text ?? ""
            let id = chat.id.uuidString.lowercased()
            let others = caps.tools ? try await app.connections.offered(id).filter { app.settings.level($0) != .off } : []
            let tools = Tools.offered(caps, app.settings.level, temporary: temporary) + others
            let searches = search && tools.contains { $0.name == "web_search" }
            // A question that has an answer is asked again as it was.
            if above.isEmpty {
                let tail = Prompt.tail(question, system: chat.system, memories: temporary ? [] : app.memories.all.map(\.text), now: .now)
                asked?.tail = tail + (searches ? Prompt.searchHint : "")
            }
            if another == nil { fitKept() }
            let turns = another == nil ? entries.compactMap(\.turn) : self.turns(to: at, budget)
            let calls = !tools.isEmpty && !app.plain(model) && turns.contains { $0.kept != nil }
            func front(_ photos: Bool, _ calls: Bool) -> [JSON] {
                [Prompt.message(.system, chat.system)] + Prompt.replay(turns, calls: calls) { [store] file in photos ? store.data(file)?.base64EncodedString() : nil }
            }
            let searching = app.searching()
            let agent = Agent(
                backend: app.chatBackend(of: model), model: model, session: another == nil ? id : "\(id).think", budget: budget, tools: tools, extra: chat.carries.split(separator: ",").map(String.init), once: another != nil,
                context: { [unowned self] alarm in ToolContext(memories: temporary ? nil : app.memories, draw: { try await self.draw($0) }, alarm: alarm, search: { try await searching.text($0) }, room: budget.pageChars,
                        chats: { [store] in try await PastChats.run($0, $1, $2, in: store.container, not: chat.id, room: min(budget.resultChars, 4_000)) }, calendarsOff: app.settings.calendarsOff) },
                level: { [app] in app.settings.level($0) }, autoMode: { [app] in app.settings.autoMode }, ask: { [unowned self] in await ask($0) })
            func run(photos: Bool) async throws { try await agent.run(front(photos, calls), plain: calls ? front(photos, false) : nil, mustSearch: searches ? { [unowned self] in await query(model) } : nil) { e in
                // Everything but this comes after the server has read the prompt.
                if case .added = e {} else { app.connections.tools.sent(id) }
                switch e {
                case .text(let t): say(t)
                case .unsay(let n): full.takeBack(n); streaming = full; unheard?()
                case .steps(let s): steps = s
                case .rounds(let r): if another == nil { rounds = r }
                case .plain(let e): if e.tooLong { if another == nil { entries.forEach { $0.kept = nil } } } else { app.refusedCalls(model, e.code) }
                case .remembered(let t): remembered.append(t)
                case .added(let names) where another == nil:
                    let had = chat.carries.split(separator: ",").map(String.init)
                    chat.carries = (had + names.filter { !had.contains($0) }).joined(separator: ",")
                case .added: break
                case .usage(let u): if !temporary { app.last = LastTurn(model: model, usage: u, tools: tools.count) }
                case .finished(let m, let cut): served = m; why = cut
                }
            } }
            do { try await run(photos: caps.vision) } catch let e as ServerError where caps.vision && full.isEmpty && steps.isEmpty && PhotoRefusal.told(e) && entries.contains(where: { $0.role == .user && $0.file != nil }) {
                app.refusedPhoto(model)
                if entries.last(where: { $0.role == .user })?.file != nil { throw ServerError(kind: .refused, code: e.code, message: another != nil ? "It cannot read photos." : "This model could not read the photo. Pick another chat model in Settings and try again.") }
                // Only an older message has a photo, so the chat goes on without it.
                try await run(photos: false)
            }
        } catch is CancellationError {
            for i in steps.indices where steps[i].state == .running || steps[i].state == .waiting { steps[i].state = .skipped; steps[i].result = "Stopped." }
        } catch {
            if (error as? ServerError)?.kind == .unreachable { app.connections.tools.offline() }
            why = error.told(Self.unknown); service = (error as? ServerError)?.service
        }
        // However the turn ended: what it found is there for the next question.
        if !rounds.isEmpty { entries.last { $0.role == .user }?.kept = KeptTurn(rounds: rounds) }
        let words = full.trimmingCharacters(in: .whitespacesAndNewlines)
        if let another, let reason = why {
            let stands = above.isEmpty ? "" : " Your first answer stands."
            why = reason + stands
            // Nothing came, so nothing is added to the chat.
            if words.isEmpty, steps.isEmpty { hint = (service == nil ? "\(another) did not answer. " : "Asked \(another). ") + reason + stands; why = nil }
        }
        if !words.isEmpty || !steps.isEmpty {
            let e = Entry(order: 0, role: .assistant, text: words)
            e.steps = steps; e.model = served; e.asked = model; e.cost = meter.total
            add(e)
        }
        remembered.forEach { add(Entry(order: 0, role: .system, kind: .memory, text: $0)) }
        remembered = []
        if let why { fault(why, cut: !words.isEmpty, service, asked: model) }
    }
    @ObservationIgnored private var remembered: [String] = []

    /// The chat up to the question at `at`, for another model. What tools said earlier is cut to the window of that model, for this one time,
    /// and it finds out for itself what the first one had found for this question.
    private func turns(to at: Int, _ budget: Budget) -> [Turn] {
        var turns = entries[...at].compactMap(\.turn)
        turns[turns.count - 1].kept = nil
        let with = turns.indices.filter { turns[$0].kept != nil }, kept = with.compactMap { turns[$0].kept }
        let size = kept.reduce(Budget.tokens(chat?.system ?? "")) { $0 + $1.tokens } + turns.reduce(0) { $0 + Budget.tokens($1.text) }
        for (i, now) in zip(with, KeptTurn.fitted(kept, budget, full: size > budget.full)) { turns[i].kept = now }
        return turns
    }

    /// Cuts what tools said to its share of the window, and to the newest turn when the chat is full.
    private func fitKept() {
        let with = entries.filter { $0.keptData != nil }, turns = with.compactMap(\.kept), budget = app.budget
        guard !turns.isEmpty, with.count == turns.count else { return }
        let size = turns.reduce(Budget.tokens(chat?.system ?? "")) { $0 + $1.tokens } + entries.reduce(0) { $0 + Budget.tokens($1.text) }
        for (e, now) in zip(with, zip(turns, KeptTurn.fitted(turns, budget, full: size > budget.full))) where now.0 != now.1 { e.kept = now.1 }
    }

    /// What to search for when the model did not say. A first message says it all. A later one may lean on those before it, so the model writes it out.
    private func query(_ model: String) async -> String {
        let texts = entries.filter { $0.role == .user }.map(\.text), last = String((texts.last ?? "").prefix(SearchCheck.most))
        guard texts.count > 1, let chat else { return last }
        let said = await app.server.ask(model, SearchCheck.write, texts.suffix(4).map { "- \($0.prefix(400))" }.joined(separator: "\n"), session: "\(chat.id.uuidString.lowercased()).query", seconds: 6)
        let tidy = SearchCheck.tidy(said ?? "")
        return tidy.isEmpty ? last : tidy
    }
    /// A text answer to a Search message that no finished search stands behind.
    func unsearched(_ e: Entry) -> Bool {
        guard e.role == .assistant, e.kind == .text, !e.text.isEmpty, let at = entries.firstIndex(of: e),
              entries[..<at].last(where: { $0.role == .user })?.search == true else { return false }
        return !SearchCheck.searched(e.steps)
    }

    private static let unknown = "Something went wrong. Try again."
    private func fault(_ why: String, cut: Bool, _ reason: ServiceFault? = nil, asked: String? = nil) {
        let e = Entry(order: 0, role: .system, kind: .fault, text: why)
        e.cut = cut; e.reason = reason?.rawValue; e.asked = asked
        add(e)
    }

    /// The text on screen follows at most twenty times a second, so a fast model does not lay the thread out for every token.
    private func say(_ t: String) {
        full += t
        heard?(t)
        guard flush == nil else { return }
        flush = Task {
            try? await Task.sleep(for: .milliseconds(50))
            guard !Task.isCancelled else { return }
            streaming = full; flush = nil
        }
    }

    // MARK: Pictures

    private func draw(_ prompt: String) async throws -> String {
        drawing = true
        defer { drawing = false }
        let model = app.model(.images)
        let data = try await app.server.image(prompt, model: model)
        try Task.checkCancellation()
        let e = Entry(order: 0, role: .assistant, kind: .picture, text: prompt, file: try store.keep(data, as: data.starts(with: [0xFF, 0xD8]) ? "jpg" : "png"))
        e.model = model
        add(e)
        return entries.contains { $0.role == .user && $0.file != nil } ? Pictures.told : "The image was created and shown to the user."
    }
    /// The question that `e` answers came with a photo, so a picture here may be taken for that photo changed. Without `e` it is the newest one.
    func hadPhoto(_ e: Entry? = nil) -> Bool {
        let at = e.flatMap { entries.firstIndex(of: $0) } ?? entries.endIndex
        return entries[..<at].last { $0.role == .user }?.file != nil
    }

    private func drawOnly() async {
        do {
            _ = try await draw(entries.last { $0.role == .user }?.text ?? "")
            if let e = entries.last(where: { $0.kind == .picture }) { e.cost = meter.total; try? store.context.save() }
        } catch is CancellationError {} catch { fault(error.told(Self.unknown), cut: false, (error as? ServerError)?.service) }
    }

    // MARK: Approvals

    private func ask(_ a: Approval) async -> Approval.Answer {
        await withTaskCancellationHandler {
            await withCheckedContinuation { c in
                if Task.isCancelled { c.resume(returning: .stopped) } else { waiting = c; approval = a }
            }
        } onCancel: { Task { @MainActor in self.resolve(.stopped) } }
    }

    func resolve(_ answer: Approval.Answer) {
        guard let waiting, let approval else { return }
        if answer == .always { app.settings.levels[approval.step.tool] = .auto }
        self.waiting = nil; self.approval = nil
        waiting.resume(returning: answer)
    }

    func undoMemory(_ e: Entry) {
        app.memories.forget(e.text)
        entries.removeAll { $0.id == e.id }
        store.delete([e])
        try? store.context.save()
    }

    /// A temporary chat is gone with this.
    func close() { resolve(.stopped); stop(); store.discard() }
}
