import Foundation
import Testing
@testable import Caboose

@MainActor @Suite(.serialized) struct SpeechStreamTests {
    private final class FakeSink: SpeechSink {
        var started = false
        var stopped = false
        var scheduled: [Data] = []
        var callbacks: [@Sendable () -> Void] = []
        var inFlightBytes = 0
        var maxInFlightBytes = 0
        var onFirstSchedule: (() -> Void)?
        var autoComplete = true
        var head: Int64?

        func start(rate: Double, speed: Double) throws {
            started = true
        }

        func schedule(_ pcm: Data, onPlayed: @escaping @Sendable () -> Void) throws {
            scheduled.append(pcm)
            inFlightBytes += pcm.count
            maxInFlightBytes = max(maxInFlightBytes, inFlightBytes)
            let notify = onFirstSchedule
            onFirstSchedule = nil
            notify?()
            if autoComplete {
                inFlightBytes -= pcm.count
                onPlayed()
            } else {
                let size = pcm.count
                callbacks.append { [weak self] in
                    Task { @MainActor in self?.inFlightBytes -= size }
                    onPlayed()
                }
            }
        }

        func finishOne() {
            guard !callbacks.isEmpty else { return }
            callbacks.removeFirst()()
        }

        func pause() {}
        func resume() {}
        func stop() { stopped = true }
    }

    /// Notes the order of the session and the sink, and holds the start of the session until the test lets it go.
    private final class Call {
        final class Sink: SpeechSink {
            let call: Call
            init(_ call: Call) { self.call = call }
            var head: Int64? { nil }
            func start(rate: Double, speed: Double) throws { call.log.append("start") }
            func schedule(_ pcm: Data, onPlayed: @escaping @Sendable () -> Void) throws { call.parts.append(onPlayed) }
            func pause() { call.log.append("pause") }
            func resume() { call.log.append("resume") }
            func stop() {}
        }
        var log: [String] = [], parts: [@Sendable () -> Void] = [], opens: [CheckedContinuation<Void, any Error>] = []
        func session() async throws { log.append("session"); try await withCheckedThrowingContinuation { opens.append($0) } }
    }
    /// A speaker that reads one part aloud, held as by a call.
    private func held(_ c: Call) async throws -> (Speaker, Task<Void, any Error>) {
        let speaker = Speaker(makeSink: { Call.Sink(c) }, session: { try await c.session() }), sound = Sound(pcm: pcm(100), rate: 24_000)
        let reading = Task { try await speaker.play(sound, speed: 1) }
        try #require(await waitFor { c.parts.count == 1 })
        speaker.hold(true); #expect(c.log == ["start", "pause"])
        return (speaker, reading)
    }

    @Test func afterACallReadingGoesOnOnlyWhenTheSessionStarted() async throws {
        let c = Call(), (speaker, reading) = try await held(c)
        speaker.hold(false); try #require(await waitFor { c.opens.count == 1 })
        #expect(c.log == ["start", "pause", "session"], "nothing plays before the session")
        c.opens[0].resume()
        try #require(await waitFor { c.log.last == "resume" }); #expect(!speaker.held)
        c.parts[0](); try await reading.value
    }

    @Test func aSecondCallBeforeTheSessionStartedKeepsItHeld() async throws {
        let c = Call(), (speaker, reading) = try await held(c)
        speaker.hold(false); try #require(await waitFor { c.opens.count == 1 })
        speaker.hold(true); c.opens[0].resume()
        speaker.hold(false); try #require(await waitFor { c.opens.count == 2 })
        #expect(!c.log.contains("resume"), "the first one is not wanted any more")
        c.opens[1].resume(); try #require(await waitFor { c.log.last == "resume" })
        c.parts[0](); try await reading.value
    }

    @Test func itStaysHeldWhereTheSessionDoesNotAnswer() async throws {
        let c = Call(), (speaker, reading) = try await held(c)
        var settled = false
        speaker.hold(false) { settled = true }; try #require(await waitFor { c.opens.count == 1 })
        c.opens[0].resume(throwing: AudioSession.stalled)
        try #require(await waitFor { settled }); #expect(speaker.held && !c.log.contains("resume"), "the rest is not read as if it had played")
        reading.cancel(); speaker.reset(); _ = try? await reading.value
    }

    /// What a spoken yes may count for: never while the app's own sound is not over, also in a gap where nothing comes out of it.
    @Test func aYesCountsOnlyOnceTheAppsOwnSoundIsOver() async throws {
        final class Card: AskingCard {
            let id = "a"
            var did = 0
            func asked() -> AskedCard? { AskedCard(id: "a", version: 0, say: "Dentist. Shall I add it?", short: "Shall I add it?", name: "the dentist") }
            func change(_ words: String) async -> AskedCard? { nil }
            func allow(_ version: Int) -> Bool { did += 1; return true }
            func deny() {}
        }
        let sink = FakeSink(), speaker = Speaker(makeSink: { sink }), asks = LiveAsk(), card = Card(), begin = ContinuousClock.now
        var time = begin, judged = 0, spoken = 0
        asks.clock = { time }; asks.plays = { speaker.playing }
        asks.say = { _ in spoken += 1; return true }; asks.judge = { _, _, _ in judged += 1; return .yes }
        asks.ask(card); try #require(await waitFor { spoken == 1 && !asks.sounding })
        func yes(_ at: Double) async throws {
            let n = judged
            time = begin + .seconds(at); asks.began(); asks.heard("Yes.", since: time)
            try #require(await waitFor { judged == n + 1 && (card.did > 0 || spoken == judged + 1 && !asks.sounding) })
        }
        let source = Parts(), stream = SpeechStream(rate: 24_000, next: { await source.next() }, cancel: {})
        let play = Task { defer { asks.sounded() }; try await speaker.play(stream, speed: 1) }
        await source.give(pcm(2_400)); try #require(await waitFor { sink.scheduled.count == 1 })
        try await yes(1); #expect(card.did == 0, "while it sounds")
        // A silent part, and then nothing more for a while: the sound is not over.
        await source.give(Data(count: 2_400)); try #require(await waitFor { sink.scheduled.count == 2 })
        try await yes(2); #expect(card.did == 0, "in a gap of it")
        time = begin + .seconds(5); await source.give(nil); try await play.value
        try await yes(4.9); #expect(card.did == 0, "begun before its end")
        try await yes(5.3); #expect(card.did == 1, "after it")
    }
    /// The cards of Live ask the same: a gap in the sound has no loudness, and is not its end.
    @Test func theCardsOfLiveKnowASoundThatIsNotOver() async throws {
        let (_, c) = try saved(try StandIn(.words("Yes."))), sinks = Sinks()
        let speaker = Speaker(makeSink: { sinks.next() }), live = LiveModel(c, speaker: speaker), plays = { live.cards.asks.plays() }
        await live.turn("Is it open?"); #expect(!plays())
        let before = sinks.all.count, source = Parts(), stream = SpeechStream(rate: 24_000, next: { await source.next() }, cancel: {})
        let play = Task { try await speaker.play(stream, speed: 1) }
        await source.give(pcm(2_400)); try #require(await waitFor { sinks.all.count == before + 1 && sinks.all[before].scheduled.count == 1 })
        sinks.all[before].head = 1_200
        #expect(speaker.loud == nil && plays(), "nothing is heard now, and the sound is not over")
        await source.give(nil); try await play.value; #expect(!plays())
    }
    private final class Sinks {
        var all: [FakeSink] = []
        func next() -> SpeechSink { all.append(FakeSink()); return all.last! }
    }
    /// A sound that arrives part by part, as the test gives them, and ends with nil.
    private actor Parts {
        private var ready: [Data?] = [], waiting: CheckedContinuation<Data?, Never>?
        func give(_ d: Data?) { if let w = waiting { waiting = nil; w.resume(returning: d) } else { ready.append(d) } }
        func next() async -> Data? { ready.isEmpty ? await withCheckedContinuation { waiting = $0 } : ready.removeFirst() }
    }

    private func pcm(_ size: Int, seed: UInt8 = 1) -> Data {
        Data((0..<size).map { seed &+ UInt8($0 & 0xff) })
    }

    /// Seconds between the two parts of a slow body: longer than `waitFor` waits, so nothing it finds came from the end of the body.
    private nonisolated static let slow = 120.0
    private func waitFor(_ flag: @escaping @MainActor () -> Bool) async -> Bool {
        let deadline = ContinuousClock.now + failureBound
        while !flag() {
            if ContinuousClock.now >= deadline { return false }
            await Task.yield()
        }
        return true
    }

    @Test(.timeLimit(.minutes(1))) func playbackStartsBeforeSlowBodyEnds() async throws {
        let chunk1 = pcm(2_400, seed: 1)
        let chunk2 = pcm(2_400, seed: 7)
        let server = try StandIn()
        server.on("/v1/audio/speech") { _ in
            StandIn.Reply(type: "audio/pcm", headers: ["x-roundhouse-sample-rate": "24000"], pieces: [chunk1, chunk2], gap: Self.slow)
        }
        let sink = FakeSink()
        let speaker = Speaker { sink }
        let client = Server(url: server.url, key: "")
        var finished = false
        let playTask = Task { @MainActor in
            defer { finished = true }
            let stream = try await client.speechStream("Hello there.", model: "tts", voice: "alba")
            try await speaker.play(stream, speed: 1.0)
        }
        defer { playTask.cancel(); speaker.reset() }
        let started = await waitFor({ !sink.scheduled.isEmpty })
        #expect(started, "expected playback to start before slow body finished")
        #expect(sink.scheduled.first == chunk1)
        #expect(!finished)
    }

    @Test(.timeLimit(.minutes(1))) func stopCancelsSlowStreamPromptly() async throws {
        let chunk1 = pcm(2_400, seed: 3)
        let chunk2 = pcm(2_400, seed: 9)
        let server = try StandIn()
        server.on("/v1/audio/speech") { _ in
            StandIn.Reply(type: "audio/pcm", headers: ["x-roundhouse-sample-rate": "24000"], pieces: [chunk1, chunk2], gap: Self.slow)
        }
        let sink = FakeSink()
        let speaker = Speaker { sink }
        let client = Server(url: server.url, key: "")
        var finished = false
        let playTask = Task { @MainActor in
            defer { finished = true }
            let stream = try await client.speechStream("Hello there.", model: "tts", voice: "alba")
            try await speaker.play(stream, speed: 1.0)
        }
        defer { playTask.cancel() }
        let started = await waitFor({ !sink.scheduled.isEmpty })
        #expect(started, "expected playback to start before stopping")
        speaker.reset()
        let stoppedPromptly = await waitFor({ finished })
        #expect(stoppedPromptly, "expected Stop to cancel slow stream promptly")
        #expect(sink.stopped)
    }

    @Test(.timeLimit(.minutes(1))) func taskCancelCancelsSlowStreamPromptly() async throws {
        let chunk1 = pcm(2_400, seed: 5)
        let chunk2 = pcm(2_400, seed: 11)
        let server = try StandIn()
        server.on("/v1/audio/speech") { _ in
            StandIn.Reply(type: "audio/pcm", headers: ["x-roundhouse-sample-rate": "24000"], pieces: [chunk1, chunk2], gap: Self.slow)
        }
        let sink = FakeSink()
        let speaker = Speaker { sink }
        let client = Server(url: server.url, key: "")
        var finished = false
        let playTask = Task { @MainActor in
            defer { finished = true }
            let stream = try await client.speechStream("Hello there.", model: "tts", voice: "alba")
            try await speaker.play(stream, speed: 1.0)
        }
        let started = await waitFor({ !sink.scheduled.isEmpty })
        #expect(started, "expected playback to start before cancelling")
        playTask.cancel()
        let stoppedPromptly = await waitFor({ finished })
        #expect(stoppedPromptly, "expected cancel to end slow stream promptly")
        #expect(sink.stopped)
    }

    @Test func oddSizedChunksStayFrameAligned() async throws {
        let parts = [pcm(3, seed: 1), pcm(5, seed: 4), pcm(1, seed: 9), pcm(7, seed: 10)]
        let expected = parts.reduce(Data(), +)
        let index = Box(0)
        let stream = SpeechStream(rate: 24_000, next: {
            if index.value >= parts.count { return nil }
            defer { index.value += 1 }
            return parts[index.value]
        }, cancel: {})
        let sink = FakeSink()
        try await Speaker { sink }.play(stream, speed: 1.0)
        #expect(sink.scheduled.allSatisfy { $0.count % 2 == 0 })
        #expect(sink.scheduled.reduce(Data(), +) == expected)
    }

    @Test func queuedAudioStaysBounded() async throws {
        let chunk = pcm(16_384, seed: 2)
        let count = 6
        let index = Box(0)
        let stream = SpeechStream(rate: 24_000, next: {
            if index.value >= count { return nil }
            defer { index.value += 1 }
            return chunk
        }, cancel: {})
        let sink = FakeSink()
        sink.autoComplete = false
        let speaker = Speaker { sink }
        let task = Task { @MainActor in try await speaker.play(stream, speed: 1.0) }
        // Wait until bounded backpressure holds (24_000 bytes budget -> at most 2 * 16_384 in flight).
        let filled = await waitFor({ sink.callbacks.count == 2 })
        #expect(filled)
        for _ in 0..<10 { await Task.yield() }
        #expect(sink.scheduled.count == 2)
        while sink.scheduled.count < count || !sink.callbacks.isEmpty {
            sink.finishOne()
            await Task.yield()
        }
        try await task.value
        #expect(sink.scheduled.count == count)
        #expect(sink.maxInFlightBytes <= 32_768)
    }

    @Test func httpErrorFailsWithoutOpeningSink() async throws {
        let server = try StandIn()
        server.on("/v1/audio/speech") { _ in .json(400, #"{"error":{"message":"no voice"}}"#) }
        let sink = FakeSink()
        let client = Server(url: server.url, key: "")
        do {
            let stream = try await client.speechStream("Hi.", model: "tts", voice: "bad")
            try await Speaker { sink }.play(stream, speed: 1.0)
            Issue.record("expected ServerError")
        } catch let e as ServerError {
            #expect(e.code == 400)
            #expect(!sink.started)
        }
    }

    @Test func llamaCppModelWithoutVoicesOmitsVoice() async throws {
        let server = try StandIn()
        server.on("/v1/audio/speech") { _ in .init(type: "audio/pcm;rate=24000;encoding=signed-int;bits=16", pieces: [Data(count: 480)]) }
        for voices in [nil, []] as [[String]?] {
            let list = ModelList(models: [ServerModel(id: "kokoro", kind: Job.speak.kind, voices: voices, llamaCpp: true)], roundhouse: false, url: server.url)
            let stream = try await Server(url: server.url, key: "", list: list).speechStream("Hello.", model: "kokoro", voice: "alloy")
            stream.cancel()
            let body = try #require(server.requests.last { $0.path == "/v1/audio/speech" }?.body)
            #expect(body == #"{"model":"kokoro","input":"Hello.","response_format":"pcm"}"#)
        }
    }

    @Test func speechStreamKeepsVoiceForNonLlamaCppAndStreamsForTtsProbedLlamaCpp() async throws {
        let server = try StandIn()
        server.on("/v1/audio/speech") { _ in .init(type: "audio/pcm;rate=24000;encoding=signed-int;bits=16", pieces: [Data(count: 480)]) }
        let plain = ModelList(models: [ServerModel(id: "tts", kind: Job.speak.kind)], roundhouse: false, url: server.url)
        let first = try await Server(url: server.url, key: "", list: plain).speechStream("Hello.", model: "tts", voice: "alloy")
        first.cancel()
        #expect(server.requests.last { $0.path == "/v1/audio/speech" }?.body == #"{"model":"tts","input":"Hello.","voice":"alloy","response_format":"pcm"}"#)

        let probed = ModelList(models: [ServerModel(id: "kokoro", kind: Job.chat.kind, voices: ["af_heart"], ttsProbed: true, llamaCpp: true)], roundhouse: false, url: server.url)
        let second = try await Server(url: server.url, key: "", list: probed).speechStream("Hello.", model: "kokoro", voice: "af_heart")
        second.cancel()
        #expect(server.requests.last { $0.path == "/v1/audio/speech" }?.body == #"{"model":"kokoro","input":"Hello.","voice":"af_heart","response_format":"pcm","stream":true,"stream_format":"audio"}"#)
    }

    private nonisolated final class Box: @unchecked Sendable {
        var value: Int
        init(_ value: Int) { self.value = value }
    }

    /// A second of sound may lie in the player before it is heard: the bars of Live show what is heard.
    @Test func theLoudnessIsThatOfTheSoundAtTheHead() async throws {
        func tone(_ v: Int16) -> Data { [Int16](repeating: v, count: 8_000).withUnsafeBytes { Data($0) } }
        let sink = FakeSink(); sink.autoComplete = false
        let speaker = Speaker(makeSink: { sink })
        #expect(speaker.loud == nil)
        let reading = Task { try await speaker.play(Sound(pcm: tone(16_384) + tone(328), rate: 8_000), speed: 1) }
        try #require(await waitFor { !sink.scheduled.isEmpty })
        for (head, loud) in [(0, 0.5), (7_900, 0.5), (8_100, 0.01)] as [(Int64, Double)] {
            sink.head = head
            let now = try #require(speaker.loud)
            #expect(abs(now - loud) < 0.001, "at \(head)")
        }
        sink.head = 16_000; #expect(speaker.loud == nil)
        reading.cancel(); _ = await reading.result
        #expect(speaker.loud == nil)
    }
}
