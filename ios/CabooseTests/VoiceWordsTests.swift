import Foundation
import Testing
@testable import Caboose

/// What the Voice page says of Live and of the servers. The same cases as `VoiceWordsTest` on Android.
struct VoiceWordsTests {
    @Test func liveSaysWhatItTalksWith() {
        #expect(VoiceWords.live(talks: true, way: .anytime, hears: true) == VoiceWords.anytime)
        #expect(VoiceWords.live(talks: true, way: .anytime, hears: false) == VoiceWords.anytime, "one model hears and speaks")
        #expect(VoiceWords.live(talks: true, way: .turns, hears: true) == VoiceWords.choseTurns)
        #expect(VoiceWords.live(talks: false, way: .anytime, hears: true) == VoiceWords.turns)
        for talks in [true, false] { #expect(VoiceWords.live(talks: talks, way: .turns, hears: false) == "Live cannot hear you yet. Choose who listens below.") }
    }

    private static let url = "http://studio.example:8080"
    private func talk(_ id: String) -> ServerModel { ServerModel(id: id, kind: Job.chat.kind, voices: ["female", "male"], realtime: true, realtimeProbed: true) }
    @MainActor private func app(_ models: [ServerModel]) throws -> AppModel {
        let a = AppModel(store: try tempStore(), defaults: UserDefaults(suiteName: UUID().uuidString)!, secrets: Secrets(saved: false))
        a.settings = a.settings.putting(ModelServer(id: ModelServer.first, url: Self.url, name: "Studio"))
        a.states.set(Self.url, list: ModelList(models: models, roundhouse: false, url: Self.url))
        return a
    }

    /// As 0.20.0 left it: one llama.cpp server for chats, its model found by the probe, nothing chosen but a voice of the iPhone.
    @MainActor @Test func aModelThatTalksDoesNotTakeReadingAloudOver() throws {
        let a = try app([talk("talk-2b")]), s = a.settings.main
        a.settings.phoneVoices = ["de": "de-a"]
        #expect(a.speakers.first == .phone && !a.caps.speak && a.model(.speak).isEmpty)
        #expect(a.others(.speak).map(\.model) == ["talk-2b"], "offered on the server of the job")
        #expect(a.options(.speak, s).map(\.id) == ["talk-2b"] && a.can(.speak, s) && a.moving(.speak, to: s) == nil, "a person has to pick it")
        a.choose(.speak, "talk-2b", on: s)
        #expect(a.speakers.first == .server && a.model(.speak) == "talk-2b" && a.others(.speak).isEmpty)
        a.states.set(Self.url, list: ModelList(models: [ServerModel(id: "other", kind: Job.chat.kind)], roundhouse: false, url: Self.url))
        #expect(a.speakers.first == .phone, "gone again, and nobody else took its place")
    }
    @MainActor @Test func aSpeechModelStaysWhereAModelThatTalksStandsBefore() throws {
        let both = [talk("a-talk"), ServerModel(id: "kokoro", kind: Job.speak.kind)], a = try app(both)
        #expect(a.model(.speak) == "kokoro" && a.usual(.speak, Self.url, a.list) == "kokoro")
        #expect(a.others(.speak).map(\.model) == ["a-talk"])
        a.choose(.speak, "a-talk")
        #expect(a.model(.speak) == "a-talk" && a.others(.speak).map(\.model) == ["kokoro"], "the way back")

        // Another server is offered its speech model first.
        let b = try app([ServerModel(id: "chat-a", kind: Job.chat.kind)]), home = "http://home.example:8080"
        b.settings = b.settings.putting(ModelServer(id: "home", url: home, name: "Home"))
        b.states.set(home, list: ModelList(models: both, roundhouse: false, url: home))
        #expect(b.others(.speak).map(\.model) == ["kokoro"])
    }
    @Test func aMissingVoiceIsAboutReadingAloudAndAboutEveryServer() {
        #expect(VoiceWords.mute(only: "Harbor") == "Reads your answers aloud. Harbor has no voice for that.")
        #expect(VoiceWords.mute(only: nil) == "Reads your answers aloud. None of your servers has a voice for that.")
        #expect(VoiceWords.deaf(only: "Harbor") == "Harbor does not write down speech.")
        #expect(VoiceWords.deaf(only: nil) == "None of your servers writes down speech.")
    }
}
