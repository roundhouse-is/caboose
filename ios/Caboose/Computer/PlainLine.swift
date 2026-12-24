#if DEBUG
import Foundation

/// The line to a pretend computer: plain HTTP to the address of `ComputerBuild`. It has no lock, so only debug builds have it.
nonisolated struct PlainLine {
    let door: String

    /// Printing it does not show the key.
    struct Met: Decodable, Sendable, CustomStringConvertible, CustomReflectable {
        let computer: String, phone: Int, key: String, words: [String]
        var description: String { "Met(\(computer))" }
        var customMirror: Mirror { Mirror(self, children: ["computer": computer]) }
    }

    /// The computer did not take the code.
    struct Refused: Error { let refusal: Refusal? }

    /// Meets a computer with a typed code, as `ContractRules.typedCode` gives it. All later requests go to the same address with the key.
    func meet(_ code: String) async throws -> Met {
        guard let url = URL(string: door + "/plain/connect") else { throw URLError(.badURL) }
        var r = URLRequest(url: url)
        r.httpMethod = "POST"
        r.setValue("application/json", forHTTPHeaderField: "Content-Type")
        r.httpBody = Data(JSON.obj(("code", .string(code)), ("system", .string("iphone"))).encoded.utf8)
        let (data, response) = try await URLSession.shared.data(for: r)
        if (response as? HTTPURLResponse)?.statusCode == 200, let met = ContractReading.read(Met.self, String(decoding: data, as: UTF8.self)) { return met }
        throw Refused(refusal: Refusal.read(String(decoding: data, as: UTF8.self)))
    }

    /// The line of a phone that has a key from `meet`, and nil for every other key. That of a real computer never goes out without a lock.
    func with(_ key: String) -> (any ComputerLine)? {
        // As the pretend program makes them. The key of a real computer is a text in JSON.
        key.wholeMatch(of: /[0-9a-f]{64}/) == nil ? nil : Known(door: door, key: key)
    }

    private nonisolated struct Known: ComputerLine {
        let door: String, key: String

        private func ask(_ path: String, _ body: Data? = nil) async throws -> String {
            guard let url = URL(string: "\(door)/caboose/\(path)") else { throw URLError(.badURL) }
            var r = URLRequest(url: url)
            r.setValue("Bearer \(key)", forHTTPHeaderField: "Authorization")
            if let body { r.httpMethod = "POST"; r.httpBody = body; r.setValue("application/json", forHTTPHeaderField: "Content-Type") }
            return String(decoding: try await URLSession.shared.data(for: r).0, as: UTF8.self)
        }
        func hello() async throws -> ComputerHello? { ContractReading.read(ComputerHello.self, try await ask("hello")) }
        func state(_ contract: Int) async throws -> ComputerState? { ContractReading.read(ComputerState.self, try await ask("\(contract)/state")) }
        func call(_ contract: Int, _ call: ComputerCall, id: String) async throws -> ComputerCallResult? {
            let said = try await ask("\(contract)/call", JSONEncoder().encode(ComputerCalled(id: id, call: call)))
            return ContractReading.read(ComputerAnswered.self, said).flatMap { $0.id == id ? $0.result : nil }
        }
    }
}
#endif
