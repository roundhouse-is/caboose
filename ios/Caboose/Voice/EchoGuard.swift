import Foundation

/// Decides, for each part the microphone hears, what the server gets, so that its turn detection never takes the answer's own sound for the
/// person. It does not trust that the iPhone cancels its echo: while an answer sounds over the loudspeaker it measures how much of what was
/// played comes back, and lets the microphone through only where it is clearly louder than that. The same rule as `EchoGuard` on Android,
/// held to the `guard` cases of `realtime.json`. Levels are dBFS of one part of 40 ms.
///
/// - A headset: every part goes as it is heard.
/// - Nothing sounded for `delay` parts: every part goes as it is heard.
/// - While the answer sounds, parts wait `run` parts and then go as silence. `run` parts in a row louder than the echo by `marginDb` open
///   the microphone, the waiting ones first, so the server hears the person from their first syllable.
/// - Where the measured echo of an ordinary answer, raised by `marginDb`, is as loud as the person's own measured voice, the two cannot be
///   told apart: nothing opens while the answer sounds, and the person talks in turns, or taps to speak over it.
nonisolated struct EchoGuard {
    private var played: [Double] = [], echo: [Double] = [], refs: [Double] = [], quiet: [Double] = [], voice: [Double] = []
    private var waiting: [Data] = []
    private var loud = 0, calm = 0, open = false
    /// Parts since the answer last sounded.
    private var since = Int.max

    /// The answer's sound may still be in the room: it plays, or played less than `sounding` parts ago.
    var sounding: Bool { since <= Self.soundingParts }
    /// The microphone opened over the answer: the person spoke over it. The server does not stop the answer by itself over the loudspeaker,
    /// see `RealtimeTalk.Config.interrupt`, so the session stops it. Read once.
    mutating func barged() -> Bool { defer { barge = false }; return barge }
    private var barge = false

    /// The echo cannot be told from the person: they talk in turns.
    private(set) var turns = false

    /// The parts to send now for `pcm`: heard ones, or silence of the same length in their place.
    mutating func hear(_ pcm: Data, mic: Double, out: Double, headset: Bool) -> [Data] {
        Self.keep(&played, out, Self.delay + 1)
        let ref = played.max() ?? -100
        let audible = !headset && ref > Self.silentDb
        since = audible ? 0 : since == Int.max ? since : since + 1
        if !audible {
            open = false; loud = 0
            if !headset { learnRoom(mic) }
            return flush(pcm)
        }
        if open {
            let all = flush(pcm)
            if louder(mic, ref) { calm = 0 } else { calm += 1; if calm >= Self.hang { open = false; loud = 0 } }
            return all
        }
        loud = echoDb != nil && !turns && louder(mic, ref) ? loud + 1 : 0
        // Only parts that are not the person's go into the measure of the echo.
        if loud == 0 { Self.keep(&echo, mic - ref, Self.echoParts); Self.keep(&refs, ref, Self.echoParts) }
        turns = judge()
        waiting.append(pcm)
        if loud >= Self.run { open = true; barge = true; calm = 0; loud = 0; return flush(nil) }
        return waiting.count > Self.run ? [Data(count: waiting.removeFirst().count)] : []
    }

    private func louder(_ mic: Double, _ ref: Double) -> Bool {
        guard let e = echoDb else { return false }
        return mic > Self.speechDb && mic - ref > e + Self.marginDb
    }
    /// The echo as measured: the `echoPct` percentile of microphone minus reference. Nil until `learn` parts were measured.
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
