import Foundation

/// The line to one connected computer. It throws when it cannot be reached, and gives nil when its answer cannot be read.
nonisolated protocol ComputerLine: Sendable {
    func hello() async throws -> ComputerHello?
    func state(_ contract: Int) async throws -> ComputerState?
    /// The same `id` again is the same call.
    func call(_ contract: Int, _ call: ComputerCall, id: String) async throws -> ComputerCallResult?
    /// The bytes of a parcel, beginning at `from`, each piece as it comes. It throws when the line breaks in the middle, and what `take` throws.
    /// False when the computer does not have the parcel any more, and nil when it cannot be read or this line has no files.
    func parcel(_ contract: Int, _ parcel: ComputerId, from: Int64, take: @escaping @MainActor (Data) async throws -> Void) async throws -> Bool?
    /// The phone has the parcel, so the computer may let it go.
    func have(_ contract: Int, _ parcel: ComputerId) async throws
}

nonisolated extension ComputerLine {
    func call(_ contract: Int, _ call: ComputerCall) async throws -> ComputerCallResult? { try await self.call(contract, call, id: RequestId.new()) }
    func parcel(_ contract: Int, _ parcel: ComputerId, from: Int64, take: @escaping @MainActor (Data) async throws -> Void) async throws -> Bool? { nil }
    func have(_ contract: Int, _ parcel: ComputerId) async throws {}
}

/// What was left open at the end of the last connection: the ends of works that are not whole on the phone, and a `seen` that the computer has
/// not confirmed. Without a connected computer it asks nobody. It reads and writes files, so it stays away from the main actor.
nonisolated enum ComputerCatchUp {
    static func start() {
        guard ComputerSwitch.on else { return }
        ComputerPart.clear()
        Task { try? await run(.shared, now: { Int(Date().timeIntervalSince1970) }, line: { ComputerBuild.line($0, $1) }) }
    }

    @concurrent static func run(_ store: ComputerStore, now: @escaping @Sendable () -> Int, line: @Sendable (ComputerId, String) -> (any ComputerLine)?) async throws {
        try store.tidy(now: now())
        for known in try store.book.computers where (!known.ends.isEmpty || known.seen > known.confirmed) && known.access == .in {
            guard case .text(let key) = try store.key(known.id), let line = line(known.id, key) else { continue }
            do { try await of(known, store, now, line) } catch is URLError {} catch is PairingIsOver {}
            catch is ComputerNotVerified {} catch is ComputerRevoked {} catch is ComputerTooMuch {}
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
