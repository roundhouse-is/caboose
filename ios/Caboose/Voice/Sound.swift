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

/// Hands the microphone's sound over as 16 kHz mono PCM. The tap runs on the audio thread, so it touches nothing but the converter.
nonisolated final class Tap: @unchecked Sendable {
    private let converter: AVAudioConverter, out: AVAudioFormat
    private let sink: AsyncStream<Data>.Continuation
    init?(_ from: AVAudioFormat, _ sink: AsyncStream<Data>.Continuation) {
        guard let out = AVAudioFormat(commonFormat: .pcmFormatInt16, sampleRate: Wave.rate, channels: 1, interleaved: true), let c = AVAudioConverter(from: from, to: out) else { return nil }
        converter = c; self.out = out; self.sink = sink
    }
    func take(_ buffer: AVAudioPCMBuffer) {
        let room = AVAudioFrameCount(Double(buffer.frameLength) * Wave.rate / buffer.format.sampleRate) + 16
        guard let b = AVAudioPCMBuffer(pcmFormat: out, frameCapacity: room) else { return }
        nonisolated(unsafe) var given = false
        nonisolated(unsafe) let source = buffer
        converter.convert(to: b, error: nil) { _, status in
            status.pointee = given ? .noDataNow : .haveData
            defer { given = true }
            return given ? nil : source
        }
        if b.frameLength > 0, let p = b.int16ChannelData?[0] { sink.yield(Data(bytes: p, count: Int(b.frameLength) * 2)) }
    }
}
private nonisolated func listen(_ node: AVAudioInputNode, _ tap: Tap) {
    node.installTap(onBus: 0, bufferSize: 2048, format: nil) { buffer, _ in tap.take(buffer) }
}

@Observable final class Microphone {
    private(set) var level = 0.0

    /// One thing somebody said, as WAV. Nil when nothing was said for a while.
    func hear() async throws -> Data? {
        #if DEBUG
        if Debug.speaksForMicrophone { return try await Debug.hear() }
        #endif
        let engine = AVAudioEngine()
        let format = engine.inputNode.outputFormat(forBus: 0)
        let (pieces, sink) = AsyncStream<Data>.makeStream()
        guard format.sampleRate > 0, let tap = Tap(format, sink) else { throw ToolFault("The microphone is not available.") }
        listen(engine.inputNode, tap)
        defer { engine.inputNode.removeTap(onBus: 0); engine.stop(); sink.finish(); level = 0 }
        do { try engine.start() } catch { throw ToolFault("The microphone is in use by another app.") }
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

    /// Plays as iOS plays a podcast, also while the iPhone is set to silent.
    func play(aloud s: Sound, speed: Double) async throws {
        try AVAudioSession.sharedInstance().setCategory(.playback, mode: .spokenAudio)
        try AVAudioSession.sharedInstance().setActive(true)
        try await play(s, speed: speed)
    }
    /// Plays 16-bit mono PCM to its end, or until the task is cancelled.
    /// The player has the speed and keeps the pitch, because a server may refuse every speed but its own.
    func play(_ s: Sound, speed: Double) async throws {
        let player = try AVAudioPlayer(data: Wave.wav(s.pcm, rate: s.rate))
        player.isMeteringEnabled = true; player.enableRate = true; player.rate = Float(speed)
        guard player.play() else { throw ToolFault("The sound could not be played.") }
        defer { player.stop(); level = 0 }
        while player.isPlaying {
            try await Task.sleep(for: .milliseconds(50))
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

    func toggle(_ e: Entry, _ chat: ChatModel) {
        let same = reading == e.id
        stop()
        guard !same else { return }
        reading = e.id; fault = nil; steppedIn = nil
        let text = e.text, app = chat.app, voice = app.voice, speaker = speaker
        let question = chat.entries.prefix { $0.id != e.id }.last { $0.role == .user }?.text ?? ""
        let language = PhoneVoices.language(of: Speakable.of(text), question: question, own: app.phone.own)
        work = Task {
            do {
                try await Speech.read(text, numbers: LocalNumbers.of(language, own: app.phone.own), by: app.voiceMaker({ _ in language }) { self.steppedIn = e.id }) { try await speaker.play(aloud: $0, speed: app.settings.speed) }
            } catch is CancellationError { return } catch { if !Task.isCancelled { fault = Speech.why(error, voice: voice) } else { return } }
            reading = nil
        }
    }
    func stop() { work?.cancel(); work = nil; reading = nil }
}
