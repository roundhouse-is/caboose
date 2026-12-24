import Foundation

/// Starts works at one connected computer.
nonisolated struct WorkStarts: Sendable {
    let store: ComputerStore, computer: ComputerId, pairing: String, contract: Int, line: any ComputerLine, now: @Sendable () -> Int

    /// The computer keeps 20 ended works until this phone has seen their ends, and refuses another one until then. So the phone brings them
    /// here, says so and starts the same once more, by itself and once. It is still refused when the news of the ends were not shown or written
    /// down yet, or when one of them could not be fetched.
    @concurrent func start(_ start: ComputerStart) async throws -> ComputerCallResult? {
        let id = RequestId.new(), said = try await line.call(contract, .start(start), id: id)
        guard case .fault(let f) = said, f.why == .endsNotSeen, try await ComputerCatchUp.settle(store, computer, pairing, contract, line, now) else { return said }
        return try await line.call(contract, .start(start), id: id)
    }
}
