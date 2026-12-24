import Foundation

/// The line to one connected computer. It throws when it cannot be reached, and gives nil when its answer cannot be read.
nonisolated protocol ComputerLine: Sendable {
    func hello() async throws -> ComputerHello?
    func state(_ contract: Int) async throws -> ComputerState?
    func call(_ contract: Int, _ call: ComputerCall) async throws -> ComputerCallResult?
}

/// What was left open at the end of the last connection: the ends of works that are not whole on the phone, and a `seen` that the computer has
/// not confirmed. Without a connected computer it asks nobody. It reads and writes files, so it stays away from the main actor.
nonisolated enum ComputerCatchUp {
    static func start() {
        guard ComputerSwitch.on else { return }
        Task { try? await run(.shared, now: { Int(Date().timeIntervalSince1970) }, line: { ComputerBuild.line($0, $1) }) }
    }

    @concurrent static func run(_ store: ComputerStore, now: @escaping @Sendable () -> Int, line: @Sendable (ComputerId, String) -> (any ComputerLine)?) async throws {
        try store.tidy(now: now())
        for known in try store.book.computers where (!known.ends.isEmpty || known.seen > known.confirmed) && known.access == .in {
            guard case .text(let key) = try store.key(known.id), let line = line(known.id, key) else { continue }
            do { try await of(known, store, now, line) } catch is URLError {} catch is PairingIsOver {}
        }
    }

    private static func of(_ known: KnownComputer, _ store: ComputerStore, _ now: @escaping @Sendable () -> Int, _ line: any ComputerLine) async throws {
        let id = known.id
        func change(_ f: (inout ComputerBook) -> Void) throws -> KnownComputer {
            guard let new = try store.change(id, known.pairing, { f(&$0); return $0[id] }) else { throw PairingIsOver() }
            return new
        }
        guard let hello = try await line.hello(), hello.computer == id else { return }
        var last = try change { $0.hears(id, hello, now: now()) }
        guard hello.standing == .in, case .use(let contract) = ContractRules.common(phone: ContractRules.speaks, computer: hello.contract) else { return }
        let ends = WorkEnds(works: store.works(id, known.pairing), now: now, state: { try await line.state(contract)?.works }) { work, after in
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
        if seen > last.confirmed, try await line.call(contract, .seen(.init(news: Int64(seen)))) == .done { _ = try change { $0.confirmed(id, seen: seen) } }
    }
}
