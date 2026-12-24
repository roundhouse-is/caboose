import Foundation

/// Whether this phone still has the key of a computer.
nonisolated enum KeyIs: Sendable {
    case there, gone
    /// Not readable now, but maybe a moment later.
    case notNow
}

/// How things stand with one computer. It decides the line above the composer, the value in Settings and whether a question goes out.
/// The Android app has the same table, held by `computer/standing.json`. Times are seconds since 1970.
nonisolated enum Standing: Equatable, Sendable {
    case noNetwork
    /// `until` is the last moment at which somebody at the computer can put this phone back, nil when that is over.
    case removed(until: Int?)
    case visitOver
    /// Nobody at the computer has said yes to this phone.
    case waiting
    /// Caboose was closed there, or taken off the computer for good.
    case off(uninstalled: Bool)
    /// The key of this phone is gone for good. Only a new pairing helps.
    case connectAgain
    /// The key does not open just now.
    case keyShut
    /// Without `until` nobody knows when it goes on.
    case paused(until: Int?)
    case away(since: Int)
    case noAi
    case gettingReady(seconds: Int?)
    case noRoom
    /// Somebody there switched off every AI that could answer this phone. Nothing is broken, and what else the computer does goes on.
    case switchedOff
    /// `before` questions come before this one.
    case busy(before: Int, seconds: Int?)
    case ready

    /// What becomes of a question that is asked now.
    enum Question: String, Sendable {
        case goesOut
        case waits
        /// It waits, or goes to the stand-in after the person has said yes to that once.
        case waitsOrStandIn
        /// The phone's own AI answers. Without one it waits.
        case ownAi
        /// The phone's own AI answers. Without one the question is not sent and not kept, because only a person can bring this computer back.
        case ownAiOrNone
    }

    /// What becomes of a question that was kept before it stood like this.
    enum Kept: String, Sendable {
        case goesOut, stays
        /// Before what is typed there, and only then it is kept no longer. The person sends it anew.
        case backInTheBox
    }

    var kept: Kept {
        switch question {
        case .goesOut: .goesOut
        case .waits, .waitsOrStandIn, .ownAi: .stays
        case .ownAiOrNone: .backInTheBox
        }
    }

    var question: Question {
        switch self {
        case .gettingReady, .busy, .ready: .goesOut
        case .removed, .visitOver, .waiting, .off(uninstalled: true), .connectAgain: .ownAiOrNone
        case .noNetwork, .off, .keyShut, .paused: .waits
        case .away: .waitsOrStandIn
        case .noAi, .noRoom, .switchedOff: .ownAi
        }
    }

    /// The first that fits wins. `turn` is that of the question on the screen, as long as nothing of its answer has come.
    static func of(_ computer: KnownComputer, network: Bool, connected: Bool, turn: ComputerTurn?, key: KeyIs, now: Int) -> Standing {
        if !network { return .noNetwork }
        switch computer.access {
        case .removed(let r): return .removed(until: ahead(Int(r.until), now))
        case .unknown: return .removed(until: nil)
        case .visitOver: return .visitOver
        case .waiting: return .waiting
        case .in: break
        }
        let forAll = computer.state?.computer.paused, forMe = computer.state?.you.paused == true
        let ends = forAll?.until.flatMap { ahead(Int($0), now) }
        // A pause for this phone has no end, so the end of the other one does not bring the answer.
        let paused = Standing.paused(until: forMe ? nil : ends)
        if computer.goodbye == .uninstalled { return .off(uninstalled: true) }
        switch key {
        case .gone: return .connectAgain
        case .notNow: return .keyShut
        case .there: break
        }
        if computer.goodbye != nil { return .off(uninstalled: false) }
        if !connected { return ends != nil ? paused : .away(since: computer.contact) }
        if forAll != nil || forMe { return paused }
        // The one that would answer is the computer's own, and somebody there switched it off.
        let itsOwnIsOff = computer.state?.ai.computer_switched_off == true && computer.state?.ai.answers == .computer
        switch computer.state?.ai.state {
        case .ready where itsOwnIsOff, .gettingReady where itsOwnIsOff: return .switchedOff
        case .notTurnedOn, .tooSmall, .nobody: return .noAi
        case .gettingReady(let g): return .gettingReady(seconds: g.seconds)
        case .noRoom: return .noRoom
        case .switchedOff: return .switchedOff
        case .ready, nil: break
        }
        return turn.map { .busy(before: $0.place, seconds: $0.seconds) } ?? .ready
    }

    private static func ahead(_ until: Int, _ now: Int) -> Int? { until > now ? until : nil }
}
