import Foundation

/// Who answers the next question to a computer. The Android app has the same rule, held by `computer/answers.json`.
nonisolated enum WhoAnswers: Equatable, Sendable {
    /// This service is on the internet, or nobody knows where, and the person has not said yes to it. No question goes there before that.
    /// `mayRefuse`: the computer takes a "Not this one".
    struct NotSeen: Equatable, Sendable { let service: ComputerService, mayRefuse: Bool }

    /// The question names this model, and never leaves the choice to the computer: that could be another one by the time it arrives.
    /// `quietly`: the question goes at once, and a quiet line says who this is.
    case known(model: String, quietly: NotSeen? = nil)
    case notSeen(NotSeen)
    case nobody
    /// The computer was not reached since the app started, so nobody here can say. A state is never kept, see `ComputerStore`.
    case notKnown

    static func of(_ known: KnownComputer) -> WhoAnswers {
        guard let state = known.state else { return .notKnown }
        let can = ComputerCan.read(state.can)
        guard can.contains(.chat) else { return .nobody }
        switch state.ai.answers {
        case .computer: return .known(model: "computer")
        case .service(let by):
            guard let service = state.services.first(where: { $0.service == by.service }) else { return .nobody }
            let model = "service/\(service.service)", not = NotSeen(service: service, mayRefuse: can.contains(.services))
            if known.services.contains(service.service) { return .known(model: model) }
            // At home it is the person's own, like the computer itself.
            switch service.runs {
            case .thisComputer, .homeNetwork: return .known(model: model, quietly: known.told.contains(service.service) ? nil : not)
            case .outside, nil: return .notSeen(not)
            }
        case .thisPhone, .nobody: return .nobody
        }
    }

    /// The computer itself or a service at home, so asking costs nothing.
    static func atHome(_ known: KnownComputer) -> Bool {
        guard let state = known.state, case .known = of(known) else { return false }
        switch state.ai.answers {
        case .computer: return true
        case .service(let by): return switch state.services.first(where: { $0.service == by.service })?.runs { case .thisComputer, .homeNetwork: true; default: false }
        case .thisPhone, .nobody: return false
        }
    }

    /// The services that this phone said no to. An earlier computer means something else by the same word, and does not say who added one.
    static func refused(_ state: ComputerState?) -> [ComputerService] {
        guard let state, ComputerCan.read(state.can).contains(.services) else { return [] }
        return state.services.filter { !$0.used && $0.addedAtComputer != nil }
    }
}

/// What came of one question, see `ComputerDesk.ask`.
enum Asked: Equatable {
    /// All of the answer is here.
    case whole
    /// It was not sent. The page shows the name first, see `ComputerWords.answers`.
    case notSeen(WhoAnswers.NotSeen)
    /// It was not sent, because nobody answers there.
    case nobody
    /// There is no answer, or not all of it. `refusal` is nil when the computer did not say why. `had`: somebody may have had the question, so
    /// only a person asks again. Without it nobody had it, and it can wait and go out later. `again`: a pause cut it off and nobody goes on with it.
    /// Who answered stands at home, so it can go out anew by itself when no word of an answer came.
    case not(ComputerDesk.Said, Refusal? = nil, had: Bool = false, again: Bool = false)
    /// Whoever answers there said no in its own words, such as to a chat that is too long.
    case fault(status: Int, body: String)
}

/// One question to a computer, from who answers to the last byte. It keeps one id however often it is sent, so nobody answers it twice. Nothing
/// here knows a page: `state` is what the computer said last, `anew` asks it, `send` sends the question, or asks for the rest of its answer
/// when it gets no question.
struct ComputerQuestion {
    /// What one try brought, and how it ended. `left` is false when nothing of it can have arrived.
    struct Sent {
        let bytes: Int, said: ComputerDesk.Said
        var refusal: Refusal?, fault: Asked?, left = true
        /// The line broke, for whatever reason, and the computer said nothing.
        var maybe: Bool { guard refusal == nil, fault == nil else { return false }; return switch said { case .notReached, .later: true; default: false } }
    }
    /// A computer that says each time that something changed is asked no more.
    private static let tries = 3

    let question: [JSON.Field]
    /// A `.task` waits here until the computer can be reached and the person has said yes where that is needed, because nobody looks.
    let use: AskFor
    let state: () -> KnownComputer?
    /// Says why it could not when there is still no state.
    let anew: () async -> ComputerDesk.Said
    /// Returns when somebody else may answer. False when there is nothing to wait for.
    let another: () async -> Bool
    /// Returns when a line that broke may be there again. False when it takes too long.
    let back: (Bool) async -> Bool
    let send: (_ body: String?, _ from: Int) async -> Sent

    func ask() async -> Asked {
        var away = ComputerDesk.Said.notReached
        if state()?.state == nil { away = await anew() }
        for _ in 0..<Self.tries {
            let model: String
            switch await who() { case .known(let m, _): model = m; case .notSeen(let by): return .notSeen(by); case .nobody: return .nobody; case .notKnown: return .not(away) }
            // The model keeps its place, so the beginning of a chat stays the same.
            let named = question.map { $0.key == "model" ? .init("model", .string(model)) : $0 } + (question.contains { $0.key == "model" } ? [] : [.init("model", .string(model))])
            let home = state().map(WhoAnswers.atHome) == true
            let first = await send(JSON.object(named).encoded, 0)
            guard first.left else { return .not(first.said) }
            // The computer has something under this id, or may have it. Only it can say, and it never sends an answer twice.
            let unclear = first.maybe || first.refusal != nil && first.bytes == 0 && first.refusal?.repeat != .takeState && first.refusal?.repeat != .sendAgain
            var last = first, got = first.bytes
            if unclear, use.kept {
                _ = try? await KeptAnswer.takeUp(got, back: back) { from in
                    last = await send(nil, from); got += last.bytes
                    return .init(bytes: last.bytes, end: last.said == .done ? .whole : last.maybe && !Task.isCancelled ? .brokeOff : .refused(last.refusal))
                }
            }
            if last.said == .done { return .whole }
            if let fault = last.fault { return fault }
            // What it said first says more than that there is nothing to take up.
            let over = last.refusal?.why == .notFound || last.refusal?.why == .expired, stays = first.refusal != nil && first.refusal?.repeat != .wait && over
            let why = stays ? first : last
            switch got == 0 ? last.refusal?.repeat : nil {
            case .takeState: _ = await anew()
            case .sendAgain: if stays { return .not(why.said, why.refusal, had: why.refusal?.why == .expired) }
            default: return .not(why.said, why.refusal, had: true, again: home && why.refusal?.why == .paused)
            }
        }
        return .not(.failed)
    }

    private func who() async -> WhoAnswers {
        while true {
            let by = state().map(WhoAnswers.of) ?? .notKnown
            switch by { case .notSeen, .notKnown: guard use == .task, !Task.isCancelled, await another() else { return by }; default: return by }
        }
    }
}
