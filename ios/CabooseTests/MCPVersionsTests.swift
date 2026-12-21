import Foundation
import Testing
@testable import Caboose

/// MCP 2026-07-28 and the fall back to 2025-03-26, from the shared vectors in `mcp-versions.json`, as McpVersionsTest runs them on Android.
@MainActor struct MCPVersionsTests {
    /// What the stand-in saw: the method and the headers of each request.
    nonisolated final class Seen: @unchecked Sendable {
        private let lock = NSLock()
        private var all: [(String, [String: String], String)] = []
        /// Per method, what the stand-in answers instead of the recorded answer.
        var own: (@Sendable (String, StandIn.Request) -> StandIn.Reply?)? {
            get { lock.withLock { _own } }
            set { lock.withLock { _own = newValue } }
        }
        private var _own: (@Sendable (String, StandIn.Request) -> StandIn.Reply?)?
        func add(_ m: String, _ r: StandIn.Request) { lock.withLock { all.append((m, r.headers, r.body)) } }
        var methods: [String] { lock.withLock { all.map(\.0) } }
        var last: [String: String] { lock.withLock { all.last?.1 ?? [:] } }
        var lastBody: String { lock.withLock { all.last?.2 ?? "" } }
        func clear() { lock.withLock { all = [] } }
    }

    private let v: JSON, web: StandIn, seen: Seen, c: MCPClient
    private let handle: @Sendable (StandIn.Request) -> StandIn.Reply

    init() throws {
        let v = try vectors("mcp-versions"), web = try StandIn(), seen = Seen()
        self.v = v; self.web = web; self.seen = seen
        let recorded = try #require(v["server"])
        // The client remembers what each address speaks while the app runs, so each test has an address of its own.
        let handle: @Sendable (StandIn.Request) -> StandIn.Reply = { r in
            let m = r.body.firstMatch(of: /"method":"([^"]+)"/).map { String($0.1) } ?? ""
            seen.add(m, r)
            if let mine = seen.own?(m, r) { return mine }
            guard let answer = recorded[m] else { return .json(404, "") }
            return MCPVersionsTests.reply(r, answer.encoded)
        }
        self.handle = handle
        let path = "/mcp-\(UUID().uuidString)"
        web.on(path, handle)
        c = MCPClient(url: web.url + path)
    }

    /// Another address on the same stand-in, which no client has asked yet.
    private func fresh() -> String {
        let path = "/mcp-\(UUID().uuidString)"
        web.on(path, handle)
        return web.url + path
    }

    nonisolated static func reply(_ r: StandIn.Request, _ result: String) -> StandIn.Reply {
        .json(200, #"{"jsonrpc":"2.0","id":\#(r.body.firstMatch(of: /"id":(\d+)/).map { String($0.1) } ?? "0"),"result":\#(result)}"#)
    }

    @Test func theVersionComesFromTheAnswerToDiscover() throws {
        for e in try #require(v["eras"]?.items) {
            #expect(MCPClient.era(e["code"]?.count ?? 0, e["body"].flatMap { $0 == .null ? nil : $0 }) == e["era"]?.text, "\(e["why"]?.text ?? "")")
        }
    }

    @Test func headerValuesAreEncodedAsTheSpecificationSays() throws {
        for e in try #require(v["headers"]?.items) { #expect(MCPClient.header(e["value"]?.text ?? "") == e["header"]?.text) }
    }

    @Test func onlyMarksOnPlainArgumentsAreMirrored() throws {
        for e in try #require(v["mirrors"]?.items) {
            let want = e["mirrored"]?.items?.map { MCPMirror(header: $0.items?[0].text ?? "", path: ($0.items?[1].items ?? []).compactMap(\.text)) }
            #expect(MCPClient.mirrored(e["schema"] ?? .null) == want, "\(e["why"]?.text ?? "")")
        }
    }

    @Test func aNewerServerIsAskedWithoutASession() async throws {
        #expect(try await c.tools().map(\.name) == ["find_plant"], "a tool with a mark that breaks a rule is left out")
        #expect(try await c.call("find_plant", .obj(("bed", .string("4")), ("q", .string("fern")))) == "Maidenhair fern, bed 4.")
        #expect(seen.methods == ["server/discover", "tools/list", "tools/call"])
        let h = seen.last
        #expect(h["mcp-protocol-version"] == "2026-07-28" && h["mcp-method"] == "tools/call" && h["mcp-name"] == "find_plant" && h["mcp-param-bed"] == "4")
        #expect(h["mcp-session-id"] == nil)
        #expect(JSON.parse(seen.lastBody)?["params"]?["_meta"]?["io.modelcontextprotocol/protocolVersion"]?.text == "2026-07-28")
        #expect(try await c.probe() == MCPProbe(version: "2026-07-28", signIn: false, skills: true))
    }

    @Test func anOlderServerGetsItsSession() async throws {
        seen.own = { m, r in
            switch m {
            case "server/discover": return .json(400, #"{"jsonrpc":"2.0","error":{"code":-32000,"message":"Bad Request: No valid session ID provided"},"id":null}"#)
            case "initialize":
                var hello = MCPVersionsTests.reply(r, #"{"protocolVersion":"2025-03-26"}"#)
                hello.headers["Mcp-Session-Id"] = "s1"
                return hello
            case "notifications/initialized": return .json(202, "")
            case "tools/list": return MCPVersionsTests.reply(r, #"{"tools":[{"name":"water","inputSchema":{"type":"object","properties":{"w":{"type":"number","x-mcp-header":"W"}}}}]}"#)
            default: return MCPVersionsTests.reply(r, #"{"content":[{"type":"text","text":"done"}]}"#)
            }
        }
        #expect(try await c.probe() == MCPProbe(version: "2025-03-26", signIn: false, skills: false))
        #expect(try await c.call("water", .obj(("w", .int(2)))) == "done")
        #expect(seen.methods == ["server/discover", "initialize", "notifications/initialized", "tools/list", "tools/call"])
        #expect(seen.last["mcp-session-id"] == "s1" && seen.last["mcp-protocol-version"] == "2025-03-26" && seen.last["mcp-method"] == nil)
        #expect(try await c.skills().isEmpty)
    }

    @Test func aServerThatWantsASignInSaysSo() async throws {
        seen.own = { _, _ in .json(401, "") }
        #expect(try await c.probe() == MCPProbe(version: nil, signIn: true, skills: false))
    }

    @Test func aServerThatWantsAnotherHeaderIsListedAgainAndAskedOnceMore() async throws {
        let refused = Seen()
        seen.own = { m, r in
            guard m == "tools/call", refused.methods.isEmpty else { return nil }
            refused.add(m, r)
            return .json(400, #"{"jsonrpc":"2.0","id":1,"error":{"code":-32020,"message":"Header mismatch"}}"#)
        }
        #expect(try await c.call("find_plant", .obj(("bed", .string("4")))) == "Maidenhair fern, bed 4.")
        #expect(seen.methods == ["server/discover", "tools/call", "tools/list", "tools/call"])
        #expect(seen.last["mcp-param-bed"] == "4")
    }

    @Test func aServerThatDropsTheVersionIsAskedAgain() async throws {
        _ = try await c.tools()
        let refused = Seen()
        seen.own = { m, r in
            guard m == "tools/call", refused.methods.isEmpty else { return nil }
            refused.add(m, r)
            return .json(400, #"{"jsonrpc":"2.0","id":1,"error":{"code":-32022,"message":"Unsupported protocol version","data":{"supported":["2026-07-28"]}}}"#)
        }
        #expect(try await c.call("find_plant", .object([])) == "Maidenhair fern, bed 4.")
        #expect(seen.methods == ["server/discover", "tools/list", "tools/call", "server/discover", "tools/call"])
    }

    @Test func skillsAreListedAndAFileIsTakenOnlyWhenItsDigestFits() async throws {
        let skills = try await c.skills()
        #expect(skills.map(\.name) == ["plant-care", "daily-note"], "an entry without a manifest is dropped")
        #expect(skills[1].files == nil)
        let md = try #require(skills[0].files?.first)
        #expect(String(decoding: try await c.file(md), as: UTF8.self).hasPrefix("---\nname: plant-care"))
        #expect(seen.last["mcp-name"] == "skill://plant-care/SKILL.md")
        let changed = try #require(v["server"]?["changed"]).encoded
        seen.own = { m, r in m == "resources/read" ? MCPVersionsTests.reply(r, changed) : nil }
        await #expect(throws: MCPFault.self) { try await c.file(md) }
    }

    @Test func theVersionIsKeptWithTheSavedEntryAndNotAskedAgain() async throws {
        var heard: [String] = []
        _ = try await MCPClient(url: fresh(), heard: { heard.append($0) }).tools()
        #expect(heard == ["2026-07-28"])
        seen.clear()
        #expect(try await MCPClient(url: fresh(), speaks: "2026-07-28", heard: { heard.append($0) }).call("find_plant", .object([])) == "Maidenhair fern, bed 4.")
        #expect(seen.methods == ["tools/call"], "a restart asks no server/discover")
        #expect(heard.count == 1)
    }

    @Test func aSavedVersionThatFailsIsAskedAgain() async throws {
        var heard: [String] = []
        #expect(try await MCPClient(url: fresh(), speaks: "2025-03-26", heard: { heard.append($0) }).tools().map(\.name) == ["find_plant"])
        #expect(seen.methods == ["initialize", "server/discover", "tools/list"])
        #expect(heard == ["2026-07-28"])
    }

    @Test func aServerThatSpeaksOnlyTheNewVersionNeedsNoSignInForTheCheck() async throws {
        seen.own = { m, _ in m == "initialize" ? .json(400, #"{"jsonrpc":"2.0","id":0,"error":{"code":-32022,"message":"Unsupported protocol version","data":{"supported":["2026-07-28"]}}}"#) : nil }
        #expect(try await OAuth().probe(fresh()) == .open)
        #expect(!seen.methods.contains("initialize"))
    }

    @Test func aSignInSaysWhereToGo() async throws {
        seen.own = { _, _ in var no = StandIn.Reply.json(401, ""); no.headers["WWW-Authenticate"] = #"Bearer resource_metadata="https://auth.example.org/meta""#; return no }
        let p = try await c.probe()
        #expect(p.signIn && OAuth.challenge(p.challenge).metadata == "https://auth.example.org/meta")
    }
}
