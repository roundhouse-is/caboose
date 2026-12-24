import Foundation
import Testing
@testable import Caboose

@Suite(.serialized)
struct KagiSignInTests {
    private nonisolated final class MockState: @unchecked Sendable {
        let lock = NSLock()
        var access = "kagi-access-1"
        var refresh = "kagi-refresh-1"
        var pollCount = 0
    }

    private func setupStandIn(
        withDeviceEndpoint: Bool = false,
        mcpStatus: Int = 200,
        mcpTools: String = #"[{"name":"kagi_search_fetch","inputSchema":{"type":"object","properties":{"queries":{"type":"array","items":{"type":"string"}},"limit":{"type":"integer"}},"required":["queries"]}},{"name":"kagi_extract","inputSchema":{"type":"object","properties":{"urls":{"type":"array"}}}}]"#,
        mcpCallReply: String = #"{"meta":{"ms":42},"data":{"search":[{"title":"Kagi Result","url":"https://example.org/kagi","snippet":"From <b>Kagi</b> MCP","published":"2026-12-17"}]}}"#
    ) throws -> StandIn {
        let s = try StandIn()
        let base = s.url
        let st = MockState()

        s.on("/.well-known/oauth-protected-resource/kagi-mcp") { _ in
            .json(200, #"{"resource":"\#(base)/kagi-mcp","authorization_servers":["\#(base)/kagi-auth"],"scopes_supported":["kagi.mcp"]}"#)
        }
        s.on("/.well-known/oauth-authorization-server/kagi-auth") { _ in
            let dev = withDeviceEndpoint ? #""device_authorization_endpoint":"\#(base)/kagi-auth/oauth/v2/device_authorization","# : ""
            return .json(200, #"{"issuer":"\#(base)/kagi-auth","authorization_endpoint":"\#(base)/kagi-auth/oauth/v2/authorize","token_endpoint":"\#(base)/kagi-auth/oauth/v2/token","revocation_endpoint":"\#(base)/kagi-auth/oauth/v2/revoke",\#(dev)"scopes_supported":["openid","offline_access","kagi.mcp"],"code_challenge_methods_supported":["S256"]}"#)
        }
        s.on("/kagi-auth/oauth/v2/token") { req in
            let (acc, ref, shouldWait) = st.lock.withLock { () -> (String, String, Bool) in
                if req.body.contains("device_code") {
                    st.pollCount += 1
                    if st.pollCount == 1 { return (st.access, st.refresh, true) }
                }
                if req.body.contains("grant_type=refresh_token") {
                    st.access = "kagi-access-2"
                    st.refresh = "kagi-refresh-2"
                }
                return (st.access, st.refresh, false)
            }
            if shouldWait { return .json(400, #"{"error":"authorization_pending"}"#) }
            return .json(200, #"{"access_token":"\#(acc)","refresh_token":"\#(ref)","token_type":"Bearer","expires_in":3600,"scope":"openid offline_access kagi.mcp"}"#)
        }
        s.on("/kagi-auth/oauth/v2/device_authorization") { _ in
            .json(200, #"{"device_code":"dev-code-1","user_code":"KQTR-WM4P","verification_uri":"\#(base)/device","expires_in":300,"interval":1}"#)
        }
        s.on("/kagi-auth/oauth/v2/revoke") { _ in .json(200, "{}") }
        s.on("/kagi-api/search") { _ in .json(401, "{}") }
        s.on("/kagi-mcp") { req in
            let method = JSON.parse(req.body)?["method"]?.text ?? ""
            let acc = st.lock.withLock { st.access }
            let auth = req.headers["authorization"] ?? ""
            if auth != "Bearer \(acc)" {
                var r = StandIn.Reply.json(401, #"{"error":"invalid_token"}"#)
                r.headers["WWW-Authenticate"] = #"Bearer resource_metadata="\#(base)/.well-known/oauth-protected-resource/kagi-mcp", scope="kagi.mcp""#
                return r
            }
            if mcpStatus != 200 {
                return .json(mcpStatus, #"{"error":"family_member_not_owner","message":"Only the owner can use API keys"}"#)
            }
            let id = JSON.parse(req.body)?["id"]?.count ?? 1
            switch method {
            case "initialize":
                var r = StandIn.Reply.json(200, #"{"jsonrpc":"2.0","id":\#(id),"result":{"protocolVersion":"2025-03-26","capabilities":{}}}"#)
                r.headers["Mcp-Session-Id"] = "kagi-sess-1"
                return r
            case "notifications/initialized":
                return .json(202, "")
            case "tools/list":
                return .json(200, #"{"jsonrpc":"2.0","id":\#(id),"result":{"tools":\#(mcpTools)}}"#)
            case "tools/call":
                let encoded = String(decoding: try! JSONEncoder().encode(mcpCallReply), as: UTF8.self)
                return .json(200, #"{"jsonrpc":"2.0","id":\#(id),"result":{"content":[{"type":"text","text":\#(encoded)}]}}"#)
            default:
                return .json(400, "")
            }
        }
        return s
    }

    @Test func pkceAuthURLAndReplyChecks() throws {
        let verifier = "dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"
        let challenge = PKCE.challenge(verifier)
        #expect(challenge == "E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM")
        let d = KagiAuth.Discovery(
            mcpURL: "https://mcp.kagi.com/mcp",
            resource: "https://mcp.kagi.com/mcp",
            issuer: "https://account.kagi.com",
            authorizationEndpoint: "https://account.kagi.com/oauth/v2/authorize",
            tokenEndpoint: "https://account.kagi.com/oauth/v2/token",
            scope: "openid offline_access kagi.mcp",
            probeStatus: 401
        )
        let u = try #require(KagiAuth.authorizationURL(d, redirectURI: "http://127.0.0.1:41234/signed-in", challenge: challenge, state: "st-1"))
        let q = URLComponents(url: u, resolvingAgainstBaseURL: false)?.queryItems ?? []
        func param(_ n: String) -> String? { q.first { $0.name == n }?.value }
        #expect(param("client_id") == "393794653092071821")
        #expect(param("code_challenge_method") == "S256")
        #expect(param("code_challenge") == challenge)
        #expect(param("resource") == "https://mcp.kagi.com/mcp")
        #expect(param("state") == "st-1")
        #expect(!u.absoluteString.contains(verifier))

        #expect(KagiAuth.Reply.of(URL(string: "is.roundhouse.caboose:/signed-in?code=c1&state=st-1&iss=https://account.kagi.com")!, state: "st-1", issuer: "https://account.kagi.com") == .code("c1"))
        #expect(KagiAuth.Reply.of(URL(string: "is.roundhouse.caboose:/signed-in?code=c1&state=other")!, state: "st-1") == .stranger)
        #expect(KagiAuth.Reply.of(URL(string: "is.roundhouse.caboose:/signed-in?code=c1&state=st-1&iss=https://evil.example")!, state: "st-1", issuer: "https://account.kagi.com") == .stranger)
        #expect(KagiAuth.Reply.of(URL(string: "is.roundhouse.caboose:/signed-in?error=access_denied&state=st-1")!, state: "st-1") == .denied)
        #expect(KagiAuth.Reply.of(URL(string: "is.roundhouse.caboose:/signed-in?error=invalid_client&state=st-1")!, state: "st-1") == .refused("invalid_client"))
    }

    @Test func keychainSealingAndRedaction() throws {
        Keychain.remove("session", in: .kagi)
        let session = KagiSession(
            mcpURL: "https://mcp.kagi.com/mcp",
            resource: "https://mcp.kagi.com/mcp",
            issuer: "https://account.kagi.com",
            tokenEndpoint: "https://account.kagi.com/oauth/v2/token",
            accessToken: "secret-kagi-access",
            refreshToken: "secret-kagi-refresh"
        )
        #expect(String(describing: session) == "KagiSession(redacted)")
        try Keychain.save("secret-kagi-access", for: "kagi-test", in: .kagi)
        #expect(Keychain.read("kagi-test", in: .kagi) == "secret-kagi-access")
        Keychain.remove("kagi-test", in: .kagi)
        #expect(Keychain.read("kagi-test", in: .kagi) == nil)
    }

    @Test @MainActor func loopbackSignInSearchThroughMcpAndSignOut() async throws {
        Keychain.remove("session", in: .kagi)
        KagiAuth.spike.reset()
        SearchProvider.resetCache()
        let s = try setupStandIn()
        var chosenBy = ""
        let kagi = KagiSignIn(onSearchBy: { chosenBy = $0 })

        try await Service.$base.withValue(s.url) {
            await kagi.begin { page in
                let q = URLComponents(url: page, resolvingAgainstBaseURL: false)?.queryItems ?? []
                let cb = q.first { $0.name == "redirect_uri" }?.value ?? ""
                let st = q.first { $0.name == "state" }?.value ?? ""
                let replyURL = URL(string: "\(cb)?code=auth-code-1&state=\(st)")!
                let noRedirect = URLSession(configuration: .ephemeral, delegate: NoRedirect(), delegateQueue: nil)
                let (_, resp) = try await noRedirect.data(from: replyURL)
                let loc = (resp as? HTTPURLResponse)?.value(forHTTPHeaderField: "Location") ?? ""
                return URL(string: loc)!
            }

            #expect(kagi.state == .signedIn)
            #expect(kagi.isSignedIn)
            #expect(chosenBy == "kagi")
            #expect(!s.requests.contains { $0.path == "/kagi-mcp" && $0.body.contains("tools/call") })

            var settings = Settings()
            settings.searchBy = "kagi"
            settings.searchFreeFallback = true
            let engine = SearchEngine(
                settings: settings,
                login: { _ in SearchLoginValue() },
                kagiBearer: { kagi.bearer() },
                kagiMcpURL: s.url + "/kagi-mcp"
            )
            let out = await engine.run("heat pump test")
            #expect(out.hits.count == 1)
            #expect(out.hits[0].service == "Kagi")
            #expect(out.hits[0].title == "Kagi Result")
            #expect(out.hits[0].date == "2026-12-17")

            let callReq = try #require(s.requests.last { $0.path == "/kagi-mcp" && $0.body.contains("tools/call") })
            #expect(callReq.body.contains("kagi_search_fetch"))
            #expect(callReq.body.contains(#""limit":6"#))
            #expect(!callReq.body.contains("extract_count"))
            #expect(callReq.headers["user-agent"] == Web.appAgent)

            let restCode = await kagi.runSpikeRestProbe()
            #expect(restCode == 401)
            let summary = KagiAuth.spike.report.summaryText()
            #expect(!summary.contains("kagi-access-1"))
            #expect(!summary.contains("heat pump"))

            await kagi.signOut(clearChoice: true)
            #expect(!kagi.isSignedIn)
            #expect(chosenBy == "")
            #expect(kagi.signOutNote)
            #expect(s.requests.contains { $0.path == "/kagi-auth/oauth/v2/revoke" })
        }
    }

    @Test @MainActor func familyMemberRefusalAndRefusedKeyCheck() async throws {
        Keychain.remove("session", in: .kagi)
        KagiAuth.spike.reset()
        let s = try setupStandIn(mcpStatus: 403)
        let kagi = KagiSignIn()

        try await Service.$base.withValue(s.url) {
            await kagi.begin { page in
                let q = URLComponents(url: page, resolvingAgainstBaseURL: false)?.queryItems ?? []
                let cb = q.first { $0.name == "redirect_uri" }?.value ?? ""
                let st = q.first { $0.name == "state" }?.value ?? ""
                let noRedirect = URLSession(configuration: .ephemeral, delegate: NoRedirect(), delegateQueue: nil)
                let (_, resp) = try await noRedirect.data(from: URL(string: "\(cb)?code=fam-code&state=\(st)")!)
                return URL(string: (resp as? HTTPURLResponse)?.value(forHTTPHeaderField: "Location") ?? "")!
            }
            #expect(kagi.state == .familyMember)
            #expect(!kagi.isSignedIn)
            #expect(KagiAuth.spike.report.row(KagiSpikeID.errorShape)?.httpStatus == 403)

            let keyCheck = await KagiAuth.checkKey("bad-kagi-key", mcp: s.url + "/kagi-mcp")
            #expect(keyCheck == .refused(stage: "initialize", httpStatus: 401))
            #expect(!s.requests.contains { $0.body.contains("tools/call") })
        }
    }

    @Test @MainActor func aNewSignInThatDoesNotWorkKeepsTheOldOne() async throws {
        defer { Keychain.remove("session", in: .kagi) }
        for (code, want) in [(402, KagiSignIn.State.noCredit),
                             (429, .failed("Not signed in", "Kagi takes no more for now. Try again in a few minutes. If this lasts, your limit at Kagi may be reached.")),
                             (401, .failed("Not signed in", "Kagi did not accept the new sign-in. Try again.")),
                             (403, .failed("Not signed in", "Kagi does not allow this. It gave no reason.")),
                             (503, .failed("Not signed in", "Kagi has a fault of its own (503). Try again later."))] {
            let s = try setupStandIn(), kagi = KagiSignIn()
            s.on("/kagi-mcp") { _ in .json(code, #"{"error":"x"}"#) }
            let old = KagiSession(mcpURL: s.url + "/kagi-mcp", resource: s.url + "/kagi-mcp", issuer: s.url + "/kagi-auth", tokenEndpoint: s.url + "/kagi-auth/oauth/v2/token", accessToken: "old-access", refreshToken: "old-refresh")
            kagi.seed(old, state: .idle)
            try await Service.$base.withValue(s.url) {
                await kagi.begin { page in
                    let q = URLComponents(url: page, resolvingAgainstBaseURL: false)?.queryItems ?? []
                    func item(_ n: String) -> String { q.first { $0.name == n }?.value ?? "" }
                    let once = URLSession(configuration: .ephemeral, delegate: NoRedirect(), delegateQueue: nil)
                    let (_, resp) = try await once.data(from: URL(string: "\(item("redirect_uri"))?code=c&state=\(item("state"))")!)
                    return URL(string: (resp as? HTTPURLResponse)?.value(forHTTPHeaderField: "Location") ?? "")!
                }
            }
            #expect(kagi.state == want, "\(code)")
            #expect(kagi.session == old && kagi.isSignedIn, "\(code)")
        }
    }

    @Test @MainActor func aWaitForTheCodeOutlastsAFaultOnTheWay() async throws {
        let s = try StandIn()
        let d = KagiAuth.Discovery(mcpURL: s.url, resource: s.url, issuer: s.url, authorizationEndpoint: s.url, tokenEndpoint: s.url + "/token", scope: "", probeStatus: 401)
        func ask(_ r: StandIn.Reply) async -> String { s.on("/token") { _ in r }; return "\(await KagiAuth.pollDeviceCode(d, deviceCode: "dev"))" }
        var lost = StandIn.Reply.json(200, ""); lost.silent = true
        #expect(await ask(.json(503, "")) == "pending")
        #expect(await ask(.json(429, "")) == "slowDown")
        #expect(await ask(lost) == "pending")
        #expect(await ask(.json(400, #"{"error":"access_denied"}"#)) == "denied")
        #expect(await ask(.json(400, #"{"error":"invalid_grant"}"#)).hasPrefix("failed"))
    }

    @Test @MainActor func deviceCodeFallbackAndResearchPrice() async throws {
        Keychain.remove("session", in: .kagi)
        KagiAuth.spike.reset()
        let s = try setupStandIn(withDeviceEndpoint: true)
        let kagi = KagiSignIn()

        try await Service.$base.withValue(s.url) {
            await kagi.startDeviceCode(mcpURL: s.url + "/kagi-mcp")
            let deadline = Date.now.addingTimeInterval(6)
            while kagi.state != .signedIn && Date.now < deadline {
                try await Task.sleep(for: .milliseconds(50))
            }
            #expect(kagi.state == .signedIn)
            #expect(KagiAuth.spike.report.row(KagiSpikeID.loopback)?.state == .fallback)
        }
        #expect(KagiPrice.planLine(16) == "Searches with Kagi: 16, about $0.19. Kagi bills them.")
    }
}
