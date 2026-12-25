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
    /// There is no answer, or not all of it. `refusal` is nil when the computer did not say why.
    case not(ComputerDesk.Said, Refusal? = nil)
}

/// One question to a computer, from who answers to the last byte. It keeps one id however often it is sent, so nobody answers it twice. Nothing
/// here knows a page: `state` is what the computer said last, `anew` asks it, `send` sends the question, or asks for the rest of its answer
/// when it gets no question.
struct ComputerQuestion {
    /// What one try brought, and how it ended.
    struct Sent {
        let bytes: Int, said: ComputerDesk.Said
        var refusal: Refusal?
        var broke: Bool { said == .notReached && refusal == nil }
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
    let send: (_ body: String?, _ from: Int) async -> Sent

    func ask() async -> Asked {
        var away = ComputerDesk.Said.notReached
        if state()?.state == nil { away = await anew() }
        for _ in 0..<Self.tries {
            let model: String
            switch await who() { case .known(let m, _): model = m; case .notSeen(let by): return .notSeen(by); case .nobody: return .nobody; case .notKnown: return .not(away) }
            var last = await send(JSON.object(question.filter { $0.key != "model" } + [.init("model", .string(model))]).encoded, 0)
            var got = last.bytes
            // The line broke off, or an earlier try did arrive: the answer goes on there without this phone.
            if last.broke || last.refusal?.repeat == .wait {
                _ = try? await KeptAnswer.takeUp(got) { from in
                    last = await send(nil, from); got += last.bytes
                    return .init(bytes: last.bytes, end: last.said == .done ? .whole : last.broke ? .brokeOff : .refused(last.refusal))
                }
            }
            if last.said == .done { return .whole }
            switch got == 0 ? last.refusal?.repeat : nil {
            case .takeState: _ = await anew()
            case .sendAgain: continue
            default: return .not(last.said, last.refusal)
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
