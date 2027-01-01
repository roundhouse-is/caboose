import Foundation
import os
import SwiftData
import UIKit

/// How one piece of research stands. It is the text of its card, in the form of the Android app, so a backup can go either way.
nonisolated struct ResearchRun: Equatable, Sendable {
    enum Status: String, Sendable { case prep, clarify, plan, queued, working, writing, done, stopped, failed }
    static let stale: TimeInterval = 45 * 60, prepStale: TimeInterval = 2 * 60
    static let maxStarts = 3
    static let gaveUp = "Caboose was stopped \(maxStarts) times without getting on."

    var question: String
    var status = Status.prep
    var stage = ""
    /// `started` is moved at each start so that only the time at work lies between the two.
    var started: Date?
    var ended: Date?
    var found = 0
    var gaps = false
    var reason = ""
    /// What was asked back and what the person said to it.
    var questions: [String] = []
    var answers = ""
    var subs: [String] = []
    var sources: [String] = []
    var expected = ""
    /// The search service that bills the person, when there is one.
    var paidBy = ""
    /// Sources read so far, of how many.
    var read = 0
    var total = 0
    var depth: String = ResearchDepth.normal.key
    var depthChosen = false
    var lines: [ResearchLineState] = []
    var perspectives: [String] = []
    var forYou = ""
    var planFallback = false
    var checkedClaims = 0
    var disagreements = 0
    var light = false
    var lightReasons: [String] = []
    var deepModel = false
    var docId = ""
    var priceNote = ""
    /// Addresses taken from the full question and answers before any cut.
    var given: [String] = []
    /// The addresses of the pages it opened, see `FoundLinks`.
    var opened: [String] = []
    /// How often in a row the server refused the key that it had taken before.
    var refusals = 0

    init(question: String) { self.question = question }

    init?(_ text: String) {
        guard let j = JSON.parse(text), let q = j["question"]?.text else { return nil }
        func words(_ k: String) -> [String] { (j[k]?.items ?? []).compactMap(\.text) }
        func date(_ k: String) -> Date? { j[k]?.double.flatMap { $0 > 0 ? Date(timeIntervalSince1970: $0 / 1_000) : nil } }
        func number(_ k: String) -> Int { Int(j[k]?.double ?? 0) }
        question = q
        status = Status(rawValue: j["status"]?.text ?? "") ?? .plan
        stage = j["stage"]?.text ?? ""
        started = date("startedAt")
        ended = date("endedAt")
        found = number("found")
        gaps = j["gaps"]?.flag ?? false
        reason = j["reason"]?.text ?? ""
        questions = words("questions")
        answers = j["answers"]?.text ?? ""
        subs = words("subs")
        sources = words("sources")
        expected = j["expected"]?.text ?? ""
        paidBy = j["paidBy"]?.text ?? ""
        read = number("read")
        total = number("total")
        depth = j["depth"]?.text ?? ResearchDepth.normal.key
        depthChosen = j["depthChosen"]?.flag ?? false
        if let arr = j["lines"]?.encoded, let decoded = try? JSONDecoder().decode([ResearchLineState].self, from: Data(arr.utf8)) {
            lines = decoded
        }
        perspectives = words("perspectives")
        forYou = j["forYou"]?.text ?? ""
        planFallback = j["planFallback"]?.flag ?? false
        checkedClaims = number("checkedClaims")
        disagreements = number("disagreements")
        light = j["light"]?.flag ?? false
        lightReasons = words("lightReasons")
        deepModel = j["deepModel"]?.flag ?? false
        docId = j["docId"]?.text ?? ""
        priceNote = j["priceNote"]?.text ?? ""
        given = words("given")
        opened = words("opened")
        refusals = number("refusals")
    }

    var text: String {
        func list(_ l: [String]) -> JSON { .array(l.map { .string($0) }) }
        func time(_ d: Date?) -> JSON { .int(d.map(\.milliseconds) ?? 0) }
        let linesJson: JSON = (try? JSONEncoder().encode(lines)).flatMap { JSON.parse(String(decoding: $0, as: UTF8.self)) } ?? .array([])
        return JSON.obj(
            ("question", .string(question)), ("status", .string(status.rawValue)), ("stage", .string(stage)),
            ("startedAt", time(started)), ("endedAt", time(ended)), ("found", .int(found)),
            ("gaps", .bool(gaps)), ("reason", .string(reason)),
            ("questions", list(questions)), ("answers", .string(answers)), ("subs", list(subs)),
            ("sources", list(sources)), ("expected", .string(expected)), ("paidBy", .string(paidBy)),
            ("read", .int(read)), ("total", .int(total)),
            ("depth", .string(depth)), ("depthChosen", .bool(depthChosen)), ("lines", linesJson),
            ("perspectives", list(perspectives)), ("forYou", .string(forYou)), ("planFallback", .bool(planFallback)),
            ("checkedClaims", .int(checkedClaims)), ("disagreements", .int(disagreements)),
            ("light", .bool(light)), ("lightReasons", list(lightReasons)), ("deepModel", .bool(deepModel)),
            ("docId", .string(docId)), ("priceNote", .string(priceNote)), ("given", list(given)), ("opened", list(opened)), ("refusals", .int(refusals))
        ).encoded
    }

    /// The key was still refused at the next try, so the person has to act. The first time it may only be changing. `stage` says it.
    var keyRefused: Bool { status == .queued && refusals > 1 }
    /// Started by the person and not finished.
    var active: Bool { [.queued, .working, .writing].contains(status) }
    var open: Bool { active || [.prep, .clarify, .plan].contains(status) }
    var parsedDepth: ResearchDepth { ResearchDepth.of(depth) }
    /// The question as the plan and the searches see it.
    var asked: String { ResearchPlan.refined(question, answers) }

    var word: String {
        switch status {
        case .prep: stage.isEmpty ? "Planning" : "Waiting"
        case .clarify: "Needs you"
        case .plan: "Plan ready"
        case .queued: keyRefused ? "Needs you" : "Waiting"
        case .working: "Working"
        case .writing: "Writing"
        case .done: (gaps || light) ? "Done, gaps" : "Done"
        case .stopped: "Stopped"
        case .failed: "Failed"
        }
    }

    func time(_ now: Date = .now) -> String {
        let s = max(0, Int((ended ?? now).timeIntervalSince(started ?? ended ?? now)))
        return "\(s / 60):\(s % 60 < 10 ? "0" : "")\(s % 60)"
    }

    static func sources(_ n: Int) -> String { n == 1 ? "1 source" : "\(n) sources" }

    static func estimate(_ depth: ResearchDepth, historyMinutes: [Int] = [], price: Price? = nil) -> (shown: String, priceNote: String) {
        let mins = ResearchDepth.medianMinutes(historyMinutes, fallback: depth.shownMinutes)
        let shown = "About \(mins) min, up to \(depth.maxPages) pages."
        let priceNote: String
        if let price, price.input > 0 {
            let est = Double(depth.maxTokens) * price.input / 1_000_000.0
            priceNote = String(format: "About $%.2f on this model.", max(0.01, est))
        } else {
            priceNote = ""
        }
        return (shown, priceNote)
    }

    /// As it goes into a backup and comes out of one.
    var halted: ResearchRun {
        guard active || status == .prep else { return self }
        var r = self
        r.status = .stopped; r.stage = ""; r.read = 0; r.total = 0; r.refusals = 0
        return r
    }

    static let away = "Waiting for the server", next = "Waiting for the other research"
    /// Not running now, but it starts by itself when it can. A question that was at work waits like the others.
    mutating func wait(_ why: String) {
        status = .queued; stage = why
        for i in lines.indices where lines[i].status == ResearchLineState.working { lines[i].status = ResearchLineState.waiting; lines[i].detail = "Waiting" }
    }
    /// The server refused the key that it had taken before.
    mutating func refuse(_ words: String) { refusals += 1; wait(refusals > 1 ? words : ResearchRun.away) }
    var paused: String { "iOS paused this\(total > 0 ? " after \(read) of \(total) questions" : ""). It goes on while Caboose is open." }
}

extension Entry {
    var research: ResearchRun? {
        get { kind == .research ? ResearchRun(text) : nil }
        set { if let newValue { text = newValue.text } }
    }
    var notes: ResearchKept? {
        get { notesData.flatMap { try? JSONDecoder().decode(ResearchKept.self, from: $0) } }
        set { notesData = newValue.flatMap { try? JSONEncoder().encode($0) } }
    }
}

/// Plans and runs the research of all chats. One is at work at a time.
@Observable final class ResearchDesk {
    let app: AppModel
    private var store: Store { app.store }
    @ObservationIgnored var budget = ResearchBudget()
    /// A chat that was deleted and can still be brought back.
    @ObservationIgnored var hidden: () -> Chat? = { nil }
    /// The open chats, which get the report too.
    @ObservationIgnored private let open = NSHashTable<ChatModel>.weakObjects()
    @ObservationIgnored private var plans: [UUID: Task<Void, Never>] = [:]
    private struct Job { let id: UUID, started: Date, task: Task<Void, Never> }
    private var job: Job?
    /// Those whose key was refused, until their next try. Without it each would ask again at once, for as long as the server refuses.
    @ObservationIgnored private var rests: [UUID: Task<Void, Never>] = [:]
    /// A minute further apart each time, as on Android.
    @ObservationIgnored var restFor: (Int) -> Duration = { .seconds(60 * $0) }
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
        let resolved = app.researchModel()
        let model = resolved.model.isEmpty ? (app.list?.helper ?? app.model(.chat)) : resolved.model
        let q = run.asked, server = app.client(resolved.server)
        func ask(_ system: String, _ text: String) async -> String { await server.ask(model, system, text, session: "research-prep", seconds: 60) ?? "" }
        let addresses = ResearchPrep.addresses(run.question, run.answers)
        set(e) { $0.given = addresses }
        await ResearchGiven.shared.forgetFailures()
        let given = await ResearchPrep.readGiven(run.question, run.answers, fetch: app.page, given: addresses)
        if Task.isCancelled { return }
        let canPlan = !ResearchPrep.withoutAddresses(q).trimmingCharacters(in: .whitespacesAndNewlines).isEmpty || !ResearchPrep.shareablePages(given.pages).isEmpty
        if !canPlan {
            if Task.isCancelled { return }
            let d = DeepPlanDraft(lines: [], expected: ResearchPlan.usual, usedFallback: true)
            let est = ResearchRun.estimate(run.depthChosen ? run.parsedDepth : ResearchDepth.defaultFor(0), price: nil)
            set(e) { r in
                r.subs = []; r.sources = []; r.lines = []; r.perspectives = []
                r.planFallback = true; r.expected = est.shown; r.priceNote = est.priceNote
                r.deepModel = resolved.searches; r.status = .plan; r.stage = ""; r.paidBy = paid
            }
            if itself { start(e) }
            return
        }
        if run.answers.isEmpty, run.questions.isEmpty, !itself {
            let said = await app.decide([ResearchPlan.vague], .obj(("question", .string(String(q.prefix(500))))), seconds: 5)
            let back = await ResearchPlan.asks(said) { await ask(ResearchPlan.clarify, ResearchPlan.dated(q)) }
            if Task.isCancelled { return }
            if !back.isEmpty { return set(e) { $0.questions = back; $0.status = .clarify } }
        }
        let raw = await ResearchPrep.planRaw(server, q, model, "", "research-prep", Date(), pages: given.pages, failed: given.failed)
        if Task.isCancelled { return }
        if raw.isEmpty, await away(resolved.server, key: app.states[resolved.server.url].key) { return set(e) { $0.stage = ResearchRun.away } }
        if Task.isCancelled { return }
        let d = ResearchPrep.parseDeepDraft(raw, q, pageTitle: ResearchPrep.publicPageTitle(given.pages))
        let chosenDepth = run.depthChosen ? run.parsedDepth : ResearchDepth.defaultFor(d.lines.count)
        let hist = app.settings.researchMinutes[ResearchDepth.historyKey(chosenDepth, server: resolved.server, model: model), default: []]
        let listedPrice = app.states[resolved.server.url].list?.models.first { $0.id == model }?.price
        let est = ResearchRun.estimate(chosenDepth, historyMinutes: hist, price: listedPrice)
        set(e) { r in
            r.subs = d.lines.map(\.question)
            r.sources = d.sources
            r.lines = d.lines.enumerated().map { idx, l in ResearchLineState(id: "L\(idx + 1)", question: l.question, avenues: l.avenues) }
            r.perspectives = d.perspectives
            r.planFallback = d.usedFallback
            r.depth = chosenDepth.key
            r.expected = est.shown
            r.priceNote = est.priceNote
            r.deepModel = resolved.searches
            r.status = .plan
            r.stage = ""
            r.paidBy = paid
        }
        if itself { start(e) }
    }

    func setDepth(_ e: Entry, _ depth: ResearchDepth) {
        let resolved = app.researchModel()
        let model = resolved.model.isEmpty ? app.model(.chat) : resolved.model
        let hist = app.settings.researchMinutes[ResearchDepth.historyKey(depth, server: resolved.server, model: model), default: []]
        let listedPrice = app.states[resolved.server.url].list?.models.first { $0.id == model }?.price
        let est = ResearchRun.estimate(depth, historyMinutes: hist, price: listedPrice)
        set(e) { r in
            r.depth = depth.key
            r.depthChosen = true
            r.expected = est.shown
            r.priceNote = est.priceNote
        }
    }

    func stopLine(_ key: String) {
        Task { await ResearchLines.shared.stop(key) }
    }

    func runDeeper(_ run: ResearchRun, in chat: Chat) {
        let nextDepth: ResearchDepth = run.parsedDepth == .quick ? .normal : .deep
        let e = card(run.question)
        var r = e.research ?? ResearchRun(question: run.question)
        r.answers = run.answers
        r.given = run.given
        r.depth = nextDepth.key
        r.depthChosen = true
        e.text = r.text
        e.order = (chat.ordered.last?.order ?? -1) + 1
        store.context.insert(e)
        e.chat = chat
        for c in open.allObjects where c.chat == chat { c.got(e) }
        chat.changed = .now
        try? store.context.save()
        plan(e)
    }

    /// The research goes to the server of its own job, which can be another one than that of the chats.
    private var server: ModelServer { app.researchModel().server }
    /// The server that is asked now answers. With a key that it refuses too: a research that waits for the key has to look and say so.
    var up: Bool { [.ok, .refused].contains(app.link(of: server)) }
    /// `asked` does not answer, or it is not the one to ask any more, because it has another address or key by now.
    private func away(_ asked: ModelServer, key: String) async -> Bool {
        if changed(asked, key: key) { return true }
        await app.refresh(asked, quiet: true)
        return app.link(of: asked) == .down
    }
    private func changed(_ asked: ModelServer, key: String) -> Bool { let now = server; return now.url != asked.url || app.states[now.url].key != key }
    /// The key of `asked` was refused. The research tries again after a while, or as soon as the server answers anew.
    private func refuse(_ e: Entry, _ asked: ModelServer) async {
        set(e) { $0.refuse(app.keyTrouble(asked)) }
        guard there(e), let r = e.research, r.status == .queued else { return }
        let id = e.id
        rests[id]?.cancel()
        rests[id] = Task { [weak self, restFor] in
            guard (try? await Task.sleep(for: restFor(r.refusals))) != nil, let self else { return }
            rests[id] = nil; next()
        }
        if !app.away.open(), let c = e.chat { _ = await app.away.tell(r.keyRefused ? .keyRefused(r.stage) : .paused, c.id) }
    }
    private func rested(_ id: UUID) { rests[id]?.cancel(); rests[id] = nil }
    /// What the person said to the questions. Nothing: the plan is made from the question alone.
    func answer(_ e: Entry, _ words: String) { set(e) { $0.answers = ResearchPlan.line(words) }; plan(e) }
    func edit(_ e: Entry, _ subs: [String]) {
        let cleaned = ResearchPlan.edited(subs)
        guard !cleaned.isEmpty else { return }
        set(e) { r in
            r.subs = cleaned
            r.lines = cleaned.enumerated().map { idx, q in
                let old = r.lines.first { $0.question == q }
                return ResearchLineState(id: "L\(idx + 1)", question: q, avenues: old?.avenues ?? ResearchPrep.defaultAvenues(q))
            }
        }
    }

    // MARK: The run

    /// The approval. From here on it searches.
    func start(_ e: Entry) {
        let old = e.research?.status
        let rerun = old == .failed || old == .stopped || old == .done
        rested(e.id)
        e.notes = nil; e.cost = nil
        set(e) { $0.status = .queued; $0.stage = ResearchRun.next; $0.started = nil; $0.ended = nil; $0.found = 0; $0.gaps = false; $0.reason = ""; $0.read = 0; $0.total = 0; $0.refusals = 0; $0.paidBy = paid }
        if job == nil { work(e, asked: true, fresh: rerun) }
    }
    func again(_ e: Entry) { if e.research?.subs.isEmpty == false { start(e) } else { plan(e) } }

    /// Before it has started nothing is lost, so the card goes. Later it stays and says so.
    func cancel(_ e: Entry) {
        plans[e.id]?.cancel(); plans[e.id] = nil; rested(e.id)
        guard e.research?.active == true else {
            let id = e.id
            for c in open.allObjects { c.lost([id]) }
            store.delete([e]); try? store.context.save()
            return
        }
        e.notes = nil
        let jStarted = job?.id == e.id ? job?.started : nil
        set(e) { r in r.status = .stopped; r.stage = ""; r.ended = .now; r.started = jStarted ?? r.ended }
        if job?.id == e.id { job?.task.cancel() } else { next() }
    }

    func drop(_ old: [Entry]) { for e in old { plans[e.id]?.cancel(); plans[e.id] = nil; rested(e.id); if job?.id == e.id { job?.task.cancel() } } }

    func wake() {
        guard app.ready, app.away.open(), UIApplication.shared.isProtectedDataAvailable else { return }
        for e in all {
            guard let r = e.research, job?.id != e.id, plans[e.id] == nil else { continue }
            if r.status == .prep { if app.link(of: server) != .refused { plan(e) } } else if r.status == .working || r.status == .writing { set(e) { $0.wait($0.paused) } }
        }
        rests.values.forEach { $0.cancel() }; rests = [:]
        next()
    }

    private func next() {
        guard job == nil, app.link(of: server) != .down, app.away.open(), let e = all.first(where: { $0.research?.status == .queued && rests[$0.id] == nil }) else { return }
        work(e, asked: false)
    }

    private func work(_ e: Entry, asked: Bool, fresh: Bool = false) {
        guard let run = e.research else { return }
        let depth = run.parsedDepth
        let resolved = app.researchModel()
        let model = resolved.model.isEmpty ? app.model(.chat) : resolved.model
        let server = app.client(resolved.server), key = app.states[resolved.server.url].key
        let searching = app.searching()
        let searchNote = searching.note
        let entryId = e.id
        let kept = e.notes
        // Only the time at work lies between the start and the end.
        let runStarted = Date().addingTimeInterval(-(kept?.spent ?? 0))
        let plannedLines: [ResearchPlanLine] = if !run.lines.isEmpty {
            run.lines.map { ResearchPlanLine(question: $0.question, avenues: $0.avenues) }
        } else {
            run.subs.map { ResearchPlanLine(question: $0, avenues: ResearchPrep.defaultAvenues($0)) }
        }
        let was = run.refusals
        func begin() { set(e) { r in r.status = .working; r.stage = "Searching"; r.started = runStarted; r.ended = nil } }
        let countedStart: Bool
        if was == 0 {
            guard countStart(e) else {
                giveUp(e, started: runStarted)
                next()
                return
            }
            countedStart = true
            begin()
        } else {
            countedStart = false
        }

        let task = Task {
            var counted = countedStart
            if fresh { await ResearchGiven.shared.forgetFailures() }
            let pausing = OSAllocatedUnfairLock(initialState: false)
            let stay = Stay(app.away, asked ? .research : nil, now: {
                guard let r = e.research, !r.lines.isEmpty else { return .init(line: e.research?.stage ?? "Researching", share: 0) }
                let done = r.lines.filter(\.ended).count
                return .init(line: r.stage, share: Double(done) / Double(max(1, r.lines.count)))
            }, over: {
                pausing.withLock { $0 = true }
                self.job?.task.cancel()
            })
            // After a refusal one word is asked first, and nothing is read while the key is still refused.
            if was > 0 {
                if await first(within: .seconds(8), { await server.probe(model) }) == .refused, !Task.isCancelled, !changed(resolved.server, key: key) {
                    await refuse(e, resolved.server)
                    job = nil; stay.end(done: false); next()
                    return
                }
                if !Task.isCancelled, there(e), e.research?.status == .queued {
                    guard countStart(e) else {
                        giveUp(e, started: runStarted)
                        job = nil; stay.end(done: false); next()
                        return
                    }
                    counted = true
                    begin()
                }
            }
            let meter = CostMeter()
            var done = false
            do {
                let report = try await CostMeter.$current.withValue(meter) {
                    try? await app.startModel(model) { _ in }
                    return await DeepResearch.execute(
                        server: server,
                        question: run.asked,
                        model: model,
                        language: app.settings.spoken,
                        depth: depth,
                        deepModel: resolved.searches,
                        plannedLines: plannedLines.isEmpty ? nil : plannedLines,
                        planFallbackInit: run.planFallback,
                        decideModel: app.states[resolved.server.url].list?.decider,
                        search: { q in try await searching.found(q) },
                        fetch: app.page,
                        told: { searchNote.map { [$0] } ?? [] },
                        away: { [weak self] in await self?.away(resolved.server, key: key) ?? false },
                        progress: { [weak self] dp in
                            Task { @MainActor [weak self] in
                                guard let self, self.job?.id == entryId,
                                      let target = self.all.first(where: { $0.id == entryId }),
                                      target.research?.active == true else { return }
                                self.set(target) { r in
                                    r.status = dp.stage.hasPrefix("Writing") ? .writing : .working
                                    r.stage = dp.stage
                                    r.lines = dp.lines
                                    r.checkedClaims = dp.checkedClaims
                                    r.disagreements = dp.disagreements
                                    r.read = dp.lines.filter(\.ended).count
                                    r.total = max(r.total, dp.lines.count)
                                    r.found = max(r.found, dp.lines.reduce(0) { $0 + $1.sources })
                                }
                            }
                        },
                        givenAddresses: run.given,
                        kept: kept,
                        keep: { [weak self] k in await self?.keep(k, entryId) }
                    )
                }
                spent(e, meter)
                if report.keyRefused, !Task.isCancelled, !changed(resolved.server, key: key) {
                    if counted { uncount(entryId) }
                    await refuse(e, resolved.server)
                } else if report.serverAway && !Task.isCancelled {
                    if counted { uncount(entryId) }
                    // A server that is off says nothing of the key, so it counts from the first refusal again.
                    set(e) { $0.refusals = min($0.refusals, 1) }
                    set(e) { $0.wait(ResearchRun.away) }
                    // Nothing goes on while Caboose is closed, so the person has to know.
                    if !app.away.open(), there(e), let c = e.chat { _ = await app.away.tell(.paused, c.id) }
                } else if Task.isCancelled {
                    if pausing.withLock({ $0 }) {
                        if counted { uncount(entryId) }
                        set(e) { $0.wait($0.paused) }
                        if there(e), let c = e.chat { _ = await app.away.tell(.paused, c.id) }
                    }
                } else {
                    done = try await finish(e, report: report, depth: depth, server: resolved.server, model: model, started: runStarted)
                }
            } catch {
                if pausing.withLock({ $0 }) {
                    if counted { uncount(entryId) }
                    set(e) { $0.wait($0.paused) }
                    if there(e), let c = e.chat { _ = await app.away.tell(.paused, c.id) }
                } else if !Task.isCancelled {
                    set(e) { $0.wait($0.paused) }
                }
            }
            job = nil
            stay.end(done: done)
            next()
        }
        job = Job(id: e.id, started: runStarted, task: task)
    }

    /// Counts a start that has not yet saved progress. False once `ResearchRun.maxStarts` such starts ran.
    private func countStart(_ e: Entry) -> Bool {
        guard there(e) else { return false }
        var k = e.notes ?? ResearchKept()
        if (k.starts ?? 0) >= ResearchRun.maxStarts { return false }
        k.starts = (k.starts ?? 0) + 1
        e.notes = k
        try? store.context.save()
        return true
    }
    /// A start ended by the server or iOS does not count toward the crash-loop limit.
    private func uncount(_ id: UUID) {
        guard let e = all.first(where: { $0.id == id }), var k = e.notes, let n = k.starts, n > 0 else { return }
        k.starts = n - 1
        e.notes = k
        try? store.context.save()
    }
    private func giveUp(_ e: Entry, started: Date) {
        guard there(e) else { return }
        e.notes = nil
        set(e) { r in r.status = .failed; r.stage = ""; r.ended = .now; r.started = started; r.reason = ResearchRun.gaveUp }
    }
    /// Not after the person has ended it, and never an older state over a newer one.
    private func keep(_ k: ResearchKept, _ id: UUID) {
        guard job?.id == id, let e = all.first(where: { $0.id == id }), e.research?.active == true, k.rev > e.notes?.rev ?? 0 else { return }
        e.notes = k
        try? store.context.save()
    }
    private func spent(_ e: Entry, _ m: CostMeter) { if there(e), let t = m.total { e.cost = (e.cost ?? 0) + t } }

    private func finish(_ e: Entry, report: DeepResearch.Report, depth: ResearchDepth, server: ModelServer, model: String, started: Date) async throws -> Bool {
        while let c = open.allObjects.first(where: { $0.busy && $0.chat != nil && $0.chat == e.chat }) { await c.wait(); await Task.yield() }
        try Task.checkCancellation()
        guard there(e), let chat = e.chat else { return false }
        let seconds = Date().timeIntervalSince(started)
        let mins = max(1, Int(seconds / 60))
        if report.checkedClaims > 0 {
            app.settings.recordResearchMinutes(depth, server, model, mins)
        }
        e.notes = nil
        let found = report.sources.count
        let failed = report.checkedClaims == 0
        set(e) { r in
            r.ended = .now; r.started = started; r.stage = ""; r.found = found
            r.lines = report.lines
            r.checkedClaims = report.checkedClaims
            r.disagreements = report.disagreements
            r.light = report.light.isLight
            r.lightReasons = report.light.reasons
            r.deepModel = report.deepModel
            r.sources = report.sources.map(\.url)
            r.opened = report.opened
            r.status = failed ? .failed : .done
            r.gaps = !failed && (report.partial || report.light.isLight)
            if failed { r.reason = !report.failReason.isEmpty ? report.failReason : (report.refused.isEmpty ? Research.nothing : report.refused) }
        }
        guard !failed else { if !app.away.open() { _ = await app.away.tell(.noReport, chat.id) }; return false }
        let docTitle = ResearchReport.titleOf(report.text) ?? DocCall.title(of: report.text) ?? "Report"
        let d = Document(name: docTitle, about: DocCall.about(of: Citations.bare(report.text)), kind: .markdown)
        store.context.insert(d)
        d.chat = chat
        d.add(String(report.text.prefix(DocWrite.most)), whole: true)
        set(e) { $0.docId = d.id.uuidString }
        let said = Entry(order: 0, role: .assistant, text: Citations.lead(report.text))
        said.cost = e.cost; e.cost = nil
        for new in [said, Entry(order: 0, role: .system, kind: .document, text: DocCard(doc: d.id, name: d.name, about: d.about).kept)] {
            new.order = (chat.ordered.last?.order ?? -1) + 1
            store.context.insert(new)
            new.chat = chat
            for c in open.allObjects where c.chat == chat { c.got(new) }
        }
        chat.changed = .now
        if app.viewing?(chat.id) == false { chat.unseen = true }
        try? store.context.save()
        if !app.away.open() { _ = await app.away.tell(.report(found, mins), chat.id) }
        return true
    }
}
