import AVFoundation

/// Where the words of `read_out` come from: a web address, a file or document of the chat, or the newest answer.
nonisolated enum ReadSource: Equatable {
    case web(String), file(String), answer

    static let answerWord = "answer"
    /// Nil when nothing was named.
    static func of(_ said: String) -> ReadSource? {
        let t = said.trimmingCharacters(in: .whitespacesAndNewlines), low = t.lowercased()
        guard !t.isEmpty else { return nil }
        if low.range(of: #"^(the |your |my )?(last |newest |previous )?answer$"#, options: .regularExpression) != nil { return .answer }
        if low.hasPrefix("http://") || low.hasPrefix("https://") { return .web(t) }
        if low.hasPrefix("www."), !t.contains(" ") { return .web("https://" + t) }
        return .file(t)
    }
}

/// The words of `read_out` and of the card that it shows.
nonisolated enum ReadOut {
    static let name = "read_out"
    static let description = "Read a web page, a file or document in this chat, or your last answer out loud to the user, and keep it as audio in the chat. Use it when the user wants to hear something, such as read this out, read it to me, or I want to listen to it. It starts playing at once and shows a player, so write none of its words yourself."
    static let source = "What to read: a full web address, the name of a file or document in this chat, or answer for your last answer"

    /// Words a minute of speech, to tell the model about how long it is.
    private static let pace = 150
    /// What the model is told, so that it does not write the text out as well. `chars` are those of the words, as Android counts them.
    static func playing(_ title: String, chars: Int) -> String {
        let n = max(1, chars / 6 / pace)
        return "Playing to the user now: \"\(title.replacingOccurrences(of: "\"", with: "'"))\", about \(n) minute\(n == 1 ? "" : "s"). A player is in the chat. Do not write out or summarise its text; one short line is enough."
    }
    /// A length as a player shows it, such as 2:10 or 1:02:03.
    static func length(_ s: Double) -> String {
        let all = max(0, Int(s.rounded(.down))), h = all / 3600, m = all / 60 % 60, sec = all % 60
        return h > 0 ? String(format: "%d:%02d:%02d", h, m, sec) : String(format: "%d:%02d", m, sec)
    }
    /// The line under the title of a card.
    static func line(_ seconds: Double, making: Bool) -> String { making ? "Making audio · \(length(seconds)) so far" : length(seconds) }

    static let failed = "Could not make audio."
    static let missing = "Audio no longer stored."
    static let again = "Make it again"
    // The words of Android, after "Error: ".
    static let unnamed = ToolFault("say what to read: a web address, the name of a file, or answer.")
    static let noVoice = ToolFault("neither the server nor this phone has a voice.")
    static func nothing(in title: String) -> ToolFault { ToolFault("there is nothing to read aloud in \(title).") }
    static let noAnswer = ToolFault("There is no answer in this chat to read.")
    /// The title of an answer is its first line, as it is said.
    static func title(ofAnswer text: String) -> String { title(Speakable.of(text).split(separator: "\n").first.map(String.init) ?? "", or: "Answer") }
    static func title(_ t: String, or other: String) -> String {
        let one = t.replacingOccurrences(of: #"\s+"#, with: " ", options: .regularExpression).trimmingCharacters(in: .whitespaces)
        guard !one.isEmpty else { return other }
        return one.count > 80 ? String(one.prefix(79)).trimmingCharacters(in: .whitespaces) + "…" : one
    }
}

/// A read of a page that failed, with the plain reason a person sees and the card that a read step shows.
nonisolated struct ReadPageFault: Error, Told {
    let url: String
    let status: Int
    let detail: String
    var card: ReadPageCard { ReadPageCard.failed(url, status: status, detail: detail) }
    var errorDescription: String? { card.reason }
    /// The model still gets the warning that search results are not this page.
    var said: String { WebPages.couldNot(url, why: detail) }
}

/// The words of `clip_make`, those of the Android app.
nonisolated enum Clip {
    static let name = "clip_make"
    static let most = 2_000
    static let description = "Make an audio clip that speaks a text aloud. The clip is shown to the user, who can play and share it. Use it only when the user asks for audio or a clip of words you write. To read out a page, a file or an earlier answer, use \(ReadOut.name)."
    static let text = "The exact words to speak, at most \(most) characters"
    static func check(_ text: String) throws {
        if text.isEmpty { throw ToolFault("give the words to speak.") }
        if text.count > most { throw ToolFault("that is \(text.count) characters. One clip takes at most \(most). Shorten it or make several clips.") }
    }
    static func made(whole: Bool) -> String { whole ? "The clip is made and shown to the user." : "The clip is made and shown to the user, but a part of the text could not be read and is missing." }
    static let noModel = ToolFault("no model for speech is chosen in Settings.")
}

/// The card of a sound in a chat, kept as JSON in the text of its entry. It is no part of what the model reads.
nonisolated struct AudioNote: Codable, Equatable {
    var title: String
    /// What it was read from, as `read_out` was given it. Empty for a clip, whose words are in `words`.
    var source = ""
    var words = ""
    /// The answer that `answer` meant, so that it is read again and not a newer one.
    var answer: UUID?
    /// The name of its file, see `AudioFiles`.
    var file = ""
    /// How long the file is, or was when the app last saw it grow.
    var seconds = 0.0
    /// Nothing could be made.
    var failed = false
    /// What the read-out card says about the pictures of a page, once.
    var pictures: String? = nil

    init(title: String, source: String = "", words: String = "", answer: UUID? = nil, pictures: String? = nil) { self.title = title; self.source = source; self.words = words; self.answer = answer; self.pictures = pictures }
    init?(_ text: String) {
        guard let n = try? JSONDecoder().decode(AudioNote.self, from: Data(text.utf8)) else { return nil }
        self = n
    }
    var text: String { (try? JSONEncoder().encode(self)).map { String(decoding: $0, as: UTF8.self) } ?? "" }
    var clip: Bool { source.isEmpty }
    /// What it says for a search and a backup.
    var shown: String { clip ? words : title }
}

/// 16-bit little-endian mono sound.
nonisolated enum Pcm {
    /// `pcm` at another rate, by straight lines between samples. Speech has little above 4 kHz, so this is enough for it.
    static func resample(_ pcm: Data, from: Double, to: Double) -> Data {
        guard from != to, from > 0, to > 0, pcm.count >= 4 else { return pcm }
        let n = pcm.count / 2, m = max(1, Int(Double(n) * to / from))
        let samples: [Int16] = pcm.withUnsafeBytes { raw in (0..<n).map { Int16(littleEndian: raw.loadUnaligned(fromByteOffset: $0 * 2, as: Int16.self)) } }
        var out = [Int16](repeating: 0, count: m)
        for j in 0..<m {
            let x = Double(j) * from / to, i = min(Int(x), n - 1), f = x - Double(i)
            let v = Double(samples[i]) * (1 - f) + Double(samples[min(i + 1, n - 1)]) * f
            out[j] = Int16(max(-32_768, min(32_767, v.rounded())))
        }
        return out.withUnsafeBytes { Data($0) }
    }
}

/// A WAV file of 16-bit mono sound that grows part by part. The header is written again after each part, so a file that is cut off at any
/// moment is a whole file, only shorter. Every part takes the rate of the first one.
nonisolated final class GrowingWave {
    static let header = 44
    let url: URL
    private(set) var rate = 0.0
    /// Bytes of sound so far, without the header.
    private(set) var bytes = 0
    var seconds: Double { rate > 0 ? Double(bytes / 2) / rate : 0 }

    init(_ url: URL) throws {
        self.url = url
        try FileManager.default.createDirectory(at: url.deletingLastPathComponent(), withIntermediateDirectories: true)
        try Data().write(to: url)
    }

    func add(_ s: Sound) throws {
        guard s.rate > 0 else { return }
        if rate == 0 { rate = s.rate }
        var pcm = Pcm.resample(s.pcm, from: s.rate, to: rate)
        if pcm.count % 2 == 1 { pcm.removeLast() }
        guard !pcm.isEmpty else { return }
        let f = try FileHandle(forWritingTo: url)
        defer { try? f.close() }
        try f.seek(toOffset: UInt64(Self.header + bytes)); try f.write(contentsOf: pcm)
        bytes += pcm.count
        try f.seek(toOffset: 0); try f.write(contentsOf: Self.head(rate, bytes))
    }

    static func head(_ rate: Double, _ bytes: Int) -> Data { Wave.wav(Data(), rate: rate).replacing(4, UInt32(36 + bytes)).replacing(40, UInt32(bytes)) }

    /// How long a file is, from its header.
    static func seconds(_ url: URL) -> Double? {
        guard let f = try? FileHandle(forReadingFrom: url) else { return nil }
        defer { try? f.close() }
        guard let h = try? f.read(upToCount: header), h.count == header else { return 0 }
        let rate = h.word(24), size = h.word(40)
        return rate > 0 ? Double(size / 2) / Double(rate) : 0
    }
}

private nonisolated extension Data {
    func replacing(_ at: Int, _ v: UInt32) -> Data {
        var d = self
        Swift.withUnsafeBytes(of: v.littleEndian) { d.replaceSubrange(at..<(at + 4), with: $0) }
        return d
    }
    func word(_ at: Int) -> Int { Int(self[at]) | Int(self[at + 1]) << 8 | Int(self[at + 2]) << 16 | Int(self[at + 3]) << 24 }
}

/// Where the sound of a chat is kept: in the caches folder, which no backup takes and iOS may empty, so a missing file is a normal state. A
/// temporary chat keeps it in its own folder, which goes with it. The limits are those of Android.
nonisolated enum AudioFiles {
    static let most = 200 * 1024 * 1024
    static let age = 14.0 * 86_400
    static let saved = URL.cachesDirectory.appending(path: "audio")

    struct Kept: Equatable { let name: String, size: Int, changed: Date }
    /// The files to delete: those older than the age limit, then the oldest until the folder fits.
    static func evict(_ files: [Kept], now: Date, most: Int = most, age: TimeInterval = age) -> [String] {
        let old = files.filter { now.timeIntervalSince($0.changed) > age }
        var total = files.filter { !old.contains($0) }.reduce(0) { $0 + $1.size }, over: [Kept] = []
        for f in files.filter({ !old.contains($0) }).sorted(by: { $0.changed < $1.changed }) {
            if total <= most { break }
            over.append(f); total -= f.size
        }
        return (old + over).map(\.name)
    }
    /// Enough for a voice: about 240 KB a minute, a twelfth of the WAV of 24 kHz.
    static let bits = 32_000
    /// `wav` as AAC in an m4a file, in its own rate. The whole file is read in pieces, so a long one does not fill the memory.
    @concurrent static func compress(_ wav: URL, to out: URL) async throws {
        try? FileManager.default.removeItem(at: out)
        let input = try AVAudioFile(forReading: wav), format = input.processingFormat
        guard let piece = AVAudioPCMBuffer(pcmFormat: format, frameCapacity: 1 << 15) else { throw CocoaError(.fileWriteUnknown) }
        let settings: [String: Any] = [AVFormatIDKey: kAudioFormatMPEG4AAC, AVSampleRateKey: input.fileFormat.sampleRate, AVNumberOfChannelsKey: 1, AVEncoderBitRateKey: bits, AVEncoderBitRateStrategyKey: AVAudioBitRateStrategy_Constant]
        // The file is whole once the writer is gone, so it lives only in here.
        do {
            let output = try AVAudioFile(forWriting: out, settings: settings, commonFormat: format.commonFormat, interleaved: format.isInterleaved)
            while input.framePosition < input.length {
                try input.read(into: piece)
                if piece.frameLength == 0 { break }
                try output.write(from: piece)
                try Task.checkCancellation()
            }
        }
    }

    static func trim(_ folder: URL = saved, now: Date = .now, keep: Set<String> = []) {
        let keys: [URLResourceKey] = [.fileSizeKey, .contentModificationDateKey]
        let all = (try? FileManager.default.contentsOfDirectory(at: folder, includingPropertiesForKeys: keys)) ?? []
        let kept = all.compactMap { u -> Kept? in
            guard let v = try? u.resourceValues(forKeys: Set(keys)) else { return nil }
            return Kept(name: u.lastPathComponent, size: v.fileSize ?? 0, changed: v.contentModificationDate ?? now)
        }
        for name in evict(kept, now: now) where !keep.contains(name) { try? FileManager.default.removeItem(at: folder.appending(path: name)) }
    }
}
