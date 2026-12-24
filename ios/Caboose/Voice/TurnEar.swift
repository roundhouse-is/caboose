import Foundation

/// Finds where the person's words begin and end, for a server that states that it hears no turns. It hears with the `Ear` of the loop, and
/// only what `EchoGuard` says is not the answer's own sound. Such a server takes every sound into the conversation at once and cannot give it
/// back, so nothing at all is sent while nobody speaks. The same rule as `TurnEar` on Android, held to the `ear` cases of `realtime.json`.
///
/// - Words begin once `word` parts are louder than the room with no pause of `Realtime.silenceMs` between them, so a click does not begin
///   them. The parts from `leadParts` before the first of those go first.
/// - Over the answer they begin only where the guard confirms the person. What it let through and then took back is dropped; where the answer
///   ended meanwhile, it goes ahead of words that go on, and begins none by itself.
/// - They end after `Realtime.silenceMs` of quiet, or after `most` parts. Where the room itself became louder, as with a fan that starts, the
///   parts turn out to be no louder than the room: then there was nobody, see `Out.end`.
nonisolated struct TurnEar {
    /// `end`: `real` is false where nobody spoke, or the person muted: no answer is asked for.
    enum Out: Equatable { case start, sound(Data), end(real: Bool) }

    private static let frame = 0.04, silence = Double(Realtime.silenceMs) / 1_000
    /// Loud parts that make a word: 240 ms.
    static let word = 6
    /// Parts before the first loud one that go too, so that a soft first sound is not lost: 200 ms.
    static let leadParts = 5
    /// Parts kept while nobody speaks: 2 s.
    static let kept = 50
    /// The longest words: 60 s, as in the loop.
    static let most = 1_500

    private var ear = Ear(frame: Self.frame)
    /// A level of nil is sound that may be the answer's: it counts for nothing.
    private var lead: [(pcm: Data, level: Double?)] = []
    private var maybe: [Data] = [], levels: [Double] = []
    /// `sure`: the guard confirmed the person, so the room is not asked.
    private var on = false, sure = false

    /// One part of the microphone: `go` is what the guard gave for it, and `db` its level. `sig` is the guard's signal at this part.
    mutating func hear(_ go: [Data], db: Double, whose: EchoGuard.Whose, sig: EchoGuard.Sig?) -> [Out] {
        switch whose {
        case .echo: clear(); return []
        case .maybe:
            if on { return go.map { .sound($0) } }
            maybe += go
            return []
        case .person: break
        }
        let level = pow(10, db / 20)
        if on { return go.map { .sound($0) } + heard(level) }
        if sig == .confirm {
            let all = maybe + go
            clear(); start(confirmed: true)
            return [.start] + all.map { .sound($0) }
        }
        lead += (maybe + go.dropLast()).map { ($0, nil) }
        maybe = []
        guard let pcm = go.last else { return [] }
        ear.hear(level); lead.append((pcm, level))
        if lead.count > Self.kept { lead.removeFirst(lead.count - Self.kept) }
        guard let from = begun else {
            if ear.spoke, ear.quiet >= Self.silence { ear.next() }
            return []
        }
        let all = Array(lead.dropFirst(max(0, from - Self.leadParts)))
        clear(); start(confirmed: false)
        levels = all.compactMap(\.level)
        return [.start] + all.map { .sound($0.pcm) }
    }

    /// The person muted: what they said up to then is dropped.
    mutating func mute() -> [Out] { clear(); return on ? [end(false)] : [] }

    private mutating func start(confirmed: Bool) { on = true; sure = confirmed; levels = []; ear.begin() }
    private mutating func clear() { lead = []; maybe = [] }
    private mutating func end(_ real: Bool) -> Out { on = false; ear.next(); return .end(real: real) }

    private mutating func heard(_ level: Double) -> [Out] {
        ear.hear(level); levels.append(level)
        guard ear.quiet >= Self.silence || levels.count >= Self.most else { return [] }
        return [end(sure || levels.count { $0 > ear.limit } >= Self.word)]
    }

    /// Where in `lead` the sound begins that goes on until now, or nil while too little of it is loud.
    private var begun: Int? {
        var from = lead.count, quiet = 0, loud = 0
        for i in lead.indices.reversed() {
            let l = lead[i].level
            if l.map({ $0 > ear.limit }) ?? true { from = i; quiet = 0; if l != nil { loud += 1 } }
            else { quiet += 1; if quiet * 40 >= Realtime.silenceMs { break } }
        }
        return loud >= Self.word ? from : nil
    }
}
