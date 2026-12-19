import AVFoundation

nonisolated enum Wave {
    static let rate = 16_000.0

    /// 16-bit mono PCM with a WAV header.
    static func wav(_ pcm: Data, rate: Double) -> Data {
        var d = Data()
        func put<T: FixedWidthInteger>(_ v: T) { withUnsafeBytes(of: v.littleEndian) { d.append(contentsOf: $0) } }
        d.append(Data("RIFF".utf8)); put(UInt32(36 + pcm.count)); d.append(Data("WAVEfmt ".utf8))
        put(UInt32(16)); put(UInt16(1)); put(UInt16(1)); put(UInt32(rate)); put(UInt32(rate) * 2); put(UInt16(2)); put(UInt16(16))
        d.append(Data("data".utf8)); put(UInt32(pcm.count)); d.append(pcm)
        return d
    }

    /// How loud a piece of 16-bit PCM is, 0 to 1.
    static func loudness(_ pcm: Data) -> Double {
        let n = pcm.count / 2
        guard n > 0 else { return 0 }
        let sum = pcm.withUnsafeBytes { raw in
            (0..<n).reduce(0.0) { s, i in let v = Double(Int16(littleEndian: raw.loadUnaligned(fromByteOffset: i * 2, as: Int16.self))); return s + v * v }
        }
        return (sum / Double(n)).squareRoot() / 32_768
    }
}

nonisolated extension Wave {
    /// The first channel as 16-bit PCM.
    static func mono(_ b: AVAudioPCMBuffer) -> Data {
        let n = Int(b.frameLength), step = b.stride
        let all: [Int16] = if let p = b.int16ChannelData?[0] { (0..<n).map { p[$0 * step] } }
            else if let p = b.floatChannelData?[0] { (0..<n).map { Int16(max(-1, min(1, p[$0 * step])) * 32_767) } } else { [] }
        return all.withUnsafeBytes { Data($0) }
    }
}

/// Tells speech from the noise of the room, one 50 ms level at a time. The noise is what the quiet moments of the last two seconds
/// sound like, so somebody who talks from the first moment is not taken for noise.
nonisolated struct Ear {
    private var last: [Double] = []
    private var frames = 0
    private(set) var spoke = false
    private(set) var quiet = 0.0

    mutating func hear(_ level: Double) {
        frames += 1
        // A microphone may start with empty buffers, which say nothing about the room.
        if last.isEmpty, level < 0.0005, frames < 7 { return }
        last.append(level)
        if last.count > 40 { last.removeFirst() }
        let noise = max(0.01, spoke ? last.min()! : last.sorted()[last.count / 5])
        let limit = max(0.02, noise * 2.2)
        if level > limit, frames > 6 { spoke = true; quiet = 0; return }
        if spoke { quiet += 0.05; return }
        // What was loud before the room was known. A click is shorter than a word.
        if last.count(where: { $0 > limit }) >= 5 { spoke = true; quiet = 0.05 * Double(last.reversed().prefix { $0 <= limit }.count) }
    }
}

/// Where the sound of the microphone goes: to whoever listens now, and nowhere while nobody does.
nonisolated final class Gate: @unchecked Sendable {
    private let lock = NSLock()
    private var sink: AsyncStream<Data>.Continuation?

    /// What comes from now on. What came before was not kept.
    func open() -> AsyncStream<Data> {
        let (pieces, next) = AsyncStream<Data>.makeStream()
        lock.withLock { let old = sink; sink = next; return old }?.finish()
        return pieces
    }
    func close() { lock.withLock { let old = sink; sink = nil; return old }?.finish() }
    func give(_ pcm: Data) { lock.withLock { sink }?.yield(pcm) }
    var listens: Bool { lock.withLock { sink != nil } }
}

/// Hands the microphone's sound over as 16 kHz mono PCM. The tap runs on the audio thread, so it touches nothing but the converter.
nonisolated final class Tap: @unchecked Sendable {
    private let converter: AVAudioConverter, out: AVAudioFormat
    private let gate: Gate
    init?(_ from: AVAudioFormat, _ gate: Gate) {
        guard let out = AVAudioFormat(commonFormat: .pcmFormatInt16, sampleRate: Wave.rate, channels: 1, interleaved: true), let c = AVAudioConverter(from: from, to: out) else { return nil }
        converter = c; self.out = out; self.gate = gate
    }
    func take(_ buffer: AVAudioPCMBuffer) {
        guard gate.listens else { return }
        let room = AVAudioFrameCount(Double(buffer.frameLength) * Wave.rate / buffer.format.sampleRate) + 16
        guard let b = AVAudioPCMBuffer(pcmFormat: out, frameCapacity: room) else { return }
        nonisolated(unsafe) var given = false
        nonisolated(unsafe) let source = buffer
        converter.convert(to: b, error: nil) { _, status in
            status.pointee = given ? .noDataNow : .haveData
            defer { given = true }
            return given ? nil : source
        }
        if b.frameLength > 0, let p = b.int16ChannelData?[0] { gate.give(Data(bytes: p, count: Int(b.frameLength) * 2)) }
    }
}
private nonisolated func listen(_ node: AVAudioInputNode, _ tap: Tap) {
    node.installTap(onBus: 0, bufferSize: 2048, format: nil) { buffer, _ in tap.take(buffer) }
}

/// The microphone of one Live session. It stays open from start to end: with the screen off, iOS may stop an app that neither plays nor
/// records while the server thinks, and would not let it record again.
@Observable final class Microphone {
    private(set) var level = 0.0
    @ObservationIgnored let gate = Gate()
    @ObservationIgnored private var engine: AVAudioEngine?
    @ObservationIgnored private var changes: Task<Void, Never>?
    var runs: Bool { engine?.isRunning == true }

    func open() async throws {
        #if DEBUG
        if Debug.speaksForMicrophone { return }
        #endif
        guard !runs else { return }
        do { try await AudioSession.start(.record) } catch let f as ToolFault { throw f } catch { throw ToolFault("The microphone is not available.") }
        // Another open may have run meanwhile.
        guard !runs else { return }
        close()
        let engine = AVAudioEngine(), format = engine.inputNode.outputFormat(forBus: 0)
        guard format.sampleRate > 0, let tap = Tap(format, gate) else { throw ToolFault("The microphone is not available.") }
        listen(engine.inputNode, tap)
        do { try engine.start() } catch { engine.inputNode.removeTap(onBus: 0); throw ToolFault("The microphone is in use by another app.") }
        self.engine = engine
        // iOS stops the engine when a headset comes or goes, because the sound has another form then. Who listens goes on.
        changes = Task { [weak self] in
            for await _ in NotificationCenter.default.notifications(named: .AVAudioEngineConfigurationChange, object: engine).map({ _ in }) {
                guard let self, self.engine === engine else { return }
                if (try? await self.open()) == nil { self.gate.close() }
                return
            }
        }
    }
    func close() {
        changes?.cancel(); changes = nil
        engine?.inputNode.removeTap(onBus: 0); engine?.stop(); engine = nil
    }

    /// One thing somebody said, as WAV. Nil when nothing was said for a while.
    func hear() async throws -> Data? {
        #if DEBUG
        if Debug.speaksForMicrophone { return try await Debug.hear() }
        #endif
        let pieces = gate.open()
        defer { gate.close(); level = 0 }
        var ear = Ear(), pcm = Data(), read = 0
        let step = Int(Wave.rate) / 10
        for await piece in pieces {
            pcm.append(piece)
            while pcm.count - read >= step {
                let l = Wave.loudness(pcm.subdata(in: read..<(read + step)))
                read += step
                level = min(1, l * 14)
                ear.hear(l)
            }
            if ear.spoke, ear.quiet >= 1.1 { break }
            let seconds = Double(pcm.count) / (Wave.rate * 2)
            if !ear.spoke, seconds > 12 { return nil }
            if seconds > 60 { break }
        }
        try Task.checkCancellation()
        return ear.spoke ? Wave.wav(pcm, rate: Wave.rate) : nil
    }
}

@Observable final class Speaker {
    private(set) var level = 0.0
    /// Paused from the Lock Screen, a headset or a call.
    private(set) var held = false
    @ObservationIgnored private var now: AVAudioPlayer?
    @ObservationIgnored private var waiting: [CheckedContinuation<Void, Never>] = []

    /// Plays as iOS plays a podcast, also while the iPhone is set to silent and with the screen off.
    func play(aloud s: Sound, speed: Double) async throws {
        // Only a stall stops it: a refusal of iOS leaves the sound as it was set, as Remote.listen does.
        do { try await AudioSession.start(.listen) } catch let f as ToolFault { throw f } catch {}
        await going()
        try Task.checkCancellation()
        try await play(s, speed: speed)
    }
    func hold(_ on: Bool) {
        held = on
        if on { now?.pause() } else { if let now { Remote.listen(); _ = now.play() }; release() }
    }
    /// Ends a pause without playing on, as when the reading is stopped.
    func reset() { held = false; release() }
    private func release() { let all = waiting; waiting = []; all.forEach { $0.resume() } }
    private func going() async { while held, !Task.isCancelled { await withCheckedContinuation { waiting.append($0) } } }
    private static let meter = Duration.milliseconds(50)
    /// How long a player may say it is playing without moving: on a busy simulator it stayed in that state for minutes.
    private static let stall = Duration.seconds(10)
    /// Plays 16-bit mono PCM to its end, or until the task is cancelled.
    /// The player has the speed and keeps the pitch, because a server may refuse every speed but its own.
    func play(_ s: Sound, speed: Double) async throws {
        let player = try AVAudioPlayer(data: Wave.wav(s.pcm, rate: s.rate))
        player.isMeteringEnabled = true; player.enableRate = true; player.rate = Float(speed)
        guard player.play() else { throw ToolFault("The sound could not be played.") }
        now = player
        defer { player.stop(); level = 0; now = nil }
        // The level moves the ring around the voice. The player has no event for it, so it is read at that pace.
        var at = player.currentTime, movedAt = ContinuousClock.now
        while player.isPlaying || held {
            try await Task.sleep(for: Self.meter)
            if held {
                movedAt = .now
            } else {
                let nowAt = player.currentTime
                if abs(nowAt - at) > 0.001 { at = nowAt; movedAt = .now }
                else if ContinuousClock.now - movedAt >= Self.stall { break }
            }
            player.updateMeters()
            level = min(1, pow(10, Double(player.averagePower(forChannel: 0)) / 20) * 6)
        }
    }
}

/// How much of a text the voice can take now, or 0 to wait for more. While an answer is still coming in, a full stop at its end says
/// nothing yet: the next piece may make "1." into "1.6 million". "1." at the start of a line is a list item, and a Chinese or Japanese
/// stop has no space after it.
nonisolated func breath(_ text: String, done: Bool) -> Int {
    if let r = text.range(of: #"(?<!^\s{0,8}\d{1,3})[.!?…]+["')\]*_]*\s|[。！？]["')\]*_」』]*|\n"#, options: .regularExpression) { return text.distance(from: text.startIndex, to: r.upperBound) }
    if text.count > 220 {
        let at = text.prefix(220).lastIndex(of: " ").map { text.distance(from: text.startIndex, to: $0) } ?? 0
        return at > 40 ? at : 220
    }
    return done && !text.allSatisfy(\.isWhitespace) ? text.count : 0
}

/// The words of an answer without the marks that are only for the eye, for the caption while it comes in.
nonisolated func spoken(_ text: String) -> String { text.replacingOccurrences(of: "[*`#>_]", with: "", options: .regularExpression).trimmingCharacters(in: .whitespacesAndNewlines) }

/// Reads an answer aloud, a part at a time, so the first words do not wait for the last.
@Observable final class ReadAloud {
    private(set) var reading: UUID?
    private(set) var fault: String?
    /// The answer in which the iPhone took over from the server.
    private(set) var steppedIn: UUID?
    private let speaker = Speaker()
    private var work: Task<Void, Never>?
    /// What the Lock Screen and a headset reach while it reads, see `Remote`.
    private var token = 0

    func toggle(_ e: Entry, _ chat: ChatModel) {
        let same = reading == e.id
        stop()
        guard !same else { return }
        reading = e.id; fault = nil; steppedIn = nil
        chat.app.audio.pause()
        let text = e.text, app = chat.app, voice = app.voice, speaker = speaker
        let question = chat.entries.prefix { $0.id != e.id }.last { $0.role == .user }?.text ?? ""
        let language = PhoneVoices.language(of: Speakable.of(text), question: question, own: app.phone.own)
        let title = ReadOut.title(ofAnswer: text)
        token = Remote.shared.take(.init(play: { [weak self] in self?.speaker.hold(false); self?.shown(title) }, pause: { [weak self] in self?.speaker.hold(true); self?.shown(title) },
                                         stop: { [weak self] in self?.stop() }, playing: { [weak self] in self?.speaker.held == false }))
        shown(title)
        work = Task {
            do {
                try await Speech.read(text, numbers: LocalNumbers.of(language, own: app.phone.own), by: app.voiceMaker({ _ in language }) { self.steppedIn = e.id }) { try await speaker.play(aloud: $0, speed: app.settings.speed) }
            } catch is CancellationError { return } catch { if !Task.isCancelled { fault = Speech.why(error, voice: voice) } else { return } }
            reading = nil
            Remote.shared.leave(token)
        }
    }
    private func shown(_ title: String) { Remote.shared.show(token, title: title, rate: speaker.held ? 0 : 1) }
    func stop() {
        work?.cancel(); work = nil; reading = nil
        speaker.reset()
        Remote.shared.leave(token)
    }
}
