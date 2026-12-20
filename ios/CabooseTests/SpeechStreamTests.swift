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

    private func pcm(_ size: Int, seed: UInt8 = 1) -> Data {
        Data((0..<size).map { seed &+ UInt8($0 & 0xff) })
    }

    private func waitFor(_ flag: @escaping @MainActor () -> Bool, seconds: Double = 3) async -> Bool {
        let deadline = ContinuousClock.now + .seconds(seconds)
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
            StandIn.Reply(type: "audio/pcm", headers: ["x-roundhouse-sample-rate": "24000"], pieces: [chunk1, chunk2], gap: 10)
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
        let started = await waitFor({ !sink.scheduled.isEmpty }, seconds: 3)
        #expect(started, "expected playback to start before slow body finished")
        #expect(sink.scheduled.first == chunk1)
        #expect(!finished)
    }

    @Test(.timeLimit(.minutes(1))) func stopCancelsSlowStreamPromptly() async throws {
        let chunk1 = pcm(2_400, seed: 3)
        let chunk2 = pcm(2_400, seed: 9)
        let server = try StandIn()
        server.on("/v1/audio/speech") { _ in
            StandIn.Reply(type: "audio/pcm", headers: ["x-roundhouse-sample-rate": "24000"], pieces: [chunk1, chunk2], gap: 10)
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
        let started = await waitFor({ !sink.scheduled.isEmpty }, seconds: 3)
        #expect(started, "expected playback to start before stopping")
        speaker.reset()
        let stoppedPromptly = await waitFor({ finished }, seconds: 3)
        #expect(stoppedPromptly, "expected Stop to cancel slow stream promptly")
        #expect(sink.stopped)
    }

    @Test(.timeLimit(.minutes(1))) func taskCancelCancelsSlowStreamPromptly() async throws {
        let chunk1 = pcm(2_400, seed: 5)
        let chunk2 = pcm(2_400, seed: 11)
        let server = try StandIn()
        server.on("/v1/audio/speech") { _ in
            StandIn.Reply(type: "audio/pcm", headers: ["x-roundhouse-sample-rate": "24000"], pieces: [chunk1, chunk2], gap: 10)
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
        let started = await waitFor({ !sink.scheduled.isEmpty }, seconds: 3)
        #expect(started, "expected playback to start before cancelling")
        playTask.cancel()
        let stoppedPromptly = await waitFor({ finished }, seconds: 3)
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
        let filled = await waitFor({ sink.callbacks.count == 2 }, seconds: 3)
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

    private nonisolated final class Box: @unchecked Sendable {
        var value: Int
        init(_ value: Int) { self.value = value }
    }
}
