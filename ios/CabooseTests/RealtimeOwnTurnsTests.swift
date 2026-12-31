import CryptoKit
import Foundation
import Observation
import Testing
@testable import Caboose

private nonisolated final class CafeEar: EarEngine { func hear(_ pcm: [Int16]) -> String { "Ist das Café in 東京 offen? 🙂" } }

/// Live with a server that hears no turns, from the microphone to the turns in the chat.
@MainActor @Suite(.serialized) struct RealtimeOwnTurnsTests {
    /// What an iPhone hears and plays: the test says when. `stays`: what is played goes on to sound until it is stopped.
    @Observable final class Room: RealtimeSound {
        @ObservationIgnored let gate = Gate()
        @ObservationIgnored var drained: () -> Void = {}
        let loud = 0.0
        let headset: Bool
        let stays: Bool
        let playedMs = 50
        /// The parts the session has heard.
        private(set) var heard = 0
        /// The sounds it was given to play.
        private(set) var began = 0
        @ObservationIgnored private(set) var playing = false
        var ready = false
        @ObservationIgnored var muted = false
        @ObservationIgnored private var given = 0
        init(headset: Bool = false, stays: Bool = false) { self.headset = headset; self.stays = stays }
        /// The session asks for it once for each part it hears.
        var outDb: Double { heard += 1; return playing ? -20 : -100 }
        func open() async throws {}
        func close() { gate.close() }
        func begin() {}
        func play(_ pcm: Data) { playing = stays; began += 1; if !stays { Task { drained() } } }
        func stop() { playing = false }
        func duck(_ on: Bool) {}

        func hear(_ db: Double, _ parts: Int) {
            let amp = Int16(32_768 * pow(10, db / 20)), part = [Int16](repeating: amp, count: Realtime.part / 2).withUnsafeBytes { Data($0) }
            for _ in 0..<parts { gate.give(part) }
            given += parts
        }
        func speak() { hear(-50, 20); hear(-25, 10); hear(-50, 20) }
        /// Until all of it was heard.
        func done() async throws { try await until { self.heard >= self.given } }
    }
    /// The parts of one `speak` that go: five before the words, the words and half a second after them.
    private let spoken = 28
    /// A server that lists a voice model and nothing that hears.
    private static let models = RealtimeStandIn.models.replacingOccurrences(of: #",{"id":"transcribe","owned_by":"roundhouse-alias","modality":"audio"},{"id":"tts","owned_by":"roundhouse-alias","modality":"speech"}"#, with: "")

    private func chat(_ talks: RealtimeStandIn, replies: [StandIn.Reply] = []) async throws -> (ChatModel, StandIn) {
        let s = try StandIn(models: Self.models)
        s.realtime = talks
        if let first = replies.first { s.on("/v1/chat/completions") { _ in first } }
        let a = AppModel(store: try tempStore(), defaults: UserDefaults(suiteName: UUID().uuidString)!)
        try a.connect(url: s.url, key: "", list: ModelList.parse(Data(Self.models.utf8), url: s.url), chatModel: "auto")
        return (ChatModel(a), s)
    }
    /// Runs one session with `body`, and ends it as End does. The stand-in stays until then.
    private func live(_ c: ChatModel, _ s: StandIn, _ room: Room, _ body: () async throws -> Void) async throws {
        defer { withExtendedLifetime(s) {} }
        let r = try #require(c.app.realtimeResolved()), v = RealtimeVoice(chat: c, model: try #require(r.resolved.model), server: r.server, audio: room)
        v.muted = { room.muted }
        v.show.phase = { if $0 == .listening { room.ready = true } }
        let run = Task { await v.run() }
        try await until { room.ready }
        try await body()
        run.cancel()
        #expect(await run.value == .ended)
    }
    /// This iPhone writes down what it hears.
    private func hears(_ c: ChatModel) throws {
        let dir = URL.temporaryDirectory.appending(path: "ear-\(UUID().uuidString)"), data = Data("words".utf8)
        try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        try data.write(to: dir.appending(path: "words.txt"))
        let defaults = UserDefaults(suiteName: UUID().uuidString)!
        defaults.set(true, forKey: "earProved")
        c.app.ear.attach(dir, model: EarModel(base: "http://x/", files: [EarFile(name: "words.txt", size: Int64(data.count), sha256: EarFiles.hex(SHA256.hash(data: data)))]) { _ in CafeEar() }, defaults: defaults, memory: 8_000_000_000) { .ephemeral }
    }
    private func texts(_ c: ChatModel, _ role: Turn.Role) -> [String] { c.entries.filter { $0.role == role }.map(\.text) }

    @Test(.timeLimit(.minutes(1))) func threeTurnsWithACallAndTheNextTalkKnowsThem() async throws {
        let talks = RealtimeStandIn(.init(heard: "", answer: "Guten Morgen, Müller.", seconds: 0.1), .init(heard: "", call: (Realtime.ask, #"{"question":"Is the Café open?"}"#), answer: "It is open.", seconds: 0.1),
                                    .init(heard: "", answer: "Bye 🙂", seconds: 0.1), .init(heard: "", answer: "Yes.", seconds: 0.1), hearsTurns: false)
        let (c, s) = try await chat(talks, replies: [.words("The Café in the Straße is open.")])
        try hears(c)
        #expect(c.app.hearers == [.phone])
        let room = Room(), answers = ["Guten Morgen, Müller.", "It is open.", "Bye 🙂"]
        try await live(c, s, room) {
            // The chat model's own answer is in the chat for a moment too, so the words are waited for, not a number of them.
            for n in 1...3 { room.speak(); try await until { self.texts(c, .assistant) == Array(answers.prefix(n)) } }
            try await until { !self.texts(c, .user).contains(LiveText.noTranscript) }
        }
        #expect(talks.errors.isEmpty, "the server said no to nothing")
        #expect(texts(c, .assistant) == answers)
        #expect(texts(c, .user) == Array(repeating: "Ist das Café in 東京 offen? 🙂", count: 3), "the words are those this iPhone wrote down")
        #expect(c.entries.filter { $0.role == .user }.compactMap(\.kept).flatMap(\.rounds).flatMap(\.calls).map(\.result) == ["The Café in the Straße is open."])
        #expect(talks.sound == 3 * spoken, "only what was said was sent")
        #expect(!s.paths.contains("/v1/audio/transcriptions"))

        let next = Room()
        try await live(c, s, next) { next.speak(); try await until { self.texts(c, .assistant).count == 4 } }
        let told = try #require(talks.sessions.last.flatMap(JSON.parse)?["session"]?["instructions"]?.text)
        #expect(told.contains("Ist das Café in 東京 offen? 🙂\nYou: Guten Morgen, Müller.\nUser: "))
        #expect(talks.errors.isEmpty)
    }

    /// Red while the look-up went on, its result was refused by a server that had heard the words, and the model asked what was meant.
    @Test(.timeLimit(.minutes(1)), arguments: [true, false]) func aLookUpEndsForWhatThePersonWantsInstead(hearsTurns: Bool) async throws {
        let talks = RealtimeStandIn(.init(heard: "Is the Café open?", call: (Realtime.ask, #"{"question":"Is the Café open?"}"#), answer: "Okay.", seconds: 0.1), waits: hearsTurns, hearsTurns: hearsTurns)
        let (c, s) = try await chat(talks)
        try hears(c)
        // The look-up never ends by itself. No decision model is there, so the chat model says what the words mean.
        s.on("/v1/chat/completions") { r in r.body.contains("Does it still owe") ? .words("no") : r.body.contains("a wish to stop or drop") || r.body.contains("what the person wants instead") ? .words("yes") : .forever("Looking") }
        let room = Room()
        try await live(c, s, room) {
            // The server that hears the turns begins one after 400 ms of sound.
            if hearsTurns { room.hear(-50, 10) } else { room.speak() }
            try await until { c.busy }
            try await room.done()
            room.speak()
            if hearsTurns { try await until { talks.events.suffix(2) == ["conversation.item.create", "input_audio_buffer.append"] } }
            else { try await until { self.texts(c, .assistant).last == "Okay." } }
        }
        #expect(talks.errors.isEmpty, "the server said no to nothing")
        #expect(talks.created.contains { $0.contains("called this off") })
        #expect(!c.busy)
    }

    /// Red while an answer that only promised to look was the end of the turn. No decision model is there, so the chat model says that it owes.
    @Test(.timeLimit(.minutes(1))) func aPromiseWithoutACallIsLookedUpByTheChatModel() async throws {
        let talks = RealtimeStandIn(.init(heard: "", answer: "Let me check, Müller.", seconds: 0.1), .init(heard: "", call: (Realtime.ask, #"{"question":"Is the Café open?"}"#), answer: "It is open.", seconds: 0.1), hearsTurns: false)
        let (c, s) = try await chat(talks)
        s.on("/v1/chat/completions") { r in .words(r.body.contains("Does it still owe") ? "yes" : r.body.contains("What kind of sentence") ? "no" : "The Café in the Straße is open.") }
        let room = Room()
        try await live(c, s, room) { room.speak(); try await until { self.texts(c, .assistant) == ["Let me check, Müller. It is open."] } }
        #expect(talks.errors.isEmpty)
        #expect(c.entries.filter { $0.role == .user }.compactMap(\.kept).flatMap(\.rounds).flatMap(\.calls).map(\.result) == ["The Café in the Straße is open."])
    }
    @Test func whoSaysThatAnAnswerOwesALookUp() async {
        var states: [String] = []
        func owes(_ said: Scored, _ words: DecideWord?..., person: String = "", claims: Bool = false) async -> Bool {
            var left = words
            return await RealtimeOwes.ask(person, "Let me check, Müller.", claims: claims) { _, state, _ in states.append(state.encoded); return said } word: { _, _, _ in left.removeFirst() }
        }
        func chance(_ p: Double, _ waits: Double?) -> Scored { .of(JSON.parse(#"{"owes":{"noul":\#(p)}\#(waits.map { #","waits":{"noul":\#($0)}"# } ?? "")}"#) ?? .null) }
        #expect(await owes(chance(0.7, 0.1))); #expect(await !owes(chance(0.3, 0.1))); #expect(await !owes(.silent))
        // A question that waits for the person owes nothing.
        #expect(await !owes(chance(0.9, 0.8))); #expect(await !owes(chance(0.9, nil)))
        #expect(await owes(.missing, .yes, .no)); #expect(await !owes(.missing, .unsure, .no, .no)); #expect(await !owes(.unread, nil, nil, nil))
        #expect(await !owes(.missing, .yes, .yes, .no)); #expect(await !owes(.missing, .yes, .unsure, nil)); #expect(await !owes(.missing, .yes, nil, .unsure))
        // "Your haircut is scheduled" with no call: nothing of it is true, whether it also promises something or not.
        func claimed(_ owes: Double, _ waits: Double, _ claims: Double, _ reasoning: Double = 0) -> Scored {
            .of(JSON.parse(#"{"owes":{"noul":\#(owes)},"waits":{"noul":\#(waits)},"claims":{"noul":\#(claims)},"reasoning":{"noul":\#(reasoning)}}"#) ?? .null)
        }
        #expect(await owes(claimed(0.1, 0.3, 0.9))); #expect(await owes(claimed(0.1, 0.9, 0.6))); #expect(await !owes(claimed(0.1, 0.3, 0.3)))
        #expect(await owes(.missing, .no, .yes)); #expect(await !owes(.missing, .no, .no, .no))
        // Direct substantive reasoning/knowledge answers owe ask above reasoningAt unless waiting on the person.
        #expect(await owes(claimed(0.1, 0.1, 0.1, 0.8), person: "What is 17 times 24?"))
        #expect(await owes(claimed(0.1, 0.1, 0.1, 0.6), person: "Why is the sky blue?"))
        #expect(await !owes(claimed(0.1, 0.1, 0.1, 0.59), person: "Hi, how are you?"))
        #expect(await !owes(claimed(0.1, 0.8, 0.1, 0.9), person: "Which one?"))
        #expect(await !owes(claimed(0.1, 0.1, 0.1, 0.2), person: "Stop"))
        #expect(await !owes(claimed(0.1, 0.1, 0.1, 0.1), person: "Um"))
        // Word fallback checks reasoning only after owes/claims miss and waits is not yes.
        #expect(await owes(.missing, .no, .no, .yes, .no, person: "What is 17 times 24?"))
        #expect(await !owes(.missing, .no, .no, .yes, .yes, person: "Which one?"))
        #expect(await !owes(.missing, .no, .no, .no, person: "Hi, how are you?"))
        // A model that calls by itself is asked only for claims.
        #expect(await owes(claimed(0.9, 0.1, 0.9), claims: true)); #expect(await !owes(.missing, .no, claims: true)); #expect(await owes(.missing, .yes, claims: true)); #expect(await !owes(.silent, claims: true))
        #expect(await !owes(claimed(0.1, 0.1, 0.1, 0.95), claims: true))
        #expect(states.last == #"{"assistant":"Let me check, Müller."}"#)
        _ = await owes(.silent, person: "Ist das Café offen?")
        #expect(states.last == #"{"person":"Ist das Café offen?","assistant":"Let me check, Müller."}"#)
    }

    @Test func askToolAndInstructionsRouteReasoningToAsk() async {
        var seenNames: [[String]] = []
        _ = await RealtimeOwes.ask("What is 17 times 24?", "It is 408.", claims: false) { qs, _, _ in
            seenNames.append(qs.map(\.name)); return .silent
        } word: { _, _, _ in nil }
        _ = await RealtimeOwes.ask("What is 17 times 24?", "It is 408.", claims: true) { qs, _, _ in
            seenNames.append(qs.map(\.name)); return .silent
        } word: { _, _, _ in nil }
        #expect(seenNames == [["owes", "waits", "claims", "reasoning"], ["claims"]])
        let desc = Realtime.askTool["description"]?.text ?? ""
        for term in ["reasoning", "calculation", "planning", "general knowledge", "current facts", "even if you think you know", "greetings", "thanks", "short social replies", "simple clarifications", "once"] {
            #expect(desc.contains(term), "askTool missing \(term)")
            #expect(LiveText.instructions.contains(term), "LiveText.instructions missing \(term)")
        }
    }

    @Test(.timeLimit(.minutes(1))) func speakingOverAnAnswerStopsItAndTheTalkGoesOn() async throws {
        let talks = RealtimeStandIn(.init(heard: "", answer: "One two three four.", seconds: 0.1, open: true), .init(heard: "", answer: "Five six nine ten.", seconds: 0.1, open: true), .init(heard: "", answer: "Yes.", seconds: 0.1, open: true), hearsTurns: false)
        let (c, s) = try await chat(talks), room = Room(headset: true, stays: true)
        try await live(c, s, room) {
            room.speak(); try await until { room.began == 1 }
            for n in 1...2 {
                room.speak()
                try await until { self.texts(c, .assistant).count == n && room.began == n + 1 }
            }
            // Half of the 100 ms that came was heard.
            #expect(texts(c, .assistant) == ["One two", "Five six"])
        }
        #expect(texts(c, .user).allSatisfy { $0 == LiveText.noTranscript }, "nothing here writes down what was said")
        #expect(talks.cancelled == ["r1", "r2"])
        #expect(talks.errors == ["unknown event type: conversation.item.truncate"], "asked once to shorten, then no more")
    }

    @Test(.timeLimit(.minutes(1))) func quietNoiseAndTheAnswersOwnSoundAskForNothing() async throws {
        let talks = RealtimeStandIn(.init(heard: "", answer: "One two three four.", seconds: 0.1, open: true), hearsTurns: false)
        let (c, s) = try await chat(talks), room = Room(stays: true)
        try await live(c, s, room) {
            room.hear(-50, 100); room.hear(-20, 4); room.hear(-50, 40); try await room.done()
            #expect(talks.sound == 0)
            room.speak(); try await until { room.began == 1 }
            // The answer comes back, evenly and in bursts.
            room.hear(-26, 60)
            for _ in 0..<4 { room.hear(-9, 4); room.hear(-26, 11) }
            try await room.done()
            #expect(texts(c, .assistant).isEmpty)
        }
        #expect(talks.sound == spoken && talks.cancelled.isEmpty && talks.errors.isEmpty)
        #expect(talks.events.filter { $0 == "response.create" }.count == 1 && talks.events.filter { $0 == "input_audio_buffer.commit" }.count == 1)
    }

    @Test(.timeLimit(.minutes(1))) func whatWasSaidUpToAMuteGetsNoAnswer() async throws {
        let talks = RealtimeStandIn(.init(heard: "", answer: "Yes.", seconds: 0.1), hearsTurns: false)
        let (c, s) = try await chat(talks), room = Room()
        try await live(c, s, room) {
            room.hear(-50, 20); room.hear(-25, 10); try await room.done()
            room.muted = true; room.hear(-25, 40); try await room.done(); room.muted = false
            room.speak(); try await until { self.texts(c, .assistant) == ["Yes."] }
        }
        #expect(talks.events == ["session.update", "session.update", "input_audio_buffer.append", "input_audio_buffer.clear", "input_audio_buffer.append", "input_audio_buffer.commit", "conversation.item.create", "response.create"])
    }

    /// Red while each turn went without an answer or a word for good.
    @Test(.timeLimit(.minutes(1))) func aServerThatIsBusyAtEveryAnswerStopsTheSessionAndIsNotRefused() async throws {
        let talks = RealtimeStandIn(hearsTurns: false, crowded: true), (c, s) = try await chat(talks), room = Room()
        let r = try #require(c.app.realtimeResolved()), m = try #require(r.resolved.model)
        let v = RealtimeVoice(chat: c, model: m, server: r.server, audio: room)
        var lines: [String?] = []
        v.show.phase = { if $0 == .listening { room.ready = true } }
        v.show.lost = { lines.append($0) }
        let run = Task { await v.run() }
        try await until { room.ready }
        room.speak(); try await until { self.texts(c, .user).count == 1 }
        room.speak()
        #expect(await run.value == .fallback(RealtimeVoice.switched))
        #expect(texts(c, .user).count == 2 && lines == [ServerError.busy])
        #expect(!Refusals.shared.refused(s.url, m.id, key: "") && c.app.liveRefused == nil)
    }

    /// Red while the refusal was seen only as a note in the list, and while the next Live said nothing.
    @Test(.timeLimit(.minutes(1))) func aServerThatTakesNoEndOfWordsIsRefusedAndSaidSo() async throws {
        let talks = RealtimeStandIn(hearsTurns: false, commits: false), (c, s) = try await chat(talks), room = Room()
        let r = try #require(c.app.realtimeResolved()), m = try #require(r.resolved.model)
        #expect(c.app.liveRefused == nil)
        let v = RealtimeVoice(chat: c, model: m, server: r.server, audio: room)
        v.show.phase = { if $0 == .listening { room.ready = true } }
        let run = Task { await v.run() }
        try await until { room.ready }
        room.speak()
        #expect(await run.value == .fallback(RealtimeVoice.didNotStart))
        #expect(Refusals.shared.refused(s.url, m.id, key: ""))
        #expect(c.app.liveRefused == "Talk 2B did not start, so Live goes one at a time." && c.app.gone(.live) == nil)
        // The next Live says it too.
        var lines: [String] = []
        let d = LiveDrive(chosen: { .anytime }, keep: { _ in })
        _ = await d.run(route: { c.app.realtimeResolved()?.resolved.model }, refused: { c.app.liveRefused }, turnsCan: { true }, anytime: { _ in .ended }, turns: {}, told: { lines.append($0) })
        #expect(lines == ["Talk 2B did not start, so Live goes one at a time."])
    }
}
