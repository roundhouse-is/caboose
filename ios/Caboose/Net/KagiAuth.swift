import CryptoKit
import Foundation
import OSLog

nonisolated enum KagiPrice {
    static let dollarsPer1000 = 12
    static let centsPerSearch = 1.2
    static let readDate = "2026-12-17"

    static func cents(_ searches: Int) -> Int {
        ((max(1, searches) * 12) + 5) / 10
    }

    static func formattedDollars(_ searches: Int) -> String {
        let c = cents(searches)
        return String(format: "$%d.%02d", c / 100, c % 100)
    }

    static func planLine(_ searches: Int) -> String {
        let n = max(1, searches)
        return "Searches with Kagi: \(n), about \(formattedDollars(n)). Kagi bills them."
    }
}

#if DEBUG
nonisolated enum SpikeRowState: String, Sendable {
    case pending, passed, fallback, failed
    var label: String {
        switch self {
        case .pending: "Not tested yet"
        case .passed: "Settled"
        case .fallback: "Used fallback"
        case .failed: "Failed"
        }
    }
}

nonisolated struct KagiSpikeRow: Identifiable, Equatable, Sendable {
    let id: String
    let title: String
    let fallback: String
    var state: SpikeRowState = .pending
    var httpStatus: Int?
    var note: String = ""
}

nonisolated enum KagiSpikeID {
    static let loopback = "loopback"
    static let restToken = "rest_token"
    static let mcpSearch = "mcp_search"
    static let errorShape = "error_shape"
    static let refusedKeyInit = "refused_key_init"
}

nonisolated struct KagiSpikeReport: Equatable, Sendable {
    var rows: [KagiSpikeRow] = Self.defaultRows()

    func row(_ id: String) -> KagiSpikeRow? { rows.first { $0.id == id } }

    func summaryText() -> String {
        var out = ["Kagi sign-in spike"]
        for r in rows {
            let http = r.httpStatus.map { "HTTP \($0)" } ?? "no HTTP"
            let tail = r.note.isEmpty ? "" : " (\(r.note))"
            out.append("- \(r.id): \(r.state.rawValue), \(http)\(tail)")
        }
        return out.joined(separator: "\n")
    }

    static func defaultRows() -> [KagiSpikeRow] {
        [
            KagiSpikeRow(
                id: KagiSpikeID.loopback,
                title: "Loopback redirect completes after sign-in",
                fallback: "Fallback: device code at account.kagi.com/device"
            ),
            KagiSpikeRow(
                id: KagiSpikeID.restToken,
                title: "OAuth token on kagi.com/api/v1/search",
                fallback: "Fallback: search through kagi_search_fetch on MCP"
            ),
            KagiSpikeRow(
                id: KagiSpikeID.mcpSearch,
                title: "MCP search answer and billing fields",
                fallback: "Fallback: show about 1.2 cents and plan count"
            ),
            KagiSpikeRow(
                id: KagiSpikeID.errorShape,
                title: "Family/Team or no-card response shape",
                fallback: "Fallback: words covering both cases"
            ),
            KagiSpikeRow(
                id: KagiSpikeID.refusedKeyInit,
                title: "Refused key at MCP initialize vs tools/list",
                fallback: "Fallback: one billed search check"
            ),
        ]
    }
}

/// Debug-only ledger for the five "Not known yet" rows of the Kagi sign-in spike.
/// Logs only step ids, outcomes, HTTP status codes and sanitized tags; never tokens, keys or queries.
nonisolated final class KagiSpikeLedger: @unchecked Sendable {
    private static let logger = Logger(subsystem: "is.roundhouse.caboose", category: "kagi")
    private let lock = NSLock()
    private var current = KagiSpikeReport()
    nonisolated(unsafe) var onChange: ((KagiSpikeReport) -> Void)?

    var report: KagiSpikeReport { lock.withLock { current } }

    func record(_ id: String, state: SpikeRowState, httpStatus: Int? = nil, note: String = "") {
        let safe = Self.sanitize(note)
        let updated: KagiSpikeReport = lock.withLock {
            current.rows = current.rows.map { r in
                guard r.id == id else { return r }
                var next = r
                next.state = state
                next.httpStatus = httpStatus
                next.note = safe
                return next
            }
            return current
        }
        onChange?(updated)
        let httpPart = httpStatus.map(String.init) ?? "none"
        let notePart = safe.isEmpty ? "" : " note=\(safe)"
        Self.logger.debug("step=\(id, privacy: .public) state=\(state.rawValue, privacy: .public) http=\(httpPart, privacy: .public)\(notePart, privacy: .public)")
    }

    func reset() {
        let updated = lock.withLock {
            current = KagiSpikeReport()
            return current
        }
        onChange?(updated)
    }

    func seed(_ rows: [KagiSpikeRow]) {
        let updated = lock.withLock {
            current = KagiSpikeReport(rows: rows)
            return current
        }
        onChange?(updated)
    }

    nonisolated static func sanitize(_ raw: String) -> String {
        let allowed = CharacterSet(charactersIn: "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789_.:,/= -")
        let scalars = raw.unicodeScalars.map { allowed.contains($0) ? Character($0) : " " }
        let cleaned = String(scalars).split(whereSeparator: \.isWhitespace).joined(separator: " ")
        return String(cleaned.prefix(96))
    }
}
#endif

/// OAuth, PKCE, optional device code, and MCP capability checks for Kagi's hosted MCP server.
/// Uses only Kagi's documented public client id for MCP clients and Caboose's own User-Agent.
nonisolated enum KagiAuth {
    static let clientId = "393794653092071821"
    static let defaultMcpURL = "https://mcp.kagi.com/mcp"
    static let defaultIssuer = "https://account.kagi.com"
    static let defaultRestBase = "https://kagi.com/api/v1"
    static let keyPage = "https://kagi.com/api/keys"
    static let devicePage = "https://account.kagi.com/device"
    static let path = "/signed-in"
    static let home = "127.0.0.1"
    static let searchTool = "kagi_search_fetch"
    static let extractTool = "kagi_extract"

    #if DEBUG
    static let signInEnabled = true
    static let spikeEnabled = true
    static let spike = KagiSpikeLedger()
    #else
    static let signInEnabled = false
    static let spikeEnabled = false
    #endif

    static var mcpURL: String { Service.base.isEmpty ? defaultMcpURL : "\(Service.base)/kagi-mcp" }
    static var restBase: String { Service.base.isEmpty ? defaultRestBase : "\(Service.base)/kagi-api" }
    static var issuerBase: String { Service.base.isEmpty ? defaultIssuer : "\(Service.base)/kagi-auth" }

    struct Discovery: Codable, Equatable, Sendable {
        var mcpURL: String
        var resource: String
        var issuer: String
        var authorizationEndpoint: String
        var tokenEndpoint: String
        var revocationEndpoint: String?
        var deviceAuthorizationEndpoint: String?
        var scope: String
        var probeStatus: Int
    }

    enum Reply: Equatable, Sendable {
        case code(String)
        case denied
        case refused(String)
        case stranger

        static func of(_ url: URL, state: String, issuer: String = "") -> Reply {
            let items = URLComponents(url: url, resolvingAgainstBaseURL: false)?.queryItems ?? []
            func val(_ name: String) -> String? { items.first { $0.name == name }?.value }
            let gotState = val("state") ?? ""
            guard !state.isEmpty, constantTimeEqual(gotState, state) else { return .stranger }
            if let iss = val("iss"), !iss.isEmpty, !issuer.isEmpty, !OAuth.same(iss, issuer) { return .stranger }
            if let err = val("error") {
                return err == "access_denied" ? .denied : .refused(KagiAuth.safeCode(err))
            }
            let code = val("code") ?? ""
            return code.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ? .denied : .code(code)
        }
    }

    struct DeviceGrant: Equatable, Sendable {
        let deviceCode: String
        let userCode: String
        let verificationURI: String
        let expiresInSec: Int
        let intervalSec: Int
    }

    enum DevicePoll: Sendable {
        case pending, slowDown, expired, denied
        case ready(Grant)
        case failed(Int, String)
    }

    enum McpCheck: Sendable {
        case ok(initStatus: Int, listStatus: Int, tools: [MCPTool], extraTools: [MCPTool])
        case familyMember(stage: String, httpStatus: Int, safeCode: String)
        case noCredit(stage: String, httpStatus: Int)
        /// It did not accept the token or the key. Why is not known.
        case refused(stage: String, httpStatus: Int, safeCode: String)
        /// `why` is for the screen.
        case failed(stage: String, httpStatus: Int, why: String)
    }
    private static let noSearch = "Kagi offers no search for this account."

    enum KeyCheck: Equatable, Sendable {
        case accepted(via: String, initStatus: Int, listStatus: Int)
        case refused(stage: String, httpStatus: Int)
        case noCredit(httpStatus: Int)
        case failed(why: String, httpStatus: Int)
    }

    private final class Stay: NSObject, URLSessionTaskDelegate, Sendable {
        func urlSession(_ session: URLSession, task: URLSessionTask, willPerformHTTPRedirection response: HTTPURLResponse, newRequest: URLRequest, completionHandler: @escaping (URLRequest?) -> Void) {
            completionHandler(nil)
        }
    }

    private static let http: URLSession = {
        let c = URLSessionConfiguration.ephemeral
        c.httpCookieAcceptPolicy = .never
        c.httpCookieStorage = nil
        c.urlCache = nil
        c.timeoutIntervalForRequest = 30
        c.timeoutIntervalForResource = 30
        return URLSession(configuration: c, delegate: Stay(), delegateQueue: nil)
    }()

    static func looksLikeKey(_ raw: String) -> Bool {
        let k = ServerKey.clean(raw)
        return k.count >= 8 && !k.contains(where: \.isWhitespace) && k.unicodeScalars.allSatisfy { (33...126).contains($0.value) }
    }

    static func safeCode(_ raw: String?) -> String {
        let s = (raw ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
        return s.wholeMatch(of: /[A-Za-z][A-Za-z0-9_.-]{1,59}/) != nil ? s : ""
    }

    private static func constantTimeEqual(_ a: String, _ b: String) -> Bool {
        let da = Array(a.utf8), db = Array(b.utf8)
        guard da.count == db.count else { return false }
        var diff: UInt8 = 0
        for (x, y) in zip(da, db) { diff |= x ^ y }
        return diff == 0
    }

    private static func isOfflineError(_ e: Error) -> Bool {
        guard let u = e as? URLError else { return false }
        return [.notConnectedToInternet, .cannotFindHost, .dnsLookupFailed, .cannotConnectToHost, .networkConnectionLost].contains(u.code)
    }

    @discardableResult
    private static func requireSecure(_ s: String?, for server: URL) throws -> URL {
        guard let s, Address.whole(s), let u = URL(string: s) else {
            throw OAuthFault("Kagi's sign-in address is not valid.")
        }
        guard u.scheme == "https" || server.scheme != "https" || ["localhost", "127.0.0.1", "::1"].contains(u.host()) else {
            throw OAuthFault("Kagi's sign-in page is not protected (no https), so Caboose stopped.")
        }
        return u
    }

    private static func origin(_ u: URL) -> String {
        "\(u.scheme ?? "https")://\(u.host(percentEncoded: true).map { $0.contains(":") ? "[\($0)]" : $0 } ?? "")" + (u.port.map { ":\($0)" } ?? "")
    }

    private static func urlPath(_ u: URL) -> String {
        let p = u.path(percentEncoded: true)
        return p == "/" ? "" : p
    }

    private static func metadataPlaces(_ issuer: URL) -> [String] {
        let o = origin(issuer), p = urlPath(issuer)
        let bare = p.hasSuffix("/") ? String(p.dropLast()) : p
        let a = "/.well-known/oauth-authorization-server", b = "/.well-known/openid-configuration"
        if p.isEmpty { return [o + a, o + b] }
        let paths = p == bare ? [p] : [p, bare]
        return paths.map { o + a + $0 } + paths.map { o + b + $0 } + paths.map { o + $0 + b }
    }

    private static func fetchJSON(_ url: String, for server: URL) async throws -> JSON? {
        let u = try requireSecure(url, for: server)
        var r = URLRequest(url: u)
        r.setValue("application/json", forHTTPHeaderField: "Accept")
        r.setValue(Web.appAgent, forHTTPHeaderField: "User-Agent")
        guard let (data, resp) = try? await http.data(for: r), (resp as? HTTPURLResponse)?.statusCode == 200 else {
            try Task.checkCancellation()
            return nil
        }
        try requireSecure(resp.url?.absoluteString ?? url, for: server)
        let o = JSON.parse(String(decoding: data, as: UTF8.self))
        return o?.fields == nil ? nil : o
    }

    @concurrent static func discover(_ mcp: String = mcpURL) async throws -> Discovery {
        guard let resource = OAuth.canonical(mcp), let server = URL(string: mcp) else {
            throw OAuthFault("The Kagi server address is not valid.")
        }
        var probe = URLRequest(url: server)
        probe.httpMethod = "POST"
        probe.setValue("application/json", forHTTPHeaderField: "Content-Type")
        probe.setValue("application/json, text/event-stream", forHTTPHeaderField: "Accept")
        probe.setValue(Web.appAgent, forHTTPHeaderField: "User-Agent")
        probe.httpBody = Data(#"{"jsonrpc":"2.0","id":0,"method":"initialize","params":{"protocolVersion":"2025-03-26","capabilities":{},"clientInfo":{"name":"caboose","version":"0.1"}}}"#.utf8)

        let probeStatus: Int
        let ch: (metadata: String?, scope: String?)
        do {
            let (bytes, resp) = try await http.bytes(for: probe)
            bytes.task.cancel()
            guard let h = resp as? HTTPURLResponse else { throw OAuthFault("Could not reach Kagi.", .network) }
            probeStatus = h.statusCode
            ch = probeStatus == 401 ? OAuth.challenge(h.value(forHTTPHeaderField: "WWW-Authenticate")) : (nil, nil)
        } catch let e as OAuthFault {
            throw e
        } catch {
            try Task.checkCancellation()
            throw OAuthFault("Could not reach Kagi.", .network)
        }

        let here = origin(server), known = "/.well-known/oauth-protected-resource"
        var prm: JSON?
        for u in [ch.metadata, here + known + urlPath(server), here + known].compactMap(\.self) where prm == nil {
            prm = try await fetchJSON(u, for: server)
        }
        if let r = prm?["resource"]?.text, !OAuth.same(r, resource) {
            throw OAuthFault("Kagi's sign-in is meant for another address, so Caboose stopped.")
        }
        let issuerURL = prm?["authorization_servers"]?.items?.first?.text ?? issuerBase
        let issuer = try requireSecure(issuerURL, for: server)

        var meta: JSON?
        for u in metadataPlaces(issuer) where meta == nil {
            meta = try await fetchJSON(u, for: server)
        }
        guard let meta else { throw OAuthFault("Kagi did not say how to sign in.") }
        guard let metaIssuer = meta["issuer"]?.text, OAuth.same(metaIssuer, issuerURL) else {
            throw OAuthFault("Kagi's sign-in page did not match its address, so Caboose stopped.")
        }
        func texts(_ j: JSON?, _ k: String) -> [String] { j?[k]?.items?.compactMap(\.text) ?? [] }
        guard texts(meta, "code_challenge_methods_supported").contains("S256") else {
            throw OAuthFault("Kagi's sign-in did not offer PKCE S256, so Caboose stopped.")
        }
        guard let authEndpoint = meta["authorization_endpoint"]?.text else { throw OAuthFault("Kagi did not say where to sign in.") }
        guard let tokenEndpoint = meta["token_endpoint"]?.text else { throw OAuthFault("Kagi did not say how to finish the sign-in.") }
        let revokeEndpoint = meta["revocation_endpoint"]?.text
        let deviceEndpoint = meta["device_authorization_endpoint"]?.text

        for ep in [authEndpoint, tokenEndpoint, revokeEndpoint, deviceEndpoint].compactMap(\.self) {
            try requireSecure(ep, for: server)
        }

        let scope = buildScopes(challenge: ch.scope, prm: texts(prm, "scopes_supported"), asScopes: texts(meta, "scopes_supported"))
        return Discovery(
            mcpURL: mcp,
            resource: resource,
            issuer: metaIssuer,
            authorizationEndpoint: authEndpoint,
            tokenEndpoint: tokenEndpoint,
            revocationEndpoint: revokeEndpoint,
            deviceAuthorizationEndpoint: deviceEndpoint,
            scope: scope,
            probeStatus: probeStatus
        )
    }

    static func buildScopes(challenge: String?, prm: [String], asScopes: [String]) -> String {
        var seen = Set<String>(), out: [String] = []
        func add(_ s: String) { if !s.isEmpty && seen.insert(s).inserted { out.append(s) } }
        challenge?.split(separator: " ").map(String.init).forEach(add)
        prm.forEach(add)
        if asScopes.isEmpty || asScopes.contains("openid") { add("openid") }
        if asScopes.isEmpty || asScopes.contains("offline_access") { add("offline_access") }
        return out.joined(separator: " ")
    }

    static func authorizationURL(_ d: Discovery, redirectURI: String, challenge: String, state: String) -> URL? {
        var fields = [
            ("response_type", "code"),
            ("client_id", clientId),
            ("redirect_uri", redirectURI),
            ("code_challenge", challenge),
            ("code_challenge_method", "S256"),
            ("state", state),
            ("resource", d.resource),
        ]
        if !d.scope.isEmpty { fields.append(("scope", d.scope)) }
        let sep = d.authorizationEndpoint.contains("?") ? "&" : "?"
        return URL(string: "\(d.authorizationEndpoint)\(sep)\(OAuth.form(fields))")
    }

    @concurrent static func exchange(_ d: Discovery, code: String, verifier: String, redirectURI: String) async throws -> (Int, Grant) {
        try await postToken(d.tokenEndpoint, [
            ("grant_type", "authorization_code"),
            ("code", code),
            ("redirect_uri", redirectURI),
            ("code_verifier", verifier),
            ("client_id", clientId),
            ("resource", d.resource),
        ])
    }

    @concurrent static func refresh(tokenEndpoint: String, resource: String, refreshToken: String) async throws -> (Int, Grant) {
        try await postToken(tokenEndpoint, [
            ("grant_type", "refresh_token"),
            ("refresh_token", refreshToken),
            ("client_id", clientId),
            ("resource", resource),
        ])
    }

    private static func postToken(_ tokenEndpoint: String, _ form: [(String, String)]) async throws -> (Int, Grant) {
        guard let u = URL(string: tokenEndpoint) else { throw OAuthFault("Kagi's token address is not valid.") }
        var r = URLRequest(url: u)
        r.httpMethod = "POST"
        r.httpBody = Data(OAuth.form(form).utf8)
        r.setValue("application/x-www-form-urlencoded", forHTTPHeaderField: "Content-Type")
        r.setValue("application/json", forHTTPHeaderField: "Accept")
        r.setValue(Web.appAgent, forHTTPHeaderField: "User-Agent")
        let data: Data, resp: URLResponse
        do {
            (data, resp) = try await http.data(for: r)
        } catch {
            try Task.checkCancellation()
            throw OAuthFault("Could not reach Kagi.", .network)
        }
        let code = (resp as? HTTPURLResponse)?.statusCode ?? 0
        let o = JSON.parse(String(decoding: data, as: UTF8.self))
        guard (200..<300).contains(code) else {
            let err = safeCode(o?["error"]?.text)
            if err == "invalid_grant" || err == "invalid_client" {
                throw OAuthFault("Kagi sign-in is no longer valid.", .grant, fine: err)
            }
            if code >= 500 || code == 429 {
                throw OAuthFault("Kagi sign-in is unavailable (\(code)).", .network, fine: err)
            }
            throw OAuthFault("Kagi did not accept the sign-in (\(code)).", .rules, fine: err)
        }
        guard let access = o?["access_token"]?.text, !access.isEmpty else {
            throw OAuthFault("Kagi did not finish the sign-in.", .rules, fine: "missing_token")
        }
        if let kind = o?["token_type"]?.text, kind.lowercased() != "bearer" {
            throw OAuthFault("Kagi returned an unknown token type.", .rules, fine: "token_type")
        }
        return (code, Grant(access: access, refresh: o?["refresh_token"]?.text ?? "", seconds: o?["expires_in"]?.count ?? 0, scope: o?["scope"]?.text ?? ""))
    }

    @concurrent static func revoke(_ revocationEndpoint: String?, refreshToken: String) async -> Bool {
        guard let ep = revocationEndpoint, !ep.isEmpty, !refreshToken.isEmpty, let u = URL(string: ep) else { return true }
        var r = URLRequest(url: u)
        r.httpMethod = "POST"
        r.httpBody = Data(OAuth.form([
            ("token", refreshToken),
            ("token_type_hint", "refresh_token"),
            ("client_id", clientId),
        ]).utf8)
        r.setValue("application/x-www-form-urlencoded", forHTTPHeaderField: "Content-Type")
        r.setValue(Web.appAgent, forHTTPHeaderField: "User-Agent")
        guard let (_, resp) = try? await http.data(for: r), let h = resp as? HTTPURLResponse else { return false }
        return (200..<300).contains(h.statusCode)
    }

    @concurrent static func startDeviceCode(_ d: Discovery) async throws -> DeviceGrant {
        guard let ep = d.deviceAuthorizationEndpoint, !ep.isEmpty, let u = URL(string: ep) else {
            throw OAuthFault("Kagi did not offer a device code.")
        }
        var fields = [("client_id", clientId), ("resource", d.resource)]
        if !d.scope.isEmpty { fields.append(("scope", d.scope)) }
        var r = URLRequest(url: u)
        r.httpMethod = "POST"
        r.httpBody = Data(OAuth.form(fields).utf8)
        r.setValue("application/x-www-form-urlencoded", forHTTPHeaderField: "Content-Type")
        r.setValue("application/json", forHTTPHeaderField: "Accept")
        r.setValue(Web.appAgent, forHTTPHeaderField: "User-Agent")
        let data: Data, resp: URLResponse
        do {
            (data, resp) = try await http.data(for: r)
        } catch {
            try Task.checkCancellation()
            throw OAuthFault("Could not reach Kagi.", .network)
        }
        let code = (resp as? HTTPURLResponse)?.statusCode ?? 0
        let o = JSON.parse(String(decoding: data, as: UTF8.self))
        guard (200..<300).contains(code), let o else { throw OAuthFault("Kagi could not start a device code (\(code)).") }
        let dc = o["device_code"]?.text ?? ""
        let uc = o["user_code"]?.text ?? ""
        let uri = o["verification_uri_complete"]?.text ?? o["verification_uri"]?.text ?? devicePage
        guard !dc.isEmpty, !uc.isEmpty else { throw OAuthFault("Kagi did not return a device code.") }
        return DeviceGrant(
            deviceCode: dc,
            userCode: uc,
            verificationURI: uri,
            expiresInSec: o["expires_in"]?.count ?? 300,
            intervalSec: max(1, o["interval"]?.count ?? 5)
        )
    }

    @concurrent static func pollDeviceCode(_ d: Discovery, deviceCode: String) async -> DevicePoll {
        guard let u = URL(string: d.tokenEndpoint) else { return .failed(0, "bad_url") }
        var r = URLRequest(url: u)
        r.httpMethod = "POST"
        r.httpBody = Data(OAuth.form([
            ("grant_type", "urn:ietf:params:oauth:grant-type:device_code"),
            ("device_code", deviceCode),
            ("client_id", clientId),
            ("resource", d.resource),
        ]).utf8)
        r.setValue("application/x-www-form-urlencoded", forHTTPHeaderField: "Content-Type")
        r.setValue("application/json", forHTTPHeaderField: "Accept")
        r.setValue(Web.appAgent, forHTTPHeaderField: "User-Agent")
        // The person is in the browser, and the phone may change its network meanwhile.
        guard let (data, resp) = try? await http.data(for: r) else { return .pending }
        let code = (resp as? HTTPURLResponse)?.statusCode ?? 0
        let o = JSON.parse(String(decoding: data, as: UTF8.self))
        if (200..<300).contains(code), let access = o?["access_token"]?.text, !access.isEmpty {
            return .ready(Grant(access: access, refresh: o?["refresh_token"]?.text ?? "", seconds: o?["expires_in"]?.count ?? 0, scope: o?["scope"]?.text ?? ""))
        }
        let err = safeCode(o?["error"]?.text)
        switch err {
        case "authorization_pending": return .pending
        case "slow_down": return .slowDown
        case "expired_token": return .expired
        case "access_denied": return .denied
        // A pause or a fault of Kagi says nothing about the code.
        default: return code == 429 ? .slowDown : code == 408 || code >= 500 ? .pending : .failed(code, err)
        }
    }

    @concurrent static func checkMcpAccess(token: String, mcp: String = mcpURL) async -> McpCheck {
        guard let at = URL(string: mcp) else { return .failed(stage: "url", httpStatus: 0, why: "Invalid address") }
        var sessionId: String?

        func rpc(_ id: Int?, _ method: String, _ params: JSON?) async throws -> (Int, JSON?, String) {
            var fields: [JSON.Field] = [JSON.Field("jsonrpc", .string("2.0"))]
            if let id { fields.append(JSON.Field("id", .int(id))) }
            fields.append(JSON.Field("method", .string(method)))
            if let params { fields.append(JSON.Field("params", params)) }
            var r = URLRequest(url: at)
            r.httpMethod = "POST"
            r.httpBody = Data(JSON.object(fields).encoded.utf8)
            r.setValue("application/json", forHTTPHeaderField: "Content-Type")
            r.setValue("application/json, text/event-stream", forHTTPHeaderField: "Accept")
            r.setValue("2025-03-26", forHTTPHeaderField: "MCP-Protocol-Version")
            r.setValue(Web.appAgent, forHTTPHeaderField: "User-Agent")
            r.setValue("Bearer \(token)", forHTTPHeaderField: "Authorization")
            if let sessionId { r.setValue(sessionId, forHTTPHeaderField: "Mcp-Session-Id") }

            let (data, resp) = try await http.data(for: r)
            let h = resp as? HTTPURLResponse
            if let sid = h?.value(forHTTPHeaderField: "Mcp-Session-Id") { sessionId = sid }
            let status = h?.statusCode ?? 0
            let raw = String(decoding: data, as: UTF8.self)
            guard let id else { return (status, nil, raw) }
            let ct = h?.value(forHTTPHeaderField: "Content-Type") ?? ""
            let obj: JSON?
            if ct.contains("event-stream") {
                var last: JSON?
                for line in raw.split(separator: "\n") where line.hasPrefix("data:") {
                    if let parsed = JSON.parse(String(line.dropFirst(5)).trimmingCharacters(in: .whitespaces)) {
                        last = parsed
                        if parsed["id"] == .int(id) { break }
                    }
                }
                obj = last
            } else {
                obj = JSON.parse(raw.trimmingCharacters(in: .whitespacesAndNewlines))
            }
            return (status, obj, raw)
        }

        /// Nil when the step went well. "Only the owner" is said only when Kagi names the owner.
        func no(_ stage: String, _ code: Int, _ obj: JSON?, _ raw: String) -> McpCheck? {
            let ok = (200..<300).contains(code), err = obj?["error"]
            if ok, err == nil { return nil }
            func failed(_ why: String) -> McpCheck { .failed(stage: stage, httpStatus: code, why: why) }
            if ok || [401, 403].contains(code), raw.lowercased().contains("owner") { return .familyMember(stage: stage, httpStatus: code, safeCode: errorTag(raw, err)) }
            return switch code {
            case 402: .noCredit(stage: stage, httpStatus: code)
            case 429: failed("Kagi takes no more for now. Try again in a few minutes. If this lasts, your limit at Kagi may be reached.")
            case 401: .refused(stage: stage, httpStatus: code, safeCode: errorTag(raw, err))
            case 403: failed("Kagi does not allow this. It gave no reason.")
            case _ where ok: failed("Kagi answered with an error. Try again later.")
            default: failed("Kagi has a fault of its own (\(code)). Try again later.")
            }
        }

        func errorTag(_ raw: String, _ rpcErr: JSON?) -> String {
            let parsed = JSON.parse(raw)
            let c = rpcErr?["code"]?.text ?? parsed?["error"]?.text ?? parsed?["code"]?.text
            return safeCode(c)
        }

        do {
            let initParams = JSON.obj(
                ("protocolVersion", .string("2025-03-26")),
                ("capabilities", .object([])),
                ("clientInfo", .obj(("name", .string("caboose")), ("version", .string("0.1"))))
            )
            let (initCode, initObj, initRaw) = try await rpc(1, "initialize", initParams)
            if let bad = no("initialize", initCode, initObj, initRaw) { return bad }

            _ = try await rpc(nil, "notifications/initialized", nil)

            let (listCode, listObj, listRaw) = try await rpc(2, "tools/list", .object([]))
            if let bad = no("tools/list", listCode, listObj, listRaw) { return bad }

            guard let items = listObj?["result"]?["tools"]?.items else {
                return .failed(stage: "tools/list", httpStatus: listCode, why: noSearch)
            }
            let tools: [MCPTool] = items.compactMap { o in
                guard let name = o["name"]?.text, !name.isEmpty else { return nil }
                let notes = o["annotations"]
                let title = [o["title"]?.text, notes?["title"]?.text].compactMap(\.self).first { !$0.trimmingCharacters(in: .whitespaces).isEmpty } ?? ""
                var t = MCPTool(name: name, title: title, description: o["description"]?.text ?? "", destructive: notes?["destructiveHint"]?.flag == true)
                if let s = o["inputSchema"], s.fields != nil { t.schema = s }
                return t
            }
            guard tools.contains(where: { $0.name == searchTool }) else {
                return .failed(stage: "tools/list", httpStatus: listCode, why: noSearch)
            }
            let extra = tools.filter { $0.name != searchTool && $0.name != extractTool }
            return .ok(initStatus: initCode, listStatus: listCode, tools: tools, extraTools: extra)
        } catch {
            try? Task.checkCancellation()
            return .failed(stage: "network", httpStatus: 0, why: isOfflineError(error) ? "No connection" : "Could not reach Kagi")
        }
    }

    @concurrent static func checkKey(_ key: String, mcp: String = mcpURL) async -> KeyCheck {
        let clean = ServerKey.clean(key)
        guard ServerKey.fits(clean) else { return .failed(why: ServerKey.bad, httpStatus: 0) }
        guard looksLikeKey(clean) else { return .failed(why: "That does not look like a key", httpStatus: 0) }
        switch await checkMcpAccess(token: clean, mcp: mcp) {
        case .ok(let initCode, let listCode, _, _): return .accepted(via: "mcp", initStatus: initCode, listStatus: listCode)
        case .familyMember(let stage, let code, _), .refused(let stage, let code, _): return .refused(stage: stage, httpStatus: code)
        case .noCredit(_, let code): return .noCredit(httpStatus: code)
        case .failed(let stage, let code, let why): return .failed(why: why, httpStatus: code)
        }
    }

    @concurrent static func probeRestWithToken(_ token: String, rest: String = restBase) async -> Int? {
        guard let u = URL(string: "\(rest.trimmingCharacters(in: CharacterSet(charactersIn: "/")))/search") else { return nil }
        var r = URLRequest(url: u)
        r.httpMethod = "POST"
        r.httpBody = Data(JSON.obj(("query", .string("railway turntable")), ("limit", .int(1))).encoded.utf8)
        r.setValue("application/json", forHTTPHeaderField: "Content-Type")
        r.setValue("application/json", forHTTPHeaderField: "Accept")
        r.setValue(Web.appAgent, forHTTPHeaderField: "User-Agent")
        r.setValue("Bearer \(token)", forHTTPHeaderField: "Authorization")
        guard let (_, resp) = try? await http.data(for: r) else { return nil }
        return (resp as? HTTPURLResponse)?.statusCode
    }

    @concurrent static func probeRefusedKeyInit(mcp: String = mcpURL) async -> McpCheck {
        await checkMcpAccess(token: "invalid-kagi-key-spike-check", mcp: mcp)
    }
}
