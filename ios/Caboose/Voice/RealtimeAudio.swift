import AVFoundation

/// Hands the microphone's sound over as 24 kHz mono PCM, in parts of 40 ms. The tap runs on the audio thread.
private nonisolated final class MicParts: @unchecked Sendable {
    private let converter: AVAudioConverter, out: AVAudioFormat
    private let lock = NSLock()
    private var rest = Data()
    private let give: @Sendable (Data) -> Void
    init?(_ from: AVAudioFormat, give: @escaping @Sendable (Data) -> Void) {
        guard let out = AVAudioFormat(commonFormat: .pcmFormatInt16, sampleRate: Double(Realtime.rate), channels: 1, interleaved: true), let c = AVAudioConverter(from: from, to: out) else { return nil }
        converter = c; self.out = out; self.give = give
    }
    func take(_ buffer: AVAudioPCMBuffer) {
        let room = AVAudioFrameCount(Double(buffer.frameLength) * out.sampleRate / buffer.format.sampleRate) + 16
        guard let b = AVAudioPCMBuffer(pcmFormat: out, frameCapacity: room) else { return }
        nonisolated(unsafe) var given = false
        nonisolated(unsafe) let source = buffer
        converter.convert(to: b, error: nil) { _, status in
            status.pointee = given ? .noDataNow : .haveData
            defer { given = true }
            return given ? nil : source
        }
        guard b.frameLength > 0, let p = b.int16ChannelData?[0] else { return }
        add(Data(bytes: p, count: Int(b.frameLength) * 2))
    }
    func add(_ pcm: Data) {
        let ready: [Data] = lock.withLock {
            rest.append(pcm)
            var all: [Data] = []
            while rest.count >= Realtime.part { all.append(rest.prefix(Realtime.part)); rest.removeFirst(Realtime.part) }
            return all
        }
        ready.forEach(give)
    }
}

/// The tap's block lives off the actor: the audio thread calls it, never the main one.
nonisolated func realtimeMicTap(_ from: AVAudioFormat, gate: Gate, report: @escaping @Sendable (Double) -> Void) -> ((AVAudioPCMBuffer, AVAudioTime) -> Void)? {
    guard let parts = MicParts(from, give: { gate.give($0) }) else { return nil }
    return { b, _ in
        parts.take(b)
        report(Wave.loudness(Wave.mono(b)))
    }
}

/// A buffer's completion is called on a thread of the audio engine, so its block is made outside the actor.
nonisolated func afterBufferPlayed(_ done: @escaping @MainActor @Sendable () -> Void) -> @Sendable (AVAudioPlayerNodeCompletionCallbackType) -> Void {
    { _ in Task { @MainActor in done() } }
}

/// The speaker and microphone of a realtime session. A test gives its own.
protocol RealtimeSound: AnyObject {
    /// The root mean square of what is heard now: the answer as it leaves the loudspeaker, else the microphone.
    var loud: Double { get }
    var playing: Bool { get }
    var headset: Bool { get }
    var gate: Gate { get }
    var drained: () -> Void { get set }
    var outDb: Double { get }
    var playedMs: Int { get }
    func open() async throws
    func close()
    func begin()
    func play(_ pcm: Data)
    func stop()
    func duck(_ on: Bool)
}

/// The sound of a realtime session: the microphone in and the answer out on one engine, so that the voice processing of iOS hears what
/// the iPhone plays and takes it out of the microphone. `EchoGuard` measures what it leaves, with the level of what plays now.
@Observable final class RealtimeAudio: RealtimeSound {
    /// The loudness of the microphone.
    @ObservationIgnored private var level = 0.0
    /// By what plays now, not by what was given to the player: sound may be given long before it is heard.
    var loud: Double { playing ? pow(10, outDb / 20) : level }
    /// The iPhone's voice processing is on. Where it is not, `EchoGuard` still keeps the answer's sound from the server.
    private(set) var processed = false
    @ObservationIgnored let engine: AVAudioEngine
    @ObservationIgnored let player: AVAudioPlayerNode
    @ObservationIgnored let format: AVAudioFormat
    /// What the microphone hears goes to whoever listens here.
    @ObservationIgnored let gate = Gate()
    /// Told on the main actor each time all that was given has been played.
    @ObservationIgnored var drained: () -> Void = {}
    /// Samples given to the player since it last started, and those of the answer that plays now began there.
    @ObservationIgnored private var scheduled: Int64 = 0
    @ObservationIgnored private var itemStart: Int64 = 0
    @ObservationIgnored private var pending = 0
    @ObservationIgnored private var generation = 0
    @ObservationIgnored private var changes: Task<Void, Never>?
    @ObservationIgnored private var feeding: Task<Void, Never>?

    var playing: Bool { pending > 0 }
    /// The level of each part of 40 ms given to the player, by the sample it starts at.
    @ObservationIgnored private var levels: [(at: Int64, db: Double)] = []

    init(engine: AVAudioEngine = AVAudioEngine(), player: AVAudioPlayerNode = AVAudioPlayerNode(), format: AVAudioFormat = AVAudioFormat(commonFormat: .pcmFormatFloat32, sampleRate: Double(Realtime.rate), channels: 1, interleaved: false)!) {
        self.engine = engine; self.player = player; self.format = format
    }

    /// A headset carries the sound, so the answer does not reach the microphone.
    var headset: Bool {
        AVAudioSession.sharedInstance().currentRoute.outputs.contains { [.headphones, .bluetoothA2DP, .bluetoothHFP, .bluetoothLE, .usbAudio, .carAudio].contains($0.portType) }
    }

    /// The volume of `duck` in dB, 0 at full volume: the guard compares the microphone with what really leaves the loudspeaker.
    @ObservationIgnored private var gainDb = 0.0
    /// Turns the answer down to `EchoGuard.duck` while it is not known whose voice the microphone hears, or back up. `stop` turns it up.
    func duck(_ on: Bool) {
        let g = on ? EchoGuard.duck : 1
        player.volume = g
        gainDb = 20 * log10(Double(g))
    }

    /// dBFS of what leaves the loudspeaker now, with the volume of `duck`, -100 when nothing does. What `EchoGuard` compares the microphone with.
    var outDb: Double {
        guard pending > 0, let t = player.lastRenderTime, let p = player.playerTime(forNodeTime: t) else { return -100 }
        let now = p.sampleTime
        while levels.count > 1, levels[1].at <= now { levels.removeFirst() }
        guard let first = levels.first, first.at <= now, now < scheduled else { return -100 }
        return first.db + gainDb
    }

    func open() async throws {
        do { try await AudioSession.start(.call) } catch let f as ToolFault { throw f } catch { throw ToolFault("The microphone is not available.") }
        engine.attach(player)
        engine.connect(player, to: engine.mainMixerNode, format: format)
        #if DEBUG
        if Debug.speaksForMicrophone { try start(); feeding = Task { [weak self] in await self?.feed() }; return }
        #endif
        let input = engine.inputNode
        processed = (try? input.setVoiceProcessingEnabled(true)) != nil
        let from = input.outputFormat(forBus: 0)
        guard from.sampleRate > 0, let tap = realtimeMicTap(from, gate: gate, report: { [weak self] l in
            Task { @MainActor in self?.level = l }
        }) else { throw ToolFault("The microphone is not available.") }
        input.installTap(onBus: 0, bufferSize: 2048, format: from, block: tap)
        try start()
        watchChanges()
    }
    /// iOS stops the engine when a headset comes or goes. It starts again in the new form.
    func watchChanges() {
        changes?.cancel()
        let engine = engine
        changes = Task { [weak self] in
            for await _ in NotificationCenter.default.notifications(named: .AVAudioEngineConfigurationChange, object: engine).map({ _ in }) {
                guard !Task.isCancelled, let self else { return }
                try? self.start()
            }
        }
    }
    private func start() throws {
        do { try engine.start() } catch { engine.inputNode.removeTap(onBus: 0); throw ToolFault("The microphone is in use by another app.") }
        if engine.isRunning { player.play() }
    }
    #if DEBUG
    /// A simulator has no microphone: it hears the WAV files of `CABOOSE_MIC_WAV`, at the pace of one, so that a file can also hold a talk with
    /// a real server, its pauses and words over an answer.
    private func feed() async {
        let parts = MicParts(format) { [gate] in gate.give($0) }
        while let wav = try? await Debug.hear() {
            let pcm = wav.count > GrowingWave.header ? wav.dropFirst(GrowingWave.header) : Data()
            // What a server hears as speech, also when the file is short: a second at least.
            let at24 = Pcm.resample(Data(pcm), from: Wave.rate, to: Double(Realtime.rate))
            let all = at24 + Data(count: max(0, Realtime.rate * 2 - at24.count))
            let clock = ContinuousClock(), begun = clock.now
            for (n, at) in stride(from: 0, to: all.count, by: Realtime.part).enumerated() {
                guard (try? await clock.sleep(until: begun + .milliseconds(40 * n))) != nil else { return }
                let piece = all.subdata(in: at..<min(all.count, at + Realtime.part))
                level = Wave.loudness(piece); parts?.add(piece)
            }
        }
    }
    #endif

    func close() {
        changes?.cancel(); changes = nil; feeding?.cancel(); feeding = nil
        stop()
        engine.inputNode.removeTap(onBus: 0)
        engine.stop()
        if processed { try? engine.inputNode.setVoiceProcessingEnabled(false) }
        level = 0
    }

    /// A new answer begins after all that was given before it.
    func begin() { itemStart = scheduled }

    /// Plays a part of 16-bit PCM at the session's rate after what was given before.
    func play(_ pcm: Data) {
        let n = pcm.count / 2
        guard n > 0, let b = AVAudioPCMBuffer(pcmFormat: format, frameCapacity: AVAudioFrameCount(n)), let out = b.floatChannelData?[0] else { return }
        b.frameLength = AVAudioFrameCount(n)
        pcm.withUnsafeBytes { raw in for i in 0..<n { out[i] = Float(Int16(littleEndian: raw.loadUnaligned(fromByteOffset: i * 2, as: Int16.self))) / 32_768 } }
        guard engine.isRunning else {
            stop()
            Task { [weak self] in self?.drained() }
            return
        }
        let part = Realtime.part
        for at in stride(from: 0, to: pcm.count, by: part) { levels.append((scheduled + Int64(at / 2), EchoGuard.db(pcm.subdata(in: at..<min(pcm.count, at + part))))) }
        scheduled += Int64(n); pending += 1
        let g = generation
        let completion = afterBufferPlayed { [weak self] in
            guard let self, self.generation == g else { return }
            self.pending -= 1
            if self.pending == 0 { self.drained() }
        }
        player.scheduleBuffer(b, completionCallbackType: .dataPlayedBack, completionHandler: completion)
        if engine.isRunning, !player.isPlaying { player.play() }
    }

    /// How much of the answer that plays now has been heard, in ms.
    var playedMs: Int {
        guard let t = player.lastRenderTime, let p = player.playerTime(forNodeTime: t) else { return 0 }
        let heard = min(max(0, p.sampleTime - itemStart), max(0, scheduled - itemStart))
        return Int(heard * 1000 / Int64(Realtime.rate))
    }

    /// Drops what waits to be played, at once.
    func stop() {
        generation += 1; pending = 0; scheduled = 0; itemStart = 0; levels = []
        player.stop()
        duck(false)
        if engine.isRunning { player.play() }
    }
}
