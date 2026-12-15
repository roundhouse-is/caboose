import Foundation

/// The way OpenAI opens a ChatGPT plan to open source apps: https://developers.openai.com/siwc/token-sharing-open-source.md. Caboose uses
/// only what these pages name, and only the client id that OpenAI issues to it at the first sign-in.
nonisolated enum ChatGpt {
    static let name = "ChatGPT", plan = "ChatGPT plan"
    /// The word for this sign-in in a backup, as on Android.
    static let login = "chatgpt"
    /// Where the first registration starts. It is never kept and never traded for a token.
    static let newClient = "dynamic_agent_client"
    static let planScope = "chatgpt.tokens.use.direct"
    static let scopes = "openid profile email offline_access resource.invoke \(planScope)"
    static let resource = "https://api.openai.com/v1"
    /// The way back. OpenAI lets only the port change later, so this path stays for good, and `localhost` in place of the number is refused.
    static let path = "/auth/callback", home = "127.0.0.1"
    /// The room for a chat while OpenAI does not say how much a model reads. It is no claim about a model: a request that is too long is
    /// refused and not cut, and then the number that is true is learned.
    static let room = 128_000
    /// What a person can see and limit there. It is no page that sells, see docs/reference/app-store-policy.md.
    static let usage = URL(string: "https://chatgpt.com/settings/usage")!
    static let needsPlan = "This needs ChatGPT Plus or Pro. The free plan does not work here."

    static var issuer: String { Service.base.isEmpty ? "https://auth.openai.com" : "\(Service.base)/chatgpt-auth" }

    // MARK: The server of a plan

    /// A plan has no address that a person knows, and its sign-in says who is meant. So its server has one of the app's own, which no typed
    /// address can be.
    static func address(_ id: String) -> String { "\(login)://\(id)" }
    static func owns(_ url: String) -> Bool { url.hasPrefix("\(login)://") }

    // MARK: The page

    /// The page to sign in on. A new registration has no `client`. `hint` and `email` belong to the account of `client`. `consent` asks for
    /// the permission again, only when the person wants that. The address can hold a token, so it is never logged.
    static func page(callback: String, host: String, state: String, nonce: String, challenge: String, client: String? = nil, hint: String = "", email: String = "", consent: Bool = false) -> URL {
        var q = [("client_id", client ?? newClient)]
        if client == nil { q.append(("agent_name_hint", "Caboose")) }
        q.append(("ext_agent_host_id", host))
        if client != nil, !hint.isEmpty { q.append(("id_token_hint", hint)) }
        if client != nil, !email.isEmpty { q.append(("login_hint", email)) }
        q += [("response_type", "code"), ("redirect_uri", callback), ("scope", scopes), ("resource", resource), ("state", state), ("nonce", nonce), ("code_challenge_method", "S256"), ("code_challenge", challenge)]
        if consent { q.append(("prompt", "consent")) }
        return URL(string: "\(issuer)/api/accounts/authorize?\(OAuth.form(q))")!
    }

    /// What the browser brought back.
    enum Reply: Equatable {
        case code(String, client: String)
        case denied
        /// It does not answer this sign-in, or names another client than the one that was asked for.
        case stranger
        /// OpenAI ended it with a code of its own, or left out what a first registration must have.
        case broken(String, missing: String = "")

        /// `client` is the issued id that was asked for, nil for a first registration.
        static func of(_ url: URL, state: String, client: String?) -> Reply {
            let q = URLComponents(url: url, resolvingAgainstBaseURL: false)?.queryItems ?? []
            func value(_ k: String) -> String? { q.first { $0.name == k }?.value }
            guard !state.isEmpty, value("state") == state else { return .stranger }
            if let e = value("error") { return e == "access_denied" ? .denied : .broken(e) }
            let code = value("code") ?? "", issued = value("client_id") ?? ""
            if code.isBlank { return .broken("", missing: "code") }
            if let client { return issued.isEmpty || issued == client ? .code(code, client: client) : .stranger }
            return issued.isBlank || issued == newClient ? .broken("", missing: "client id") : .code(code, client: issued)
        }
    }

    /// OpenAI's own word for a refusal, for a screenshot. Only something that looks like such a word is ever shown.
    static func fine(_ code: String, _ status: Int = 0) -> String {
        (code.wholeMatch(of: /[a-z][a-z0-9_]{2,59}/) != nil ? "OpenAI's code: \(code)" : "OpenAI gave no code") + (status > 0 ? " (\(status))" : "")
    }

    // MARK: Tokens

    /// What the token endpoint gave. `scopes` is nil when it did not say, which means they are as before.
    struct Tokens: CustomStringConvertible {
        let access: String, refresh: String, id: String, seconds: Int, scopes: Set<String>?, from: Date?
        var description: String { "Tokens(redacted)" }
    }
    /// Why it gave none. `code` is the word of the server, blank when it had none.
    struct Refused: Error, Equatable {
        let code: String, status: Int
        init(code: String = "", status: Int) { self.code = code; self.status = status }
    }

    /// Never to another address: a token that can be used once goes only where it was meant to go.
    final class Stay: NSObject, URLSessionTaskDelegate, Sendable {
        // The async form of this method crashes the compiler of Xcode 27.2.
        func urlSession(_ session: URLSession, task: URLSessionTask, willPerformHTTPRedirection response: HTTPURLResponse, newRequest: URLRequest, completionHandler: @escaping (URLRequest?) -> Void) { completionHandler(nil) }
    }
    private static let http: URLSession = {
        let c = URLSessionConfiguration.ephemeral
        c.httpCookieStorage = nil; c.urlCache = nil; c.timeoutIntervalForRequest = 30; c.timeoutIntervalForResource = 30
        return URLSession(configuration: c, delegate: Stay(), delegateQueue: nil)
    }()
    private static func ask(_ url: String, _ form: [(String, String)]? = nil) async throws -> (Int, String) {
        guard let u = URL(string: url) else { throw Refused(status: 0) }
        var r = URLRequest(url: u)
        if let form {
            r.httpMethod = "POST"; r.httpBody = Data(OAuth.form(form).utf8)
            r.setValue("application/x-www-form-urlencoded", forHTTPHeaderField: "Content-Type"); r.setValue("application/json", forHTTPHeaderField: "Accept")
        }
        let (d, resp) = try await http.data(for: r)
        return ((resp as? HTTPURLResponse)?.statusCode ?? 0, String(decoding: d, as: UTF8.self))
    }

    /// `bare`: an identity without an access token counts too. It is a sign-in that may not use a plan.
    private static func trade(_ form: [(String, String)], bare: Bool = false) async throws -> Tokens {
        let (status, text) = try await ask("\(issuer)/api/accounts/oauth/token", form), o = JSON.parse(text)
        guard status == 200 else { throw Refused(code: errorCode(o), status: status) }
        func word(_ k: String) -> String { o?[k]?.word ?? "" }
        let access = word("access_token"), kind = word("token_type")
        if access.isEmpty && !(bare && !word("id_token").isEmpty) || !kind.isEmpty && kind.lowercased() != "bearer" { throw Refused(status: status) }
        return Tokens(access: access, refresh: word("refresh_token"), id: word("id_token"), seconds: Int(word("expires_in")) ?? 3_600,
                      scopes: word("scope").isBlank ? nil : Set(word("scope").split(separator: " ").map(String.init)), from: Double(word("earliest_refresh_at")).map { Date(timeIntervalSince1970: $0) })
    }
    /// `error` is a word in OAuth and an object with a code in the API, and both were seen on their pages.
    static func errorCode(_ o: JSON?) -> String { let e = o?["error"]; return e?.text ?? (e?["code"] ?? e?["type"])?.word ?? o?["code"]?.word ?? "" }

    static func exchange(_ client: String, code: String, verifier: String, callback: String) async throws -> Tokens {
        try await trade([("grant_type", "authorization_code"), ("client_id", client), ("code", code), ("code_verifier", verifier), ("redirect_uri", callback), ("resource", resource)], bare: true)
    }
    /// Without a scope, so what was granted stays.
    static func refresh(_ client: String, _ token: String) async throws -> Tokens { try await trade([("grant_type", "refresh_token"), ("client_id", client), ("refresh_token", token), ("resource", resource)]) }

    private static func page(_ path: String) async throws -> String {
        let (status, text) = try await ask(issuer + path)
        if status != 200 { throw Refused(status: status) }
        return text
    }
    static func signingKeys() async throws -> String { try await page("/.well-known/jwks.json") }

    /// Ends the sign-in at OpenAI. False when it did not say so. The place for it comes from their own description and has to be on the same host.
    static func revoke(_ client: String, _ token: String) async throws -> Bool {
        let home = URL(string: issuer)
        guard let at = JSON.parse(try await page("/.well-known/openid-configuration"))?["revocation_endpoint"]?.text, let u = URL(string: at), u.host() == home?.host(), u.scheme == home?.scheme else { return false }
        let (status, _) = try await ask(at, [("token", token), ("token_type_hint", "refresh_token"), ("client_id", client)])
        if status >= 500 { throw Refused(status: status) }
        return status == 200
    }

    // MARK: Models

    /// The models of the account in the order of OpenAI, without those that are not meant to be shown. Nil when `body` is no such list.
    static func list(_ body: String, url: String) -> ModelList? {
        guard let rows = JSON.parse(body)?["models"]?.items else { return nil }
        let shown = rows.filter { $0["visibility"]?.text == "list" }
        var l = ModelList.parse(Data(JSON.obj(("models", .array(shown))).encoded.utf8), url: url) ?? ModelList(url: url)
        l.kinds = true; l.roundhouse = false; l.program = nil; l.ordered = true
        for i in l.models.indices {
            // This way serves chats and takes tools, whatever a name looks like.
            l.models[i].kind = Job.chat.kind; l.models[i].tools = l.models[i].tools ?? true
            if l.models[i].window == 0 { l.models[i].window = room }
            l.models[i].title = shown.first { $0["slug"]?.text == l.models[i].id }?["display_name"]?.text
        }
        return l
    }
}
