import Foundation

/// What words heard while a card asks are for it. `named` is a yes that says itself what is to be done, such as "send it". `late`: the
/// server did not judge them in time.
nonisolated enum SpokenReply: String, CaseIterable, Sendable { case yes, named, no, change, other, unclear, nothing, late }

/// A card that asks, for the voice. `say`: its own facts and the question. `short`: the question alone, in the app's own words. `name`: what it
/// is about. `read`: a long text that is only read aloud after a yes to that. Without `voice` only the eyes can answer it, such as a password.
/// `light`: a yes can be taken back on the card and reaches nobody else, so one check of the answer is enough.
nonisolated struct AskedCard: Equatable, Sendable {
    var id: String, version: Int, say: String, short: String, name: String
    var read = "", voice = true, light = false
}

/// The rule for a spoken yes in Live, as a pure state machine. Both apps run the same cases, `spoken-ask.json`. One card is asked at a time. A
/// yes counts only for the question asked last, after it was spoken whole, with nothing else said since, and for the card as it is at that
/// moment. The voice model has no part in it: it can neither give these inputs nor see these outputs. See docs/architecture/spoken-asks.md.
nonisolated struct SpokenAsk {
    enum Input: Equatable {
        case ask(AskedCard)
        /// The words of `say` with this number were heard to their end.
        case said(Int)
        /// Somebody began to speak, or ended. `heard` follows an end, empty when it was no words.
        case speaks(Bool)
        /// `over`: they began while the app still spoke. `after`: from the end of its words to the beginning of these. `more`: somebody still speaks, so nothing is settled yet.
        case heard(String, over: Bool, after: Duration, more: Bool = false)
        case judged(Int, SpokenReply)
        /// The card has other values now, by voice or by hand. Its `say` names only what changed.
        case changed(AskedCard)
        case unchanged(String)
        /// The card was answered or ended some other way.
        case done(String)
        /// The answer to an `aside` was spoken.
        case asideOver
        /// The connection is gone, or a phone call has the microphone.
        case lost, back
    }
    enum Effect: Equatable {
        /// Speak the text, in place of what is still spoken.
        case say(Int, String)
        /// What are `words` as an answer to `asked`? `asked` is never a text of the card: that can be somebody else's. `light`: one check is enough.
        case judge(Int, asked: String, words: String, light: Bool)
        /// The person said yes to this version of the card, and to no other.
        case allow(String, Int)
        case deny(String)
        case change(String, Int, String)
        /// Words that are no answer to a card: a request of their own.
        case aside(String)
    }

    static let readIt = "Shall I read it to you?", mean = "Do you mean", notChanged = "I could not change that.", waits = "still waits."
    static let unsure = "I am not sure what you mean. The button on the card works too."
    static let late = "I could not check that, so nothing was done. Say it again, or tap the button."

    private var queue: [AskedCard] = []
    /// The card that is asked now.
    private(set) var asking: AskedCard?
    /// Counts what was spoken. `whole`: the newest was heard to its end. `spoken`: its words.
    private var ticket = 0, whole = false, spoken = ""
    /// The question is still whether to read the text aloud.
    private var reads = false
    /// Something else was said since the question, so a bare yes may be for that.
    private var strayed = false
    /// How many times an unclear answer was told: with the question once more, then with the way out, then no more.
    private var again = 0
    /// Counts the judgements. `words` wait for the newest, `early`: a part of them began before the question was out.
    private var judge = 0, words = "", early = false, late = false
    /// A judgement of the newest words that waits until the person has stopped speaking.
    private var speaking = false, held: SpokenReply?
    /// The card is being changed: no yes fits it until that is over.
    private var changing = false
    private var lost = false

    /// Answers to the card are listened for.
    var hears: Bool { asking?.voice == true && !lost }

    mutating func step(_ input: Input) -> [Effect] {
        var out: [Effect] = []
        switch input {
        case .ask(let c): queue.append(c); next(&out)
        case .said(let t): if t == ticket, !spoken.isEmpty { whole = true }
        case .speaks(let on): speaking = on
        case .heard(let w, let over, let after, let more): speaking = more; heard(w, over, after, &out)
        case .judged(let of, let reply): if of == judge, !words.isEmpty { if speaking { held = reply } else { judged(reply, &out) } }
        case .changed(let c):
            if c.id == asking?.id { asking = c; reads = !c.read.isEmpty; changing = false; forget(); again = 0; if !lost { say(c.say, &out) } }
            else { queue = queue.map { $0.id == c.id ? c : $0 } }
        case .unchanged(let id): if id == asking?.id, changing { changing = false; forget(); if !lost { say("\(Self.notChanged) \(question)", &out) } }
        case .done(let id): queue.removeAll { $0.id == id }; if id == asking?.id { end(&out) }
        case .asideOver: if let c = asking, !lost { let was = strayed; say("\(c.name.prefix(1).uppercased())\(c.name.dropFirst()) \(Self.waits)", &out); strayed = was }
        case .lost: lost = true; whole = false; spoken = ""; speaking = false; forget()
        case .back: if lost { lost = false; if let c = asking { ask(c, &out) } else { next(&out) } }
        }
        return out
    }

    private var question: String { asking.map { reads ? Self.readIt : $0.short } ?? "" }
    private mutating func say(_ text: String, _ out: inout [Effect]) { ticket += 1; whole = false; strayed = false; spoken = text; out.append(.say(ticket, text)) }
    /// What was heard so far is judged for nothing any more.
    private mutating func forget() { words = ""; early = false; late = false; held = nil }
    private mutating func ask(_ c: AskedCard, _ out: inout [Effect]) { reads = !c.read.isEmpty; again = 0; changing = false; say(c.say, &out) }
    private mutating func next(_ out: inout [Effect]) {
        guard asking == nil, !lost, !queue.isEmpty else { return }
        let c = queue.removeFirst(); asking = c; ask(c, &out)
    }
    private mutating func end(_ out: inout [Effect]) { asking = nil; forget(); spoken = ""; whole = false; next(&out) }

    private mutating func heard(_ w: String, _ over: Bool, _ after: Duration, _ out: inout [Effect]) {
        if lost { return }
        let said = w.trimmingCharacters(in: .whitespacesAndNewlines)
        // The app hears itself: the words of the card are no answer to it, whatever they say.
        if said.isEmpty || echo(said, over, after) { if !speaking, let r = held { held = nil; judged(r, &out) }; return }
        guard asking?.voice == true else { out.append(.aside(said)); return }
        held = nil
        words = words.isEmpty ? said : "\(words) \(said)"
        if over || !whole { early = true }
        if after > Realtime.answerTime { late = true }
        judge += 1; out.append(.judge(judge, asked: question, words: words, light: asking?.light == true || reads))
    }

    /// Only near the app's own words: later, "send it" is the person who takes up the question.
    private func echo(_ said: String, _ over: Bool, _ after: Duration) -> Bool {
        if spoken.isEmpty || !over && after > Realtime.echoTime { return false }
        let p = Realtime.letters(said)
        return Realtime.repeats(said, said: spoken, after: after) || p.count >= Realtime.echoLetters && String(Realtime.letters(spoken)).contains(String(p))
            || Realtime.closeness(said, said: spoken, at: spoken.count) >= Realtime.echoSimilar
    }

    private mutating func judged(_ reply: SpokenReply, _ out: inout [Effect]) {
        guard let c = asking else { return }
        let said = words, soon = early || !whole, stale = strayed || late
        words = ""; early = false; late = false
        // Its values are about to be others.
        if changing, reply != .no { if reply == .other { out.append(.aside(said)) }; return }
        switch reply {
        case .yes, .named:
            if soon { say(question, &out) }
            else if stale, reply == .yes { say("\(Self.mean) \(c.name)?", &out) }
            else if reads { reads = false; again = 0; say("\(c.read) \(c.short)", &out) }
            else { out.append(.allow(c.id, c.version)); end(&out) }
        case .no: if reads { reads = false; again = 0; say(c.short, &out) } else { out.append(.deny(c.id)); end(&out) }
        case .change: changing = true; out.append(.change(c.id, c.version, said))
        case .other: strayed = true; out.append(.aside(said))
        case .nothing: strayed = true
        case .unclear:
            again += 1
            if again == 1 { say(question, &out) } else if again == 2 { say(Self.unsure, &out); strayed = stale }
        // The person hears each time that nothing was done. A question that was not out is asked first.
        case .late: if soon { say(question, &out) } else { say(Self.late, &out); strayed = stale }
        }
    }
}
