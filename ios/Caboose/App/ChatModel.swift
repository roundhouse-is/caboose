import SwiftUI
import SwiftData

/// One open chat: its thread, the answer that is being written and the approval that waits.
@Observable final class ChatModel: Identifiable {
    enum Mode: String { case text, search, image, research }
    let id = UUID()
    let app: AppModel
    let store: Store
    private(set) var chat: Chat?
    private(set) var entries: [Entry] = []

    var draft = "" { didSet { saveDraft() } }
    /// The part of an answer that the next message is about. A picture is drawn from the words alone.
    var part = ""
    /// The folder that this chat is about, from **Ask about this** on its page. See `FolderChats`.
    var about: UUID? { didSet { if let id = chat?.id, !temporary { FolderChats.mark(id, about, app.links) }; if about != oldValue, draftSlot != nil { saveDraft(immediate: true) } } }
    /// When the answer that is being written began.
    @ObservationIgnored var began: Date?
    /// The folder whose page this chat is a question from, see docs/design/folder-work.md. Its context is only the folder card and itself.
    var exchange: UUID?
    /// Of Your people: whose page the question was begun on. 0 for none.
    var person = 0
    /// The person whose private notes it was begun from, see `PrivateNotes`. 0 for any other chat.
    var secret = 0
    /// What goes with the next message, see `attach`.
    var photos: [Data] = [] { didSet { saveDraft() } }
    /// Of several pictures for a change only the one that is changed goes with the next drawing.
    private var single = false
    /// The photo that was picked as the one to change, for Make a picture, by its place in `photos`.
    var turned: Int? { didSet { saveDraft() } }
    private(set) var files = FileDrafts() { didSet { files.onChange = { [weak self] in self?.saveDraft() } } }
    /// How many pictures the next message with Make a picture asks for.
    var many = 1
    var mode = Mode.text { didSet { saveDraft() } }
    /// The draft folder this chat reads from and writes to. Nil for temporary, scheduled or non-interactive chats.
    private(set) var draftSlot: String?
    @ObservationIgnored private var batchingDraft = false
    /// One line over the message box, such as why a shared picture is not in it.
    var hint: String?
    /// Set when a Shortcut asked for Live. The screen of the chat takes it once.
    @ObservationIgnored var startsLive = false
    /// Where Live was opened from when `startsLive` opens it.
    @ObservationIgnored var liveOrigin: LiveOrigin = .chat
    /// Opens with the keyboard up.
    @ObservationIgnored var startsTyping = false
    /// Live that is on in this chat. Its sound keeps Caboose running, so nothing here has to ask iOS for time.
    @ObservationIgnored weak var talking: LiveModel?
    /// The picture of the camera that goes with the question of this turn. It is in no file, and no later turn sends it again.
    @ObservationIgnored private var seeing: Data?
    /// The turn now is a spoken Live turn of the loop.
    @ObservationIgnored private var spokenTurn = false
    /// The server has read the question of this turn.
    @ObservationIgnored var reached: (() -> Void)?
    /// The browser of the reply that uses the browser. Kept while the chat is open, so the panel can show its page.
    private(set) var browserTask: BrowserTask?
    /// Distinguishes one reply from the next for quiet reads.
    @ObservationIgnored private var replyToken = UUID()

    private(set) var work: Task<Void, Never>?
    private(set) var streaming = ""
    /// What was on screen of the answer when its last step came.
    private(set) var atStep: String?
    var steps: [Step] = [] { didSet { talking?.cards.stepped(steps); talking?.rich.stepped(steps, drawing: drawing) } }
    /// Monotonic turn id synced with `LiveRichState` so late results from stopped or superseded turns stay in chat only.
    private(set) var richTurn = 0
    /// What the app looked up in files before the model began.
    private(set) var looked: [Step] = []
    /// The cards of the answer that is being written, as they are kept.
    private(set) var cards: [String] = []
    /// The documents that the answer is writing.
    private(set) var papers: [DocLive] = []
    /// The document on the screen.
    var reading: Reading?
    private(set) var approval: Approval?
    private(set) var approvalAt: Date?
    /// What is going on while a picture is made, and what the server cannot do with the photo.
    private(set) var drawing: String?
    private(set) var drawNote: String?
    /// The model whose answer is on its way, when it was asked as another one.
    private(set) var asking: String?
    /// The server it was asked on, when that is not the one of the chats.
    private(set) var askingAt: ModelServer?
    /// What an answer that has not begun waits for, when it is worth a line.
    private(set) var waitsFor: String?
    /// The server has sent nothing for a while, see `Silence`.
    private(set) var quiet = false
    /// The photos that another app shared, when nothing but photos and PDFs came. They may be a paper, and then one tap shows its card.
    var shared: [Data]?
    /// One web link from a shared text, offered as Watch its price or Check this listing until tapped or the person types.
    var sharedLink: String?
    /// What is being done with a bill or a letter, see `BillDesk`.
    var scanning: String?
    @ObservationIgnored var scan: Task<Void, Never>?
    /// Read out once by VoiceOver when an answer is whole.
    private(set) var finished = 0
    @ObservationIgnored private(set) var stopped = false
    /// What a scheduled run may use, while one is answered in this chat.
    struct Run {
        var title: String, tools: [String]?
        /// Asked while an approval waits. True when nobody can answer now, so the run has to end and go on later.
        var leaves: (UUID) -> Bool
        /// It goes on after iOS ended it. What it did before is not known here, so it gets no other try.
        var resumed = false
    }
    @ObservationIgnored var run: Run?
    /// What ended the turn may be over by itself, such as a server that is away.
    @ObservationIgnored private(set) var passes = false
    /// The answer of the run only asks.
    @ObservationIgnored private(set) var asks = false
    /// The answer may have words of a folder under the lock, so a notice, which can be read on a locked phone, does not repeat it.
    var toldHealth: Bool { app.lock.isEnabled && entries.contains { $0.steps.contains { $0.health == true } } }
    /// The run has left a question on the card of a job at the computer.
    @ObservationIgnored private(set) var cardWaits = false
    /// The words of the turn that has just ended, unless somebody stopped it or it failed.
    var answer: Entry? { stopped ? nil : entries.last { !$0.beside }.flatMap { $0.role == .assistant && $0.kind == .text && !$0.text.isEmpty ? $0 : nil } }
    @ObservationIgnored private var waiting: CheckedContinuation<Approval.Answer, Never>?
    @ObservationIgnored var doctorStarts: [UUID: CheckedContinuation<DoctorDecision?, Never>] = [:]
    @ObservationIgnored var doctorRuns: [UUID: Task<DoctorDesk.Status, Never>] = [:]
    @ObservationIgnored private var full = ""
    @ObservationIgnored private(set) var rounds: [KeptRound] = []
    /// The first step of the newest round, see `HalfTurn`.
    @ObservationIgnored private var roundAt = 0
    /// The step that is done again by a tap, see `doAgain`.
    @ObservationIgnored private var redo: (step: Step, entry: Entry)?
    /// The reasoning_content of the answer, kept with the rounds.
    @ObservationIgnored private var thought = ""
    /// What this turn has cost so far.
    @ObservationIgnored private var meter = CostMeter()
    @ObservationIgnored private var flush: Task<Void, Never>?
    /// Live listens to the words as they come.
    @ObservationIgnored var heard: ((String) -> Void)?
    /// The words it heard in this turn were thinking.
    @ObservationIgnored var unheard: (() -> Void)?
    /// The words that come may have to be taken back, so they are spoken once all are there. False: they can be spoken as they come.
    @ObservationIgnored var waits: ((Bool) -> Void)?

    /// The picture of a message, or a document, that was deleted and can still be brought back.
    let removal: Removal<Filed>
    /// The message that stands on the screen first, instead of the newest.
    @ObservationIgnored var place: UUID?
    /// Form card to push straight onto `router.path` once reading finishes.
    var openForm: UUID?
    /// Active non-blocking form translation task and progress.
    @ObservationIgnored var formTranslateTask: Task<Void, Never>?
    /// Copy/share warning state for Wave 2 UI in temporary chats.
    let residue = TemporaryResidueState()
    var formTranslatingEntryId: UUID?
    var formProgress: FormTranslateProgress?
    /// Injectable on-device translator for forms (Apple Translation in production, fake in unit tests).
    @ObservationIgnored var formTranslator: any FormOnDeviceTranslating = AppleFormTranslator()
    /// In-memory per-chat privacy overrides for a temporary chat (#479, #483). Never persisted.
    var tempPrivacy: TempPrivacyState
    /// Captured at chat creation so changing Private mode never mutates already-open or saved ordinary chats.
    private let initialEphemeral: Bool
    /// RAM-only placeholder mapping for this chat (#480). Never written to disk, logs, or backups.
    @ObservationIgnored let redactionVault = RedactionVault()
    /// The messages that were read for Your people or still are, see `peopleTail`.
    @ObservationIgnored var peopleReads: [UUID: Task<PeopleRead, Never>] = [:]
    /// How many of them still are.
    @ObservationIgnored var readsPeople = 0

    init(_ app: AppModel, store: Store? = nil, chat: Chat? = nil) {
        let store = store ?? app.store
        self.app = app; self.store = store; self.chat = chat
        let isNew = chat == nil
        var initialPrivacy = TempPrivacyState.defaults(webSearch: app.settings.tempWebSearch)
        if !store.temporary {
            initialPrivacy.redactText = isNew && app.settings.defaultRedactNewChats
        }
        self.tempPrivacy = initialPrivacy
        self.initialEphemeral = !store.temporary && isNew && app.settings.privateMode
        removal = Removal { store.delete($0) }
        entries = chat?.ordered ?? []
        about = FolderChats.of(chat?.id, app.links)
        exchange = chat?.folder; secret = chat?.person ?? 0; person = secret
        queue = chat?.waiting.sorted { $0.typed < $1.typed } ?? []
        files.onChange = { [weak self] in self?.saveDraft() }
        app.research.opened(self)
    }

    var effectiveTempPrivacy: TempPrivacyState {
        tempPrivacy.effective(localModelAvailable: app.onDeviceModelAvailable())
    }

    var isEphemeral: Bool { temporary || initialEphemeral }

    private var redactsOutgoingText: Bool {
        effectiveTempPrivacy.redactText
    }

    /// Glance status line for the temporary chat header (#478, #479).
    var tempStatusLine: String {
        let provider = app.settings.search == .builtIn ? "" : app.settings.search.label
        return effectiveTempPrivacy.statusLine(searchProviderLabel: provider, localModelAvailable: app.onDeviceModelAvailable())
    }

    var networkPrivacyCard: NetworkPrivacyCard {
        app.networkPrivacyCard(for: effectiveTempPrivacy)
    }

    /// Updates web search for this temporary chat and remembers the last choice (owner decision 1).
    func setTempWebSearch(_ on: Bool) {
        tempPrivacy.webSearch = on
        if temporary { app.settings.tempWebSearch = on }
    }
    func setTempPageReading(_ on: Bool) { tempPrivacy.pageReading = on }
    func setTempReaderFallbacks(_ on: Bool) { tempPrivacy.readerFallbacks = on }
    func setTempResearchAndTools(_ on: Bool) { tempPrivacy.researchAndTools = on }
    func setTempLocalOnly(_ on: Bool) { tempPrivacy.localOnly = on && app.onDeviceModelAvailable() }
    func setTempRedactText(_ on: Bool) { tempPrivacy.redactText = on }

    /// Applies safe Private mode defaults to new ordinary chats without altering existing chats (#479, #483).
    @discardableResult func applyPrivateMode() -> PrivateModeResult {
        app.applyPrivateMode()
    }

    /// Display text for thread bubbles: user bubbles stay redacted; assistant replies restore locally in RAM (#480).
    func displayText(for entry: Entry) -> String {
        entry.role == .assistant ? redactionVault.restore(entry.text) : entry.text
    }

    /// Streamed assistant text with local RAM placeholder restoration (#480).
    var displayStreaming: String { redactionVault.restore(streaming) }

    /// Builds a calm pre-send review payload for outgoing text and any opted-in attachments (#480, Choice 4).
    func prepareRedactionReview(
        for text: String? = nil,
        files: [FileDrafts.Draft]? = nil,
        useSystemNameTagger: Bool = true,
        modelDetect: RedactionPipeline.ModelDetector? = nil
    ) async -> RedactionReview {
        let outgoing = (text ?? draft).trimmingCharacters(in: .whitespacesAndNewlines)
        let list = files ?? self.files.all
        let payload = list.map { (id: $0.id, name: $0.name, text: $0.text, redact: $0.redact) }
        return await RedactionPipeline.prepare(
            text: outgoing,
            attachments: payload,
            vault: redactionVault,
            redactText: redactsOutgoingText,
            useSystemNameTagger: useSystemNameTagger,
            modelDetect: modelDetect
        )
    }

    private var draftProtected: Bool { app.lock.covers(chatId: chat?.id, about: about, person: secret, store: store, links: app.links) }

    private func withoutSavingDraft(_ body: () -> Void) {
        let was = batchingDraft
        batchingDraft = true
        body()
        batchingDraft = was
    }

    private func draftValue() -> DraftValue {
        DraftValue(
            text: draft,
            mode: mode.rawValue,
            photos: photos.enumerated().map { DraftValue.Photo(data: $0.element, turned: turned == $0.offset) },
            files: files.all.map { DraftValue.File(name: $0.name, text: $0.text, pictures: $0.pictures, codes: $0.codes, pdf: $0.pdf, from: $0.from) }
        )
    }

    private func applyDraft(_ d: DraftValue) {
        withoutSavingDraft {
            draft = d.text
            mode = d.isEmpty ? .text : Mode(rawValue: d.mode) ?? .text
            photos = d.photos.map(\.data)
            turned = d.photos.firstIndex(where: \.turned)
            files.replace(d.files.map { FileDrafts.Draft(name: $0.name, text: $0.text, pictures: $0.pictures, codes: $0.codes, pdf: $0.pdf, from: $0.from) })
        }
    }

    var hasUnsentDraft: Bool { !draft.isBlank || !photos.isEmpty || !files.isEmpty }

    func openDraft(keepCurrent: Bool = false) {
        guard !temporary, run == nil else { return }
        let slot = DraftStore.key(chat: chat?.id, exchange: exchange, secret: secret)
        if keepCurrent {
            guard !store.drafts.isLocked(slot) else { return }
            draftSlot = slot
            saveDraft(immediate: true)
        } else {
            guard let loaded = store.drafts.loadUnlocked(slot) else { return }
            draftSlot = slot
            applyDraft(loaded)
        }
    }

    func clearDraft() {
        guard let slot = draftSlot else { return }
        draftSlot = nil
        store.drafts.remove(slot)
    }

    func detachDraft() {
        draftSlot = nil
        files.onChange = nil
        files.stop()
    }

    func saveDraft(immediate: Bool = false) {
        guard !batchingDraft, !temporary, run == nil, let slot = draftSlot else { return }
        store.drafts.put(slot, draftValue(), complete: draftProtected, immediate: immediate)
    }

    var temporary: Bool { store.temporary }
    var busy: Bool { work != nil }
    var title: String { temporary ? "Temporary" : chat?.title ?? "New chat" }
    var empty: Bool { entries.isEmpty && queue.isEmpty && !busy && scanning == nil }
    var canSend: Bool { !busy && files.reading == nil && (!draft.isBlank || (!alone(mode) && (!photos.isEmpty || !files.isEmpty))) }

    /// What is made from the words in the box and nothing else.
    private func alone(_ m: Mode) -> Bool { m == .image || m == .research }

    // MARK: Sending

    func send() {
        sendMessage(reviewed: nil)
    }

    /// Sends the current draft after applying the user's pre-send redaction review (#480).
    func send(reviewed: RedactionReview) {
        sendMessage(reviewed: reviewed)
    }

    private func sendMessage(reviewed: RedactionReview?) {
        guard canSend else { return }
        if waits(mode), app.store.waiting >= Self.mostWaiting { hint = Self.full; return }
        if mode == .research, app.research.taken(chat) { hint = ResearchDesk.busy; return }
        let text = draft.trimmingCharacters(in: .whitespacesAndNewlines), mode = mode
        let protected = app.lock.covers(chatId: chat?.id, about: about, store: store, links: app.links)
        let part = alone(mode) ? "" : part, photos = photos.compactMap { try? store.keep($0, as: "jpg", complete: protected) }
        var taken: [FileDrafts.Draft] = []
        withoutSavingDraft {
            if !alone(mode) { taken = files.take() }
            draft = ""; self.part = ""; self.photos = []; shared = nil; sharedLink = nil; hint = nil; self.mode = .text
        }
        saveDraft(immediate: true)
        defer { many = 1; self.turned = nil }
        submit(text, part: part, photos: photos, files: taken, mode: mode, redactionReview: reviewed)
    }

    func attach(_ urls: [URL], mine: Bool = false) { hint = nil; files.add(urls, mine: mine, sees: app.caps.vision, eye: app.pageEye(), taken: chat?.files.map(\.name) ?? []) }
    /// The cards of the events that this chat wrote.
    @ObservationIgnored private(set) lazy var events = EventCardDesk(self)
    /// The cards of the chat, one for each answer that wrote to the calendar.
    var results: [EventGroup] { EventResults.of(EventResults.items(entries)) }
    func saveCards() { try? store.context.save() }
    /// Takes the events of a step out of the calendar again, with what later steps did to them. The next turns read what became of each.
    func takeBack(_ s: Step, _ e: Entry) async -> Bool { await takeBackSaying(s, e).ok }
    /// What an Undo did: whether all of it went, and when only part did, which events are out and which still stand.
    struct Taken: Sendable { var ok = false, said = "" }
    func takeBackSaying(_ s: Step, _ e: Entry) async -> Taken {
        guard let at = e.steps.firstIndex(where: { $0.id == s.id }) else { return Taken() }
        return await takeBackSaying(row: EventPlace(entry: e, at: at, tap: false, step: s).id)
    }
    /// The same for a row of a card. One that was tapped goes from the card as well.
    func takeBack(row: String) async -> Bool { await takeBackSaying(row: row).ok }
    func takeBackSaying(row: String) async -> Taken {
        // Serialize only calendars and chains that share events, so an unrelated calendar does not wait.
        let all = EventResults.places(entries)
        guard let at = all.firstIndex(where: { $0.id == row }) else { return Taken() }
        let keys = EventChain.lockKeys(all.map(\.step), at: at)
        let lockKeys = keys.isEmpty ? ["row:\(row)"] : keys
        let waits = lockKeys.compactMap { takingBack[$0]?.task }
        let token = UUID()
        let task = Task { [weak self] () -> Taken in
            for w in waits { await w.value }
            guard let self else { return Taken() }
            return await self.takeBackNow(row)
        }
        let done = Task { _ = await task.value }
        for k in lockKeys { takingBack[k] = (token, done) }
        let result = await task.value
        for k in lockKeys where takingBack[k]?.id == token { takingBack[k] = nil }
        return result
    }
    private func takeBackNow(_ row: String) async -> Taken {
        let all = EventResults.places(entries)
        guard let at = all.firstIndex(where: { $0.id == row }) else { return Taken() }
        let targets = all.map { (entry: $0.entry, tap: $0.tap, id: $0.step.id) }
        let out = await EventChain(all.map(\.step), .init(desk: app.calendars, off: app.settings.calendarsOff)).undo(at)
        for (i, step) in out.steps {
            let e = targets[i].entry
            if targets[i].tap { if let k = e.taps.firstIndex(where: { $0.id == step.id }) { e.taps[k] = step } }
            else { var l = e.steps; if let k = l.firstIndex(where: { $0.id == step.id }) { l[k] = step; e.steps = l } }
        }
        if out.ok, let words = out.steps[at]?.result { AccessibilityNotification.Announcement(words).post() }
        if out.ok, targets[at].tap { targets[at].entry.taps.removeAll { $0.id == row } }
        for (i, words) in out.told where !targets[i].tap {
            // Some servers give every round the same ids, so only the turn of the step is told.
            let id = targets[i].id, asked = entries.prefix { $0 !== targets[i].entry }.last { $0.role == .user }
            if let asked, let now = asked.kept?.answering(id, words) { asked.kept = now }
        }
        try? store.context.save()
        return Taken(ok: out.ok, said: out.said)
    }
    @ObservationIgnored private var takingBack: [String: (id: UUID, task: Task<Void, Never>)] = [:]

    /// Takes back an `app_change` from its receipt and makes the next turn read what became of it.
    func takeBackChange(_ s: Step, _ e: Entry? = nil) async -> Bool {
        guard let code = s.undo, let u = SelfHelp.readUndo(code), let said = app.selfHelpUndo(u) else { return false }
        func ended(_ list: [Step]) -> [Step] {
            list.map { var n = $0; if n.id == s.id { n.undo = nil; n.result = said }; return n }
        }
        if let e {
            e.steps = ended(e.steps)
            for x in entries { if let was = x.kept, let now = was.answering(s.id, "The user undid this change. \(said)") { x.kept = now } }
            try? store.context.save()
        } else {
            steps = ended(steps)
        }
        return true
    }

    /// The person changed the card of the step at `at` under `e`. The next message tells the model, see `FactCards.tail`.
    func change(card: FactCard, at: Int, of e: Entry) {
        var all = e.steps
        guard all.indices.contains(at) else { return }
        all[at].card = card
        e.steps = all
        try? store.context.save()
    }

    /// Keeps the state of the parts now, before a screen opened from this chat changes them.
    func watchSettings(_ parts: [String]? = nil) {
        guard !temporary else { return }
        SelfHelpTailStore.shared.watch(id.uuidString, parts ?? SelfHelp.parts, app: app)
    }

    /// The page to pick mails is open over this chat.
    var pickingMails = false
    /// Adds the picked mails to the message with the files that came with them.
    func attach(mails: [(box: Int, mail: Mail)], skip: MailPickView.Skip) {
        hint = nil
        if alone(mode) { mode = .text }
        files.add(mails: mails, skip: skip, sees: app.caps.vision, pictures: Pictures.most - photos.count, eye: app.pageEye(), taken: chat?.files.map(\.name) ?? []) { [app] in try await app.mail.desk.file($0, $1.uid, $2, sent: $1.sent) }
    }
    func attach(pages: Int, _ photo: @escaping (Int) -> UIImage) { hint = nil; files.add(pages: pages, sees: app.caps.vision, eye: app.pageEye(), taken: chat?.files.map(\.name) ?? [], photo) }
    func ask(about words: String) {
        part = Quote.clip(words)
        if alone(mode) { mode = .text }
    }
    /// How many pictures the model takes that Make a picture would change with, the changed one included: 0 for none, nil while nobody knows.
    var taken: Int?
    func countTaken() async { taken = await ImageMaker(app: app, store: store).most(photos.indices.contains(turned ?? -1) ? nil : changing?.model) }
    /// How many photos one message takes. With Make a picture no more than the model takes at once, the picture of the chat included.
    var room: Int { mode == .image && (taken ?? 0) > 1 ? min(Pictures.most, taken! - (changing == nil ? 0 : 1)) : Pictures.most }
    func drop(photo at: Int) {
        withoutSavingDraft {
            photos.remove(at: at)
            if let t = turned { turned = t == at ? nil : t > at ? t - 1 : t }
        }
        saveDraft()
    }
    func attach(photos new: [Data]) {
        let all = photos + new
        if room < Pictures.most, all.count > room { photos = Array(all.prefix(room)); hint = "This model takes \(taken!) pictures at once. The others were left out."; return }
        photos = Array(all.prefix(Pictures.most))
        if all.count > Pictures.most { hint = "One message takes \(Pictures.most) photos. The others were left out." }
    }
    /// A long text that came into the box at once becomes a card, so that the chat stays easy to scroll. A picture is drawn from the box only.
    func typed(_ before: String) {
        if sharedLink != nil, draft != before { sharedLink = nil }
        if !alone(mode), let p = Paste.of(before, draft), paste(p.text) { draft = p.rest }
        if !draft.isBlank { warm() }
    }
    /// The person has started to type, so the computer at home can start the model. Only for words in a chat, never for a chat that waits.
    func warm() {
        let model = app.model(.chat)
        guard app.network, mode == .text, !busy, talking == nil, !model.isEmpty, app.program(of: model) != nil else { return }
        app.warm.start("\(id) \(entries.last?.id.uuidString ?? "") \(model) \(app.settings.url)", by: id) { [app] in try await app.startModel(model) { _ in } }
    }
    /// Live opens, so the model that will answer is loaded and reads what is certain already: the prompt and the tools. Only on their own
    /// server, since a service would bill it. Also on mobile data: it is 30 to 60 KB, less than a second of the sound that
    /// Live sends. The key of a Live is its own, so that a start for typed words is no reason to leave it out.
    func warmLive() {
        let model = app.model(.chat)
        guard app.network, !busy, !model.isEmpty, let list = app.list, list.program != nil || list.roundhouse, !list.models.contains(where: { $0.id == model && $0.remote == true }) else { return }
        app.warm.start("live \(id) \(entries.last?.id.uuidString ?? "") \(model) \(app.settings.url)", by: id, anywhere: true) { [self] in
            try await app.startModel(model) { _ in }
            guard list.roundhouse, let ask = try await liveFront(model) else { return }
            for try await _ in app.chatBackend(of: model).chat(ask) {}
        }
    }
    /// The front of the first question of a Live, for an answer of one token. Nil where the chat has no tools, which is read at once.
    func liveFront(_ model: String) async throws -> ChatRequest? {
        let caps = app.caps(of: model), budget = app.budget(of: model), session = (chat?.id ?? id).uuidString.lowercased(), tools = try await offered(caps, session)
        guard caps.native, !tools.isEmpty else { return nil }
        let had = carried, extra = had + given(tools, budget).filter { !had.contains($0) }
        let block = ToolKit.of(tools, budget, extra: extra, reserve: app.overhead(model)).next()
        let front = chat.map { !$0.system.isEmpty } == true ? sent : system("")
        return ChatRequest(model: model, messages: [Prompt.message(.system, front), Prompt.message(.user, ".")], tools: caps.strict ? StrictTools.of(block) : block, session: session, maxOut: 1, ephemeral: isEphemeral)
    }
    /// What a chat with these tools carries whatever is asked. A small connected service in the base is among them, so it keeps its place when
    /// the window shrinks if it still fits.
    private func given(_ tools: [Tool], _ budget: Budget) -> [String] {
        let names = Set(tools.map(\.name))
        return ToolShape.of(tools, budget).core.filter { !$0.server.isEmpty }.map(\.name) + (app.folders.any ? [MailTools.folder] : []).filter(names.contains)
            + [DoctorTool.name].filter(names.contains) + (names.contains(MailTools.search) ? [MailTools.search, MailTools.read].filter(names.contains) : [])
    }
    func paste(_ text: String) -> Bool { files.paste(text, taken: chat?.files.map(\.name) ?? []) }
    /// Takes over what is written but not sent.
    func continues(_ c: ChatModel) {
        withoutSavingDraft {
            draft = c.draft; part = c.part; photos = c.photos; turned = c.turned; files = c.files; shared = c.shared; sharedLink = c.sharedLink; mode = c.mode
            c.withoutSavingDraft { c.files = FileDrafts() }
        }
        saveDraft()
    }
    /// Appends unsent content from a temporary chat onto a saved draft without replacing what was already waiting.
    func merge(_ c: ChatModel) {
        if draft.isBlank && photos.isEmpty && files.isEmpty { continues(c); return }
        withoutSavingDraft {
            if !c.draft.isBlank { draft = Inbox.join(draft, c.draft) }
            if !c.photos.isEmpty {
                let base = photos.count
                photos += c.photos
                if turned == nil, let t = c.turned { turned = base + t }
            }
            if !c.files.isEmpty { files.replace(files.all + c.files.all) }
            if part.isEmpty { part = c.part }
            if shared == nil { shared = c.shared }
            if sharedLink == nil { sharedLink = c.sharedLink }
        }
        saveDraft()
    }
    /// The PDF of a file that has pages read from a picture, which is kept to read again. Nil for any other file.
    static func original(_ d: FileDrafts.Draft) -> Data? { d.text.by != nil || !d.text.bare.isEmpty ? d.pdf : nil }
    private func kept(_ files: [FileDrafts.Draft]) -> [Attached] {
        let protected = app.lock.covers(chatId: chat?.id, about: about, store: store, links: app.links)
        // Of a PDF whose words are all there only those are kept, and what was said of the PDF counts for them.
        if !temporary { for d in files where Self.original(d) == nil { if let pdf = d.pdf, !d.text.data.isEmpty { store.privates.copied(PrivatePapers.key(pdf), PrivatePapers.key(d.text.data)) } } }
        return files.map { $0.seen(app.caps.vision) }.enumerated().map { let a = Attached(order: $0.offset, name: $0.element.name, text: $0.element.text); a.codes = $0.element.codes; a.shots = $0.element.pictures.compactMap { try? store.keep($0, as: "jpg", complete: protected) }; a.original = Self.original($0.element).flatMap { try? store.keep(PdfMetadata.strip($0, keepTitle: false), as: "pdf", complete: protected) } ?? ""; store.context.insert(a); if !temporary { store.privates.know(a) }; return a }
    }

    /// `waits` is false for what somebody is waiting for aloud. `look` is a picture of the camera in Live. `spoken` is a loop Live turn, whose words came from speech recognition.
    func submit(_ text: String, part: String = "", photos: [String] = [], files: [FileDrafts.Draft] = [], mode: Mode = .text, waits: Bool = true, look: Data? = nil, spoken: Bool = false, plans: Day? = nil, redactionReview: RedactionReview? = nil) {
        guard !busy else { return }
        seeing = look
        let shouldRedact = redactsOutgoingText
        let outgoingText: String
        let outgoingPart: String
        let preparedFiles: [FileDrafts.Draft]
        let redactFile: (FileDrafts.Draft) -> FileDrafts.Draft = { f in
            var copy = f
            let redactedParts = f.text.parts.map { self.redactionVault.redact($0, enabled: true) }
            var next = FileText(unit: f.text.unit, parts: redactedParts, total: f.text.total)
            next.pasted = f.text.pasted; next.shown = f.text.shown; next.by = f.text.by; next.mail = f.text.mail
            copy.text = next
            return copy
        }
        if let redactionReview {
            outgoingText = redactionVault.commit(redactionReview.message)
            outgoingPart = shouldRedact ? redactionVault.redact(part, enabled: true) : part
            let byId = Dictionary(uniqueKeysWithValues: redactionReview.attachments.map { ($0.id, $0) })
            preparedFiles = files.map { f in
                guard f.redact else { return f }
                guard let review = byId[f.id] else { return redactFile(f) }
                var copy = f
                copy.text = RedactionPipeline.apply(review, to: f.text, vault: redactionVault)
                return copy
            }
        } else {
            outgoingText = shouldRedact ? redactionVault.redact(text, enabled: true) : text
            outgoingPart = shouldRedact ? redactionVault.redact(part, enabled: true) : part
            preparedFiles = files.map { $0.redact ? redactFile($0) : $0 }
        }
        // An address in a mail is not one that the person typed, so writing to it is asked about.
        for f in preparedFiles where f.text.mail != nil { f.text.parts.forEach { app.mail.found.note($0) } }
        let later = waits && self.waits(mode)
        if later, app.store.waiting >= Self.mostWaiting { hint = Self.full; return }
        begin(!outgoingText.isEmpty ? outgoingText : preparedFiles.first?.name ?? (photos.isEmpty ? outgoingText : photos.count == 1 ? "Photo" : "Photos"))
        if later { return hold(Waiting(text: outgoingText, part: outgoingPart, photos: photos, search: mode == .search, plans: plans?.iso), kept(preparedFiles)) }
        typed = waits && !alone(mode) ? (.now, false) : nil
        put(LiveLook.stored(outgoingText, look != nil), part: outgoingPart, photos: photos, search: mode == .search, files: kept(preparedFiles), draws: mode == .image, plans: plans)
        if mode == .research { return research(outgoingText) }
        // Nobody waits for a decision that is asked aloud, and what is picked on a card is an answer.
        start(mode, wishes: waits || run != nil || spoken, spoken: spoken)
    }
    /// Adds the card of research, which plans it. No answer of the model comes with it.
    private func research(_ question: String) {
        guard !temporary else { return }
        let e = app.research.card(question)
        add(e); app.research.plan(e)
    }
    /// Adds the card of a bill, which can be the first thing in a chat.
    func put(_ b: Bill) -> Entry {
        begin(Bill.title())
        let e = Entry(order: 0, role: .system, kind: .bill, text: b.text)
        add(e)
        // In large text the card is higher than the screen, and whom and how much stand at its top.
        place = e.id
        return e
    }
    /// Adds the card of a letter. The title of its chat is in the list that a model may search, so it names nobody.
    func put(_ n: LetterNote) {
        begin(LetterSay.chat(n.letter, Day(.now, .current)))
        let e = Entry(order: 0, role: .system, kind: .letter, text: n.text)
        add(e)
        place = e.id
    }
    /// Adds the card of a sound, while an answer is written or from the menu of one. Its file is made after, see `AudioDesk`.
    func put(audio n: AudioNote) -> Entry {
        let e = Entry(order: 0, role: .system, kind: .audio, text: n.text)
        add(e)
        return e
    }
    /// What a tool says when its chat was closed while the tool was still working.
    nonisolated static let closed = "error: this chat was closed."
    /// Runs one call that the person asked for on a card. It is asked about like any other, and leaves the same receipt, which no model reads.
    /// False while an answer is on its way.
    func run(_ tool: Tool, _ arguments: JSON) -> Bool {
        guard !busy, let chat else { return false }
        streaming = ""; looked = []; cards = []; papers = []; hint = nil
        replyToken = UUID()
        QuietRead.forget(id.uuidString)
        work = Task {
            var agent = Agent(backend: app.chatBackend(of: ""), model: "", session: chat.id.uuidString.lowercased(), budget: app.budget, tools: [tool],
                context: { [app, weak self] alarm in
                    var c = ToolContext(draw: { _, _ in "" }, alarm: alarm, search: { _ in "" }, calendarsOff: app.settings.calendarsOff, chat: chat.id, calendars: app.calendars)
                    c.keepPicture = { [weak self] in try await self?.keepServicePicture($0) }
                    return c
                }, level: { _ in .ask }, autoMode: { [app] in app.settings.autoMode }, ask: { [weak self] in await self?.ask($0) ?? .stopped })
            agent.found = { [weak self] now, calls in await self?.foundLinks(now: now, calls: calls) ?? FoundLinks.Known([]) }
            var log: [Step] = []
            _ = try? await agent.perform(ToolCall(id: "card-\(UUID().uuidString)", name: tool.name, arguments: arguments.encoded), tool, &log) { [self] in if case .steps(let s) = $0 { steps = s } }
            if let s = log.last, s.state != .skipped {
                let e = Entry(order: 0, role: .system, text: "")
                e.steps = log
                add(e)
            }
            steps = []; work = nil
        }
        return true
    }
    /// What the desk added to this chat or took out of it.
    func got(_ e: Entry) { entries.append(e) }
    func lost(_ ids: Set<UUID>) { entries.removeAll { ids.contains($0.id) } }
    /// The question that the model asked to have researched in this turn.
    @ObservationIgnored private var planned: String?
    /// The folders that this turn found mails for.
    @ObservationIgnored private var slips: [FolderSlip] = []

    static let goOn = "Go on from where you stopped."
    /// Takes up a turn that was ended in the middle. What it did is kept with its question, so nothing is done twice.
    func goOn() {
        guard let q = entries.last(where: { $0.role == .user }) else { return }
        if q.kept == nil, entries.last?.cut != true { regenerate() } else { submit(Self.goOn, waits: false) }
    }

    /// Going on is all that the card `e` offers: the answer above it has a step that may have been done.
    func onlyGoOn(_ e: Entry) -> Bool {
        guard e.cut, e.another == nil, let at = entries.firstIndex(where: { $0 === e }) else { return false }
        return entries[..<at].reversed().prefix { $0.role != .user }.contains { $0.steps.contains { $0.state == .unsure } }
    }

    /// What the turns kept that the one asked at `at` goes on with: the question that was cut, and each time somebody went on since.
    private func cutTurns(to at: Int) -> [KeptTurn] {
        var all: [KeptTurn] = []
        for e in entries[..<at].reversed() where e.role == .user {
            if let k = e.kept { all.append(k) }
            if e.text != Self.goOn { break }
        }
        return all
    }
    /// Makes the call of a step once more that may have been done already, because the person has looked and wants it. It asks as any other call.
    func doAgain(_ s: Step, _ e: Entry) {
        guard !busy, s.state == .unsure, CutStep.whole(s) else { return }
        start(.text, wishes: false, redo: (s, e))
    }
    private func redoStep(_ r: (step: Step, entry: Entry), _ tool: Tool?, _ agent: Agent) async {
        var log: [Step] = []
        let said = try? await agent.perform(ToolCall(id: r.step.id, name: r.step.tool, arguments: r.step.arguments), tool, &log) { [self] in if case .steps(let s) = $0 { steps = s } }
        // Without a yes, or when it was stopped on its way, nobody knows more than before.
        guard let said, let now = log.last, now.state == .done || now.state == .failed else { return }
        r.entry.steps = r.entry.steps.map { $0.id == r.step.id && $0.state == .unsure ? now : $0 }
        for x in entries { if var k = x.kept, k.settle(r.step.id, Kept.result(r.step.tool, said)) { x.kept = k } }
        try? store.context.save()
    }

    /// The person went on speaking in Live: `text` is all their words now, and what was made for the first of them goes.
    func again(_ text: String, look: Data?) {
        guard let e = entries.last(where: { $0.role == .user }) else { return submit(text, waits: false, look: look, spoken: true) }
        e.text = LiveLook.stored(text, look != nil); seeing = look
        // What was asked about the first words says nothing of all of them.
        sensed.remove(e.id); saidFolders[e.id] = nil; ownHealth[e.id] = nil; ownNotes[e.id] = nil
        regenerate(spoken: true)
    }
    /// Drops everything after the newest question and answers it again.
    /// `alone`: of several pictures for a change only the one that is changed goes along.
    func regenerate(spoken: Bool = false, alone: Bool = false) {
        // One that was added is asked for again in its place. The answer above it stays.
        if let e = entries.last, let another = e.another { return ask(another: another, on: e.place) }
        guard !busy, let at = entries.lastIndex(where: { $0.role == .user }) else { return }
        // A job at a computer goes on whatever the answer says, and its card is the only place for its Undo.
        let jobs = entries[(at + 1)...].filter { $0.kind == .computerJob }
        forget(jobs)
        // A card that a person scanned after the answer is no part of it.
        // What was noted about somebody of Your people stays noted, so its card and Undo stay too. A card of this very message stays as it is, so
        // nothing is noted twice or against an Undo.
        let of = entries[at].id
        func stays(_ e: Entry) -> Bool { (e.kind == .folder ? FolderSlip(e.text)?.people : nil).map { $0.state == .kept || $0.message == of } == true }
        let after = entries[(at + 1)...].filter { !jobs.contains($0) && !stays($0) }, tools = Set(after.flatMap(\.steps).map(\.tool))
        let old = after.filter { !($0.kind == .letter && !tools.contains(LetterTool.name) || $0.kind == .bill && !tools.contains("bill_read") || $0.kind == .form) }
        let written = old.compactMap { DocCard.of($0)?.doc }
        // Research that was started behind the plus has no answer in front of it.
        let question = old.first?.kind == .research ? entries[at].text : nil
        let drew = entries[at].draws || old.contains { $0.kind == .picture } && !old.contains { $0.role == .assistant && $0.kind == .text }
        // As many as the chat model drew, when nothing but pictures came.
        if drew, !entries[at].draws {
            entries[at].many = old.count { $0.kind == .picture }
            // The chat model had found out that the photo was meant for the picture of the chat.
            let made = old.first { $0.kind == .picture }?.made
            entries[at].changes = made?.with?.isEmpty == false && made?.photo == false ? made?.from : nil
        }
        // A picture that was changed alone is drawn again in the same way.
        single = alone || old.last { $0.kind == .picture }?.made.map { $0.how == .edited && $0.with?.isEmpty != false } == true
        entries.removeAll(where: old.contains)
        // The new answer does not start from what the old one had found.
        entries[at].tail = ""; entries[at].kept = nil
        entries[at].files.forEach { if !$0.gone { $0.sent = "" } }
        if let c = chat, ExplainChats.of(c.id, app.links) != nil, !entries[..<at].contains(where: { $0.role == .user }) {
            ExplainTailStore.shared.arm(c.id.uuidString)
        }
        app.research.drop(old); app.audio.drop(old); store.delete(old)
        try? store.context.save()
        if let question { return research(question) }
        start(drew ? .image : entries[at].search ? .search : .text, wishes: !spoken || run != nil, again: written, spoken: spoken)
    }

    /// **Try again** on the card of a website. Its answer is made anew, and once the chat went on, the same question is asked at the end and nothing is dropped.
    func lookAgain(_ card: Entry) {
        guard !busy, let i = entries.firstIndex(where: { $0.id == card.id }) else { return }
        if !entries[i...].contains(where: { $0.role == .user }), entries.last?.another == nil { return regenerate() }
        guard let q = entries[..<i].lastIndex(where: { $0.role == .user }) else { return }
        let asked = entries[q], had = photos(at: q), protected = app.lock.covers(chatId: chat?.id, about: about, store: store, links: app.links)
        // Each message has its own photos and files, and they go with it.
        func copy(_ file: String) -> String? { store.data(file).flatMap { try? store.keep($0, as: (file as NSString).pathExtension, complete: protected) } }
        let photos = had.compactMap(copy)
        guard photos.count == had.count else { hint = "A photo of that message is no longer on this iPhone, so it cannot be asked again."; return }
        let files = asked.files.compactMap { f -> Attached? in
            guard let text = f.text else { return nil }
            let a = Attached(order: f.order, name: f.name, text: text)
            a.codes = f.codes; a.shots = f.shots.compactMap(copy); a.original = copy(f.original) ?? ""
            return a
        }
        guard !asked.text.isBlank || !photos.isEmpty || !files.isEmpty else { hint = "The picture of that message was deleted, so it cannot be asked again."; return }
        entries.remove(at: i); store.delete([card])
        put(asked.text, part: asked.part, photos: photos, search: asked.search, files: files)
        start(asked.search ? .search : .text)
    }

    /// An answer that is made anew has not heard how these ended.
    private func forget(_ jobs: [Entry]) { jobs.forEach { e in JobNote.of(e.text).map { _ = JobRun.handed.remove($0.work) } } }

    /// Puts the newest question to `model` too, once. Its answer goes to the end, and the chat stays with its own model.
    /// `place` is the id of its server, nil for the one of the chats.
    func ask(another model: String, on place: String? = nil) {
        guard !busy, let question = entries.last(where: { $0.role == .user }) else { return }
        let place = place == app.settings.of(.chat).id ? nil : place, at = place.flatMap(app.settings.server(_:))
        // Nobody else gets the words of a chat in its place.
        if place != nil, at == nil { hint = ComputerAsServer.row(model) ? "That computer is not connected any more." : "The server that has \(model) was removed."; return }
        let last = entries.reversed().prefix { $0.another == model && $0.place == place }, old = last.filter { $0.kind != .computerJob }, written = old.compactMap { DocCard.of($0)?.doc }
        forget(last.filter { $0.kind == .computerJob })
        entries.removeAll(where: old.contains)
        app.audio.drop(old); store.delete(old)
        try? store.context.save()
        start(question.search ? .search : .text, another: model, at: at, wishes: false, again: written)
    }

    /// The `ask` tool of a realtime session: one turn of the chat model, as Live's loop runs it, with the chat's whole tool set and its
    /// approvals. The question and the words of its answer leave the chat after, because the spoken turn is kept there; what the turn made
    /// stays. Nil when it failed. `title` and `system` make the chat when the session has not written to it yet.
    func realtimeAsk(_ question: String, title: String, system: String) async -> (words: String, steps: [Step])? {
        if busy { await wait() }
        begin(title, system: system)
        let before = Set(entries.map(\.id))
        put(question, part: "", photos: [], search: false, files: [])
        start(.text, wishes: true, spoken: true)
        await wait()
        let added = entries.filter { !before.contains($0.id) }
        let answer = added.last { $0.role == .assistant && $0.kind == .text }, failed = added.contains { $0.kind == .fault }
        let old = added.filter { $0.role == .user && $0.kind == .text || $0 === answer || $0.kind == .fault }
        entries.removeAll(where: old.contains)
        app.audio.drop(old); store.delete(old)
        try? store.context.save()
        if failed, answer == nil { return nil }
        return (answer?.text ?? "", answer?.steps ?? [])
    }

    /// A chat for what a run said, when the run has none any more, so that a reply has something to go on from.
    func holds(_ title: String, asked: String, said: String) {
        begin(asked)
        chat?.title = title
        add(Entry(order: 0, role: .user, text: asked))
        add(Entry(order: 0, role: .assistant, text: said))
    }
    /// Opens a new chat for gift ideas for [target], with the gift list and earlier ideas at the tail of its first message.
    func startGiftIdeas(_ target: GiftTarget) {
        about = nil
        let words = GiftIdeas.message(target)
        begin(words)
        chat?.title = "Gift ideas"
        if let cid = chat?.id { GiftChats.mark(cid, target: target, app.links) }
        let e = Entry(order: 0, role: .user, text: words)
        e.tail = app.shop.giftTail(target)
        add(e)
        start(.text)
    }

    /// Opens a new Explain chat for a health folder paper, attaches it, marks it separately from folder chats, and sends the request.
    func startExplain(title: String, folder: UUID, paper: FolderMail, patient: String = "") {
        about = nil
        begin(title)
        chat?.title = title
        guard let chat else { return }
        ExplainChats.mark(chat.id, folder: folder, mail: paper.id, app.links)
        ExplainTailStore.shared.arm(chat.id.uuidString)
        let sees = app.caps.vision
        Task { @MainActor in
            var attached: [FileDrafts.Draft] = []
            if let f = paper.file {
                let url = FolderFiles.url(store, f)
                if FileManager.default.fileExists(atPath: url.path) {
                    let ext = (paper.subject as NSString).pathExtension.isEmpty ? ".\(f.end)" : ""
                    let name = FileMessage.name(FolderWords.subject(paper) + ext)
                    let baseEye = app.pageEye()
                    let flag = ExplainCoveredFlag()
                    var readURL = url
                    let tmpURL = URL.temporaryDirectory.appending(path: "explain-covered/\(paper.id).pdf")
                    if f.kind == PaperFile.pdf, HealthCover.coverPdf(src: url, out: tmpURL) {
                        readURL = tmpURL
                        await flag.mark()
                    }
                    defer { try? FileManager.default.removeItem(at: tmpURL) }
                    let wrappedEye: (@Sendable (Data) async -> String?)? = baseEye.map { e in
                        { @Sendable jpeg in
                            let (bytes, changed) = HealthCover.coverJpeg(jpeg)
                            if changed { await flag.mark() }
                            return await e(bytes)
                        }
                    }
                    if let got = try? await FileReader.read(readURL, as: name, sees: sees, eye: wrappedEye, step: { _, _ in }) {
                        attached.append(FileDrafts.Draft(name: name, text: got.text, pictures: got.pictures))
                    }
                    if await flag.value(), let hf = store.folder(folder) {
                        var told = hf.told
                        if !told.covered.contains(paper.id) { told.covered.append(paper.id); hf.told = told; try? store.context.save() }
                    }
                }
            }
            if attached.isEmpty, !paper.text.isBlank {
                let base = FolderWords.subject(paper)
                let name = FileMessage.name((base as NSString).pathExtension.isEmpty ? "\(base).txt" : base)
                attached.append(FileDrafts.Draft(name: name, text: Paste.file(paper.text)))
            }
            submit(HealthWords.explainAsk(patient: patient), files: attached)
        }
    }

    /// Writes the system prompt and the title. From here on the prompt of this chat does not change.
    /// `system` is the prompt a realtime session was sent already.
    func begin(_ first: String, system given: String? = nil) {
        guard chat == nil else { return }
        let oldSlot = draftSlot
        let new = Chat(title: run?.title ?? chatTitle(first), system: given ?? system(first))
        new.scheduled = run != nil
        new.folder = temporary ? nil : exchange; new.person = temporary ? 0 : secret
        store.context.insert(new)
        chat = new
        if let about, !temporary { FolderChats.mark(new.id, about, app.links) }
        if new.person != 0 { app.links.set(chat: new.id, person: new.person); app.mem.sync.skip(new, true) }
        if !temporary, run == nil {
            let nextSlot = DraftStore.key(chat: new.id, exchange: exchange, secret: secret)
            if let oldSlot, nextSlot != oldSlot {
                store.drafts.remove(oldSlot)
            }
            if draftSlot != nextSlot {
                draftSlot = nextSlot
                saveDraft(immediate: true)
            }
        }
    }
    /// What Nowledge Mem gave for the prompt of this chat, once it was asked.
    @ObservationIgnored private var worked: String??
    /// `first` is the message that starts the chat. It decides which skills the prompt names when there are many.
    func system(_ first: String) -> String {
        let about = app.about, known = temporary || about.off ? [] : AboutMe.start(about.all.map(\.thing), room: app.budget.memories, tells: about.tells).sorted { $0.created < $1.created }.map(AboutMe.words)
        return Prompt.system(
            tier: app.budget.tier, temporary: temporary, roundhouse: app.list?.roundhouse ?? true, language: app.settings.spoken,
            instructions: app.settings.instructions, memories: known, working: worked ?? nil,
            skills: app.skilled(temporary) ? SkillIndex.block(SkillIndex.chosen(app.skills.ready.map(\.line) + app.mem.usable.map(\.line), first: first, .of(window: app.window(of: app.model(.chat))))) : "")
    }

    func add(_ e: Entry) {
        e.order = (entries.last?.order ?? -1) + 1
        e.another = asking
        if asking != nil { e.place = askingAt?.id }
        store.context.insert(e)
        e.chat = chat
        chat?.changed = .now
        entries.append(e)
        try? store.context.save()
    }

    /// Puts a question into the thread. Each photo has a place of its own there, so that it can be opened and deleted by itself.
    private func put(_ text: String, part: String, photos: [String], search: Bool, files: [Attached], draws: Bool = false, plans: Day? = nil) {
        photos.dropLast().forEach { add(Entry(order: 0, role: .user, kind: .photo, text: "", file: $0)) }
        let e = Entry(order: 0, role: .user, text: text, file: photos.last)
        e.part = part; e.search = search; e.draws = draws; e.plans = plans?.iso; e.many = draws && many > 1 ? many : nil
        // The picture of the chat goes along with the photos. The names over the text box said which one is changed.
        if draws { e.changes = changing?.entry; e.sure = e.changes != nil && (tapped != nil || !photos.isEmpty) }
        if draws, let t = turned, photos.indices.contains(t) { e.turned = t }
        if draws { tapped = nil }
        turned = nil
        files.forEach { $0.entry = e }
        add(e)
    }
    /// The photos of the question at `at` that are still there.
    func photos(at: Int) -> [String] {
        (entries[..<at].reversed().prefix { $0.kind == .photo }.reversed() + [entries[at]]).compactMap(\.file)
    }

    /// `wishes` is false where the app does not look for what the question needs. `again` are the documents of the answer that this one replaces.
#if DEBUG
    /// Keeps the chat looking busy while a screenshot seed holds its browser tasks open.
    func holdForBrowserSeed() { work = Task { _ = try? await Task.sleep(for: .seconds(3600)) } }
    #if DEBUG
    /// An answer that stays on its way and says `line`, for the Work screenshots.
    func seedWorking(_ line: String, began at: Date) { waitsFor = line; began = at; holdForBrowserSeed() }
    #endif

    /// Shows a live private browser task in the chat for screenshots.
    func startPrivateSeed() {
        let t = browser(privateTask: true)
        t.everUsed = true
        t.url = "https://rooms.example/search"
        t.title = "Rooms"
        t.step = 2
        t.trace = [TraceStep(verb: "Open", target: "rooms.example", state: "done"), TraceStep(verb: "Read page", target: "rooms.example", state: "running")]
        t.drawn = true
        work = Task { _ = try? await Task.sleep(for: .seconds(3600)) }
    }
#endif

    /// The browser task of the reply, made on the first browser tool call.
    func browser(privateTask: Bool? = nil) -> BrowserTask {
        let fresh = browserTask == nil
        if fresh {
            let t = BrowserTask(privateTask: privateTask ?? (temporary || app.settings.privateBrowser), chatID: chat?.id,
                                chatTitle: temporary ? "Temporary chat" : chat?.title ?? "New chat", temporary: temporary, about: about)
            t.decide = { [weak self] q, s, seconds in
                guard let self else { return .missing }
                return await self.app.decide(q, s, seconds: seconds)
            }
            t.autoMode = { [weak self] in self?.app.settings.autoMode ?? false }
            t.available = { [weak self] in self?.app.caps.tools ?? false }
            Browser.shared.adopt(t)
            browserTask = t
        }
        let t = browserTask!
        if !t.temporary { t.chatTitle = chat?.title ?? "New chat" }
        if fresh || t.mode == .idle || t.mode == .stopped { t.begin() }
        return t
    }

    private func start(_ mode: Mode, another: String? = nil, at: ModelServer? = nil, wishes: Bool = true, again: [UUID] = [], spoken: Bool = false, redo: (step: Step, entry: Entry)? = nil) {
        self.redo = redo
        // What was deleted is not sent again.
        removal.finish()
        replyToken = UUID()
        QuietRead.forget(id.uuidString)
        app.warm.answer(in: id)
        spokenTurn = spoken
        asks = false; cardWaits = false
        if run == nil, !temporary, let chat { AutomationRun.answered(chat.id, store.context) }
        streaming = ""; atStep = nil; full = ""; steps = []; looked = []; cards = []; papers = []; rounds = []; roundAt = 0; passes = false; thought = ""; hint = nil; asking = another; askingAt = at; cut = nil; planned = nil; readBills = []; readLetters = []; signIn = nil; readShopCards = []; slips = []
        richTurn = talking?.rich.beginTurn() ?? (richTurn + 1)
        let meter = CostMeter()
        self.meter = meter
        began = .now
        work = Task {
            let stay = Stay(app.away, now: {
                self.keepHalf(); self.askAway()
                // Nobody knows how long an answer gets, so its bar moves with every word and never reaches its end.
                let size = Double(self.full.count + 500 * self.steps.count { $0.state == .done })
                return .init(line: self.doing, share: size / (size + 2_000))
            }, over: { self.end(.time) }, carried: { self.talking != nil })
            keepHalf()
            await CostMeter.$current.withValue(meter) { mode == .image ? await drawOnly() : await answer(search: mode == .search, wishes: wishes, again: again) }
            let redone = redo != nil, done = !Task.isCancelled && !held && !redone && entries.last?.kind != .fault
            self.redo = nil
            // A scheduled run has notices of its own.
            if run == nil, talking == nil, !app.away.open(), let chat {
                let underLock = app.lock.covers(chatId: chat.id, about: about, store: store, links: app.links)
                if done { _ = await app.away.tell(.ready(underLock: underLock), chat.id) } else if cut != nil || entries.last?.cut == true { _ = await app.away.tell(.cut, chat.id) }
            }
            stay.end(done: done)
            chat?.half = nil; chat?.halfBy = nil; chat?.halfTurn = nil
            if done, !temporary, talking == nil, let chat, app.viewing?(chat.id) == false {
                chat.unseen = true
            }
            try? store.context.save()
            flush?.cancel(); flush = nil
            streaming = ""; full = ""; steps = []; cards = []; papers = []; drawing = nil; drawNote = nil; asking = nil; askingAt = nil; waitsFor = nil
            browserTask?.finish()
            work = nil; seeing = nil; spokenTurn = false
            stopped = Task.isCancelled
            if !held, !redone { finished += 1 }
            if !temporary { app.mem.sync.plan() }
            typed = nil; held = false
        }
    }

    /// Why a turn ended before it was finished: the time that iOS gives was over or the person ended it outside the app, or a scheduled run
    /// needs somebody who is not there.
    enum Cut {
        case time, approval
        var why: String { self == .time ? "The answer was ended while Caboose was not on the screen." : "This needs your OK, so it waited for you." }
    }
    @ObservationIgnored private(set) var cut: Cut?
    func end(_ why: Cut) { cut = why; stop() }
    /// So that the words are still there when iOS closes the app.
    private func keepHalf() {
        // A step that is done again belongs to an answer that has ended.
        guard !temporary, redo == nil, let chat else { return }
        let now = seen
        guard chat.half != now else { return }
        chat.half = now; chat.halfBy = asking; chat.halfAt = askingAt?.id
        try? store.context.save()
    }
    /// The same for its steps, before each one and after it. So what was done is there when iOS closes the app in the middle.
    private func keepSteps() {
        guard !temporary, redo == nil, asking == nil, let chat, let d = HalfTurn(steps: steps, rounds: rounds, thought: thought, from: roundAt).data, chat.halfTurn != d else { return }
        chat.halfTurn = d
        if chat.half == nil { chat.half = seen }
        try? store.context.save()
    }
    /// The approval that a notice was shown for.
    @ObservationIgnored private var told: UUID?
    /// Says that an approval waits, once for each. It tries again at the next beat while iOS still asks whether Caboose may.
    private func askAway() {
        if let run {
            guard let a = approval, run.leaves(a.id) else { return }
            // A job at the computer waits on its card for as long as the computer keeps it, so the run need not end in the middle for it.
            if a.work != nil { cardWaits = true; resolve(.stopped) } else if a.secret != nil { resolve(.stopped) } else { end(.approval) }
            return
        }
        guard !app.away.open(), let chat, let a = approval, told != a.id else { return }
        // Under the health lock a notice neither says what would be done nor lets anybody allow it.
        let hidden = temporary || app.lock.isEnabled && app.lock.covers(chatId: chat.id, about: about, store: store, links: app.links)
        Task { if await app.away.tell(hidden || a.onCard ? .asks : .decide(a.id, a.plan.map(\.summary) ?? a.summary), chat.id) { told = a.id } }
    }
    /// What the answer does, without a word of it, because it can be read on a locked phone.
    private var doing: String {
        if approval != nil { return "Waiting for your OK" }
        if let drawing { return drawing }
        if let s = steps.last(where: { $0.state == .running }) { return s.label }
        return waitsFor ?? (full.isEmpty ? "Working" : "Writing")
    }
    #if DEBUG
    /// Opens a pending approval for the self-help and approval-card screenshots.
    func seedApproval(_ summary: String, tool: String = SelfHelp.changeName, saves: [String] = [], secret: TypedSecret? = nil, work of: ComputerId? = nil, other: OtherFolder? = nil) {
        let arguments = tool == SelfHelp.changeName ? "{\"action\":\"use_builtin_search\"}" : "{\"source\":\"https://example.org/harbour\"}"
        let step = Step(id: "seed-change", tool: tool, arguments: arguments, state: .waiting)
        approval = secret == nil ? Approval(step: step, summary: summary, plan: nil, saves: saves, work: of, other: other) : Approval(step: step, summary: summary, yes: JobWords.fill, once: true, secret: secret)
        // Its card can be answered, as when the chat waits for it.
        if of != nil { Task { _ = await withCheckedContinuation { self.waiting = $0 } } }
        approvalAt = .now
        work = Task { try? await Task.sleep(for: .seconds(3600)) }
    }
    /// Shows a job in parts that is still running for the screenshots.
    func seedParts(_ steps: [Step], _ text: String) {
        self.steps = steps
        streaming = text
        work = Task { try? await Task.sleep(for: .seconds(3600)) }
    }
    #endif
    func stop() {
        work?.cancel(); tidying?.cancel()
        doctorRuns.values.forEach { $0.cancel() }
        doctorRuns.removeAll()
    }
    /// The server went silent and the person asks again: the turn stops, and its question is answered once more.
    func tryAgain() { Task { stop(); await wait(); regenerate() } }
    func wait() async { await work?.value }

    private func answer(search: Bool, wishes: Bool, again: [UUID]) async {
        guard let chat else { return }
        let documents = DocTurn(chat, again: again)
        var served: String?, why: String?, service: ServiceFault?, room: (budget: Budget, block: Int)?
        var sameSignFault = false
        let another = asking, on = askingAt, model = another ?? app.model(.chat), caps = app.caps(of: model, on: on)
        let at = entries.lastIndex { $0.role == .user } ?? 0, above = entries[at...].dropFirst().filter { $0.kind == .text && !$0.text.isEmpty }
        /// The answer that this one goes on with.
        var broken: GoOn.Broken?
        let turnAskedId = entries.last { $0.role == .user }?.id
        if another == nil { pendingMailOfferForAsked = nil }
        var statusCards: [String: String] = [:], loading: Task<Void, Never>?
        defer { loading?.cancel() }
        do {
            if temporary, !TempPrivacyRules.permitsRemoteRequest(state: tempPrivacy, localModelAvailable: app.onDeviceModelAvailable(), isOnDevice: false) {
                throw ToolFault("Local-only mode is on. Choose an on-device model to send without leaving this iPhone.")
            }
            if model.isEmpty { throw Job.chat.unnamed }
            let before = app.budget.tier
            // One that only reads ahead gives way to the question.
            if redo == nil, app.warm.starting, app.program(of: model) == nil { app.warm.stop() }
            if redo == nil, on == nil, another == nil, app.warm.starting { waitsFor = HomeWords.starting; await app.warm.settled(); waitsFor = nil }
            // A step that is done again needs no model.
            if redo == nil { try await app.startModel(model, on: on) { waitsFor = $0 } }
            // Asked beside the answer, never before it. In a chat that is read the first words come soon enough to be waited for.
            if redo == nil, spokenTurn { loading = Task { [weak self, app] in
                guard let body = try? await app.client(on ?? app.settings.of(.chat)).page(), RealtimeProbeRules.loads(body, model), !Task.isCancelled, let self, full.isEmpty, steps.isEmpty, waitsFor == nil else { return }
                waitsFor = LiveText.loadsChat
            } }
            let unrestrained = app.unrestrained(model, on: on)
            let gated = another == nil && unrestrained && app.list?.decider != nil
            var budget = app.budget(of: model, on: on)
            if gated { budget.emptyBase = true }
            // Nothing of this chat was sent yet, so its prompt may still follow the window that the model got just now. One from a backup has none.
            let fresh = entries.allSatisfy { $0.kind == .photo || $0 === entries.last }
            var rewrites = chat.system.isEmpty || fresh && budget.tier != before
            if !temporary, chat.system.isEmpty || fresh, worked == nil, app.mem.active {
                let said = await app.mem.bundle()
                worked = .some(said.text)
                if said.offline { app.mem.sync.offline(now: chat) }
                if said.text != nil { rewrites = true }
            }
            if rewrites { chat.system = system(entries.first { $0.role == .user && $0.kind == .text }?.text ?? "") }
            try Task.checkCancellation()
            let asked = entries.last { $0.role == .user }, question = asked?.text ?? ""
            broken = question == Self.goOn ? GoOn.broken(entries.prefix { $0 != asked }) : nil
            let id = chat.id.uuidString.lowercased()
            let all = try await offered(caps, id, another: another != nil), tools = self.run.map { RunTools.hold(all, $0.tools) } ?? all
            func has(_ name: String) -> Bool { tools.contains { $0.name == name } }
            let emailOffered = has(MailTools.search)
            // Also those of a question that failed before it went out.
            entries.forEach { compose($0, budget) }
            if another == nil, !tools.isEmpty { carry(given(tools, budget)) }
            let priorPicks = asked.flatMap { chat.pickedFor == $0.id.uuidString ? (chat.pickedTools.split(separator: ",").map(String.init)) : [] } ?? []
            var picked: [String] = []
            // A spoken turn is asked about its folders also when its words grew. It asks nothing about tools.
            if another == nil, wishes || spokenTurn, let asked {
                let fresh = await sense(asked, tools, budget, gated: gated, native: caps.native)
                picked = fresh.isEmpty ? priorPicks : fresh
                if !fresh.isEmpty { chat.pickedFor = asked.id.uuidString; chat.pickedTools = fresh.joined(separator: ",") }
            }
            let reserve = app.overhead(model, on: on)
            let block = tools.isEmpty ? 0 : ToolKit.of(tools, budget, extra: carried, reserve: reserve, gives: caps.native).tokens
            if another == nil, redo == nil { try await makeRoom(budget, block) }
            let searches = search && tools.contains { $0.name == Need.search.tool }
            let skill = has(SkillTool.name) ? SkillTurn(app.skills, window: app.window(of: model, on: on), sent: another == nil && !app.plain(model, on: on) ? live.compactMap(\.kept) : [], tools: tools, others: app.mem.usable, fetch: { [app] in await app.mem.read($0) }) { [app] in app.settings.level($0) } : nil
            // The person tapped for a plan of a day, so the app makes the call itself, once.
            let folderSlips = entries.filter { $0.kind == .folder }.compactMap { FolderSlip($0.text) }
            let canPlan = redo == nil && again.isEmpty && has(MailTools.folder) && asked?.kept == nil
            let tapped = canPlan ? asked?.plans.flatMap { Day($0) }.map { FolderTool.planCall($0, asked?.text ?? "") } : nil
            // A change of the plan that the chat shows, or a first typed plan request for a trip folder, is a call of the app too.
            let canAskPlan = canPlan && asked?.kind == .text && !temporary && self.run == nil
            var wants: (call: ToolCall?, more: Bool)? = tapped.map { ($0, false) }
            if wants == nil, canAskPlan {
                wants = await FolderTool.planAsk(folderSlips, app.folders.folder, asked?.text ?? "") { [app] in await app.decide($0, $1, seconds: $2) }
            }
            if wants == nil, canAskPlan, !spokenTurn {
                wants = await FolderTool.planFirst(folderSlips, app.folders.work.all, about: about, days: { [app] in DayDesk(app).days($0) }, today: Day(DayDesk(app).now, .current), asked?.text ?? "", said: asked.flatMap { saidFolders[$0.id] } ?? [:]) { [app] in await app.decide($0, $1, seconds: $2) }
            }
            let first = wants?.0 != nil || redo != nil ? nil : needed(asked, tools, picked: search || asked?.found == true, wishes: wishes, model, on)
            // The words of ToolProtocol list the tools a chat starts with, made once for the chat and its model, so the head of the prompt stays.
            let listed = ToolKit.of(tools, budget, extra: [], gives: false)
            let words = tools.isEmpty ? "" : ToolProtocol.frozen("\(id)|\(model)") { ToolProtocol.prompt(listed.next()) }
            let more = caps.native || tools.isEmpty ? "" : ToolProtocol.more(ToolKit.of(tools, budget, extra: carried, gives: false).tools.filter { t in !listed.tools.contains { $0.name == t.name } }.map { $0.spec(budget.tier) })
            /// What this message brought from outside, for the links in it.
            var folders = "", explained = ""
            // A question that has an answer is asked again as it was.
            if above.isEmpty, redo == nil {
                let matches = !temporary && app.mem.active && !app.mem.sync.offline(chat) ? await app.mem.matches(question).filter { !sent.contains($0) } : nil
                try Task.checkCancellation()
                let own = temporary || matches != nil ? AboutDesk.Tail() : await app.about.tail(question, start: sent, ends: live.filter { $0.role == .user && $0 != asked }.map(\.tail).joined(separator: "\n"), room: budget.memories)
                try Task.checkCancellation()
                let here = self.run == nil && (!temporary || effectiveTempPrivacy.allowTownHint(localModelAvailable: app.onDeviceModelAvailable())) ? await app.townLine(chat: chat.id, about: about) : ""
                try Task.checkCancellation()
                let explainTail = ExplainTailStore.shared.take(self.id.uuidString, language: app.settings.spoken)
                explained = explainTail
                let tail = Prompt.tail(question, system: sent, memories: matches ?? own.known, ranked: true, now: .now, spoken: spokenTurn, guide: explainTail.isEmpty ? "" : HealthWords.explainGuide, phone: .phone(app.settings.language), here: here, run: self.run != nil, most: matches == nil ? own.known.count : 3, note: own.note)
                let reads = has(DocRead.name), before = entries.last { $0.role == .user && $0.kind == .text && $0 != asked }?.created ?? .distantPast
                let written = DocRead.tail(chat.papers, open: reading?.doc, kept: reads && !app.plain(model, on: on) ? entries.compactMap(\.kept) : [], since: before, reads: reads, writes: has(DocWrite.name), pictures: DocPictures.of(chat).count)
                let places = places(asked, budget, reads: reads && !app.plain(model, on: on))
                let (cards, named) = await folderTail(asked?.personWords ?? "", model: model, on: on, tool: has(MailTools.folder), before: live.filter { $0.role == .user && $0 != asked }.map(\.tail), health: asked.map(asksHealth) == true, noted: asked.flatMap { ownNotes[$0.id] }, said: asked.flatMap { saidFolders[$0.id] } ?? [:], file: asked.map(hasFile) == true, voice: spokenTurn) { self.waitsFor = $0 }
                slips += named; folders = cards
                // What the message tells about somebody of Your people is read beside the answer, which does not wait for it.
                let people = another == nil ? peopleTail(asked) : ""
                try Task.checkCancellation()
                let shut = caps.tools ? app.connections.shutTail(id, only: self.run?.tools) : ""
                let changed = await SelfHelpTailStore.shared.take(self.id.uuidString, app: app)
                try Task.checkCancellation()
                let notForMe = asked.map { suggestsPlaces.contains($0.id) } == true ? NotForMe.tail(NotSuggestedStore(context: app.store.context).all) : ""
                let card = has(LetterTool.name) || has("bill_read") ? PaperTail.line(entries, before: asked, locked: app.lock.isLocked(chatId: chat.id, about: about, store: store, links: app.links)) : ""
                // What the person changed on a card since the message before. What the model read then stays as it was.
                let answers = entries.prefix { $0 != asked }.filter { $0.role == .assistant && $0.kind == .text }.map(\.steps)
                let taps = FactCards.tail(ReminderChange.made(answers), since: before.ms, zone: .current)
                let priorEntries = Array(entries.prefix { $0 != asked })
                let watchUpdates = WatchUiRules.watchUpdateTail(entries: priorEntries)
                let watchDrafts = WatchUiRules.watchDraftTail(entries: priorEntries, since: before.ms)
                let undone = JobTold.tail(entries.compactMap { $0.kind == .computerJob ? JobNote.of($0.text) : nil }, since: before.ms)
                // The same for what they changed on the card of an event.
                let events = EventResults.tail(EventResults.rows(entries), told: live.filter { $0.role == .user && $0 != asked }.map(\.tail))
                let turnPhotos: [Data] = asked == nil || asked?.draws == true ? [] : (seeing.map { [$0] } ?? []) + photos(at: at).compactMap { store.data($0) }
                let expiryTail = turnPhotos.isEmpty ? "" : await MedicineExpiry.tail(for: turnPhotos, userText: question, today: Day(.now, .current))
                try Task.checkCancellation()
                let tempTail = temporary ? effectiveTempPrivacy.tailNote(localModelAvailable: app.onDeviceModelAvailable()) : ""
                asked?.tail = places + tail + (broken?.tail ?? "") + taps + watchUpdates + watchDrafts + events + undone + people + (skill?.hint(question) ?? "") + written + cards + (searches ? Prompt.searchHint : "") + more + shut + changed + explainTail + (notForMe.isEmpty ? "" : "\n\n" + notForMe) + (card.isEmpty ? "" : "\n\n" + card) + expiryTail + tempTail
            }
            // Of one moment, because a summary can be written while the answer comes.
            func replayed() -> [Turn] { live.compactMap { e in var t = e.turn; if let broken, e === broken.entry { t?.text = broken.stays }; return t } }
            var turns = another == nil ? replayed() : self.turns(to: at, budget), system = sent
            let calls = !tools.isEmpty && !(gated && carried.isEmpty) && caps.native && !app.plain(model, on: on) && turns.contains { $0.kept != nil }
            let own = LiveText.own == LiveText.noTranscript ? "" : LiveText.own.trimmingCharacters(in: .whitespacesAndNewlines)
            func front(_ photos: Bool, _ calls: Bool) -> [JSON] {
                var turns = turns
                if !own.isEmpty, let at = turns.lastIndex(where: { $0.role == .user }) {
                    let before = turns[..<at].reversed().prefix { $0.role == .user }.map(\.text)
                    turns[at].text = LiveText.asked(turns[at].text, own, goesOn: DoneCheck.wish(before, own) != own, done: EventPlan.did(entries[..<at].last { $0.role == .assistant }?.steps ?? []))
                }
                if seeing != nil, let at = turns.lastIndex(where: { $0.role == .user }) { turns[at].photo = LiveLook.marker }
                let serviceFiles: Set<String> = {
                    var files: Set<String> = []
                    for turn in turns {
                        for round in turn.kept?.rounds ?? [] {
                            for call in round.calls {
                                for picture in call.pictures { files.insert(picture.file) }
                            }
                        }
                    }
                    return files
                }()
                return [Prompt.message(.system, caps.native || words.isEmpty ? system : system + "\n\n" + words)] + Prompt.replay(turns, calls: calls, keepImages: photos) { [store, seeing, serviceFiles] file in
                    guard photos, let raw = file == LiveLook.marker ? seeing : store.data(file) else { return nil }
                    // Service pictures are already pixel-re-encoded by ServicePicture.drawn; avoid re-encoding so replay stays byte-identical.
                    if file != LiveLook.marker && serviceFiles.contains(file) { return raw.base64EncodedString() }
                    guard let clean = Pictures.stripMetadata(raw) else { return nil }
                    return clean.base64EncodedString()
                }
            }
            let goesOn = asked?.text == Self.goOn
            let searching = app.searching(ephemeral: isEphemeral), earlier = entries[..<at].last { $0.role == .assistant && !$0.text.isEmpty }?.text
            let markedTools = Set(chat.markedTools.split(separator: ",").map(String.init))
            // The cards of the last answer may still be open.
            let lastUsed = Set(entries[..<at].last { $0.role == .assistant && !$0.steps.isEmpty }?.steps.map(\.tool) ?? [])
            let pendingTools = chat.pendingTools.split(separator: ",").map(String.init)
            let moved = ReminderChange.Moved()
            var agent = Agent(
                backend: app.chatBackend(of: model, on: on), model: model, session: another == nil ? id : "\(id).think", budget: budget, tools: tools, extra: carried, picked: picked, marked: markedTools, pending: pendingTools, needed: lastUsed, reserve: reserve, once: another != nil, strict: caps.strict, inWords: !caps.native, words: words, question: question, decide: { [app] in await app.decide($0, $1, seconds: $2) }, documents: documents,
                context: { [unowned self] alarm in
                    var c = ToolContext(about: temporary ? nil : app.about, draw: { try await self.draw(for: $0, $1) }, alarm: alarm, search: { [weak self] q in
                        guard let self else { return Self.closed }
                        let localReady = self.app.onDeviceModelAvailable()
                        if self.temporary, !self.effectiveTempPrivacy.allowWebSearch(localModelAvailable: localReady) {
                            return "Web search is turned off for this temporary chat."
                        }
                        let outgoing = self.redactsOutgoingText
                            ? self.redactionVault.redactSearchQuery(q, enabled: true)
                            : q
                        return try await searching.text(outgoing)
                    }, searchNotice: { (searching.lastTrace, searching.lastProblem ?? self.app.searchProblem) }, room: budget.pageChars,
                        chats: { [app, store, secret, about] words, from, to in
                            // A model often gives a single word. What the user asked says more about what it should be.
                            let like = words.isBlank ? nil : await app.asked(question.trimmingCharacters(in: .whitespacesAndNewlines).prefix(500) + "\n" + words)
                            let found = try await PastChats.run(words, from, to, in: store.container, not: chat.id, hidden: app.lockedChats().union(app.privateChats(but: secret, in: about)), room: min(budget.resultChars, 4_000), like: like)
                            return tools.contains { $0.name == "email_search" } ? PastChats.mailToo(found) : found
                        },
                        document: { DocRead.answer(DocRead.sources(chat), file: $0, pages: $1, search: $2, room: budget.pageChars) }, whole: { try DocRead.whole(DocRead.sources(chat), $0) }, calendarsOff: app.settings.calendarsOff,
                        position: app.position, near: app.near, chat: chat.id, elsewhere: { [app, model, on, spokenTurn] in
                            await WhereTool.elsewhere(await app.decide([WhereTool.needed], WhereTool.state(question, before: earlier), seconds: 1.5), allowed: app.position.allowed()) {
                                switch await app.client(on ?? app.settings.of(.chat)).decideWord(model, question: WhereTool.needed.words, data: WhereTool.data(question, before: earlier), seconds: WhereTool.wordSeconds(spoken: spokenTurn)) { case .yes: true; case .no: false; default: nil }
                            }
                        }, skill: { await skill?.answer($0) ?? "error: skills are not available here." }, mail: temporary ? nil : app.mail.desk, calendars: temporary ? nil : app.calendars, bill: { [weak self] in await self?.bill(in: $0) ?? Self.closed }, letter: { [weak self] in try await self?.letter(named: $0) ?? Self.closed }, folder: { [weak self] a, call, acted, says, answer in guard let self else { return Self.closed }; return try await FolderTool.run(a, .init(lines: FolderTool.lines(entries), keeps: !temporary, room: budget.resultChars, call: call, shown: { self.slips }, show: { self.slips.append($0) }, cards: { self.entries.filter { $0.kind == .folder }.compactMap { FolderSlip($0.text) } + self.slips }, about: self.about, voice: self.talking != nil, addPaper: { [unowned self] f, name in try await self.putPaper(name, in: f) }, pictures: { [weak self] in self?.sentPictures ?? 0 }, toolChanges: { [app] f, own in app.lock.toolChanges(f, about: own) }, privates: { [app, secret, about] f in f.id == about ? app.privateNotes(secret, in: f.id) : [] }, noted: { [weak self] in asked.flatMap { self?.ownNotes[$0.id] } }, people: { [weak self] in await self?.notePeople($0) ?? "" }, unnote: { [weak self] s in self?.entries.last { $0.kind == .folder && $0.text == s.text }.map { self?.undoPerson($0, tapped: false) == true } ?? false }, says: says, turned: { [weak self] in self?.turned($0, $1) }, tapped: call == tapped?.id, acted: acted, answer: answer), app.folders) }, shop: { [weak self] a, c in guard let self else { return Self.closed }; return try await self.shopAction(a, found: c.found, show: c.onCard, c.acted) }, watch: { [weak self] a, c in guard let self else { return Self.closed }; return await self.watchAction(a, found: c.found, c.acted) }, doctors: { [weak self] a in guard let self else { return Self.closed }; return try await self.doctorsAction(a) }, mem: temporary ? nil : app.mem, research: { [weak self] q in
                            guard let self else { return Research.planned }
                            if planned == nil, !app.research.taken(chat) { planned = q }
                            return app.research.itself && planned != nil ? Research.starts : Research.planned
                        }, audio: { [weak self] in try await self?.audio($0) ?? Self.closed },
                        appStatus: { [app] part in
                            guard let st = await app.selfHelpReport(part) else { return "Error: There is no part \"\(part.prefix(30))\". Parts: \(SelfHelp.parts.joined(separator: ", "))." }
                            let state = SelfHelp.encodeState(st)
                            statusCards[st.title] = state
                            return SelfHelp.lines(st).joined(separator: "\n")
                        },
                        appChange: { [app] a, _ in
                            let r = await app.selfHelpChange(a, a.json, personText: question)
                            if !r.text.hasPrefix("Error:") && !r.text.hasPrefix("Still not working") {
                                let action = a.text("action")
                                let part: String = switch action {
                                case "check_server": "server"
                                case "check_search", "use_builtin_search": "search"
                                case "set_model", "download_ear": "models"
                                case "check_service", "switch_service": "services"
                                case "check_mail", "switch_mail": "mail"
                                case "allow_again": "tools"
                                case "turn_run_on", "run_now": "runs"
                                default: "tools"
                                }
                                if let st = await app.selfHelpReport(part) { statusCards[st.title] = SelfHelp.encodeState(st) }
                            }
                            return r
                        }, billedSearch: app.settings.search.billed, userText: question)
                    c.browser = { [weak self] in self?.browser() }
                    c.keepPicture = { [weak self] in try await self?.keepServicePicture($0) }
                    c.mayQuietRead = Tools.named(WebPages.name).map { app.settings.level($0) == .auto } ?? true
                    c.privateByDefault = temporary || app.settings.privateBrowser
                    c.calendarAccess = app.calendarAccess
                    c.allowReaderFallbacks = temporary ? effectiveTempPrivacy.allowReaderFallbacks(localModelAvailable: app.onDeviceModelAvailable()) : true
                    c.ephemeral = isEphemeral
                    c.quietPage = { [app, allowFallbacks = c.allowReaderFallbacks, ephem = c.ephemeral] in try await app.readPage($0, allowReaderFallbacks: allowFallbacks, ephemeral: ephem) }
                    c.weatherPage = { [allowFallbacks = c.allowReaderFallbacks, ephem = c.ephemeral] in try await WebPages.read($0, search: "weather forecast today", parts: "", room: 4_000, allowReaderFallbacks: allowFallbacks, ephemeral: ephem) }
                    c.knowsCookies = { host in await BrowserStore.shared.hasCookies(host) }
                    c.browserInUse = { [weak self] in self?.browserTask != nil }
                    c.reply = replyToken
                    c.scheduled = self.run != nil; c.resumed = goesOn
                    c.voice = spokenTurn
                    c.reminders = app.reminders
                    c.correction = { [app, model, on, question, earlier, unowned self] a in
                        guard self.run == nil else { return nil }
                        let server = on ?? app.settings.of(.chat), helper = app.states[server.url].list?.helper ?? model, client = app.client(server)
                        let before = entries.prefix { $0 != asked }.filter { $0.role == .assistant && $0.kind == .text }.map(\.steps)
                        return await ReminderChange.old(a, cards: ReminderChange.cards(before), message: question, before: earlier ?? "", book: app.reminders, moved: moved,
                                                        decide: { await app.decide($0, $1, seconds: $2) }, word: { q, data, secs in await client.decideWord(helper, question: q, data: data, seconds: secs) })
                    }
                    c.computer = ComputerTools.Way(
                        alone: self.run != nil, chats: app.settings.of(.chat).computer,
                        auto: { [app] name in app.settings.autoMode || ComputerTools.named(name).map { app.settings.level($0) == .auto } == true },
                        post: { [weak self] in self?.add(Entry(order: 0, role: .system, kind: .computerJob, text: $0.encode())) },
                        change: { [store] in JobNotes.change(store.context, $0, $1) },
                        ask: { [weak self] a in switch await self?.ask(a) { case .once?, .always?: true; case .no?: false; case .stopped?, nil: nil } },
                        signIn: { [weak self] address, note in guard let self else { return }; if note != nil || self.signIn.map({ ComputerWebsites.isAt(address, $0.website) }) == true { self.signIn = note } },
                        notes: { [weak self] in self?.entries.compactMap { $0.kind == .computerJob ? JobNote.of($0.text) : nil } ?? [] },
                        heard: { [weak self] n in
                            guard let self, let call = n.told, !call.isEmpty else { return false }
                            // The answer stands after the card, and some models count their calls anew in each.
                            return (self.steps + entries.drop { JobNote.of($0.text)?.work != n.work }.flatMap(\.steps)).contains { $0.id == call && ComputerTools.names.contains($0.tool) && ![.running, .waiting].contains($0.state) }
                        })
                    c.weatherBase = app.settings.weatherAddress
                    c.webSearch = tools.contains { $0.name == "web_search" }
                    c.notForMe = { [app] in NotSuggestedStore(context: app.store.context).all }
                    c.temporary = temporary; c.results = budget.resultChars
                    c.dayOrder = { Router.order }
                    c.lookupSnapshot = { [app] in
                        let access = LookupSources.Access.of(app.lock, about: self.about, links: app.links)
                        return try await LookupSources.snapshot(container: app.store.container, zone: .current, now: .now, access: access)
                    }
                    c.lookupMail = { [app] _, last, words in
                        if self.temporary { return .notSearched("This chat is temporary.") }
                        if words.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty { return .notSearched("No words were given to search mail with. Call email_search to search mail yourself.") }
                        guard let search = Tools.named(MailTools.search) else { return .notSearched("email_search is off.") }
                        let level = app.settings.level(search)
                        if level == .off { return .notSearched("email_search is off.") }
                        guard emailOffered else {
                            if app.mail.all.isEmpty { return .notSearched("No mail account is connected.") }
                            if !app.mail.offered.contains(MailTools.search) { return .notSearched("No mail account can be read.") }
                            return .notSearched("email_search is not in this run's tools.")
                        }
                        if level == .ask && !app.settings.autoMode { return .notSearched("email_search needs asking. Call email_search to ask.") }
                        let desk = app.mailDesk ?? app.mail.desk
                        let boxes = desk.boxes()
                        guard !boxes.isEmpty else { return .notSearched("No mail account is connected.") }
                        let today = Day(Date.now, .current)
                        let end = DayLookup.mailEnd(last, today: today)
                        do {
                            var fields: [JSON.Field] = [.init("text", .string(words)), .init("after", .string(DayLookup.mailAfter(end).iso)),
                                                        .init("before", .string(end.plus(days: 1).iso)), .init("all", .bool(true)), .init("limit", .int(5))]
                            guard let args = Arguments(JSON.object(fields).encoded) else { return .notSearched("Mail was not searched.") }
                            let r = try await desk.searchResult(args, loose: false)
                            if r.found > 0 { return .found(r.text) }
                            if !r.gaps.isEmpty {
                                if r.searched.isEmpty { return .notSearched(r.gaps.joined(separator: ", ") + ".") }
                                return .emptyPartial(searched: r.searched.joined(separator: ", "), missed: r.gaps.joined(separator: ", ") + ".")
                            }
                            return .empty
                        } catch { return .notSearched(error.told("")) }
                    }
                    c.setUpLink = app.setUpReach
                    #if DEBUG
                    if Debug.weatherSeed { c.weatherSources = [.init(name: "MET Norway") { _ in let w = Debug.seededWeather; return .init(text: w.text, card: w) }] }
                    #endif
                    let provider = on ?? app.settings.of(.chat), serverList = app.states[provider.url].list
                    let short = serverList?.helper ?? model
                    let helperModel = serverList?.models.first { $0.id == short }?.tools == false ? model : short
                    c.delegate = DelegateSetup(
                        model: helperModel, backend: app.chatBackend(of: helperModel, on: on), offered: tools, carries: Set(carried),
                        perm: { [app] in app.settings.level($0) }, on: { [app] in app.settings.level($0) != .off },
                        temporary: temporary, skills: app.skilled(temporary), resultChars: budget.resultChars,
                        budget: app.budget(of: helperModel, on: on), home: on == nil && app.program(of: helperModel) != nil, ephemeral: isEphemeral)
                    if has(SkillTool.name), !temporary {
                        let helperTurn = SkillTurn(app.skills, window: app.window(of: model, on: on), sent: [], tools: tools, others: app.mem.usable, fetch: { [app] in await app.mem.read($0) }) { [app] in app.settings.level($0) }
                        helperTurn.helper = true
                        c.skillHelper = { await helperTurn.answer($0) }
                    }
                    return c
                },
                level: { [app] in app.settings.level($0) }, autoMode: { [app] in app.settings.autoMode }, ask: { [weak self] in await self?.ask($0) ?? .stopped })
            agent.ephemeral = isEphemeral
            let sources = TurnSources(self, read: [folders, explained, asked?.tail ?? ""])
            agent.found = { await sources.with($0, $1) }
            agent.texts = { [weak self] now in
                guard let self else { return [] }
                return EventZones.read(entries.compactMap(\.kept).flatMap(\.rounds).flatMap(\.calls) + now) + entries.filter { $0.role == .user }.flatMap { e in e.files.filter { !$0.gone }.compactMap { FileText($0.words)?.parts.joined(separator: "\n") } + [e.text] }
            }
            agent.sources = { [weak self] names, now in
                guard let self else { return [] }
                let asked = entries[..<min(at + 1, entries.count)].filter { $0.role == .user }.suffix(3)
                func papers(_ e: Entry) -> ActCheck.Source? { let t = e.files.filter { !$0.gone }.compactMap { FileText($0.words)?.parts.joined(separator: "\n") }.joined(separator: "\n"); return t.isBlank ? nil : .init(name: "The paper", text: t) }
                let here = now.compactMap(ActCheck.source) + (asked.last.flatMap(papers).map { [$0] } ?? [])
                if names { return here }
                let said = here + asked.dropLast().map { ActCheck.Source(name: ActCheck.message, text: Quote.split($0.text).typed) }
                return here.isEmpty ? said + asked.dropLast().compactMap(papers) + entries[..<at].compactMap(\.kept).suffix(2).flatMap(\.rounds).flatMap(\.calls).compactMap(ActCheck.source) : said
            }
            agent.reads = { [weak self] now in
                guard let self else { return [] }
                return now.compactMap(ActCheck.source) + entries[..<at].compactMap(\.kept).suffix(2).flatMap(\.rounds).flatMap(\.calls).compactMap(ActCheck.source)
            }
            agent.word = { [app, model, on, spokenTurn] q, data, seconds in
                let server = on ?? app.settings.of(.chat), helper = spokenTurn ? nil : app.states[server.url].list?.helper
                return switch await app.client(server).decideWord(helper ?? model, question: q, data: data, seconds: seconds) { case .yes: true; case .no: false; default: nil }
            }
            agent.zoned = { [app, model, on] q in
                let server = on ?? app.settings.of(.chat), helper = app.states[server.url].list?.helper ?? model, client = app.client(server)
                return await EventZones.judge(q) { await client.copyWords(helper, question: $0, data: $1, seconds: EventZones.seconds) }
                    word: { await client.decideWord(model, question: $0, data: $1, seconds: EventZones.seconds) }
            }
            agent.made = wants?.0; agent.alone = wants.map { !$0.1 }
            agent.spoken = spokenTurn; agent.heard = own; agent.retold = LiveText.retold
            let begun = GoOn.begun(entries, at: at, broken)
            agent.begun = begun.at == at ? nil : begun
            let above = entries[..<at], kept = spokenTurn ? [] : above.filter { $0.kind == .memory }.suffix(4).map { AboutMe.kept + $0.text.prefix(200) }
            agent.doneBefore = ([DoneCheck.was(above.flatMap(\.steps))] + kept).filter { !$0.isEmpty }.joined(separator: "\n")
            agent.mayLook = folders.isEmpty && seeing == nil && !DoneCheck.looked(above.last { $0.role == .assistant }?.steps ?? []) && entries[...at].filter { $0.role == .user }.suffix(2).allSatisfy { $0.kind != .photo && $0.files.isEmpty }
            agent.language = { [own = app.phone.own] in PhoneVoices.tell($0, own: own) ?? "en" }
            let talked = entries[..<at].filter { ($0.role == .user || $0.role == .assistant) && !$0.text.isBlank }, open: [Entry] = spokenTurn && !own.isEmpty ? talked.reversed().prefix { $0.role == .user }.reversed() : []
            if spokenTurn, !own.isEmpty { agent.wish = DoneCheck.wish(open.map(\.text), own) }
            agent.saidBefore = DoneCheck.before(entries[..<(open.first.flatMap { o in entries.firstIndex { $0 === o } } ?? begun.at)].last { $0.role == .user && !$0.text.isBlank }?.text ?? "", entries[..<begun.at].last { $0.role == .assistant && !$0.text.isEmpty }?.text ?? "")
            agent.saidLately = entries[..<at].filter { $0.role == .user && !$0.text.isBlank && $0.text != LiveText.noTranscript }.suffix(2).map(\.text)
            agent.justBefore = above.last { $0.role == .assistant }?.steps ?? []
            agent.came = entries.prefix(at + 1).flatMap(\.came)
            agent.answerBefore = above.last { $0.role == .assistant && $0.kind == .text }?.text ?? ""
            agent.asking = spokenTurn && !own.isEmpty
            agent.changedBefore = DoneCheck.changed(entries[..<at].flatMap(\.steps))
            agent.keptBefore = entries.contains { $0.kind == .memory }
            agent.unseenBefore = entries[..<at].contains { $0.role == .assistant && $0.text.contains(AskedTime.unseen) }
            // Also an answer that is made anew has read only what stands above it.
            let read = Array(entries.prefix(at + 1)), folder = !folders.isEmpty, looks = seeing != nil
            agent.outside = { Outside.of(read, now: $0, folder: folder, photo: looks) }
            agent.scheduled = self.run.map { .init(tries: !$0.resumed, billed: app.settings.search.billed) }
            // This turn goes on with one that was cut, so what may have been done there is not done again.
            if goesOn { agent.unsure = CutStep.unsure(cutTurns(to: at)) }
            if let unasked = Unasked.now {
                agent.allowed = { [app, model, on, earlier] tool, summary in
                    let server = on ?? app.settings.of(.chat)
                    let helper = app.states[server.url].list?.helper ?? model, client = app.client(server)
                    return await unasked.asked(before: earlier ?? "", tool: tool.label, summary: summary) { await app.decide($0, $1, seconds: $2) } word: { await client.decideWord(helper, question: $0, data: $1, seconds: $2) }
                }
            }
            if self.run == nil {
                agent.checkAsked = { [app, model, on, question, earlier, unrestrained] tool, summary in
                    let server = on ?? app.settings.of(.chat)
                    let helper = app.states[server.url].list?.helper ?? model
                    let client = app.client(server)
                    return await AskCheck.allow(
                        message: question, previous: earlier ?? "", tool: tool.label, summary: summary,
                        unrestrained: unrestrained,
                        decide: { await app.decide($0, $1, seconds: $2) },
                        word: { q, data, secs in await client.decideWord(helper, question: q, data: data, seconds: secs) }
                    )
                }
            }
            if let redo {
                await redoStep(redo, tools.first { $0.name == redo.step.tool }, agent)
                steps = []
                return
            }
            func run(photos: Bool) async throws {
                agent.sees = photos
                if another == nil { agent.shorter = { [weak self] e in
                    guard let self else { return nil }
                    app.tooLong(model, e, sent: size(turns) + block)
                    guard await sumUpNow(app.budget(of: model), force: true) else { return nil }
                    turns = replayed(); system = sent
                    return front(photos, false)
                } }
                let silence = Silence { q in Task { @MainActor [weak self] in self?.quiet = q } }
                let watcher = Task { await silence.watch() }
                defer { watcher.cancel(); quiet = false }
                try await Silence.$current.withValue(silence) { try await agent.run(front(photos, calls), plain: calls ? front(photos, false) : nil, first: first) { [self] e in
                    // Everything but this comes after the server has read the prompt.
                    if case .added(_, _, _, _) = e {} else { app.connections.tools.sent(id); reached?() }
                    switch e {
                    case .text(let t): if waitsFor == LiveText.loadsChat { waitsFor = nil }; say(t); if !t.isBlank { broken?.settle() }
                    case .unsay(let n): full.takeBack(n); streaming = full; unheard?()
                    case .hold(let on): waits?(on)
                    case .card(let c): show(c)
                    case .document(let d): show(d)
                    case .reworded(let t): full = t; streaming = t
                    case .steps(let s):
                        if waitsFor == LiveText.loadsChat { waitsFor = nil }
                        // How far a step is on its way is not worth a write.
                        let moved = s.map(\.state) != steps.map(\.state)
                        steps = s; atStep = seen
                        if moved { keepSteps() }
                    case .rounds(let r):
                        if another == nil {
                            if r.count > rounds.count { roundAt = steps.count }
                            rounds = r; keepSteps()
                        }
                    case .thought(let t): if another == nil { thought = t }
                    case .tools(let yes): app.learnTools(model, yes, on: on)
                    case .strict(let yes): app.learnStrict(model, yes, on: on)
                    case .inWords(let worked): app.learnWords(model, worked, on: on)
                    case .plain(let e): if e.tooLong { if another == nil { app.tooLong(model, e, sent: size(turns) + block); entries.forEach { $0.kept = nil } } } else { app.refusedCalls(model, e.code, on: on) }
                    case .remembered(let t): remembered.append(t)
                    case .mayRemember(let o): if !offers.contains(where: { AboutMe.flat($0.text) == AboutMe.flat(o.text) }) { offers.append(o) }
                    case .selfHelp: break
                    case .added(let names, let order, let marked, let pending) where another == nil: carry(names, order: order, marked: marked, pending: pending)
                    case .added(_, _, _, _): break
                    case .usage(let u): if !temporary { app.last = LastTurn(model: model, usage: u, tools: tools.count) }
                    case .counted(let real, let est): app.counted(model, real: real, est: est, on: on)
                    case .finished(let m, let cut, let asks): served = m; why = cut; self.asks = asks || cardWaits
                    }
                } }
            }
            do { try await run(photos: caps.vision) } catch let e as ServerError where e.service == .closed {
                app.closed(model, on: on)
                throw e
            } catch let e as ServerError where caps.vision && full.isEmpty && steps.isEmpty && PhotoRefusal.told(e) && (seeing != nil || entries.contains(where: { $0.role == .user && ($0.file != nil || $0.files.contains { !$0.shots.isEmpty }) })) {
                app.refusedPhoto(model, on: on)
                // It was to stand in, so the message waits for the computer instead.
                if on != nil, let typed, hadPhoto(), !app.caps(of: model, on: on).vision, takeBack(typed) { held = true; return }
                if hadPhoto() || seeing != nil { throw ServerError(kind: .refused, code: e.code, message: another != nil ? "It cannot read photos." : "This model could not read the photo. Pick another chat model in Settings and try again.") }
                // Only an older message has a photo, or the pictures are pages of a file, so the chat goes on without it.
                try await run(photos: false)
            }
            if !full.isEmpty, let note = skill?.undone(steps), !note.isEmpty { say(note) }
            // The window may be another one now.
            if another == nil { room = (app.budget(of: model), block) }
        } catch is CancellationError {
            let t = HalfTurn(steps: steps, rounds: rounds, from: roundAt).cut(person: cut != .time)
            steps = t.steps; rounds = t.rounds
            why = cut?.why
        } catch {
            if (error as? ServerError)?.kind == .unreachable {
                app.connections.tools.offline()
                // The connection can also have been lost while the server is there. Then it may have seen the question, and only a person asks twice.
                let there = on ?? app.settings.of(.chat)
                if app.link(of: there) != .down { await app.refresh(there, quiet: true) }
                if let typed, app.link(of: there) == .down, full.isEmpty, steps.isEmpty, rounds.isEmpty, takeBack(typed) { held = true; return }
            }
            passes = (error as? ServerError)?.passes == true
            why = app.told(error, Self.unknown); service = (error as? ServerError)?.service; sameSignFault = error is SameSignFault
            let serverId = (on ?? app.settings.of(.chat)).id
            if let service { SelfHelpFaults.record("server", serverId, service.rawValue) } else if (error as? ServerError)?.kind == .unreachable { SelfHelpFaults.record("server", serverId, "not_answering") }
        }
        if why == nil, service == nil { SelfHelpFaults.clear("server", (on ?? app.settings.of(.chat)).id) }
        for s in statusCards.values { add(Entry(order: 0, role: .system, kind: .selfHelp, text: s)) }
        // However the turn ended: what it found is there for the next question.
        if !rounds.isEmpty || !thought.isEmpty { entries.last { $0.role == .user }?.kept = KeptTurn(rounds: rounds, thought: thought) }
        // A card that was stopped on its way is no word of the answer.
        let written = await documents.close()
        let words = [(Task.isCancelled ? seen : full).trimmingCharacters(in: .whitespacesAndNewlines), written.text].filter { !$0.isEmpty }.joined(separator: "\n\n")
        if words.isEmpty { broken?.undo() }
        if let another, let reason = why {
            let stands = above.isEmpty ? "" : " Your first answer stands."
            why = reason + stands
            // Nothing came, so nothing is added to the chat.
            if words.isEmpty, steps.isEmpty, written.cards.isEmpty { let called = Self.named(another, on ?? app.settings.of(.chat)); hint = (service == nil ? "\(Self.first(called)) did not answer. " : "Asked \(called). ") + reason + stands; why = nil }
        }
        if !words.isEmpty || !steps.isEmpty {
            let e = Entry(order: 0, role: .assistant, text: words)
            e.steps = looked + steps; e.model = served; e.asked = model; e.cost = meter.total
            add(e)
            if app.settings.connectedLine { app.settings.connectedLine = false }
            if another == nil, let turnAskedId, pendingMailOfferForAsked == turnAskedId {
                mailOfferEntries.insert(e.id)
                pendingMailOfferForAsked = nil
            }
        }
        cards.forEach { add(Entry(order: 0, role: .system, kind: .card, text: $0)) }
        written.cards.forEach { add(Entry(order: 0, role: .system, kind: .document, text: $0.kept)) }
        if let r = reading, r.doc == nil { reading = nil }
        let bills = readBills; readBills = []
        bills.forEach { _ = put($0) }
        let letters = readLetters; readLetters = []
        letters.forEach(put)
        if let n = signIn { add(Entry(order: 0, role: .system, kind: .computerSignIn, text: n.encode())) }
        signIn = nil
        let shopCards = readShopCards; readShopCards = []
        for (kind, text) in shopCards { add(Entry(order: 0, role: .system, kind: kind, text: text)) }
        slips.forEach(put)
        slips = []
        remembered.forEach { add(Entry(order: 0, role: .system, kind: .memory, text: $0)) }
        remembered = []
        offers.forEach { add(Entry(order: 0, role: .system, kind: .memoryOffer, text: $0.encode())) }
        offers = []
        // Stop is for the research too. What iOS ended can go on.
        if let q = planned, !Task.isCancelled || cut == .time { research(q) }
        if let why { fault(why, cut: (!words.isEmpty || another == nil && steps.contains { $0.state == .done || $0.state == .unsure }) && !sameSignFault, service, asked: model) }
        else if another == nil, redo == nil, self.run == nil, !Task.isCancelled { offerFolder(); offerGift() }
        if let room { tidy(room.budget, room.block) }
    }
    func put(_ s: FolderSlip) {
        let e = Entry(order: 0, role: .system, kind: .folder, text: s.text)
        add(e); place = e.id
    }
    static let track = "Keep track of this", trackNote = "A folder for what this chat is about"
    /// Whether a folder can be started here now.
    var tracks: Bool { !temporary && !busy && scanning == nil && app.folders.starts && entries.contains { $0.role == .user && !$0.text.isBlank } }
    /// Finds the matter that this chat is about and puts the card of a folder in it, the same that asking for it by words leads to.
    func keepTrack() {
        search("Reading this chat", none: "Nothing to keep track of was found. Say what it is, like: Keep track of my laptop repair.") { [self] w, show in try await w.from(FolderTool.lines(entries), show) }
    }
    /// The same for the mail that the step `s` read.
    func keepTrack(of s: Step) {
        guard let id = MailTools.mail(of: s) else { return }
        keepTrack(mail: id)
    }
    /// Puts the mail that the step `s` read into the open folder `f`, by the person's word.
    func add(_ s: Step, to f: Folder) {
        guard let id = MailTools.mail(of: s) else { return }
        hint = nil
        Task { hint = await app.folders.put(f, mail: id) }
    }
    /// The same from the line under an answer, see `FolderOffers`. It begins with the mail that the line is about, so it finds the same matter.
    func keepTrack(_ l: FolderOffers.Line) {
        guard let chat else { return }
        keepTrack(mail: l.mail) { [app] in app.folders.offers.done(chat.id) }
    }
    private func keepTrack(mail id: String, then: @escaping () -> Void = {}) {
        search("Reading the mail", none: "No folder could be made from this mail.") { [self] w, show in
            guard let (box, mail) = try await app.mail.desk.mail(id) else { throw ToolFault("This mail is no longer in your mailbox.") }
            let f = try await w.from(box, mail, show)
            if f != nil { then() }
            return f
        }
    }
    private func search(_ line: String, none: String, _ find: @escaping (FolderWork, (String) -> Void) async throws -> Folder?) {
        guard tracks else { return }
        hint = nil; scanning = line
        scan = Task {
            do {
                let f = try await find(app.folders.work) { self.scanning = $0 }
                try Task.checkCancellation()
                if let f { put(FolderSlip(f.id)) } else { hint = none }
            } catch { if !Task.isCancelled { hint = app.folders.told(error) } }
            scanning = nil
        }
    }
    /// Takes back what the card `e` says was noted or changed in a folder. The next turns read that it is not in there.
    func undoNote(_ e: Entry) {
        guard let s = FolderSlip(e.text), let f = app.folders.folder(s.folder) else { return }
        if s.people != nil { undoPerson(e); return }
        if let p = s.plan { return tap(p, .back, e) }
        FolderTool.undoSlip(s, f, app.folders)
        if var r = s.receipt, !r.undone {
            r.undone = true
            e.text = FolderSlip(s.folder, s.noted, call: s.call, receipt: r).text
        }
        if !s.call.isEmpty { for row in entries { if let was = row.kept, let now = was.answering(s.call, FolderTool.undone) { row.kept = now } } }
        try? store.context.save()
    }
    /// A tap on the card `e` of the plan `p`.
    func tap(_ p: PlanCard, _ to: PlanCard.State, _ e: Entry) {
        guard !busy, let s = FolderSlip(e.text), let f = app.folders.folder(s.folder), let now = FolderTool.planTap(p, to, f, app.folders) else { return }
        // The plan is on its day, so an earlier one in the chat says that a newer one took its place.
        if to == .used { for row in entries where row.kind == .folder { if let o = FolderSlip(row.text), let old = o.plan?.after(now) { row.text = FolderSlip(o.folder, old).text } } }
        e.text = FolderSlip(s.folder, now).text
        if to == .back, now.state == .back, !p.call.isEmpty { for row in entries { if let was = row.kept, let now = was.answering(p.call, FolderTool.undone) { row.kept = now } } }
        try? store.context.save()
    }
    /// Puts `new` on the card that has the plan `old`, in the chat or in the answer that runs.
    private func turned(_ old: PlanCard, _ new: PlanCard) {
        for i in slips.indices where slips[i].plan == old { slips[i].plan = new }
        for e in entries.reversed() where e.kind == .folder { if let s = FolderSlip(e.text), s.plan == old { e.text = FolderSlip(s.folder, new).text; return } }
    }
    /// Active open folder in this chat, only from the chat binding when the person began it about one.
    var activeOpenFolder: Folder? {
        guard let id = about, let f = app.folders.folder(id), f.state == .kept else { return nil }
        return f
    }
    /// Copies events from a calendar receipt step `s` into `f`.
    func addCalendarReceiptToFolder(_ s: Step, to f: Folder) {
        guard f.state == .kept, let args = JSON.parse(s.arguments) else { return }
        let list = args["events"]?.items ?? [args]
        var addedIds: [Int] = []
        app.folders.word(f) { work in
            for ev in list {
                let title = (ev["title"]?.text ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
                let start = (ev["start"]?.text ?? "").replacing(" ", with: "T")
                let end = (ev["end"]?.text ?? "").replacing(" ", with: "T")
                let place = (ev["location"]?.text ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
                guard !title.isEmpty, !start.isEmpty else { continue }
                var entry = FolderEntry(kind: .plan, words: title, value: String(start.prefix(16)), quote: "", mail: 0, at: .now)
                entry.plan = Leg(type: Leg.other, name: title, from: TripSpot(address: place), end: String(end.prefix(16))).text
                addedIds.append(work.addTyped(f, entry).id)
            }
        }
        guard !addedIds.isEmpty else { return }
        let receipt = FolderReceipt(folder: f.id, action: "note", entries: addedIds)
        put(FolderSlip(f.id, addedIds, receipt: receipt))
    }
    /// The bills that the model asked to have shown in this turn.
    @ObservationIgnored var readBills: [Bill] = []
    @ObservationIgnored var readLetters: [LetterNote] = []
    @ObservationIgnored var readShopCards: [(Entry.Kind, String)] = []
    /// The website that still asks for a password at the end of the answer. One card is enough for one question.
    @ObservationIgnored private var signIn: SignInNote?
    @ObservationIgnored private var remembered: [String] = []
    @ObservationIgnored private var offers: [MemoryOffer] = []

    /// Writes down how the files of a question go out, in the size of the window that answers it first.
    private func compose(_ e: Entry, _ budget: Budget) {
        guard e.files.contains(where: { !$0.gone && $0.sent.isEmpty }) else { return }
        let all = e.files.compactMap { f in f.text.map { (file: f, text: $0) } }
        for (f, out) in zip(all, FileMessage.compose(all.map { ($0.file.name, $0.text) }, budget)) { f.file.sent = out.sent; f.file.whole = out.whole; if !temporary { store.privates.know(f.file) } }
    }
    /// The places that the app looks up by itself, see `FileMessage.places`.
    private func places(_ asked: Entry?, _ budget: Budget, reads: Bool) -> String {
        let part = (chat?.files ?? []).filter { f in !f.whole || f.entry.map { !live.contains($0) } == true }.suffix(8).compactMap { f in f.text.map { (name: f.name, text: $0, fresh: f.entry == asked) } }
        let found = FileMessage.places(part, entries.filter { $0.role == .user && $0.kind == .text }.suffix(2).map(\.text), budget, reads: reads)
        looked = found.steps.map { Step(id: "file-\($0.file)", tool: DocRead.name, arguments: JSON.obj(("file", .string($0.file))).encoded, state: .done, result: $0.said) }
        return found.tail
    }
    /// The question of this turn waits now, so there is nothing to read out.
    @ObservationIgnored private var held = false

    /// The chat up to the question at `at`, for another model. What tools said earlier is cut to the window of that model, for this one time,
    /// and it finds out for itself what the first one had found for this question.
    private func turns(to at: Int, _ budget: Budget) -> [Turn] {
        let asked = live.prefix { $0.order <= entries[at].order }
        var turns = asked.compactMap(\.turn)
        turns[turns.count - 1].kept = nil
        let with = turns.indices.filter { turns[$0].kept != nil }, kept = with.compactMap { turns[$0].kept }
        for (i, now) in zip(with, KeptTurn.fitted(kept, budget, full: size(turns) > budget.full)) { turns[i].kept = now }
        // A file that went out whole can be too long for this window.
        for (i, e) in asked.filter({ $0.turn != nil }).enumerated() where !e.files.isEmpty {
            let all = e.files.compactMap { f in f.text.map { (f.name, $0) } }, now = FileMessage.compose(all, budget).map(\.sent).joined() + e.tail
            if all.count == e.files.count, now.count < turns[i].tail.count { turns[i].tail = now }
        }
        return turns
    }

    // MARK: A long chat

    /// The entries that the model still gets as they are. What came before them is in the summary.
    var live: ArraySlice<Entry> { entries.drop { $0.order <= chat?.summed ?? -1 } }
    /// The first of them, when there is a summary.
    var resumes: UUID? { chat.flatMap { $0.summed >= 0 ? live.first?.id : nil } }
    /// The system message as it goes out.
    var sent: String { Summary.system(chat?.system ?? "", chat?.summary ?? "") }
    var carried: [String] { chat?.carries.split(separator: ",").map(String.init) ?? [] }
    private func carry(_ names: [String], order: [String]? = nil, marked: [String]? = nil, pending: [String]? = nil) {
        if let order {
            chat?.carries = order.joined(separator: ",")
            if let marked { chat?.markedTools = marked.joined(separator: ",") }
            if let pending { chat?.pendingTools = pending.joined(separator: ",") }
            return
        }
        let had = carried, new = names.filter { !had.contains($0) }
        if !new.isEmpty { chat?.carries = (had + new).joined(separator: ",") }
    }
    /// The questions that the decision model was asked about. One that is answered again has what it got then.
    @ObservationIgnored private var sensed: Set<UUID> = []
    /// The questions the decision model said could be answered with places to go to, see `NotForMe.tail`.
    @ObservationIgnored private var suggestsPlaces: Set<UUID> = []
    /// What the decision model said of the questions: whether they are about the user's own health. Without its word the words count.
    @ObservationIgnored private var ownHealth: [UUID: Bool] = [:]
    /// The same: whether they ask for the user's own notes about somebody, see `PrivateNotes.elsewhere`.
    @ObservationIgnored private var ownNotes: [UUID: Bool] = [:]
    /// The same: which folders the questions are about, see `FolderMeant`.
    @ObservationIgnored private var saidFolders: [UUID: [UUID: FolderMeant.Said]] = [:]
    private func hasFile(_ e: Entry) -> Bool { e.kind == .photo || e.file != nil || !e.files.isEmpty || seeing != nil }
    private func asksHealth(_ e: Entry) -> Bool { ownHealth[e.id] ?? HealthFacts.asked(e.personWords) }
    private(set) var mailOfferEntries: Set<UUID> = []
    @ObservationIgnored private var pendingMailOfferForAsked: UUID?

    func recordSuggestionShown(_ kind: OfferKind, entryId: UUID) { recordSuggestionShown(kind.rawValue, entryId: entryId) }
    func declineSuggestion(_ kind: OfferKind, entryId: UUID) { declineSuggestion(kind.rawValue, entryId: entryId) }
    func acceptSuggestion(_ kind: OfferKind, entryId: UUID) { acceptSuggestion(kind.rawValue, entryId: entryId) }
    func recordSuggestionShown(_ kind: SuggestionKind, entryId: UUID? = nil) { recordSuggestionShown(kind.rawValue, entryId: entryId) }
    func declineSuggestion(_ kind: SuggestionKind, entryId: UUID? = nil) { declineSuggestion(kind.rawValue, entryId: entryId) }
    func acceptSuggestion(_ kind: SuggestionKind, entryId: UUID? = nil) { acceptSuggestion(kind.rawValue, entryId: entryId) }

    private func recordSuggestionShown(_ kind: String, entryId: UUID?) {
        let nowMs = Int64(Date.now.timeIntervalSince1970 * 1_000)
        app.settings.suggestionLedger = app.settings.suggestionLedger.recordShown(kind: kind, offeredAt: nowMs, chatId: chat?.id.uuidString ?? "", messageId: entryId?.uuidString ?? "")
    }
    private func declineSuggestion(_ kind: String, entryId: UUID?) {
        let nowMs = Int64(Date.now.timeIntervalSince1970 * 1_000)
        app.settings.suggestionLedger = app.settings.suggestionLedger.decline(kind: kind, nowMs: nowMs, chatId: chat?.id.uuidString ?? "", messageId: entryId?.uuidString ?? "")
    }
    private func acceptSuggestion(_ kind: String, entryId: UUID?) {
        let nowMs = Int64(Date.now.timeIntervalSince1970 * 1_000)
        app.settings.suggestionLedger = app.settings.suggestionLedger.accept(kind: kind, nowMs: nowMs, chatId: chat?.id.uuidString ?? "", messageId: entryId?.uuidString ?? "")
    }

    /// Gives the chat the tools that a question needs and the chat lacks, see `Sensor`. Returns the tools newly carried for this message.
    @discardableResult private func sense(_ asked: Entry, _ tools: [Tool], _ budget: Budget, gated: Bool = false, native: Bool = true) async -> [String] {
        guard Sensor.worth(asked.text, gated: gated), !sensed.contains(asked.id) else { return [] }
        // A spoken turn does not wait for a look at every missing tool: it took 2.8 seconds of silence for each question and added nothing. The model has `more_tools`.
        let kit = ToolKit.of(tools, budget, extra: carried, gives: native), missing = spokenTurn && !gated ? [] : kit.missing
        func contactsFallback() -> [String] {
            guard missing.contains(where: { $0.name == ContactsRead.name }), ToolShort.wantsContacts(asked.text) else { return [] }
            return [ContactsRead.name]
        }
        guard app.list?.decider != nil else {
            let fallback = contactsFallback()
            guard !fallback.isEmpty else { return [] }
            sensed.insert(asked.id)
            let had = carried, names = kit.added + kit.add(fallback)
            carry(names)
            return names.filter { !had.contains($0) }
        }
        let askPlaces = !NotSuggestedStore(context: app.store.context).all.isEmpty
        let mayFolders = !temporary && run == nil && app.settings.level(FolderTool.tool) != .off
        let askHealth = mayFolders && HealthFacts.own(app.folders.work.all) != nil
        let askNoted = mayFolders && PrivateNotes.mayAsk(asked.personWords, app.folders.work.all, about: about)
        let asks = mayFolders ? FolderMeant.asks(asked.text, app.folders.work.all, own: about, file: hasFile(asked)) { app.folders.work.due($0) } : []
        // Nothing else is asked for a spoken turn, so there the question goes out only when a name has to be told from the same word elsewhere: a number and the folder of the chat are sure.
        let folders = spokenTurn && !asks.contains(where: \.about) ? [] : asks
        guard !missing.isEmpty || askPlaces || askHealth || askNoted || !folders.isEmpty else { return [] }
        sensed.insert(asked.id)
        let checkMail = !temporary && app.mail.all.isEmpty && app.caps.tools
            && SuggestionRules.mayConsider(
                ledger: app.settings.suggestionLedger,
                kind: .mail,
                suggestionsEnabled: app.settings.suggestionsOn,
                nowMs: Int64(Date.now.timeIntervalSince1970 * 1_000)
            )
        let said = await app.decide(Sensor.questions(missing.map { ($0.name, $0.description) }, checkMissingMail: checkMail, services: Sensor.services(missing)) + (askPlaces ? [Sensor.placesQuestion] : []) + (askHealth ? [Sensor.healthQuestion, Sensor.healthOther] : []) + (askNoted ? [Sensor.notedQuestion] : []) + FolderMeant.questions(folders), Sensor.state(asked.text), seconds: Sensor.seconds)
        if !Task.isCancelled {
            if askPlaces, Sensor.wantsPlaces(said) { suggestsPlaces.insert(asked.id) }
            let none = [.silent, .missing, .unread].contains(said)
            if askNoted { ownNotes[asked.id] = Sensor.wantsNotes(said) }
            if !folders.isEmpty { saidFolders[asked.id] = FolderMeant.said(said, folders) }
            if askHealth, !none { ownHealth[asked.id] = Sensor.wantsHealth(said, text: asked.text) }
            let fallback = none ? contactsFallback() : []
            let order = none && gated ? fallback + Sensor.undecided.filter { n in missing.contains { $0.name == n } } : none ? fallback : Sensor.ordered(said, missing, all: tools)
            // Those that the chat has from the start stay before what comes now, so that it cannot push them out.
            let had = carried, names = kit.added + kit.add(order)
            carry(names)
            if checkMail, Sensor.wantsMailOffer(said) { pendingMailOfferForAsked = asked.id }
            return names.filter { !had.contains($0) }
        }
        // Stopped before the answer: Try again asks once more.
        sensed.remove(asked.id)
        return []
    }
    /// About how many tokens a turn reads, without the tools.
    private func size(_ turns: [Turn]) -> Int { turns.reduce(Budget.tokens(sent)) { $0 + $1.tokens } }

    /// Cuts what tools said to its share of the window, and to the newest turn when the chat is full. True when it is full all the same.
    private func fitKept(_ budget: Budget, _ block: Int) -> Bool {
        let with = live.filter { $0.keptData != nil }, turns = with.compactMap(\.kept)
        func full() -> Bool { size(live.compactMap(\.turn)) + block > budget.full }
        let over = full()
        guard !turns.isEmpty, with.count == turns.count else { return over }
        for (e, now) in zip(with, zip(turns, KeptTurn.fitted(turns, budget, full: over))) where now.0 != now.1 { e.kept = now.1 }
        return over && full()
    }
    /// Before a message goes out. Only a chat that would not fit has to wait for its summary, and one that comes to a model with less room.
    private func makeRoom(_ budget: Budget, _ block: Int) async throws {
        guard let chat else { return }
        func tight() -> Bool { fitKept(budget, block) && (budget.overflows(size(live.compactMap(\.turn)) + block) || app.sentWith[chat.id].map { $0 > budget.window } == true) }
        if tight() { await sumUpNow(budget) { tight() } }
        try Task.checkCancellation()
        app.sentWith[chat.id] = budget.window
    }
    /// For an answer that waits for it. One summary may be on its way, and then `still` says whether another is needed.
    @discardableResult private func sumUpNow(_ budget: Budget, force: Bool = false, still: () -> Bool = { true }) async -> Bool {
        waitsFor = "Summing up the older messages"
        defer { waitsFor = nil }
        await tidying?.value
        return still() ? await sumUp(budget, force: force) : true
    }

    /// The tools that this chat could have now.
    func offered(_ caps: Caps, _ id: String, another: Bool = false) async throws -> [Tool] {
        let localReady = app.onDeviceModelAvailable()
        let tempState = temporary ? effectiveTempPrivacy : nil
        let allowsExternal = tempState.map { !$0.localOnly && $0.researchAndTools } ?? true
        let others = caps.tools && allowsExternal ? try await app.connections.offered(id).filter { app.settings.level($0) != .off } : []
        let cal = app.calendarOffer
        var base = Tools.offered(caps, app.settings.level, mail: app.folders.tools, temporary: temporary, calendar: cal.read, calendarWrite: cal.write, contacts: app.contactsOffer, privacy: tempState, localModelAvailable: localReady)
        let hasHealth = app.store.folders.contains { $0.isHealth }
        let web = DoctorTool.searchOn(app)
        if !temporary, DoctorTool.available(hasHealthFolder: hasHealth, hasWebSearch: web, carried: GaveWay.had(DoctorTool.name, carried)) {
            base.append(DoctorTool.tool)
        }
        let computer = temporary || !caps.tools ? [] : ComputerTools.of(id).filter { app.settings.level($0) != .off }
        return base.filter { !another || !$0.plans } + (temporary ? [] : app.mem.tools) + computer + others
    }
    /// As Live opens: makes a long chat shorter while somebody begins to speak, so that the voice does not have to wait for it.
    func prepare() {
        guard !busy, !empty, let chat else { return }
        Task {
            let model = app.model(.chat), budget = app.budget(of: model)
            guard let tools = try? await offered(app.caps(of: model), chat.id.uuidString.lowercased()), !busy else { return }
            tidy(budget, tools.isEmpty ? 0 : ToolKit.of(tools, budget, extra: carried).tokens)
        }
    }

    @ObservationIgnored private(set) var tidying: Task<Void, Never>?
    /// After an answer, so that nobody waits for it.
    private func tidy(_ budget: Budget, _ block: Int) {
        guard fitKept(budget, block), tidying == nil else { return }
        tidying = Task {
            let grace = UIApplication.shared.beginBackgroundTask { self.tidying?.cancel() }
            _ = await sumUp(budget)
            UIApplication.shared.endBackgroundTask(grace)
            tidying = nil
        }
    }
    /// Puts all but the last few messages into the summary. What stays as it was begins with a question, because some chat templates refuse
    /// an answer at the start. `force` leaves little, for a chat that the server refused as too long.
    private func sumUp(_ budget: Budget, force: Bool = false) async -> Bool {
        guard let chat else { return false }
        let all = live.compactMap { e in e.turn.map { (entry: e, turn: $0) } }
        // A question begins with its first photo.
        func begins(_ i: Int) -> Bool { all[i].turn.role == .user && (i == 0 || !all[i - 1].turn.leads) }
        guard var at = all.indices.last(where: { begins($0) && (force || $0 <= all.count - budget.keepLast) }) else { return false }
        // The newest question, and the one before it when that is short.
        if force, let before = all.indices[..<at].dropFirst().last(where: begins), size(all[before...].map(\.turn)) < budget.window / 2 { at = before }
        guard at > (force ? 0 : 2) else { return false }
        let model = app.list?.helper ?? app.model(.chat), session = "\(chat.id.uuidString.lowercased())-sum"
        var text = Summary.text(chat.summary)
        // The rest of its window is for the summary so far and the new one.
        for new in Summary.portions(all[..<at].map { Prompt.saidOn($0.entry.created) + Summary.said($0.turn) }, app.window(of: model) / 2) {
            var said = ""
            do {
                for try await e in app.server.chat(ChatRequest(model: model, messages: [Prompt.message(.user, Summary.request(budget.summaryWords, soFar: text, new))], session: session, maxOut: budget.maxOut, intent: "background", ephemeral: isEphemeral)) { said.collect(e) }
            } catch { return false }
            text = said.trimmingCharacters(in: .whitespacesAndNewlines)
            // The chat can be gone by now.
            if text.isEmpty || Task.isCancelled || chat.isDeleted || chat.modelContext == nil { return false }
        }
        let old = entries.prefix { $0 != all[at].entry }
        chat.summary = Summary.join(text, files: old.flatMap(\.files).filter { !$0.gone }.map(\.name), documents: chat.papers.map(\.name))
        chat.summed = all[at].entry.order - 1
        old.forEach { $0.kept = nil }
        try? store.context.save()
        return true
    }

    /// What the question of this turn needs a tool for: the search that was picked or found, or what the app finds while the model starts to answer.
    private func needed(_ asked: Entry?, _ tools: [Tool], picked: Bool, wishes: Bool, _ model: String, _ on: ModelServer?) -> FirstTool? {
        let writes = tools.contains { $0.name == DocWrite.name }, photos = entries.contains { $0.role == .user && $0.file != nil }, drawn = entries.contains { $0.kind == .picture && $0.file != nil }, text = asked?.text ?? ""
        let able = Need.able(tools, photo: hadPhoto()).filter { $0 != .read || !PageReading.address(text).isEmpty }, picked = picked && tools.contains { $0.name == Need.search.tool }
        guard picked || (wishes && !able.isEmpty && !text.isBlank) else { return nil }
        let state = Need.state(text, photos: photos, attached: hadPhoto(), drawn: drawn, document: chat?.documents.isEmpty == false)
        let askedId = asked?.id
        let askMail = !picked && !temporary && app.mail.all.isEmpty && app.caps.tools
            && SuggestionRules.mayConsider(
                ledger: app.settings.suggestionLedger,
                kind: .mail,
                suggestionsEnabled: app.settings.suggestionsOn,
                nowMs: Int64(Date.now.timeIntervalSince1970 * 1_000)
            )
            && Sensor.worth(text) && askedId.map { !sensed.contains($0) } == true
        // The chat may be closed while the decision model is asked.
        let heard = picked ? nil : Task { [app, weak self] in
            let questions = able.map(\.question) + (writes ? [Need.document] : []) + (askMail ? [Sensor.missingMailQuestion] : [])
            let said = await app.decide(questions, state, seconds: Need.seconds), need = Need.of(text, able, said)
            if need == nil, writes, Need.writes(said), !Task.isCancelled { self?.waitsFor = "Thinking about the document" }
            if askMail, Sensor.wantsMailOffer(said), !Task.isCancelled, let askedId { self?.pendingMailOfferForAsked = askedId }
            return need
        }
        return FirstTool(picked: picked ? .search : nil, asked: heard, mayRead: able.contains(.read), found: { if $0 == .search { asked?.found = true } }) { [weak self] wish in
            guard let self else { return JSON.obj() }
            return switch wish {
            case .picture: .obj(("prompt", .string(text)))
            case .read: .obj(("source", .string(PageReading.address(text))))
            case .search: .obj(("query", .string(await query(model, on))))
            // The tool reads the position, or says that the message names a place, and the model calls it again with that place.
            case .weather: await weatherPlace(model, on).map { .obj(("place", .string($0))) } ?? .obj()
            case .place: .obj()
            case .report: .obj(("question", .string(await query(model, on, SearchCheck.ask))))
            }
        }
    }
    /// What to search for or to research when the model did not say. A first message says it all. A later one may lean on those before it, so the model writes it out.
    private func query(_ model: String, _ on: ModelServer?, _ how: String = SearchCheck.write) async -> String {
        let texts = entries.filter { $0.role == .user && $0.kind == .text }.map(\.text), last = String((texts.last ?? "").prefix(SearchCheck.most))
        guard texts.count > 1, let chat else { return last }
        let said = await app.client(on ?? app.settings.of(.chat)).ask(model, how, texts.suffix(4).map { "- \($0.prefix(400))" }.joined(separator: "\n"), session: "\(chat.id.uuidString.lowercased()).query", seconds: 6)
        let tidy = SearchCheck.tidy(said ?? "")
        return tidy.isEmpty ? last : tidy
    }
    /// The place that the messages name for a weather call the app makes by itself, nil for where the person is.
    private func weatherPlace(_ model: String, _ on: ModelServer?) async -> String? {
        let texts = entries.filter { $0.role == .user && $0.kind == .text }.map(\.text)
        guard let chat, !texts.isEmpty else { return nil }
        let said = await app.client(on ?? app.settings.of(.chat)).ask(model, WeatherTool.placeAsk, texts.suffix(4).map { "- \($0.prefix(400))" }.joined(separator: "\n"), session: "\(chat.id.uuidString.lowercased()).query", seconds: 6)
        let place = WeatherTool.placeSaid(said)
        return place.isEmpty ? nil : place
    }
    /// A text answer to a Search message that no finished search stands behind.
    func unsearched(_ e: Entry) -> Bool {
        guard e.role == .assistant, e.kind == .text, !e.text.isEmpty, let at = entries.firstIndex(of: e),
              entries[..<at].last(where: { $0.role == .user }).map({ $0.search || $0.found }) == true else { return false }
        return !SearchCheck.searched(e.steps)
    }

    private static let unknown = "Something went wrong. Try again."
    private func fault(_ why: String, cut: Bool, _ reason: ServiceFault? = nil, asked: String? = nil, at: ModelServer? = nil) {
        let e = Entry(order: 0, role: .system, kind: .fault, text: why)
        e.cut = cut; e.reason = reason?.rawValue; e.asked = asked
        if let at, at.id != app.settings.of(.chat).id { e.place = at.id }
        add(e)
    }

    /// The text on screen follows at most twenty times a second, so a fast model does not lay the thread out for every token.
    private static let frame = Duration.milliseconds(50)
    private func say(_ t: String) {
        full += t
        heard?(t)
        guard flush == nil else { return }
        flush = Task {
            try? await Task.sleep(for: Self.frame)
            guard !Task.isCancelled else { return }
            streaming = seen; flush = nil
        }
    }

    /// The newest answer is a card and no word, which a voice cannot say.
    var onlyCard: Bool {
        let new = entries.reversed().prefix { $0.role != .user }
        return new.contains { $0.kind == .card } && !new.contains { $0.kind == .fault || $0.role == .assistant && !$0.text.isBlank }
    }

    // MARK: Cards

    /// The words so far, without a card that the model is writing into them.
    private var seen: String { CardNet.wantsJSON(entries.last { $0.role == .user }?.text ?? "") ? full : CardText.soFar(full) }
    /// A model that corrects itself sends the card again, and then only the newest stands.
    private func show(_ card: String) {
        func key(_ kept: String) -> String? { if case .shown(let c) = Cards.load(kept), !c.head.title.isEmpty { "\(c.type) \(c.head.title)" } else { nil } }
        if let k = key(card) { cards.removeAll { key($0) == k } }
        cards.append(card)
        if case .shown(.chart(let chart)) = Cards.load(card) {
            let k = key(card) ?? chart.head.title
            talking?.rich.chartReady(chart, key: k, stepId: steps.last(where: { $0.tool == Cards.name })?.id, turn: richTurn)
        }
    }
    /// Sends what was picked on a card, once. It does not wait for the server: the card would be used up and nothing said.
    func pick(_ e: Entry, _ picks: [Int]) {
        guard !busy, e.picks == nil, case .shown(let card) = Cards.load(e.text), let words = Cards.picked(card, picks) else { return }
        e.picks = picks
        submit(words, waits: false)
    }

    // MARK: Documents

    /// A document that is open: one of the chat, or the call that is still writing it.
    struct Reading: Identifiable, Equatable { let id = UUID(); var doc: UUID?, key = "" }

    /// Keeps the words of an answer as a document, without the model, and opens it.
    func keep(_ e: Entry) {
        guard let chat else { return }
        let d = Document(name: DocCall.title(of: e.text) ?? chat.title, about: DocCall.about(of: e.text), kind: .markdown)
        store.context.insert(d)
        d.chat = chat
        d.add(String(CardsAside.with(e.text, CardsAside.markdown(CardsAside.lines(e.steps, e.text, locked: app.lock.isShut))).prefix(DocWrite.most)), whole: true)
        add(Entry(order: 0, role: .system, kind: .document, text: DocCard(doc: d.id, name: d.name, about: d.about).kept))
        reading = .init(doc: d.id)
    }

    private func show(_ d: DocLive) {
        papers.removeAll { $0.key == d.key || (d.doc != nil && $0.doc == d.doc) }
        if !d.name.isEmpty { papers.append(d) }
        // Once the document is there, the reader goes on with it.
        if let r = reading, r.doc == nil, r.key == d.key { if d.name.isEmpty { reading = nil } else { reading?.doc = d.doc } }
        if !d.busy, d.state == .done, let docId = d.doc {
            talking?.rich.documentReady(docId: docId, name: d.name, line: d.line, stepId: steps.last(where: { $0.tool == DocWrite.name })?.id, turn: richTurn)
        }
    }
    /// The model can write and change documents.
    var writes: Bool { app.caps.tools && Tools.named(DocWrite.name).map(app.settings.level) != .off }

    // MARK: Waiting for the server

    /// The eye of the last tap on Try again in this chat's line, for the server that tap asked.
    private(set) var retry = ChatRetry.away
    @ObservationIgnored private var retryToken = 0
    @ObservationIgnored private var retryWork: Task<Void, Never>?
    @ObservationIgnored var retryNow: () -> Date = { .now }
    @ObservationIgnored var retrySleep: (TimeInterval) async throws -> Void = { try await Task.sleep(for: .seconds($0)) }
    @ObservationIgnored var retryAnnounce: (String) -> Void = { AccessibilityNotification.Announcement($0).post() }

    /// Tries the chat server for the line over the box. A tap while Trying does nothing; a check already running is joined, never restarted.
    func retryServer() {
        let server = app.settings.of(.chat).id
        let started = retryNow()
        if retry.stage == .trying, retry.server == server { return }
        retryToken += 1
        let token = retryToken
        retryWork?.cancel()
        retry = ChatRetry(stage: .trying, server: server, started: started, at: started, token: token)
        retryWork = Task { [weak self] in
            guard let self else { return }
            let s = app.settings.of(.chat)
            await app.refresh(s, quiet: true)
            if Task.isCancelled { return }
            let now = retryNow()
            if retryToken != token || app.settings.of(.chat).id != server || app.link != .down {
                if retryToken == token { retry = .away }
                return
            }
            let wait = ChatRetry.tryTime - now.timeIntervalSince(started)
            if wait > 0 {
                do { try await retrySleep(wait) } catch { return }
            }
            guard retryToken == token, app.settings.of(.chat).id == server, app.link == .down else {
                if retryToken == token { retry = .away }
                return
            }
            let at = retryNow()
            retry = ChatRetry(stage: .still, server: server, started: started, at: at, token: token)
            retryAnnounce(retry.spoken(network: app.network))
            do { try await retrySleep(ChatRetry.justNow) } catch { return }
            if retryToken == token, retry.stage == .still { retry = .away }
        }
    }
    func clearRetry() {
        guard retry.stage != .away else { return }
        retryToken += 1
        retryWork?.cancel()
        retry = .away
    }
    /// Drops a result that a sleep outlived; the wall clock decides when the screen comes back.
    func expireRetry() {
        guard retry.stage == .still else { return }
        let server = app.settings.of(.chat).id
        if retry.shown(server: server, link: app.link, now: retryNow()) == .away { clearRetry() }
    }

    /// Messages that the server has not seen, the oldest first.
    private(set) var queue: [Waiting] = []
    /// The one that is being changed. It keeps its place, and nothing behind it goes out.
    var editing: Waiting?
    /// How the question of this turn was typed. With it the question can wait, should the server never see it.
    @ObservationIgnored private var typed: (at: Date, agreed: Bool)?
    static let mostWaiting = 5, full = "5 messages are waiting. Send or cancel one first."

    /// A new message waits while the server is away, and behind others that are still to go out.
    private func waits(_ mode: Mode) -> Bool { !alone(mode) && (app.link == .down || queue.contains { !$0.old }) }
    private func hold(_ w: Waiting, _ files: [Attached] = []) {
        store.context.insert(w)
        files.forEach { $0.entry = nil; $0.waiting = w }
        w.chat = chat
        chat?.changed = .now
        queue.append(w)
        queue.sort { $0.typed < $1.typed }
        try? store.context.save()
    }

    /// Sends the first one that may go by itself. The screen of the chat calls it, because an answer may need an approval.
    func sendNext() {
        guard !busy, let w = queue.first(where: { !$0.old }), w !== editing else { return }
        let by = app.link == .ok ? nil : app.spare?.uses
        guard app.link == .ok || by.map({ app.reads(w, $0) }) == true else { return }
        typed = (w.typed, w.agreed)
        // What the prompt says of the memory and the date is of the day on which the chat starts.
        if entries.isEmpty { chat?.system = system(w.text) }
        queue.removeAll { $0 === w }
        let search = w.search, files = w.files
        files.forEach { $0.waiting = nil }
        put(w.text, part: w.part, photos: w.photos, search: search, files: files, plans: w.plans.flatMap { Day($0) })
        store.context.delete(w)
        start(search ? .search : .text, another: by?.model, at: by?.server)
    }
    func change(_ w: Waiting, to text: String) {
        let t = text.trimmingCharacters(in: .whitespacesAndNewlines)
        if !t.isEmpty || !w.photos.isEmpty || !w.files.isEmpty { w.text = t }
        editing = nil
        try? store.context.save()
    }
    /// Sends one that is older than a day.
    func sendAnyway(_ w: Waiting) { w.agreed = true; try? store.context.save() }
    func cancel(_ w: Waiting) {
        if editing === w { editing = nil }
        queue.removeAll { $0 === w }
        store.delete(w)
        // A chat that never held anything else goes with it.
        if queue.isEmpty, entries.isEmpty, let c = chat {
            chat = nil
            store.delete(c)
            if !temporary, run == nil {
                draftSlot = DraftStore.key(chat: nil, exchange: exchange, secret: secret)
                if !draftValue().isEmpty { saveDraft(immediate: true) }
            } else {
                draftSlot = nil
            }
        }
        try? store.context.save()
    }
    /// Takes the question of this turn out of the thread again, when the server never saw it.
    private func takeBack(_ typed: (at: Date, agreed: Bool)) -> Bool {
        guard let q = entries.last, q.role == .user else { return false }
        let photos = self.photos(at: entries.count - 1), all = entries.suffix(1 + entries.dropLast().reversed().prefix { $0.kind == .photo }.count)
        entries.removeLast(all.count)
        hold(Waiting(text: q.text, part: q.part, photos: photos, search: q.search, typed: typed.at, agreed: typed.agreed, plans: q.plans), q.files)
        all.forEach(store.context.delete)
        try? store.context.save()
        return true
    }

    // MARK: Pictures

    /// The picture that the person picked to change, and the newest one when they put it away.
    private(set) var tapped: UUID?
    private var away: UUID?
    /// What a message with Make a picture would change: the one that was picked, else the newest.
    var changing: PictureSource? {
        if let tapped, let s = entries.first(where: { $0.id == tapped }).flatMap(PictureSource.init) { return s }
        return ImageMaker.latest(entries).flatMap { $0.entry == away ? nil : $0 }
    }
    func change(_ e: Entry) { tapped = e.id; turned = nil; mode = .image }
    func dropChange() { tapped = nil; away = ImageMaker.latest(entries)?.entry }
    /// For a change that may not have been one: draws its words on their own.
    func newPicture(_ e: Entry) {
        guard !busy, let words = e.made?.words, !words.isEmpty else { return }
        dropChange()
        submit(words, mode: .image)
    }
    /// The entry that a picture was made from, while it still has its picture.
    func origin(_ e: Entry) -> Entry? { e.made?.from.flatMap { id in entries.first { $0.id == id && $0.file != nil } } }

    /// The pictures of one request, which stand together: those in a row that were drawn from the same words. Just `e` for anything else.
    func takes(_ e: Entry) -> [Entry] {
        guard e.kind == .picture, let at = entries.firstIndex(where: { $0.id == e.id }) else { return [e] }
        func same(_ x: Entry) -> Bool { x.kind == .picture && x.text == e.text }
        return entries[..<at].reversed().prefix(while: same).reversed() + entries[at...].prefix(while: same)
    }

    /// Draws what `what` comes to, and adds each picture to the chat when it comes.
    /// Asks once before the first picture that another server draws for a chat with a computer.
    private func drawsThere() async throws {
        let now = app.settings
        guard !now.autoMode, let question = PictureServer.question(now, draws: app.does(.images)) else { return }
        let step = Step(id: "pictures", tool: "image_generate", arguments: "{}", state: .waiting)
        switch await ask(Approval(step: step, summary: question, yes: PictureServer.yes, once: true)) {
        case .once, .always: app.settings = PictureServer.agreed(app.settings)
        case .no: throw ServerError(kind: .refused, message: PictureServer.refused(now))
        case .stopped: throw CancellationError()
        }
    }
    private func draw(_ many: Int, _ what: (ImageMaker) async throws -> PictureAsk) async throws -> [Entry] {
        try await drawsThere()
        let turn = richTurn
        let stepId = steps.last(where: { $0.tool == LiveWork.imageTool })?.id
        drawing = "Drawing"
        talking?.rich.stepped(steps, drawing: drawing)
        defer { drawing = nil; drawNote = nil }
        let maker = ImageMaker(app: app, store: store, step: { [weak self] line in
            self?.drawing = line
            guard let self else { return }
            self.talking?.rich.stepped(self.steps, drawing: line)
        }, note: { self.drawNote = $0 })
        var all: [Entry] = []
        let rest = try await maker.draw(maker.plan(what(maker)), many) { data, r in
            try Task.checkCancellation()
            guard let clean = Pictures.stripMetadata(data, maxEdge: nil, quality: 0.92) else { throw ToolFault("The picture could not be prepared.") }
            let e = Entry(order: 0, role: .assistant, kind: .picture, text: r.prompt, file: try store.keep(clean, as: clean.starts(with: [0xFF, 0xD8]) ? "jpg" : "png"))
            e.model = r.model; e.made = r.made
            add(e); all.append(e)
            if !ServicePicture.isService(r.made) {
                talking?.rich.pictureAdded(entryId: e.id, file: e.file, caption: r.prompt, stepId: stepId, turn: turn, isEmpty: data.isEmpty)
            }
        }
        if let why = rest.first { hint = "\(all.count) of \(many) pictures came. \(app.told(why, Self.unknown))" }
        return all
    }
    /// Keeps a picture that a tool of a service returned, as a drawn one is kept.
    private func keepServicePicture(_ data: Data) async throws -> (KeptToolPicture, Data)? {
        guard let p = await ServicePicture.drawn(data) else { return nil }
        let type = p.mime == "image/png" ? "png" : "jpg", file = try store.keep(p.bytes, as: type)
        let e = Entry(order: 0, role: .assistant, kind: .picture, text: "", file: file)
        e.made = ServicePicture.made(p.mime)
        add(e)
        return (KeptToolPicture(mime: p.mime, file: file, name: "picture-\(UUID().uuidString.suffix(12).lowercased()).\(type)"), p.bytes)
    }
    /// For the draw tool of the chat model.
    private func draw(for prompt: String, _ count: Int) async throws -> String {
        let n = min(Pictures.most, max(1, count)), ask = await ImageMaker(app: app, store: store).meant(prompt, entries)
        guard let ask else { return ImageChange.ask }
        if !ask.tell.isEmpty { return ask.tell }
        let all = try await draw(n) { _ in ask }
        return ImageChange.told(all.first?.made ?? Made(), all.count, of: n)
    }
    /// The newest question came with a photo.
    func hadPhoto() -> Bool { entries.lastIndex { $0.role == .user }.map { !photos(at: $0).isEmpty } ?? false }

    private func drawOnly() async {
        let single = single
        self.single = false
        do {
            guard let q = entries.last(where: { $0.role == .user }) else { return }
            var ask = ImageMaker.asked(q, in: entries)
            if single { ask.with = [] }
            let all = try await draw(min(Pictures.most, q.many ?? 1)) { [ask] _ in ask }
            all.first?.cost = meter.total
            try? store.context.save()
        } catch is CancellationError { if let cut { fault(cut.why, cut: false) } } catch {
            fault(app.told(error, Self.unknown), cut: false, (error as? ServerError)?.service, at: app.settings.of(.images))
            if let e = error as? NoSeveral { entries.last?.without = e.without }
        }
    }

    // MARK: Approvals

    func ask(_ a: Approval) async -> Approval.Answer {
        defer {
            talking?.cards.answered(a)
            talking?.rich.setApprovalWaiting(talking?.cards.list.contains(where: \.asks) == true)
        }
        return await withTaskCancellationHandler {
            await withCheckedContinuation { c in
                if Task.isCancelled { c.resume(returning: .stopped) } else {
                    waiting = c; approval = a; approvalAt = Date()
                    talking?.cards.ask(a, in: self)
                    talking?.rich.setApprovalWaiting(true)
                }
            }
        } onCancel: { Task { @MainActor in self.resolve(.stopped) } }
    }

    func resolve(_ answer: Approval.Answer) {
        guard let waiting, let approval, !((answer == .once || answer == .always) && approval.secret?.ready == false) else { return }
        if answer == .always { for tool in approval.saves.isEmpty ? [approval.step.tool] : approval.saves { app.settings.levels[tool] = .auto } }
        // From here on nothing changes the call.
        approval.call?.close()
        self.waiting = nil; self.approval = nil; self.approvalAt = nil
        waiting.resume(returning: answer)
    }

    /// What the last tap on a bookmark led to, while this chat is open. The note stands under the answer as long as the memory is there.
    struct MemoryNote { let answer: UUID, memory: UUID, new: Bool }
    private(set) var memoryNote: MemoryNote?
    /// What was done with a thing of About me from this chat, for the line with Undo over its box.
    var aboutBack: AboutUndo?
    /// Keeps the answer `e` in About me, or takes out what was saved from it. It looks into the store, so two quick taps never save twice.
    /// `undoes`: the tap is itself the Undo of what was just kept.
    func toggleMemory(_ e: Entry, undoes: Bool = false) {
        guard !temporary else { return }
        hint = nil; memoryNote = nil; aboutBack = nil
        let said: String, old = SavedAnswers(app.memories.all)[e]
        if old == nil, app.settings.aboutOff { hint = "About me is off. Turn it on under Chats, About me."; return }
        do {
            if let old {
                let was = app.about.old([old.id])
                try app.memories.forget(old); said = "Taken out of About me"
                if !undoes { aboutBack = AboutUndo(said: said) { [app] in app.about.back(was) }; return }
            } else {
                let r = try app.memories.add(e)
                memoryNote = MemoryNote(answer: e.id, memory: r.memory.id, new: r.new); said = r.new ? "Kept in About me" : "Already in About me"
            }
        } catch {
            said = old == nil ? "This could not be kept in About me. Try again." : "This could not be taken out of About me. Try again."
            hint = said
        }
        AccessibilityNotification.Announcement(said).post()
    }
    func remove(_ e: Entry) {
        entries.removeAll { $0.id == e.id }
        store.delete([e])
        try? store.context.save()
    }
    /// What the person says to **Remember this?**. Kept, it is the same note with **Undo** as any other.
    func answerOffer(_ e: Entry, keep: Bool) {
        guard var o = MemoryOffer(e.text) else { return }
        hint = nil
        if keep {
            guard app.about.keep(o, chat: chat?.id) else { hint = "About me is off. Turn it on under Chats, About me."; return }
            e.kindName = Entry.Kind.memory.rawValue; e.text = o.text
        } else { o.state = MemoryOffer.no; e.text = o.encode() }
        try? store.context.save()
        if keep { AccessibilityNotification.Announcement("Kept in About me").post() }
    }
    func undoMemory(_ e: Entry) {
        app.about.undo(e.text, chat: chat?.id)
        remove(e)
    }

    /// The last words of another chat, for one question beside it.
    func follow(_ all: some Sequence<Entry>) {
        for e in all where (e.role == .user || e.role == .assistant) && e.kind == .text && !e.text.isBlank { begin(e.text); add(Entry(order: 0, role: e.role, text: e.text)) }
    }
    /// Words of Live that no turn of this chat made, so that they are in it too.
    func kept(asked: String?, said: String, steps: [Step]) {
        if let asked { begin(asked); add(Entry(order: 0, role: .user, text: asked)) }
        guard chat != nil else { return }
        let e = Entry(order: 0, role: .assistant, text: said)
        e.steps = steps
        add(e)
    }

    /// A temporary chat is gone with this. `keepsTalk`: Live goes on in another one.
    func close(keepsTalk: Bool = false) {
        if keepsTalk { talking = nil } else { talking?.finish() }
        redactionVault.clear()
        resolve(.stopped); stop()
        formTranslateTask?.cancel(); formTranslateTask = nil
        scan?.cancel(); scan = nil
        files.stop()
        app.audio.drop(entries)
        residue.cancel()
        if temporary {
            withoutSavingDraft {
                draft = ""; part = ""; photos = []; turned = nil
                shared = nil; sharedLink = nil; seeing = nil
                _ = files.take()
            }
            URLCache.shared.removeAllCachedResponses()
            PageReading.forgetPictures()
        }
        store.discard()
        browserTask?.finish()
        if let t = browserTask, Browser.shared.shown !== t { Browser.shared.drop(t) }
    }
}

private actor ExplainCoveredFlag {
    private var covered = false
    func mark() { covered = true }
    func value() -> Bool { covered }
}
