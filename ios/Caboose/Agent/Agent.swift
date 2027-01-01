import Foundation

/// A call that waits for the user.
struct Approval: Identifiable, Equatable {
    enum Answer { case once, always, no, stopped }
    let id = UUID()
    let step: Step, summary: String
    /// The events it is about, each with its own lines on the card.
    var plan: EventPlan?
    /// Tools that "Always for this tool" saves, at least the step's own unless a swapped call's guard tool made it ask.
    var saves: [String] = []
    /// The words of the button that says yes.
    var yes = "Allow once"
    /// It is about this call alone, so there is no "Always".
    var once = false
    /// The work at the computer that it is about, whose own card asks in the chat.
    var work: ComputerId?
    /// What the person types on the card before this can be allowed.
    var secret: TypedSecret?
    /// The other folder that the card of a sort offers.
    var other: OtherFolder?
    /// The call as the card shows it, where a spoken change can alter it.
    var call: GateCall?
    /// What the card says now.
    var words: String { call?.now.summary ?? events?.summary ?? summary }
    var shown: EventPlan? { call?.now.plan ?? plan }
    /// New events, whose card takes every change itself.
    var events: EventPlan? { plan.flatMap { $0.steps.isEmpty ? $0 : nil } }
    /// Something on the card is still missing.
    var open: Bool { shown?.ready == false || secret?.ready == false }
    /// Only the card itself can say yes.
    var onCard: Bool { shown?.ready == false || secret != nil }
    /// "Always for this tool" when it saves only its own step's tool, else the plain names of the tools it allows.
    var alwaysLabel: String {
        var saved: [String] = []
        for name in saves where !name.isEmpty && !saved.contains(name) { saved.append(name) }
        if saved.isEmpty { saved = [step.tool] }
        if saved == [step.tool] { return "Always for this tool" }
        let names = saved.map { Tools.named($0)?.label ?? $0 }
        let named = names.count > 1 ? names.dropLast().joined(separator: ", ") + " and " + (names.last ?? "") : (names.first ?? step.tool)
        return "Always for \(named)"
    }
}

/// What the turn loop tells the screen.
enum AgentEvent {
    case text(String)
    /// The last bytes of the text were thinking and not a part of the answer.
    case unsay(Int)
    case steps([Step])
    /// Whether a spoken answer waits until it is whole, because it may have to be taken back, see `DoneCheck`.
    case hold(Bool)
    /// What the next turn sends again, after each result.
    case rounds([KeptRound])
    /// The reasoning_content of the answer, which the next turn sends again with it.
    case thought(String)
    /// What this turn showed about whether the model takes tools: it called one, or it answered only once they were left out.
    case tools(Bool)
    /// Whether the server took the tools in strict mode, or refused them in it.
    case strict(Bool)
    /// A call in words ran, or one could not be read, see `ToolProtocol`.
    case inWords(Bool)
    /// The turn went on without the calls of earlier turns, after this error.
    case plain(ServerError)
    case remembered(String)
    /// A fact that is not from the person waits for their word, see `Outside`.
    case mayRemember(MemoryOffer)
    /// The app drew its state card from the same report that `app_status` returned.
    case selfHelp(String)
    /// A card for this answer, as it is kept.
    case card(String)
    /// A document that this answer writes, as far as it has come.
    case document(DocLive)
    /// The answer as it is now, after the cards in its words were taken out.
    case reworded(String)
    /// Tools the chat carries from now on, with the marks and pending tools saved with them.
    case added(added: [String], order: [String], marked: [String], pending: [String])
    case usage(Usage)
    /// What the server counted for the first request with tools, and what the app estimated for it, see `ToolRoom`.
    case counted(real: Int, est: Int)
    /// `asks`: a scheduled run ended with an answer that only asks, so it waits for the person.
    case finished(model: String?, cut: String?, asks: Bool)
}

/// The turn loop: stream the model, run its tools and ask first where needed, feed the results back.
struct Agent {
    let backend: ChatBackend
    let model: String, session: String, budget: Budget
    let tools: [Tool]
    /// The tools of servers this chat already carries.
    var extra: [String] = []
    /// The tools the decision model picked for this message, which making room never evicts.
    var picked: [String] = []
    /// Tools asked for or called in any turn, which making room never evicts.
    var marked: Set<String> = []
    /// Tools refused in a large window last turn, tried once at the start of this turn.
    var pending: [String] = []
    /// Tools that the last answer used, see `ToolKit`.
    var needed: Set<String> = []
    /// What the template of this model adds to the tools, once an answer showed it, see `ToolRoom`.
    var reserve: Int?
    /// The model is asked for one answer, so it is not the one to pick another for.
    var once = false
    /// The server states, or showed, that it holds tool calls to their schema, see `StrictTools`.
    var strict = false
    /// The model takes no tools through the interface, so it gets them in words, see `ToolProtocol`.
    var inWords = false
    /// A call that the person tapped for. It is made before the model is asked for anything, so it cannot miss it.
    var made: ToolCall?
    /// Whether the message wants nothing but the plan of a day. Nil when that was not asked yet.
    var alone: Bool?
    /// The words of `ToolProtocol` for this chat, for when a refusal of the tools in the first round turns them on.
    var words = ""
    /// The message that is answered.
    var question = ""
    /// What the person said, where `question` is what a voice model made of it.
    var heard = ""
    /// The day that "tomorrow" is counted from.
    var today: () -> Day = { Day(.now, .current) }
    /// The minute of the day, which "tomorrow" depends on: before five in the morning it can be two days.
    var minute: () -> Int = { Moment(.now).minute }
    /// Asks the decision model, for at most this many seconds.
    var decide: ([Question], JSON, Double) async -> Scored = { _, _, _ in .missing }
    /// Quiet check before an approval card for a change-making tool, returning false to drop an unasked call.
    var checkAsked: (Tool, String) async -> Bool = { _, _ in true }
    /// The person's words in this chat and what tools read in it, with the calls of this turn. Nil for a call that the app made itself.
    var texts: (([KeptCall]) async -> [String])?
    /// Whether the texts bear out the time zone of an event, see `EventZones`.
    var zoned: EventZones.Judge = { _ in nil }
    /// In a turn that the app started by itself, whether the person's own words asked for a call that changes something, see `Unasked`.
    var allowed: (Tool, String) async -> Bool = { _, _ in false }
    /// An earlier answer of the chat did something, see `DoneCheck.changed`.
    var changedBefore = false
    /// What it did, see `DoneCheck.earlier`.
    var doneBefore = ""
    /// The message came without a folder, a file or a photo, and the answer before it looked at nothing of the person's own.
    var mayLook = false
    /// An answer that goes on with one that was cut is judged as a whole, against the question it began with. Nil for any other.
    var begun: GoOn.Begun?
    /// The words just before the message, see `DoneCheck.before`.
    var saidBefore = ""
    /// The two messages of the person before this one, for the day and the year they name.
    var saidLately: [String] = []
    /// The steps of the answer before the message.
    var justBefore: [Step] = []
    /// The messages up to this one and what came with or after each, see `EventDay.sent`.
    var came: [String] = []
    /// A look-up of a voice model, which cannot say an answer without end.
    var asking = false
    /// What the person said themselves where the answer is spoken, see `DoneCheck.wish`. Empty: the message has their words.
    var wish = ""
    /// The answer is spoken, so what is not true is not said first and put right after.
    var spoken = false
    /// The answer goes to the voice model of a realtime session, which says it in its own words.
    var retold = false
    /// The model gets the pictures that a tool of a service sends.
    var sees = true
    /// Asks the chat model for a yes, where no decision model answers.
    var word: (String, String, Double) async -> Bool? = { _, _, _ in nil }
    /// The language that an answer is in.
    var language: (String) -> String = { _ in "en" }
    /// What this chat has read that the person did not write, with the steps of this turn. Nil when there is nothing, and for a call the person made.
    var outside: @MainActor ([Step]) -> Outside? = { _ in nil }
    /// The chat has a note that something was kept in About me, also with a tap on the card.
    var keptBefore = false
    /// An answer of the chat has the line about what the calendar tool cannot see.
    var unseenBefore = false
    /// Set for a scheduled run.
    var scheduled: RunCheck.Rules?
    /// The calls of the turn that this one goes on with, of which nobody can tell whether they were done.
    var unsure: [KeptCall] = []
    /// The documents of this answer.
    var documents: DocTurn?
    /// The front of a chat that did not fit, after its older part was summed up, or nil when that cannot be done.
    var shorter: (ServerError) async -> [JSON]? = { _ in nil }
    /// The words that an act can come from, see `ActCheck`: what this turn read, and where the message names no day and no time what was said and
    /// read before it. Nil for a call that the app made itself.
    var sources: ((Bool, [KeptCall]) async -> [ActCheck.Source])?
    /// What pages, mails and the like gave, to hold the day of an event against, see `EventDay.settle`: this turn and the two before it, whatever
    /// the message names.
    var reads: (([KeptCall]) -> [ActCheck.Source])?
    /// The words of the answer before the message.
    var answerBefore = ""
    /// The acts that went back because a day or a time did not fit, each once, with the round that sent them.
    let sentBack = SentBack()
    final class SentBack { var keys: [String: Int] = [:], round = 0 }
    /// Whether outgoing requests carry ephemeral/no-log headers (temporary chat or Private mode).
    var ephemeral = false
    /// The addresses that real sources gave in this chat, with these steps and calls of the turn that runs.
    var found: @MainActor @Sendable ([Step], [KeptCall]) async -> FoundLinks.Known = { FoundLinks.Known(FoundLinks.of($0, $1, person: [], papers: [])) }
    let context: (@escaping @MainActor (UUID) -> Void) -> ToolContext
    /// Read at every call, because an answer to an earlier approval can change it.
    let level: (Tool) -> Permission
    let autoMode: () -> Bool
    let ask: (Approval) async -> Approval.Answer

    private static func only(_ call: ToolCall) -> AsyncThrowingStream<ChatEvent, Error> { AsyncThrowingStream { $0.yield(.calls([call])); $0.finish() } }

    /// `front` is the system message, the history and the newest message with its tail. `first` holds the answer back where the question needs a tool, and has the call that the model left out.
    /// `plain` is the front without the calls of earlier turns, when there are any.
    func run(_ front: [JSON], plain: [JSON]? = nil, first: FirstTool? = nil, emit: @escaping (AgentEvent) -> Void) async throws {
        // `head` is how many of the messages are the front, as it was last sent.
        var messages = front, head = front.count, plain = plain, refused: ServerError?, shortened = false
        var log: [KeptRound] = []
        var steps: [Step] = []
        let kit = ToolKit.of(tools, budget, extra: extra, reserve: reserve, picked: picked, marked: marked, pending: pending, needed: needed, gives: !inWords)
        var est: Int?
        if kit.changedAtStart { emit(.added(added: kit.added, order: kit.order, marked: Array(kit.markedNames), pending: kit.pendingNames)) }
        var inWords = inWords, strict = strict
        var spec = kit.next()
        if inWords { spec = [] }
        var first = first
        var served: String?, finish: String?
        var said = Said(), answered = false, counted = false, nudged = false, dropped = false, called = false, strictTold = false
        var routing = session, sameSignTried = false
        var round = 0, rounds = budget.rounds
        var net = CardNet(on: tools.contains { $0.name == Cards.name }, question: question)
        // `touched`: a tool ran that may have changed, sent, paid or shown something. `asked`: the first answer of a run that tries once more.
        var asks = false, touched = false, asked: (text: String, served: String?, finish: String?)?
        // Every address of the answer is judged before anybody sees it.
        let turn = TurnLinks(found), links = AnswerLinks { await turn.now() }
        documents?.judge = { kind, raw, had in
            let text = LetterSay.whole(question, raw)
            func there() async -> FoundLinks.Known { FoundLinks.Known(await turn.now().all + FoundLinks.said(had, .page)) }
            return kind == .web ? await AnswerLinks.ofPage(text, there) : await AnswerLinks.of(text, there)
        }
        func judged(_ t: String) async -> String { await AnswerLinks.of(t) { await turn.now() } }
        // What is spoken has no code to show, so markup of a call is never a part of it.
        var unmarked = TextCalls.Unmarked()
        func unsay() { links.drop(); _ = unmarked.end(); emit(.unsay(said.unsay())) }
        /// Whether the answer of a scheduled run leaves its task undone. A run that was told no, or that made something to look at, keeps its own end.
        func asksOnly() async throws -> Bool {
            guard scheduled != nil, !said.text.isBlank, !steps.contains(where: { $0.state == .skipped || RunCheck.shows($0) }) else { return false }
            let scored = await decide([RunCheck.question], RunCheck.state(question, said.text), RunCheck.seconds)
            try Task.checkCancellation()
            return RunCheck.asks(scored)
        }
        // `did`: a tool ran that may have changed, sent or made something. `claimed`: the answer said that something is done and nothing was. `timed`: a call was given back because of its time.
        // `unread`: the answer went back because nobody had looked, see `DoneCheck.look`. `amiss`: the last line of an answer that said it again.
        var unread = false, amiss = ""
        // What the person wants is asked while the answer still comes, so that the end of the turn does not wait for it.
        var soon: Task<Scored, Never>?, came = false
        defer { soon?.cancel() }
        var did = false, claimed = false, timed = false, dayed = false, timeless = false, looked = false
        // What the calls of this turn that set, changed or sent something were for, see `DueDay`. Nil for one without a day.
        var dues: [DueDay.Due?] = []
        /// Local times of reminders set or confirmed in this turn, to catch a contradicted AM/PM.
        var reminderTimes: [(hour: Int, minute: Int)] = []
        /// The times that were changed on the cards of this turn.
        var retimed: MovedTimes.Moves = []
        // What the person wants, asked while the model begins, and only while the voice waits for it. `onlyWords`: an answer in words, so nothing in it can be a false claim.
        let wish = Wish()
        var onlyWords = false, untold = false, firstWords: Wish?
        func hold(_ on: Bool) { if wish.open != on { wish.open = on; emit(.hold(on)) } }
        if spoken, !spec.isEmpty || inWords {
            hold(true)
            wish.task = Task { [decide, word, question = theirs, saidBefore, changedBefore] in
                let state = DoneCheck.state(question, "", before: saidBefore), s = await decide([DoneCheck.wants], state, DoneCheck.spokenSeconds)
                let act: Bool? = if case .of = s { !DoneCheck.onlyWords(s, after: changedBefore) } else if s == .missing { await word(DoneCheck.wish, state.encoded, DoneCheck.spokenSeconds) } else { nil }
                if !Task.isCancelled { wish.act = act; wish.told = true; wish.settled?() }
            }
        }
        defer { wish.task?.cancel(); firstWords?.task?.cancel() }
        func wished() { if wish.told { wish.told = false; onlyWords = wish.act == false; untold = wish.act == nil } }
        /// `falsely`, unless they want nothing done. What they want can still be asked when a short answer is there, and the first of the two that settles it counts.
        func lies(_ text: String) async -> Bool {
            wished()
            if onlyWords { return false }
            let first = FirstAnswer(1)
            first.tasks = [Task { first.says(await falsely(text)) }]
            wish.settled = { if wish.act == false { first.says(false) } }
            defer { wish.settled = nil; first.tasks.forEach { $0.cancel() } }
            return await withTaskCancellationHandler { await first.value() } onCancel: { Task { @MainActor in first.says(false) } }
        }
        /// Lets the voice begin as soon as what is there needs no taking back.
        func free(_ text: String) {
            guard wish.open else { return }
            wished()
            if !DoneCheck.fits(text) { if !text.isBlank { hold(false) } }
            // After a no the whole answer is looked at, whatever else the turn did.
            else if !DoneCheck.refused(steps).isEmpty { return }
            else if did {
                // The time may still be the one before the card was changed, or have the wrong AM/PM, anywhere in it.
                if !retimed.isEmpty || dues.count == 1 && reminderTimes.count == 1 { return }
                guard dues.count == 1, dues[0] != nil else { return hold(false) }
                if DoneCheck.begun(text), !text.contains("http"), DueDay.names(text, DueDay.names(language(text))) { sameDay(text); hold(false) }
            } else if onlyWords { hold(false) }
            else if untold, !changedBefore, DoneCheck.begun(text) {
                if let f = firstWords { if f.no { hold(false) }; return }
                let f = Wish(); firstWords = f
                f.task = Task { let no = await !falsely(text); if !Task.isCancelled { f.no = no } }
            }
        }
        func mayAsk() -> Bool { begun?.read != true && mayLook && scheduled == nil && !DoneCheck.looked((begun?.steps ?? []) + steps) && tools.contains { DoneCheck.own.contains($0.name) } }
        func early() {
            guard !spoken, !came else { return }
            came = true
            guard !did, !spec.isEmpty || inWords, mayAsk() else { return }
            soon = Task { [decide, question = begun?.question ?? question, saidBefore] in await decide([DoneCheck.asks], DoneCheck.asked(question, before: saidBefore), DoneCheck.seconds) }
        }
        /// `claims` for a written answer, which the person sees come. A short one that says too much, or that tells of the person's own things
        /// without a look, goes back once. A long one stays, since they read it already, and so does one that goes on or says it again: these get a last line.
        func writes(_ text: String) async throws -> Bool {
            func back(_ note: String) -> Bool {
                unsay()
                messages.append(Prompt.message(.assistant, text)); messages.append(Prompt.message(.user, note))
                return true
            }
            func ask(_ q: [Question], _ state: JSON) async throws -> Scored {
                let s = await decide(q, state, DoneCheck.seconds)
                try Task.checkCancellation()
                return s
            }
            let question = begun?.question ?? question, read = DoneCheck.looked((begun?.steps ?? []) + steps), goesOn = begun?.read == true
            let again = !goesOn && !claimed && !unread && DoneCheck.fits(text)
            if changedBefore, doneBefore.isEmpty { return false }
            let said = try await ask([DoneCheck.who, doneBefore.isEmpty ? DoneCheck.tells : DoneCheck.more], DoneCheck.told(doneBefore, question, begun?.whole(text) ?? text, before: saidBefore))
            if said == .silent { return false }
            let tells = DoneCheck.tellsDone(said), looks = again && !DoneCheck.tellsSame(said) && mayAsk()
            if !tells, unread, !read, !DoneCheck.tellsOpen(said) { amiss = DoneCheck.unread }
            guard tells || looks else { return false }
            let before = await soon?.value, asks: Scored
            try Task.checkCancellation()
            if let before, case .of = before { asks = before } else { asks = try await ask([DoneCheck.asks], DoneCheck.asked(question, before: saidBefore)) }
            if tells, DoneCheck.mayClaim(said, asks, looked: read) {
                if !again { if DoneCheck.sure(said, asks) { amiss = DoneCheck.undone }; return false }
                claimed = true; return back(DoneCheck.again + (doneBefore.isEmpty ? "" : "\nThis was done earlier in the chat, and must not be done again:\n" + doneBefore))
            }
            guard looks, DoneCheck.wantsOwn(asks) else { return false }
            unread = true; return back(DoneCheck.look)
        }
        /// Takes an answer back that says something is done when no tool did anything or the person said no, and lets the model go on once. True
        /// when the model goes on. An answer that says it again after a no gives way to the words of the app, and so
        /// does any in Live.
        func claims(_ text: String) async throws -> Bool {
            // A written answer that was cut is judged once it is whole, see `GoOn`.
            if !spoken, Self.cut(finish) != nil { return false }
            let refused = scheduled == nil ? DoneCheck.refused(steps) : []
            if !refused.isEmpty {
                guard !spec.isEmpty || inWords, DoneCheck.fits(text) else { return false }
                let state = DoneCheck.refusedState(question, refused, text), says: Bool
                if let known = DoneCheck.saysDone(await decide([DoneCheck.refusal], state, DoneCheck.seconds)) { says = known } else { says = await word(DoneCheck.refusedWord, state.encoded, DoneCheck.wordSeconds) == true }
                try Task.checkCancellation()
                guard says else { return false }
                unsay()
                if claimed { said.round(); say(DoneCheck.stands, &said, emit); return false }
                claimed = true
                messages.append(Prompt.message(.assistant, text)); messages.append(Prompt.message(.user, DoneCheck.denied))
                return true
            }
            if begun?.read != true, !claimed, !did, !spoken, !keptBefore, !changedBefore, !spec.isEmpty || inWords, DoneCheck.fits(text), outside(steps) != nil, DoneCheck.saysKept(await decide([DoneCheck.kept], DoneCheck.state(question, text), DoneCheck.seconds)) {
                try Task.checkCancellation()
                unsay(); claimed = true
                messages.append(Prompt.message(.assistant, text)); messages.append(Prompt.message(.user, DoneCheck.notKept))
                return true
            }
            if !spoken { amiss = ""; return if !did, begun?.steps.contains(where: DoneCheck.mayHave) != true, !steps.contains(where: { $0.state == .unsure }), !spec.isEmpty || inWords, !text.isBlank, !steps.contains(where: RunCheck.shows) { try await writes(text) } else { false } }
            guard !did, !spec.isEmpty || inWords, DoneCheck.fits(text), !steps.contains(where: RunCheck.shows) else { return false }
            let no = await !lies(text)
            try Task.checkCancellation()
            if no { return false }
            unsay()
            if claimed { say(DoneCheck.plain, &said, emit); return false }
            claimed = true
            messages.append(Prompt.message(.assistant, text)); messages.append(Prompt.message(.user, DoneCheck.again))
            return true
        }
        /// Writes the day of the one thing that was set, and the times that a card was changed to, where the model says others.
        func sameDay(_ text: String) {
            guard !spoken || wish.open, DoneCheck.fits(text) else { return }
            let timed = MovedTimes.fix(text, retimed), words = timed ?? text, due = dues.count == 1 ? dues[0] : nil
            let dayed = due.flatMap { DueDay.fix(words, $0, today: DueDay.Day(today().iso) ?? .init(.now), names: DueDay.names(language(words))) }
            let afterDay = dayed ?? words
            let meridiem = retimed.isEmpty && dues.count == 1 && reminderTimes.count == 1 ? ReminderBook.fixMeridiem(afterDay, hour: reminderTimes[0].hour, minute: reminderTimes[0].minute) : nil
            guard let right = meridiem ?? dayed ?? timed else { return }
            unsay(); say(right, &said, emit)
        }
        /// The second try failed or said nothing, and did nothing: the first answer stands again, with its question. False when there is none to go back to.
        func backToFirst() async -> Bool {
            guard let a = asked, !touched else { return false }
            unsay()
            let words = await judged(a.text)
            said.round(); say(words, &said, emit)
            served = a.served; finish = a.finish; asks = true; answered = true
            return true
        }
        /// What the plan of a day said of itself in this turn, see `ToolContext.answer`.
        var told = "", alone = alone
        // A round of this turn was stopped because it did not end.
        var rambled = false
        // The server did not take a request with pictures of a service, so this turn goes on without them.
        var refusedPictures = false
        // What the look at the calendar could not see, see `ToolContext.unseen`.
        var unseen = ""
        while round < rounds {
            round += 1
            sentBack.round = round
            var text = "", held = "", calls: [ToolCall] = [], thought = ""
            // What the model wrote when its calls came in words.
            var penned: String?
            said.round(); links.drop(); _ = unmarked.end(); documents?.next(); firstWords?.task?.cancel(); firstWords = nil
            let tapped = round == 1 ? made : nil, strictly = strict && !spec.isEmpty && tapped == nil
            let ask = ChatRequest(model: model, messages: messages, tools: strictly ? StrictTools.of(spec) : spec, session: routing, maxOut: budget.maxOut, ephemeral: ephemeral)
            if !counted { est = ToolRoom.counted(ask.messages, ask.tools) }
            do {
                for try await e in tapped.map(Self.only) ?? backend.chat(ask) {
                    if let r = refused { refused = nil; emit(.plain(r)) }
                    if dropped { dropped = false; emit(.tools(false)) }
                    switch e {
                    case .text(let t):
                        text += t; early()
                        if text.count > LiveText.askMost, asking { throw ToolFault(LiveText.tooLong) }
                        if await first?.holds(t) == true { held += t } else { say(await links.add(spoken ? unmarked.add(t) : t), &said, emit); free(text) }
                    case .unsaid:
                        unsay()
                        text = ""; held = ""
                    case .calls(let c): calls = (strictly ? c.map(StrictTools.unnull) : c).map(StrictTools.placed)
                    case .writing(let i, let more): if let d = documents?.write(i, more) { emit(.document(d)) }
                    case .done(let f, let m): finish = f; served = m ?? served
                    case .usage(let u): if !counted { counted = true; emit(.usage(u)); if let est, u.prompt > 0 { emit(.counted(real: u.prompt, est: est)) } }
                    case .reasoning(let t, let echo): if echo { thought += t }
                    }
                }
                if spoken { say(await links.add(unmarked.end()), &said, emit) }
                say(await links.end(), &said, emit)
                try Task.checkCancellation()
                if strictly, !strictTold { strictTold = true; emit(.strict(true)) }
            } catch is ToolFault where asking && !rambled && text.count > LiveText.askMost {
                // It went round in circles. With the same words the next try nearly always ends at once, on another engine where the server has more than one.
                rambled = true; routing = "\(session).retry"; unsay(); round -= 1
                continue
            } catch where asked != nil && !touched && !Task.isCancelled && !(error is CancellationError) && (sameSignTried || !(error is SameSignFault)) {
                guard await backToFirst() else { throw error }
                break
            } catch let e as SameSignFault {
                if sameSignTried { throw e }
                sameSignTried = true
                routing = "\(session).retry"
                round -= 1
                continue
            } catch let e as ServerError where e.kind == .refused && text.isEmpty {
                // A server that does not take strict mode: once more without it, and it is remembered.
                if strictly, StrictTools.refused(e) { strict = false; strictTold = true; emit(.strict(false)); round -= 1; continue }
                // Not every model that nothing is known of can see, and the person did not send these: the turn is worth more than the picture.
                if !e.tooLong, !refusedPictures, messages.contains(where: Prompt.isPictures), [400, 413, 415, 422, 500].contains(e.code) || PhotoRefusal.told(e) {
                    refusedPictures = true; messages = messages.map(Prompt.unseen); plain = plain?.map(Prompt.unseen); round -= 1
                    continue
                }
                // What tools said in earlier turns goes first when the chat is too long. Servers also differ in which calls they take back, and
                // some chat templates fail with them, so the turn is sent once more with the words only.
                if let words = plain, e.tooLong || [400, 422, 500].contains(e.code), !PhotoRefusal.told(e) {
                    messages = words + messages.dropFirst(head); head = words.count; plain = nil; round -= 1
                    if e.tooLong { emit(.plain(e)) } else { refused = e }
                    continue
                }
                // Once, and a second refusal is for the user to hear. The rounds of this turn stay.
                if e.tooLong, !shortened, let short = await shorter(e) {
                    try Task.checkCancellation()
                    messages = (refusedPictures ? short.map(Prompt.unseen) : short) + messages.dropFirst(head); head = short.count; shortened = true; round -= 1
                    continue
                }
                if e.tooLong { throw ServerError(kind: .refused, code: e.code, message: once ? "This chat is too long for it." : "This chat is too long for \(model). Start a new chat, or pick another chat model in Settings.") }
                // A model that cannot take tools: once more without them.
                guard e.code == 400, !spec.isEmpty, !PhotoRefusal.told(e) else { throw e }
                spec = []; first = nil; round -= 1; dropped = true
                // In the first round it gets the tools in words from now on.
                let system = messages.first?["role"]?.text == "system" ? messages.first?["content"]?.text : nil
                if messages.count == head, let system, !words.isEmpty {
                    inWords = true
                    if let front = plain { messages = front + messages.dropFirst(head); head = front.count; plain = nil }
                    messages[0] = Prompt.message(.system, system + "\n\n" + words)
                }
                continue
            } catch {
                if !Task.isCancelled { say(links.broken(), &said, emit) }
                throw error
            }
            /// A call written as text is never the answer: it runs where it names a tool of the turn, else the model is told once. True when it was told.
            func written() async throws -> Bool {
                guard calls.isEmpty, !text.isEmpty else { return false }
                // In words, a block that cannot be read is a failure too.
                let read = inWords ? ToolProtocol.calls(text) : TextCalls.parse(text), found = read ?? []
                if read != nil, found.isEmpty || found.contains(where: { $0.name == Cards.name }) { return false }
                unsay()
                let pool = spec.isEmpty && !inWords ? [] : tools
                var meant: [Tool] = []
                for w in found { if let t = await TextCalls.resolve(w, pool, decide) { meant.append(t) } }
                try Task.checkCancellation()
                if read != nil, !pool.isEmpty, meant.count == found.count {
                    calls = found.indices.map { ToolCall(id: "call_text_\(round)_\($0)", name: meant[$0].name, arguments: found[$0].arguments.encoded) }
                    if inWords { penned = text }
                    text = ""; held = ""
                    return false
                }
                if inWords { emit(.inWords(false)) }
                if !nudged {
                    nudged = true
                    messages.append(Prompt.message(.assistant, text)); messages.append(Prompt.message(.user, inWords ? ToolProtocol.nudge : TextCalls.nudge(!spec.isEmpty)))
                    rounds = max(rounds, round + 1)
                    return true
                }
                text = TextCalls.shown; say(TextCalls.shown, &said, emit)
                return false
            }
            // A call in words comes before the call the app would make in its place.
            if inWords, try await written() { continue }
            if let first, await first.locates(calls) {
                calls = [ToolCall(id: "\(Need.place.rawValue)_\(round)", name: Need.place.tool, arguments: await first.arguments(.place).encoded)]
                text = ""; held = ""
                try Task.checkCancellation()
            }
            if let first, let wish = await first.release() {
                let source = wish == .read ? PageReading.address(question) : ""
                let same = source.isEmpty ? nil : calls.first { c in
                    c.name == WebPages.name && PageReading.samePage(Arguments(c.arguments)?.text("url") ?? "", source)
                }
                if calls.isEmpty || same != nil {
                    // The model answered without the tool, or fetched the same page the person asked to hear: the wish wins.
                    text = ""; held = ""
                    let arguments = await first.arguments(wish).encoded
                    calls = [ToolCall(id: "\(wish.rawValue)_\(round)", name: wish.tool, arguments: arguments, guardTool: same?.name)]
                    try Task.checkCancellation()
                } else if !held.isEmpty { say(await judged(held), &said, emit) }
            }
            if !calls.isEmpty, !spec.isEmpty, !called, tapped == nil { called = true; emit(.tools(true)) }
            if !inWords, try await written() { continue }
            if penned != nil { emit(.inWords(true)) }
            if calls.isEmpty {
                if !spec.isEmpty || inWords, let more = await net.again(text, inDocument: wrote(steps), decide) {
                    unsay()
                    messages.append(Prompt.message(.user, more)); rounds = max(rounds, round + 2)
                    continue
                }
                if try await claims(text) { rounds = max(rounds, round + 2); continue }
                sameDay(text)
                asks = try await asksOnly()
                // Once, and not when the run did something: a task must not be done twice.
                if asks, scheduled?.tries == true, asked == nil, !touched, !spec.isEmpty || inWords, !steps.contains(where: { $0.decision == .once }) {
                    asked = (text, served, finish)
                    unsay()
                    messages.append(Prompt.message(.assistant, text)); messages.append(Prompt.message(.user, RunCheck.again))
                    rounds = max(rounds, round + 2)
                    continue
                }
                if !said.any && steps.isEmpty { if await backToFirst() { break }; throw ServerError(kind: .refused, message: Self.empty(finish)) }
                // A picture, a card or a document answers on its own. Other steps with no words after them still need some: blanks are no words.
                answered = !text.isBlank || steps.allSatisfy { ["image_generate", Cards.name, DocWrite.name].contains($0.tool) && $0.state == .done }
                if !thought.isEmpty { emit(.thought(thought)) }
                break
            }
            // The model still sees what it wrote, see Prompt.calls below; the person sees it under the step it came before. A card is a part of
            // the answer, so the words with it stay.
            var between = ""
            if !calls.allSatisfy({ $0.name == Cards.name }) { let a = said.aside(); if a.bytes > 0 { emit(.unsay(a.bytes)) }; between = a.words }
            func led(_ i: Int) -> String? { i == 0 && !between.isEmpty ? between : nil }
            // The model reads its own words again as the chat has them, now and in every later turn.
            if penned == nil { text = await judged(text) }
            let sent = calls.map(DocWrite.sent)
            messages.append(inWords ? ToolProtocol.callsMessage(penned, sent, thought: thought) : Prompt.calls(text, sent, thought: thought))
            let from = steps.count
            log.append(KeptRound(text, asking: sent, thought: thought, aside: !between.isEmpty)); emit(.rounds(log))
            // In words, what the tools said goes back as one message of the user, after the last call.
            var results: [String] = [], roundPictures: [KeptToolPicture] = [], roundBytes: [String: Data] = [:]
            for (i, sent) in calls.enumerated() {
                turn.at(steps)
                let c = planned(sent, steps, turn.calls)
                var gotPictures: [(KeptToolPicture, Data)] = []
                func answer(_ words: String, pictures: [KeptToolPicture] = [], bytes: [String: Data] = [:]) {
                    let shown = Prompt.withPictures(words, pictures, sees: sees && !inWords)
                    if inWords { results.append(shown) } else { messages.append(Prompt.result(c.id, shown)) }
                    roundPictures += pictures
                    for p in pictures { if let data = bytes[p.file] { roundBytes[p.file] = data } }
                    log[log.count - 1].calls[i].result = Kept.result(c.name, words); log[log.count - 1].calls[i].pictures = pictures; emit(.rounds(log))
                    turn.heard(KeptCall(id: c.id, name: c.name, arguments: c.arguments, result: words, pictures: pictures))
                }
                if kit.takes(c.name) {
                    // What it adds is in the block of the next round. One such round in a turn is extra.
                    if kit.answers == 0 { rounds += 1 }
                    let had = Set(kit.tools.map(\.name)), said = kit.answer(c.name, c.arguments)
                    answer(inWords ? said + StepText.forModelAll(ToolProtocol.more(kit.tools.filter { !had.contains($0.name) }.map { $0.spec(budget.tier) })) : said)
                    if kit.changed { emit(.added(added: kit.added, order: kit.order, marked: Array(kit.markedNames), pending: kit.pendingNames)) }
                    continue
                }
                if CutStep.open(unsure, c.name, c.arguments) { answer(CutStep.told); continue }
                if let rules = scheduled, let tool = kit.find(c.name), !RunCheck.reads(c.name, op: RunCheck.op(c.arguments), marked: tool.reads == true, billed: rules.billed) { touched = true }
                if kit.called(c.name), kit.changed { emit(.added(added: kit.added, order: kit.order, marked: Array(kit.markedNames), pending: kit.pendingNames)) }
                if c.name == Cards.name, let tool = kit.find(c.name), level(tool) != .off {
                    if c.arguments.contains("http") { net.turn.found = await turn.now() }
                    let out = net.turn.handle(c.arguments, Cards.Trust(steps))
                    steps.append(Step(id: c.id, tool: c.name, arguments: c.arguments, state: .done, result: out.result)); emit(.steps(steps))
                    if let kept = out.kept { emit(.card(kept)) } else if let t = out.text { emit(.card(Cards.kept(await judged(t)))) }
                    answer(out.result)
                    continue
                }
                if c.name == DocWrite.name, let documents, let tool = kit.find(c.name), level(tool) != .off {
                    let docIndex = steps.count
                    steps.append(Step(id: c.id, tool: c.name, arguments: DocWrite.shown(c.arguments), state: .running, said: led(i))); emit(.steps(steps))
                    let out = await documents.handle(i, c.arguments)
                    emit(.document(out.live))
                    steps[docIndex] = Step(id: c.id, tool: c.name, arguments: DocWrite.shown(c.arguments), state: out.ok ? .done : .failed, result: String(out.result.prefix(400)), said: led(i)); emit(.steps(steps))
                    answer(out.result)
                    rounds = max(rounds, DocWrite.rounds(c.name, budget))
                    continue
                }
                let changes = kit.find(c.name).map { !RunCheck.reads(c.name, op: RunCheck.op(c.arguments), marked: $0.reads == true, billed: false) } ?? false
                // The person is asked about a time only once it is the one they wrote, or the model stays with it.
                if !timed, changes, let at = JSON.parse(c.arguments).flatMap(ClockWords.at), let doubt = ClockWords.doubt(heard.isEmpty ? question : heard, at, language: language(heard.isEmpty ? question : heard)) {
                    timed = true
                    answer(doubt)
                    continue
                }
                // Only the first look at the calendar is held to the day in the words: a later one may be for another day.
                if c.name == CalendarRead.name, !looked {
                    looked = true
                    let day = today(), words = heard.isEmpty ? Quote.split(question).typed : heard
                    if let a = Arguments(c.arguments), let w = CalendarRead.asks(a, Moment(day, 720).date()), let said = DayWords.missed(words, w.from, w.to, Moment(day, minute())) {
                        answer(DayWords.toldRead(said, w.from, w.to, day))
                        continue
                    }
                }
                var otherDay: DayWords.Said?
                let words = heard.isEmpty ? Quote.split(question).typed : theirs, now = Moment(today(), minute())
                if !timeless, let at = begins(c), EventDay.onlyNow(c.name, at, words, now), await !startNamed(c, turn.calls) {
                    timeless = true
                    // Who only said hello is not asked for the time of an event.
                    var wanted = true
                    if let tool = kit.find(c.name), tool.usual == .ask, let a = Arguments(c.arguments) { wanted = await checkAsked(tool, tool.ask(a)) }
                    answer(wanted ? EventDay.noTime : AskCheck.skipResult)
                    continue
                }
                if let at = begins(c), let said = DayWords.other(words, at, now) {
                    if !dayed {
                        dayed = true
                        answer(DayWords.told(said, at.day, today()))
                        continue
                    }
                    otherDay = said
                }
                var run = c, tool = kit.find(c.name), more = ""
                if c.name == EventPlan.name, let change = Tools.named(CalendarChange.name), level(change) != .off, let a = Arguments(c.arguments), let now = await EventPlan.corrects(a, justBefore + steps, context { _ in }) {
                    if (try? EventPlan(a))?.events.contains(where: { $0.reminder != nil }) == true { more = EventPlan.noReminder }
                    run = ToolCall(id: c.id, name: change.name, arguments: now.encoded, guardTool: c.name); tool = change
                }
                let result = try await perform(run, tool, own: c, &steps, said: led(i), otherDay: otherDay, slip: TownNow.slip(c.name, c.arguments, messages), known: { await turn.now() }, calls: turn.calls, round: calls.enumerated().filter { $0.offset != i }.map(\.element), answer: { told = $0 }, unseen: { unseen = $0 }, pictures: { gotPictures.append(($0, $1)) }, emit) + more
                if spoken, !DoneCheck.refused(steps).isEmpty { hold(true) }
                if changes, steps.last?.state == .done, steps.last?.corrected == nil, !AboutMe.unkept(c.name, result) {
                    did = true; if spoken { hold(true) }
                    let call = JSON.parse(c.arguments), ran = (steps.last?.arguments).flatMap(JSON.parse) ?? call
                    dues.append(ran.flatMap(DueDay.of))
                    if c.name == "reminder_add", let at = ran?["due"]?.text.flatMap({ When.date($0) }) {
                        let parts = Calendar.current.dateComponents([.hour, .minute], from: at)
                        if let h = parts.hour, let m = parts.minute { reminderTimes.append((h, m)) }
                    }
                    if let call, let ran { retimed += MovedTimes.of(call, ran) }
                }
                let printed = net.printed(c.name, c.arguments, result, Cards.Trust(steps))
                printed.cards.forEach { emit(.card($0)) }
                let pictures = gotPictures.map { $0.0 }, bytes = Dictionary(gotPictures.map { ($0.0.file, $0.1) }, uniquingKeysWith: { a, _ in a })
                answer(c.name == SkillTool.name ? result : Web.fenced(c.name, Prompt.cap(result, [WebPages.name, DocRead.name, MailTools.read].contains(c.name) ? budget.pageChars : budget.resultChars), server: kit.find(c.name)?.server ?? "") + printed.line, pictures: pictures, bytes: bytes)
                rounds = max(rounds, WebPages.rounds(c, budget), DocRead.rounds(MailTools.opens(c) ? DocRead.name : c.name, budget), EventPlan.rounds(c.name, result, round), steps.last?.corrected == nil ? 0 : round + 5)
                // Its steps begin after it is read.
                if c.name == SkillTool.name, round == 1 { rounds = budget.rounds + 1 }
            }
            if !inWords, sees, let pictures = Prompt.pictureMessage(roundPictures, photo: { roundBytes[$0]?.base64EncodedString() }) { messages.append(refusedPictures ? Prompt.unseen(pictures) : pictures) }
            turn.at(steps); turn.round()
            if inWords, !results.isEmpty { messages.append(ToolProtocol.resultsMessage(calls.map(\.name), results)) }
            if !spec.isEmpty { spec = kit.next() } else if inWords { _ = kit.next() }
            // The plan says itself what became of it, since a model would say what it expected. The model answers what else was asked.
            if !told.isEmpty {
                said.round(); documents?.next(); links.drop(); say(await judged(told), &said, emit); told = ""
                if alone == nil { alone = await !FolderTool.planMore(question, decide) }
                try Task.checkCancellation()
                if alone == true { answered = true; break }
            }
            // The calls set all that was asked for, so their results are the answer.
            if retold, let done = DoneCheck.aloud(Array(steps.dropFirst(from))) {
                let all = DoneCheck.nothingElse(await decide([DoneCheck.besides, DoneCheck.kind], DoneCheck.besidesState(heard.isEmpty ? question : heard, done), DoneCheck.seconds))
                try Task.checkCancellation()
                if all { said.round(); documents?.next(); links.drop(); say(await judged(done), &said, emit); answered = true; break }
            }
        }
        if !answered {
            said.round()
            var spoke = false
            do {
                let end = try await close(messages, spec, steps, routing, sameSignTried, &said, links, emit)
                served = end.model ?? served; finish = end.finish; spoke = end.spoke
            } catch where asked != nil && !touched && !Task.isCancelled && !(error is CancellationError) {}
            let stays = if spoke { true } else { await !backToFirst() }
            if stays { asks = try await asksOnly() }
        }
        if !unseen.isEmpty, !unseenBefore, scheduled == nil, !said.text.isBlank, !said.text.contains(AskedTime.unseen) { say("\n\n" + unseen, &said, emit) }
        if !amiss.isEmpty, !said.text.isBlank { say("\n\n" + amiss, &said, emit) }
        // What a tool said is cut from a long chat, but its steps stay. So a link of the answer stays with the last of them, with who gave it.
        if !links.kept.isEmpty, let at = steps.lastIndex(where: { $0.state == .done && !["image_generate", Cards.name, DocWrite.name].contains($0.tool) }) {
            let there = FoundLinks.Known(FoundLinks.of(steps.map(Kept.saved), [], person: [question], papers: []))
            let more = links.kept.filter { there.pick($0.url) == nil }.map { f in
                var f = f
                if !Kept.mayStay(f.url) { f.answered = true }
                return f
            }
            if !more.isEmpty { steps[at].finds = (steps[at].finds ?? []) + more; emit(.steps(steps)) }
        }
        if said.text.contains("http") { net.turn.found = await turn.now() }
        let whole = LetterSay.whole(question, said.text)
        if whole != said.text { emit(.reworded(whole)) }
        let end = await net.end(whole, Cards.Trust(steps), inDocument: wrote(steps), decide)
        if let words = end.text { emit(.reworded(words)) }
        if !end.calls.isEmpty {
            // Later turns see a call where the words had a card, so the model goes on with its numbers and makes the next one right.
            for a in end.calls { log.append(KeptRound("", [KeptCall(id: "card_\(log.count)", name: Cards.name, arguments: a, result: "shown")])) }
            emit(.rounds(log))
        }
        end.cards.forEach { emit(.card($0)) }
        if !end.note.isEmpty { emit(.text("\n\n" + end.note)) }
        emit(.finished(model: served, cut: Self.cut(finish), asks: asks))
    }

    /// What the decision model said of the message, and whether the voice waits for it.
    @MainActor private final class Wish { var task: Task<Void, Never>?, open = false, no = false, told = false, act: Bool?, settled: (() -> Void)? }

    private var theirs: String { wish.isEmpty ? question : wish }
    /// The call with the day of its event put right, see `EventDay`.
    private func planned(_ c: ToolCall, _ before: [Step], _ calls: [KeptCall]) -> ToolCall {
        guard let given = JSON.parse(c.arguments) else { return c }
        let a = Unsaid.drop(c.name, given)
        let sent = EventDay.sent(came + before.filter { $0.state == .done }.map(\.tool))
        // What pages and mails gave, to hold the day against: only for an event.
        var read: [String] = []
        if c.name == EventPlan.name || c.name == CalendarChange.name, let reads { read = reads(calls).map(\.text) }
        let to = EventDay.settle(c.name, a, said: saidLately + [heard.isEmpty ? question : heard], sourced: sent, today: today(), read: read)
        return to == given ? c : ToolCall(id: c.id, name: c.name, arguments: to.encoded, guardTool: c.guardTool)
    }
    /// When the reminder or the one event of a call begins.
    private func begins(_ c: ToolCall) -> Moment? {
        if c.name != "reminder_add" { return JSON.parse(c.arguments).flatMap { EventDay.of(c.name, $0) } }
        guard let due = Arguments(c.arguments)?.text("due"), let at = When.date(due) else { return nil }
        return due.count == 10 ? Moment(Day(at, .current), 720) : Moment(at)
    }
    /// Whether `answer` says that something is done, in a turn in which nothing was.
    private func falsely(_ answer: String) async -> Bool {
        if !spoken { return DoneCheck.claims(await decide([DoneCheck.wants, DoneCheck.says], DoneCheck.state(question, answer, before: saidBefore), DoneCheck.seconds)) }
        if changedBefore, doneBefore.isEmpty { return false }
        // Nobody can read a spoken answer again. So where no decision model answers in time, the chat model is asked as well, and the first of them that knows it says it.
        let first = FirstAnswer(changedBefore ? 1 : 2), nap = Task { try? await Task.sleep(for: .seconds(DoneCheck.wordAfter)) }
        first.tasks = [Task {
            let s = await decide([DoneCheck.wants, changedBefore ? DoneCheck.saysAfter : DoneCheck.says], DoneCheck.state(theirs, answer, earlier: changedBefore ? doneBefore : "", before: saidBefore), DoneCheck.spokenSeconds)
            if case .of = s { first.says(DoneCheck.claims(s, other: changedBefore && (MovedTimes.other(answer, doneBefore) || DoneCheck.named(answer, theirs, doneBefore)))) } else { nap.cancel(); first.says(nil) }
        }]
        if !changedBefore {
            first.tasks.append(Task {
                await nap.value
                if !Task.isCancelled { first.says(await word(DoneCheck.word, DoneCheck.state(theirs, answer, before: saidBefore).encoded, DoneCheck.spokenSeconds)) }
            })
        }
        defer { nap.cancel(); first.tasks.forEach { $0.cancel() } }
        return await withTaskCancellationHandler { await first.value() } onCancel: { Task { @MainActor in first.says(false) } }
    }
    /// The first of a few questions that knows an answer. False when none does.
    @MainActor private final class FirstAnswer {
        var tasks: [Task<Void, Never>] = []
        private var left: Int, said: Bool?, waits: CheckedContinuation<Bool, Never>?
        init(_ n: Int) { left = n }
        func says(_ yes: Bool?) {
            left -= 1
            guard said == nil, yes != nil || left == 0 else { return }
            said = yes ?? false
            waits?.resume(returning: said ?? false); waits = nil
        }
        func value() async -> Bool { if let said { return said }; return await withCheckedContinuation { waits = $0 } }
    }

    private func wrote(_ steps: [Step]) -> Bool { steps.contains { $0.tool == DocWrite.name && $0.state == .done } }
    private func say(_ t: String, _ said: inout Said, _ emit: (AgentEvent) -> Void) { let t = said.add(t); if !t.isEmpty { emit(.text(t)) } }

    /// The tools stay in this request, because they sit at the head of the prompt and the server would read the whole chat again without them.
    private func close(_ messages: [JSON], _ spec: [JSON], _ steps: [Step], _ routing: String, _ sameSignTried: Bool, _ said: inout Said, _ links: AnswerLinks, _ emit: (AgentEvent) -> Void) async throws -> (finish: String?, model: String?, spoke: Bool) {
        var text = "", finish: String?, model: String?
        let ask = ChatRequest(model: self.model, messages: messages + [Prompt.message(.user, Prompt.closing)], tools: spec, toolChoice: "none", session: routing, maxOut: budget.maxOut, ephemeral: ephemeral)
        do {
            for try await e in backend.chat(ask) {
                switch e {
                case .text(let t): say(await links.add(t), &said, emit)
                case .unsaid: links.drop(); emit(.unsay(said.unsay()))
                case .done(let f, let m): finish = f; model = m
                default: break
                }
                text.collect(e)
            }
            say(await links.end(), &said, emit)
            try Task.checkCancellation()
        } catch let e as SameSignFault {
            if sameSignTried { throw e }
            return try await close(messages, spec, steps, "\(routing).retry", true, &said, links, emit)
        } catch let e as ServerError where text.isEmpty {
            // A server that does not know `tool_choice`: once more without the tools.
            if e.code == 400, !spec.isEmpty { return try await close(messages, [], steps, routing, sameSignTried, &said, links, emit) }
            say(Self.fallback(steps, e.message), &said, emit); return (nil, nil, false)
        } catch {
            if !Task.isCancelled { say(links.broken(), &said, emit) }
            throw error
        }
        if text.isBlank { say(Self.fallback(steps, ""), &said, emit) }
        return (finish, model, !text.isBlank)
    }

    /// What does not fit in the acts of a call. `back`: the call goes back to the model with these words, else the model stays with it.
    private struct Misfit { var wrong: ActCheck.Wrong?, acts: [ActCheck.Act], back: String? }
    /// Whether what was read, or the answer that the person said yes to, has the start of the call: then it is no guess.
    private func startNamed(_ c: ToolCall, _ calls: [KeptCall]) async -> Bool {
        guard let a = Arguments(c.arguments), let acts = ActCheck.acts(c.name, a) else { return false }
        let words = heard.isEmpty ? Quote.split(question).typed : heard, from = await sources?(ActCheck.names(words), calls) ?? []
        return await ActCheck.named(acts, from.map(\.text) + [answerBefore])
    }
    /// The acts that the other calls of this answer and the events that this turn added already take, see `ActCheck.of`.
    private func others(_ tool: String, _ round: [ToolCall], _ steps: [Step]) -> [ActCheck.Act] {
        (round.filter { $0.name == tool }.map(\.arguments) + steps.filter { $0.tool == tool && $0.state == .done && $0.corrected == nil }.map(\.arguments))
            .flatMap { raw in Arguments(raw).flatMap { ActCheck.acts(tool, $0) } ?? [] }
    }
    private func misfit(_ tool: String, _ a: Arguments, _ calls: [KeptCall], others: [ActCheck.Act], _ checking: () -> Void) async -> Misfit? {
        guard let sources, let acts = ActCheck.acts(tool, a) else { return nil }
        let words = heard.isEmpty ? Quote.split(question).typed : heard, names = ActCheck.names(words)
        // The person said yes to a time that the answer before had.
        if !names, ActCheck.agreed(acts, answerBefore) { return nil }
        // Nobody read the times of a picture but the model.
        if EventDay.pictured(came, names: names), ActCheck.twice(acts).isEmpty { return nil }
        let from = await sources(names, calls), key = ActCheck.key(acts), again = sentBack.keys.contains { $0.value < sentBack.round && ActCheck.same($0.key, key) } || sentBack.keys.count >= ActCheck.most
        switch await ActCheck.judged(acts, words, from, today(), tool, others: others) {
        case .fits: return nil
        case .wrong(let w): if sentBack.keys[key] == nil { sentBack.keys[key] = sentBack.round }; return Misfit(wrong: w, acts: acts, back: again ? nil : ActCheck.told(w, acts, tool))
        case .unsure:
            if again { return nil }
            checking()
            guard ActCheck.wrong(await decide([ActCheck.question], ActCheck.state(acts, words, from, today(), tool), ActCheck.seconds)) else { return nil }
            if sentBack.keys[key] == nil { sentBack.keys[key] = sentBack.round }
            return Misfit(wrong: nil, acts: acts, back: ActCheck.told(tool))
        }
    }

    /// Runs one call, after the user's answer where it needs one, and returns what the model reads.
    func perform(_ c: ToolCall, _ tool: Tool?, /** The call as the model made it, where another one runs in its place. */ own: ToolCall? = nil, _ steps: inout [Step], said: String? = nil, /** The person wrote another day, so they are asked. */ otherDay: DayWords.Said? = nil, slip: String? = nil, known: (@MainActor @Sendable () async -> FoundLinks.Known)? = nil, calls: [KeptCall] = [], /** The other calls of this answer. */ round: [ToolCall] = [], answer: @escaping @MainActor (String) -> Void = { _ in }, unseen: @escaping @MainActor (String) -> Void = { _ in }, pictures: @escaping @MainActor (KeptToolPicture, Data) -> Void = { _, _ in }, _ emit: @escaping (AgentEvent) -> Void) async throws -> String {
        var step = Step(id: c.id, tool: c.name, arguments: c.arguments, said: said, acted: false)
        if let tool, !tool.server.isEmpty { step.title = tool.label }
        let at = steps.count
        var live = steps
        defer { steps = live }
        live.append(step)
        func show(_ s: Step) { live[at] = s; emit(.steps(live)) }
        func end(_ state: Step.State, _ words: String) { step.state = state; step.result = String(StepText.mail(step.tool, WebText.plain(Kept.step(step.tool, words, state))).prefix(400)); show(step) }

        guard let tool else { end(.failed, "This tool is switched off or gone."); return "Error: that tool is not available." }
        let guardPerm = c.guardTool.flatMap(Tools.named).map(level) ?? .auto
        let toolPerm = Permission.strictest(level(tool), guardPerm)
        guard toolPerm != .off else { end(.failed, "This tool is switched off or gone."); return "Error: that tool is not available." }
        guard var args = Arguments(c.arguments) else { end(.failed, "The model asked in a way that Caboose could not read."); return "Error: the arguments were not valid JSON." }
        if let a = Arguments(json: Unsaid.drop(tool.name, args.json)), a.json != args.json { args = a; step.arguments = a.json.encoded }
        if let slip { end(.failed, slip); return "Error: \(slip)" }
        if let check = tool.check {
            do { try check(args) } catch {
                let why = error.told("It did not work.")
                end(.failed, why)
                return "Error: \(why)"
            }
        }
        if let texts {
            let homed = await EventZones.settle(tool.name, args, { await texts(calls) }, zoned)
            if homed.json != args.json { args = homed; step.arguments = args.json.encoded }
        }
        let ran = steps, look = found, known = known ?? { await look(ran, []) }
        let written = await LinkFields.plain(tool.name, args.json, known), plain = written != args.json
        if plain, let a = Arguments(json: written) { args = a; step.arguments = written.encoded }
        var alarm: UUID?
        var events: [String]?, adds: [EventBack]?, here: [EventBack]?, undo: String?, foundTrace: SearchTrace?, foundProblem: SearchProblem?, readNote: String?, readPage: ReadPageCard?, weather: WeatherCard?, card: FactCard?, setUp: SetUpOffer?, finds: [FoundLinks.Found]?, context = context { alarm = $0 }
        context.events = { events = $0 }; context.adds = { adds = $0 }; context.here = { here = $0 }; context.call = c.id; context.setUndo = { undo = $0 }; context.onRead = { readNote = $0 }; context.onReadPage = { readPage = $0 }; context.onWeather = { weather = $0 }; context.onHealth = { step.health = true }; context.onCard = { [attended = context.attended && !context.scheduled] c in
            card = c
            // What goes on after the answer is there at once, with how far it is.
            if attended, c.kind == FactCard.watch { step.card = c; show(step) }
        }; context.corrects = ReminderChange.Old(); context.onSetUp = { setUp = $0 }; context.onFinds = { finds = $0 }
        context.acted = { step.acted = true }; context.answer = answer; context.unseen = unseen; context.found = known
        context.onSearch = { trace, problem in foundTrace = trace; foundProblem = problem }
        context.onPicture = pictures
        context.progress = { line in step.result = String(line.prefix(400)); show(step) }
        context.setParts = { parts in step.parts = parts; show(step) }
        var selfGate: SelfHelp.Gate?
        if tool.name == SelfHelp.changeName {
            let g = SelfHelp.gate(args.text("action"), target: args.text("target"), value: args.text("value"), billedSearch: context.billedSearch, personText: context.userText)
            if let r = g.refused { end(.failed, r); return "Error: \(r)" }
            selfGate = g
        }
        let given = args
        var question = tool.ask(args), always = false, plan: EventPlan?, changed = ""
        if let why = await EventPlan.first(tool.name, args, ran, context) { end(.done, why); return why }
        if tool.name == "reminder_add", !context.resumed, let why = await ReminderBook.already(context.reminders, args) { end(.done, why); return why }
        // A day that the person wrote themselves was looked at before.
        let first = own.flatMap { $0.name == tool.name ? nil : Arguments($0.arguments) }
        let checked = first == nil ? tool.name : own!.name
        let amiss = otherDay != nil ? nil : await misfit(checked, first ?? args, calls, others: others(checked, round, steps)) { step.result = ActCheck.checking; show(step) }
        if let amiss, let back = amiss.back {
            step.corrected = ActCheck.step(amiss.wrong, amiss.acts)
            end(.done, back)
            return back
        }
        step.result = ""; context.misfit = amiss?.wrong
        if let settle = tool.settle {
            do { let s = try await settle(args, context); args = s.arguments; question = s.question; always = s.asks; plan = s.plan; step.arguments = args.json.encoded } catch let e as NothingToDo {
                // It is so already. That is no fault, and there is nothing to ask.
                end(.done, e.message)
                return e.message
            } catch {
                end(.failed, error.told("It did not work."))
                return "Error: \(error.told("It did not work."))"
            }
        }
        let doubt = context.attended && !context.scheduled ? otherDay : nil
        if let doubt { question += "\n" + DayWords.card(doubt) }
        let wrongDay = context.attended && !context.scheduled ? amiss?.wrong.flatMap { $0.kind == .day ? ActCheck.card($0) : nil } : nil
        if let wrongDay { question += "\n" + wrongDay }
        // A start or an end that the source does not have is said on the card that asks too, but it asks nothing more than it did.
        if context.attended, !context.scheduled, let wrong = amiss?.wrong, wrong.kind == .time || wrong.kind == .end, case let said = ActCheck.card(wrong), !said.isEmpty { question += "\n" + said }
        let open = (plan?.open ?? 0) > 0 || doubt != nil || wrongDay != nil
        let selfRead = selfGate != nil && selfGate?.asks != true
        // browser_open asks for the site itself on the browser card, and a job at the computer with the card of the computer, so the chat does not
        // ask for the tool first.
        let asks = open || plan?.tells == true || (tool.name != BrowserTools.openName && !ComputerTools.askThemselves.contains(tool.name) && (toolPerm == .ask || tool.name == SelfHelp.changeName) && !selfRead)
        let auto = autoMode() && !always && !open
        var careful = Unasked.now != nil && (!asks || auto) && !tool.plans && !selfRead && Unasked.changes(tool, c.guardTool.flatMap(Tools.named), args)
        if careful { careful = await !allowed(tool, question) }
        // Mem has no place for a question under the answer, so there the card asks.
        if !careful, tool.name == MemTools.save, !asks || auto, let o = outside(ran), let about = context.about { careful = await !about.theirs(args.text("content"), heard.isEmpty ? self.question : heard, o) }
        if asks || careful, !tool.plans {
            if auto, !careful { step.decision = .auto } else {
                if !careful, tool.usual == .ask, await !checkAsked(tool, question) {
                    live.remove(at: at); emit(.steps(live))
                    return AskCheck.skipResult
                }
                step.state = .waiting; show(step)
                let guardAsk = c.guardTool.flatMap(Tools.named).map { level($0) == .ask } ?? false
                var saves: [String] = []
                if level(tool) == .ask { saves.append(tool.name) }
                if guardAsk, let guardTool = c.guardTool { saves.append(guardTool) }
                if saves.isEmpty { saves = [tool.name] }
                // A spoken change is checked like a call of its own, and the card says what comes of it.
                let setting = context
                let call = tool.name == SelfHelp.changeName || plan?.steps.isEmpty == true ? nil : GateCall(tool, given: given, now: .init(arguments: args, summary: question, plan: plan)) { a in
                    try tool.check?(a)
                    let a = Arguments(json: await LinkFields.plain(tool.name, a.json, known)) ?? a
                    guard let settle = tool.settle else { return .init(arguments: a, summary: tool.ask(a), plan: nil) }
                    let s = try await settle(a, setting)
                    return .init(arguments: s.arguments, summary: s.question, plan: s.plan)
                }
                switch await ask(Approval(step: step, summary: question, plan: plan, saves: saves, once: careful || doubt != nil || wrongDay != nil, call: call)) {
                case .once: step.decision = .once
                case .always: step.decision = .always
                case .no: step.decision = .skipped; end(.skipped, DoneCheck.no); return "The user said no. Do not try it again unless they ask."
                case .stopped: step.decision = .skipped; end(.skipped, "Stopped."); throw CancellationError()
                }
                // What runs is what the card showed when the yes came.
                if let call, call.revision > 0 {
                    changed = CardChange.told(args.json, call.now.arguments.json)
                    args = call.now.arguments; plan = call.now.plan; step.arguments = args.json.encoded
                }
            }
        }
        if let plan {
            guard plan.open == 0 else { end(.skipped, "The day was not picked."); return "The user has not said which day is right. Nothing was added. Ask them." }
            // What is written is what the card showed.
            if plan.steps.isEmpty {
                guard let a = plan.add() else { end(.skipped, "Nothing was left to add."); return "The user left out every event. Nothing was added." }
                args = a; step.arguments = a.json.encoded; changed = plan.told
            }
        }
        // Another day or time was the word of the person, so there is nothing left to say.
        if let amiss, !changed.isEmpty, !ActCheck.sameTimes(amiss.acts, ActCheck.acts(tool.name, args)) { context.misfit = nil }
        if tool.name == "memory_save", step.decision != .once, step.decision != .always { context.outside = outside(ran) }
        context.heard = heard; context.mayRemember = { emit(.mayRemember($0)) }
        step.repeats = CutStep.repeats(tool.name, step.arguments, marked: tool.reads == true, presses: tools.contains { $0.name == "browser_click" && level($0) != .off })
        step.state = .running; show(step)
        let start = Date.now
        do {
            var result = try await tool.run(args, context)
            if plain, !result.lowercased().hasPrefix("error:") { result += LinkFields.note }
            if !changed.isEmpty, !result.lowercased().hasPrefix("error:") { result += "\n" + changed }
            try Task.checkCancellation()
            step.seconds = Date.now.timeIntervalSince(start); step.alarm = alarm; step.events = events; step.adds = adds; step.here = here; step.undo = undo
            step.sources = foundTrace?.sources; step.searchNote = foundTrace?.note; step.leftOut = foundTrace.flatMap { $0.leftOut.isEmpty ? nil : $0.leftOut }; step.searchProblem = foundProblem; step.readNote = readNote; step.readPage = readPage; step.weather = weather; step.setUp = setUp; step.finds = finds
            if context.attended, !context.scheduled { step.card = card }
            end(.done, result)
            // Only for the model, so the step does not show it. A spoken answer is all there is, and names the rows itself.
            if step.card?.lookup == true, !context.voice { result += "\n" + FactCards.note }
            if tool.name == "memory_save", result.hasPrefix(AboutMe.kept) { emit(.remembered(args.text("text").trimmingCharacters(in: .whitespacesAndNewlines))) }
            return result
        } catch {
            try Task.checkCancellation()
            step.seconds = Date.now.timeIntervalSince(start)
            if (error as? ToolFault)?.settings == true { step.settings = true }
            step.sources = foundTrace?.sources; step.searchNote = foundTrace?.note; step.leftOut = foundTrace.flatMap { $0.leftOut.isEmpty ? nil : $0.leftOut }; step.searchProblem = foundProblem; step.readNote = readNote; step.readPage = readPage
            // The model gets the whole reason and puts it into words.
            let said = (error as? Told)?.said ?? "", why = error.told("It did not work.")
            end(.failed, why)
            return "Error: \(said.isEmpty ? why : said)"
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
            + (why.isEmpty ? "" : " \(why)") + " Ask me to go on."
    }
}
