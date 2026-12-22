import Foundation

/// The reply was one sign repeated from its first character, white space ignored, not an answer.
nonisolated enum SameSign {
    /// How many times one sign makes the reply a fault rather than text.
    static let limit = 200
    /// What a person reads when it happens a second time and the turn stops.
    static let words = "The model on the server sent only the same sign, again and again. Try again, or pick another model."
}

/// The stream sent one sign again and again instead of an answer. It is a fault, never saved text.
nonisolated struct SameSignFault: Told, Error, Equatable {
    var errorDescription: String? { SameSign.words }
}

/// Counts only: the first sign of the reply and how often it came, ignoring white space.
nonisolated struct SameSignGuard {
    private var sign: Character?
    private var count = 0
    private var broken = false
    /// The last character of the previous piece, held so that a mark in the next piece can join it.
    private var pending = ""

    /// Adds `delta`; true once the reply is one sign repeated up to `SameSign.limit`.
    mutating func add(_ delta: String) -> Bool {
        if broken { return false }
        pending += delta
        return take(last: false)
    }

    /// No more text will come: counts the sign that was held in case a mark followed it.
    mutating func end() -> Bool {
        if broken { return false }
        return take(last: true)
    }

    private mutating func take(last: Bool) -> Bool {
        let chars = Array(pending)
        let keep = last ? 0 : min(1, chars.count)
        for i in 0..<(chars.count - keep) {
            let ch = chars[i]
            // Unicode white space; also U+0085, which Android leaves as a sign.
            if ch.isWhitespace { continue }
            if let had = sign, had != ch { broken = true; pending = ""; return false }
            if sign == nil { sign = ch }
            count += 1
            if count >= SameSign.limit { pending = ""; return true }
        }
        pending = keep == 0 ? "" : String(chars[chars.count - 1])
        return false
    }
}
