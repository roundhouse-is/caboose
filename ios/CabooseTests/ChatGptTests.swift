import Foundation
import Testing
@testable import Caboose

/// The cases of `chatgpt.json`, which the Android app runs too.
struct ResponsesTests {
    private let cases: JSON
    init() throws { cases = try vectors("chatgpt") }
    private func each(_ k: String) -> [JSON] { cases[k]?.items ?? [] }
    private func body(_ c: JSON) -> String { ResponsesBody.of("m", c["messages"]?.items ?? [], tools: c["tools"]?.items ?? [], choice: c["choice"]?.text ?? "auto").encoded }

    @Test func everyRequestIsWrittenByteForByte() {
        #expect(each("requests").count == 8)
        for c in each("requests") { #expect(body(c) == c["body"]?.encoded, "\(c["name"]?.text ?? "")") }
    }
    @Test func oneTurnIsTheBeginningOfTheNext() {
        let two = each("requests").prefix(2).map(body)
        #expect(two[1].hasPrefix(String(two[0].dropLast(2))))
    }
    @Test func nothingIsSentThatThisWayRefuses() throws {
        let no: Set = ["background", "conversation", "max_output_tokens", "max_tool_calls", "metadata", "moderation", "multi_agent", "prompt", "prompt_cache_retention", "safety_identifier", "temperature", "top_logprobs", "top_p", "truncation", "user", "previous_response_id"]
        for c in each("requests") {
            let b = try #require(JSON.parse(body(c)))
            #expect(Set(b.fields?.map(\.key) ?? []).isDisjoint(with: no) && b["store"] == .bool(false) && b["stream"] == .bool(true))
            #expect(!(b["input"]?.items ?? []).contains { $0["role"]?.text == "system" })
        }
    }
    @Test func aLongIdOfAnotherServerIsShortenedTheSameWayInBothPlaces() throws {
        let long = String(repeating: "x", count: 90)
        let m = try #require(JSON.parse(#"[{"role":"assistant","content":"","tool_calls":[{"id":"\#(long)","function":{"name":"a","arguments":"{}"}}]},{"role":"tool","tool_call_id":"\#(long)","content":"1"}]"#)?.items)
        let ids = (ResponsesBody.of("m", m)["input"]?.items ?? []).compactMap { $0["call_id"]?.text }
        #expect(ids.count == 2 && ids[0] == ids[1] && ids[0].count <= 64)
    }

    private func shown(_ e: ChatEvent) -> JSON {
        switch e {
        case .text(let t): .obj(("text", .string(t)))
        case .reasoning(let t): .obj(("thinking", .string(t)))
        case .writing(let i, let d): .obj(("writing", .int(i)), ("name", .string(DocWrite.name)), ("delta", .string(d)))
        case .calls(let all): .obj(("calls", .array(all.map { .array([.string($0.id), .string($0.name), .string($0.arguments)]) })))
        case .usage(let u): .obj(("usage", .array([.int(u.prompt), .int(u.cached), .int(u.completion)])))
        case .done(let f, let m): .obj(("done", f.map(JSON.string) ?? .null), ("model", m.map(JSON.string) ?? .null))
        case .unsaid: .obj(("unsaid", .bool(true)))
        }
    }
    /// Only a document is shown while its call comes, so each case is read once as it is and once with a document in the place of the search.
    @Test(arguments: [false, true]) func everyStreamIsRead(document: Bool) {
        #expect(each("streams").count == 13)
        for c in each("streams") {
            func swap(_ s: String) -> String { document ? s.replacing("web_search", with: DocWrite.name) : s }
            var r = ResponsesReader()
            let events = (c["lines"]?.items ?? []).flatMap { r.take(swap($0.text ?? "")) }.map(shown)
            let want = (c["events"]?.items ?? []).filter { document || $0["writing"] == nil }.map { JSON.parse(swap($0.encoded))! }
            #expect(JSON.array(events).encoded == JSON.array(want).encoded, "\(c["name"]?.text ?? "")")
            let end: String? = switch r.end { case nil: nil; case .whole: "whole"; case .short: "short"; case .failed: "failed"; case .broken: "broken" }
            #expect(end == c["end"]?.text, "\(c["name"]?.text ?? "")")
            if case .failed(let e, let said) = r.end {
                let f = ChatGptFault.of(0, e, said: said)
                if let why = c["why"]?.text { #expect(f.service?.rawValue == why.prefix(1).lowercased() + why.dropFirst()) }
                if let status = c["status"]?.count { #expect(f.code == status) }
            }
        }
    }

    @Test func everyErrorIsPutIntoWords() {
        #expect(each("errors").count == 13)
        for c in each("errors") {
            let b = c["body"], e = b?["error"] ?? b?["detail"], said = e?["message"]?.text ?? e?.text ?? "", name = c["name"]?.text ?? ""
            let f = ChatGptFault.of(c["status"]?.count ?? 0, e, said: said, request: c["request"]?.text)
            let why = c["why"]?.text.map { $0.prefix(1).lowercased() + $0.dropFirst() }
            #expect(f.service?.rawValue == why, "\(name)")
            if let says = c["says"]?.text { #expect(f.message.contains(says), "\(name): \(f.message)") }
            #expect((c["again"] != nil) == (f.service == .later), "\(name)")
            #expect((c["photo"] != nil) == PhotoRefusal.told(f), "\(name)")
            #expect((c["long"] != nil) == f.tooLong, "\(name)")
            #expect(!f.message.contains("subscription_sharing"), "\(name): \(f.message)")
            if f.service != nil { #expect(f.message.hasSuffix(ServiceFault.kept), "\(name)") }
        }
    }

    @Test func theListKeepsTheOrderAndTheNamesOfOpenAI() throws {
        let m = try #require(cases["models"]), l = try #require(ChatGpt.list(m["body"]?.encoded ?? "", url: ChatGpt.address("p")))
        let shown = (m["shown"]?.items ?? []).map { $0.items?.compactMap(\.text) ?? [] }
        #expect(l.models(for: .chat).map { [$0.id, $0.shown] } == shown)
        #expect(l.models.allSatisfy { $0.tools == true && $0.window == ChatGpt.room } && l.ordered == true && !l.roundhouse)
        #expect(ChatGpt.list(#"{"data":[]}"#, url: "") == nil)
    }

    @Test func everyWayBackIsChecked() throws {
        let c = try #require(cases["callbacks"]), state = c["state"]?.text ?? ""
        for k in c["cases"]?.items ?? [] {
            let got = ChatGpt.Reply.of(URL(string: k["target"]?.text ?? "")!, state: state, client: k["client"]?.text), name = k["name"]?.text ?? ""
            if let want = k["reply"]?.items?.compactMap(\.text) { #expect(got == .code(want[0], client: want[1]), "\(name)") } else {
                let word: String = switch got { case .denied: "denied"; case .stranger: "stranger"; case .broken: "broken"; case .code: "code" }
                #expect(word == k["reply"]?.text, "\(name)")
            }
        }
        #expect(ChatGpt.Reply.of(URL(string: "/auth/callback?code=c&state=&client_id=a")!, state: "", client: nil) == .stranger)
    }
}

/// The time of the accounts, which a test moves on.
private final class Clock { var now = Date() }

/// Sign-in, tokens and requests against a stand-in that behaves as OpenAI's pages say.
struct ChatGptTests {
    private let web: StandIn, plan: PlanStandIn, clock = Clock(), secrets = Secrets(saved: false)
    private let server = ChatGpt.address("p")
    init() throws { web = try StandIn(); plan = PlanStandIn(web) }

    private func open() -> ChatGptAccounts { ChatGptAccounts(secrets, now: { [clock] in clock.now }, pauses: [.milliseconds(1), .milliseconds(1)]) }
    private func attempt(_ client: String = "") -> ChatGptAttempt { ChatGptAttempt(state: "s", nonce: "n", verifier: "v", callback: "http://127.0.0.1:51423/auth/callback", client: client) }
    private func on<T>(_ f: () async throws -> T) async rethrows -> T { try await Service.$base.withValue(web.url) { try await Server.$waits.withValue([.milliseconds(1), .milliseconds(1)]) { try await f() } } }
    @discardableResult private func signIn(_ a: ChatGptAccounts) async throws -> ChatGptAccount { let x = try await a.take(attempt(), code: "code", client: "app_1"); a.bind("app_1", server); return x }
    private func said(_ f: () async throws -> Void) async -> String { do { try await f(); return "" } catch { return error.told("?") } }
    private func why(_ f: () async throws -> Void) async -> ServiceFault? { do { try await f(); return nil } catch { return (error as? ServerError)?.service } }
    private func ask(_ a: ChatGptAccounts, intent: String = "interactive") async throws -> String {
        var out = ""
        for try await e in Server(url: server, key: "", accounts: a).chat(ChatRequest(model: "gpt-6.2-sol", messages: [Prompt.message(.user, "Hello")], session: "c", maxOut: 100, intent: intent)) { if case .text(let t) = e { out += t } }
        return out
    }
    private func stream(_ name: String) throws -> StandIn.Reply {
        let c = try #require(try vectors("chatgpt")["streams"]?.items?.first { $0["name"]?.text == name })
        return PlanStandIn.lines((c["lines"]?.items ?? []).compactMap(\.text))
    }

    @Test func thePageAsksForExactlyWhatIsDocumented() throws {
        let u = Service.$base.withValue("") { ChatGpt.page(callback: "http://127.0.0.1:51423/auth/callback", host: "urn:uuid:h", state: "s", nonce: "n", challenge: "c") }
        let c = try #require(URLComponents(url: u, resolvingAgainstBaseURL: false))
        #expect("\(c.scheme!)://\(c.host!)\(c.path)" == "https://auth.openai.com/api/accounts/authorize")
        #expect((c.queryItems ?? []).map { "\($0.name)=\($0.value ?? "")" } == ["client_id=dynamic_agent_client", "agent_name_hint=Caboose", "ext_agent_host_id=urn:uuid:h", "response_type=code", "redirect_uri=http://127.0.0.1:51423/auth/callback",
            "scope=openid profile email offline_access resource.invoke chatgpt.tokens.use.direct", "resource=https://api.openai.com/v1", "state=s", "nonce=n", "code_challenge_method=S256", "code_challenge=c"])
        #expect(u.absoluteString.contains("redirect_uri=http%3A%2F%2F127.0.0.1%3A51423%2Fauth%2Fcallback"))
        let again = ChatGpt.page(callback: "http://127.0.0.1:1/auth/callback", host: "h", state: "s", nonce: "n", challenge: "c", client: "app_1", hint: "idt", email: "sam@example.net", consent: true)
        let q = URLComponents(url: again, resolvingAgainstBaseURL: false)?.queryItems ?? []
        #expect(["client_id", "agent_name_hint", "id_token_hint", "login_hint", "prompt"].map { k in q.first { $0.name == k }?.value } == ["app_1", nil, "idt", "sam@example.net", "consent"])
    }

    @Test func onlyAnAnswerThatIsSignedForThisSignInIsBelieved() async throws {
        let issuer = plan.issuer
        func check(_ t: String, _ keys: String? = nil) throws -> IdToken { try IdToken.check(t, keys: keys ?? plan.keys, issuer: issuer, client: "app_1", nonce: "n", now: .now) }
        #expect(try check(plan.id()) == IdToken(subject: "user-1", email: "sam@example.net"))
        let other = PlanStandIn(web), s = Int(Date().timeIntervalSince1970)
        func claim(_ k: String, _ v: Any?) -> String { nonisolated(unsafe) let v = v; plan.claims = { $0[k] = v }; defer { plan.claims = { _ in } }; return plan.id() }
        let wrong: [(String, String)] = [
            ("another key", other.id()), ("no signature", String(plan.id().split(separator: ".").prefix(2).joined(separator: ".")) + "."),
            ("alg none", plan.id(head: #"{"alg":"none","kid":"k1"}"#)), ("alg HS256", plan.id(head: #"{"alg":"HS256","kid":"k1"}"#)), ("no kid", plan.id(head: #"{"alg":"RS256"}"#)),
            ("unknown kid", plan.id(head: #"{"alg":"RS256","kid":"k2"}"#)), ("issuer", claim("iss", "https://evil.example")), ("audience", claim("aud", "app_2")),
            ("two audiences", claim("aud", ["app_1", "app_2"])), ("nonce", claim("nonce", "m")), ("no nonce", claim("nonce", nil)), ("over", claim("exp", s - 60)),
            ("no end", claim("exp", nil)), ("no date", claim("iat", nil)), ("from the future", claim("iat", s + 3000)), ("nobody", claim("sub", " ")), ("not a token", "abc"),
        ]
        for (name, t) in wrong { #expect(throws: OAuthFault.self, "\(name)") { try check(t) } }
        let parts = plan.id().split(separator: ".").map(String.init)
        let changed = parts[0] + "." + Data(#"{"sub":"x"}"#.utf8).base64EncodedString().replacing("=", with: "") + "." + parts[2]
        #expect(throws: OAuthFault.self, "what the claims say cannot be changed after they were signed") { try check(changed) }
        #expect(throws: OAuthFault.self) { try check(plan.id(), #"{"keys":[]}"#) }
        // With two audiences the one it was given to has to be this app.
        plan.claims = { $0["aud"] = ["app_1", "app_2"]; $0["azp"] = "app_1" }
        #expect(try check(plan.id()).subject == "user-1")
    }

    @Test func aSignInIsKeptAndSurvivesTheApp() async throws {
        try await on {
            let a = open(), host = a.host()
            #expect(host.hasPrefix("urn:uuid:"))
            let x = try await signIn(a)
            #expect(x.email == "sam@example.net" && x.mayChat && !"\(x)".contains("a0") && !"\(x)".contains("sam"))
            #expect(plan.forms.last == ["grant_type": "authorization_code", "client_id": "app_1", "code": "code", "code_verifier": "v", "redirect_uri": "http://127.0.0.1:51423/auth/callback", "resource": "https://api.openai.com/v1"])
            let later = open()
            #expect(try await later.token(server) == plan.access && later.host() == host)
            #expect(a.firstTime() && !a.firstTime() && !open().firstTime(), "the welcome is said once")
        }
    }
    @Test func aBadAnswerSavesNothing() async throws {
        plan.claims = { $0["nonce"] = "other" }
        try await on {
            let a = open()
            #expect(await said { try await signIn(a) }.contains("Nothing was saved."))
            #expect(a.all.isEmpty)
        }
    }
    @Test func anotherPersonCannotTakeOverARegistration() async throws {
        try await on {
            let a = open()
            try await signIn(a)
            plan.subject = "user-2"
            #expect(await said { try await a.take(attempt("app_1"), code: "code", client: "app_1") }.contains("another ChatGPT account"))
            #expect(a.of(server)?.subject == "user-1")
        }
    }
    @Test func aCodeThatWasNotTakenKeepsTheIssuedIdForTheNextTry() async throws {
        plan.token = { _ in .json(400, #"{"error":"invalid_grant"}"#) }
        try await on {
            let a = open()
            #expect(await said { try await a.take(attempt(), code: "code", client: "app_9") }.contains("start again"))
            #expect(open().issued == "app_9")
            plan.token = { _ in nil }
            try await a.take(attempt("app_9"), code: "code", client: "app_9")
            #expect(a.issued == "")
        }
    }
    @Test func anIdThatWasRefusedTwiceIsLetGo() async throws {
        plan.token = { _ in .json(400, #"{"error":"invalid_grant"}"#) }
        try await on {
            let a = open()
            _ = await said { try await a.take(attempt(), code: "code", client: "app_9") }
            _ = await said { try await a.take(attempt("app_9"), code: "code", client: "app_9") }
            #expect(open().issued == "", "another account needs a new registration")
        }
    }
    @Test func aRefusedSignInNamesThePlanAndTheCode() async throws {
        try await on {
            let a = open()
            func no(_ status: Int, _ body: String) async -> OAuthFault? {
                plan.token = { _ in .json(status, body) }
                do { try await a.take(attempt(), code: "code", client: "app_1"); return nil } catch { return error as? OAuthFault }
            }
            let first = await no(400, #"{"error":"invalid_grant","error_description":"code abc123 of sam@example.net"}"#)
            #expect(first?.message.contains("Plus or Pro") == true && first?.fine == "OpenAI's code: invalid_grant (400)" && first?.message.contains("sam@") == false)
            #expect(await no(403, #"{"error":{"code":"plan_not_allowed"}}"#)?.fine == "OpenAI's code: plan_not_allowed (403)")
            #expect(await no(403, "<html>")?.fine == "OpenAI gave no code (403)")
            #expect(await no(400, #"{"error":"ac_9fKq sam@example.net"}"#)?.fine == "OpenAI gave no code (400)", "never anything that is no such word")
            let fault = await no(503, "")
            #expect(fault?.message.contains("Plus") == false && fault?.fine == "OpenAI gave no code (503)", "a fault is not the plan")
        }
    }
    @Test func anIdentityWithoutATokenIsASignInWithoutThePlan() async throws {
        plan.token = { [plan] f in .json(200, #"{"id_token":"\#(plan.id(client: f["client_id"]))","scope":"openid email chatgpt.tokens.use.direct"}"#) }
        try await on {
            let a = open(), x = try await a.take(attempt(), code: "code", client: "app_1")
            #expect(!x.mayChat && x.email == "sam@example.net" && open().by("app_1") != nil)
        }
    }

    @Test func oneRenewalForAllWhoAskAtOnce() async throws {
        try await on {
            let a = open()
            try await signIn(a)
            clock.now += 58 * 60
            let got = await withTaskGroup(of: String?.self) { g in
                for _ in 0..<12 { g.addTask { try? await a.token(server) } }
                var all = Set<String?>()
                for await x in g { all.insert(x) }
                return all
            }
            #expect(got == [plan.access] && plan.renewals == 1)
            #expect(plan.forms.last == ["grant_type": "refresh_token", "client_id": "app_1", "refresh_token": "r0+", "resource": "https://api.openai.com/v1"])
            #expect(open().of(server)?.refresh == plan.refresh, "the new one is kept")
        }
    }
    @Test func stopDoesNotLoseATokenThatWasJustReplaced() async throws {
        try await on {
            let a = open()
            try await signIn(a)
            clock.now += 58 * 60
            plan.token = { [plan] f in
                // The answer comes in two parts, and the one who asked has gone before the second.
                let whole = plan.grant(f)
                let d = whole.pieces[0]
                return StandIn.Reply(code: 200, type: "application/json", pieces: [d.prefix(5), d.dropFirst(5)], gap: 0.4)
            }
            let asking = Task { try await a.token(server) }
            while plan.renewals == 0 { try await Task.sleep(for: .milliseconds(5)) }
            asking.cancel()
            plan.token = { _ in nil }
            #expect(try await a.token(server) == plan.access && plan.renewals == 1 && open().of(server)?.refresh == plan.refresh)
        }
    }
    @Test func onlyAClearNoEndsTheSignIn() async throws {
        for c in try vectors("chatgpt")["refresh"]?.items ?? [] {
            let code = c["code"]?.text ?? "", status = c["status"]?.count ?? 0, web = try StandIn(), plan = PlanStandIn(web), clock = Clock()
            try await Service.$base.withValue(web.url) {
                let a = ChatGptAccounts(Secrets(saved: false), now: { clock.now }, pauses: [])
                var lost: [String] = []
                a.lost = { lost.append($0) }
                try await a.take(attempt(), code: "code", client: "app_1"); a.bind("app_1", server)
                plan.token = { _ in PlanStandIn.error(status, code) }
                clock.now += 58 * 60
                if c["then"]?.text == "wait" {
                    #expect(try await a.token(server) == plan.access, "\(code): the old one is good for two minutes more")
                    clock.now += 5 * 60
                    #expect(await why { _ = try await a.token(server) } == .later && a.of(server)?.signedIn == true && lost.isEmpty, "\(code)")
                } else {
                    #expect(await why { _ = try await a.token(server) } == .signedOut && lost == [server], "\(code)")
                    let x = a.of(server)
                    #expect(x?.client == "app_1" && x?.refresh == "" && x?.access == "" && x?.gone == (code == "invalid_client") && x?.idToken.isEmpty == false, "\(code)")
                }
            }
        }
    }
    @Test func withoutThePlanNothingIsAsked() async throws {
        plan.scope = "openid profile email offline_access"
        try await on {
            let a = open(), x = try await signIn(a)
            #expect(x.signedIn && !x.mayChat)
            let before = web.requests.count
            #expect(await why { _ = try await ask(a) } == .planOff && web.requests.count == before)
        }
    }

    @Test func signingOutEndsItThereAndKeepsTheRegistration() async throws {
        try await on {
            let a = open()
            try await signIn(a)
            let host = a.host(), token = plan.refresh
            #expect(await a.leave("app_1", forget: false))
            #expect(plan.forms.last == ["token": token, "token_type_hint": "refresh_token", "client_id": "app_1"])
            let x = a.of(server)
            #expect(x?.signedIn == false && x?.idToken == "" && x?.client == "app_1" && a.host() == host)
            #expect(await why { _ = try await a.token(server) } == .signedOut)
        }
    }
    @Test func anUnconfirmedSignOutIsSaidAndStillClearsThePhone() async throws {
        plan.revoke = { .json(503, "{}") }
        try await on {
            let a = open()
            try await signIn(a)
            #expect(await !a.leave("app_1", forget: true) && a.all.isEmpty && a.unsure)
            #expect(plan.forms.count { $0["token_type_hint"] != nil } == 3, "three tries")
        }
    }
    @Test func aSignOutThatWasCutShortGoesOnAtTheNextStart() async throws {
        try await on {
            let a = open()
            try await signIn(a)
            // The app ended while it was signing out.
            plan.revoke = { .init(pieces: [], silent: true) }
            _ = await a.leave("app_1", forget: false)
            #expect(a.of(server)?.refresh == "")
            let b = open()
            #expect(await why { _ = try await b.token(server) } == .signedOut)
        }
    }

    @Test func anAnswerComesThroughTheChatClient() async throws {
        try await on {
            let a = open()
            try await signIn(a)
            #expect(try await ask(a) == "Hello.")
            let r = try #require(web.requests.last { $0.path == "/chatgpt/v1/responses" })
            #expect(r.headers["accept"] == "text/event-stream" && !r.headers.keys.contains { $0.hasPrefix("x-") } && r.body.hasPrefix(#"{"model":"gpt-6.2-sol","store":false,"stream":true,"input":["#))
            guard case .listed(let l) = await Server(url: server, key: "", accounts: a).look() else { Issue.record("no list"); return }
            #expect(l.models.map(\.id) == ["gpt-6.2-sol", "gpt-6.1-sol"] && l.url == server)
        }
    }
    @Test func aTokenThatEndedInTheMiddleOfAChatIsRenewedOnce() async throws {
        try await on {
            let a = open()
            try await signIn(a)
            plan.access = "other"
            #expect(try await ask(a) == "Hello." && plan.renewals == 1)
            // A second no is not the token any more, and nobody is signed out for it.
            plan.chat = { _ in var r = PlanStandIn.error(401, "subscription_sharing_invalid_user"); r.headers["x-request-id"] = "req_5"; return r }
            do { _ = try await ask(a); Issue.record("answered") } catch {
                let e = try #require(error as? ServerError)
                #expect(e.service == .refused && e.message.contains("req_5") && plan.renewals == 2 && a.of(server)?.signedIn == true)
            }
        }
    }
    @Test func noRoomIsTriedAgainAFewTimes() async throws {
        let n = Counter()
        plan.chat = { _ in n.add() < 2 ? PlanStandIn.error(503, "subscription_sharing_usage_unavailable") : PlanStandIn.stream(["Hello."]) }
        try await on {
            let a = open()
            try await signIn(a)
            #expect(try await ask(a) == "Hello." && n.value == 3)
            n.value = -100
            #expect(await why { _ = try await ask(a) } == .later && n.value == -97)
        }
    }
    @Test func aUsedUpPlanIsAskedOnlyWhenAPersonWantsIt() async throws {
        let n = Counter()
        plan.chat = { _ in n.add(); return PlanStandIn.error(429, "subscription_sharing_usage_limit_exceeded") }
        try await on {
            let a = open()
            try await signIn(a)
            #expect(await why { _ = try await ask(a) } == .usage && n.value == 1)
            #expect(await why { _ = try await ask(a, intent: "background") } == .usage && n.value == 1, "work nobody waits for leaves it alone")
            plan.chat = { _ in n.add(); return PlanStandIn.stream(["Hello."]) }
            #expect(try await ask(a) == "Hello.")
            #expect(try await ask(a, intent: "background") == "Hello." && n.value == 3)
            let used = try stream("the plan is used up in the middle")
            plan.chat = { _ in used }
            #expect(await why { _ = try await ask(a) } == .usage)
        }
    }
    @Test func anAnswerThatStopsHalfwayIsNoAnswer() async throws {
        let half = try stream("the stream ends without saying so"), fault = try stream("an error of the server"), n = Counter()
        try await on {
            let a = open()
            try await signIn(a)
            plan.chat = { _ in half }
            do { _ = try await ask(a); Issue.record("answered") } catch { #expect((error as? ServerError)?.kind == .cutOff) }
            plan.chat = { _ in n.add() == 0 ? fault : PlanStandIn.stream(["Hello."]) }
            #expect(try await ask(a) == "Hello.", "a fault before the first word is tried once more")
        }
    }

    @Test func thePlanIsNeverMistakenForAServerWithAKey() throws {
        #expect(Service.at("https://api.openai.com") == nil && Service.at(server) == .chatGpt && Address.clean(server) == nil)
        let s = Settings().putting(ModelServer(id: "k", url: "https://api.openai.com", name: "OpenAI")).putting(ModelServer(id: "p", url: server, name: "ChatGPT plan"))
        #expect(s.server(at: "https://api.openai.com")?.id == "k" && s.server(at: server)?.id == "p")
        #expect(s.freeName(ChatGpt.address("q")) == "ChatGPT plan 2")
        #expect(Service.chatGpt.paths[.chat] == "/v1/responses" && Service.chatGpt.jobs == [.chat] && !Service.all.contains(.chatGpt))
    }
    @Test func theFirstModelOfTheListIsUsedUntilSomebodyChooses() throws {
        let a = AppModel(store: try .temporary(), defaults: UserDefaults(suiteName: UUID().uuidString)!, secrets: Secrets(saved: false))
        a.settings = Settings().putting(ModelServer(url: server, name: "ChatGPT plan"))
        #expect(a.model(.chat) == "auto", "before the list the server is asked")
        a.states.set(server, list: try #require(ChatGpt.list(PlanStandIn.models, url: server)))
        #expect(a.model(.chat) == "gpt-6.2-sol" && !a.asksChat(at: server, .listed(a.list!)) && a.title("gpt-6.1-sol") == "GPT-6.1 Sol")
        a.choose(.chat, "gpt-6.1-sol")
        #expect(a.model(.chat) == "gpt-6.1-sol" && !a.caps.images && !a.caps.hear && a.lacking == "Pictures and voice need another service.")
    }
    @Test func aBackupNamesThePlanAndAnotherPhoneSignsInAgain() throws {
        let a = AppModel(store: try .temporary(), defaults: UserDefaults(suiteName: UUID().uuidString)!, secrets: Secrets(saved: false))
        a.settings = Settings().putting(ModelServer(url: server, name: "ChatGPT plan")).putting(ModelServer(id: "k", url: "https://api.openai.com", name: "OpenAI"))
        var make = BackupMake(a)
        let d = make.doc(keys: false), copy = try #require(d.modelServers?.first)
        #expect(copy.url == "https://api.openai.com" && copy.login == "chatgpt" && copy.keyed == true)
        let same = JoinedServers(a.settings, d, list: { _ in nil }) { "n" }.settings
        #expect(same.servers.map(\.url) == [server, "https://api.openai.com"])
        let other = JoinedServers(Settings(), d, list: { _ in nil }) { "n" }.settings
        #expect(other.servers.map(\.url) == [ChatGpt.address("n"), "https://api.openai.com"])
        #expect(other.servers.first?.needsKey == true, "the plan of another phone needs its sign-in here")
    }
}

nonisolated private final class Counter: @unchecked Sendable {
    private let lock = NSLock()
    private var n = 0
    var value: Int { get { lock.withLock { n } } set { lock.withLock { n = newValue } } }
    @discardableResult func add() -> Int { lock.withLock { defer { n += 1 }; return n } }
}
