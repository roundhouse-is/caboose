import Foundation

/// What a question is for, as the computer calls it. It puts the person first when several wait.
nonisolated enum AskFor: String, CaseIterable, Sendable {
    case question
    /// Something at the side, such as the name of a chat. Too late it is worth nothing.
    case small
    /// Work that nobody looks at.
    case task
    /// Only so that the computer has read the beginning before the person asks.
    case warm
    /// The answer goes on when the line breaks, and waits for this phone.
    var kept: Bool { self == .question || self == .task }
}

/// The line to one connected computer. It throws when it cannot be reached, and gives nil when its answer cannot be read.
nonisolated protocol ComputerLine: Sendable {
    func hello() async throws -> ComputerHello?
    func state(_ contract: Int) async throws -> ComputerState?
    /// The same `id` again is the same call.
    func call(_ contract: Int, _ call: ComputerCall, id: String) async throws -> ComputerCallResult?
    /// The bytes of a parcel, beginning at `from`, each piece as it comes. It throws when the line breaks in the middle, and what `take` throws.
    /// False when the computer does not have the parcel any more, and nil when it cannot be read or this line has no files.
    func parcel(_ contract: Int, _ parcel: ComputerId, from: Int64, take: @escaping @MainActor (Data) async throws -> Void) async throws -> Bool?
    /// The question `id`, or without a `body` the rest of its answer beginning at `from`, each piece as it comes. True when that was all of it. It
    /// throws when the line breaks in the middle, `ComputerRefused` when the computer says why there is no more, and `ComputerServiceFault`. Nil when it cannot be read or
    /// this line has no questions.
    func question(_ contract: Int, _ id: ComputerId, _ body: String?, from: Int, for use: AskFor, take: @escaping @MainActor (Data) async throws -> Void) async throws -> Bool?
    /// The phone has all of the answer, or the person wants no more of it.
    func lets(_ contract: Int, _ question: ComputerId) async throws
    /// The phone has the parcel, so the computer may let it go.
    func have(_ contract: Int, _ parcel: ComputerId) async throws
    /// Nobody asks over it any more: its key opens nothing, or this phone has let it go.
    func close()
}

nonisolated extension ComputerLine {
    func call(_ contract: Int, _ call: ComputerCall) async throws -> ComputerCallResult? { try await self.call(contract, call, id: RequestId.new()) }
    func parcel(_ contract: Int, _ parcel: ComputerId, from: Int64, take: @escaping @MainActor (Data) async throws -> Void) async throws -> Bool? { nil }
    func question(_ contract: Int, _ id: ComputerId, _ body: String?, from: Int, for use: AskFor, take: @escaping @MainActor (Data) async throws -> Void) async throws -> Bool? { nil }
    func lets(_ contract: Int, _ question: ComputerId) async throws {}
    func have(_ contract: Int, _ parcel: ComputerId) async throws {}
    func close() {}
}

/// How long the phone waits for a computer. Only a failure needs it, so that an answer that never comes holds nothing up.
nonisolated enum ComputerBound {
    static let answer = Duration.seconds(30)
    /// So many times as long for a file. The computer reads all of it before it answers, and nobody knows how fast its disk is. A line that is
    /// lost ends by its own signs of life long before that, so this is only for a computer that never answers.
    static let reads = 60
    /// The answer to `call` may take so long. Undo moves each file back before it answers, and a browser may need a while for a page.
    static func of(_ call: ComputerCall) -> Duration {
        switch call {
        case .open, .take, .undo: answer * reads
        case .openWebsite, .followLink, .actOnPage, .lookAtPage, .goBack: answer * 4
        default: answer
        }
    }
    /// What the contract says of an answer that nobody has taken up.
    static let kept = Duration.seconds(30 * 60)
    /// What this phone says when it goes. The computer can do without it.
    static let goodbye = Duration.seconds(10)
    /// A computer tells a phone that is out nothing, also not that somebody put it back. So an open page asks again after this.
    static let out = Duration.seconds(3)

    /// What `ask` gives. An answer that takes longer than `most` is a line that broke.
    static func within<T: Sendable>(_ most: Duration, _ ask: @escaping @Sendable () async throws -> T) async throws -> T {
        let work = Task { try await ask() }
        let late = Task { try await Task.sleep(for: most); work.cancel() }
        defer { late.cancel() }
        do { return try await withTaskCancellationHandler { try await work.value } onCancel: { work.cancel() } }
        catch is CancellationError where !Task.isCancelled { throw URLError(.timedOut) }
    }
}

/// What was left open at the end of the last connection: the ends of works that are not whole on the phone, and a `seen` that the computer has
/// not confirmed. Without a connected computer it asks nobody. It reads and writes files, so it stays away from the main actor.
nonisolated enum ComputerCatchUp {
    static func start() {
        guard ComputerSwitch.on else { return }
        ComputerPart.clear()
        Task { try? await run(.shared, now: { Int(Date().timeIntervalSince1970) }, line: { ComputerBuild.line($0, $1) }) }
    }

    /// One that never answers does not keep the next one waiting.
    private struct Bounded: ComputerLine {
        let line: any ComputerLine, bound: Duration
        func hello() async throws -> ComputerHello? { try await ComputerBound.within(bound) { try await line.hello() } }
        func state(_ contract: Int) async throws -> ComputerState? { try await ComputerBound.within(bound) { try await line.state(contract) } }
        func call(_ contract: Int, _ call: ComputerCall, id: String) async throws -> ComputerCallResult? { try await ComputerBound.within(bound) { try await line.call(contract, call, id: id) } }
    }

    @concurrent static func run(_ store: ComputerStore, now: @escaping @Sendable () -> Int, bound: Duration = ComputerBound.answer, line: @Sendable (ComputerId, String) -> (any ComputerLine)?) async throws {
        try store.tidy(now: now())
        for known in try store.book.computers where (!known.ends.isEmpty || known.seen > known.confirmed) && known.access == .in {
            guard case .text(let key) = try store.key(known.id), let line = line(known.id, key) else { continue }
            do { try await of(known, store, now, Bounded(line: line, bound: bound)) } catch is URLError {} catch is PairingIsOver {}
            catch is ComputerNotVerified {} catch is ComputerRevoked {} catch is ComputerTooMuch {} catch is ComputerUnreadable {} catch is ComputerTooLarge {} catch is ComputerRefused {}
        }
    }

    private static func of(_ known: KnownComputer, _ store: ComputerStore, _ now: @escaping @Sendable () -> Int, _ line: any ComputerLine) async throws {
        let id = known.id
        guard let hello = try await line.hello(), hello.computer == id else { return }
        try store.change(id, known.pairing) { $0.hears(id, hello, now: now()) }
        guard hello.standing == .in, case .use(let contract) = ContractRules.common(phone: ContractRules.speaks, computer: hello.contract) else { return }
        _ = try await settle(store, id, known.pairing, contract, line, now)
    }

    /// Brings every open end onto the phone, and then tells the computer what was seen. True when it has confirmed more than before: so many
    /// ended works are gone there.
    @concurrent static func settle(_ store: ComputerStore, _ id: ComputerId, _ pairing: String, _ contract: Int, _ line: any ComputerLine, _ now: @escaping @Sendable () -> Int) async throws -> Bool {
        func change(_ f: (inout ComputerBook) -> Void) throws -> KnownComputer {
            guard let new = try store.change(id, pairing, { f(&$0); return $0[id] }) else { throw PairingIsOver() }
            return new
        }
        var last = try change { _ in }
        // The state has every ended work, so one is enough for all of them.
        var works: [ComputerWork]?
        let ends = WorkEnds(works: store.works(id, pairing), now: now, state: { if works == nil { works = try await line.state(contract)?.works }; return works }) { work, after in
            try await line.call(contract, .showList(.init(work: work, after: after)))
        }
        var done = Set<ComputerId>()
        for work in last.ends.sorted(by: { $0.key < $1.key }).map(\.value.work) where done.insert(work).inserted {
            switch try await ends.fetch(work, nil) {
            case .here: last = try change { $0.stored(id, work: work) }
            case .notKnown: last = try change { $0.missing(id, work: work, now: now()) }
            case .notYet: break
            }
        }
        let seen = last.seen
        guard seen > last.confirmed, try await line.call(contract, .seen(.init(news: Int64(seen)))) == .done else { return false }
        _ = try change { $0.confirmed(id, seen: seen) }
        return true
    }
}
