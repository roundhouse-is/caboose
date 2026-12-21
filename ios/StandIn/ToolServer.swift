import Foundation

/// An MCP server for tests, on a path of a `StandIn`. With `grants` it wants a sign-in, which it also provides.
@dynamicMemberLookup nonisolated final class ToolServer: @unchecked Sendable {
    struct Fields {
        /// Each tool as JSON.
        var tools: [String]
        var delay = 0.0, code = 200, session: String? = "s1"
        /// What a request with a session it does not know gets.
        var lost = StandIn.Reply.json(404, "")
        /// Looks at each request with its method first.
        var own: ((String, StandIn.Request) -> StandIn.Reply?)?
        var methods: [String] = []
        /// The result of `initialize`: what the server says of itself.
        var hello = "{}"

        // MARK: Sign-in
        /// The `Authorization` values it takes. Nil means that it is open.
        var takes: Set<String>?
        var registers = true, s256 = true, resource: String?
        /// What the next requests for a token get. When there is none, a token that is taken.
        var grants: [StandIn.Reply] = []
        var given = 0
    }
    /// The test and the queue of the server both use the fields.
    private var fields: Fields
    private let lock = NSLock()
    subscript<T>(dynamicMember field: WritableKeyPath<Fields, T>) -> T {
        get { lock.withLock { fields[keyPath: field] } }
        set { lock.withLock { fields[keyPath: field] = newValue } }
    }
    let web: StandIn, url: String

    init(_ names: String..., on web: StandIn? = nil, path: String = "/mcp") throws {
        let web = try web ?? StandIn()
        self.web = web; url = web.url + path
        fields = Fields(tools: names.map { #"{"name":"\#($0)"}"# })
        web.on(path) { [unowned self] in answer($0) }
        let base = web.url
        web.on("/.well-known/oauth-protected-resource\(path)") { [unowned self] _ in .json(200, #"{"resource":"\#(self.resource ?? url)","authorization_servers":["\#(base)/as"],"scopes_supported":["read"]}"#) }
        web.on("/.well-known/oauth-authorization-server/as") { [unowned self] _ in
            .json(200, #"{"issuer":"\#(base)/as","authorization_endpoint":"\#(base)/as/authorize","token_endpoint":"\#(base)/as/token",\#(self.registers ? #""registration_endpoint":"\#(base)/as/register","# : "")"scopes_supported":["read","offline_access"],"code_challenge_methods_supported":["\#(self.s256 ? "S256" : "plain")"]}"#)
        }
        web.on("/as/register") { _ in .json(201, #"{"client_id":"client-1"}"#) }
        web.on("/as/token") { [unowned self] _ in
            if !self.grants.isEmpty { return self.grants.removeFirst() }
            self.given += 1
            let given = self.given
            self.takes?.insert("Bearer given-\(given)")
            return Self.grant("given-\(given)", "again-\(given)")
        }
        // A person would press a button here. This one says yes at once.
        web.on("/as/authorize") { r in
            let state = URLComponents(string: r.path)?.queryItems?.first { $0.name == "state" }?.value ?? ""
            return StandIn.Reply(code: 302, type: "text/html", headers: ["Location": "is.roundhouse.caboose:/oauth?code=abc&state=\(state)"], pieces: [])
        }
    }

    static func grant(_ access: String, _ refresh: String?, seconds: Int = 3600) -> StandIn.Reply {
        .json(200, #"{"access_token":"\#(access)","token_type":"Bearer","expires_in":\#(seconds)\#(refresh.map { #","refresh_token":"\#($0)""# } ?? "")}"#)
    }
    static func reply(_ r: StandIn.Request, _ result: String) -> StandIn.Reply { .json(200, #"{"jsonrpc":"2.0","id":\#(id(r)),"result":\#(result)}"#) }
    private static func id(_ r: StandIn.Request) -> String { r.body.firstMatch(of: /"id":(\d+)/).map { String($0.1) } ?? "0" }

    private func answer(_ r: StandIn.Request) -> StandIn.Reply {
        guard r.method == "POST" else { return .json(405, "") }
        let method = r.body.firstMatch(of: /"method":"([^"]+)"/).map { String($0.1) } ?? ""
        self.methods.append(method)
        let (takes, session, code, delay) = lock.withLock { (fields.takes, fields.session, fields.code, fields.delay) }
        if let takes, !takes.contains(r.headers["authorization"] ?? "") {
            var no = StandIn.Reply.json(401, "")
            no.headers["WWW-Authenticate"] = #"Bearer realm="mcp", resource_metadata="\#(web.url)/.well-known/oauth-protected-resource\#(URL(string: url)!.path())", scope="read write""#
            return no
        }
        if method == "initialize" {
            var hello = Self.reply(r, self.hello)
            hello.headers["Mcp-Session-Id"] = session
            return hello
        }
        if let session, r.headers["mcp-session-id"] != session { return self.lost }
        if method.hasPrefix("notifications/") { return .json(202, "") }
        if let mine = self.own?(method, r) { return mine }
        if code != 200 { return .json(code, "") }
        var out = method == "tools/list" ? Self.reply(r, #"{"tools":[\#(self.tools.joined(separator: ","))]}"#) : Self.reply(r, #"{"content":[{"type":"text","text":"done"}]}"#)
        if delay > 0 { out.pieces.insert(Data(" ".utf8), at: 0); out.gap = delay }
        return out
    }
}
