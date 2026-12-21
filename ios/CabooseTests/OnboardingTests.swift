import Foundation
import Testing
@testable import Caboose

/// First run: connected opens the chat with one green line, gone with the first answer.
@MainActor struct OnboardingTests {
    @Test func connectedFromSetupShowsTheGreenLineUntilTheFirstAnswer() async throws {
        let s = try StandIn(.words("Hello.")), a = try fresh()
        #expect(!a.settings.connectedLine)
        try a.connectFromSetup(Reached(url: s.url, key: "", list: ModelList(models: [ServerModel(id: "auto")], roundhouse: false, url: s.url), chat: "auto"))
        #expect(a.ready && a.settings.connectedLine)
        let c = ChatModel(a)
        c.submit("Hi"); await c.wait()
        #expect(!a.settings.connectedLine && c.entries.contains { $0.role == .assistant })
    }
    @Test func noticeOfferStandsAfterComingBackNotOnLeaving() async throws {
        let s = try StandIn(.words("Slow answer", gap: 0.03)), a = try fresh(), c = ChatModel(a)
        #expect(NoticeTiming.offer(leftDuringAnswer: true, alreadyAnswered: false))
        #expect(!NoticeTiming.offer(leftDuringAnswer: false, alreadyAnswered: false))
        #expect(!NoticeTiming.offer(leftDuringAnswer: true, alreadyAnswered: true))
        _ = s; _ = c
    }
    @Test func startersAreThreeAtMostAndWaitForTheList() {
        let all = Starters.State(listLoaded: true, webSearch: true, reminders: true, images: true)
        #expect(Starters.list(all) == [Starters.news, Starters.reminder, Starters.plan])
        #expect(Starters.list(all).count == 3)
        #expect(Starters.list(Starters.State(listLoaded: false, webSearch: true, reminders: true)).isEmpty)
        #expect(Starters.list(all).isEmpty == false)
        #expect(Starters.list(Starters.State(listLoaded: true, fromBackup: true, webSearch: true)).isEmpty)
        #expect(Starters.list(Starters.State(listLoaded: true, temporary: true, reminders: true)) == [Starters.plan])
        #expect(Starters.list(Starters.State(listLoaded: true, images: true)) == [Starters.plan, Starters.draw])
        #expect(Starters.list(all).isEmpty == false)
        #expect(Starters.list(all).first == Starters.news)
        #expect(Starters.list(Starters.State(listLoaded: true, webSearch: true, reminders: true, calendar: true)) == [Starters.news, Starters.reminder, Starters.calendar])
    }
    @Test func otherWaysFoldsTheRest() {
        #expect(FirstRunChoices.mainLines.count == 3)
        #expect(FirstRunChoices.otherTitles == ["Continue with ChatGPT", FirstRunChoices.planTitle, FirstRunChoices.example, FirstRunChoices.address])
    }
    @Test func aPermissionQuestionHasAReasonFirst() {
        #expect(PermissionTiming.ownLineFirst(allowed: false))
        #expect(!PermissionTiming.ownLineFirst(allowed: true))
        #expect(PermissionTiming.mic.contains("microphone"))
        #expect(PermissionTiming.calendar.contains("changes nothing"))
    }
    @Test func addressTextStaysBehindTheHelpLink() {
        #expect(!FirstRunChoices.addressIntro.lowercased().contains("base url"))
        #expect(FirstRunChoices.addressHelp.contains("base URL"))
        #expect(FirstRunChoices.roundhouseHelp.contains("rh keys mint"))
        #expect(FirstRunChoices.connectHelp == "Where do I find these?")
    }
    @Test func theExampleSetsNoTimerOnNoAndSetsItOnYes() {
        let no = ExampleView.after(.no), yes = ExampleView.after(.once)
        #expect(no == .skipped && no.steps[1].state == .skipped && no.answer.hasSuffix("I did not set the timer, because you said no."))
        #expect(yes == .allowed && yes.steps[1].state == .done && yes.answer.hasSuffix("The timer for 20 minutes is set."))
        #expect(ExampleView.after(.always) == .allowed)
    }
    @Test func aKeyThatWorksSaysHowManyModelsAJobCanUse() {
        #expect(ModelList(models: [ServerModel(id: "glm-6")]).opens == "It opens 1 model.")
        #expect(ModelList(models: [ServerModel(id: "glm-6"), ServerModel(id: "draw", kind: "image_generation"), ServerModel(id: "vectors", kind: "embedding")]).opens == "It opens 2 models.")
    }
    @Test func theHomeComputerPageSaysAboutTheLocalNetworkFirst() {
        #expect(HomeWords.localNetwork == "iPhone will ask to let Caboose find devices on your Wi-Fi. Allow it.")
    }
    @Test func settingsSaysNothingForWhatIsNotSetUp() {
        for quiet in ["Off", "Not picked", "Not installed", "Not backed up", "None", "Not chosen", "Not set", "No sites"] { #expect(SettingsQuiet.state(quiet).isEmpty) }
        #expect(SettingsQuiet.state("Connected") == "Connected")
        #expect(SettingsQuiet.state("Installed") == "Installed")
    }
    @Test func secondOpinionShowsOffOrChosenModel() {
        #expect(SettingsView.modelValue(for: .second, model: "", title: "") == "Off")
        #expect(SettingsView.modelValue(for: .second, model: "small-9b", title: "Small 9B") == "Small 9B")
        #expect(SettingsView.modelValue(for: .research, model: "", title: "") == "Same as chat")
    }
    @Test func theModelProbeTriesEachNameWithOneWord() async throws {
        let s = try StandIn()
        s.on("/v1/chat/completions") { req in
            let model = JSON.parse(req.body)?["model"]?.text ?? ""
            return model == "first" ? .json(400, #"{"error":{"message":"no chat"}}"#) : .words("OK")
        }
        let list = ModelList(models: [ServerModel(id: "first"), ServerModel(id: "second")], kinds: false, roundhouse: false, url: s.url)
        #expect(ModelProbe.needed(list: list, asksChat: true))
        #expect(!ModelProbe.needed(list: list, asksChat: false))
        #expect(!ModelProbe.needed(list: ModelList(models: list.models, kinds: true, url: s.url), asksChat: true))
        let found = await ModelProbe.first(server: Server(url: s.url, key: "k", roundhouse: false, list: list), models: ModelProbe.candidates(list))
        #expect(found.kept == "second" && s.chats.count == 2)
        let contents = s.chats.compactMap { JSON.parse($0.body)?["messages"]?.items?.first?["content"]?.text }
        #expect(contents == ["OK", "OK"])
    }
    @Test func theGreenLineUsesTheShortServerName() throws {
        let a = try fresh()
        var s = Settings()
        s.servers = [ModelServer(url: "https://bare.example")]
        a.settings = s
        #expect(a.serverName == "your server at bare.example")
        #expect(a.serverLineName == "bare.example")
        s.servers = [ModelServer(url: Service.openRouter.api)]
        a.settings = s
        #expect(a.serverLineName == "OpenRouter")
    }
    @Test func theVoiceNamesAServerByItsNameElseItsHost() throws {
        let a = try fresh()
        var s = Settings()
        s.servers = [ModelServer(url: "http://127.0.0.1:1", name: "Roundhouse")]
        a.settings = s
        #expect(a.serverName == "Roundhouse")
        #expect(a.jobName(.hear) == "Roundhouse")
        s.servers = [ModelServer(url: "http://127.0.0.1:1", name: "127.0.0.1")]
        a.settings = s
        #expect(a.jobName(.hear) == "127.0.0.1")
        #expect(a.serverName == "your server at 127.0.0.1")
    }
    @Test func aSettingsValueFromBeforeTheLineHasItOff() throws {
        let old = Settings()
        #expect(!old.connectedLine)
        let a = try fresh()
        #expect(!a.settings.connectedLine)
    }
    @Test func theModelProbeFollowsTheSharedCases() throws {
        final class Here {}
        struct Doc: Decodable {
            struct Card: Decodable { let tone: String; let title: String; let line: String }
            struct Expect: Decodable { let order: [String]; let kept: String?; let card: Card }
            struct Case: Decodable { let id: String; let models: [ModelProbe.Model]; let chatModel: String; let outcomes: [String: String]; let expect: Expect }
            let cases: [Case]
        }
        let url = try #require(Bundle(for: Here.self).url(forResource: "model-probe", withExtension: "json"))
        let doc = try JSONDecoder().decode(Doc.self, from: Data(contentsOf: url))
        for c in doc.cases {
            let r = ModelProbe.rule(models: c.models, chat: c.chatModel, outcomes: c.outcomes)
            #expect(r.order == c.expect.order, "\(c.id): order")
            #expect(r.kept == c.expect.kept, "\(c.id): kept")
            #expect(r.card.tone == c.expect.card.tone, "\(c.id): tone")
            #expect(r.card.title == c.expect.card.title, "\(c.id): title")
            #expect(r.card.line == c.expect.card.line, "\(c.id): line")
        }
    }

}
