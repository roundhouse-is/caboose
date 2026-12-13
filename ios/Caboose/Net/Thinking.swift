import Foundation

/// Some servers leave a model's thinking in the text of the answer and only mark it with tags. This reads the text of one answer as
/// it comes in and passes the thinking on as `ChatEvent.reasoning`. It behaves as `Thinking` on Android, case by case.
///
/// Thinking that begins with a tag is known from its first characters. Often only the closing tag comes, because the opening one was
/// a part of the prompt. Until then such thinking looks like any answer, so it is passed on as one, and `ChatEvent.unsaid` takes it
/// back when the tag comes. Waiting instead would hold up every answer of every model.
///
/// Only the first tag counts, and only where a model puts it. An answer that writes about the tags keeps its words.
nonisolated struct Thinking {
    private enum At { case start, inside, answer, settled }
    private typealias Text = [Unicode.Scalar]
    private var at = At.start
    /// The text so far, until it is settled, and how much of it was passed on. Scalars, because a letter can come in two pieces.
    private var all = Text()
    private var sent = 0
    /// The blank lines between the thinking and the answer belong to neither.
    private var trim = false

    private static let open = Text("<think>".unicodeScalars), close = Text("</think>".unicodeScalars)
    private static let quotes = Set("`\"'".unicodeScalars), stops = Set(".!?\u{2026}\u{3002}\u{FF01}\u{FF1F}".unicodeScalars)

    mutating func take(_ piece: String) -> [ChatEvent] {
        let new = Text(piece.unicodeScalars)
        if at == .settled { return say(new[...]) }
        all += new
        if at == .start {
            let lead = all.drop(while: Self.blank)
            if lead.starts(with: Self.open) { sent = lead.startIndex + Self.open.count; at = .inside }
            else if Self.open.starts(with: lead) { return [] }
            else { at = .answer }
        }
        return at == .inside ? inside() : answer()
    }

    /// No more text will come. `whole` is false when something else follows, such as a tool call, or when the answer was cut.
    mutating func end(whole: Bool) -> [ChatEvent] {
        defer { at = .settled }
        switch at {
        case .start: return say(all[sent...])
        case .inside:
            // Thinking starts on a new line. Anything else that never ends is an answer about the tag.
            let after = all.drop(while: Self.blank).dropFirst(Self.open.count)
            return whole && !after.allSatisfy(Self.blank) && after.first != "\n" ? say(all[...]) : thought(all[sent...])
        case .answer:
            if let tag = find(Self.close, from: sent), !whole || all[..<tag].allSatisfy(Self.blank) { return takeBack(tag, after: []) }
            return say(all[sent...])
        case .settled: return []
        }
    }

    private mutating func inside() -> [ChatEvent] {
        var tag = find(Self.close, from: sent)
        while let t = tag, t > 0, Self.quotes.contains(all[t - 1]) { tag = find(Self.close, from: t + 1) }
        let to = max(sent, tag ?? all.count - held()), out = thought(all[sent..<to])
        sent = to
        guard let tag else { return out }
        at = .settled; trim = true
        return out + say(all[(tag + Self.close.count)...])
    }

    private mutating func answer() -> [ChatEvent] {
        let tag = find(Self.close, from: sent), open = find(Self.open, from: sent)
        guard let tag else { return open == nil ? pass(all.count - held()) : settle() }
        if let open, open < tag { return settle() }
        // A model ends its thinking after a sentence or on a line of its own.
        let before = all[..<tag], alone = before.suffix(while: { $0 != "\n" }).allSatisfy(Self.blank)
        if !alone && !(before.last.map(Self.stops.contains) ?? false) || Self.inCode(before) { return settle() }
        let after = all[(tag + Self.close.count)...]
        // What follows the tag tells more, so wait for it.
        guard let next = after.firstIndex(where: { !Self.blank($0) }) else { return pass(tag) }
        if alone, !after[..<next].contains("\n") { return settle() }
        return takeBack(tag, after: after)
    }

    private mutating func takeBack(_ tag: Int, after: ArraySlice<Unicode.Scalar>) -> [ChatEvent] {
        let shown = sent > 0
        at = .settled; trim = true
        return (shown ? [.unsaid] : []) + thought(all[..<tag]) + say(after)
    }
    private mutating func settle() -> [ChatEvent] { at = .settled; return say(all[sent...]) }
    private mutating func pass(_ to: Int) -> [ChatEvent] {
        let from = sent
        sent = max(sent, to)
        return say(all[from..<sent])
    }
    private func thought(_ s: ArraySlice<Unicode.Scalar>) -> [ChatEvent] { s.isEmpty ? [] : [.reasoning(Self.string(s))] }
    private mutating func say(_ s: ArraySlice<Unicode.Scalar>) -> [ChatEvent] {
        let text = trim ? s.drop(while: Self.blank) : s
        guard !text.isEmpty else { return [] }
        trim = false
        return [.text(Self.string(text))]
    }

    /// How many characters at the end may be the first part of a tag.
    private func held() -> Int {
        let most = min(Self.close.count - 1, all.count - sent)
        return (0...max(0, most)).last { n in [Self.close, Self.open].contains { $0.count >= n && all.suffix(n).elementsEqual($0.prefix(n)) } } ?? 0
    }
    private func find(_ tag: Text, from: Int) -> Int? {
        guard from <= all.count - tag.count else { return nil }
        return (from...(all.count - tag.count)).first { i in all[i] == tag[0] && all[i..<(i + tag.count)].elementsEqual(tag) }
    }
    private static func blank(_ c: Unicode.Scalar) -> Bool { c.properties.isWhitespace }
    private static func string(_ s: ArraySlice<Unicode.Scalar>) -> String { var v = String.UnicodeScalarView(); v.append(contentsOf: s); return String(v) }
    private static func inCode(_ text: ArraySlice<Unicode.Scalar>) -> Bool {
        text.split(separator: "\n").filter { l in let l = string(l.drop(while: blank)[...]); return l.hasPrefix("```") || l.hasPrefix("~~~") }.count % 2 == 1
    }
}

private nonisolated extension ArraySlice {
    /// The last elements, as long as they fit.
    func suffix(while fits: (Element) -> Bool) -> ArraySlice { self[(lastIndex { !fits($0) }.map { $0 + 1 } ?? startIndex)...] }
}

nonisolated extension String {
    /// Collects the words of an answer.
    mutating func collect(_ e: ChatEvent) {
        if case .text(let t) = e { self += t } else if e == .unsaid { self = "" }
    }
    /// Takes `bytes` off the end. Bytes of UTF-8, because the first mark of a new piece can join the last letter before it.
    mutating func takeBack(_ bytes: Int) { self = String(decoding: utf8.dropLast(bytes), as: UTF8.self) }
}
