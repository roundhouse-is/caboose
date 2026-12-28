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

/// Tells speech from the noise of the room, one level of `frame` seconds at a time. The noise is what the quiet moments of the last two
/// seconds sound like, so somebody who talks from the first moment is not taken for noise.
nonisolated struct Ear {
    private let frame: Double, floor: Double
    private var last: [Double] = []
    private var frames = 0
    private(set) var spoke = false
    private(set) var quiet = 0.0
    /// What a level must be above to be louder than the room, as far as the room is known.
    private(set) var limit: Double

    /// Nothing below `floor` counts, however quiet the room is.
    init(frame: Double = 0.05, floor: Double = 0.02) { self.frame = frame; self.floor = floor; limit = floor }

    /// Somebody is known to speak now.
    mutating func begin() { spoke = true; quiet = 0 }

    /// Listens for the next words in the same room: what was quiet at the end is kept as its noise.
    mutating func next() { last = Array(last.suffix(Int((quiet / frame).rounded()))); spoke = false; quiet = 0 }

    mutating func hear(_ level: Double) {
        frames += 1
        // A microphone may start with empty buffers, which say nothing about the room.
        if last.isEmpty, level < 0.0005, frames < 7 { return }
        last.append(level)
        if last.count > 40 { last.removeFirst() }
        let noise = max(floor / 2, spoke ? last.min()! : last.sorted()[last.count / 5])
        limit = max(floor, noise * 2.2)
        if level > limit, frames > 6 { spoke = true; quiet = 0; return }
        if spoke { quiet += frame; return }
        // What was loud before the room was known. A click is shorter than a word.
        if last.count(where: { $0 > limit }) >= 5 { spoke = true; quiet = frame * Double(last.reversed().prefix { $0 <= limit }.count) }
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
    /// The loudness of the newest 0.1 s, for the bars of Live.
    @ObservationIgnored private(set) var level = 0.0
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

    /// One thing somebody said, as WAV. Nil when nothing was said for a while. `enough` ends it with what was said until then.
    func hear(began: () -> Void = {}, enough: () -> Bool = { false }) async throws -> Data? {
        #if DEBUG
        if Debug.speaksForMicrophone { let words = try await Debug.hear(); began(); return words }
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
                level = l
                let before = ear.spoke
                ear.hear(l)
                if ear.spoke, !before { began() }
            }
            if ear.spoke && ear.quiet >= 1.1 || enough() { break }
            let seconds = Double(pcm.count) / (Wave.rate * 2)
            if !ear.spoke, seconds > 12 { return nil }
            if seconds > 60 { break }
        }
        try Task.checkCancellation()
        return ear.spoke ? Wave.wav(pcm, rate: Wave.rate) : nil
    }
}

extension AVAudioPlayerNode {
    /// The frame that plays now. Before the first sound went out there is no valid time, and the player would raise an exception for it.
    var head: Int64? {
        guard let t = lastRenderTime, t.isSampleTimeValid || t.isHostTimeValid else { return nil }
        return playerTime(forNodeTime: t)?.sampleTime
    }
}

/// The loudness of the sound given to a player, by the frame each part of 40 ms starts at: sound may be given long before it is heard.
nonisolated struct Played {
    /// `from` counts only sound, `at` also the pauses between.
    private var parts: [(at: Int64, from: Int64, loud: Double)] = []
    private var end: Int64 = 0
    /// The frames given so far.
    private(set) var given: Int64 = 0
    /// The player is at the frame `head`. Its clock runs on while nothing plays, so what comes after a pause starts there.
    mutating func give(_ pcm: Data, rate: Double, at head: Int64?) {
        let part = max(2, Int(rate / 25) * 2)
        end = max(end, head ?? 0)
        for at in stride(from: 0, to: pcm.count, by: part) { parts.append((end + Int64(at / 2), given + Int64(at / 2), Wave.loudness(pcm.subdata(in: at..<min(pcm.count, at + part))))) }
        end += Int64(pcm.count / 2); given += Int64(pcm.count / 2)
    }
    /// The frames that were heard when the player is at `head`, without the pauses.
    func heard(at head: Int64) -> Int64 {
        guard let i = parts.lastIndex(where: { $0.at <= head }) else { return parts.first?.from ?? given }
        return min(parts[i].from + head - parts[i].at, i + 1 < parts.count ? parts[i + 1].from : given)
    }
    /// What sounds at the frame `head`, nil when nothing does. What is before it is forgotten.
    mutating func loud(at head: Int64) -> Double? {
        while parts.count > 1, parts[1].at <= head { parts.removeFirst() }
        guard head < end, let now = parts.first, now.at <= head else { return nil }
        return now.loud
    }
}

/// Minimal sink over `AVAudioEngine` + `AVAudioPlayerNode` so streaming playback, buffering and cancellation can be tested deterministically.
@MainActor protocol SpeechSink: AnyObject {
    /// The frame that plays now, nil when nothing does.
    var head: Int64? { get }
    func start(rate: Double, speed: Double) throws
    func schedule(_ pcm: Data, onPlayed: @escaping @Sendable () -> Void) throws
    func pause()
    func resume()
    func stop()
}

@MainActor final class EngineSink: SpeechSink {
    private let engine: AVAudioEngine
    private let player: AVAudioPlayerNode
    private var format: AVAudioFormat?
    private var pitch: AVAudioUnitTimePitch?
    private var running = false
    private var paused = false
    private var next = 0
    private var waiting: [Int: @Sendable () -> Void] = [:]

    init(engine: AVAudioEngine = AVAudioEngine(), player: AVAudioPlayerNode = AVAudioPlayerNode()) {
        self.engine = engine; self.player = player
    }

    var head: Int64? {
        running ? player.head : nil
    }

    func start(rate: Double, speed: Double) throws {
        guard let fmt = AVAudioFormat(commonFormat: .pcmFormatFloat32, sampleRate: rate, channels: 1, interleaved: false) else {
            throw ToolFault("The sound could not be played.")
        }
        format = fmt
        engine.attach(player)
        if abs(speed - 1.0) > 0.001 {
            let tp = AVAudioUnitTimePitch()
            tp.rate = Float(speed)
            tp.pitch = 0
            pitch = tp
            engine.attach(tp)
            engine.connect(player, to: tp, format: fmt)
            engine.connect(tp, to: engine.mainMixerNode, format: fmt)
        } else {
            engine.connect(player, to: engine.mainMixerNode, format: fmt)
        }
        do { try engine.start() } catch { throw ToolFault("The sound could not be played.") }
        running = true
        if engine.isRunning { player.play() }
    }

    func schedule(_ pcm: Data, onPlayed: @escaping @Sendable () -> Void) throws {
        guard let format else { throw ToolFault("The sound could not be played.") }
        let n = pcm.count / 2
        guard n > 0, let b = AVAudioPCMBuffer(pcmFormat: format, frameCapacity: AVAudioFrameCount(n)), let out = b.floatChannelData?[0] else {
            onPlayed()
            return
        }
        b.frameLength = AVAudioFrameCount(n)
        pcm.withUnsafeBytes { raw in
            for i in 0..<n { out[i] = Float(Int16(littleEndian: raw.loadUnaligned(fromByteOffset: i * 2, as: Int16.self))) / 32_768 }
        }
        let id = next
        next += 1
        waiting[id] = onPlayed
        player.scheduleBuffer(b, completionCallbackType: .dataPlayedBack, completionHandler: afterBufferPlayed { [weak self] in self?.played(id) })
        if running, !paused, !engine.isRunning || !player.isPlaying { go() }
    }

    private func go() {
        if !engine.isRunning { try? engine.start() }
        if engine.isRunning { player.play() } else { player.stop(); over() }
    }
    private func played(_ id: Int) {
        if let done = waiting.removeValue(forKey: id) { done() }
    }
    private func over() {
        let all = waiting.values
        waiting.removeAll()
        all.forEach { $0() }
    }

    func pause() { paused = true; player.pause() }
    func resume() { paused = false; if running { go() } }
    func stop() {
        running = false
        waiting.removeAll()
        player.stop()
        engine.stop()
    }
}

@Observable final class Speaker {
    @MainActor private final class Playback {
        let stream: SpeechStream
        let sink: SpeechSink
        var started = false
        var stopped = false
        var finished = false
        var inFlightBytes = 0
        var inFlightCount = 0
        var generation = 0
        var played = Played()
        var spaceWaiter: CheckedContinuation<Void, Never>?
        var drainWaiter: CheckedContinuation<Void, Never>?

        init(stream: SpeechStream, sink: SpeechSink) {
            self.stream = stream
            self.sink = sink
        }

        func wakeSpace() { let w = spaceWaiter; spaceWaiter = nil; w?.resume() }
        func wakeDrain() { let w = drainWaiter; drainWaiter = nil; w?.resume() }

        func cancel() {
            stopped = true
            generation += 1
            stream.cancel()
            sink.stop()
            wakeSpace()
            wakeDrain()
        }
    }

    /// A sound was begun and has not ended, also while it runs dry and waits for its next part.
    var playing: Bool { active != nil }
    /// The root mean square of what is heard now, nil when nothing is.
    var loud: Double? {
        guard let active, let head = active.sink.head else { return nil }
        return active.played.loud(at: head)
    }
    /// Paused from the Lock Screen, a headset or a call.
    private(set) var held = false
    @ObservationIgnored private let makeSink: @MainActor () -> SpeechSink
    @ObservationIgnored private let session: @MainActor () async throws -> Void
    @ObservationIgnored private var active: Playback?
    @ObservationIgnored private var waiting: [CheckedContinuation<Void, Never>] = []
    /// Counts the calls of `hold` and `reset`, so that only the newest one goes on after the audio session started.
    @ObservationIgnored private var asked = 0

    init(makeSink: @escaping @MainActor () -> SpeechSink = { EngineSink() }, session: @escaping @MainActor () async throws -> Void = { try await AudioSession.start(.listen) }) {
        self.makeSink = makeSink; self.session = session
    }

    /// Plays as iOS plays a podcast, also while the iPhone is set to silent and with the screen off.
    func play(aloud s: Sound, speed: Double) async throws {
        try await play(aloud: .fixed(s), speed: speed)
    }

    func play(aloud stream: SpeechStream, speed: Double, onStart: @escaping @MainActor () -> Void = {}) async throws {
        // Only a stall stops it: a refusal of iOS leaves the sound as it was set, as Remote.listen does.
        do { try await session() } catch let f as ToolFault { throw f } catch {}
        await going()
        try Task.checkCancellation()
        try await play(stream, speed: speed, onStart: onStart)
    }

    /// After a call the audio session has to start again before the sound can, so playing on waits for it. It stays held where iOS does not
    /// answer, as `play(aloud:)` does not start then, and `settled` tells when that is clear.
    func hold(_ on: Bool, settled: @escaping @MainActor () -> Void = {}) {
        held = on; asked += 1
        guard let active, active.started else { if !on { release() }; return }
        if on { active.sink.pause(); return }
        let mine = asked
        Task {
            var stalled = false
            do { try await session() } catch { stalled = error is ToolFault }
            guard mine == asked, self.active === active, !active.stopped else { return }
            if stalled { held = true } else { active.sink.resume(); release() }
            settled()
        }
    }

    /// Ends playback or a pause without playing on, as when the reading is stopped.
    func reset() {
        held = false; asked += 1
        active?.cancel()
        release()
    }

    private func release() { let all = waiting; waiting = []; all.forEach { $0.resume() } }
    private func going(_ stopCheck: (() -> Bool)? = nil) async {
        while held, !Task.isCancelled, stopCheck?() != true {
            await withTaskCancellationHandler {
                await withCheckedContinuation { waiting.append($0) }
            } onCancel: { Task { @MainActor in self.release() } }
        }
    }

    /// Plays 16-bit mono PCM to its end, or until the task is cancelled.
    func play(_ s: Sound, speed: Double) async throws {
        try await play(.fixed(s), speed: speed)
    }

    /// Plays 16-bit mono PCM as chunks arrive, with a bounded queued byte buffer and clean stop/cancel.
    func play(_ stream: SpeechStream, speed: Double, onStart: @escaping @MainActor () -> Void = {}) async throws {
        let maxQueuedBytes = min(max(Int(stream.rate), 16_384), 65_536)
        let playback = Playback(stream: stream, sink: makeSink())
        active = playback
        var carry: UInt8?
        defer {
            playback.generation += 1
            playback.stream.cancel()
            playback.sink.stop()
            if active === playback { active = nil }
            playback.wakeSpace()
            playback.wakeDrain()
        }
        try await withTaskCancellationHandler {
            while !Task.isCancelled && !playback.stopped {
                let raw: Data?
                do {
                    raw = try await playback.stream.next()
                } catch is CancellationError {
                    if playback.stopped { return }
                    throw CancellationError()
                } catch {
                    if playback.stopped { return }
                    throw error
                }
                guard let raw else { break }
                if playback.stopped { return }
                try Task.checkCancellation()
                var chunk = Data()
                if let c = carry { chunk.append(c); carry = nil }
                chunk.append(raw)
                if chunk.count % 2 == 1 {
                    carry = chunk.removeLast()
                }
                guard !chunk.isEmpty else { continue }
                if !playback.started {
                    await going { playback.stopped }
                    if playback.stopped { return }
                    try Task.checkCancellation()
                    try playback.sink.start(rate: stream.rate, speed: speed)
                    playback.started = true
                    onStart()
                }
                while playback.inFlightBytes >= maxQueuedBytes, playback.inFlightCount > 0, !Task.isCancelled, !playback.stopped {
                    await withCheckedContinuation { playback.spaceWaiter = $0 }
                }
                if playback.stopped { return }
                try Task.checkCancellation()
                playback.played.give(chunk, rate: stream.rate, at: playback.sink.head)
                let size = chunk.count
                playback.inFlightBytes += size
                playback.inFlightCount += 1
                let g = playback.generation
                try playback.sink.schedule(chunk) {
                    Task { @MainActor [weak self] in
                        guard let self, self.active === playback, playback.generation == g else { return }
                        playback.inFlightBytes -= size
                        playback.inFlightCount -= 1
                        if playback.inFlightBytes < maxQueuedBytes || playback.inFlightCount == 0 { playback.wakeSpace() }
                        if playback.finished, playback.inFlightCount == 0 { playback.wakeDrain() }
                    }
                }
            }
            playback.finished = true
            if playback.started, playback.inFlightCount > 0, !Task.isCancelled, !playback.stopped {
                await withCheckedContinuation { playback.drainWaiter = $0 }
            }
        } onCancel: {
            Task { @MainActor in playback.cancel() }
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
    private var hushed: Task<Void, Never>?

    func toggle(_ e: Entry, _ chat: ChatModel) {
        let same = reading == e.id
        stop()
        guard !same else { return }
        reading = e.id; fault = nil; steppedIn = nil
        chat.app.audio.pause()
        let app = chat.app, text = CardsAside.with(e.text, CardsAside.aloud(e.steps, e.text, locked: app.lock.isShut)), voice = app.voice, speaker = speaker
        let question = chat.entries.prefix { $0.id != e.id }.last { $0.role == .user }?.text ?? ""
        let language = PhoneVoices.language(of: Speakable.of(e.text), question: question, own: app.phone.own)
        let title = app.playing(ReadOut.title(ofAnswer: e.text), chat.chat?.id, about: chat.about)
        token = Remote.shared.take(.init(play: { [weak self] in self?.speaker.hold(false) { self?.shown(title) }; self?.shown(title) }, pause: { [weak self] in self?.speaker.hold(true); self?.shown(title) },
                                         stop: { [weak self] in self?.stop() }, playing: { [weak self] in self?.speaker.held == false }))
        shown(title)
        work = Task {
            do {
                try await Speech.read(text, numbers: LocalNumbers.of(language, own: app.phone.own), by: app.voiceMaker({ _ in language }) { self.steppedIn = e.id }) { try await speaker.play(aloud: $0, speed: app.settings.speed) }
            } catch is CancellationError { return } catch { if !Task.isCancelled { fault = Speech.why(error, voice: voice) } else { return } }
            reading = nil; hushed?.cancel()
            Remote.shared.leave(token)
        }
        hushed = app.hush(chat.chat?.id, about: chat.about) { [weak self] in self?.stop() }
    }
    private func shown(_ title: String) { Remote.shared.show(token, title: title, rate: speaker.held ? 0 : 1) }
    func stop() {
        work?.cancel(); work = nil; reading = nil; hushed?.cancel(); hushed = nil
        speaker.reset()
        Remote.shared.leave(token)
    }
}
