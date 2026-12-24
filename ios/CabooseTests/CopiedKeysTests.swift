import Foundation
import Testing
@testable import Caboose

/// The shared list `copied-keys.json`, at every door a key goes through: typed in a field, and kept by an earlier version.
@MainActor struct CopiedKeysTests {
    private let web: StandIn, list: JSON, says: String, bad: [String]
    init() throws {
        web = try StandIn(); list = try vectors("copied-keys")
        says = list["says"]?.text ?? ""; bad = (list["bad"]?.items ?? []).compactMap { $0["typed"]?.text }
        web.on("/v1/models") { _ in .json(200, #"{"data":[{"id":"m"}]}"#) }
    }
    /// The reason as it stands inside a longer sentence.
    private var why: String { String(says.prefix { $0 != "." }).replacingOccurrences(of: "The ", with: "") }

    /// Runs `ask` with every bad key. It ends with a fault that says so, no part of the key is in it, and nothing was sent.
    private func refuses(_ door: String, _ ask: (String) async throws -> Void) async {
        #expect(bad.count == 4)
        for k in bad {
            var said: String?
            do { try await ask(k) } catch { said = error.told("no words") }
            #expect(said?.contains(why) == true, "\(door) says: \(said ?? "nothing")")
            #expect(said?.contains("sk-live") != true, "\(door)")
        }
        #expect(web.requests.isEmpty, "\(door) sent it")
    }

    @Test func everyRequestWithSuchAKeyEndsWithAReason() async {
        let url = web.url
        await refuses("a chat") { k in for try await _ in Server(url: url, key: k).chat(ChatRequest(model: "m", messages: [], session: "s", maxOut: nil)) {} }
        await refuses("a service") { _ = try await MCPClient(url: "\(url)/mcp", key: $0).tools() }
        await refuses("a service with a header of its own") { _ = try await MCPClient(url: "\(url)/mcp", key: "X-Api-Key: \($0)").tools() }
        await refuses("Mem") { try await MemClient(url: url, key: $0, space: "").check() }
        await refuses("a search") { _ = try await SearchProvider(.brave, url: url, key: $0).hits("turntable") }
        await refuses("a search over MCP") { _ = try await SearchProvider(.exa, url: url, key: $0).hits("turntable") }
        await refuses("a page reader") { _ = try await PageReaders.read(.firecrawl, url: url, key: $0, target: "https://example.org") }
        await refuses("a page reader over MCP") { _ = try await PageReaders.read(.exa, url: url, key: $0, target: "https://example.org") }
    }
    @Test func whatRunsByItselfSendsNothing() async throws {
        let at = try #require(URL(string: web.url.replacingOccurrences(of: "http:", with: "ws:") + "/v1/realtime"))
        for k in bad {
            #expect(await OpenRouter.account(web.url, key: k).account == nil)
            _ = await RealtimeProbeWire.endpoint(at, key: k, timeout: .seconds(2)); _ = await RealtimeProbeWire.model(at, key: k, timeout: .seconds(2))
        }
        #expect(web.requests.isEmpty)
    }
    /// The three fields for the key of a model server look first and keep only what was listed.
    @Test func aModelServerIsNotReachedWithSuchAKey() async {
        for k in bad { #expect(String(describing: await Server(url: web.url, key: k).look()) == "badKey") }
        #expect(web.requests.isEmpty)
    }
    @Test func theFieldsOfAServiceMemAndKagiSaySo() async throws {
        let app = AppModel(store: try tempStore(), defaults: UserDefaults(suiteName: UUID().uuidString)!, secrets: Secrets(saved: false))
        for k in bad {
            #expect(ServerKey.problem("", k) == says && ServerKey.problem("X-Api-Key", k) == says)
            #expect(await app.mem.connect(web.url, key: k) == says)
            #expect(await KagiAuth.checkKey(k, mcp: "\(web.url)/kagi") == .failed(why: says, httpStatus: 0))
        }
        #expect(web.requests.isEmpty && !app.settings.mem.active)
    }
    @Test func whatCopyingPutAroundAKeyIsTakenOff() async throws {
        let rows = list["clean"]?.items ?? []
        #expect(rows.count == 6)
        for r in rows {
            let name = Comment(rawValue: r["name"]?.text ?? ""), typed = r["typed"]?.text ?? "", key = r["key"]?.text ?? "-"
            #expect(ServerKey.problem("", typed) == nil && ServerKey.store("", typed) == key && ServerKey.store("X-Api-Key", typed) == "X-Api-Key: \(key)", name)
            #expect(SearchProvider(.brave, key: typed).key == key && KagiAuth.looksLikeKey(typed), name)
            #expect(Pasted.of(typed.replacingOccurrences(of: "sk-live-", with: "rh_")).key == key.replacingOccurrences(of: "sk-live-", with: "rh_"), name)
            guard case .listed = await Server(url: web.url, key: typed).look() else { Issue.record(name); continue }
            #expect(web.requests.last?.headers["authorization"] == "Bearer \(key)", name)
        }
    }
}
