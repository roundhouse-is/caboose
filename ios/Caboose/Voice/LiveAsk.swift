import Foundation

/// A card that waits, as `LiveAsk` needs it, whatever state is behind it.
@MainActor protocol AskingCard: AnyObject {
    var id: String { get }
    /// As it is now, nil once it was answered.
    func asked() -> AskedCard?
    /// Makes the change that `words` name. The card says what is different then. Nil when nothing came of it.
    func change(_ words: String) async -> AskedCard?
    /// The yes to `version`. False when the card is another one by now, and then nothing runs.
    func allow(_ version: Int) -> Bool
    func deny()
}

/// Asks the cards of a talk aloud and takes the answers, for both ways of Live. The rule is `SpokenAsk`. Only `step` touches it, and only what
/// it puts out reaches a card, so no tool call and no word of a model can give a permission here.
@MainActor @Observable final class LiveAsk {
    /// Says the words, and returns true once they were heard to their end. Cancelled when others take their place.
    @ObservationIgnored var say: (String) async -> Bool = { _ in false }
    @ObservationIgnored var judge: (_ asked: String, _ words: String, _ light: Bool) async -> SpokenReply = { _, _, _ in .late }
    /// Answers a request of its own that was said while a card waits, and returns when that was spoken.
    @ObservationIgnored var aside: (String) async -> Void = { _ in }
    /// The app makes any sound now, also one that is no question: a mail that is read aloud can say yes too.
    @ObservationIgnored var plays: () -> Bool = { false }
    @ObservationIgnored var clock: () -> ContinuousClock.Instant = { .now }

    /// A card waits for an answer, and words that are heard come here first.
    private(set) var open = false
    /// How much the app says or answers now: while that is so, an iPhone that hears itself does not listen.
    @ObservationIgnored private(set) var sounds = 0 { didSet { wake() } }
    @ObservationIgnored private var rule = SpokenAsk()
    @ObservationIgnored private var cards: [String: any AskingCard] = [:]
    @ObservationIgnored private var saying: Task<Void, Never>?
    @ObservationIgnored private var works: [UUID: Task<Void, Never>] = [:]
    /// When the app's last sound ended.
    @ObservationIgnored private var ended: ContinuousClock.Instant?
    /// How many times somebody began to speak whose words did not come yet.
    @ObservationIgnored private var talking = 0
    /// When the connection was lost the last time.
    @ObservationIgnored private var lostAt: ContinuousClock.Instant?
    @ObservationIgnored private var waiters: [CheckedContinuation<Void, Never>] = []

    var sounding: Bool { sounds > 0 }

    func ask(_ c: any AskingCard) { guard let now = c.asked() else { return }; cards[c.id] = c; step(.ask(now)) }
    /// The card was answered by hand, or its turn ended.
    func done(_ id: String) { if cards.removeValue(forKey: id) != nil { step(.done(id)) } }
    /// The card was changed by hand.
    func changed(_ id: String) { if let now = cards[id]?.asked() { step(.changed(now)) } }
    /// Who spoke then may never be written down, and words from before it are for no card any more.
    func lost() { talking = 0; lostAt = clock(); step(.lost) }
    func back() { step(.back) }
    /// Live ended: nothing is said or judged any more.
    func stop() { cards = [:]; works.values.forEach { $0.cancel() }; works = [:]; hush(); rule = SpokenAsk(); talking = 0; open = false; wake() }

    /// Somebody begins to speak. Until their words are here no yes from before counts.
    func began() { talking += 1; step(.speaks(true)) }
    /// What was said from `since` on, empty when it was nothing: whether the question was out by then is what counts.
    func heard(_ words: String, since: ContinuousClock.Instant) {
        if let lostAt, since < lostAt { return }
        talking = max(0, talking - 1)
        step(.heard(words, over: sounding || plays() || ended.map { since < $0 } == true, after: ended.map { since - $0 } ?? .zero, more: talking > 0))
    }
    /// What began was no speech.
    func nothing() { heard("", since: clock()) }
    /// Another sound of the app ended just now.
    func sounded() { ended = clock() }

    /// Returns once `ready` holds, looked at whenever a card or a sound comes or goes.
    func wait(until ready: () -> Bool) async {
        while !ready(), !Task.isCancelled {
            await withTaskCancellationHandler { await withCheckedContinuation { waiters.append($0) } } onCancel: { Task { @MainActor in self.wake() } }
        }
    }
    func wake() { let w = waiters; waiters = []; w.forEach { $0.resume() } }

    private func work(_ run: @escaping @MainActor () async -> Void) {
        let id = UUID()
        works[id] = Task { await run(); works[id] = nil }
    }
    private func step(_ input: SpokenAsk.Input) {
        for e in rule.step(input) {
            switch e {
            case .say(let ticket, let text): speak(ticket, text)
            case .judge(let of, let asked, let words, let light): work { [self] in
                let r = await judge(asked, words, light)
                if !Task.isCancelled { step(.judged(of, r)) }
            }
            case .allow(let id, let version):
                hush()
                guard let c = cards.removeValue(forKey: id) else { break }
                if !c.allow(version), let now = c.asked() { cards[id] = c; step(.ask(now)) }
            case .deny(let id): hush(); cards.removeValue(forKey: id)?.deny()
            case .change(let id, _, let words):
                guard let c = cards[id] else { break }
                work { [self] in
                    let now = await c.change(words)
                    if !Task.isCancelled { step(now.map { .changed($0) } ?? .unchanged(id)) }
                }
            case .aside(let words):
                sounds += 1
                work { [self] in
                    await aside(words)
                    sounded(); sounds -= 1
                    if !Task.isCancelled { step(.asideOver) }
                }
            }
        }
        if rule.asking == nil { hush() }
        let now = rule.asking != nil
        if open != now { open = now; wake() }
    }
    private func hush() { saying?.cancel(); saying = nil }
    private func speak(_ ticket: Int, _ text: String) {
        let before = saying
        before?.cancel(); sounds += 1
        saying = Task { [self] in
            await before?.value
            let whole = Task.isCancelled ? false : await say(text)
            sounded(); sounds -= 1
            if whole, !Task.isCancelled { step(.said(ticket)) }
        }
    }
}
