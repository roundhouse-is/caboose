import Foundation
import Synchronization
import Testing
@testable import Caboose

/// The app before any server.
@MainActor func fresh() throws -> AppModel {
    let a = AppModel(store: try tempStore(), defaults: UserDefaults(suiteName: UUID().uuidString)!)
    // A test that searches says what is found. None may reach a search engine.
    a.search = { _ in throw ToolFault("A test does not search the web.") }
    return a
}

/// The known services, against a stand-in for all of them.
struct ServiceTests {
    private let router = Service.openRouter
    private func plan(_ id: String) throws -> Service { try #require(Service.of(id)) }
    nonisolated private static let list = #"{"data":[{"id":"openrouter/auto","architecture":{"output_modalities":["text"]}},{"id":"a/draw","architecture":{"output_modalities":["image"]},"endpoints":["/api/v1/images"]}]}"#

    @Test func aServiceIsKnownByItsAddressHoweverItWasTyped() throws {
        #expect(Service.at("https://openrouter.ai/api") == router && Service.at("HTTPS://OpenRouter.ai/api/v1/") == router)
        #expect(try Service.at("https://api.mammouth.ai/v1") == plan("mammouth"))
        #expect(Service.at("https://studio.example.net") == nil && Service.at("") == nil && Service.at("https://openrouter.ai.example.net/api") == nil)
    }
    /// A store app may not lead to a page that takes money, so the one key page that also sells credit has no link.
    @Test func noLinkLeadsToAPageThatSells() throws {
        #expect(Service.plans.map(\.name) == ["Mammouth", "OpenCode Go", "Mistral", "Gemini", "Ollama Cloud"])
        #expect(Service.plans.filter { $0.plan?.page == nil }.map(\.id) == ["mammouth", "opencode-go"])
        for s in Service.plans { #expect(s.plan?.page.map { $0.scheme == "https" && !$0.path.contains("billing") && !$0.path.contains("credits") } ?? true) }
    }
    @Test func aMammouthServerOffersItsImageModelsAndHidesWhatItAnswers404To() throws {
        let m = try plan("mammouth")
        #expect(Caps.of(nil, chatModel: "x", service: m) == Caps(images: true, hear: false, speak: false), "also before the list has come")
        let l = ModelList(models: [ServerModel(id: "mammouth-recommended"), ServerModel(id: "x", kind: "image_generation")], url: m.api)
        #expect(Job.kinds.filter { !l.models(for: $0).isEmpty } == [.chat, .images])
        for job in [Job.hear, .speak] { #expect(l.models(for: job).isEmpty, "\(job) answers 404") }
        let parsed = try #require(ModelList.parse(Data(#"{"data":[{"id":"mammouth-recommended","mode":"chat"},{"id":"gpt-image-2","mode":"image_generation"}]}"#.utf8), url: m.api))
        #expect(parsed.models(for: .images).map(\.id) == ["gpt-image-2"])
    }

    // MARK: Sign-in

    @Test func thePageGetsTheChallengeTheLimitAndTheWayBack() throws {
        // From RFC 7636, appendix B.
        let verifier = "dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"
        let u = OpenRouter.page(challenge: PKCE.challenge(verifier), limit: 25, callback: "http://localhost:51423/signed-in", state: "st").absoluteString
        #expect(u.hasPrefix("https://openrouter.ai/auth?") && u.contains("code_challenge=E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM&code_challenge_method=S256"))
        #expect(u.contains("limit=25") && u.contains("state=st") && u.contains("key_label=Caboose") && u.contains("localhost:51423/signed-in") && !u.contains(verifier))
        let bare = OpenRouter.page(challenge: "c", limit: 10, callback: nil, state: "st").absoluteString
        #expect(!bare.contains("callback_url") && !bare.contains("state="), "the page would not send it back")
    }
    @Test func onlyAnAnswerWithOurStateIsUsed() throws {
        func reply(_ q: String, _ state: String = "s1") -> OpenRouter.Reply { .of(URL(string: "is.roundhouse.caboose:/signed-in\(q)")!, state: state) }
        #expect(reply("?code=abc&state=s1") == .code("abc") && reply("?code=abc&state=other") == .stranger && reply("?code=abc") == .stranger && reply("?code=abc&state=", "") == .stranger)
        #expect(reply("?error=access_denied") == .denied && reply("") == .denied, "no state comes with a no")
    }
    @Test func theWayBackTakesOneKindOfRequest() async throws {
        #expect(Loopback.next("GET /signed-in?code=a%2Fb&state=s HTTP/1.1\r\nHost: localhost\r\n\r\n") == "is.roundhouse.caboose:/signed-in?code=a%2Fb&state=s")
        for no in ["GET /favicon.ico HTTP/1.1\r\n\r\n", "POST /signed-in HTTP/1.1\r\n\r\n", "", "GET  HTTP/1.1"] { #expect(Loopback.next(no) == nil) }
        let l = try #require(await Loopback.open())
        func ask(_ host: String) async throws -> (Int, String?) {
            let u = URL(string: l.callback.replacingOccurrences(of: "localhost", with: host) + "?code=c&state=s")!
            let r = try await URLSession(configuration: .ephemeral, delegate: Stay(), delegateQueue: nil).data(from: u).1 as? HTTPURLResponse
            return (r?.statusCode ?? 0, r?.value(forHTTPHeaderField: "Location"))
        }
        #expect(try await ask("localhost") == (302, "is.roundhouse.caboose:/signed-in?code=c&state=s"))
        #expect(try await ask("127.0.0.1").0 == 302)
        await #expect(throws: (any Error).self, "it listens there alone") { _ = try await ask("[::1]") }
        let was = l.callback
        await l.reopen()
        #expect(was == l.callback, "the page knows the port already")
        #expect(try await ask("localhost").0 == 302)
        l.close()
        await #expect(throws: (any Error).self) { _ = try await ask("127.0.0.1") }
    }
    private func answers(_ callback: String) async -> Bool {
        let u = URL(string: callback.replacingOccurrences(of: "localhost", with: "127.0.0.1") + "?code=c&state=s")!
        return (try? await URLSession(configuration: .ephemeral, delegate: Stay(), delegateQueue: nil).data(from: u)) != nil
    }
    /// The person ends the sign-in just while the listener opens again.
    @Test func aWayBackThatIsClosedWhileItOpensAgainStaysClosed() async throws {
        let (came, say) = AsyncStream<Void>.makeStream(), (go, letGo) = AsyncStream<Void>.makeStream(), first = Mutex(true)
        defer { say.finish(); letGo.finish() }
        let l = try #require(await Loopback.open {
            if first.withLock({ let was = $0; $0 = false; return was }) { return }
            say.yield()
            for await _ in go { break }
        })
        let was = l.callback, again = Task { await l.reopen() }
        try await done("the new listener") { for await _ in came { break } }
        l.close(); letGo.finish()
        await again.value
        #expect(await !answers(was), "a listener outlived its sign-in")
        await l.reopen()
        #expect(await !answers(was), "a late word that the app is back opens nothing")
    }
    /// The app comes back twice in a row. A listener that nobody keeps would go on after the end, so the second return waits for the first,
    /// which is held here for a second to give the second one its chance.
    @Test func twoReturnsLeaveOneListener() async throws {
        let (came, say) = AsyncStream<Void>.makeStream(), count = Mutex(0), together = Mutex(false)
        defer { say.finish() }
        let l = try #require(await Loopback.open {
            let n = count.withLock { $0 += 1; return $0 }
            if n == 3 { say.yield() }
            guard n == 2 else { return }
            let met = await withTaskGroup(of: Bool.self) { g in
                g.addTask { for await _ in came { return true }; return false }
                g.addTask { try? await Task.sleep(for: .seconds(1)); return false }
                let first = await g.next() ?? false
                g.cancelAll()
                return first
            }
            together.withLock { $0 = met }
        }), was = l.callback
        async let one: Void = l.reopen()
        async let two: Void = l.reopen()
        _ = await (one, two)
        #expect(count.withLock { $0 } == 3 && !together.withLock { $0 }, "the second return did not wait for the first")
        #expect(l.callback == was)
        #expect(await answers(was))
        l.close()
        #expect(await !answers(was), "a listener outlived its sign-in")
    }
    @Test func aCodeIsTradedForAKeyAndTheServerIsSaved() async throws {
        let s = try StandIn()
        s.on("/openrouter/v1/auth/keys") { _ in .json(200, #"{"key":"sk-or-v1-x","user_id":"u"}"#) }
        s.on("/openrouter/v1/key") { _ in .json(200, #"{"data":{"limit":10,"limit_remaining":8.4,"is_free_tier":true}}"#) }
        s.on("/openrouter/v1/models") { _ in .json(200, Self.list) }
        try await Service.$base.withValue(s.url) {
            let a = try fresh(), m = ModelSignIn(a)
            await m.begin(limit: 25) { page in
                // The browser, which follows the address the page was given.
                #expect(page.absoluteString.hasPrefix("\(s.url)/auth?"))
                let q = URLComponents(url: page, resolvingAgainstBaseURL: false)?.queryItems ?? []
                let state = q.first { $0.name == "state" }?.value ?? "", way = q.first { $0.name == "callback_url" }?.value ?? ""
                let r = try await URLSession(configuration: .ephemeral, delegate: Stay(), delegateQueue: nil).data(from: URL(string: "\(way)?code=code1&state=\(state)")!).1 as? HTTPURLResponse
                return try #require(r?.value(forHTTPHeaderField: "Location").flatMap(URL.init))
            }
            #expect(m.state == .done && m.account == .init(limit: 10, left: 8.4, free: true))
            #expect(a.key == "sk-or-v1-x" && a.service == .openRouter && a.model(.chat) == "openrouter/auto" && a.settings.jobs.isEmpty && a.caps.images)
            let sent = try #require(s.requests.first { $0.path == "/openrouter/v1/auth/keys" })
            #expect(sent.body.hasPrefix(#"{"code":"code1","code_verifier":""#) && sent.headers["authorization"] == nil)
        }
    }
    @Test func aClosedPageChangesNothingAndACodeCanBePasted() async throws {
        let s = try StandIn()
        s.on("/openrouter/v1/auth/keys") { r in r.body.contains("goodcode1") ? .json(200, #"{"key":"k1"}"#) : .json(403, #"{"error":{"message":"Invalid code"}}"#) }
        s.on("/openrouter/v1/models") { _ in .json(200, Self.list) }
        try await Service.$base.withValue(s.url) {
            let a = try fresh(), m = ModelSignIn(a)
            await m.begin(limit: 10) { _ in throw CancellationError() }
            #expect(m.state == .failed(title: "Not signed in", line: "Nothing was changed.") && !a.ready)
            await m.begin(limit: 10, byHand: true) { page in #expect(!page.absoluteString.contains("callback")); throw CancellationError() }
            #expect(m.state == .code)
            #expect(await !m.paste("two words"))
            #expect(await m.paste("badcode99"))
            #expect(m.state == .failed(title: "Not signed in", line: "OpenRouter did not take the code. It works once and for ten minutes. Start again."))
            await m.begin(limit: 10, byHand: true) { _ in throw CancellationError() }
            #expect(await m.paste(" goodcode1\n"))
            #expect(m.state == .done && a.key == "k1")
        }
    }
    @Test func aPastedCodeOrAddressWorks() {
        #expect(OpenRouter.pasted(" abcdef123456\n") == "abcdef123456" && OpenRouter.pasted("http://localhost:4000/signed-in?code=abcdef123456&state=x") == "abcdef123456")
        for no in ["", "two words here", "http://localhost:4000/signed-in", "abc"] { #expect(OpenRouter.pasted(no) == nil) }
        #expect(Pasted.of("Address: https://roundhouse.example.net\nKey: rh_example_example") == Pasted(url: "https://roundhouse.example.net", key: "rh_example_example"))
        #expect(Pasted.of("rh_example_example\n") == Pasted(key: "rh_example_example") && Pasted.of("studio.example.net:7700") == Pasted(url: "studio.example.net:7700") && Pasted.of("see you at 8") == Pasted())
        #expect(Pasted.looksLikeKey("0123456789abcdef0123"))
        for no in ["", "short", "this is a whole sentence", "https://example.net/0123456789"] { #expect(!Pasted.looksLikeKey(no)) }
    }

    // MARK: Keys

    private func look(_ id: String, _ body: String, code: Int = 200, then: Int? = nil, key: String = "k") async throws -> (Checked, [String]) {
        let s = try StandIn(), p = try plan(id)
        s.on("/\(id)\(p.list.prefix { $0 != "?" })") { _ in .json(code, body) }
        if let then { s.on("/\(id)/v1/key") { _ in .json(then, "{}") }; s.on("/\(id)/v1/chat/completions") { _ in .json(then, "{}") } }
        return await Service.$base.withValue(s.url) { (await Server(url: p.api, key: key).look(), s.paths) }
    }
    @Test func anOpenListDoesNotHideABadKey() async throws {
        let ok = try await look("openrouter", Self.list, then: 200)
        guard case .listed = ok.0 else { Issue.record("\(ok.0)"); return }
        #expect(ok.1 == ["/openrouter/v1/models?output_modalities=all", "/openrouter/v1/key", "/openrouter/v1/images/models"])
        #expect(try await [look("openrouter", Self.list, then: 401).0, look("ollama", Self.list, then: 401).0] == [.refused, .refused])
        #expect(try await look("ollama", Self.list, key: "").0 == .needsKey)
        for (id, fault) in [("openrouter", 500), ("ollama", 400)] {
            guard case .listed = try await look(id, Self.list, then: fault).0 else { Issue.record("a fault is no refusal"); return }
        }
    }
    @Test func googlesWayToRefuseAKeyIsUnderstood() async throws {
        #expect(try await look("gemini", #"[{"error":{"code":400,"message":"API key not valid. Please pass a valid API key."}}]"#, code: 400).0 == .refused)
        #expect(try await look("gemini", "{}", code: 400).0 == .trouble(400))
    }
    @Test func signingBackInKeepsTheChosenModels() throws {
        let a = try fresh()
        try a.connect(url: router.api, key: "k", list: nil, chatModel: nil)
        a.settings.jobs = ["images": JobPick(model: "flux")]
        a.signOut()
        #expect(!a.ready && a.settings.url == router.api)
        try a.connect(url: router.api, key: "k2", list: nil, chatModel: nil)
        #expect(a.settings.jobs == ["images": JobPick(model: "flux")] && a.key == "k2")
        try a.connect(url: "https://studio.example.net", key: "", list: nil, chatModel: "big")
        #expect(a.settings.jobs == ["chat": JobPick(model: "big")], "another server has other models")
    }

    // MARK: What went wrong, and what it cost

    private func ask(_ id: String, _ reply: StandIn.Reply, left: Double? = nil, model: String = "m", messages: [JSON] = []) async throws -> (ServerError?, StandIn) {
        let s = try StandIn()
        s.on("/\(id)/v1/chat/completions") { _ in reply }
        if let left { s.on("/openrouter/v1/key") { _ in .json(200, #"{"data":{"limit":10,"limit_remaining":\#(left)}}"#) } }
        let e: ServerError? = try await Service.$base.withValue(s.url) {
            do { for try await _ in Server(url: try plan(id).api, key: "k").chat(ChatRequest(model: model, messages: messages, session: "s", maxOut: nil)) {} } catch { return try #require(error as? ServerError) }
            return nil
        }
        return (e, s)
    }
    private func error(_ code: Int, _ source: String? = nil, more: String = "", message: String = "It said no") -> StandIn.Reply {
        .json(code, #"{"error":{"code":\#(code),"message":"\#(message)"\#(source.map { #","metadata":{"limit_source":"\#($0)"\#(more)}"# } ?? "")}}"#)
    }
    @Test func theLimitOfCabooseAndAnEmptyAccountAreToldApart() async throws {
        #expect(try await ask("openrouter", error(402, "openrouter_key_limit"), left: 0).0?.service == .limit)
        let e = try await ask("openrouter", error(403, "openrouter_key_limit", more: #","limit_usd":25,"spend_usd":25"#)).0
        #expect(e?.service == .limit && e?.message.hasPrefix("OpenRouter stops Caboose at $25.") == true)
        #expect(try await ask("openrouter", error(402, "openrouter_credits")).0?.service == .credit)
        #expect(try await [ask("openrouter", error(402), left: 0).0?.service, ask("openrouter", error(402), left: 4).0?.service] == [.limit, .credit], "no name given, so the account is asked")
        #expect(try JSON.parse(served("openrouter/error-credit.json")) != nil)
    }
    @Test func aLostSignInIsNotMixedUpWithARefusedMessage() async throws {
        #expect(try await [ask("openrouter", error(401)).0?.service, ask("openrouter", error(403)).0?.service] == [.signedOut, .message])
        #expect(try await [ask("openrouter", error(402, "openrouter_in_flight_budget")).0?.service, ask("openrouter", error(403, "openrouter_guardrail_budget")).0?.service] == [.busy, .limit])
        #expect(try await ask("openrouter", error(500)).0?.service == nil)
        let part = #"data: {"choices":[{"delta":{"content":"Hi"}}]}"# + "\n\n" + #"data: {"error":{"code":402,"message":"x","metadata":{"limit_source":"openrouter_credits"}},"choices":[]}"# + "\n\n"
        #expect(try await ask("openrouter", .raw(part)).0?.service == .credit, "in the middle of an answer too")
    }
    @Test func aPlanSaysWhatItSaidAndOtherServersKeepTheirWords() async throws {
        let e = try await ask("mammouth", error(429, message: "Three hours are over")).0
        #expect(e?.service == .plan && e?.message == "Mammouth takes no more for now. Try again later. It said: Three hours are over. Your message is kept.")
        let s = try StandIn(error(401))
        let own = await #expect(throws: ServerError.self) { for try await _ in Server(url: s.url, key: "k").chat(ChatRequest(model: "m", messages: [], session: "s", maxOut: nil)) {} }
        #expect(own?.service == nil && own?.message == "The server refused this key. Check it in Settings.")
    }
    /// The App Store does not allow a line that sends people elsewhere to buy.
    @Test func noLineAsksForMoney() async throws {
        for r in [error(402, "openrouter_credits"), error(402, "openrouter_key_limit", more: #","limit_usd":5"#)] {
            let words = try await ask("openrouter", r).0?.message.lowercased() ?? "buy"
            #expect(!["add credit", "buy", "top up", "purchase", "website"].contains { words.contains($0) }, "\(words)")
        }
    }
    @Test func aChatCountsWhatItWasToldAndNothingElse() async throws {
        let s = try StandIn()
        let answer = #"data: {"model":"a/b","choices":[{"delta":{"content":"Hi"},"finish_reason":"stop"}]}"# + "\n\n"
        s.add(.raw(answer + #"data: {"choices":[],"usage":{"prompt_tokens":3,"completion_tokens":1,"cost":0.0021}}"# + "\n\ndata: [DONE]\n\n"), .raw(answer + "data: [DONE]\n\n"))
        let a = try fresh()
        try a.connect(url: s.url, key: "", list: nil, chatModel: "openrouter/auto")
        let c = ChatModel(a)
        c.submit("Hello"); await c.wait()
        #expect(c.entries.last?.cost == 0.0021 && c.entries.last?.foot == "a/b · $0.0021", "the usual model is not named as another one")
        c.submit("Again"); await c.wait()
        #expect(c.entries.last?.cost == nil && c.entries.last?.foot == "a/b")
        #expect([0.0021, 0.04, 1.2, 0.00001].map(Money.cost) == ["$0.0021", "$0.04", "$1.20", "less than $0.0001"] && Money.dollars(10) == "$10" && Money.dollars(8.4) == "$8.40")
    }
    @Test func theThreadKeepsWhyAServiceSaidNo() async throws {
        let s = try StandIn()
        s.on("/openrouter/v1/chat/completions") { _ in .json(402, #"{"error":{"code":402,"message":"x","metadata":{"limit_source":"openrouter_credits"}}}"#) }
        try await Service.$base.withValue(s.url) {
            let a = try fresh()
            try a.connect(url: router.api, key: "k", list: nil, chatModel: nil)
            let c = ChatModel(a)
            c.submit("Hello"); await c.wait()
            #expect(c.entries.last?.kind == .fault && c.entries.last?.service == .credit && c.entries.last?.service?.title == "No credit left")
        }
    }
    @Test func picturesGoToTheirOwnPath() async throws {
        let s = try StandIn(), meter = CostMeter()
        s.on("/openrouter/v1/images") { _ in .json(200, #"{"data":[{"b64_json":"AQID"}],"usage":{"cost":0.03}}"#) }
        try await Service.$base.withValue(s.url) {
            let picture = try await CostMeter.$current.withValue(meter) { try await Server(url: router.api, key: "k").image("a train", model: "flux") }
            #expect(picture == Data([1, 2, 3]))
        }
        #expect(meter.total == 0.03 && s.requests.map(\.body) == [#"{"model":"flux","prompt":"a train"}"#], "sizes differ by model")
        #expect(s.requests[0].headers["x-roundhouse-intent"] == nil)
    }
    /// A name that no person chose and no server stated is never sent.
    @Test func onlyNamesThatSomebodyGaveAreSent() async throws {
        let s = try StandIn(), a = try fresh()
        // A server without a list, as the setup saves it.
        try a.connect(url: s.url, key: "", list: ModelList(models: [], kinds: false, roundhouse: false, url: s.url), chatModel: "auto")
        #expect(a.unlisted && a.model(.chat) == "auto" && a.settings.pick(.chat).model == "auto", "it was typed")
        #expect([.images, .hear, .speak].allSatisfy { a.model($0).isEmpty } && !a.caps.images && !a.caps.live)
        a.settings.jobs["images"] = JobPick(model: "paint")
        #expect(a.model(.images) == "paint" && a.caps.images && !a.caps.speak)
        await #expect(throws: ToolFault.self) { try await a.server.speech("Hi", model: a.model(.speak), voice: "") }

        // One with a list says which models there are. The chat is asked for, another job takes what is listed for it.
        let listed = ModelList(models: [ServerModel(id: "b"), ServerModel(id: "a"), ServerModel(id: "flux", kind: "image_generation")], roundhouse: false, url: s.url)
        a.settings.jobs = [:]
        try a.connect(url: s.url, key: "", list: listed, chatModel: nil)
        #expect(a.model(.images) == "flux" && a.model(.chat) == "" && a.chatModelGone?.hasPrefix("Choose a chat model for ") == true)
        let c = ChatModel(a)
        c.submit("Hello"); await c.wait()
        #expect(c.entries.last?.text == "No model for chat is chosen. Choose one in Settings, Chat model." && s.chats.isEmpty)

        // Before the list of a service has come, only its own word for the chat is known.
        try a.connect(url: router.api, key: "k", list: nil, chatModel: nil)
        #expect(a.model(.chat) == "openrouter/auto" && a.model(.images) == "" && a.caps.images)
    }
    @Test func aSpeechModelSpeaksWithAVoiceItHas() throws {
        let a = try fresh()
        func list(_ voices: String) -> ModelList? { .parse(Data(#"{"data":[{"id":"t","architecture":{"output_modalities":["speech"]},"supported_voices":\#(voices)}]}"#.utf8), url: router.api) }
        try a.connect(url: router.api, key: "k", list: list(#"["ada","bo"]"#), chatModel: nil)
        #expect(a.voice == "ada")
        a.settings.voice = "bo"
        #expect(a.voice == "bo")
        try a.connect(url: router.api, key: "k", list: list("null"), chatModel: nil)
        #expect(a.voice == "", "a name that this maker does not know would be refused")
    }
    /// The names that servers give a missing field: OpenAI, FastAPI and a plain sentence.
    @Test(arguments: [#"{"error":{"message":"Missing required parameter.","param":"voice"}}"#, #"{"detail":[{"type":"missing","loc":["body","voice"],"msg":"Field required","input":{"input":"Hello"}}]}"#, #"{"error":{"message":"A voice is required"}}"#])
    func aVoiceIsNamedOnlyWhenTheServerWantsOne(_ no: String) async throws {
        let s = try StandIn(), a = try fresh()
        s.on("/v1/audio/voices") { _ in .json(404, "{}") }
        try a.connect(url: s.url, key: "", list: ModelList.parse(Data(StandIn.models.utf8), url: s.url), chatModel: "auto")
        func sent() -> String? { s.requests.last { $0.path == "/v1/audio/speech" }?.body }
        _ = try await a.speak("Hello.", voice: a.voice)
        #expect(a.voice == "" && sent()?.contains("voice") == false && !a.wantsVoice, "the server speaks with its own")
        s.on("/v1/audio/speech") { $0.body.contains(#""voice":"bo""#) ? .json(200, "{}") : .json(422, no) }
        do { _ = try await a.speak("Hello.", voice: a.voice); Issue.record("It spoke") } catch { #expect(Speech.why(error, voice: "") == "This server wants the name of a voice. Give it one in Settings, Voice.") }
        #expect(a.wantsVoice && a.voice == "")
        a.settings.voice = "bo"
        #expect(a.voice == "bo")
        _ = try await a.speak("Hello.", voice: a.voice)
        try a.connect(url: "https://studio.example.net", key: "", list: nil, chatModel: "x")
        #expect(a.settings.voice == "" && a.voice == "" && !a.wantsVoice, "a name of one server means nothing to the next")
    }
    @Test func aRefusedTextIsNoMissingVoice() async throws {
        let s = try StandIn(), a = try fresh()
        s.on("/v1/audio/voices") { _ in .json(404, "{}") }
        try a.connect(url: s.url, key: "", list: ModelList.parse(Data(StandIn.models.utf8), url: s.url), chatModel: "auto")
        s.on("/v1/audio/speech") { _ in .json(400, #"{"error":{"message":"Cannot say: Her voice was low."}}"#) }
        _ = try? await a.speak("Her voice was low.", voice: "")
        #expect(!a.wantsVoice)
    }
}

/// Claude models read an unchanged start of the prompt from a cache only when a mark says where it ends.
struct CacheMarkTests {
    private func msg(_ role: String, _ text: String) -> JSON { .obj(("role", .string(role)), ("content", .string(text))) }
    private var turn1: [JSON] { [msg("system", "You are Caboose."), msg("user", "Hello [time 10:00]")] }
    private var turn2: [JSON] { [msg("system", "You are Caboose."), msg("user", "Hello"), msg("assistant", "Hi"), msg("user", "And now? [time 10:05]")] }
    private let call = JSON.parse(#"{"role":"assistant","content":null,"tool_calls":[{"id":"1"}]}"#)!, result = JSON.parse(#"{"role":"tool","tool_call_id":"1","content":"12"}"#)!
    private func marked(_ a: [JSON]) -> [Int] { a.indices.filter { a[$0].encoded.contains("cache_control") } }
    private func plain(_ a: some Sequence<JSON>) -> String { a.map(\.encoded).joined().replacingOccurrences(of: #","cache_control":{"type":"ephemeral"}"#, with: "") }

    @Test func theMarksEndWhatTheNextTurnSendsAgain() {
        #expect(marked(CacheMarks.mark(turn1)) == [0] && marked(CacheMarks.mark(turn2)) == [0, 2], "not on the newest message, whose tail changes")
        #expect(marked(CacheMarks.mark(turn2 + [call, result])) == [0, 2], "the same place during tool rounds")
        let odd = [turn2[0], turn2[1], call, result, msg("user", "x")]
        #expect(marked(CacheMarks.mark(odd)) == [0, 1] && CacheMarks.mark(odd)[3] == result && !CacheMarks.rounds(turn2) && CacheMarks.rounds(turn2 + [call, result]))
    }
    @Test func aMovedMarkLeavesTheRestAsItWas() {
        let next = turn2.dropLast() + [msg("user", "And now?"), msg("assistant", "Later"), msg("user", "Bye [time 10:09]")]
        #expect(plain(CacheMarks.mark(turn2).prefix(3)) == plain(CacheMarks.mark(Array(next)).prefix(3)))
    }
    @Test func onlyClaudeAtOpenRouterGetsThem() {
        #expect(CacheMarks.wanted(.openRouter, "anthropic/claude-x") && CacheMarks.wanted(.openRouter, "~anthropic/claude-latest"))
        #expect(!CacheMarks.wanted(.openRouter, "openrouter/auto") && !CacheMarks.wanted(nil, "anthropic/claude-x"))
        let ask = ChatRequest(model: "m", messages: turn2, session: "s", maxOut: nil)
        #expect(!ask.body.contains("cache_control") && !ask.body(marks: true).hasSuffix(#""cache_control":{"type":"ephemeral"}}"#))
        #expect(ChatRequest(model: "m", messages: turn2 + [call, result], session: "s", maxOut: nil).body(marks: true).hasSuffix(#","cache_control":{"type":"ephemeral"}}"#))
    }
}

/// Follows no redirect, so that a test sees where one leads.
private final class Stay: NSObject, URLSessionTaskDelegate {
    nonisolated func urlSession(_ session: URLSession, task: URLSessionTask, willPerformHTTPRedirection response: HTTPURLResponse, newRequest request: URLRequest, completionHandler: @escaping (URLRequest?) -> Void) { completionHandler(nil) }
}
