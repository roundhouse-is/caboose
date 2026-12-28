import Foundation

/// What the person says after a pause, while Live one at a time works on their words already. Until something was changed or the answer
/// sounds, the new words join the first ones: the turn starts again with all of them. After that they are the next order. Nothing that was
/// said is dropped, but a remark that `meant` says is no request. The realtime way has the same rule in `RealtimeTalk`.
@MainActor final class LiveMore {
    private let meant: @MainActor (_ asked: String, _ said: String) async -> Meant
    /// The turn changed something, or does it now.
    private let acted: @MainActor () -> Bool
    /// Somebody speaks, or it is not known yet what their words are for. The answer waits with its sound.
    var talking: Bool { open > 0 }
    /// How many began to speak whose words are not judged yet.
    private var open = 0 { didSet { wake() } }
    /// The answer sounds. The iPhone would hear itself, so it does not listen until the end of the turn.
    var sounded = false { didSet { wake() } }
    /// No more is listened to for this order, and what somebody still says ends here: they spoke for `patience` into an answer that was ready,
    /// or began the turn anew `most` times. A television in the room would else keep the answer back for ever.
    private(set) var closed = false { didSet { wake() } }
    private var next: [String] = [], asked = "", runs = false
    /// The first words are still written down.
    private var writes = false { didSet { wake() } }
    /// The words that the turn starts again with, empty when it was called off.
    private var words: String?
    private var halt: (@MainActor () -> Void)?
    private var waiters: [CheckedContinuation<Void, Never>] = []

    init(meant: @escaping @MainActor (String, String) async -> Meant, acted: @escaping @MainActor () -> Bool) { self.meant = meant; self.acted = acted }

    /// The next order that was said while another one was worked on.
    func takeNext() -> String? { next.isEmpty ? nil : next.removeFirst() }
    var waits: Bool { !next.isEmpty }
    /// The turn is stopped for the words that came: it runs again with all of them.
    var joins: Bool { words != nil }

    /// A talk begins, or its way of talking.
    func clear() { asked = ""; writes = false; next = []; open = 0; words = nil; runs = false; halt = nil; sounded = false; closed = false }
    func began() { open += 1 }
    /// The words that `began` was told of, blank when it was nothing.
    func heard(_ said: String) async {
        defer { open = max(0, open - 1) }
        guard !said.isBlank else { return }
        // These may be written down before the first ones are.
        await wait { !self.writes }
        let first = asked
        let what = first.isBlank ? .more : await meant(first, said)
        guard what != .nothing else { return }
        // Words that call a change off come too late for it, so they are answered.
        if first.isBlank || !runs || words != nil || sounded || acted() { next.append(said) } else { words = what == .off ? "" : said; halt?() }
    }
    /// The app itself says something, or takes something back: words from now on are the next order.
    func sounds() async {
        if await !quiet(patience) { closed = true; _ = await quiet(judging) }
        sounded = true
    }
    /// The app says something while a card waits. It listens on for the card.
    func pause() async { _ = await quiet(patience) }
    /// True once nobody speaks any more, false when they still do after `time`.
    private func quiet(_ time: Duration) async -> Bool {
        var late = false
        let bound = Task { try await Task.sleep(for: time); late = true; wake() }
        defer { bound.cancel() }
        await wait { !self.talking || late }
        return !talking
    }
    /// How long an answer that is ready waits for the end of what is said, long enough for one more sentence, and then until it is judged.
    var patience = Duration.seconds(Realtime.patience), judging = Duration.seconds(8)
    /// How many times words begin the turn anew. Later ones are the next order.
    static let most = 4

    /// Runs `turn` for the words of `first`, which are still written down when this begins, and again for all the words when more of them
    /// come in time. `stop` ends the turn that runs.
    func run(_ first: @MainActor () async -> String, stop: @escaping @MainActor () -> Void, turn: @MainActor (_ words: String, _ again: Bool) async -> Void) async {
        words = nil; sounded = false; closed = false; writes = true
        asked = await first()
        writes = false
        // They may have begun just before the end.
        guard !asked.isBlank else { return await wait { !self.talking } }
        halt = stop
        var again = 0
        defer { halt = nil; runs = false; words = nil }
        while true {
            words = nil; runs = true
            await turn(asked, again > 0)
            runs = false
            guard let more = words else { return await wait { !self.talking } }
            guard !more.isEmpty, !Task.isCancelled else { return }
            if acted() { next.insert(more, at: 0); return }
            asked += " " + more; again += 1; sounded = false
            if again >= Self.most { closed = true }
        }
    }

    /// Returns once `ready` holds, looked at whenever somebody speaks or stops, or the answer sounds.
    func wait(until ready: @MainActor () -> Bool) async {
        while !ready(), !Task.isCancelled {
            await withTaskCancellationHandler { await withCheckedContinuation { waiters.append($0) } } onCancel: { Task { @MainActor in self.wake() } }
        }
    }
    func wake() { let w = waiters; waiters = []; w.forEach { $0.resume() } }

    /// A step changed something, or runs and will. One that only reads can be done again.
    static func acts(_ steps: [Step]) -> Bool { DoneCheck.changed(steps) || steps.contains { var s = $0; guard s.state == .running else { return false }; s.state = .done; return DoneCheck.changed([s]) } }
}
