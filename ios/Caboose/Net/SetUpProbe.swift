import Foundation

/// Whether an address answers as a service Caboose can use, from one look of the MCP client at it.
enum SetUpProbe {
    nonisolated enum Result: Equatable, Sendable {
        case ready(name: String, about: String, tools: Int)
        case signIn(name: String)
        /// The service speaks only a newer protocol than this Caboose.
        case newer(name: String)
        case none
    }
    /// A service that is there answers in seconds; this bounds one that is not.
    nonisolated static let seconds = 20.0

    static func probe(url: String) async -> Result {
        let host = SetUpLink.name(title: "", name: "", url: url)
        do {
            let c = MCPClient(url: url)
            let look = try await patiently(seconds, Task { () async throws -> (MCPProbe, Int) in
                let p = try await c.probe()
                // The probe lists the tools to see that they come; the count is for the card.
                return (p, p.signIn ? 0 : try await c.tools().count)
            })
            if look.0.signIn { return .signIn(name: host) }
            let info = c.said?["serverInfo"]
            let name = SetUpLink.name(title: info?["title"]?.text ?? "", name: info?["name"]?.text ?? "", url: url)
            return .ready(name: name, about: SetUpLink.about(description: info?["description"]?.text ?? "", instructions: c.said?["instructions"]?.text ?? ""), tools: look.1)
        } catch let f as MCPFault where f.message == MCPClient.newer {
            return .newer(name: host)
        } catch { return .none }
    }
}
