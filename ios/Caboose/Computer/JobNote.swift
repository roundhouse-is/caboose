import Foundation

/// A press on a website, as the page and the model name it.
nonisolated struct PressNote: Codable, Equatable, Sendable {
    let label: String, website: String
    /// What the model thinks it does.
    var means: String?
}

/// Something that this phone started at a computer, as a row of the chat keeps it. How it stands comes from the computer. `last` is what was
/// known of it last, so that an old chat still says how it ended. Never print it: it names files.
nonisolated struct JobNote: Codable, Equatable, Sendable {
    let computer: ComputerId
    /// The name of the computer, as it was then.
    var name: String?
    var work: ComputerId
    /// Nil for a `press`.
    var what: ComputerWhat?
    var press: PressNote?
    /// The name of the folder of a put or a sort.
    var folder: String?
    /// What the look before the start found, in the words of the contract. Nil when it does not know.
    var loses: [String]?
    var last: ComputerWork?
    /// It never began, for this reason. `unreachable`: no answer came, so nobody knows.
    var refused: ComputerWhy?
    /// The answer of the person or of auto mode to its last card.
    var yes: Bool?
    /// The card that the answer was for. With another one now, something changed after it.
    var answered: ComputerId?
    /// Auto mode or "Always" said yes.
    var byRule: Bool?
    /// Taken back, and so many files could not go back.
    var undone: Int?
    /// When it was taken back, in milliseconds, so that the next message tells the model.
    var undoneAt: Int64?
    /// The call that the model was told the end by. It counts as long as the chat still has that call: an answer that was dropped or cut off told nothing.
    var told: String?
    /// Another one goes on with the rest, so this one offers no more than Undo.
    var wentOn: Bool?

    func encode() -> String { (try? JSONEncoder().encode(self)).map { String(decoding: $0, as: UTF8.self) } ?? "{}" }
    static func of(_ text: String) -> JobNote? { try? JSONDecoder().decode(JobNote.self, from: Data(text.utf8)) }
}

/// What a tap on the card of a job does.
nonisolated enum JobTap: String, Sendable { case no = "No", yes = "Yes", showList = "ShowList", stop = "Stop", undo = "Undo", goOn = "GoOn", tryAgain = "TryAgain", tryAgainWarned = "TryAgainWarned", without = "Without" }

/// The card of a job: what it is, how it stands, what is lost, and what can be tapped. The Android app draws the same, held by `computer/jobs.json`.
nonisolated struct JobFace: Equatable, Sendable {
    enum Tone: String, Sendable { case going = "Going", asks = "Asks", done = "Done", bad = "Bad", over = "Over" }
    let title: String, tone: Tone
    var lines: [String], taps: [JobTap] = []
    /// The files or folders by name, below the lines.
    var rows: [String] = []
    /// See `JobWords.Question.at`.
    var at = ""

    private static let undoFor = 7 * Since.day
    /// So long a computer keeps a work, and a day more.
    static let kept = 8 * Since.day

    /// `work` is the newest that is known, nil when nothing is. `here`: the computer is reached now, so that a tap can do something. `paired`: it
    /// is still a computer of this phone. `loaded`: the computer's current state has loaded (`.here`, not `.asking`).
    static func of(_ note: JobNote, _ work: ComputerWork?, here: Bool, paired: Bool, now: Int, loaded: Bool = false) -> JobFace {
        let at = ComputerWords.name(note.name)
        func face(_ tone: Tone, _ lines: [String], _ taps: [JobTap] = [], _ rows: [String] = []) -> JobFace {
            JobFace(title: JobWords.title(note), tone: tone, lines: lines.filter { !$0.isEmpty }, taps: paired && here ? taps : [], rows: rows)
        }
        let away = !paired ? ComputerWords.notConnected(note.name) : !here ? "\(at) cannot be reached now." : ""
        let there = away.isEmpty ? "" : "\(away) It goes on there."
        guard var known = JobRun.known(work, note.last) else {
            if note.refused == .unreachable { return face(.bad, ["\(at) did not answer. It is not known whether it began."], [.tryAgain]) }
            if let why = note.refused {
                let unclear = why == .unclear
                let retry: [JobTap] = unclear && note.wentOn != true && note.what != nil ? [.tryAgainWarned] : []
                return face(.bad, [JobWords.why(why, at, website: note.press != nil, files: note.what != nil), unclear ? "" : JobWords.nothing(note)], retry)
            }
            return face(paired && here ? .going : .over, [!paired ? away : !here ? there : "It starts at \(at)."])
        }
        if !WorkRules.isOver(known), Int(known.started) + kept < now { return face(.over, ["How it ended is not known any more."]) }
        if work == nil, loaded, here, paired, !WorkRules.isOver(known) {
            if case .needsOk(let card) = known.state, Int(card.until) <= now, note.yes != true {
                return face(.over, ["Nobody answered in time, so nothing was done."])
            }
            known = JobRun.unclear(note, now: now)
        }
        let lost = JobWords.loses(note), wentOn = note.wentOn == true
        let undone = JobWords.undone(note)
        let undo: [JobTap] = note.undone == nil && WorkRules.undo(known) != nil && now < Int(known.started) + undoFor ? [.undo] : []
        var again: [JobTap] = [], without: [JobTap] = []
        if !wentOn, case .job(let job)? = note.what {
            if !WorkRules.toTryAgain(known).isEmpty { again = [.tryAgain] }
            if WorkRules.withoutThoseInTheWay(known, job).count > 1 { without = [.without] }
        }
        switch known.state {
        case .waiting(let s): return face(.going, [s.place <= 1 ? "It is next at \(at)." : "It waits at \(at). \(s.place - 1) before it.", lost, there], [.stop])
        case .going: return face(.going, [JobWords.going(at), lost, there], [.stop])
        case .needsOk(let card):
            if Int(card.until) <= now { return face(.over, ["Nobody answered in time, so nothing was done."]) }
            let q = JobWords.question(card, named: note.folder ?? "")
            let taps: [JobTap] = !paired || !here ? [] : (card.deed != .press && card.count != q.rows.count ? [.showList] : []) + [.no, .yes]
            let changed = note.yes == true && note.answered != nil && note.answered != card.ok
            return JobFace(title: q.title, tone: .asks, lines: (changed ? [JobWords.changed] : []) + q.lines + (away.isEmpty ? [] : [away]), taps: taps, rows: q.rows, at: q.at)
        case .stopped(let s):
            let go: [JobTap] = !wentOn && note.yes != false && note.what.flatMap { WorkRules.next(known, $0) } != nil ? [.goOn] : []
            return face(.over, [JobWords.stopped(note, s, at), s.ending == true ? "One file is still on its way." : "", JobWords.left(s.leftBehind), undone], undo + go)
        case .ended(let end):
            return face(note.undone != nil || note.yes == false ? .over : .done,
                        [JobWords.ended(known, note, end, at), JobWords.tried(known), JobWords.left(end.leftBehind), note.byRule == true ? "Allowed without asking." : "", undone],
                        undo + again, note.undone == nil ? JobWords.notDone(known.tried) + JobWords.names(end.files, end.count) : [])
        case .failed(let f):
            let unclear = f.why == .unclear
            let isWebsite = note.press != nil || known.kind == .act
            let isFiles = !isWebsite && (note.what != nil || [.job, .put, .sort].contains(known.kind))
            let taps: [JobTap] = (unclear ? (note.wentOn != true && note.what != nil ? [.tryAgainWarned] : []) : again) + without
            return face(.bad, [JobWords.why(f.why, at, website: isWebsite, files: isFiles), JobWords.tried(known), unclear ? "" : JobWords.nothing(note)], taps, JobWords.notDone(known.tried))
        }
    }
}
