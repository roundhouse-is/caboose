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
        if (response as? HTTPURLResponse)?.statusCode == 200, let met = try? JSONDecoder().decode(Met.self, from: data) { return met }
        throw Refused(refusal: Refusal.read(String(decoding: data, as: UTF8.self)))
    }
}
#endif
