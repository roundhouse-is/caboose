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
        /// `lost`: somebody said yes, and no answer came to it, so it may be done.
        case waits(JobNote, lost: Bool)
        var note: JobNote { switch self { case .over(let n, _), .refused(let n), .goesOn(let n, _), .waits(let n, _): n } }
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

    /// `again` is one that got no answer to its start. The same id never begins twice at the computer.
    func start(_ what: ComputerWhat, folder: String, again: JobNote? = nil) async throws -> End {
        var note = again ?? JobNote(computer: desk.id, name: desk.name, work: RequestId.new(), what: what, folder: folder.isEmpty ? nil : folder)
        note.refused = nil
        Self.starts.insert(note.work); defer { Self.starts.remove(note.work) }
        if again == nil { post(note) } else { change(note.work) { $0.refused = nil } }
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
        Self.starts.remove(id)
        return try await follow(note)
    }

    /// The starts that wait for their answer in this process. A card of any other that knows nothing yet was left behind by one that ended.
    static var starts = Set<ComputerId>()
    /// The works whose end was told to a call that came later. Made anew, an answer has not heard it, see `ChatModel.regenerate`.
    static var handed = Set<ComputerId>()

    /// What the same call does with a job that is there: ask for it again with its id, wait for it, or say how it ended.
    enum Then: Equatable { case same, follow, over(ComputerWork) }
    struct Before { let note: JobNote, then: Then }

    /// The one of `notes` that `what` already asked for, so that nothing is done twice. `work` is what the computer says of one, and `got` whether
    /// the chat still has the call that told the model its end. One that came to nothing is not in the way of another try.
    static func before(_ notes: [JobNote], _ what: ComputerWhat, _ computer: ComputerId, now: Int, work: (ComputerId) -> ComputerWork?, got: (JobNote) -> Bool) -> Before? {
        let all = notes.filter { $0.computer == computer && $0.what == what }.compactMap { n -> Before? in
            if n.undone != nil { return nil }
            guard let w = known(work(n.work), n.last) else {
                switch n.refused {
                case nil, .unreachable?: return Before(note: n, then: .same)
                case .unclear?: return Before(note: n, then: .over(unclear(n, now: now)))
                default: return nil
                }
            }
            if WorkRules.isOver(w) { return n.yes == false || !did(w) ? nil : Before(note: n, then: .over(w)) }
            if Int(w.started) + JobFace.kept < now { return nil }
            // An answer that got lost may have counted, so that one is asked about.
            if let c = card(w), Int(c.until) <= now, n.yes != true { return nil }
            return Before(note: n, then: .follow)
        }
        if let open = all.last(where: { if case .over = $0.then { false } else { true } }) { return open }
        return all.last.flatMap { got($0.note) ? nil : $0 }
    }
    /// A press went out, unless it never began or was said no to. Of any other nobody here can say that the page is as it was.
    static func wentOut(_ end: End) -> Bool {
        switch end { case .refused(let n): n.refused == .unclear; case .over(_, let work): did(work); case .goesOn, .waits: true }
    }
    /// Picks terminal `last` over a stale non-terminal `work`, otherwise prefers `work`.
    nonisolated static func known(_ work: ComputerWork?, _ last: ComputerWork?) -> ComputerWork? {
        if let last, WorkRules.isOver(last), work.map(WorkRules.isOver) != true { return last }
        return work ?? last
    }
    /// Whether a computer answer says the outcome is unknown (for example after a restart).
    nonisolated static func isUnclear(_ result: ComputerCallResult?) -> Bool {
        if case .fault(let f)? = result { f.why == .unclear } else { false }
    }
    /// A terminal unclear record for a work whose outcome is unknown (for example after a restart).
    nonisolated static func unclear(_ note: JobNote, now: Int) -> ComputerWork {
        if let last = note.last {
            return ComputerWork(work: last.work, kind: last.kind, place: last.place, started: last.started, doing: last.doing, state: .failed(.init(why: .unclear)), tried: last.tried)
        }
        let kind: ComputerWorkKind
        if note.press != nil { kind = .act }
        else if case .put? = note.what { kind = .put }
        else if case .sort? = note.what { kind = .sort }
        else { kind = .job }
        return ComputerWork(work: note.work, kind: kind, place: note.press?.website ?? note.folder ?? "", started: Int64(now), state: .failed(.init(why: .unclear)))
    }
    /// `press` with the mark that a typed password waits (`typed`, kept by `hold`): it is forgotten before the press begins, because a run that is
    /// stopped in the middle never comes back here and the press may have gone out. It is put back only where the press never began or was said no to.
    static func forgetting(_ typed: Bool, hold: (Bool) -> Void, _ press: () async throws -> End) async rethrows -> End {
        hold(false)
        let end = try await press()
        if !wentOut(end) { hold(typed) }
        return end
    }
    /// Something came of it, or nobody knows that nothing did.
    static func did(_ work: ComputerWork) -> Bool {
        switch work.state { case .ended: true; case .stopped(let s): s.count > 0; case .failed(let f): f.why == .unclear; default: false }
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
        let id = note.work, desk = desk, clock = now
        func write(_ f: @escaping (inout JobNote) -> Void) { f(&note); change(id, f) }
        let watch = Task { await desk.watch() }
        defer { watch.cancel() }
        guard let answers = desk.answers() else { return .goesOn(note, here: false) }
        let rule = JobYes(auto: auto, answers)
        var answered = Set<ComputerId>(), lost = false
        while true {
            let done = answered, current = note
            func expiredUnanswered() -> Bool {
                if case .needsOk(let c)? = current.last?.state, Int(c.until) <= clock(), current.yes != true { return true }
                return false
            }
            func gone() -> Bool {
                desk.view.reach == .here && desk.view.computer?.state != nil && desk.work(id) == nil && !expiredUnanswered()
            }
            func next() -> ComputerWork? {
                guard let w = desk.work(id) else { return nil }
                return WorkRules.isOver(w) || Self.card(w).map { !done.contains($0.ok) } == true ? w : nil
            }
            let hit: Bool
            if next() != nil || gone() { hit = true }
            else { hit = await Self.within(patience) { await desk.until { next() != nil || gone() } ? true : nil } == true }
            try Task.checkCancellation()
            guard hit else { return .goesOn(note, here: desk.view.reach == .here) }
            guard let work = next() else {
                if gone() {
                    let failed = Self.unclear(note, now: clock())
                    write { $0.last = failed }
                    return .over(note, failed)
                }
                continue
            }
            write { $0.last = work }
            if WorkRules.isOver(work) { return .over(note, work) }
            guard let card = Self.card(work) else { continue }
            answered.insert(card.ok)
            if let said = try await rule.to(id, card, lost: &lost) {
                if Self.isUnclear(said) {
                    let failed = Self.unclear(note, now: now())
                    write { $0.yes = true; $0.byRule = true; $0.answered = card.ok; $0.last = failed }
                    return .over(note, failed)
                }
                write { $0.yes = true; $0.byRule = true; $0.answered = card.ok }
                continue
            }
            guard let yes = await person(note, card) else {
                try Task.checkCancellation()
                if let now = Self.card(desk.work(id)), now.ok != card.ok { continue }
                if let now = desk.work(id), Self.card(now) == nil { continue }
                return .waits(note, lost: lost)
            }
            write { $0.yes = yes; $0.byRule = nil; $0.answered = card.ok }
            // One that did not reach the computer is asked again by the card, which stays open there.
            guard let answer = try await answers.answer(id, card, nil, yes: yes, byItself: false) else { return .waits(note, lost: yes || lost) }
            if yes, Self.isUnclear(answer) {
                let failed = Self.unclear(note, now: now())
                write { $0.last = failed }
                return .over(note, failed)
            }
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
