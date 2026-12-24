import Foundation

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
    /// Without `until` nobody knows when it goes on.
    case paused(until: Int?)
    case away(since: Int)
    case noAi
    case gettingReady(seconds: Int?)
    case noRoom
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
    }

    var question: Question {
        switch self {
        case .gettingReady, .busy, .ready: .goesOut
        case .noNetwork, .off, .paused: .waits
        case .away: .waitsOrStandIn
        case .removed, .visitOver, .waiting, .noAi, .noRoom: .ownAi
        }
    }

    /// The first that fits wins. `turn` is that of the question on the screen, as long as nothing of its answer has come.
    static func of(_ computer: KnownComputer, network: Bool, connected: Bool, turn: ComputerTurn?, now: Int) -> Standing {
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
        if let goodbye = computer.goodbye { return .off(uninstalled: goodbye == .uninstalled) }
        if !connected { return ends != nil ? paused : .away(since: computer.contact) }
        if forAll != nil || forMe { return paused }
        switch computer.state?.ai.state {
        case .notTurnedOn, .tooSmall, .nobody: return .noAi
        case .gettingReady(let g): return .gettingReady(seconds: g.seconds)
        case .noRoom: return .noRoom
        case .ready, nil: break
        }
        return turn.map { .busy(before: $0.place, seconds: $0.seconds) } ?? .ready
    }

    private static func ahead(_ until: Int, _ now: Int) -> Int? { until > now ? until : nil }
}
