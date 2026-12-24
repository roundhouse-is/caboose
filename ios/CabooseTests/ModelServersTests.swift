import Foundation
import Testing
@testable import Caboose

/// The cases of ModelServersTest on Android that an iPhone has too, and what two servers are sent.
@MainActor struct ModelServersTests {
    nonisolated private static let home = "http://home.example", studio = "http://studio.example"
    private func one(_ url: String = home, chat: String = "") -> Settings {
        var s = Settings()
        s.servers = [ModelServer(url: url, name: Address.host(url))]
        return chat.isEmpty ? s : s.choosing(.chat, chat, on: "first")
    }
    private func list(_ url: String, _ models: ServerModel...) -> ModelList { ModelList(models: models, roundhouse: false, url: url) }

    // MARK: The move from one server

    private func opened(_ json: String) throws -> Settings { try JSONDecoder().decode(Settings.self, from: Data(json.utf8)) }
    @Test func theOldAddressAndChoicesBecomeTheFirstServer() throws {
        let s = try opened(#"{"url":"https://rh.example.net/base","models":{"chat":"local-think","images":"image"},"lastURL":"","voice":"anna"}"#)
        #expect(s.servers == [ModelServer(url: "https://rh.example.net/base", name: "rh.example.net")] && s.ready && s.voice == "anna")
        #expect(s.jobs == ["chat": JobPick(model: "local-think"), "images": JobPick(model: "image")])
        #expect(try JSONDecoder().decode(Settings.self, from: JSONEncoder().encode(s)) == s, "it happens once")
    }
    @Test func whoWasSignedOutStaysSoAndANewInstallHasNoServer() throws {
        let s = try opened(#"{"url":"","models":{"speak":"say"},"lastURL":"https://rh.example.net"}"#)
        #expect(!s.ready && s.url == "https://rh.example.net" && s.main.needsKey && s.pick(.speak).model == "say")
        #expect(try opened(#"{"url":"","models":{},"lastURL":""}"#) == Settings() && !Settings().ready)
    }
    /// The app may be closed at any moment after the update. What is saved is all old until the first change and all new after it.
    @Test func aCrashDuringTheMoveLosesNothing() throws {
        let name = "move-\(UUID().uuidString)", d = try #require(UserDefaults(suiteName: name)), url = "http://\(UUID().uuidString.lowercased()).example"
        defer { d.removePersistentDomain(forName: name); Keychain.remove(url) }
        d.set(Data(#"{"url":"\#(url)","models":{"images":"draw"}}"#.utf8), forKey: "settings")
        d.set(try JSONEncoder().encode(list(url, ServerModel(id: "a"))), forKey: "models")
        try Keychain.save("k1", for: url)
        let store = try Store.temporary()
        for _ in 0..<2 { let a = AppModel(store: store, defaults: d, secrets: Secrets()); #expect(a.settings.url == url && a.key == "k1" && a.model(.images) == "draw" && a.list?.models.map(\.id) == ["a"]) }
        let a = AppModel(store: store, defaults: d, secrets: Secrets())
        a.settings.readAnswers = true
        let b = AppModel(store: store, defaults: d, secrets: Secrets())
        #expect(b.settings == a.settings && b.settings.servers.count == 1 && b.key == "k1" && b.list?.models.map(\.id) == ["a"])
    }

    // MARK: Servers and jobs

    @Test func everyJobIsOnTheSameServerUntilItGetsItsOwn() {
        let s = one().putting(ModelServer(id: "b", url: "http://b"))
        #expect(Job.allCases.allSatisfy { s.of($0).id == "first" })
        for job in Job.allCases {
            let want: [Job] = job == .chat ? [.chat, .live] : [job]
            #expect(Job.allCases.filter { s.choosing(job, "m", on: "b").of($0).id == "b" } == want)
        }
        let chats = s.choosing(.chat, "m", on: "b")
        #expect(chats.url == "http://b" && chats.choosing(.chat, "", on: "first") == s, "back again")
    }
    @Test func whenTheMainServerGoesTheNextOneTakesItsPlace() {
        let s = one().putting(ModelServer(id: "b", url: "http://b")).putting(ModelServer(id: "c", url: "http://c")).choosing(.images, "draw", on: "first").choosing(.speak, "say", on: "c").choosing(.hear, "hear", on: "b")
            .removing("first", [.chat: JobPick(server: "b", model: "x"), .second: JobPick(server: "c", model: "d")])
        #expect(s.main.id == "b" && s.pick(.chat) == JobPick(server: "b", model: "x") && s.pick(.second) == JobPick(server: "c", model: "d"))
        #expect(s.pick(.speak) == JobPick(server: "c", model: "say") && s.pick(.hear) == JobPick(server: "b", model: "hear"))
        #expect(s.pick(.images) == JobPick(server: "b", model: ""), "nobody has one")
    }
    @Test func aNameIsShownOnlyWithSeveralAndOnlyThoseWithAJobAreInUse() {
        let s = one(), two = s.putting(ModelServer(id: "b", url: "http://b")).putting(ModelServer(id: "c", url: "http://c")).choosing(.hear, "x", on: "c")
        #expect(s.label(s.main) == "" && two.label(two.main) == "home.example" && two.inUse.map(\.id) == ["first", "c"])
        #expect(two.freeName("http://home.example:8080") == "home.example:8080" && two.nameProblem(" Home.Example ") != nil && two.nameProblem("Home.Example", "first") == nil && two.nameProblem(" ") != nil)
    }
    @Test func theSameAddressIsRecognised() { #expect(Address.same("http://Studio:80/v1", "http://studio/") && !Address.same("http://studio", "https://studio")) }
    @Test func theVoiceLeavesWithItsServer() {
        var s = one().putting(ModelServer(id: "b", url: "http://b"))
        s.voice = "anna"
        #expect(s.choosing(.images, "x", on: "b").voice == "anna" && s.choosing(.speak, "x", on: "b").voice == "")
    }
    @Test func theWordsOfAServer() {
        #expect(ServerWords.needs([.images]) == "Images need it." && ServerWords.needs([.speak]) == "Text to speech needs it." && ServerWords.needs([.chat, .images, .hear]) == "Chats, images and speech to text need it.")
    }
    @Test func offersSaysWhichSpeechJobsThePhoneCovers() {
        let chatOnly = list(Self.home, ServerModel(id: "llama"))
        #expect(CheckWords.offers(chatOnly, phoneSpeaks: false, ear: .no, system: false) == "Lists: chat.\nDoes not list: images, speech to text, text to speech.")
        #expect(CheckWords.offers(chatOnly, phoneSpeaks: true, ear: .no, system: false) == "Lists: chat.\nSpeech: this phone speaks.\nDoes not list: images, speech to text.")
        #expect(CheckWords.offers(chatOnly, phoneSpeaks: false, ear: .hear, system: false) == "Lists: chat.\nSpeech: this phone listens.\nDoes not list: images, text to speech.")
        #expect(CheckWords.offers(chatOnly, phoneSpeaks: false, ear: .load, system: false) == "Lists: chat.\nSpeech: this phone listens after a download.\nDoes not list: images, text to speech.")
        #expect(CheckWords.offers(chatOnly, phoneSpeaks: false, ear: .no, system: true) == "Lists: chat.\nSpeech: this phone listens.\nDoes not list: images, text to speech.")
        #expect(CheckWords.offers(chatOnly, phoneSpeaks: false, ear: .load, system: true) == "Lists: chat.\nSpeech: this phone listens after a download.\nDoes not list: images, text to speech.")
        #expect(CheckWords.offers(chatOnly, phoneSpeaks: true, ear: .hear, system: false) == "Lists: chat.\nSpeech: this phone listens and speaks.\nDoes not list: images.")
        #expect(CheckWords.offers(chatOnly, phoneSpeaks: true, ear: .no, system: true) == "Lists: chat.\nSpeech: this phone listens and speaks.\nDoes not list: images.")
        #expect(CheckWords.offers(chatOnly, phoneSpeaks: true, ear: .load, system: false) == "Lists: chat.\nSpeech: this phone speaks, and listens after a download.\nDoes not list: images.")
        #expect(CheckWords.offers(list(Self.home, ServerModel(id: "llama"), ServerModel(id: "hear", kind: "audio")), phoneSpeaks: true, ear: .hear, system: false) == "Lists: chat, speech to text.\nSpeech: this phone speaks.\nDoes not list: images.")
        #expect(CheckWords.offers(list(Self.home, ServerModel(id: "llama"), ServerModel(id: "say", kind: "speech")), phoneSpeaks: true, ear: .hear, system: false) == "Lists: chat, text to speech.\nSpeech: this phone listens.\nDoes not list: images.")
        #expect(CheckWords.offers(list(Self.home, ServerModel(id: "llama"), ServerModel(id: "hear", kind: "audio"), ServerModel(id: "say", kind: "speech")), phoneSpeaks: true, ear: .hear, system: false) == "Lists: chat, speech to text, text to speech.\nDoes not list: images.")
        #expect(CheckWords.offers(list(Self.home, ServerModel(id: "llama"), ServerModel(id: "img", kind: "image_generation"), ServerModel(id: "hear", kind: "audio"), ServerModel(id: "say", kind: "speech")), phoneSpeaks: true, ear: .hear, system: false) == "Lists: chat, images, speech to text, text to speech.")
    }

    // MARK: A backup

    private func doc(_ s: Settings?, chat: String = "auto", image: String = "image") throws -> BackupDoc {
        let a = try fresh()
        if let s { a.settings = s }
        var make = BackupMake(a), d = make.doc(keys: false)
        if s == nil { d.modelServers = nil; d.jobs = nil; d.chatModel = chat; d.imageModel = image }
        return d
    }
    private func fresh(_ secrets: Secrets = Secrets(saved: false)) throws -> AppModel { AppModel(store: try .temporary(), defaults: UserDefaults(suiteName: "servers-\(UUID().uuidString)")!, secrets: secrets) }
    private var here: Settings { one().putting(ModelServer(id: "s", url: Self.studio, name: "Studio")) }
    private func joined(_ here: Settings, _ d: BackupDoc, _ list: ModelList? = nil) -> JoinedServers { JoinedServers(here, d, list: { $0 == list?.url ? list : nil }) { "n" } }

    @Test func anOldFileBringsOnlyNamesThatTheMainServerHas() throws {
        let h = here.choosing(.images, "draw", on: "s"), s = joined(h, try doc(nil, chat: "sonnet", image: "image-fast"), list(Self.home, ServerModel(id: "sonnet"))).settings
        #expect(s.servers == h.servers && s.pick(.chat) == JobPick(server: "first", model: "sonnet") && s.pick(.images) == JobPick(server: "s", model: "draw"))
    }
    @Test func oneServerInTheFileBecomesTheOneHere() throws {
        let s = joined(one("http://new.example"), try doc(one("http://old.example", chat: "local-think")), list("http://new.example", ServerModel(id: "local-think"))).settings
        #expect(s.servers.map(\.url) == ["http://new.example"] && s.ready && !s.main.needsKey && s.pick(.chat).model == "local-think")
    }
    @Test func theSameAddressKeepsItsKeyAndOthersAskForTheirs() throws {
        var d = try doc(one().putting(ModelServer(id: "t", url: "http://studio.example/", name: "Studio")).putting(ModelServer(id: "u", url: "http://third.example", name: "Third")).putting(ModelServer(id: "v", url: "http://open.example", name: "Open"))
            .choosing(.images, "draw", on: "t").choosing(.speak, "say", on: "u"))
        for i in 0..<3 { d.modelServers?[i].keyed = true }
        let j = joined(here, d), s = j.settings
        #expect(s.servers.map(\.id) == ["first", "s", "u", "v"] && s.servers.map(\.needsKey) == [false, false, true, false])
        #expect(s.pick(.images) == JobPick(server: "s", model: "draw") && s.pick(.speak) == JobPick(server: "u", model: "say") && j.ids["t"] == "s")
    }
    @Test func theSameIdAtAnotherAddressGetsANewOne() throws {
        let s = joined(here, try doc(one().putting(ModelServer(id: "s", url: "http://elsewhere.example", name: "Studio")).choosing(.images, "draw", on: "s"))).settings
        #expect(s.servers.map(\.id) == ["first", "s", "n"] && s.server("s")?.url == Self.studio && s.pick(.images) == JobPick(server: "n", model: "draw") && s.server("n")?.name == "Studio 2")
    }
    @Test func theMainServerOfAFileIsKeptWhenThisPhoneHasAnotherOfItsServers() throws {
        var d = try doc(one(chat: "sonnet").putting(ModelServer(id: "t", url: Self.studio, name: "Studio")).choosing(.images, "draw", on: "t"))
        d.modelServers?[0].keyed = true
        // Setup was done with the second server of the file.
        let s = joined(one(Self.studio), d).settings
        #expect(s.servers.map(\.url) == [Self.home, Self.studio] && s.main.needsKey && s.server("first")?.name == "Studio")
        #expect(s.pick(.chat) == JobPick(server: "n", model: "sonnet") && s.pick(.images) == JobPick(server: "first", model: "draw"))
        // The same when this phone has both, in the other order.
        let both = joined(one(Self.studio).putting(ModelServer(id: "h", url: Self.home)), d).settings
        #expect(both.servers.map(\.id) == ["h", "first"] && !both.main.needsKey && both.pick(.chat) == JobPick(server: "h", model: "sonnet") && both.pick(.images) == JobPick(server: "first", model: "draw"))
    }
    @Test func whatAFileSaysWronglyIsLeftOut() throws {
        var d = try doc(one())
        d.modelServers?.append(.init(id: "x", name: "Blank", url: "", keyed: nil, typed: nil))
        d.jobs = ["chat": .init(server: "first", model: "auto"), "images": .init(server: "ghost", model: "draw"), "dreams": .init(server: "x", model: "y")]
        let s = joined(here, d).settings
        #expect(s.servers.map(\.id) == ["first", "s"] && s.pick(.images) == JobPick(server: "first", model: "draw") && s.jobs.count == 1)
    }
    @Test func aJobAtAPathOfItsOwnIsLeftOutAndNamed() throws {
        var d = try doc(one().putting(ModelServer(id: "t", url: Self.studio, name: "Studio")).choosing(.images, "draw", on: "t"))
        d.modelServers?[1].paths = ["images": "/draw"]
        let j = joined(Settings(), d)
        #expect(j.odd.map(\.server) == ["Studio"] && j.odd.map(\.job) == [.images] && j.settings.pick(.images).model == "" && j.settings.of(.images).id == j.settings.main.id)
    }
    @Test func aBackupSaysWhichServersHaveAKeyAndHoldsNone() throws {
        let a = try two()
        var make = BackupMake(a.app)
        let d = make.doc(keys: true), text = String(decoding: try JSONEncoder().encode(d), as: UTF8.self)
        #expect(d.modelServers?.map(\.keyed) == [true, true] && d.modelServers?.map(\.name) == [Address.host(a.s1.url), "Studio"] && !text.contains("key-one") && !text.contains("key-two"))
    }

    // MARK: What is sent where

    /// One server that chats and one that does the rest, each with its key.
    private func two(_ replies: StandIn.Reply..., secrets: Secrets = Secrets(saved: false)) throws -> (app: AppModel, s1: StandIn, s2: StandIn) {
        let s1 = try StandIn(), s2 = try StandIn(), a = try fresh(secrets)
        replies.forEach { s1.add($0) }
        for s in [s1, s2] {
            s.on("/v1/images/generations") { _ in .json(200, #"{"data":[{"b64_json":"aGk="}]}"#) }
            s.on("/v1/audio/speech") { _ in StandIn.Reply(type: "audio/mpeg", pieces: [Data("sound".utf8)]) }
            s.on("/v1/audio/transcriptions") { _ in .json(200, #"{"text":"Hello"}"#) }
        }
        try a.connect(url: s1.url, key: "key-one", list: ModelList(models: [ServerModel(id: "auto"), ServerModel(id: "other")], roundhouse: false, url: s1.url), chatModel: nil)
        let more = ModelList(models: [ServerModel(id: "far"), ServerModel(id: "image", kind: "image_generation"), ServerModel(id: "transcribe", kind: "audio"), ServerModel(id: "tts", kind: "speech")], roundhouse: false, url: s2.url)
        try a.add(Reached(url: s2.url, key: "key-two", list: more, chat: nil), name: "Studio", jobs: [.images: "image", .hear: "transcribe", .speak: "tts"])
        return (a, s1, s2)
    }
    private func posts(_ s: StandIn) -> [StandIn.Request] { s.requests.filter { $0.method == "POST" } }
    private func studio(_ a: AppModel) throws -> ModelServer { try #require(a.settings.servers.last) }

    @Test func eachJobGoesToItsServerWithItsKeyAndToNoOther() async throws {
        let (a, s1, s2) = try two(.words("Hi."))
        #expect(a.caps.images && a.caps.hear && a.caps.speak && a.model(.chat) == "auto")
        let c = ChatModel(a)
        c.submit("Hello"); await c.wait()
        _ = try await a.client(.images).image("A cat", model: a.model(.images))
        _ = try await a.speak("Hi", voice: "")
        #expect(posts(s1).allSatisfy { $0.path == "/v1/chat/completions" && $0.headers["authorization"] == "Bearer key-one" } && s1.chats.count >= 1)
        #expect(posts(s2).map(\.path) == ["/v1/images/generations", "/v1/audio/speech"] && posts(s2).allSatisfy { $0.headers["authorization"] == "Bearer key-two" })
    }
    /// What an open chat was sent must stay byte for byte what it was, or the server reads all of it again.
    @Test func anOpenChatIsTheSameAfterAServerCame() async throws {
        let (a, s1, _) = try two(.words("One."), .words("Two."))
        let b = try fresh(), c = ChatModel(b)
        try b.connect(url: s1.url, key: "key-one", list: ModelList(models: [ServerModel(id: "auto"), ServerModel(id: "image", kind: "image_generation")], roundhouse: false, url: s1.url), chatModel: nil)
        func head(_ r: StandIn.Request) throws -> [String] {
            let o = try #require(JSONSerialization.jsonObject(with: Data(r.body.utf8)) as? [String: Any]), m = try #require(o["messages"] as? [Any])
            return try [o["tools"] ?? [], Array(m.prefix(2))].map { String(decoding: try JSONSerialization.data(withJSONObject: $0, options: .sortedKeys), as: UTF8.self) }
        }
        c.submit("Hello"); await c.wait()
        try b.add(Reached(url: "http://127.0.0.1:9", key: "", list: a.list(of: .images), chat: nil), name: "Studio", jobs: [.images: "image"])
        c.submit("And now?"); await c.wait()
        #expect(s1.chats.count == 2)
        let first = try head(s1.chats[0]), then = try head(s1.chats[1])
        #expect(first == then && !s1.chats[1].body.contains("Studio"))
    }
    @Test func anotherModelIsAskedOnItsServerAndNobodyTakesItsPlace() async throws {
        let (a, s1, s2) = try two(.words("First."))
        let c = ChatModel(a), far = try studio(a)
        s2.add(.words("Second."))
        c.submit("Tea?"); await c.wait()
        let o = try #require(c.offer)
        #expect(c.choices(o).map { "\($0.model.id) \($0.server.id)" } == ["other first", "far \(far.id)"])
        c.ask(another: "far", on: far.id); await c.wait()
        #expect(c.entries.last?.text == "Second." && c.entries.last?.place == far.id && c.entries.last.flatMap(c.heads) == "far on Studio")
        #expect(s1.chats.count == 1 && s2.chats.count == 1 && s2.chats[0].headers["authorization"] == "Bearer key-two")
        a.remove(far, [:])
        c.regenerate(); await c.wait()
        #expect(s1.chats.count == 1 && s2.chats.count == 1 && c.hint == "The server that has far was removed.")
    }
    @Test func oneThatIsAwayLeavesTheOtherAlone() async throws {
        let (a, s1, s2) = try two(.words("Still here."))
        s2.sleep(true)
        await a.refresh(try studio(a))
        let far = try studio(a)
        #expect(a.link(of: .images) == .down && a.link != .down && a.missing && a.away(.images) == "Studio is not answering." && a.away(.chat) == nil && a.caps.images)
        #expect(a.status(far).words == "Not answering. Images, speech to text and text to speech need it.")
        let c = ChatModel(a)
        c.submit("Hello"); await c.wait()
        #expect(c.entries.last?.text == "Still here." && posts(s1).allSatisfy { $0.path == "/v1/chat/completions" }, "no picture goes to the other one")
        #expect(a.liveNeeds == (a.ear.ready ? a.phone.ready ? nil : "Live needs Studio. It is not answering." : "Live needs Studio. It is not answering."))
    }
    @Test func aServerWithoutAJobIsNotContacted() async throws {
        let (a, s1, s2) = try two()
        for job in [Job.images, .hear, .speak] { a.choose(job, "", on: a.settings.main) }
        let had = s2.requests.count
        await a.refresh(); await a.lookAgain()
        let far = try studio(a)
        #expect(s2.requests.count == had && !s1.requests.isEmpty && a.status(far).words == "Not used")
    }
    @Test func aServerThatGoesMovesItsJobsAndDeletesItsKeyOnly() async throws {
        let (a, s1, s2) = try two(secrets: Secrets())
        let s = try studio(a)
        #expect(a.moves(from: s).map(\.job) == [.images, .hear, .speak] && a.moves(from: s).allSatisfy { $0.to == nil })
        // The other way round: the chats can go to the second one, and a person picks the model where nothing says which.
        let m = a.moves(from: a.settings.main)
        #expect(m.map(\.job) == [.chat] && m[0].to == JobPick(server: s.id, model: "far"))
        a.remove(a.settings.main, [.chat: try #require(m[0].to)])
        #expect(a.settings.servers.map(\.url) == [s2.url] && a.model(.chat) == "far" && a.model(.images) == "image" && a.key == "key-two")
        #expect(Keychain.read(s1.url) == nil && Keychain.read(s2.url) == "key-two")
        a.signOut()
        #expect(!a.ready && a.settings.url == s2.url && Keychain.read(s2.url) == nil)
    }
    @Test func aModelThatIsGoneIsNamed() throws {
        let (a, _, _) = try two()
        a.choose(.images, "local-draw")
        #expect(a.model(.images) == "image" && a.gone(.images) == "local-draw is not listed. Using image for now." && a.gone(.speak) == nil)
        #expect(a.now(.images) == "Now: image on Studio")
    }
    @Test func aNewAddressKeepsTheOtherServer() throws {
        let (a, s1, s2) = try two(secrets: Secrets())
        try a.connect(Reached(url: "http://new.example", key: "key-new", list: nil, chat: "x"), to: "first")
        #expect(a.settings.servers.map(\.url) == ["http://new.example", s2.url] && a.model(.images) == "image" && a.key == "key-new" && Keychain.read(s1.url) == nil)
        Keychain.remove("http://new.example"); Keychain.remove(s2.url)
    }

    @Test func researchModelDefaultsToSameAsChatAndPreservesServerOrder() throws {
        let a = try fresh()
        let body = """
        {
          "data": [
            {"id": "zeta-70b", "modality": "text"},
            {"id": "alpha-8b", "modality": "text"},
            {"id": "deep-research-pro", "modality": "text"},
            {"id": "research", "modality": "text", "owned_by": "roundhouse-alias"},
            {"id": "agent-r", "modality": "text", "roundhouse": {"caps": {"research": true}}}
          ]
        }
        """
        let parsed = try #require(ModelList.parse(Data(body.utf8), url: Self.home))
        try a.connect(url: Self.home, key: "k", list: parsed, chatModel: "alpha-8b")
        #expect(a.model(.research) == "" && a.researchModel().model == "alpha-8b" && !a.researchModel().searches)
        #expect(a.options(.research, a.settings.main).map(\.id) == ["zeta-70b", "alpha-8b", "deep-research-pro", "research", "agent-r"])
        let byId = Dictionary(uniqueKeysWithValues: parsed.models.map { ($0.id, $0) })
        #expect(byId["deep-research-pro"]?.searches != true && byId["research"]?.searches == true && byId["agent-r"]?.searches == true)
        a.choose(.research, "agent-r")
        #expect(a.researchModel().model == "agent-r" && a.researchModel().searches)
        a.choose(.research, "")
        #expect(a.researchModel().model == "alpha-8b" && !a.researchModel().searches)
    }
}
