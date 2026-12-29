import Foundation
import SwiftData

/// The scheduled runs: which one is due, what starts it, and how it ended. iOS does not promise to start an app at a time, so there are several
/// ways in, and whichever comes first runs the entry.
@Observable final class Timetable: Woken {
    /// `time`: nobody asked for it, so it waits for the server. `notice`: a person tapped its notice. `shortcut` comes at the time that the
    /// person set in Shortcuts.
    enum Way { case time, person, notice, shortcut }
    private let app: AppModel
    private weak var router: Router?
    private var context: ModelContext { app.store.context }
    @ObservationIgnored var phone = RunPhone()
    /// The runs that are being answered, by their id.
    private(set) var live: [UUID: ChatModel] = [:]
    /// The way back for the last one that was deleted, which the list of runs shows for a while.
    var deleted: YourTurnUndo?
    @ObservationIgnored private var ends: [UUID: Task<Void, Never>] = [:]
    @ObservationIgnored private var planning: Task<Void, Never>?
    @ObservationIgnored private var timer: Task<Void, Never>?
    /// The approval that a notice was shown for.
    @ObservationIgnored private var told: UUID?
    /// The number in the timing record of each run that began for its time.
    @ObservationIgnored private var timing: [UUID: Int] = [:]
    static let most = 60
    /// Seconds before a run whose server was away or busy goes on, and as many more after each try.
    private static let pause: TimeInterval = 60

    init(_ router: Router) { self.router = router; app = router.app }

    var all: [Automation] { (try? context.fetch(FetchDescriptor<Automation>(sortBy: [SortDescriptor(\.number)]))) ?? [] }
    subscript(number: Int) -> Automation? { all.first { $0.number == number } }
    /// The one that comes next.
    var next: Automation? { all.filter { $0.due != nil }.min { $0.due! < $1.due! } }
    func running(_ a: Automation) -> (run: AutomationRun, chat: ChatModel)? { a.runs.lazy.compactMap { r in self.live[r.id].map { (r, $0) } }.first }
    private func run(of chat: UUID) -> AutomationRun? { all.lazy.flatMap(\.runs).first { $0.chat == chat } }
    private func name(_ a: Automation, _ key: Date) -> String { "\(RunBell.front)\(a.number):\(Int(key.timeIntervalSince1970))" }
    private func thread(_ a: Automation) -> String { RunBell.stack }
    private func save() { try? context.save() }

    // MARK: Changes

    /// Keeps a new entry, or what was changed in one.
    func keep(_ d: RunDraft, in old: Automation? = nil) -> Automation {
        let a = old ?? Automation(number: (all.last?.number ?? 0) + 1), now = phone.now(), once = d.once(now)
        let same = a.kind == d.times.kind && a.hour == d.hour && a.minute == d.minute && a.once == once
        a.name = d.name.isBlank ? RunDraft.short(d.prompt) : d.name.trimmingCharacters(in: .whitespacesAndNewlines)
        a.prompt = d.prompt.trimmingCharacters(in: .whitespacesAndNewlines); a.tools = d.tools?.sorted()
        if old == nil { context.insert(a) }
        if old == nil || !same {
            (a.kind, a.hour, a.minute, a.once) = (d.times.kind, d.hour, d.minute, once)
            if a.times == .once { a.on = true }
            a.due = a.next(after: now)
        }
        save(); plan()
        return a
    }
    func turn(_ a: Automation, on: Bool) { a.on = on; a.due = a.next(after: phone.now()); save(); plan() }
    func delete(_ a: Automation) {
        running(a)?.chat.stop()
        let old = (a.number, a.name, a.prompt, a.kind, a.hour, a.minute, a.once, a.on, a.tools, a.due, a.exact)
        let runs = a.runs.filter { $0.end != .running }.map { ($0.id, $0.at, $0.end, $0.text, $0.chat, $0.slot, $0.times, $0.asks) }
        context.delete(a); save(); plan()
        deleted = YourTurnUndo(message: "Deleted: \(old.1)") { [weak self] in
            guard let self else { return }
            // One that was added since may have its number.
            let b = Automation(number: self[old.0] == nil ? old.0 : (all.last?.number ?? 0) + 1)
            (_, b.name, b.prompt, b.kind, b.hour, b.minute, b.once, b.on, b.tools, b.due, b.exact) = old
            context.insert(b)
            for (id, at, end, text, chat, slot, times, asks) in runs {
                let r = AutomationRun(at: at, end, text, slot: slot); (r.id, r.chat, r.times, r.asks) = (id, chat, times, asks)
                context.insert(r); r.automation = b
            }
            save(); plan()
        }
    }
    /// The entries of a backup have no time yet.
    func restored() { let now = phone.now(); for a in all { a.due = a.next(after: now) }; save(); plan() }

    // MARK: Starts

    /// Runs what is due. Without a connection it stays due and is tried again.
    func wake() async {
        guard app.ready else { return }
        catchUp()
        if all.contains(where: { late($0) || cut($0) != nil }) {
            await app.refresh(quiet: true)
            if app.link != .down {
                for a in all where late(a) { start(a, .time) }
                for a in all { if let r = cut(a) { again(r, of: a) } }
            }
        }
        plan()
    }
    /// Its newest run, when that was cut and may go on now.
    private func cut(_ a: Automation) -> AutomationRun? { a.last.flatMap { r in running(a) == nil && r.goesOn.map { $0 <= phone.now() } == true ? r : nil } }
    /// Goes on with a run that was cut, in its chat and from its steps.
    private func again(_ r: AutomationRun, of a: Automation) {
        guard let chat = r.chat.flatMap({ app.store.chat($0.uuidString) }) else { r.goesOn = nil; r.end = .fault; r.text = Self.gone; return }
        let c = router?.model(chat) ?? ChatModel(app, chat: chat)
        // The person is writing with it at this moment.
        guard !c.busy else { return }
        r.starts += 1
        resume(r, of: a, in: c)
    }
    private static let gone = "Its chat is gone, so it could not go on."
    private func late(_ a: Automation) -> Bool { a.due.map { $0 <= phone.now() } == true && running(a) == nil }

    /// Starts a run and returns its chat, or the chat of the one that is running already. All of it happens before anything is waited for, so
    /// two starts at the same moment are one run.
    @discardableResult func start(_ a: Automation, _ way: Way) -> ChatModel? {
        if let now = running(a) { return now.chat }
        catchUp(a)
        let now = phone.now()
        // Shortcuts may come a moment before the time, or after another way in has finished the run.
        if way == .shortcut, let l = a.last, l.slot != nil, now.timeIntervalSince(l.at) < 120 { return nil }
        let slot = a.due.flatMap { $0 <= now.addingTimeInterval(way == .shortcut ? 300 : 0) ? $0 : nil }
        if way == .time, slot == nil { return nil }
        // One that asked something ended, so its question stays.
        for r in a.runs where r.end == .open && !r.asks {
            // What may have been done waits for a look also when nothing goes on with it.
            let unsure = r.chat.flatMap { app.store.chat($0.uuidString) }?.ordered.contains { $0.steps.contains { $0.state == .unsure } } == true
            r.end = unsure ? .unsure : .fault; r.goesOn = nil; r.text = "It was not finished when the next run began."
        }
        let r = AutomationRun(at: now, .running, slot: slot)
        context.insert(r); r.automation = a
        if let slot { a.due = nil; a.exact = way == .shortcut; a.due = a.next(after: max(now, slot)); phone.drop(name(a, slot), false) }
        if let slot { timing[r.id] = phone.times.begin(.timetable, planned: slot, way: began(way), now: now) }
        prune(a)
        let c = ChatModel(app)
        answer(r, of: a, in: c) { c.submit(a.prompt, waits: false) }
        return c
    }
    private func began(_ way: Way) -> RunTimes.Way {
        switch way {
        case .time: app.away.open() ? .app : .background
        case .person: .app
        case .notice: .notice
        case .shortcut: .shortcut
        }
    }
    /// Goes on with a run that had to wait for a person or was cut, when its chat is opened. One that needed a look has had it.
    func opened(_ c: ChatModel) {
        if let id = c.chat?.id, !c.temporary { AutomationRun.looked(id, context) }
        guard !c.busy, let id = c.chat?.id, let r = run(of: id), r.end == .open, !r.asks, let a = r.automation else { return }
        // Somebody is there, so its tries count anew.
        r.starts = 1
        resume(r, of: a, in: c)
    }
    private func resume(_ r: AutomationRun, of a: Automation, in c: ChatModel) {
        r.end = .running; r.goesOn = nil
        answer(r, of: a, in: c, resumed: true) { c.goOn() }
    }
    private func answer(_ r: AutomationRun, of a: Automation, in c: ChatModel, resumed: Bool = false, _ begin: () -> Void) {
        let id = r.id, once = a.once
        c.run = .init(title: a.name, tools: a.tools, leaves: { [unowned self, unowned c] in leaves(c, r, a, $0) }, resumed: resumed)
        begin()
        r.chat = c.chat?.id
        live[id] = c
        router?.hold(c)
        save()
        ends[id] = Task { await c.wait(); await ended(r, c, once: once); ends[id] = nil }
        plan()
    }

    /// Of a notice, by its name. False when its entry is gone.
    func tapped(_ name: String) -> Bool {
        let p = name.split(separator: ":").compactMap { Int($0) }
        guard p.count == 2, let a = self[p[0]] else { return false }
        if let r = a.runs.first(where: { Int($0.key.timeIntervalSince1970) == p[1] && $0.end != .missed }), let id = r.chat, router?.open(ref: id.uuidString) == true { return true }
        catchUp(a)
        if late(a) || running(a) != nil, let c = start(a, .notice) { router?.open(c) } else { router?.path = [.timetable, .run(a.number)] }
        return true
    }
    /// **Reply** on the notice of a run: the words go on in the chat of the run, as if typed there. A run whose chat is gone gets one that
    /// holds its result. False when its entry is gone.
    func reply(_ name: String, _ words: String) -> Bool {
        let p = name.split(separator: ":").compactMap { Int($0) }
        guard p.count == 2, let a = self[p[0]], let r = a.runs.first(where: { Int($0.key.timeIntervalSince1970) == p[1] }), let c = goOn(r, a) else { return false }
        c.submit(words)
        return true
    }
    /// **Reply** in Your turn, for a run that asked something: its chat, ready to type. It waits until the person writes there. False when none asks.
    func reply(to a: Automation) -> Bool {
        guard let r = a.last, r.end == .open, r.asks, let c = goOn(r, a) else { return false }
        c.startsTyping = true
        return true
    }
    /// Opens the chat of a run, or a new one that holds its result.
    private func goOn(_ r: AutomationRun, _ a: Automation) -> ChatModel? {
        guard let router else { return nil }
        if let id = r.chat, router.open(ref: id.uuidString), let c = router.now { return c }
        let c = ChatModel(app)
        c.holds(a.name, asked: a.prompt, said: r.text)
        // What the person writes there settles the run.
        r.chat = c.chat?.id; save()
        router.open(c)
        return c
    }
    /// For Shortcuts, which waits for the end while iOS lets it.
    func exact(_ number: Int) async throws {
        guard let a = self[number] else { throw IntentFault.noRun }
        await app.refresh(quiet: true)
        if app.link == .down { throw IntentFault.away }
        guard let work = start(a, .shortcut)?.work else { return }
        // Shortcuts ends an action after about half a minute, and the run goes on without it.
        do { try await patiently(25, work) } catch is MCPFault {}
    }
    /// For a start by iOS, until all of it has ended.
    func serve() async {
        // The morning notice names the birthdays, and nothing has read the calendar yet when iOS starts the app without a screen.
        if app.ready, !app.shop.giftEventsRead { await app.shop.refreshGiftEvents() }
        async let folders: Void = app.folders.pass()
        await wake()
        for e in ends.values { await e.value }
        await folders
        // What came may have changed what is planned.
        plan()
        await planning?.value
    }
    func timeUp() { if !app.away.open() { live.values.forEach { $0.end(.time) }; app.folders.timeUp() } }

    // MARK: Ends

    /// The chat is on the screen, or the page of the run, which says the same.
    private func seen(_ c: ChatModel, _ a: Automation) -> Bool { app.away.open() && (router?.now === c || router?.path.last == .run(a.number)) }
    /// An approval waits. In the open app a notice says so, and otherwise the run ends here, because iOS would end it soon anyway.
    private func leaves(_ c: ChatModel, _ r: AutomationRun, _ a: Automation, _ approval: UUID) -> Bool {
        guard app.away.open() else { return true }
        if !seen(c, a), told != approval {
            told = approval
            Task { await phone.post(name(a, r.key), thread(a), a.name, Self.needsOK, false) }
        }
        return false
    }
    private static let needsOK = "It needs your OK. Open it to answer."
    /// It waits for an OK, and was not ended by iOS or by its own question.
    static func stoppedForOK(_ r: AutomationRun) -> Bool { r.end == .open && r.text == needsOK }

    private func ended(_ r: AutomationRun, _ c: ChatModel, once: Date?) async {
        live[r.id] = nil
        let timed = timing.removeValue(forKey: r.id)
        // The entry may have been deleted in the meantime.
        guard r.modelContext != nil, let a = r.automation else { return }
        // `own`: the words are the app's, and hold nothing of a chat.
        var title = a.name, text = "", own = false
        let steps = c.entries.flatMap(\.steps), unsure = steps.contains { $0.state == .unsure }, fault = c.entries.last.flatMap { $0.kind == .fault ? $0 : nil }
        // Who asked for it just now and got nothing yet hears it at once, and a later start would help nobody.
        let waited = r.slot == nil && r.starts == 1 && steps.isEmpty
        if c.stopped, let cut = c.cut {
            own = true
            if cut == .approval { r.end = .open; text = Self.needsOK } else { r.stopped(phone.now()); text = r.text }
        } else if !c.stopped, fault != nil, c.passes, !waited, r.starts < CutStep.starts {
            own = true
            r.end = .open; r.goesOn = phone.now() + Self.pause * Double(r.starts); text = AutomationRun.away
        } else {
            c.run = nil
            if c.draftSlot == nil, c.chat != nil { c.openDraft(keepCurrent: !c.draft.isEmpty || !c.photos.isEmpty || !c.files.isEmpty) }
            if c.stopped { r.end = .fault; text = "You stopped it." }
            else if let fault { r.end = unsure ? .unsure : .fault; text = fault.text; title = unsure ? CutStep.title(a.name) : steps.isEmpty ? title + " did not run" : CutStep.unfinished(a.name) }
            else if unsure, !c.asks { r.end = .unsure; title = CutStep.title(a.name); text = c.entries.last { $0.role == .assistant && $0.kind == .text }?.text ?? "" }
            else {
                r.end = c.asks ? .open : .ok; r.asks = c.asks; text = c.entries.last { $0.role == .assistant && $0.kind == .text }?.text ?? ""
                if r.asks { title = RunCheck.title(a.name) }
            }
        }
        if text.isEmpty { text = "The run ended without an answer." }
        r.text = NoticeText.plain(text, most: AutomationRun.most)
        if let timed { phone.times.end(timed, r.end == .ok || r.end == .unsure ? .done : r.end == .fault ? .failed : c.cut == .approval || r.asks ? .waiting : .cut, now: phone.now()) }
        // One that comes once is over when its own time came, and not when it was moved or only tried.
        if r.slot != nil, a.times == .once, a.once == once { a.on = false }
        save()
        // It read what is under the lock, and a notice can be read on a locked phone. The app's own words for a run that waits or was ended stay.
        let told = c.toldHealth, broke = told && r.end == .fault && !c.stopped
        if broke { title = a.name + " broke off" }
        let words = broke ? HealthWords.runBroke : told && !own ? HealthWords.runReady : NoticeText.plain(text)
        let notice = name(a, r.key)
        // Reply only on an end, and where there is a model to answer it.
        let reply = (r.end == .ok || r.end == .fault || r.end == .unsure || r.asks) && !app.model(.chat).isEmpty
        // One that waits for the server in the open app goes on there by itself.
        let quiet = r.goesOn != nil && !c.stopped && app.away.open()
        if seen(c, a) || quiet || c.stopped && c.cut == nil {
            if r.end == .unsure, router?.now === c { r.end = .ok; save() }
            phone.drop(notice, true)
        } else { await phone.post(notice, thread(a), title, words, reply) }
        plan()
    }

    // MARK: Time

    private func catchUp() { all.forEach(catchUp); save() }
    /// Of several times that have passed only the newest is still run. The others are one line.
    private func catchUp(_ a: Automation) {
        let now = phone.now()
        guard let first = a.due else {
            if a.on { a.due = a.next(after: now) }
            return
        }
        // The time zone may be another one now.
        guard first <= now else { a.due = a.next(after: now); return }
        var due = first, last: Date?, count = 0
        while let n = a.times.next(a.hour, a.minute, once: a.once, after: due), n <= now { phone.times.missed(.timetable, planned: due, now: now); last = due; due = n; count += 1 }
        guard let last else { return }
        a.due = due
        if let r = a.history.first, r.end == .missed { r.at = last; r.times += count } else {
            let r = AutomationRun(at: last, .missed)
            r.times = count
            context.insert(r); r.automation = a
            prune(a)
        }
    }
    private func prune(_ a: Automation) { a.history.dropFirst(AutomationRun.kept).filter { live[$0.id] == nil }.forEach(context.delete) }

    /// Tells iOS what comes next: the notices, the wish to be started, and a timer for the open app.
    func plan() {
        let now = phone.now(), runs = all
        var times: [RunPhone.Timed] = [], keep: Set<String> = []
        for a in runs {
            keep.formUnion(a.runs.filter { $0.end != .missed }.map { name(a, $0.key) })
            var at = a.due
            // Shortcuts starts it at the time, so its notice comes only when that did not happen.
            let wait: TimeInterval = a.exact ? 60 : 0
            if let d = at, d + wait <= now { keep.insert(name(a, d)); at = a.next(after: now) }
            for _ in 0..<Self.most {
                guard let d = at else { break }
                times.append(.init(id: name(a, d), thread: thread(a), title: a.name, at: d + wait))
                at = a.next(after: d)
            }
        }
        times = Array(times.sorted { $0.at < $1.at }.prefix(Self.most))
        let before = planning
        planning = Task { [phone, times, keep] in await before?.value; await phone.plan(times, keep) }
        let goOn = runs.compactMap { $0.last?.goesOn }
        phone.wake(([next?.due, app.folders.wakes] + goOn.map(Optional.some)).compactMap(\.self).min())
        timer?.cancel()
        guard let soon = (runs.compactMap(\.due) + goOn).filter({ $0 > now }).min() else { return }
        timer = Task { [weak self] in if (try? await Task.sleep(for: .seconds(soon.timeIntervalSince(now)))) != nil { await self?.wake() } }
    }
}
