/// The words of one answer, across its rounds. Words followed by more calls are taken back with `aside` and go to the step list, so mostly the
/// last round is the answer. Where a round is added to what stands, a paragraph break goes between them. Only what is shown and stored has it:
/// a `KeptRound` stays as it came. The cases are those of the Android app.
nonisolated struct Said {
    /// All that is shown so far.
    private(set) var text = ""
    /// Whether there are words yet.
    private(set) var any = false
    /// Line ends that the words so far end with.
    private var ends = 0
    /// Both as they were before this round, and how many bytes of it are out.
    private var anyBefore = false, endsBefore = 0, out = 0
    private var begun = false

    /// The next request begins.
    mutating func round() { anyBefore = any; endsBefore = ends; out = 0; begun = false }

    /// What to show for `delta`. It is empty for blanks at the start of a later round.
    mutating func add(_ delta: String) -> String {
        var t = delta
        if !begun, anyBefore {
            t = String(t.drop(while: \.isWhitespace))
            if !t.isEmpty { t = String(repeating: "\n", count: max(0, 2 - endsBefore)) + t }
        }
        if !t.allSatisfy(\.isWhitespace) { any = true; begun = true; ends = 0 }
        ends += t.reversed().prefix(while: \.isWhitespace).count(where: \.isNewline)
        out += t.utf8.count; text += t
        return t
    }

    /// The words of this round were thinking. Returns how many bytes to take back.
    mutating func unsay() -> Int {
        text.takeBack(out)
        defer { any = anyBefore; ends = endsBefore; out = 0; begun = false }
        return out
    }

    /// More calls follow the words of this round, so they are the model at work and leave the answer. Returns them, and how many bytes to take back.
    mutating func aside() -> (words: String, bytes: Int) {
        let words = String(decoding: text.utf8.suffix(out), as: UTF8.self).trimmingCharacters(in: .whitespacesAndNewlines)
        return (words, unsay())
    }
}
