import Foundation

/// "Go on" under an answer that was cut in the middle. A model seldom goes on at the very word: it begins a new part, and the broken
/// sentence stays behind. So that sentence is taken back and said anew, and what was kept reads as one with what comes. See `go-on.json`.
enum GoOn {
    /// More than this is not taken back.
    private static let most = 400
    private static let ends = Set(".!?…。！？"), wide = Set("。！？"), closers = Set("\"'”’»«“)]*_`")

    /// What stays of `text`, and whether it ends with something whole.
    static func whole(_ text: String) -> (stays: String, whole: Bool) {
        let s = trimmed(text), lines = s.split(separator: "\n", omittingEmptySubsequences: false)
        if lines.count(where: { $0.drop(while: \.isWhitespace).hasPrefix("```") }) % 2 == 1 { return (text, false) }
        guard !s.isEmpty, !text.dropFirst(s.count).contains(where: \.isNewline) else { return (s, true) }
        let last = Array(lines.last ?? ""), table = last.first == "|"
        let at = table ? (last.count > 1 && last.last == "|" ? last.count : nil) : last.indices.reversed().lazy.compactMap { end(last, $0) }.first
        let stays = trimmed(String(s.dropLast(last.count - (at ?? 0))))
        return stays.isBlank || s.count - stays.count > most ? (s, false) : (stays, true)
    }
    private static func trimmed(_ s: String) -> String { var s = Substring(s); while s.last?.isWhitespace == true { s.removeLast() }; return String(s) }

    /// The end of the sentence that the sign at `i` closes, with its quotes. Nil when it closes none, as in a day, a number or a short form.
    private static func end(_ s: [Character], _ i: Int) -> Int? {
        guard ends.contains(s[i]) else { return nil }
        var e = i + 1
        while e < s.count, closers.contains(s[e]) || ends.contains(s[e]) { e += 1 }
        if e < s.count, !s[e].isWhitespace, !wide.contains(s[i]) { return nil }
        if s[i] == "." {
            guard i > 1, s[i - 1].isLetter || closers.contains(s[i - 1]), s[i - 2].isLetter || closers.contains(s[i - 2]) || s[i - 2].isNumber else { return nil }
            // "Dr." or "Nr.": such a short word is said anew with its sentence, which loses nothing.
            let word = s[..<i].reversed().prefix { $0.isLetter }
            if (1...4).contains(word.count), word.last?.isUppercase == true { return nil }
        }
        return s[e...].first { !$0.isWhitespace }?.isLowercase == true ? nil : e
    }

    /// The answer that was cut: what `stays` of it, and whether that ends with something `whole`.
    struct Broken {
        let entry: Entry, text: String, stays: String, whole: Bool
        /// Behind the message that asks to go on.
        var tail: String {
            stays.isBlank ? "" : "\n\n[Your last answer was cut off. The person sees it up to these words: \"\(String(stays.suffix(200).drop(while: \.isWhitespace)))\" Your next words stand right under them. "
                + (whole ? "Begin with the sentence or line that comes next in the same part, and finish that part before a new one." : "Begin with the very next word or sign.")
                + " Do not repeat what is there, and say nothing about the break.]"
        }
        /// Takes the broken sentence back. Only once new words are there: an answer that never comes must not take with it what the person has read.
        func settle() { if stays != text, entry.text == text { entry.text = stays } }
        /// The new words were none after all.
        func undo() { if stays != text, entry.text == stays { entry.text = text } }
    }
    /// What the message after `before` goes on with, when it asks to go on.
    static func broken(_ before: ArraySlice<Entry>) -> Broken? {
        guard let e = cut(before) else { return nil }
        let (stays, whole) = whole(e.text)
        // The words of the calls before are left out by their beginning, which has to stay whole.
        if let k = before.last(where: { $0.role == .user })?.kept, k.rest(e.text) != e.text, k.rest(stays) == stays { return Broken(entry: e, text: e.text, stays: e.text, whole: false) }
        return Broken(entry: e, text: e.text, stays: stays, whole: whole)
    }
    /// What the newest message goes on with: the `question`, its place in the chat, and what came for it so far in words and steps. Itself and nothing when it asks for something of its own.
    struct Begun {
        var at = 0, question = "", said: [String] = [], steps: [Step] = []
        var read: Bool { !said.isEmpty }
        /// The answer from its beginning, with `more` at its end.
        func whole(_ more: String) -> String { said.map { $0 + (GoOn.whole($0).whole ? "\n" : " ") }.joined() + more }
    }
    static func begun(_ entries: [Entry], at last: Int, _ broken: Broken?) -> Begun {
        var at = last
        while at > 0, entries[at].text == ChatModel.goOn, let q = entries[..<at].lastIndex(where: { $0.role == .user }) { at = q }
        let rows = at < last ? entries[(at + 1)..<last].filter { $0.role == .assistant } : []
        return Begun(at: at, question: entries[at].text, said: rows.filter { $0.kind == .text && !$0.text.isBlank }.map { $0 === broken?.entry ? broken!.stays : $0.text.trimmingCharacters(in: .whitespacesAndNewlines) }, steps: rows.flatMap(\.steps))
    }
    /// The answer that a card of a cut stands under, at the end of `before`.
    private static func cut(_ before: ArraySlice<Entry>) -> Entry? {
        guard let at = before.lastIndex(where: { $0.role != .system || $0.kind == .fault }), before[at].kind == .fault, before[at].cut, before[at].another == nil,
              let e = before[..<at].last(where: { $0.role != .system }), e.role == .assistant, e.kind == .text, !e.text.isBlank else { return nil }
        return e
    }
}
