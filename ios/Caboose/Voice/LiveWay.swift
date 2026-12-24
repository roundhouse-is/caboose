import Foundation

/// How Live talks, named by what the person gets. `anytime` is one realtime session that hears and speaks by itself; `turns` is the loop:
/// hear, think with the chat model, speak. See section 7 of docs/design/realtime-voice.md.
nonisolated enum LiveWay: String, CaseIterable, Sendable {
    case anytime, turns
    var word: String { self == .anytime ? "Talk anytime" : "One at a time" }
    var line: String { self == .anytime ? "Answers at once, and you can speak over it." : "Waits until you finish. Works with every model and on the loudspeaker." }
    /// Said when Live moves to it because the person picked it.
    var now: String { self == .anytime ? "Now talk anytime." : "Now one at a time." }
}

extension LiveWay {
    /// Said for an alias, which names no model, before any answer in the chat says which model took it.
    static let chosen = RealtimePicker.chosen
    /// The chat model of the loop by its name in the list. An alias such as `auto` names no model: then the one that gave the last answer in
    /// this chat, `answered`, else `chosen`.
    static func turnsModel(_ chosen: String, models: [ServerModel], answered: String?) -> String {
        func name(_ id: String) -> String { models.first { $0.id == id }?.named ?? id }
        let alias = chosen.isEmpty || models.first { $0.id == chosen }?.alias == true
        guard alias else { return name(chosen) }
        // A server that names the alias itself as the one that answered says no more than the alias.
        return answered.flatMap { a in a.isEmpty || a == chosen || models.contains { $0.id == a && $0.alias } ? nil : name(a) } ?? Self.chosen
    }
}

extension Settings {
    /// The way kept for the server that chats run on. Until the person picks one it is the usual: anytime where that can run.
    var liveWay: LiveWay { liveWays[url].flatMap(LiveWay.init(rawValue:)) ?? .anytime }
    mutating func choose(_ w: LiveWay) { liveWays[url] = w.rawValue }
}

extension AppModel {
    /// Both ways can run, so there is something to choose (invariant 2).
    var liveWayOffered: Bool { talker() != nil && caps.loop }
}

/// Which way a Live session runs, and the moves between them: a pick of the person moves the same chat at once; an end that realtime came
/// to by itself moves it to the loop and leaves the kept choice alone.
@Observable final class LiveDrive {
    /// The way that runs now, nil before and after.
    private(set) var now: LiveWay?
    @ObservationIgnored private let chosen: () -> LiveWay
    @ObservationIgnored private let keep: (LiveWay) -> Void
    @ObservationIgnored private var current: Task<RealtimeVoice.End?, Never>?
    @ObservationIgnored private var moved = false
    @ObservationIgnored private var restarted: String?

    init(chosen: @escaping () -> LiveWay, keep: @escaping (LiveWay) -> Void) { self.chosen = chosen; self.keep = keep }

    /// Kept for the server. A way other than the one that runs moves the session to it.
    func pick(_ w: LiveWay) {
        keep(w)
        guard let n = now, n != w, !moved else { return }
        moved = true; current?.cancel()
    }

    /// Restarts an open realtime session cleanly so a newly picked Live voice model takes effect at once.
    func restart(_ line: String? = nil) {
        guard now == .anytime, !moved else { return }
        restarted = line; moved = true; current?.cancel()
    }

    /// Runs until it is cancelled. `route` is the realtime model that may run now. Returns the line of a realtime end where the loop cannot
    /// take over, else nil. `told` gets the line of a move.
    /// `refused` says why the way the person chose cannot run now, nil where there is nothing to say.
    func run(route: @escaping () -> ServerModel?, refused: @escaping () -> String? = { nil }, turnsCan: @escaping () -> Bool, anytime: @escaping (ServerModel) async -> RealtimeVoice.End,
             turns: @escaping () async -> Void, told: @escaping (String) -> Void) async -> String? {
        // Realtime ended by itself: the loop runs until the person picks again.
        var broken = false, was: LiveWay?
        defer { now = nil; current = nil }
        while !Task.isCancelled {
            let wanted = !broken && chosen() == .anytime, m = wanted ? route() : nil
            if wanted, m == nil, let line = refused() { told(line) }
            let way: LiveWay = m == nil ? .turns : .anytime
            if let was, was != way { told(way.now) }
            was = nil; now = way; moved = false
            let inner = Task { () -> RealtimeVoice.End? in if let m { return await anytime(m) } else { await turns(); return nil } }
            current = inner
            let end = await withTaskCancellationHandler { await inner.value } onCancel: { inner.cancel() }
            current = nil
            if Task.isCancelled { return nil }
            if moved {
                broken = false
                if let line = restarted { restarted = nil; was = nil; told(line) } else { was = way }
                continue
            }
            guard case .fallback(let line)? = end else { return nil }
            if !turnsCan() { return line }
            told(line); broken = true
        }
        return nil
    }
}
