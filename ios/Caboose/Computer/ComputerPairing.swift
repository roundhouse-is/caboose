import Foundation

/// What the square on a computer says. Everything after the # is for the `ComputerMeeting` and is not looked into here, but for its number.
/// Before the # stands the way in, `w`. It is looked at first, because a newer way can have another code behind the #.
nonisolated enum ConnectCode {
    enum Read: String, Sendable {
        case fits = "Fits"
        /// Of a newer Caboose.
        case newer = "Newer"
        /// The code of something else.
        case other = "Other"
    }

    /// The way in that this app knows. The computer counts it up when an older phone cannot follow. A missing one is the first.
    private static let wayIn = 1

    static func read(_ text: String) -> Read {
        guard text.count <= 4096, let link = URLComponents(string: text.trimmingCharacters(in: .whitespacesAndNewlines)), link.scheme == "https" else { return .other }
        var path = link.percentEncodedPath
        while path.hasSuffix("/") { path.removeLast() }
        guard path.hasSuffix("/connect") else { return .other }
        let way = (link.percentEncodedQuery ?? "").split(separator: "&").filter { $0.split(separator: "=", omittingEmptySubsequences: false).first == "w" }
        guard way.allSatisfy({ $0 == "w=\(wayIn)" }) else { return .newer }
        guard let first = link.percentEncodedFragment?.split(separator: "&", omittingEmptySubsequences: false).first, first.hasPrefix("v="),
              let number = Int(first.dropFirst(2)) else { return .other }
        return number == 1 ? .fits : number > 1 ? .newer : .other
    }
}

/// The one that answered could not show that it is the computer of the code: a stranger, or a clock that is wrong by more than 5 minutes. The
/// line cannot tell which, and it says nothing about a removal.
nonisolated struct ComputerNotVerified: Error {}
/// The computer has ended the connection for good, so the key of this phone opens nothing any more.
nonisolated struct ComputerRevoked: Error {}
/// Too much was sent at once. The line waits and tries again. It says nothing about a removal.
nonisolated struct ComputerTooMuch: Error {}
/// It answered, and that cannot be read.
nonisolated struct ComputerUnreadable: Error {}
/// It did not give a file, and said why.
nonisolated struct ComputerRefused: Error { let refusal: Refusal }
/// The line said `why` before anything of a question went out, so nobody can have it.
nonisolated struct ComputerNeverLeft: Error { let why: any Error }
/// Whoever answers at the computer said no in its own words, and nothing here reads them.
nonisolated struct ComputerServiceFault: Error { let status: Int, body: String }
/// What the phone wanted to send has more bytes than a computer takes. Nothing was sent.
nonisolated struct ComputerTooLarge: Error {}

/// Why a pairing came to nothing.
nonisolated enum NotConnected: String, CaseIterable, Sendable {
    case usedByAnother = "UsedByAnother", codeOver = "CodeOver", noSuchComputer = "NoSuchComputer", notChecked = "NotChecked", saidNo = "SaidNo", notLetIn = "NotLetIn", tooManyTries = "TooManyTries"
    case updatePhone = "UpdatePhone", updateComputer = "UpdateComputer", lost = "Lost", notKept = "NotKept", other = "Other"
    /// After the words and without a clear answer: somebody else may have been faster.
    case brokeOff = "BrokeOff"

    /// No code helps before one of the two is updated.
    var newCodeHelps: Bool { self != .updatePhone && self != .updateComputer }
}

/// The way from a scanned code to a computer. It takes the key of the computer from the code and breaks off by itself at any other, so nobody
/// is asked here whether it is the right one.
nonisolated protocol ComputerMeeting: Sendable {
    /// The pairing has gone through when this is `.met`, so the words are never there before. It throws when it broke off.
    func meet(_ code: String) async throws -> ComputerMet
}
nonisolated enum ComputerMet: Sendable {
    case met(Met)
    case not(NotConnected)

    struct Met: Sendable {
        let id: ComputerId
        /// That of this phone, for this computer alone.
        let key: String
        let name: String?, words: [String]
        /// The computer's own public key, from the code.
        var computerKey: String?
        /// Returns once somebody there has said yes or no, and nil when that cannot be read.
        let said: @Sendable () async throws -> ComputerHello?
    }
}

/// In place of a camera and of a person at the computer, for a phone that has neither. Only a debug build has one.
protocol ComputerStandIn {
    var code: String { get }
    /// Nil when the camera is there.
    var camera: ComputerCamera.May? { get }
    func yes()
}

/// One page of connecting, from the code to "Connected" or "Not connected". Nothing is written down before the yes, so what broke off begins
/// anew. The Android app has the same steps.
@Observable final class ComputerPairing {
    enum Step: Equatable {
        /// `other`: the camera saw a code, and it is not that of a computer.
        case hold(other: Bool)
        case asking
        /// `replaces` is the name of this same computer when the phone is connected to it already.
        case words(name: String?, [String], replaces: String?)
        /// `old` is the one that the person wanted to connect again, when this is another one. It is still there, and only the person takes it away.
        case connected(ComputerId, name: String?, old: ComputerId? = nil)
        case not(NotConnected)
    }

    private(set) var step = Step.hold(other: false)
    private let store: ComputerStore, meeting: any ComputerMeeting, line: (ComputerId, String) -> (any ComputerLine)?, now: () -> Int
    /// The longest word that is shown.
    static let word = 24

    /// The computer that the person connects again.
    @ObservationIgnored private let before: ComputerId?
    /// Told as soon as a computer is connected, whatever the person does then.
    @ObservationIgnored private let joined: (ComputerId) -> Void

    /// The longest that the computer may take to answer the code, see `ComputerBound`. The yes there takes as long as it takes.
    @ObservationIgnored private let bound: Duration

    init(_ store: ComputerStore, _ meeting: any ComputerMeeting, line: @escaping (ComputerId, String) -> (any ComputerLine)?, now: @escaping () -> Int, again before: ComputerId? = nil, bound: Duration = ComputerBound.answer, joined: @escaping (ComputerId) -> Void = { _ in }) {
        self.store = store; self.meeting = meeting; self.line = line; self.now = now; self.before = before; self.bound = bound; self.joined = joined
    }

    /// A code works once, so there is no way back to an old one.
    func again() { if case .not = step { step = .hold(other: false) } }

    /// Cancelled when the page is left: then it is over here, and the computer hears of it.
    func run(_ code: String) async {
        // The computer would tell the person that another phone has used its code.
        guard case .hold = step, !store.isUsed(code) else { return }
        switch ConnectCode.read(code) {
        case .other: step = .hold(other: true); return
        case .newer: step = .not(.updatePhone); return
        case .fits: step = .asking
        }
        var open: ComputerMet.Met?
        do {
            switch try await ComputerBound.within(bound, { [meeting] in try await meeting.meet(code) }) {
            case .not(let why): step = .not(why)
            case .met(let met): open = met; store.uses(code); if try await go(met) { open = nil }
            }
        } catch { step = .not(why(error)) }
        if let open { giveUp(open) }
    }
    private func why(_ error: any Error) -> NotConnected {
        if error is ComputerRevoked { return .notLetIn }
        if case .words = step { return .brokeOff }
        return error is ComputerNotVerified ? .notChecked : error is ComputerTooMuch ? .other : .lost
    }

    /// True when there is nothing to give up any more.
    private func go(_ met: ComputerMet.Met) async throws -> Bool {
        func not(_ why: NotConnected) -> Bool { step = .not(why); return false }
        // Left while the computer was asked.
        try Task.checkCancellation()
        let words = met.words.map { ComputerText.clean($0, Self.word) }.filter { !$0.isEmpty }
        guard words.count == 3, RequestId.fits(met.id) else { return not(.other) }
        let pairing: String, book: ComputerBook
        do { pairing = try store.meets(met.id, key: met.key, typed: false, computerKey: met.computerKey); book = try store.book } catch { return not(error is AnotherComputer ? .other : .notKept) }
        let old = book.met.contains { $0.pairing == pairing && $0.replaces } ? book[met.id] : nil
        step = .words(name: met.name.map { ComputerText.clean($0, ComputerText.name) }, words, replaces: old.map { ComputerWords.name($0.name) })
        let hello = try await met.said()
        try Task.checkCancellation()
        guard let hello else { return not(.brokeOff) }
        if case .update(let who) = ContractRules.common(phone: ContractRules.speaks, computer: hello.contract) { return not(who == .updatePhone ? .updatePhone : .updateComputer) }
        do { try store.connected(met.id, pairing, hello, now: now()) } catch { return not(.notKept) }
        guard let new = try? store.book[met.id], new.pairing == pairing else {
            // Only the computer can say no. An answer that this phone does not take, such as one under another name, is a fault.
            guard hello.computer == met.id, case .unknown = hello.standing else { return not(.other) }
            step = .not(.saidNo)
            return true
        }
        step = .connected(new.id, name: new.name, old: before.flatMap { $0 != new.id && (try? store.book[$0]) != nil ? $0 : nil })
        joined(new.id)
        return true
    }

    /// The one of before stays, when there was one.
    private func giveUp(_ met: ComputerMet.Met) {
        try? store.unmet(met.id)
        guard let line = line(met.id, met.key) else { return }
        Task { [most = min(bound, ComputerBound.goodbye)] in
            _ = try? await ComputerBound.within(most) { try await line.call(ContractRules.speaks.newest, .disconnect) }
            line.close()
        }
    }
}
