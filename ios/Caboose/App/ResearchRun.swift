import Foundation
import SwiftData
import UIKit

/// How one piece of research stands. It is the text of its card, in the form of the Android app, so a backup can go either way.
nonisolated struct ResearchRun: Equatable {
    enum Status: String { case prep, clarify, plan, queued, working, writing, done, stopped, failed }
    var question: String, status = Status.prep, stage = ""
    /// `started` is moved at each start so that only the time at work lies between the two.
    var started: Date?, ended: Date?
    var found = 0, gaps = false, reason = ""
    /// What was asked back and what the person said to it.
    var questions: [String] = [], answers = ""
    var subs: [String] = [], sources: [String] = [], expected = ""
    /// The search service that bills the person, when there is one.
    var paidBy = ""
    /// Sources read so far, of how many. Android keeps no such numbers and skips them.
    var read = 0, total = 0

    init(question: String) { self.question = question }
    init?(_ text: String) {
        guard let j = JSON.parse(text), let q = j["question"]?.text else { return nil }
        func words(_ k: String) -> [String] { (j[k]?.items ?? []).compactMap(\.text) }
        func date(_ k: String) -> Date? { j[k]?.double.flatMap { $0 > 0 ? Date(timeIntervalSince1970: $0 / 1_000) : nil } }
        func number(_ k: String) -> Int { Int(j[k]?.double ?? 0) }
        question = q; status = Status(rawValue: j["status"]?.text ?? "") ?? .plan; stage = j["stage"]?.text ?? ""
        started = date("startedAt"); ended = date("endedAt"); found = number("found"); gaps = j["gaps"]?.flag ?? false; reason = j["reason"]?.text ?? ""
        questions = words("questions"); answers = j["answers"]?.text ?? ""; subs = words("subs"); sources = words("sources"); expected = j["expected"]?.text ?? ""; paidBy = j["paidBy"]?.text ?? ""
        read = number("read"); total = number("total")
    }
    var text: String {
        func list(_ l: [String]) -> JSON { .array(l.map { .string($0) }) }
        func time(_ d: Date?) -> JSON { .int(d.map(\.milliseconds) ?? 0) }
        return JSON.obj(
            ("question", .string(question)), ("status", .string(status.rawValue)), ("stage", .string(stage)), ("startedAt", time(started)), ("endedAt", time(ended)), ("found", .int(found)), ("gaps", .bool(gaps)), ("reason", .string(reason)),
            ("questions", list(questions)), ("answers", .string(answers)), ("subs", list(subs)), ("sources", list(sources)), ("expected", .string(expected)), ("paidBy", .string(paidBy)), ("read", .int(read)), ("total", .int(total))).encoded
    }

    /// Started by the person and not finished.
    var active: Bool { [.queued, .working, .writing].contains(status) }
    var open: Bool { active || [.prep, .clarify, .plan].contains(status) }
    /// The question as the plan and the searches see it.
    var asked: String { ResearchPlan.refined(question, answers) }
    var word: String {
        switch status {
        case .prep: stage.isEmpty ? "Planning" : "Waiting"
        case .clarify: "Needs you"
        case .plan: "Plan ready"
        case .queued: "Waiting"
        case .working: "Working"
        case .writing: "Writing"
        case .done: gaps ? "Done, gaps" : "Done"
        case .stopped: "Stopped"
        case .failed: "Failed"
        }
    }
    func time(_ now: Date = .now) -> String {
        let s = max(0, Int((ended ?? now).timeIntervalSince(started ?? ended ?? now)))
        return "\(s / 60):\(s % 60 < 10 ? "0" : "")\(s % 60)"
    }
    static func sources(_ n: Int) -> String { n == 1 ? "1 source" : "\(n) sources" }

    /// As it goes into a backup and comes out of one. What was done for it stays on this phone, so it cannot go on elsewhere.
    var halted: ResearchRun {
        guard active || status == .prep else { return self }
        var r = self
        r.status = .stopped; r.stage = ""; r.read = 0; r.total = 0
        return r
    }
    static let away = "Waiting for the server", next = "Waiting for the other research"
    var paused: String { "iOS paused this\(total > 0 ? " after \(read) of \(Self.sources(total))" : ""). It goes on while Caboose is open." }
}

extension Entry {
    var research: ResearchRun? {
        get { kind == .research ? ResearchRun(text) : nil }
        set { if let newValue { text = newValue.text } }
    }
    var notes: ResearchNotes? {
        get { notesData.flatMap { try? JSONDecoder().decode(ResearchNotes.self, from: $0) } }
        set { notesData = newValue.flatMap { try? JSONEncoder().encode($0) } }
    }
}

/// Plans and runs the research of all chats. One is at work at a time. A run that iOS or a lost server ended goes on from its notes the next
/// time Caboose is on the screen, see docs/architecture/research-and-subagents.md.
@Observable final class ResearchDesk {
    private let app: AppModel
    private var store: Store { app.store }
    @ObservationIgnored var budget = ResearchBudget()
    /// A chat that was deleted and can still be brought back.
    @ObservationIgnored var hidden: () -> Chat? = { nil }
    /// The open chats, which get the report too.
    @ObservationIgnored private let open = NSHashTable<ChatModel>.weakObjects()
    @ObservationIgnored private var plans: [UUID: Task<Void, Never>] = [:]
    private struct Job { let id: UUID, engine: Research, task: Task<Void, Never> }
    private var job: Job?
    static let busy = "This chat has research that is not finished. Finish or cancel it first."

    init(_ app: AppModel) { self.app = app }

    /// Research is being planned or done at this moment.
    var works: Bool { job != nil || !plans.isEmpty }
    func wait() async { while let t = job?.task ?? plans.values.first { await t.value } }
    func opened(_ c: ChatModel) { if !c.temporary { open.add(c) } }

    private var all: [Entry] {
        let kind = Entry.Kind.research.rawValue
        return ((try? store.context.fetch(FetchDescriptor<Entry>(predicate: #Predicate { $0.kindName == kind }, sortBy: [SortDescriptor(\.created)]))) ?? []).filter { $0.chat != nil && $0.chat != hidden() }
    }
    /// A chat has one at a time.
    func taken(_ chat: Chat?) -> Bool { chat?.entries.contains { $0.research?.open == true } == true }
    private func there(_ e: Entry) -> Bool { e.modelContext != nil && !e.isDeleted }
    private func set(_ e: Entry, _ change: (inout ResearchRun) -> Void) {
        guard there(e), var r = e.research else { return }
        change(&r); e.research = r
        try? store.context.save()
    }
    /// Auto mode, or Always for this tool: the plan starts by itself.
    var itself: Bool { app.settings.autoMode || Tools.named(Research.name).map(app.settings.level) == .auto }
    /// The service that bills the person for a search.
    var paid: String { app.settings.search.billed ? app.settings.search.label : "" }

    // MARK: The plan

    /// A card for `question`, which is planned and not searched yet.
    func card(_ question: String) -> Entry { Entry(order: 0, role: .system, kind: .research, text: ResearchRun(question: question).text) }
    func plan(_ e: Entry) {
        set(e) { $0.status = .prep; $0.stage = ""; $0.started = nil; $0.ended = nil; $0.reason = "" }
        guard there(e), plans[e.id] == nil else { return }
        let id = e.id
        plans[id] = Task {
            let stay = Stay(app.away, nil, now: { .init(line: "", share: 0) }, over: { self.plans[id]?.cancel() })
            await draft(e)
            plans[id] = nil
            stay.end(done: !Task.isCancelled)
            if !Task.isCancelled, !app.away.open(), let r = e.research, [.clarify, .plan].contains(r.status), let chat = e.chat { _ = await app.away.tell(.asks, chat.id) }
        }
    }
    private func draft(_ e: Entry) async {
        guard let run = e.research else { return }
        let model = app.list?.helper ?? app.model(.chat), q = run.asked, server = app.server
        func ask(_ system: String, _ text: String) async -> String { await server.ask(model, system, text, session: "research-prep", seconds: 60) ?? "" }
        // Nobody has to answer anything for a plan that starts by itself.
        if run.answers.isEmpty, run.questions.isEmpty, !itself {
            let said = await app.decide([ResearchPlan.vague], .obj(("question", .string(String(q.prefix(500))))), seconds: 5), back = await ResearchPlan.asks(said) { await ask(ResearchPlan.clarify, ResearchPlan.dated(q)) }
            if Task.isCancelled { return }
            if !back.isEmpty { return set(e) { $0.questions = back; $0.status = .clarify } }
        }
        let raw = await ask(ResearchPlan.draft, ResearchPlan.dated(q))
        if Task.isCancelled { return }
        if raw.isEmpty, await away() { return set(e) { $0.stage = ResearchRun.away } }
        if Task.isCancelled { return }
        let p = ResearchPlan.read(raw, q.components(separatedBy: "\n")[0])
        set(e) { $0.subs = p.queries; $0.sources = p.sources; $0.expected = p.expected; $0.status = .plan; $0.stage = ""; $0.paidBy = paid }
        if itself { start(e) }
    }
    private func away() async -> Bool { await app.refresh(quiet: true); return app.link == .down }
    /// What the person said to the questions. Nothing: the plan is made from the question alone.
    func answer(_ e: Entry, _ words: String) { set(e) { $0.answers = ResearchPlan.line(words) }; plan(e) }
    func edit(_ e: Entry, _ subs: [String]) { let s = ResearchPlan.edited(subs); if !s.isEmpty { set(e) { $0.subs = s } } }

    // MARK: The run

    /// The approval. From here on it searches.
    func start(_ e: Entry) {
        e.notes = nil; e.cost = nil
        set(e) { $0.status = .queued; $0.stage = ResearchRun.next; $0.started = nil; $0.ended = nil; $0.found = 0; $0.gaps = false; $0.reason = ""; $0.read = 0; $0.total = 0; $0.paidBy = paid }
        if job == nil { work(e, asked: true) }
    }
    func again(_ e: Entry) { if e.research?.subs.isEmpty == false { start(e) } else { plan(e) } }
    /// Before it has started nothing is lost, so the card goes. Later it stays and says so.
    func cancel(_ e: Entry) {
        plans[e.id]?.cancel(); plans[e.id] = nil
        guard e.research?.active == true else {
            let id = e.id
            for c in open.allObjects { c.lost([id]) }
            store.delete([e]); try? store.context.save()
            return
        }
        e.notes = nil
        set(e) { r in r.status = .stopped; r.stage = ""; r.ended = .now; if let j = self.job, j.id == e.id { r.started = .now - j.engine.seconds } else { r.started = r.ended } }
        if job?.id == e.id { job?.task.cancel() } else { next() }
    }
    /// For entries that are about to be deleted.
    func drop(_ old: [Entry]) { for e in old { plans[e.id]?.cancel(); plans[e.id] = nil; if job?.id == e.id { job?.task.cancel() } } }
    /// Goes on with what was started, and plans what was not planned yet. It needs nobody, because the person has said yes to it.
    func wake() {
        guard app.ready, app.away.open(), UIApplication.shared.isProtectedDataAvailable else { return }
        for e in all {
            guard let r = e.research, job?.id != e.id, plans[e.id] == nil else { continue }
            if r.status == .prep { plan(e) } else if r.status == .working || r.status == .writing { set(e) { $0.status = .queued; $0.stage = $0.paused } }
        }
        next()
    }
    private func next() {
        guard job == nil, app.link != .down, app.away.open(), let e = all.first(where: { $0.research?.status == .queued }) else { return }
        work(e, asked: false)
    }
    /// `asked`: the person has just started it, so iOS is asked for more time than the half minute.
    private func work(_ e: Entry, asked: Bool) {
        guard let run = e.research else { return }
        let notes = e.notes ?? ResearchNotes(run.subs), chat = app.model(.chat), helper = app.list?.helper ?? chat, server = app.server, session = e.id.uuidString.lowercased(), searching = app.searching(), budget = budget, most = app.budget(of: chat).maxOut
        let engine = Research(run.asked, notes, .init(
            ask: { writes, system, text, heard in
                try await server.once(writes ? chat : helper, system, text, session: "\(session).research", maxOut: writes ? most : 1_024, intent: writes ? "interactive" : "background", heard: heard)
            },
            find: { try await searching.found($0) }, page: app.page, language: app.settings.spoken, told: { searching.note }, away: { [unowned self] in await self.away() }), budget: budget) { [weak self] n in self?.keep(e, n) }
        show(e, notes, engine)
        let task = Task {
            var pausing = false
            let stay = Stay(app.away, asked ? .research : nil, now: {
                let n = engine.notes, u = n.units(budget), part = n.gathered && n.report == nil ? Double(engine.written) / Double(engine.written + 2_000) : 0
                return .init(line: n.stage, share: (Double(u.done) + part) / Double(u.all))
            }, over: { pausing = true; self.job?.task.cancel() })
            let meter = CostMeter()
            var done = false
            do {
                try await CostMeter.$current.withValue(meter) {
                    try? await app.startModel(chat) { _ in }
                    try await engine.run()
                }
                spent(e, meter)
                done = try await finish(e, engine)
            } catch {
                // Who cancelled it has written down how it stands, except iOS.
                if error is Research.Away { set(e) { $0.status = .queued; $0.stage = ResearchRun.away } } else if pausing {
                    set(e) { $0.status = .queued; $0.stage = $0.paused }
                    if there(e), let c = e.chat { _ = await app.away.tell(.paused, c.id) }
                }
            }
            job = nil
            stay.end(done: done)
            next()
        }
        job = Job(id: e.id, engine: engine, task: task)
    }
    private func spent(_ e: Entry, _ m: CostMeter) { if there(e), let t = m.total { e.cost = (e.cost ?? 0) + t } }
    private func keep(_ e: Entry, _ n: ResearchNotes) {
        guard there(e), e.research?.active == true, let engine = job?.id == e.id ? job?.engine : nil else { return }
        e.notes = n
        show(e, n, engine)
    }
    private func show(_ e: Entry, _ n: ResearchNotes, _ engine: Research) {
        set(e) { $0.status = n.gathered ? .writing : .working; $0.stage = n.stage; $0.read = n.read; $0.total = n.sources?.count ?? 0; $0.started = .now - engine.seconds; $0.ended = nil }
    }

    /// Puts the report into the chat as an ordinary answer. It waits for one that is being written, because the order of a chat never changes.
    private func finish(_ e: Entry, _ engine: Research) async throws -> Bool {
        let n = engine.notes, seconds = engine.seconds
        while let c = open.allObjects.first(where: { $0.busy && $0.chat != nil && $0.chat == e.chat }) { await c.wait(); await Task.yield() }
        try Task.checkCancellation()
        guard there(e), let chat = e.chat, let report = n.report else { return false }
        let found = Citations.numbered((n.sources ?? []).filter { $0.note != nil }.map { ($0.page.url, $0.page.title, "") }).count
        e.notes = nil
        set(e) { r in
            r.ended = .now; r.started = .now - seconds; r.stage = ""; r.found = found; r.read = 0; r.total = 0
            r.status = found == 0 ? .failed : .done; r.gaps = found > 0 && !n.remarks.isEmpty
            if found == 0 { r.reason = n.refused ?? Research.nothing }
        }
        guard found > 0 else { if !app.away.open() { _ = await app.away.tell(.noReport, chat.id) }; return false }
        let d = Document(name: DocCall.title(of: report) ?? "Report", about: DocCall.about(of: Citations.bare(report)), kind: .markdown), said = Entry(order: 0, role: .assistant, text: Citations.lead(report))
        store.context.insert(d)
        d.chat = chat
        d.add(String(report.prefix(DocWrite.most)), whole: true)
        said.cost = e.cost; e.cost = nil
        for new in [said, Entry(order: 0, role: .system, kind: .document, text: DocCard(doc: d.id, name: d.name, about: d.about).kept)] {
            new.order = (chat.ordered.last?.order ?? -1) + 1
            store.context.insert(new)
            new.chat = chat
            for c in open.allObjects where c.chat == chat { c.got(new) }
        }
        chat.changed = .now
        try? store.context.save()
        if !app.away.open() { _ = await app.away.tell(.report(found, max(1, Int(seconds / 60))), chat.id) }
        return true
    }
}
