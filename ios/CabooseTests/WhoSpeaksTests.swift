import Foundation
import Testing
@testable import Caboose

/// The cases of WhoSpeaksTest and PhoneVoicesTest on Android, and what differs on an iPhone.
@MainActor @Suite struct WhoSpeaksTests {
    @Test func theServerKeepsItsVoiceAndThePhoneDoesWhatItCannot() {
        #expect(Who.order(server: true, phone: true, phoneFirst: false) == [.server, .phone] && Who.order(server: true, phone: true, phoneFirst: true) == [.phone, .server])
        #expect(Who.order(server: false, phone: true, phoneFirst: false) == [.phone] && Who.order(server: true, phone: false, phoneFirst: true) == [.server], "a choice for the phone means nothing without a voice")
        #expect(Who.order(server: false, phone: false, phoneFirst: true).isEmpty)
    }

    // MARK: The rest of an answer

    private final class Heard { var all: [String] = [], told: [Error] = [] }
    private func read(_ text: String, _ h: Heard = Heard(), server: @escaping @MainActor (String) async throws -> String, phone: @escaping @MainActor (String) async throws -> String) async throws -> [String] {
        try await Speech.read(text, by: SpeechMaker(voice: "v", spare: phone, fell: { h.told.append($0) }, ask: server)) { h.all.append($0) }
        return h.all
    }
    private let long = (1...30).map { "Sentence number \($0) is here." }.joined(separator: " ")
    private func core(_ s: String) -> String { s.filter { $0.isLetter || $0.isNumber } }

    @Test(arguments: [ServerError.unreachable, .refused(503, "busy"), .refused(400, "no voice v")])
    func thePhoneReadsTheRestAndNothingIsLostOrSaidTwice(_ e: ServerError) async throws {
        var asked = 0
        let h = Heard()
        _ = try await read(long, h, server: { asked += 1; if asked > 1 { throw e }; return "S\($0)" }, phone: { "P\($0)" })
        #expect(core(h.all.map { $0.dropFirst() }.joined()) == core(long) && h.all.first?.first == "S" && h.all.dropFirst().allSatisfy { $0.first == "P" })
        #expect(asked == 2, "the server is not asked again in this answer")
        #expect(h.told.map { $0 as? ServerError } == [e])
    }
    @Test func aTextTheServerRefusesInEveryFormIsReadByThePhone() async throws {
        let heard = try await read("One is here. \(String(repeating: "x", count: 80)) is refused.", server: { if $0.contains("xx") { throw ServerError.refused(400, "bad") }; return "S\($0)" }, phone: { "P\($0)" })
        #expect(heard.joined().count { $0 == "x" } == 80 && heard.last?.first == "P")
    }
    @Test func whenBothFailTheFirstFaultIsTold() async {
        await #expect(throws: ServerError.refused(503, "busy")) { try await read("Hi.", server: { _ in throw ServerError.refused(503, "busy") }, phone: { _ in throw PhoneVoices.failed }) }
    }
    @Test func aStopIsNoFailureOfTheServer() async {
        let h = Heard()
        let w = Task { try await read("Hi.", h, server: { _ in try await hang(); return "" }, phone: { $0 }) }
        await Task.yield(); w.cancel(); _ = await w.result
        #expect(h.all.isEmpty && h.told.isEmpty)
    }

    // MARK: The voices

    private let own = ["en-US", "de-DE", "en-GB"]
    private let all = [LocalVoice(id: "fr-a", tag: "fr-FR", name: "Thomas"), .init(id: "de-b", tag: "de-DE", name: "Anna"), .init(id: "de-c", tag: "de-DE", name: "Petra", usual: true), .init(id: "de-a", tag: "de-AT", name: "Lisa"),
        .init(id: "gb-a", tag: "en-GB", name: "Daniel"), .init(id: "us-b", tag: "en-US", name: "Aaron"), .init(id: "us-c", tag: "en-US", name: "Samantha", usual: true), .init(id: "au-a", tag: "en-AU", name: "Karen")]
    private func pick(_ l: String?, _ chosen: [String: String] = [:], from: [LocalVoice]? = nil) -> String? { PhoneVoices.pick(from ?? all, l, own: own, chosen: chosen)?.id }

    @Test func aTextIsReadInItsOwnLanguage() {
        #expect(pick("de") == "de-c" && pick("en") == "us-c" && pick("fr") == "fr-a" && pick("ml") == nil, "never in the voice of another language")
        #expect(pick(nil) == "us-c" && pick(nil, from: []) == nil && pick(nil, from: [all[0]]) == "fr-a", "the phone's own when nobody knows")
        #expect(PhoneVoices.missing("ml").errorDescription == "This iPhone has no Malayalam voice.")
    }
    @Test func theChosenVoiceOfALanguageCountsWhileItIsThere() {
        #expect(pick("de", ["de": "de-a", "en": "gb-a"]) == "de-a" && pick("en", ["en": "gb-a"]) == "gb-a" && pick("de", ["de": "gone"]) == "de-c")
    }
    @Test func aBetterVoiceReadsInPlaceOfTheOneThatIOSTakes() {
        let l = [LocalVoice(id: "a", tag: "de-DE", name: "", quality: 1), .init(id: "b", tag: "de-DE", name: "", quality: 2), .init(id: "c", tag: "de-DE", name: "", quality: 3), .init(id: "d", tag: "de-AT", name: "", quality: 3), .init(id: "e", tag: "en-US", name: "", quality: 1), .init(id: "f", tag: "en-US", name: "", quality: 1)]
        func usual(_ engines: String...) -> [String] { PhoneVoices.usual(l, engines: Set(engines)).filter(\.usual).map(\.id) }
        #expect(usual("a", "f") == ["c", "f"] && usual("c", "e") == ["c", "e"] && usual() == [], "the best of its language and region, and one that is as good stays")
        #expect(pick("de", ["de": "a"], from: PhoneVoices.usual(l, engines: ["a"])) == "a", "a chosen one still counts")
    }
    @Test func thePhonesLanguagesAndRegionsComeFirst() {
        #expect(PhoneVoices.languages(all, own: own) == ["en", "de", "fr"] && PhoneVoices.of(all, "en", own: own).map(\.id) == ["us-c", "us-b", "gb-a", "au-a"])
        let de = PhoneVoices.of(all, "de", own: own)
        #expect(de.map { PhoneVoices.about($0, among: de) } == ["Germany", "Germany", "Austria"] && PhoneVoices.about(all[0], among: [all[0]]) == nil)
    }

    // MARK: The language

    @Test func theLanguageComesFromAllThatWasSaid() {
        var asked: [String] = []
        let l = LanguageSoFar { asked.append($0); return $0.hasSuffix("sunny. ") ? "en" : nil }
        #expect(l.of("Ok.") == nil && l.of("It is sunny.") == "en" && l.of("12.") == "en" && asked.last == "Ok. It is sunny. 12. ")
    }
    @Test func iOSTellsTheLanguageAndTheQuestionHelps() {
        #expect(PhoneVoices.language(of: "Der Zug fährt um halb acht vom Gleis drei ab.", question: "", own: own) == "de")
        #expect(PhoneVoices.language(of: "Le train part du quai numéro trois ce soir.", question: "", own: own) == "fr")
        #expect(PhoneVoices.language(of: "7:40.", question: "Wann fährt der nächste Zug nach Hamburg?", own: own) == "de" && PhoneVoices.language(of: "7:40.", question: "", own: own) == nil)
    }

    // MARK: In the app

    /// A voice of the iPhone that says back what it was given.
    private func voiced(_ s: StandIn) async throws -> (AppModel, ChatModel, Heard) {
        let (a, c) = try saved(s), h = Heard(), voice = LocalVoice(id: "p", tag: "en-US", name: "Pat", usual: true)
        a.phone.installed = { [voice] }; a.phone.make = { t, _, _ in h.all.append(t); return (Data(count: 200), 24_000) }
        await a.phone.look()
        return (a, c, h)
    }
    @Test func aServerWithoutAVoiceIsReadByThePhone() async throws {
        let s = try StandIn(), (a, _, h) = try await voiced(s)
        try a.connect(url: s.url, key: "", list: .parse(Data(#"{"data":[{"id":"auto","architecture":{"output_modalities":["text"]}}]}"#.utf8), url: s.url), chatModel: nil)
        #expect(!a.caps.speak && a.caps.aloud && !a.caps.live && a.speakers == [.phone])
        #expect(try await a.voiceMaker({ _ in "en" }) {}.make("Hello.").count == 1 && h.all == ["Hello."] && !s.paths.contains("/v1/audio/speech"))
    }
    @Test func theChoiceCountsAndAFailureIsToldOnce() async throws {
        let s = try StandIn(), (a, _, h) = try await voiced(s)
        #expect(a.speakers == [.server, .phone])
        s.on("/v1/audio/speech") { _ in .json(503, "{}") }
        var stepped = 0
        let m = a.voiceMaker({ _ in "en" }) { stepped += 1 }
        _ = try await m.make("One."); _ = try await m.make("Two.")
        #expect(stepped == 1 && h.all == ["One.", "Two."] && s.paths.count { $0 == "/v1/audio/speech" } == 1)
        a.settings.phoneSpeaks = true
        #expect(a.speakers == [.phone, .server])
    }

    /// An engine that stalls is left behind in time, and the server reads. It does not hear that it was stopped, like a call into iOS that hangs.
    @Test(.timeLimit(.minutes(1))) func aStalledEngineFailsInTimeAndTheServerReads() async throws {
        let s = try StandIn(), (a, _, h) = try await voiced(s), stuck = Stuck()
        defer { stuck.free() }
        a.phone.patience = EnginePatience(list: 0.3, least: 0.3, perCharacter: 0)
        a.phone.make = { _, _, _ in await stuck.here(); return (Data(count: 200), 24_000) }
        let start = ContinuousClock.now
        await #expect(throws: ToolFault.self) {
            do { _ = try await a.phone.speak("Hello.", language: "en", chosen: [:]) } catch { #expect(error.told("") == PhoneVoices.stalled.errorDescription); throw error }
        }
        #expect(ContinuousClock.now - start < .seconds(10), "within the bound, not when the engine answers")
        a.settings.phoneSpeaks = true
        #expect(a.speakers == [.phone, .server])
        #expect(try await a.voiceMaker({ _ in "en" }) {}.make("Hello.").count == 1 && s.paths.contains("/v1/audio/speech") && h.all.isEmpty, "the server's voice reads")
    }
    @Test(.timeLimit(.minutes(1))) func anEngineThatGivesPiecesIsWaitedForAsLongAsItTakes() async throws {
        let p = PhoneVoice(), v = LocalVoice(id: "p", tag: "en-US", name: "Pat", usual: true)
        p.installed = { [v] }
        p.patience = EnginePatience(list: 5, least: 0.3, perCharacter: 0)
        p.make = { _, _, moved in
            for _ in 0..<8 { try await Task.sleep(for: .milliseconds(100)); moved() }
            return (Data(count: 200), 24_000)
        }
        #expect(try await p.speak("Hello.", language: "en", chosen: [:]).pcm.count == 200, "longer than the bound in all, never silent for as long")
    }
    @Test(.timeLimit(.minutes(1))) func aListThatStallsIsNoVoiceAndNothingIsHidden() async throws {
        let p = PhoneVoice(), stuck = Stuck()
        defer { stuck.free() }
        p.installed = { await stuck.here(); return [] }
        p.patience = EnginePatience(list: 0.3, least: 0.3, perCharacter: 0)
        await #expect(throws: ToolFault.self) { _ = try await p.speak("Hello.", language: "en", chosen: [:]) }
        #expect(p.voices == nil && p.ready)
    }
    @Test func aLongerTextMayTakeLongerBeforeItsFirstPiece() {
        #expect(EnginePatience().quiet("Hi.") == 20 && EnginePatience().quiet(String(repeating: "a", count: 1_000)) == 50)
    }
}

/// Holds whoever comes until it is freed, and does not hear a stop.
private nonisolated final class Stuck: @unchecked Sendable {
    private let lock = NSLock()
    private var held: [CheckedContinuation<Void, Never>] = [], freed = false
    func here() async {
        await withCheckedContinuation { c in
            let go = lock.withLock { () -> Bool in
                if !freed { held.append(c) }
                return freed
            }
            if go { c.resume() }
        }
    }
    func free() { for c in lock.withLock({ freed = true; defer { held = [] }; return held }) { c.resume() } }
}
