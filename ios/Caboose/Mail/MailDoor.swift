import Foundation

/// The one way into a stored mailbox. Every job goes through it, so there is one sign-in at a time and one count of refusals.
///
/// A server can say no to a good password: too many connections, a lock for a time, a fault of its own. So the first no marks nothing and the
/// second try comes `second` later. Only when that is refused too, the person has to do something.
final class MailDoor {
    static let second = 30 * 60.0
    static let once = MailFault(.refusedOnce, "The mail server did not let Caboose in just now. Caboose tries again soon.")

    private var busy = false, waiting: [CheckedContinuation<Void, Never>] = []
    private(set) var tries = 0
    private var last: MailFault?, pause = 0.0, until = Date.distantPast

    func wait() async {
        guard busy else { busy = true; return }
        await withCheckedContinuation { waiting.append($0) }
    }
    func free() { if waiting.isEmpty { busy = false } else { waiting.removeFirst().resume() } }

    /// Why there is no try now: whoever waited here while another job was refused gets the same answer, and a server that is busy gets time.
    func shut(since seen: Int, now: Date) -> MailFault? { last.flatMap { tries != seen || now < until ? $0 : nil } }
    /// Also for a new password: what the old one met says nothing about it.
    func forget() { last = nil; pause = 0; until = .distantPast }
    func went(_ f: MailFault?, now: Date) {
        tries += 1
        guard let f else { return forget() }
        last = f
        // A server that is only away is asked again whenever a job wants it; one that answered or hung up gets time.
        if f.kind == .slow || f.kind == .other || f.kind == .cert { pause = min(max(pause * 2, 60), 15 * 60); until = now + pause } else { until = .distantPast }
    }
}

/// The two sides of a sign-in for a `MailServer`: `enter` waits for its turn and gives what to sign in with, `left` says how it went and gives the
/// fault as the person gets it.
nonisolated struct MailTurn: Sendable {
    let enter: @Sendable () async throws -> MailCredential, left: @Sendable (Error?) async -> Error?
}
