import Foundation

/// Decides, for each part the microphone hears, what the server gets, so that its turn detection never takes the answer's own sound for the
/// person. It does not trust that the iPhone cancels its echo: while an answer sounds over the loudspeaker it measures how much of what was
/// played comes back, and lets the microphone through only where it is clearly louder than that. The same rule as `EchoGuard` on Android,
/// held to the `guard` cases of `realtime.json`. Levels are dBFS of one part of 40 ms.
///
/// - A headset: every part goes as it is heard.
/// - Nothing sounded for `delay` parts: every part goes as it is heard.
/// - While the answer sounds, parts wait `run` parts and then go as silence. `run` parts in a row louder than the echo by `marginDb`, and
///   louder than the loudest echo of the last second, open the microphone, the waiting ones first, so the server hears the person from their
///   first syllable. That is `.open`: the answer is turned down, not stopped, since a canceller that adapts lets bursts of echo through that a
///   percentile of the echo does not foresee.
/// - `confirm` parts of the opening that stay louder than the bar it opened at are the person: `.confirm`, and the answer stops. An opening
///   that does not get there within `stretchParts`, or falls quiet for `hang`, was echo: `.close`, and for a second the next opening must beat
///   it, so the same burst does not open it again.
/// - Where the measured echo of an ordinary answer, raised by `marginDb`, is as loud as the person's own measured voice, the two cannot be
///   told apart: nothing opens while the answer sounds, and the person talks in turns, or taps to speak over it.
nonisolated struct EchoGuard {
    enum Sig: String { case open, confirm, close }
    /// Whose sound a part is: the person's, or the room's while no answer sounds; not known yet, while the guard is open; or the answer's.
    enum Whose { case person, maybe, echo }
    /// Whose the parts are that `hear` gave last.
    var whose: Whose { since > 0 || person ? .person : open ? .maybe : .echo }
    private var played: [Double] = [], echo: [Double] = [], refs: [Double] = [], quiet: [Double] = [], voice: [Double] = []
    /// Microphone minus reference of the last `peakParts` parts that were not the person, also those of an opening that closed. Those stay
    /// out of `echo`: a voice that stopped too soon to be confirmed must not make the echo look as loud as the person.
    private var recent: [Double] = []
    private var waiting: [Data] = []
    /// Microphone minus reference and reference of the louder parts in a row that have not opened the microphone yet.
    private var run: [(Double, Double)] = []
    /// The parts of an opening that is not known to be the person yet, how many were louder than `bar`, the bar it opened at.
    private var stretch: [(Double, Double)] = [], stretchLoud = 0, bar = 0.0
    private var calm = 0, open = false, person = false
    private var sig: Sig?
    /// Parts since the answer last sounded.
    private var since = Int.max

    /// The answer's sound may still be in the room: it plays, or played less than `sounding` parts ago.
    var sounding: Bool { since <= Self.soundingParts }
    /// What the guard decided at the last part, read once. The server does not stop the answer by itself over the loudspeaker, see
    /// `RealtimeTalk.Config.interrupt`, so the session turns it down on `.open`, stops it on `.confirm` and turns it up on `.close`.
    mutating func signal() -> Sig? { defer { sig = nil }; return sig }

    /// The echo cannot be told from the person: they talk in turns.
    private(set) var turns = false
    /// Numbers of the newest answer for the debug log, never sound.
    private(set) var note = GuardNote()

    /// The parts to send now for `pcm`: heard ones, or silence of the same length in their place.
    mutating func hear(_ pcm: Data, mic: Double, out: Double, headset: Bool) -> [Data] {
        Self.keep(&played, out, Self.delay + 1)
        let ref = played.max() ?? -100
        let audible = !headset && ref > Self.silentDb
        since = audible ? 0 : since == Int.max ? since : since + 1
        note.parts += 1
        if !audible {
            if open, !person { close() }
            open = false; person = false; run = []
            if !headset { learnRoom(mic) }
            return flush(pcm)
        }
        let rel = mic - ref
        if open {
            let loud = mic > Self.speechDb && rel > bar
            calm = loud ? 0 : calm + 1
            if person { if calm >= Self.hang { open = false; person = false } }
            else {
                stretch.append((rel, ref)); if loud { stretchLoud += 1 }
                if stretchLoud >= Self.confirm { person = true; stretch = []; sig = .confirm; note.confirm = note.parts }
                else if stretch.count >= Self.stretchParts || calm >= Self.hang { close() }
            }
            return flush(pcm)
        }
        let b = barNow
        if let b, !turns, mic > Self.speechDb, rel > b { run.append((rel, ref)) }
        // A run too short to open was a loud bit of the answer: it counts as echo, so a burst does not open it next time.
        else { run.forEach { measure($0) }; run = []; measure((rel, ref)) }
        turns = judge()
        waiting.append(pcm)
        if run.count >= Self.run, let b {
            open = true; person = false; calm = 0; bar = b; stretch = run; stretchLoud = run.count; run = []
            sig = .open; note.opens.append(note.parts); note.bars.append(bar)
            return flush(nil)
        }
        return waiting.count > Self.run ? [Data(count: waiting.removeFirst().count)] : []
    }

    /// An opening that was not the person ends: what it heard is a floor for the next one, see `recent`.
    private mutating func close() {
        for p in stretch { Self.keep(&recent, p.0, Self.peakParts) }
        stretch = []; stretchLoud = 0; open = false; sig = .close; note.closes.append(note.parts)
    }
    private mutating func measure(_ p: (Double, Double)) { Self.keep(&echo, p.0, Self.echoParts); Self.keep(&refs, p.1, Self.echoParts); Self.keep(&recent, p.0, Self.peakParts) }
    /// What a part must beat to be the person: the echo as measured, the `echoPct` percentile of microphone minus reference, raised by
    /// `marginDb`, and the loudest echo of the last `peakParts`. Nil until `learn` parts were measured.
    private var barNow: Double? { echoDb.map { max($0 + Self.marginDb, recent.max() ?? $0) } }
    private var echoDb: Double? { echo.count < Self.learn ? nil : Self.pct(echo, Self.echoPct) }
    /// Turns where the echo of an ordinary part of an answer, with the margin, reaches the person's ordinary voice.
    private func judge() -> Bool {
        guard let e = echoDb, voice.count >= Self.learn else { return false }
        return Self.pct(refs, 0.5) + e + Self.marginDb >= Self.pct(voice, 0.5)
    }
    private mutating func learnRoom(_ mic: Double) {
        Self.keep(&quiet, mic, Self.roomParts)
        if quiet.count >= Self.learn, mic > Self.pct(quiet, 0.1) + Self.voiceOverRoomDb { Self.keep(&voice, mic, Self.roomParts) }
    }
    private mutating func flush(_ pcm: Data?) -> [Data] {
        let all = waiting + (pcm.map { [$0] } ?? [])
        waiting = []
        return all
    }
    private static func keep(_ q: inout [Double], _ v: Double, _ n: Int) { q.append(v); if q.count > n { q.removeFirst(q.count - n) } }
    private static func pct(_ q: [Double], _ p: Double) -> Double { let s = q.sorted(); return s[Int(Double(s.count - 1) * p)] }

    /// The numbers of the guard from here on, for a debug log line.
    mutating func begin() { note.reset(echo: echoDb, bar: barNow) }
    func numbers() -> String { note.line(echo: echoDb, peak: recent.max()) }

    /// How late the echo of a played part reaches the microphone, in parts: 400 ms, for the output's latency, the microphone's buffer and the
    /// room. The echo is compared with the loudest part played within it.
    static let delay = 10
    /// After the answer sounded, words that start within 2 s may be its echo: the server hears them, decides, and tells the phone.
    static let soundingParts = 50
    /// Below this nothing sounds.
    static let silentDb = -70.0
    /// The person's voice is louder than this: room noise never opens the microphone.
    static let speechDb = -55.0
    /// How much louder than the echo the microphone must be to be the person: 10 dB, about twice as loud to the ear.
    static let marginDb = 10.0
    /// The echo is high in what it measured, so that a loud word of the answer is not taken for the person.
    static let echoPct = 0.9
    /// Parts measured before anything is judged: 400 ms.
    static let learn = 10
    /// Louder parts in a row that open the microphone: 120 ms, so a click or a loud syllable of the answer does not.
    static let run = 3
    /// Louder parts of an opening that make it the person, and stop the answer: 600 ms, three syllables or more of a clear voice. The owner's
    /// echoes were written down as one to three short words, under a second of speech, and an echo that leaks in bursts is louder only in
    /// parts of it; a voice that speaks over an answer is louder nearly all the time.
    static let confirm = 15
    /// An opening that is not the person within 1 s is echo.
    static let stretchParts = 25
    /// The loudest echo of the last second is a floor for the bar: bursts the percentile does not see.
    static let peakParts = 25
    /// How much the answer is turned down while the guard is open and the person is not confirmed: to a third, about 10 dB.
    static let duck: Float = 1.0 / 3
    /// Parts at the echo's level that close the microphone again while the answer still sounds: 600 ms.
    static let hang = 15
    /// The last 3 s of echo, and the last 10 s of the room and of the voice.
    static let echoParts = 75, roomParts = 250
    /// A part this much above the room's floor is the person speaking.
    static let voiceOverRoomDb = 15.0

    /// dBFS of 16-bit PCM, -100 for silence.
    static func db(_ pcm: Data) -> Double {
        let n = pcm.count / 2
        guard n > 0 else { return -100 }
        var sum = 0.0
        pcm.withUnsafeBytes { raw in for i in 0..<n { let s = Double(Int16(littleEndian: raw.loadUnaligned(fromByteOffset: i * 2, as: Int16.self))); sum += s * s } }
        guard sum > 0 else { return -100 }
        return max(-100, 20 * log10((sum / Double(n)).squareRoot() / 32_768))
    }
}

/// What the guard did over one answer, in numbers only: part counts since it began, and levels in dB.
nonisolated struct GuardNote {
    var parts = 0, opens: [Int] = [], bars: [Double] = [], closes: [Int] = [], confirm = -1
    private var start = 0, echoAt: Double?, barAt: Double?
    mutating func reset(echo: Double?, bar: Double?) { start = parts; opens = []; bars = []; closes = []; confirm = -1; echoAt = echo; barAt = bar }
    /// Ms since the answer began.
    var ms: Int { (parts - start) * 40 }
    func line(echo: Double?, peak: Double?) -> String {
        func at(_ l: [Int]) -> String { l.isEmpty ? "-" : l.map { String(($0 - start) * 40) }.joined(separator: ",") }
        func db(_ v: Double?) -> String { v.map { String(format: "%.1f", $0) } ?? "-" }
        return "ms=\(ms) echo=\(db(echoAt))>\(db(echo)) peak=\(db(peak)) bar=\(db(barAt)) opens=\(opens.count)@\(at(opens)) "
            + "bars=\(bars.isEmpty ? "-" : bars.map { db($0) }.joined(separator: ",")) confirm=\(confirm < 0 ? "-" : at([confirm])) closes=\(at(closes))"
    }
}
