import Foundation

/// The tool lists of the connected servers, shared by every chat and screen, so that "Look for new tools" and Sign out reach a chat that is open.
///
/// The tool block is at the head of the prompt, so for an open chat it changes only when the user acts. A chat keeps the list each server
/// gave it until `forget` is called for the server. Once the model server has read a prompt of the chat (`sent`), that also holds for a
/// server that gave nothing.
@Observable final class ServerTools {
    private(set) var lists: [UUID: [MCPTool]] = [:]
    private(set) var asking: [UUID: Task<[MCPTool], Error>] = [:]
    @ObservationIgnored private var clients: [UUID: MCPClient] = [:]
    @ObservationIgnored private var failed: [UUID: Date] = [:]
    /// How often the user has acted on a server.
    @ObservationIgnored private var acts: [UUID: Int] = [:]
    @ObservationIgnored private var sentChats = Set<String>()
    private struct Place: Hashable { let chat: String, server: UUID }
    @ObservationIgnored private var carried: [Place: (act: Int, list: [MCPTool])] = [:]

    /// The servers that a chat could not be given just now, because their key or sign-in does not open.
    @ObservationIgnored private var shut = Set<Place>()

    private let connect: (Connection) -> MCPClient
    /// Told of each listing: nil when it worked.
    private let report: (Connection, Error?) -> Void
    /// Whether the client of a server is good for the next time too. One that was made while its key did not open is not.
    private let keeps: (Connection) -> Bool
    /// How long a message waits for the servers, which are asked together, and how long one that failed is left alone.
    private let most: Double, rest: Double, now: () -> Date
    /// Told of a server that the user acted on.
    var acted: (UUID) -> Void = { _ in }

    init(wait: Double = 8, rest: Double = 120, now: @escaping () -> Date = { .now }, connect: @escaping (Connection) -> MCPClient, report: @escaping (Connection, Error?) -> Void, keeps: @escaping (Connection) -> Bool = { _ in true }) {
        most = wait; self.rest = rest; self.now = now; self.connect = connect; self.report = report; self.keeps = keeps
    }

    func client(_ c: Connection) -> MCPClient {
        if let had = clients[c.id] { return had }
        let new = connect(c)
        if keeps(c) { clients[c.id] = new }
        return new
    }

    /// The user changed, refreshed or signed out of this server: the next message of every chat sees it as it then is.
    func forget(_ id: UUID) {
        acted(id)
        acts[id, default: 0] += 1
        asking[id]?.cancel(); asking[id] = nil
        clients[id] = nil; lists[id] = nil; failed[id] = nil
    }
    func closed(_ chat: String) -> Set<UUID> { Set(shut.filter { $0.chat == chat }.map(\.server)) }
    func sent(_ chat: String) { sentChats.insert(chat) }
    /// The phone was offline, which is not the servers' fault, so they are asked again with the next message.
    func offline() { failed = [:] }

    /// The list as the screen of a server shows it. It always asks when there is none, and says why it cannot.
    @discardableResult func list(_ c: Connection, refresh: Bool = false, wait: Double = 30) async throws -> [MCPTool] {
        if refresh { forget(c.id) }
        if let l = lists[c.id] { return l }
        return try await patiently(wait + 0.5, asking[c.id] ?? ask(c, wait))
    }

    private func ask(_ c: Connection, _ wait: Double) -> Task<[MCPTool], Error> {
        let act = acts[c.id, default: 0], client = client(c)
        let t = Task {
            let work = Task { try await client.tools() }
            defer { work.cancel() }
            do {
                let l = try await patiently(wait, work)
                // An answer from before the user acted is out of date.
                if acts[c.id, default: 0] == act { lists[c.id] = l; failed[c.id] = nil; asking[c.id] = nil; report(c, nil) }
                return l
            } catch {
                if acts[c.id, default: 0] == act { if !(error is KeyShut) { failed[c.id] = now() }; asking[c.id] = nil; report(c, error) }
                throw error
            }
        }
        asking[c.id] = t
        return t
    }

    /// The tools of `servers` for one message of `chat`. A server that is signed out is not asked.
    func tools(for chat: String, _ servers: [Connection], signedOut: @escaping (Connection) -> Bool) async throws -> [(Connection, [MCPTool])] {
        let all = servers.map { c in (c, Task { await one(chat, c, signedOut) }) }
        var out: [(Connection, [MCPTool])] = []
        for (c, t) in all { out.append((c, try await patiently(most + 2, t))) }
        return out
    }

    private func one(_ chat: String, _ c: Connection, _ signedOut: (Connection) -> Bool) async -> [MCPTool] {
        let act = acts[c.id, default: 0], place = Place(chat: chat, server: c.id)
        shut.remove(place)
        // A sign-in that ran out does not take the tools from an open chat: a call then says to sign in.
        if let had = carried[place], had.act == act, !had.list.isEmpty || sentChats.contains(chat) { return had.list }
        // Not kept for the chat, so that signing in brings the tools.
        if signedOut(c) { return [] }
        var l = lists[c.id]
        if l == nil, failed[c.id].map({ now().timeIntervalSince($0) < rest }) != true {
            // Neither kept for the chat nor left alone for a while: the next message can open what this one could not.
            do { l = try await list(c, wait: most) } catch is KeyShut { shut.insert(place); return [] } catch {}
            if l == nil, signedOut(c) { return [] }
        }
        carried[place] = (act, l ?? [])
        return l ?? []
    }
}
