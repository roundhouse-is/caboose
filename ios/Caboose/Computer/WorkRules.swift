import Foundation

/// What the phone may offer for a work at the computer, and when it says yes by itself. The Android app has the same rules, held by `computer/works.json`.
nonisolated enum WorkRules {
    /// How often auto mode or "always" says yes to a card that came again because the folder had changed. Then the person is asked.
    private static let repeats = 2

    /// Nothing of it goes on any more. While a stopped work is `ending`, its numbers are not the last ones.
    static func isOver(_ work: ComputerWork) -> Bool {
        switch work.state {
        case .ended, .failed: true
        case .stopped(let s): s.ending != true
        case .waiting, .going, .needsOk: false
        }
    }

    private static func joins(_ job: ComputerWhatJobInner) -> Bool { if case .joinPdfs = job.job { true } else { false } }

    /// The files as the computer counts them: each once, but a PDF may be wanted twice in a new one.
    private static func asked(_ job: ComputerWhatJobInner) -> [ComputerPick] {
        var seen = Set<ComputerPick>()
        return joins(job) ? job.from : job.from.filter { seen.insert($0).inserted }
    }

    /// Numbers of a computer: none is below zero, and together they are `all`.
    private static func fit(_ counts: [Int], _ all: Int) -> Bool {
        var rest = all
        for c in counts { guard c >= 0, c <= rest else { return false }; rest -= c }
        return rest == 0
    }

    /// "Go on" after a stop: the files that were never tried, for a new work. A job takes its files in their order, so they are the last ones.
    /// Empty when there is nothing to go on with, or when the numbers do not say which: a computer before contract 3 counts those that did
    /// not work among the open ones.
    static func toGoOn(_ work: ComputerWork, _ job: ComputerWhatJobInner) -> [ComputerPick] {
        guard case .stopped(let stopped) = work.state, isOver(work) else { return [] }
        let all = asked(job)
        return fit([work.tried?.worked ?? 0, work.tried?.failed ?? 0, stopped.open], all.count) ? all.suffix(stopped.open) : []
    }

    /// "Go on" after a stop: what the next work is, nil when that is not offered. A `put` or a `sort` is the same again, because the computer
    /// leaves out what is done. One before contract 3 does not say what it tried, and might put the same files there twice.
    static func next(_ work: ComputerWork, _ what: ComputerWhat) -> ComputerWhat? {
        if case .job(let job) = what {
            let open = toGoOn(work, job)
            return open.isEmpty ? nil : .job(.init(job: job.job, from: open))
        }
        guard case .stopped(let stopped) = work.state, isOver(work), stopped.open > 0, work.tried != nil || stopped.count == 0 else { return nil }
        return what
    }

    /// What `Undo` gets for this work, nil when nothing can be taken back, and as long as a file is still being moved.
    static func undo(_ work: ComputerWork) -> ComputerId? {
        switch work.state {
        case .ended(let o): o.undo
        case .stopped(let s): isOver(work) ? s.undo : nil
        default: nil
        }
    }

    /// "Try these again": of all reasons only this one can go away by itself.
    static func toTryAgain(_ work: ComputerWork) -> [ComputerPick] {
        isOver(work) ? (work.tried?.files ?? []).filter { $0.why == .tookTooLong }.map(\.file) : []
    }

    /// "Start without it": PDFs become one only when each of them works. The others are fine, and the computer counts them neither as worked
    /// nor as failed. Empty when that does not fit, such as before the whole list is here.
    static func withoutThoseInTheWay(_ work: ComputerWork, _ job: ComputerWhatJobInner) -> [ComputerPick] {
        guard let tried = work.tried, joins(job), case .failed = work.state else { return [] }
        let inTheWay = Set(tried.files.map(\.file)), fine = job.from.filter { !inTheWay.contains($0) }
        return fit([tried.worked, tried.failed, fine.count], tried.asked) ? fine : []
    }

    /// `works` are those of the state.
    static func mayUndo(_ did: ComputerDid, _ works: [ComputerWork], now: Int) -> Bool {
        guard let until = did.undoUntil, until > now else { return false }
        return !works.contains { if case .stopped = $0.state { $0.work == did.work && !isOver($0) } else { false } }
    }

    /// Whether a card can do without a person at all. A press on something without a name, or with a sum of money beside it, cannot.
    static func byRule(_ card: ComputerOkCard) -> Bool { card.deed != .press || !card.thing.isBlank && !card.items.isEmpty && card.items.allSatisfy { !$0.title.isBlank && $0.note == nil } }

    /// Whether auto mode or "always" may answer the card `ok` after the cards `before` of the same work. The same answer may go out again.
    static func byItself(_ before: [AnsweredCard], ok: ComputerId) -> Bool {
        before.first { $0.ok == ok }?.byItself ?? (before.dropFirst().count { $0.byItself } < repeats)
    }
}

/// A card of a work that this phone answered.
nonisolated struct AnsweredCard: Codable, Equatable, Sendable {
    let ok: ComputerId, byItself: Bool
}
