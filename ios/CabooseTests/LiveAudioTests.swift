import AVFoundation
import Foundation
import MediaPlayer
import Testing
@testable import Caboose

private nonisolated final class EngineStub: AVAudioEngine {
    nonisolated(unsafe) var canStart = true, on = false
    override var isRunning: Bool { on }
    override func start() throws {
        guard canStart else { throw NSError(domain: "test", code: 1) }
        on = true
    }
    override func stop() { on = false }
}

private nonisolated final class PlayerStub: AVAudioPlayerNode {
    nonisolated(unsafe) var plays = 0
    override var isPlaying: Bool { false }
    override func play() { plays += 1 }
    override func pause() {}
    override func stop() {}
}

private nonisolated final class Tally: @unchecked Sendable {
    private let lock = NSLock()
    private var n = 0
    func add() { lock.withLock { n += 1 } }
    var value: Int { lock.withLock { n } }
}

/// The callbacks of the sound of Live that a framework calls on its own thread.
@MainActor @Suite(.serialized) struct LiveAudioTests {
    private func manualAudio() throws -> (engine: AVAudioEngine, audio: RealtimeAudio) {
        let format = try #require(AVAudioFormat(commonFormat: .pcmFormatFloat32, sampleRate: Double(Realtime.rate), channels: 1, interleaved: false))
        let engine = AVAudioEngine(), player = AVAudioPlayerNode()
        try engine.enableManualRenderingMode(.offline, format: format, maximumFrameCount: 512)
        engine.attach(player)
        engine.connect(player, to: engine.mainMixerNode, format: format)
        try engine.start()
        engine.stop()
        return (engine, RealtimeAudio(engine: engine, player: player, format: format))
    }

    private func permutations(_ all: [Int]) -> [[Int]] {
        if all.isEmpty { return [[]] }
        return all.indices.flatMap { i -> [[Int]] in
            var rest = all; let one = rest.remove(at: i)
            return permutations(rest).map { [one] + $0 }
        }
    }

    @Test func theRealtimeTapBlockRunsOnTheAudioThread() async throws {
        let format = try #require(AVAudioFormat(commonFormat: .pcmFormatFloat32, sampleRate: Double(Realtime.rate), channels: 1, interleaved: false))
        let gate = Gate()
        let level = await withCheckedContinuation { (c: CheckedContinuation<Double?, Never>) in
            guard let block = realtimeMicTap(format, gate: gate, report: { c.resume(returning: $0) }) else { c.resume(returning: nil); return }
            DispatchQueue.global(qos: .userInitiated).async {
                guard let buffer = AVAudioPCMBuffer(pcmFormat: format, frameCapacity: 960) else { c.resume(returning: nil); return }
                buffer.frameLength = 960
                let out = buffer.floatChannelData![0]
                for i in 0..<960 { out[i] = i.isMultiple(of: 2) ? 0.5 : -0.5 }
                block(buffer, AVAudioTime())
            }
        }
        #expect((level ?? 0) > 0)
    }

    @Test func thePlaybackCompletionRunsOffTheMainThreadAndBackOnIt() async {
        let result = await withCheckedContinuation { (c: CheckedContinuation<Bool, Never>) in
            let completion = afterBufferPlayed {
                c.resume(returning: Thread.isMainThread)
            }
            DispatchQueue.global(qos: .userInitiated).async { completion(.dataPlayedBack) }
        }
        #expect(result)
    }

    @Test func theSpeechAuthorizationReplyRunsOffTheMainThread() async {
        let result = await withCheckedContinuation { (c: CheckedContinuation<Bool, Never>) in
            let reply = SystemEar.speechAuthorization { c.resume(returning: $0) }
            DispatchQueue.global(qos: .userInitiated).async { reply(.authorized) }
        }
        #expect(result)
    }

    @Test func theRemoteCommandHandlerRunsOffTheMainThreadAndBackOnIt() async {
        let result = await withCheckedContinuation { (c: CheckedContinuation<(main: Bool, n: Int), Never>) in
            let handle = Remote.commandHandler(
                status: { (n: Int) in n == 9 ? .success : .commandFailed },
                work: { (n: Int) in c.resume(returning: (Thread.isMainThread, n)) }
            )
            DispatchQueue.global(qos: .userInitiated).async { _ = handle(9) }
        }
        #expect(result.main && result.n == 9)
    }

    /// The player's clock runs on while nothing plays. An answer that came after some seconds of listening was silence for the wave of Live
    /// and for the guard against its echo, and was heard to its end at once.
    @Test func anAnswerAfterAPauseIsHeardAsItIs() throws {
        let (engine, audio) = try manualAudio()
        try engine.start()
        audio.stop()
        let out = try #require(AVAudioPCMBuffer(pcmFormat: engine.manualRenderingFormat, frameCapacity: 512))
        func hear(ms: Int) throws { for _ in 0..<(ms * Realtime.rate / 1000 / 512) { _ = try engine.renderOffline(512, to: out) } }
        let second = Data((0..<Realtime.rate).flatMap { [UInt8(0), $0.isMultiple(of: 2) ? 0x40 : 0xC0] })
        for pause in [0, 3000] {
            try hear(ms: pause)
            audio.begin()
            audio.play(second)
            try hear(ms: 300)
            #expect(abs(audio.loud - 0.5) < 0.01, "after \(pause) ms: \(audio.loud)")
            #expect(abs(audio.outDb + 6) < 0.1, "after \(pause) ms: \(audio.outDb)")
            #expect(abs(audio.playedMs - 300) < 50, "after \(pause) ms: \(audio.playedMs)")
            try hear(ms: 1000)
            #expect(audio.outDb == -100 && audio.playedMs == 1000, "after \(pause) ms: \(audio.outDb), \(audio.playedMs)")
        }
        // The rest of an answer that comes late is counted without the wait.
        audio.play(second)
        try hear(ms: 300)
        #expect(abs(audio.playedMs - 1300) < 50, "\(audio.playedMs)")
        audio.close()
    }

    @Test func audioOperationsOnAnEngineThatDoesNotRunDoNotRaise() async throws {
        let pcm = Data([0, 0, 0, 1])
        for order in permutations([0, 1, 2, 3]) {
            let (engine, audio) = try manualAudio()
            audio.watchChanges()
            for _ in 0..<20 { await Task.yield() }
            var started = false, closed = false, ran = false
            for op in order {
                switch op {
                case 0: audio.play(pcm)
                case 1: audio.stop()
                case 2: audio.close(); started = false; closed = true
                default:
                    NotificationCenter.default.post(name: .AVAudioEngineConfigurationChange, object: engine)
                    for _ in 0..<20 { await Task.yield() }
                    if !closed { started = true; ran = true }
                }
                if !started, !ran {
                    #expect(!engine.isRunning)
                    #expect(!audio.player.isPlaying)
                }
            }
            audio.close()
        }
    }

    @Test func aScheduledPartCountsAsPlayedWhenTheEngineCannotStartAgain() throws {
        let engine = EngineStub(), player = PlayerStub(), sink = EngineSink(engine: engine, player: player)
        try sink.start(rate: 24_000, speed: 1.0)
        engine.stop()
        engine.canStart = false
        player.plays = 0
        let played = Tally()
        try sink.schedule(Data(count: 480), onPlayed: { played.add() })
        #expect(played.value == 1)
        #expect(player.plays == 0)
    }

    @Test func aResumedPartCountsAsPlayedWhenTheEngineCannotStartAgain() throws {
        let engine = EngineStub(), player = PlayerStub(), sink = EngineSink(engine: engine, player: player)
        try sink.start(rate: 24_000, speed: 1.0)
        let played = Tally()
        try sink.schedule(Data(count: 480), onPlayed: { played.add() })
        #expect(played.value == 0)
        engine.stop()
        sink.pause()
        engine.canStart = false
        player.plays = 0
        sink.resume()
        #expect(played.value == 1)
        #expect(player.plays == 0)
    }

    @Test func aPartThatArrivesWhilePausedWaitsForTheResume() throws {
        let engine = EngineStub(), player = PlayerStub(), sink = EngineSink(engine: engine, player: player)
        try sink.start(rate: 24_000, speed: 1.0)
        sink.pause(); player.plays = 0
        let played = Tally()
        try sink.schedule(Data(count: 480), onPlayed: { played.add() })
        #expect(player.plays == 0 && played.value == 0, "it stays paused")
        sink.resume()
        #expect(player.plays == 1)
    }

    @Test func aPartOnAStoppedEngineCountsAsPlayed() async throws {
        let pcm = Data([0, 0, 0, 1])
        let (engine, audio) = try manualAudio()
        let drained = Tally()
        audio.drained = { drained.add() }
        audio.play(pcm)
        #expect(!audio.playing)
        #expect(!engine.isRunning)
        for _ in 0..<20 { await Task.yield() }
        #expect(drained.value == 1)
    }

    @Test func theChangeObserverIgnoresOtherEngines() async throws {
        let (engine, audio) = try manualAudio(), other = AVAudioEngine()
        audio.watchChanges()
        for _ in 0..<20 { await Task.yield() }
        NotificationCenter.default.post(name: .AVAudioEngineConfigurationChange, object: other)
        for _ in 0..<20 { await Task.yield() }
        #expect(!engine.isRunning)
        audio.close()
    }

    @Test func theChangeObserverStartsTheEngineForItsOwnChange() async throws {
        let (engine, audio) = try manualAudio()
        audio.watchChanges()
        for _ in 0..<20 { await Task.yield() }
        NotificationCenter.default.post(name: .AVAudioEngineConfigurationChange, object: engine)
        for _ in 0..<20 { await Task.yield() }
        #expect(engine.isRunning)
        audio.close()
    }

    @Test func aChangeAfterCloseDoesNotStartTheEngine() async throws {
        let (engine, audio) = try manualAudio()
        audio.watchChanges()
        for _ in 0..<20 { await Task.yield() }
        NotificationCenter.default.post(name: .AVAudioEngineConfigurationChange, object: engine)
        audio.close()
        for _ in 0..<20 { await Task.yield() }
        #expect(!engine.isRunning)
    }
}
