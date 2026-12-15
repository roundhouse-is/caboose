import Foundation
import Security

/// OpenAI's sign-in and the part of its API that a ChatGPT plan uses, in memory, on a `StandIn`: `/chatgpt-auth` and `/chatgpt`. It behaves
/// as their pages say. Nothing of it was recorded from an account.
nonisolated final class PlanStandIn: @unchecked Sendable {
    let web: StandIn
    private let lock = NSRecursiveLock()
    private let key: SecKey
    /// What it gives out and takes. A refresh token is taken once.
    var access = "a0", refresh = "r0", scope = "openid profile email offline_access resource.invoke chatgpt.tokens.use.direct"
    var client = "app_1", subject = "user-1", email = "sam@example.net"
    /// The nonce of the last page, which the next ID token carries.
    var nonce = "n"
    /// Changes the claims of the next ID tokens.
    var claims: @Sendable (inout [String: Any]) -> Void = { _ in }
    /// Answers in the place of the token endpoint, or nil for the usual answer.
    var token: @Sendable ([String: String]) -> StandIn.Reply? = { _ in nil }
    /// What the page does with the person: nil goes back with a code.
    var page: @Sendable ([String: String]) -> String? = { _ in nil }
    var chat: @Sendable (StandIn.Request) -> StandIn.Reply = { _ in PlanStandIn.stream(["Hello."]) }
    var revoke: @Sendable () -> StandIn.Reply = { .json(200, "{}") }
    private(set) var forms: [[String: String]] = [], renewals = 0

    var issuer: String { "\(web.url)/chatgpt-auth" }

    init(_ web: StandIn) {
        self.web = web
        key = SecKeyCreateRandomKey([kSecAttrKeyType: kSecAttrKeyTypeRSA, kSecAttrKeySizeInBits: 2048] as CFDictionary, nil)!
        for p in ["/api/accounts/authorize", "/api/accounts/oauth/token", "/api/accounts/oauth/revoke", "/.well-known/jwks.json", "/.well-known/openid-configuration"] { web.on("/chatgpt-auth" + p) { [unowned self] in answer($0) } }
        for p in ["/v1/models", "/v1/responses"] { web.on("/chatgpt" + p) { [unowned self] in answer($0) } }
    }
    private func locked<T>(_ f: () -> T) -> T { lock.lock(); defer { lock.unlock() }; return f() }
    func with(_ f: (PlanStandIn) -> Void) { locked { f(self) } }

    static func error(_ status: Int, _ code: String) -> StandIn.Reply { .json(status, #"{"error":{"code":"\#(code)","message":"No."}}"#) }
    /// An answer in the Responses format, in these pieces.
    static func stream(_ words: [String]) -> StandIn.Reply {
        let text = words.map { StandIn.Reply.event(#"{"type":"response.output_text.delta","output_index":0,"content_index":0,"delta":\#(quoted($0))}"#) }
        return StandIn.Reply(pieces: text + [StandIn.Reply.event(#"{"type":"response.completed","response":{"status":"completed","model":"gpt-6.2-sol","output":[],"usage":{"input_tokens":120,"input_tokens_details":{"cached_tokens":64},"output_tokens":9}}}"#)])
    }
    static func lines(_ all: [String]) -> StandIn.Reply { StandIn.Reply(pieces: [Data((all.joined(separator: "\n") + "\n").utf8)]) }
    private static func quoted(_ s: String) -> String { String(decoding: try! JSONEncoder().encode(s), as: UTF8.self) }
    static let models = #"{"models":[{"slug":"gpt-6.2-sol","display_name":"GPT-6.2 Sol","visibility":"list"},{"slug":"hidden-one","display_name":"Hidden","visibility":"hide"},{"slug":"gpt-6.1-sol","display_name":"GPT-6.1 Sol","visibility":"list"}]}"#

    private static func form(_ s: String) -> [String: String] {
        Dictionary((URLComponents(string: "http://h/?" + s.replacing("+", with: "%20"))?.queryItems ?? []).map { ($0.name, $0.value ?? "") }) { a, _ in a }
    }
    private static func plain(_ d: Data) -> String { d.base64EncodedString().replacing("+", with: "-").replacing("/", with: "_").replacing("=", with: "") }

    /// The key list, with the two numbers of the public key.
    var keys: String {
        let der = SecKeyCopyExternalRepresentation(SecKeyCopyPublicKey(key)!, nil)! as Data
        var at = der.startIndex
        func length() -> Int {
            let first = Int(der[at]); at += 1
            guard first & 0x80 != 0 else { return first }
            var n = 0
            for _ in 0..<(first & 0x7F) { n = n << 8 | Int(der[at]); at += 1 }
            return n
        }
        func number() -> Data { at += 1; let n = length(); defer { at += n }; return Data(der[at..<at + n].drop { $0 == 0 }) }
        at += 1; _ = length()
        let n = number(), e = number()
        return #"{"keys":[{"kty":"RSA","kid":"k1","alg":"RS256","use":"sig","n":"\#(Self.plain(n))","e":"\#(Self.plain(e))"}]}"#
    }
    /// An ID token as OpenAI signs it, for `client`.
    func id(client: String? = nil, head: String = #"{"alg":"RS256","kid":"k1"}"#) -> String {
        let now = Int(Date().timeIntervalSince1970)
        var c: [String: Any] = ["iss": issuer, "aud": client ?? self.client, "sub": subject, "email": email, "nonce": nonce, "iat": now, "exp": now + 3600]
        claims(&c)
        let body = Self.plain(Data(head.utf8)) + "." + Self.plain(try! JSONSerialization.data(withJSONObject: c))
        let signed = SecKeyCreateSignature(key, .rsaSignatureMessagePKCS1v15SHA256, Data(body.utf8) as CFData, nil)! as Data
        return body + "." + Self.plain(signed)
    }

    private func answer(_ r: StandIn.Request) -> StandIn.Reply {
        locked {
            let u = URLComponents(string: r.path)!, path = u.path
            switch path {
            case "/chatgpt-auth/api/accounts/authorize":
                let q = Dictionary((u.queryItems ?? []).map { ($0.name, $0.value ?? "") }) { a, _ in a }
                nonce = q["nonce"] ?? ""
                let issued = q["client_id"] == "dynamic_agent_client" ? "&client_id=\(client)" : ""
                let back = page(q) ?? "code=c1&state=\(q["state"] ?? "")\(issued)"
                return .init(code: 302, type: "text/html", headers: ["Location": "\(q["redirect_uri"] ?? "")?\(back)"], pieces: [])
            case "/chatgpt-auth/.well-known/jwks.json": return .json(200, keys)
            case "/chatgpt-auth/.well-known/openid-configuration": return .json(200, #"{"issuer":"\#(issuer)","revocation_endpoint":"\#(issuer)/api/accounts/oauth/revoke"}"#)
            case "/chatgpt-auth/api/accounts/oauth/revoke": forms.append(Self.form(r.body)); return revoke()
            case "/chatgpt-auth/api/accounts/oauth/token":
                let f = Self.form(r.body)
                forms.append(f)
                return token(f) ?? grant(f)
            default:
                guard r.headers["authorization"] == "Bearer \(access)" else { return Self.error(401, "invalid_token") }
                return path == "/chatgpt/v1/models" ? .json(200, Self.models) : chat(r)
            }
        }
    }
    /// Rotates the refresh token, and takes each of them once.
    func grant(_ f: [String: String]) -> StandIn.Reply {
        locked {
            if f["grant_type"] == "refresh_token" {
                if f["refresh_token"] != refresh { return .json(400, #"{"error":"refresh_token_reused"}"#) }
                renewals += 1
            }
            refresh += "+"; access += "+"
            var o: [String: Any] = ["access_token": access, "refresh_token": refresh, "token_type": "Bearer", "expires_in": 3600, "scope": scope]
            if f["grant_type"] != "refresh_token" { o["id_token"] = id(client: f["client_id"]) }
            return .json(200, String(decoding: try! JSONSerialization.data(withJSONObject: o), as: UTF8.self))
        }
    }
}
