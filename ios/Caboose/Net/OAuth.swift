import CryptoKit
import Foundation

/// The words are shown to the user and never hold a token, a code or what the service wrote.
nonisolated struct OAuthFault: Told, Equatable {
    enum Kind { case rules, grant, client, network }
    let message: String, kind: Kind
    /// A short line for a screenshot, such as the word of the service for what went wrong.
    var fine = ""
    init(_ message: String, _ kind: Kind = .rules, fine: String = "") { self.message = message; self.kind = kind; self.fine = fine }
    var errorDescription: String? { message }
}

nonisolated enum PKCE {
    static func word(_ count: Int = 32) -> String {
        var g = SystemRandomNumberGenerator()
        return plain(Data((0..<count).map { _ in UInt8.random(in: .min ... .max, using: &g) }))
    }
    static func challenge(_ verifier: String) -> String { plain(Data(SHA256.hash(data: Data(verifier.utf8)))) }
    private static func plain(_ d: Data) -> String { d.base64EncodedString().replacingOccurrences(of: "+", with: "-").replacingOccurrences(of: "/", with: "_").replacingOccurrences(of: "=", with: "") }
}

/// A sign-in at one server. It is kept in the Keychain and nowhere else.
nonisolated struct SignIn: Codable, Equatable, CustomStringConvertible {
    var resource: String, issuer: String, authorize: String, token: String, scope = ""
    var client = "", clientSecret = ""
    var access = "", refresh = "", expires: Date?
    /// The user closed the line that says it ended.
    var quiet = false
    var valid: Bool { !access.isEmpty || !refresh.isEmpty }
    var description: String { "SignIn(\(issuer))" }
}

nonisolated struct Grant { let access: String, refresh: String, seconds: Int, scope: String }

/// The protocol of a sign-in: RFC 9728, 8414 and 7591 to find the service and register, then a code with PKCE.
nonisolated struct OAuth: Sendable {
    static let scheme = "is.roundhouse.caboose", redirect = "is.roundhouse.caboose:/oauth"
    enum Probe: Equatable { case open, protected(SignIn, register: String?) }
    private static let http: URLSession = {
        let c = URLSessionConfiguration.ephemeral
        c.httpCookieAcceptPolicy = .never; c.timeoutIntervalForRequest = 30; c.timeoutIntervalForResource = 30
        return URLSession(configuration: c)
    }()

    // MARK: Addresses

    /// The form used as `resource`: without a query, and without the usual port.
    static func canonical(_ url: String) -> String? {
        guard Address.whole(url), var c = URLComponents(string: url) else { return nil }
        c.scheme = c.scheme?.lowercased(); c.host = c.host?.lowercased(); c.query = nil; c.fragment = nil
        if c.port == (c.scheme == "https" ? 443 : 80) { c.port = nil }
        if c.path == "/" { c.path = "" }
        return c.string
    }
    private static func origin(_ u: URL) -> String { "\(u.scheme ?? "https")://\(u.host(percentEncoded: true).map { $0.contains(":") ? "[\($0)]" : $0 } ?? "")" + (u.port.map { ":\($0)" } ?? "") }
    private static func path(_ u: URL) -> String { let p = u.path(percentEncoded: true); return p == "/" ? "" : p }
    static func same(_ a: String, _ b: String) -> Bool {
        func bare(_ s: String) -> Substring { var t = Substring(s); while t.hasSuffix("/") { t.removeLast() }; return t }
        return bare(a) == bare(b)
    }
    /// Sign-in has to be on https. A server the user added over plain http may use http, and this device always may.
    @discardableResult private static func secure(_ s: String?, for server: URL) throws -> URL {
        guard let s, Address.whole(s), let u = URL(string: s) else { throw OAuthFault("The sign-in page has an address that does not work.") }
        guard u.scheme == "https" || server.scheme != "https" || ["localhost", "127.0.0.1", "::1"].contains(u.host()) else { throw OAuthFault("The sign-in page is not protected (no https), so Caboose stopped.") }
        return u
    }

    // MARK: Finding the service

    /// What a 401 says about the sign-in, from its Bearer challenge.
    static func challenge(_ header: String?) -> (metadata: String?, scope: String?) {
        guard let header, let at = header.range(of: "Bearer", options: .caseInsensitive) else { return (nil, nil) }
        var found: [String: String] = [:]
        for m in header[at.upperBound...].matches(of: /(\w+)=(?:"((?:[^"\\]|\\.)*)"|([^\s,]+))/) { found[m.1.lowercased()] = m.2.map { $0.replacingOccurrences(of: "\\\"", with: "\"") } ?? m.3.map(String.init) }
        return (found["resource_metadata"], found["scope"])
    }

    /// Asks without a token. An answer means that the server needs no sign-in. A 401 says where its metadata is, and without that the known places are tried.
    @concurrent func probe(_ address: String) async throws -> Probe {
        guard let resource = Self.canonical(address), let server = URL(string: address) else { throw OAuthFault("The address of this service is not valid.") }
        var r = URLRequest(url: server)
        r.httpMethod = "POST"
        r.setValue("application/json", forHTTPHeaderField: "Content-Type"); r.setValue("application/json, text/event-stream", forHTTPHeaderField: "Accept")
        r.httpBody = Data(#"{"jsonrpc":"2.0","id":0,"method":"initialize","params":{"protocolVersion":"2025-03-26","capabilities":{},"clientInfo":{"name":"caboose","version":"0.1"}}}"#.utf8)
        let head = try await Self.head(r)
        if (200..<300).contains(head.statusCode) { return .open }
        let said: (metadata: String?, scope: String?) = head.statusCode == 401 ? Self.challenge(head.value(forHTTPHeaderField: "WWW-Authenticate")) : (nil, nil)

        let here = Self.origin(server), known = "/.well-known/oauth-protected-resource"
        var about: JSON?
        for u in [said.metadata, here + known + Self.path(server), here + known].compactMap(\.self) where about == nil { about = try await Self.document(u, for: server) }
        if let r = about?["resource"]?.text, !Self.same(r, resource) { throw OAuthFault("The sign-in is meant for another address, so Caboose stopped. Check the address.") }
        // An older server signs people in itself and publishes nothing.
        let issuer = about?["authorization_servers"]?.items?.first?.text ?? here
        let service = try Self.secure(issuer, for: server)

        var meta: JSON?
        for u in Self.places(service) where meta == nil { meta = try await Self.document(u, for: server) }
        guard let meta else {
            guard about == nil else { throw OAuthFault("The service does not say how to sign in.") }
            return .protected(SignIn(resource: resource, issuer: here, authorize: here + "/authorize", token: here + "/token", scope: said.scope ?? ""), register: here + "/register")
        }
        guard let named = meta["issuer"]?.text, Self.same(named, issuer) else { throw OAuthFault("The sign-in page does not belong to this service, so Caboose stopped.") }
        func texts(_ j: JSON?, _ k: String) -> [String] { j?[k]?.items?.compactMap(\.text) ?? [] }
        guard texts(meta, "code_challenge_methods_supported").contains("S256") else { throw OAuthFault("This sign-in is not protected well enough, so Caboose does not use it. Whoever runs the service has to add PKCE.") }
        guard let authorize = meta["authorization_endpoint"]?.text else { throw OAuthFault("The service does not say where to sign in.") }
        guard let token = meta["token_endpoint"]?.text else { throw OAuthFault("The service does not say how to finish the sign-in.") }
        let register = meta["registration_endpoint"]?.text
        for u in [authorize, token] + (register.map { [$0] } ?? []) { try Self.secure(u, for: server) }
        var scope = said.scope.map { $0.split(separator: " ").map(String.init) } ?? texts(about, "scopes_supported")
        // Some services give a refresh token only when this is asked for.
        if texts(meta, "scopes_supported").contains("offline_access"), !scope.contains("offline_access") { scope.append("offline_access") }
        return .protected(SignIn(resource: resource, issuer: named, authorize: authorize, token: token, scope: scope.joined(separator: " ")), register: register)
    }
    private static func places(_ issuer: URL) -> [String] {
        let o = origin(issuer), p = path(issuer), bare = p.hasSuffix("/") ? String(p.dropLast()) : p
        let a = "/.well-known/oauth-authorization-server", b = "/.well-known/openid-configuration"
        if p.isEmpty { return [o + a, o + b] }
        let paths = p == bare ? [p] : [p, bare]
        return paths.map { o + a + $0 } + paths.map { o + b + $0 } + paths.map { o + $0 + b }
    }

    // MARK: Asking it

    /// Registers the app as a client without a secret.
    @concurrent func register(at endpoint: String) async throws -> (client: String, secret: String) {
        let body = JSON.obj(("client_name", .string("Caboose")), ("redirect_uris", .array([.string(Self.redirect)])), ("grant_types", .array([.string("authorization_code"), .string("refresh_token")])),
                            ("response_types", .array([.string("code")])), ("token_endpoint_auth_method", .string("none")), ("application_type", .string("native")))
        let (code, o) = try await Self.post(endpoint, body.encoded, "application/json")
        guard (200..<300).contains(code) else { throw OAuthFault("The service did not accept Caboose (\(code)).") }
        guard let id = o?["client_id"]?.text else { throw OAuthFault("The service did not finish adding Caboose.") }
        return (id, o?["client_secret"]?.text ?? "")
    }

    func page(_ s: SignIn, challenge: String, state: String) -> URL? {
        var items = ["response_type": "code", "client_id": s.client, "redirect_uri": Self.redirect, "code_challenge": challenge, "code_challenge_method": "S256", "state": state, "resource": s.resource].sorted { $0.key < $1.key }.map { URLQueryItem(name: $0.key, value: $0.value) }
        if !s.scope.isEmpty { items.append(URLQueryItem(name: "scope", value: s.scope)) }
        return URL(string: s.authorize)?.appending(queryItems: items)
    }

    func exchange(_ s: SignIn, code: String, verifier: String) async throws -> Grant { try await grant(s, ["grant_type": "authorization_code", "code": code, "redirect_uri": Self.redirect, "code_verifier": verifier]) }
    func refresh(_ s: SignIn) async throws -> Grant { try await grant(s, ["grant_type": "refresh_token", "refresh_token": s.refresh]) }

    /// The fields of a form, or of the query of an address.
    static func form(_ fields: [(String, String)]) -> String {
        let safe = CharacterSet(charactersIn: "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-._~")
        return fields.map { "\($0)=\($1.addingPercentEncoding(withAllowedCharacters: safe) ?? "")" }.joined(separator: "&")
    }

    @concurrent private func grant(_ s: SignIn, _ form: [String: String]) async throws -> Grant {
        var f = form
        f["client_id"] = s.client; f["resource"] = s.resource
        if !s.clientSecret.isEmpty { f["client_secret"] = s.clientSecret }
        let body = Self.form(f.sorted { $0.key < $1.key }.map { ($0.key, $0.value) })
        let (code, o) = try await Self.post(s.token, body, "application/x-www-form-urlencoded")
        guard (200..<300).contains(code) else {
            switch o?["error"]?.text {
            case "invalid_grant": throw OAuthFault("The sign-in is no longer valid.", .grant)
            case "invalid_client": throw OAuthFault("The sign-in is no longer valid.", .client)
            default: break
            }
            throw code >= 500 || code == 429 ? OAuthFault("The sign-in does not answer now (\(code)). Try again later.", .network) : OAuthFault("The sign-in was refused (\(code)). Try again.")
        }
        guard let access = o?["access_token"]?.text, !access.isEmpty else { throw OAuthFault("The sign-in did not finish. Try again.") }
        if let t = o?["token_type"]?.text, t.lowercased() != "bearer" { throw OAuthFault("The sign-in finished in a way that Caboose does not know.") }
        return Grant(access: access, refresh: o?["refresh_token"]?.text ?? "", seconds: o?["expires_in"]?.count ?? 0, scope: o?["scope"]?.text ?? "")
    }

    // MARK: Requests

    private static let away = OAuthFault("The sign-in page cannot be reached. Check the connection.", .network)
    /// Only the first line and the headers, because a server may keep the answer to a first message open.
    private static func head(_ r: URLRequest) async throws -> HTTPURLResponse {
        do {
            let (bytes, resp) = try await http.bytes(for: r, delegate: SameHost())
            bytes.task.cancel()
            if let h = resp as? HTTPURLResponse { return h }
        } catch { try Task.checkCancellation() }
        throw OAuthFault("Could not reach the service.", .network)
    }
    private static func document(_ url: String, for server: URL) async throws -> JSON? {
        let u = try secure(url, for: server)
        var r = URLRequest(url: u)
        r.setValue("application/json", forHTTPHeaderField: "Accept")
        guard let (data, resp) = try? await http.data(for: r), (resp as? HTTPURLResponse)?.statusCode == 200 else { try Task.checkCancellation(); return nil }
        // A redirect must not lead from https to http.
        try secure(resp.url?.absoluteString, for: server)
        let o = JSON.parse(String(decoding: data, as: UTF8.self))
        return o?.fields == nil ? nil : o
    }
    private static func post(_ url: String, _ body: String, _ type: String) async throws -> (Int, JSON?) {
        guard let u = URL(string: url) else { throw OAuthFault("The sign-in page has an address that does not work.") }
        var r = URLRequest(url: u)
        r.httpMethod = "POST"; r.httpBody = Data(body.utf8)
        r.setValue(type, forHTTPHeaderField: "Content-Type"); r.setValue("application/json", forHTTPHeaderField: "Accept")
        do {
            let (data, resp) = try await http.data(for: r, delegate: SameHost())
            return ((resp as? HTTPURLResponse)?.statusCode ?? 0, JSON.parse(String(decoding: data, as: UTF8.self)))
        } catch { try Task.checkCancellation(); throw away }
    }
}
