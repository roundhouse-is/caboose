import Foundation

/// One job at one computer, from its start until the chat need not wait for it any more. The work goes on at the computer whatever happens here,
/// and its card follows it. `change` writes what is known onto the card. `ask` puts a card of the computer in front of the person: true and
/// false are their answer, nil is none. `auto` is auto mode, or "Always" for this tool.
struct JobRun {
    enum End {
        /// It is over, one way or the other.
        case over(JobNote, ComputerWork)
        /// It never began.
        case refused(JobNote)
        /// It is not over, and nobody here waits for it any more.
        case goesOn(JobNote, here: Bool)
        /// The computer waits for the yes of a person, on the card.
        case waits(JobNote)
        var note: JobNote { switch self { case .over(let n, _), .refused(let n), .goesOn(let n, _), .waits(let n): n } }
        /// It did what it was for.
        var acted: Bool { if case .over(let n, let w) = self, case .ended = w.state { n.yes != false } else { false } }
    }
    /// So long somebody waits in front of the chat for a job that needs nothing from them.
    static let patience = Duration.seconds(60)
    /// Nobody waits in front of a run of the timetable.
    static let alone = Duration.seconds(5 * 60)

    let desk: ComputerDesk
    let auto: () -> Bool
    let post: (JobNote) -> Void
    let change: (ComputerId, (inout JobNote) -> Void) -> Void
    let ask: (JobNote, ComputerOkCard) async -> Bool?
    let now: () -> Int
    var patience = Self.patience

    func start(_ what: ComputerWhat, folder: String) async throws -> End {
        var note = JobNote(computer: desk.id, name: desk.name, work: RequestId.new(), what: what, folder: folder.isEmpty ? nil : folder)
        post(note)
        // It tells what will be lost while the job begins, and the job does not wait for that.
        let id = note.work, desk = desk, change = change
        let look = Task {
            guard case .job(let job) = what, let files = try await LookAhead(call: { await desk.hear($0).result }).into(job, can: desk.view.computer?.state?.can ?? []) else { return }
            if let lost = Self.loses(files) { change(id) { $0.loses = lost } }
        }
        defer { look.cancel() }
        let heard = await desk.hear(.start(.init(work: id, what: what)))
        guard case .work(let work)? = heard.result else {
            // Without an answer nobody knows whether it began, and the same id again only shows it then.
            var why = ComputerWhy.unreachable
            if case .fault(let f)? = heard.result { why = f.why }
            note.refused = why; change(id) { $0.refused = why }
            return .refused(note)
        }
        note.last = work; change(id) { $0.last = work }
        return try await follow(note)
    }

    /// One of `notes` that is the same and not over, so that nothing begins twice.
    static func open(_ notes: [JobNote], _ what: ComputerWhat, _ desk: ComputerDesk) -> JobNote? {
        notes.last { n in n.computer == desk.id && n.what == what && n.refused == nil && (desk.work(n.work) ?? n.last).map { !WorkRules.isOver($0) } == true }
    }
    /// Waits for one that this chat has started before.
    func goOn(_ note: JobNote) async throws -> End { try await follow(note) }

    /// A press has begun already: `work` came with its card.
    func press(_ work: ComputerWork, _ press: PressNote) async throws -> End {
        let note = JobNote(computer: desk.id, name: desk.name, work: work.work, press: press, last: work)
        post(note)
        return try await follow(note)
    }

    private static func card(_ w: ComputerWork?) -> ComputerOkCard? { if case .needsOk(let c)? = w?.state { c } else { nil } }

    private func follow(_ start: JobNote) async throws -> End {
        var note = start
        let id = note.work, desk = desk
        func write(_ f: @escaping (inout JobNote) -> Void) { f(&note); change(id, f) }
        let watch = Task { await desk.watch() }
        defer { watch.cancel() }
        guard let answers = desk.answers() else { return .goesOn(note, here: false) }
        let rule = JobYes(auto: auto, answers)
        var answered = Set<ComputerId>()
        while true {
            let done = answered
            func next() -> ComputerWork? {
                guard let w = desk.work(id) else { return nil }
                return WorkRules.isOver(w) || Self.card(w).map { !done.contains($0.ok) } == true ? w : nil
            }
            let work = await Self.within(patience) { await desk.until { next() != nil } ? next() : nil }
            try Task.checkCancellation()
            guard let work else { return .goesOn(note, here: desk.view.reach == .here) }
            write { $0.last = work }
            if WorkRules.isOver(work) { return .over(note, work) }
            guard let card = Self.card(work) else { continue }
            answered.insert(card.ok)
            if try await rule.to(id, card) != nil { write { $0.yes = true; $0.byRule = true; $0.answered = card.ok }; continue }
            guard let yes = await person(note, card) else {
                try Task.checkCancellation()
                if let now = Self.card(desk.work(id)), now.ok != card.ok { continue }
                if let now = desk.work(id), Self.card(now) == nil { continue }
                return .waits(note)
            }
            write { $0.yes = yes; $0.byRule = nil; $0.answered = card.ok }
            // One that did not reach the computer is asked again by the card, which stays open there.
            if try await answers.answer(id, card, nil, yes: yes, byItself: false) == nil { return .waits(note) }
        }
    }

    /// The question ends as well when the card is over, or was answered in another way.
    private func person(_ note: JobNote, _ card: ComputerOkCard) async -> Bool? {
        let asked = Task { await ask(note, card) }, desk = desk, left = max(0, Int(card.until) - now())
        let other = Task {
            _ = await Self.within(.seconds(left)) { await desk.until { Self.card(desk.work(note.work))?.ok != card.ok } ? true : nil }
            if !Task.isCancelled { asked.cancel() }
        }
        defer { other.cancel() }
        return await withTaskCancellationHandler { await asked.value } onCancel: { asked.cancel(); other.cancel() }
    }

    /// Nil when it took longer, or nobody waits any more.
    private static func within<T: Sendable>(_ most: Duration, _ go: @escaping () async -> T?) async -> T? {
        let work = Task { await go() }
        let late = Task { try await Task.sleep(for: most); work.cancel() }
        defer { late.cancel() }
        return await withTaskCancellationHandler { await work.value } onCancel: { work.cancel() }
    }

    /// Nil when it is not known for each file.
    static func loses(_ files: [BeforeStart]) -> [String]? {
        if files.isEmpty || files.contains(.notKnown) { return nil }
        let lost: [LeftBehind] = files.flatMap { f -> [LeftBehind] in if case .willLose(let l) = f { l } else { [] } }
        return LeftBehind.allCases.filter { lost.contains($0) }.map(\.rawValue)
    }
}
