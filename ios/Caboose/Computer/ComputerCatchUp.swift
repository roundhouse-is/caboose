import Foundation

/// The line to one connected computer. It throws when it cannot be reached, and gives nil when its answer cannot be read.
nonisolated protocol ComputerLine: Sendable {
    func hello() async throws -> ComputerHello?
    func state(_ contract: Int) async throws -> ComputerState?
    func call(_ contract: Int, _ call: ComputerCall) async throws -> ComputerCallResult?
}

/// What the last run of the app left open: the ends of works that are not whole on the phone. Without a connected computer it asks nobody.
enum ComputerCatchUp {
    static func start() {
        guard ComputerSwitch.on else { return }
        Task { try? await run(.shared, now: { Int(Date().timeIntervalSince1970) }, line: ComputerBuild.line) }
    }

    static func run(_ store: ComputerStore, now: @escaping () -> Int, line: (ComputerId, String) -> (any ComputerLine)?) async throws {
        for known in try store.book.computers where !known.ends.isEmpty && known.access == .in {
            guard case .text(let key) = try store.key(known.id), let line = line(known.id, key) else { continue }
            do { try await of(known, store, now, line) } catch is URLError {}
        }
    }

    private static func of(_ known: KnownComputer, _ store: ComputerStore, _ now: @escaping () -> Int, _ line: any ComputerLine) async throws {
        let id = known.id
        guard let hello = try await line.hello(), hello.computer == id else { return }
        try store.change { $0.hears(id, hello, now: now()) }
        guard hello.standing == .in, case .use(let contract) = ContractRules.common(phone: ContractRules.speaks, computer: hello.contract) else { return }
        let ends = WorkEnds(keep: store.keep, computer: id, now: now, state: { try await line.state(contract)?.works }) { work, after in
            try await line.call(contract, .showList(.init(work: work, after: after)))
        }
        var done = Set<ComputerId>()
        for (_, work) in known.ends.sorted(by: { $0.key < $1.key }) where done.insert(work).inserted {
            if try await ends.fetch(work, nil) == .here { try store.change { $0.stored(id, work: work) } }
        }
        if let seen = try store.book[id]?.seen, seen > known.seen { _ = try await line.call(contract, .seen(.init(news: Int64(seen)))) }
    }
}
