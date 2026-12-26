import Foundation

/// Cuts a text of any length into parts that a speech model can take. Positions are in UTF-16, as in `NSString`.
/// Why there are limits, and where the numbers come from, is in docs/architecture/speech.md.
nonisolated enum Speech {
    /// Speech for a part is made in one request, so the first is short to be heard soon. Sizes are in `cost`.
    static let first = 120, part = 1_200
    /// The most between two marks that a voice can breathe at. Models cap this in tokens, and 160 is below the 215 English letters measured.
    static let stretch = 160
    /// A part plays several times longer than it takes to make, so the next one may be this much larger.
    private static let growth = 3

    /// How much a speech model has to take in, with an English letter as 1. Digits and other scripts cost it more.
    static func cost(_ text: String) -> Int { text.unicodeScalars.reduce(0) { $0 + cost($1) } }
    private static func cost(_ c: Unicode.Scalar) -> Int {
        let v = c.value, kind = c.properties.generalCategory
        if kind == .decimalNumber || c.properties.isIdeographic || (0x3040...0x30FF).contains(v) || (0xAC00...0xD7AF).contains(v) { return 5 }
        if v < 0x80 || c.properties.isWhitespace { return 1 }
        if v < 0x250 { return 2 }
        if v >= 0x1F000 { return 5 }
        return isLetter(kind) || kind == .nonspacingMark || kind == .spacingMark ? 3 : 1
    }
    private static func isLetter(_ k: Unicode.GeneralCategory) -> Bool { [.uppercaseLetter, .lowercaseLetter, .titlecaseLetter, .modifierLetter, .otherLetter].contains(k) }

    /// The index up to which `text` costs at most `max`.
    private static func reach(_ text: String, _ max: Int) -> Int {
        var n = 0, at = 0
        for c in text.unicodeScalars { n += cost(c); if n > max { return at }; at += c.utf16.count }
        return at
    }
    /// Never inside a letter: not through a surrogate pair, and not between a letter and its marks.
    private static func letterEnd(_ text: NSString, _ at: Int) -> Int {
        guard at < text.length else { return text.length }
        let r = text.rangeOfComposedCharacterSequence(at: at)
        return r.location > 0 ? r.location : NSMaxRange(r)
    }
    private static func trim(_ s: String) -> String { s.trimmingCharacters(in: .whitespacesAndNewlines) }

    private static func rule(_ p: String) -> NSRegularExpression { try! NSRegularExpression(pattern: p) }
    private static func all(_ r: NSRegularExpression, _ s: String) -> [NSRange] { r.matches(in: s, range: NSRange(location: 0, length: (s as NSString).length)).map(\.range) }

    // Not after "1.", which starts a list item.
    private static let sentenceEnd = rule(#"(?<!(?:^|\s)\d{1,3})[.!?\u2026]+["')\]]*\s|[\u3002\uFF01\uFF1F]["')\]\u300D\u300F]*"#)
    private static let clauseEnd = rule(#"[,;:]["')\]]*\s|[\uFF0C\u3001\uFF1B\uFF1A]|\u2014"#)
    private static let spaces = rule(#"\s+"#)

    /// Parts that grow from `first` to `max`, cut at the last line, sentence, clause or word that fits. Nothing is left out.
    static func parts(_ text: String, max most: Int = part, first: Int? = nil) -> [String] {
        let first = first ?? min(Speech.first, most)
        var out: [String] = [], rest = trim(text), size = first
        while !rest.isEmpty {
            let whole = rest as NSString
            var head = whole.substring(to: reach(rest, size))
            func cut() -> Int { (head as NSString).length == whole.length ? whole.length : natural(head) }
            var at = cut()
            // A little more wait is better than a first part that stops in the middle of a clause.
            if at == 0, out.isEmpty, size < most { head = whole.substring(to: reach(rest, min(size * 2, most))); at = cut() }
            if at == 0 { at = all(spaces, head).last.map(NSMaxRange) ?? 0 }
            if at <= 0 { at = letterEnd(whole, max((head as NSString).length, 1)) }
            let piece = trim(whole.substring(to: at))
            out.append(piece); rest = trim(whole.substring(from: at))
            size = min(most, max(first, cost(piece) * growth))
        }
        return out
    }
    private static func natural(_ head: String) -> Int {
        let h = head as NSString, line = h.range(of: "\n", options: .backwards)
        if line.location != NSNotFound, NSMaxRange(line) > h.length / 2 { return NSMaxRange(line) }
        for r in [sentenceEnd, clauseEnd] { if let end = all(r, head).last.map(NSMaxRange), end >= h.length / 3 { return end } }
        return 0
    }

    private static let mark = rule(#"[.!?;:,]["')\]]*(?:\s+|$)"#)
    /// Places to breathe that not every model knows, with the mark that every model does.
    private static let soft = rule(#"\s*\u2014\s*|\s+[\u2013-]\s+|[\u3002\uFF0E\u0964\u0965\uFF0C\u3001\u060C\u061F\uFF1F\uFF01\u061B\uFF1B\uFF1A\u2026]\s*|\s+(?=\()|(?<=\))\s+"#)
    private static func known(_ m: String) -> String {
        switch trim(m) {
        case "\u{3002}", "\u{FF0E}", "\u{0964}", "\u{0965}": "."
        case "\u{061F}", "\u{FF1F}": "?"
        case "\u{FF01}": "!"
        case "\u{061B}", "\u{FF1B}": ";"
        case "\u{FF1A}": ":"
        case "\u{2026}": "..."
        default: ","
        }
    }

    /// How fine a text is cut, as halvings of `stretch`. Other scripts have their own, so that one hard line does not chop up the rest.
    struct Breath { var latin = 0, other = 0 }

    /// `text` with a comma where it runs on for too long, at the dash, bracket or word nearest to the middle. Only marks change, never words.
    static func breaths(_ text: String, _ b: Breath = Breath()) -> String {
        let t = text as NSString
        var out = "", from = 0
        for end in all(mark, text).map(NSMaxRange) + [t.length] where end > from {
            let s = t.substring(with: NSRange(location: from, length: end - from))
            out += shorten(s, stretch >> (other(s) ? b.other : b.latin))
            from = end
        }
        return out
    }
    private static func other(_ s: String) -> Bool {
        let letters = s.unicodeScalars.filter { isLetter($0.properties.generalCategory) }
        return letters.count { $0.value >= 0x250 } * 2 > letters.count
    }
    private static func shorten(_ s: String, _ most: Int) -> String {
        var out = "", rest = s
        while true {
            let r = rest as NSString, total = cost(rest.replacingOccurrences(of: #"\s+$"#, with: "", options: .regularExpression))
            if total <= most { return out + rest }
            let to = reach(rest, most), mid = reach(rest, total / ((total + most - 1) / most)), from = max(mid / 2, 1)
            func best(_ p: NSRegularExpression) -> NSRange? {
                all(p, r.substring(to: min(to + 1, r.length))).filter { $0.location >= from && $0.location <= to && NSMaxRange($0) < r.length }.min { abs($0.location - mid) < abs($1.location - mid) }
            }
            if let gap = best(soft) ?? best(spaces) {
                out += r.substring(to: gap.location) + known(r.substring(with: gap)) + " "
                rest = r.substring(from: NSMaxRange(gap))
            } else {
                let at = letterEnd(r, max(to, 1))
                if at >= r.length { return out + rest }
                out += r.substring(to: at) + ", "
                rest = r.substring(from: at)
            }
        }
    }

    // MARK: Reading

    static let nothing = ToolFault("There is nothing to read aloud here.")
    static let unreadable = "The server could not read this aloud."

    /// Makes the next part while one plays, so there is no gap. Cancelling stops both.
    @MainActor static func run<T: Sendable>(_ parts: [String], make: @escaping @MainActor (String) async throws -> T, play: @MainActor (T) async throws -> Void) async throws {
        func begin(_ i: Int) -> Task<T, Error>? { i < parts.count ? Task { try await make(parts[i]) } : nil }
        var next = begin(0)
        defer { next?.cancel() }
        for i in parts.indices {
            guard let now = next else { return }
            let made = try await withTaskCancellationHandler { try await now.value } onCancel: { now.cancel() }
            try Task.checkCancellation()
            next = begin(i + 1)
            try await play(made)
        }
    }
    /// Reads a whole answer. It fails when nothing of it could be read; `why` has the words for that.
    @MainActor static func read<T: Sendable>(_ markdown: String, numbers: (any NumberWords)? = nil, by maker: SpeechMaker<T>, play: @MainActor (T) async throws -> Void) async throws {
        let parts = parts(Speakable.of(markdown, numbers))
        if parts.isEmpty { throw nothing }
        try await run(parts, make: { try await maker.make($0) }) { for sound in $0 { try await play(sound) } }
        try maker.check()
    }

    /// What went wrong in plain words. The text of a speech engine is never among them.
    static func why(_ e: Error, voice: String) -> String {
        if let f = e as? ToolFault { return f.errorDescription ?? unreadable }
        guard let s = e as? ServerError else { return unreadable }
        if s.kind != .refused { return s.message }
        if aboutVoice(s, voice) { return "The server does not have the voice \(voice). Pick another one in Settings." }
        // These say what to do. The reason of every other answer is for a developer.
        return switch s.code { case 401, 402, 403, 404, 429: s.message; default: unreadable }
    }
    static let unnamed = ToolFault("This server wants the name of a voice. Give it one in Settings, Voice.")
    /// A request without a voice was refused for that. A server may say the text again, which can be about a voice.
    static func lacksVoice(_ e: ServerError, _ text: String) -> Bool {
        invalid.contains(e.code) && (e.field == "voice" || e.said.replacingOccurrences(of: text, with: "").range(of: #"\bvoice\b"#, options: [.regularExpression, .caseInsensitive]) != nil)
    }
    /// `now` for words in `language`, unless the server says that it does not speak that and that another one does. The same as `Voices.speaking` on Android.
    static func speaking(_ now: String, _ all: [String], _ tongues: [String: [String]], _ language: String) -> String {
        func speaks(_ v: String) -> Bool { tongues[v]?.contains { $0.split(separator: "-").first?.lowercased() == language.lowercased() } == true }
        return language.isEmpty || tongues[now]?.isEmpty != false || speaks(now) ? now : all.first(where: speaks) ?? now
    }
    static func aboutVoice(_ e: ServerError, _ voice: String, in text: String = "") -> Bool {
        guard !voice.allSatisfy(\.isWhitespace), invalid.contains(e.code) else { return false }
        let name = #"(?<![\p{L}\p{N}_])"# + NSRegularExpression.escapedPattern(for: voice) + #"(?![\p{L}\p{N}_])"#
        return (e.said.isEmpty ? e.message : e.said).range(of: name, options: .regularExpression) != nil && text.range(of: name, options: .regularExpression) == nil
    }
    /// The answers that a shorter text can change.
    static let invalid: Set<Int> = [400, 413, 422]
}

/// Asks for speech, and when the server refuses a text as invalid or too long, asks again with more places to breathe and then in
/// smaller pieces. What worked is kept for the next text, so a limit is met once. A text that is still refused goes to the second voice,
/// and so does all after the first failure of another kind. Without a second voice it is skipped.
final class SpeechMaker<T: Sendable> {
    private let voice: String, ask: @MainActor (String) async throws -> T, spare: (@MainActor (String) async throws -> T)?, fell: (Error) -> Void
    /// The second voice reads now, to the end of the answer.
    private var moved = false
    private var breath = Speech.Breath(), size = Int.max
    private var last: ServerError?
    private var made = 0, skipped = 0
    private let refusals = 8, giveUp = 3, finest = 3, small = 60

    /// `fell` hears why the second voice, `spare`, took over.
    init(voice: String, spare: (@MainActor (String) async throws -> T)? = nil, fell: @escaping (Error) -> Void = { _ in }, ask: @escaping @MainActor (String) async throws -> T) {
        self.voice = voice; self.ask = ask; self.spare = spare; self.fell = fell
    }

    func make(_ text: String) async throws -> [T] {
        if moved, let spare { let sound = try await spare(text); made += 1; return [sound] }
        var out: [T] = [], left = refusals, todo = [(text, false)], whole = true
        while !todo.isEmpty {
            let (t, piece) = todo.removeFirst(), cost = Speech.cost(t)
            func split(_ to: Int) { todo.insert(contentsOf: Speech.parts(t, max: to, first: to).map { ($0, true) }, at: 0) }
            // One letter with very many marks stays one piece, whatever its size.
            if cost > size, Speech.parts(t, max: size, first: size).count > 1 { split(size); continue }
            var seen = Set<String>(), sound: T?
            for b in piece ? [breath] : finer() {
                let words = Speech.breaths(t, b)
                guard seen.insert(words).inserted else { continue }
                do { sound = try await ask(words); breath = b; break } catch {
                    guard let e = error as? ServerError, Speech.invalid.contains(e.code), !Speech.aboutVoice(e, voice, in: t) else { return out + (try await move([t] + todo.map(\.0), error)) }
                    last = e; left -= 1
                    if left <= 0 { break }
                }
            }
            if let sound { out.append(sound); made += 1; if piece { size = min(size, max(cost, small)) } }
            else if left > 0, cost > small { split(cost / 2) }
            else if spare != nil, let last { return out + (try await move([t] + todo.map(\.0), last)) }
            else { whole = false; if left <= 0 { todo = [] } }
        }
        if !whole { skipped += 1 }
        if made == 0, skipped >= giveUp { try check() }
        return out
    }
    /// Hands over what could not be said so far. When the second voice fails too, the first fault is told.
    private func move(_ rest: [String], _ why: Error) async throws -> [T] {
        guard let spare, !(why is CancellationError), !Task.isCancelled else { throw why }
        var sounds: [T] = []
        do { for t in rest { sounds.append(try await spare(t)) } } catch { throw Task.isCancelled ? error : why }
        moved = true; made += sounds.count; fell(why)
        return sounds
    }
    /// Throws when all that was asked for was refused.
    func check() throws { if made == 0, skipped > 0, let last { throw last } }
    /// Nothing was left out.
    var whole: Bool { skipped == 0 }

    private func finer() -> [Speech.Breath] {
        [breath] + (0...finest).filter { $0 > breath.other }.map { .init(latin: breath.latin, other: $0) } + (0...finest).filter { $0 > breath.latin }.map { .init(latin: $0, other: breath.other) }
    }
}
