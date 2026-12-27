import Foundation

/// What a turn has done so far, written after each step, so that a turn that was cut goes on from there.
nonisolated struct HalfTurn: Codable, Equatable {
    var steps: [Step] = [], rounds: [KeptRound] = [], thought = ""
    /// The first step of the newest round. Some models count their calls anew in each round, so a number alone does not tell which step a call is.
    var from = 0

    var data: Data? {
        var saved = self
        saved.steps = steps.map(Kept.saved)
        return steps.isEmpty && rounds.isEmpty ? nil : try? JSONEncoder().encode(saved)
    }
    static func of(_ d: Data?) -> HalfTurn? { d.flatMap { try? JSONDecoder().decode(HalfTurn.self, from: $0) } }

    /// The turn as it stands when it was cut: each call of the last round says what became of it. With `person` somebody pressed Stop, and
    /// nothing goes on by itself, so a call that made something may have been done even when a second one would change nothing.
    func cut(person: Bool = false) -> HalfTurn {
        var t = self
        for i in t.steps.indices {
            switch t.steps[i].state {
            case .waiting: t.steps[i].state = .skipped; t.steps[i].result = "Stopped."
            case .running where t.steps[i].repeats == false || person && t.steps[i].repeats == true && CutStep.changes.contains(t.steps[i].tool):
                t.steps[i].state = .unsure; t.steps[i].result = CutStep.line
            case .running where person: t.steps[i].state = .skipped; t.steps[i].result = "Stopped."
            case .running: t.steps[i].state = .failed; t.steps[i].result = CutStep.stopped
            default: break
            }
        }
        guard let last = t.rounds.indices.last, from <= t.steps.count else { return t }
        for (i, c) in t.rounds[last].calls.enumerated() where c.result == KeptRound.notRun {
            guard let s = t.steps[from...].last(where: { $0.id == c.id && $0.tool == c.name }) else { continue }
            switch s.state {
            case .unsure: t.rounds[last].calls[i].result = CutStep.told
            case .done: t.rounds[last].calls[i].result = s.result
            case .failed where s.result != CutStep.stopped: t.rounds[last].calls[i].result = "Error: \(s.result)"
            default: break
            }
        }
        return t
    }
}

/// A call that was going on when its turn was cut. The same words and the same table as on Android (`cut-step.json`).
nonisolated enum CutStep {
    static let line = "This may have been done already."
    static let stopped = "Caboose was stopped during this step."
    static let again = "Do it again"
    /// What the model is told.
    static let told = "Unknown: Caboose was stopped during this call, so it may have been done already. Do not call it again and do not say that it is done or that it failed. Say that it may have been done already. The user has a button to do it again."

    /// How often a run begins or goes on by itself.
    static let starts = 3
    /// The heading of the notice and of the row in Your turn.
    static func title(_ run: String) -> String { "\(run) needs a look" }
    static func unfinished(_ run: String) -> String { "\(run) did not finish" }
    /// The line of its chat in Chats.
    static let look = "Needs a look"
    /// What App status says of it.
    static let waits = "It was stopped during a step that may have been done already. Its chat shows which."

    /// They make something in the chat only, or look themselves whether it is there already. The computer knows its jobs by their numbers.
    /// An event is not among them, as on Android: the calendar of iOS may let Caboose add without letting it look.
    private static let harmless = Set(["code_run", "image_generate", "ui_show", "research", "browser_read", "app_status", "document_write", "bill_read", "letter_read", "calendar_change", "reminder_add"]).union(ComputerTools.names)

    /// A second time changes nothing, but the first time did.
    static let changes = Set(["calendar_add", "calendar_change", "reminder_add"])

    /// Whether the call can be made a second time without a second thing coming of it. `presses`: the parts of a job can press buttons on pages.
    static func repeats(_ tool: String, _ arguments: String, marked: Bool, presses: Bool) -> Bool {
        RunCheck.reads(tool, op: RunCheck.op(arguments), marked: marked, billed: false) || harmless.contains(tool) || tool == Delegate.name && !presses
    }
    /// The call `name` with `arguments` is one of `calls` that nobody can tell about.
    static func open(_ calls: [KeptCall], _ name: String, _ arguments: String) -> Bool {
        let sent = Kept.arguments(name, arguments)
        return calls.contains { $0.name == name && ($0.arguments == sent || JSON.parse($0.arguments).map { $0 == JSON.parse(sent) } == true) }
    }
    /// The calls that nobody can tell about in the turns `kept`, newest last.
    static func unsure(_ kept: [KeptTurn]) -> [KeptCall] { kept.flatMap(\.rounds).flatMap(\.calls).filter { $0.result == told } }
    /// False when a secret was taken out of the call, so that it can no longer be made as it was.
    static func whole(_ s: Step) -> Bool { !s.arguments.contains(Kept.hidden) }
}

extension ServerError {
    /// Whether it may be over by itself: a lost network, a server that is away or busy. A key that is refused or a model that is gone stays so.
    nonisolated var passes: Bool {
        if let service { return service == .busy || service == .later }
        return kind != .refused || code == 408 || code == 429 || code >= 500
    }
}
