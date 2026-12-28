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
///
/// `soft`: it hears only for words during a look-up, for a server that hears the turns. That server's ear is finer than the loop's, and a
/// quiet noise asks for no answer there, see `RealtimeMeant`, so a quiet voice counts too.
nonisolated struct TurnEar {
    /// `end`: `real` is false where nobody spoke, or the person muted: no answer is asked for.
    enum Out: Equatable { case start, sound(Data), end(real: Bool) }

    private static let frame = 0.04, silence = Double(Realtime.silenceMs) / 1_000
    /// The least level of a quiet voice, -44 dBFS. The loop's is -34.
    static let soft = 0.006
    /// Loud parts that make a word: 240 ms.
    static let word = 6
    /// Parts before the first loud one that go too, so that a soft first sound is not lost: 200 ms.
    static let leadParts = 5
    /// Parts kept while nobody speaks: 2 s.
    static let kept = 50
    /// The longest words: 60 s, as in the loop.
    static let most = 1_500

    private var ear: Ear
    init(soft: Bool = false) { ear = soft ? Ear(frame: Self.frame, floor: Self.soft) : Ear(frame: Self.frame) }
    /// A level of nil is sound that may be the answer's: it counts for nothing.
    private var lead: [(pcm: Data, level: Double?)] = []
    private var maybe: [Data] = [], levels: [Double] = []
    /// `sure`: the guard confirmed the person, so the room is not asked.
    private var on = false, sure = false
    /// Something loud was heard that may become words.
    private(set) var stirs = false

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
        let (from, loud) = begun
        stirs = loud > 0
        guard loud >= Self.word else {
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
    private mutating func clear() { lead = []; maybe = []; stirs = false }
    private mutating func end(_ real: Bool) -> Out { on = false; ear.next(); return .end(real: real) }

    private mutating func heard(_ level: Double) -> [Out] {
        ear.hear(level); levels.append(level)
        guard ear.quiet >= Self.silence || levels.count >= Self.most else { return [] }
        return [end(sure || levels.count { $0 > ear.limit } >= Self.word)]
    }

    /// Where in `lead` the sound begins that goes on until now, and how many of its parts are loud.
    private var begun: (from: Int, loud: Int) {
        var from = lead.count, quiet = 0, loud = 0
        for i in lead.indices.reversed() {
            let l = lead[i].level
            if l.map({ $0 > ear.limit }) ?? true { from = i; quiet = 0; if l != nil { loud += 1 } }
            else { quiet += 1; if quiet * 40 >= Realtime.silenceMs { break } }
        }
        return (from, loud)
    }
}

/// Where the server hears the turns, the microphone goes to it as it is heard, but not while the talk holds the person's words, see
/// `RealtimeTalk.holds`. Words go one way from their first loud part to their end, also when a look-up begins or ends in them: a server that
/// got only the first syllable would take it for speech, stop the answer and wait for the rest.
nonisolated struct HoldEar {
    /// `stir`: something loud goes on that may become words.
    private var words = false, stir = false, held = false

    /// Whether this part of the microphone, for which `TurnEar` gave `heard`, stays on the iPhone. `stirs` is that of the ear.
    mutating func keeps(_ heard: [TurnEar.Out], holds: Bool, stirs: Bool) -> Bool {
        let begins = heard.contains(.start)
        if !words, !stir, stirs || begins { held = holds }
        if begins { words = true }
        stir = stirs
        let keep = words || stir ? held : holds
        if heard.contains(where: { if case .end = $0 { true } else { false } }) { words = false }
        return keep
    }
}

/// Notices a server that stopped without a word: it heard speech begin, got `Realtime.goneMs` of quiet since, and said nothing at all. Its
/// socket stays open, so without this Live would listen for ever, and the session would keep its place on the server.
nonisolated struct GoneEar {
    private var ms = 0, seen = 0

    /// One part of the microphone. `listens`: the server has not found the end of the words. `events`: how many it sent so far. `quiet`:
    /// nobody speaks in this part, and it went to the server.
    mutating func hear(listens: Bool, events: Int, quiet: Bool) -> Bool {
        if !listens || events != seen { seen = events; ms = 0 }
        if listens, quiet { ms += 40 }
        return ms > Realtime.goneMs
    }
}

/// Sends sound that was kept during a look-up no faster than a server can take it. A minute of a television came at once, and the voice model
/// of the server stopped for everybody. A sentence or two goes at once, so an answer to them does not wait.
nonisolated struct KeptPace {
    private var ahead = 0.0, last = 0.0

    /// How many seconds a kept part of `seconds` waits when its turn comes at `now`.
    mutating func wait(_ seconds: Double, at now: Double) -> Double {
        ahead = max(0, ahead - (now - last) * Realtime.faster) + seconds; last = now
        return max(0, ahead - Realtime.atOnce) / Realtime.faster
    }
}
