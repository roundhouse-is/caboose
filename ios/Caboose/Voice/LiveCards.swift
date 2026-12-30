import Foundation

/// A card of a talk: one that asks, or what was done.
struct LiveCard: Identifiable, Equatable {
    var step: Step
    /// Set while it asks.
    var approval: Approval?
    var facts = ""
    var at = Date.now
    /// Turn in which this card was created or resolved, so Live orders Done/Undo cards against rich items.
    var turn = 0
    /// What became of an undo.
    var back = ""
    var id: String { step.id }
    var asks: Bool { approval != nil }
    static let out = "Taken out again"

    /// The line that stands over what was done.
    var head: String {
        if !back.isEmpty { return back }
        switch step.state {
        case .skipped: return "Not " + (step.tool == EventPlan.name ? "added" : step.tool == "email_send" ? "sent" : "done")
        case .failed: return "\(step.label): failed"
        // Nobody can tell, so it is not told as done.
        case .unsure: return CutStep.line
        case .running, .waiting: return "One moment"
        case .done: break
        }
        if step.tool == "email_send" { return "Sent, \(at.formatted(.dateTime.hour(.twoDigits(amPM: .omitted)).minute()))" }
        let auto = step.decision == .auto ? ", auto mode" : ""
        if step.tool == EventPlan.name, step.events?.isEmpty == false || step.adds?.isEmpty == false { return "In your calendar" + auto }
        return (Tools.named(step.tool)?.receipt).flatMap { $0.isEmpty ? nil : $0 + auto } ?? "\(step.label): done\(auto)"
    }
    /// What stands under `head`. The question of a card of events is over, and after an undo it would ask for what was just taken out.
    var lines: [String] {
        var all = facts.split(separator: "\n").map(String.init).filter { !$0.isBlank }
        if !asks, let first = all.first, [EventPlan.name, CalendarChange.name].contains(step.tool) {
            // Without a look at the calendar one event is told as `Add "Tea" on Wednesday`, see `EventPlan.about`.
            if first.hasPrefix("Add \"") { all[0] = String(first.dropFirst(4)) } else if all.count > 1, first.hasSuffix("?") || first.hasPrefix("Add ") { all.removeFirst() }
        }
        return all.map { $0.hasSuffix("?") ? String($0.dropLast()) : $0 }.filter { $0 != head }
    }
    /// What a talk shows of `s`: what a card asked, and what was changed without one.
    static func shows(_ s: Step) -> Bool {
        s.state != .waiting && s.state != .running && (s.decision != nil || s.undo?.isEmpty == false || s.card?.kind == FactCard.reminder || s.events?.isEmpty == false || s.adds?.isEmpty == false)
    }
}

/// The cards of one talk, for both ways of Live: what asks is asked aloud and answered by voice or by a tap, and what was done stays with its Undo.
@MainActor @Observable final class LiveCards {
    private(set) var list: [LiveCard] = []
    @ObservationIgnored let asks = LiveAsk()
    @ObservationIgnored private unowned let chat: ChatModel
    /// The answer to something else that was said meanwhile, whose cards are here too.
    @ObservationIgnored private var beside: [ObjectIdentifier: ChatModel] = [:]
    @ObservationIgnored private var voices: [String: Voice] = [:]
    @ObservationIgnored private var undoing: Set<String> = []
    static let back = "It is out again.", allBack = "They are out again.", notAll = "Not all taken back", notBack = "Not taken back", ended = "Live ended before you answered, so this was not done."

    init(_ chat: ChatModel) {
        self.chat = chat
        asks.judge = { [unowned self] in await judge($0, $1, light: $2) }
    }
    private var app: AppModel { chat.app }
    private func put(_ id: String, _ make: (LiveCard?) -> LiveCard?) {
        let i = list.firstIndex { $0.id == id }
        guard let now = make(i.map { list[$0] }) else { return }
        if let i { if list[i] != now { list[i] = now } } else { list.append(now) }
    }

    private var helper: (server: Server, model: String) {
        let chats = app.settings.of(.chat)
        // The model that the person chose, as for every other decision of the chat. The small one for side jobs missed more of the yes answers.
        return (app.client(chats), app.model(.chat))
    }
    private func judge(_ asked: String, _ words: String, light: Bool) async -> SpokenReply {
        let h = helper, app = app
        return await SpokenJudge.ask(asked, words, light: light, by: .init(
            decide: { await app.decide($0, $1, seconds: $2) },
            word: { await h.server.decideWord(h.model, question: $0, data: $1, seconds: $2) },
            sort: { await h.server.sortWords(h.model, system: $0, data: $1, seconds: $2) }
        ))
    }

    private final class Voice: AskingCard {
        let a: Approval, id: String
        unowned let cards: LiveCards
        weak var chat: ChatModel?
        /// The card is under the lock now.
        let locked: () -> Bool
        /// What the card showed before the last change.
        private var was: (args: JSON, revision: Int)?
        /// What the last spoken change did to an event, and the revision that it made.
        private var moved: (revision: Int, said: String)?
        /// The revision that a spoken change made, which the voice tells itself.
        private(set) var told = -1
        init(_ a: Approval, _ cards: LiveCards, _ chat: ChatModel, locked: @escaping () -> Bool) { self.a = a; id = a.step.id; self.cards = cards; self.chat = chat; self.locked = locked }
        private var waits: Bool { chat?.approval?.id == a.id }
        func asked() -> AskedCard? {
            guard waits else { return nil }
            let call = a.call, revision = call?.revision ?? 0, label = a.step.label
            func mute(_ words: String) -> AskedCard { AskedCard(id: id, version: revision, say: words, short: "", name: label, voice: false) }
            // Under the lock only that a question waits, and what a person types is never spoken.
            if locked() { return mute(SpokenCard.locked) }
            if a.secret != nil { return mute(SpokenCard.password) }
            if let plan = a.events { return SpokenCard.event(id, plan, moved: moved.flatMap { $0.revision == plan.revision ? $0.said : nil } ?? "") }
            let args = call?.now.arguments.json ?? JSON.parse(a.step.arguments) ?? .obj()
            let card = SpokenCard.of(id, revision, tool: a.step.tool, label: label, args: args, summary: call?.now.summary ?? a.summary)
            guard let was, revision > was.revision else { return card }
            return SpokenCard.changed(card, tool: a.step.tool, was: was.args, now: args)
        }
        /// As a change of the card, so a tap and a voice change it in one place.
        private func change(_ plan: EventPlan, _ words: String) async -> AskedCard? {
            let h = cards.helper, was = plan.revision
            let state = CardChange.state(card: plan.summary, question: plan.askedAloud, titles: plan.events.map(\.title), words)
            let said = await h.server.rewrite(h.model, system: CardChange.event, data: state.encoded, seconds: CardChange.seconds)
            // It may have been changed or answered by hand meanwhile.
            guard plan.revision == was, let made = CardChange.parse(said), let change = try? EventChange(CardChange.dated(made, words, now: Moment(.now))), case .taken(let got) = plan.change(change), !got.isEmpty else { return nil }
            told = plan.revision; moved = (told, got)
            return asked()
        }
        func change(_ words: String) async -> AskedCard? {
            if let plan = a.events { return await change(plan, words) }
            guard let call = a.call else { return nil }
            let h = cards.helper, was = (call.now.arguments.json, call.revision), given = call.given.json, spec = call.tool.parametersJSON
            let said = await h.server.rewrite(h.model, system: CardChange.system, data: CardChange.state(call.tool.name, spec, given, words).encoded, seconds: CardChange.seconds)
            guard let made = CardChange.read(said, names: Set((spec.fields ?? []).map(\.key)), was: given), let args = Arguments(json: CardChange.dated(made, words, was: given, now: Moment(.now))) else { return nil }
            self.was = was
            return await call.change(args) == nil ? asked() : nil
        }
        func allow(_ version: Int) -> Bool {
            guard waits, (a.call?.revision ?? 0) == version || a.events != nil else { return false }
            if let plan = a.events, plan.add(revision: version) == nil { return false }
            chat?.resolve(.once)
            return true
        }
        func deny() { if waits { a.events?.close(); chat?.resolve(.no) } }
    }

    /// A tool asks: its card stands in Live, and its question is spoken.
    func ask(_ a: Approval, in from: ChatModel) {
        put(a.step.id) { _ in LiveCard(step: a.step, approval: a, facts: a.summary, turn: from.richTurn) }
        let voice = Voice(a, self, from) { [unowned self] in hidden }
        voices[a.step.id] = voice
        asks.ask(voice)
    }
    /// An event was changed on the card. A change by hand is said too, and one by voice is told by the voice itself.
    func touched(_ a: Approval) {
        guard let plan = a.events, !plan.closed, let v = voices[a.step.id], v.told != plan.revision else { return }
        asks.changed(a.step.id)
    }
    /// It was answered, by voice or by hand.
    func answered(_ a: Approval) {
        put(a.step.id) { $0.map { var c = $0; c.approval = nil; c.facts = a.words; c.turn = chat.richTurn; return c } }
        voices[a.step.id] = nil
        asks.done(a.step.id)
    }
    func resolve(_ c: LiveCard, _ answer: Approval.Answer) {
        guard let a = c.approval else { return }
        ([chat] + Array(beside.values)).first { $0.approval?.id == a.id }?.resolve(answer)
    }
    private var hidden: Bool {
        app.lock.healthFolder(for: chat.chat?.id, about: chat.about, person: chat.secret, store: app.store, links: app.links) != nil && app.lock.isShut
    }
    /// The lock opened or shut, so another part of the card may be said.
    func unlocked() { for c in list where c.asks { asks.changed(c.id) } }

    func stepped(_ steps: [Step]) {
        // Some servers give every round the same ids: a call that begins is a new one, and an undo before it says nothing of it.
        for s in steps where s.state == .running || s.state == .waiting { list.removeAll { $0.id == s.id && !$0.back.isEmpty } }
        for s in steps where LiveCard.shows(s) || list.contains(where: { $0.id == s.id }) {
            put(s.id) { c in
                guard var c else { return LiveCard(step: s, facts: Self.facts(s), turn: chat.richTurn) }
                if c.step.state != s.state { c.at = .now; c.turn = chat.richTurn }
                c.step = s
                return c
            }
        }
    }
    /// What a step did that no card asked about: the words that its card would have had.
    private static func facts(_ s: Step) -> String { Tools.named(s.tool).flatMap { t in Arguments(s.arguments).map(t.ask) } ?? "" }

    var results: [EventGroup] { chat.results }
    var events: EventCardDesk { chat.events }
    var written: [String: EventBack] { EventResults.last(EventResults.rows(chat.entries)) }
    private func entry(_ c: LiveCard) -> Entry? { chat.entries.last { $0.steps.contains { $0.id == c.id } } }
    /// The card of the events that `c` is about, once the answer is in the chat. Nil when they are all taken out again.
    func group(_ c: LiveCard, in all: [EventGroup]) -> EventGroup? {
        guard c.back.isEmpty, let e = entry(c), let at = e.steps.firstIndex(where: { $0.id == c.id }) else { return nil }
        return all.first { g in !g.events.isEmpty && g.rows.contains { $0.id == "\(e.id)#\(at)" } }
    }
    /// Undo needs the answer in the chat, where the next turn reads what became of it.
    func undoes(_ c: LiveCard) -> Bool {
        guard !c.asks, c.back.isEmpty, c.step.state == .done else { return false }
        if let card = c.step.card, card.kind == FactCard.reminder { return FactCards.undoes(card, now: Date.now.ms) }
        return entry(c) != nil && (c.step.events?.isEmpty == false || c.step.adds?.isEmpty == false || c.step.undo?.isEmpty == false)
    }
    /// Takes back what a card did. Returns what is said about it, nil when there was nothing to take back.
    func undo(_ id: String) async -> String? {
        // A second tap would find nothing left and say that it cannot be taken back.
        guard let c = list.first(where: { $0.id == id }), undoes(c), undoing.insert(id).inserted else { return nil }
        defer { undoing.remove(id) }
        let e = entry(c), ok: Bool, group = group(c, in: chat.results)
        var said = Self.back, head = LiveCard.out, part = ""
        if let card = c.step.card, card.kind == FactCard.reminder {
            let now = try? await ReminderTaps.undo(app.reminders, card)
            ok = now != nil
            // One that was changed is still set, as it was before.
            if let now, now.state != FactCard.out { head = EventPlan.stepBack; said = head + "." }
            if let now, let e, let at = e.steps.firstIndex(where: { $0.id == id }) { chat.change(card: now, at: at, of: e) }
        } else if SelfHelp.readUndo(c.step.undo ?? "") != nil { ok = await chat.takeBackChange(c.step, e) } else if let e {
            var now = ""
            if let group {
                let rows = EventResults.places(chat.entries).filter { p in !p.tap && group.step.contains { $0.id == p.id } }
                ok = await chat.events.back(group)
                part = ok ? "" : chat.events.parts[group.id] ?? ""
                // The card stays, one step back.
                if group.tapped { return ok ? EventPlan.stepBack + "." : part.isEmpty ? EventCardDesk.stays : part }
                now = rows.compactMap { p in p.entry.steps.indices.contains(p.at) ? p.entry.steps[p.at].result : nil }.first(where: EventPlan.isBack) ?? ""
            } else { let t = await chat.takeBackSaying(c.step, e); ok = t.ok; part = t.said; now = e.steps.first { $0.id == id }?.result ?? "" }
            if now.hasPrefix(EventPlan.out + ",") { said = now; head = Self.notAll } else if !now.hasPrefix(EventPlan.out), EventPlan.isBack(now) { said = now + "."; head = now } else if max(c.step.events?.count ?? 0, c.step.adds?.count ?? 0) > 1 { said = Self.allBack }
        } else { ok = false }
        // Later cards about the same events went with it, or have less to take back.
        for x in list where x.id != id || group != nil {
            guard let s = entry(x)?.steps.first(where: { $0.id == x.id }), s != x.step else { continue }
            put(x.id) { $0.map { var c = $0; c.step = s; if c.back.isEmpty, s.undo == nil, EventPlan.isBack(s.result) { c.back = group == nil ? s.result : s.result.hasPrefix(EventPlan.out + ",") ? Self.notAll : s.result.hasPrefix(EventPlan.out) ? LiveCard.out : s.result }; return c } }
        }
        guard ok else {
            // Part of it is out: it says which, and the card keeps its Undo for the rest.
            if !part.isEmpty { return part }
            guard let ids = c.step.events, !ids.isEmpty, c.step.adds?.isEmpty != false, await Phone.deleted(ids) else { return "That cannot be taken back now." }
            // Somebody took it out in Calendar, so the card does not say that it is there.
            put(id) { $0.map { var c = $0; c.back = Self.notBack; return c } }
            return ids.count == 1 ? "It is no longer in your calendar." : "They are no longer in your calendar."
        }
        // One Undo of a card with two acts takes back the last of them first, whichever it goes by.
        if group == nil { put(id) { $0.map { var c = $0; c.back = head; return c } } }
        return said
    }
    /// When `words` take back the last thing that was done in this talk, it is taken back and the answer is returned.
    func undoes(_ words: String) async -> String? {
        guard let c = list.last(where: { !$0.asks && $0.step.state == .done && $0.back.isEmpty }), undoes(c) else { return nil }
        let h = helper, app = app
        let asked = await SpokenUndo.ask(c.step.label, words) { await app.decide($0, $1, seconds: $2) } word: { await h.server.decideWord(h.model, question: $0, data: $1, seconds: $2) }
        return asked ? await undo(c.id) : nil
    }

    /// Something else that was said while a card waits. The chat is busy with that card, so a model of its own answers, with the last words of
    /// the talk, and both go into the chat. Returns what to say.
    func answer(_ words: String, live: LiveModel) async -> String {
        guard let store = try? Store.temporary() else { return "I could not answer that now." }
        let side = ChatModel(app, store: store)
        side.talking = live
        beside[ObjectIdentifier(side)] = side
        defer { beside[ObjectIdentifier(side)] = nil; side.close(keepsTalk: true) }
        side.follow(chat.entries.suffix(8))
        let got = await side.realtimeAsk(words, title: words, system: "")
        let said = got.map { $0.words.isBlank ? "I have no answer to that." : $0.words } ?? "I could not answer that now."
        chat.kept(asked: words, said: said, steps: got?.steps ?? [])
        return said
    }

    /// Live ends. What still asks gets a no from the end of the turn, and the chat says that nothing was done.
    func end() {
        let open = list.filter(\.asks)
        asks.stop(); voices = [:]
        for c in open {
            var s = c.step
            s.state = .skipped; s.decision = .skipped; s.result = Self.ended
            chat.kept(asked: nil, said: Self.ended + "\n" + (c.facts.split(separator: "\n").first ?? ""), steps: [s])
        }
        beside.values.forEach { $0.resolve(.stopped); $0.stop() }
        list = []
    }
}
