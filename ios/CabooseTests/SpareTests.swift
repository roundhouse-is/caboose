import Foundation
import Testing
@testable import Caboose

/// The cases of SpareTest on Android, and what two servers are sent while one is away.
@MainActor struct SpareTests {
    nonisolated private static let pc = "http://192.168.1.20:13305", studio = "https://studio.example", other = "https://other.example"
    private func model(_ id: String, vision: Bool? = nil, remote: Bool? = nil) -> ServerModel { ServerModel(id: id, vision: vision, remote: remote) }
    private func list(_ url: String, _ program: HomeProgram?, _ models: ServerModel...) -> ModelList { ModelList(models: models, roundhouse: false, url: url, program: program) }
    /// A computer at home for the chats, and Studio, which draws. Both have said what they have.
    private func app(pc: AppModel.Link = .down, studio: AppModel.Link = .ok, job: Bool = true, with more: [ModelServer] = []) throws -> AppModel {
        let a = try fresh()
        var s = Settings()
        s.servers = [ModelServer(url: Self.pc, name: "PC"), ModelServer(id: "studio", url: Self.studio, name: "Studio")] + more
        s = s.choosing(.chat, "qwen", on: "first")
        a.settings = job ? s.choosing(.images, "draw", on: "studio") : s
        a.states.set(Self.pc, list: list(Self.pc, .lemonade, model("qwen")))
        a.states.set(Self.studio, list: list(Self.studio, nil, model("large"), model("small")))
        a.states.set(Self.pc, link: pc); a.states.set(Self.studio, link: studio)
        return a
    }
    private func third(_ a: AppModel) {
        a.settings = a.settings.putting(ModelServer(id: "other", url: Self.other, name: "Other")).choosing(.speak, "", on: "other")
        a.states.set(Self.other, list: list(Self.other, nil, model("x"))); a.states.set(Self.other, link: .ok)
    }

    // MARK: When it asks

    @Test func itAsksWhenTheComputerIsAway() throws {
        guard case .ask(let w, let pays) = try app().spare else { Issue.record("nobody is asked"); return }
        #expect(w.server.id == "studio" && w.model == "large" && pays)
        #expect(Spare.title(w.name) == "Ask Studio while your computer is away?")
        #expect(Spare.line(w, pays: pays) == "Your chat then goes to large on Studio, and that may cost money. Caboose remembers your answer.")
    }
    @Test func nobodyIsAskedWithoutAReason() throws {
        for l in [AppModel.Link.ok, .unknown, .checking, .refused] { #expect(try app(pc: l).spare == nil) }
        let a = try app(); a.network = false
        #expect(a.spare == nil, "the iPhone has no network")
    }
    @Test func onlyAServerThatAnswersIsOffered() throws {
        for l in [AppModel.Link.unknown, .down, .refused, .checking] {
            let a = try app(studio: l)
            #expect(a.spare == nil)
            a.settings.spares = [Self.studio: "large"]
            #expect(a.spare == nil)
        }
        let a = try app(); a.settings.servers[1].needsKey = true
        #expect(a.spare == nil)
    }
    /// Nothing goes to it before the yes, so it is offered from what it listed when it was added.
    @Test func aServerWithoutAJobIsNotContactedBeforeTheYes() throws {
        let a = try app(studio: .unknown, job: false)
        #expect(a.spareDue.isEmpty)
        let w = try #require(a.spare?.asks)
        a.answer(w, true)
        #expect(a.spare == nil && a.settings.spares == [Self.studio: "large"], "now it is looked at first")
    }
    @Test func itIsOnlyForAComputerAtHome() throws {
        let a = try app()
        a.states.set(Self.pc, list: list(Self.pc, nil, model("qwen")))
        #expect(a.spare == nil)
        a.states.set(Self.pc, list: list(Self.pc, .ollama, model("qwen", remote: true)))
        #expect(a.spare == nil, "the program only passes it on")
        a.states.set(Self.pc, list: list(Self.pc, .ollama, model("qwen")))
        #expect(a.spare != nil)
    }
    @Test func anotherProgramOnTheSameComputerIsNoHelp() throws {
        let a = try app(), url = "http://192.168.1.20:11434"
        a.settings.servers[1].url = url
        a.states.set(url, list: list(url, .ollama, model("large"))); a.states.set(url, link: .ok)
        #expect(a.spare == nil)
    }
    @Test func anotherComputerAtHomeCostsNothing() throws {
        let a = try app()
        a.states.set(Self.studio, list: list(Self.studio, .ollama, model("large")))
        guard case .ask(let w, let pays) = a.spare else { Issue.record("nobody is asked"); return }
        #expect(!pays && Spare.line(w, pays: pays) == "Your chat then goes to large on Studio. Caboose remembers your answer.")
        a.states.set(Self.studio, list: list(Self.studio, .ollama, model("large", remote: true)))
        guard case .ask(_, true) = a.spare else { Issue.record("a service behind the program may cost money"); return }
    }
    @Test func ollamaSaysWhichModelsItPassesOn() throws {
        let l = try #require(ModelList.parse(Data(#"{"models":[{"model":"big:cloud","remote_host":"https://ollama.com"},{"model":"qwen"}]}"#.utf8)))
        #expect(l.models.map(\.remote) == [true, nil])
    }

    // MARK: The answer

    @Test func aYesAndANoAreRemembered() throws {
        let a = try app(), w = try #require(a.spare?.asks)
        a.answer(w, true)
        #expect(a.spare == .use(w))
        a.setSpare(w.server, false)
        #expect(a.spare == nil)
        #expect(try JSONDecoder().decode(Settings.self, from: JSONEncoder().encode(a.settings)).spares == [Self.studio: ""])
    }
    @Test func aYesIsForTheOneThatWasNamed() throws {
        let a = try app(); third(a)
        a.answer(try #require(a.spare?.asks), true)
        #expect(a.settings.spares == [Self.studio: "large"])
        a.states.set(Self.studio, link: .down)
        #expect(a.spare?.asks?.name == "Other", "it never counts for the next one")
    }
    @Test func whoWaitsIsNotAskedAboutOneAfterTheOther() throws {
        let a = try app()
        a.answer(try #require(a.spare?.asks), false)
        #expect(a.spare == nil)
        third(a)
        #expect(a.spare?.asks?.name == "Other", "one that is added later is a new question")
        let b = try app(); third(b)
        b.answer(try #require(b.spare?.asks), false)
        #expect(b.spare == nil)
    }
    /// The id stays when somebody types another address for it.
    @Test func aYesDoesNotFollowAnAddressAndGoesWithItsServer() throws {
        let a = try app(), w = try #require(a.spare?.asks)
        a.answer(w, true)
        a.remove(w.server, [:])
        #expect(a.settings.spares.isEmpty)
        let b = try app(), new = "https://new.example"
        b.answer(w, true)
        try b.connect(Reached(url: new, key: "", list: list(new, nil, model("large")), chat: nil), to: "studio")
        #expect(b.settings.servers[1].url == new && b.spare?.asks != nil)
    }
    @Test func theModelIsTheOneForSecondOpinionsElseTheUsualOne() throws {
        let a = try app()
        a.settings = a.settings.choosing(.second, "small", on: "studio")
        #expect(a.spare?.asks?.model == "small")
        a.settings = a.settings.choosing(.second, "", on: "studio")
        a.states.set(Self.studio, list: list(Self.studio, nil, model("auto"), model("large")))
        #expect(a.spare?.asks?.model == "auto")
        a.settings.spares = [Self.studio: "large"]
        #expect(a.spare?.uses?.model == "large")
        a.states.set(Self.studio, list: list(Self.studio, nil, model("small")))
        #expect(a.spare?.uses?.model == "small", "one that is gone is replaced on the same server")
    }
    @Test func othersAreLookedAtOnlyWhenNeeded() throws {
        func due(_ pc: AppModel.Link, _ studio: AppModel.Link, _ said: String? = nil) throws -> [String] {
            let a = try app(pc: pc, studio: studio)
            if let said { a.settings.spares = [Self.studio: said] }
            return a.spareDue.map(\.id)
        }
        #expect(try due(.ok, .unknown) == [] && due(.down, .unknown) == ["studio"] && due(.down, .down) == [])
        #expect(try due(.down, .down, "large") == ["studio"] && due(.down, .ok, "large") == [] && due(.down, .unknown, "") == [])
    }
    @Test func settingsCanChangeTheAnswer() throws {
        let a = try app()
        #expect(a.sparesAsked.isEmpty)
        a.answer(try #require(a.spare?.asks), false)
        #expect(a.sparesAsked.map(\.yes) == [false])
        a.setSpare(a.settings.servers[1], true)
        #expect(a.sparesAsked.map(\.yes) == [true] && a.spare?.uses?.model == "large")
    }

    // MARK: What goes out

    private nonisolated static let home = #"{"data":[{"id":"Qwen","owned_by":"lemonade","labels":["tool-calling"],"downloaded":true}]}"#
    private nonisolated static func cards(_ vision: Bool) -> String { #"{"data":[{"id":"large","modality":"text","supported_parameters":["tools"],"architecture":{"input_modalities":["text"\#(vision ? #","image""# : "")]}}]}"# }
    /// The computer sleeps. Both stand-ins are on this Mac, so one has another name for it.
    private func asleep(sees: Bool = true) async throws -> (pc: StandIn, studio: StandIn, app: AppModel, chat: ChatModel) {
        let pc = try StandIn(models: Self.home), studio = try StandIn(models: Self.cards(sees)), a = try fresh()
        pc.on("/v1/health") { _ in .json(200, #"{"all_models_loaded":[{"model_name":"Qwen","recipe_options":{"ctx_size":65536}}]}"#) }
        guard case .listed(let l) = await Server(url: pc.url, key: "").look() else { throw CocoaError(.coderInvalidValue) }
        try a.connect(url: pc.url, key: "", list: l, chatModel: "Qwen")
        let url = studio.url.replacing("127.0.0.1", with: "localhost")
        try a.add(Reached(url: url, key: "", list: ModelList.parse(Data(Self.cards(sees).utf8), url: url), chat: nil), name: "Studio", jobs: [:])
        a.states.set(url, link: .unknown)
        pc.sleep(true)
        return (pc, studio, a, ChatModel(a))
    }

    @Test func nothingGoesThereWithoutAYesAndThenItAnswersUntilTheComputerIsBack() async throws {
        let (pc, studio, a, c) = try await asleep()
        studio.add(.words("From the studio.")); pc.add(.words("From home."))
        c.submit("Good morning"); await c.wait()
        await a.lookAgain(); c.sendNext()
        #expect(c.queue.count == 1 && !c.busy && studio.requests.isEmpty)
        a.answer(try #require(a.spare?.asks), true)
        try await until { a.spare?.uses != nil }
        c.sendNext(); await c.wait()
        #expect(c.queue.isEmpty && c.entries.last?.text == "From the studio." && c.entries.last.flatMap { c.heads($0) } == "large on Studio" && c.next == nil)
        #expect(studio.chats.count == 1 && pc.chats.isEmpty)
        pc.sleep(false); await a.refresh(quiet: true)
        #expect(a.spare == nil)
        c.submit("And now?"); await c.wait()
        #expect(c.entries.last?.text == "From home." && studio.chats.count == 1 && pc.chats.count == 1)
    }
    @Test func aNoWaitsForTheComputer() async throws {
        let (pc, studio, a, c) = try await asleep()
        c.submit("Good morning"); await c.wait()
        a.answer(try #require(a.spare?.asks), false)
        await a.lookAgain(); c.sendNext(); await c.wait()
        #expect(c.queue.count == 1 && studio.requests.isEmpty)
        pc.sleep(false); await a.refresh(quiet: true); c.sendNext(); await c.wait()
        #expect(c.queue.isEmpty && pc.chats.count == 1 && studio.requests.isEmpty)
    }
    @Test func aPhotoWaitsForSomebodyWhoSees() async throws {
        for sees in [true, false] {
            let (_, studio, a, c) = try await asleep(sees: sees)
            let tinyPng = Data(base64Encoded: "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8DwHwAFBQIAX8jx0gAAAABJRU5ErkJggg==")!
            c.photos = [tinyPng]; c.draft = "What is this?"; c.send(); await c.wait()
            a.answer(try #require(a.spare?.asks), true)
            try await until { a.spare?.uses != nil }
            c.sendNext(); await c.wait()
            #expect(studio.chats.count == (sees ? 1 : 0) && c.queue.count == (sees ? 0 : 1))
        }
    }
    /// Its list said that it sees. The photo goes back to waiting, and is not sent there again.
    @Test func aPhotoThatIsRefusedWaits() async throws {
        let (_, studio, a, c) = try await asleep()
        studio.add(.json(400, #"{"error":{"message":"This model does not support image input"}}"#))
        let tinyPng = Data(base64Encoded: "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8DwHwAFBQIAX8jx0gAAAABJRU5ErkJggg==")!
        c.photos = [tinyPng]; c.draft = "What is this?"; c.send(); await c.wait()
        a.answer(try #require(a.spare?.asks), true)
        try await until { a.spare?.uses != nil }
        c.sendNext(); await c.wait(); c.sendNext(); await c.wait()
        #expect(studio.chats.count == 1 && c.queue.count == 1 && c.entries.isEmpty && c.hint == nil)
    }
    @Test func whenItIsAwayTooTheMessageWaits() async throws {
        let (_, studio, a, c) = try await asleep()
        c.submit("Good morning"); await c.wait()
        a.answer(try #require(a.spare?.asks), true)
        try await until { a.spare?.uses != nil }
        studio.sleep(true)
        c.sendNext(); await c.wait()
        #expect(c.queue.map(\.text) == ["Good morning"] && c.entries.isEmpty && a.spare == nil)
    }
}
