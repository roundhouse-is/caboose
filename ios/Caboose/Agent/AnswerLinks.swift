import Foundation

/// The words of an answer as they come from the model, with its addresses judged before anybody sees them. A link that no real source gave,
/// see `FoundLinks`, loses its address: its words stay, and an address that stands alone is written without `https://`, so nothing makes it
/// a link. A link that is still being written waits until it is whole, so nothing that was shown is taken back. What is shown, kept, copied,
/// spoken and sent to the model again is this text. Tested on both phones against `answer-links.json` and `link-forms.json`.
@MainActor final class AnswerLinks {
    private typealias Signs = Addresses.Signs
    private let known: () async -> FoundLinks.Known
    /// The links that stayed, as their sources wrote them.
    private(set) var kept: [FoundLinks.Found] = []
    private var held = ""
    /// The marks that opened the code in which this stands, empty outside of code.
    private var fence: Signs = []
    /// Whether only blanks stand before `held` in its line, and the sign before it.
    private var blank = true, last: UInt16 = 10
    /// Whether a `|` stands before `held` in its line, so that the next one ends a cell.
    private var row = false

    init(_ known: @escaping () async -> FoundLinks.Known) { self.known = known }

    /// What to show for `delta`, with what waited before it.
    func add(_ delta: String) async -> String { held += delta; return await take(false) }
    /// What still waits. The next words are of another round.
    func end() async -> String { let t = await take(true); drop(); return t }
    /// What still waits when the answer broke off: the last word, and no part of a link.
    func broken() -> String {
        defer { drop() }
        return Addresses.startsAfter(last) && Addresses.site(Addresses.signs(held), 0, all: false) == .open ? held : ""
    }
    /// The words were taken back, and so is what waits.
    func drop() { held = ""; fence = []; blank = true; last = 10; row = false }

    /// `all`: nothing comes after it. Else it stops at what the next words can still change, and every limit is the same in both cases.
    private func take(_ all: Bool) async -> String {
        let s = Addresses.signs(held), text = held as NSString
        var out = "", i = 0, plain = 0
        /// The words up to `i` go as they are.
        func flush() { if plain < i { out += Addresses.words(s[plain..<i]) }; plain = i }
        func pass(_ to: Int) { for n in i..<to { blank = s[n] == 10 || blank && Addresses.isBlank(s[n]); if s[n] == 10 { row = false }; last = s[n] }; i = to }
        func put(_ t: String, _ to: Int) { flush(); out += t; pass(to); plain = i }
        while i < s.count {
            let c = s[i]
            if c == 96 || c == 126 {
                let to = CodeMarks.run(s, i)
                if to == s.count, !all { break }
                if blank, to - i >= CodeMarks.fence, fence.isEmpty || CodeMarks.closes(fence, s, i) { fence = fence.isEmpty ? Array(s[i..<to]) : []; pass(to); continue }
                if fence.isEmpty, c == 96 {
                    let end = CodeMarks.end(s, i, all: all)
                    if end == CodeMarks.open, !all { break }
                    if end > 0 {
                        guard let url = await only(Addresses.words(s[to..<(end - (to - i))])) else { pass(end); continue }
                        if !all, Addresses.reach(s, end) == s.count { break }
                        put(stand(url, Self.behind(s, end)), end); continue
                    }
                }
                pass(to); continue
            }
            if !fence.isEmpty { pass(i + 1); continue }
            if c == 33, i + 1 == s.count, !all { break }
            let picture = c == 33 && i + 1 < s.count && s[i + 1] == 91
            if c == 91 || picture {
                let at = picture ? i + 1 : i, state = Self.written(s, text, at)
                if state == .open, !all { break }
                if state != .none, let m = Markdown.linkAt(text, at), let t = await link(m.words, m.to, Addresses.words(s[i..<m.end])) { put(t, m.end); continue }
            }
            if c | 32 == 104 {
                let from = Addresses.scheme(s, i)
                if !all {
                    if Addresses.schemes.contains(where: { $0.count >= s.count - i && Addresses.has(s, Array($0.prefix(s.count - i)), at: i) }) { break }
                    if let from, Addresses.reach(s, from) == s.count { break }
                }
                if let from { let (t, to) = await address(s, i, from); put(t, to); continue }
            }
            if Addresses.startsAfter(last) {
                let site = Addresses.site(s, i, all: all)
                if site == .open { break }
                if case .at(let at) = site {
                    if !all, Addresses.reach(s, at) == s.count { break }
                    if let (t, to) = await short(s, i) { put(t, to); continue }
                }
            }
            if c == 124 { row = true }
            pass(i + 1)
        }
        flush()
        held = Addresses.words(s[i...])
        return out
    }

    private func keep(_ f: FoundLinks.Found) { if !kept.contains(f) { kept.append(f) } }

    /// An address that stands alone at `i`, as it is written now, and where it ended.
    private func address(_ s: Signs, _ i: Int, _ from: Int) async -> (String, Int) {
        func link(_ e: Int) -> String { Addresses.clean(Addresses.words(s[i..<e])) }
        let k = await known()
        if let (e, f) = k.read(s, from, cell: row, link) { keep(f); return (stand(link(e), Self.behind(s, e)), e) }
        let e = Addresses.end(s, from, cell: row)
        if e <= from { return (Addresses.words(s[i..<from]), from) }
        return (k.home(link(e)) ? stand(link(e), Self.behind(s, e)) : Self.bare(Addresses.words(s[i..<e])), e)
    }
    /// The same for one without its scheme. Nil when no source gave it, and then it is words.
    private func short(_ s: Signs, _ i: Int) async -> (String, Int)? {
        func link(_ e: Int) -> String { Addresses.clean("https://" + Addresses.words(s[i..<e])) }
        guard let (e, _) = await known().read(s, i, cell: row, link), let url = await given(link(e)) else { return nil }
        return (stand(url, Self.behind(s, e)), e)
    }
    /// `link` with the scheme that its source gave, when it names more than a site.
    private func given(_ link: String) async -> String? {
        guard let f = await known().short(link) else { return nil }
        keep(f)
        return String(f.url.prefix { $0 != ":" } + link.drop { $0 != ":" })
    }
    /// The address that is all of `words`, those in a mark of code, when a source gave it. A model marks an address like that, and then nobody can open it.
    private func only(_ words: String) async -> String? {
        let t = words.trimmingCharacters(in: .whitespacesAndNewlines), s = Addresses.signs(t)
        guard let from = Addresses.scheme(s, 0) else {
            guard case .at(let at) = Addresses.site(s, 0), Addresses.reach(s, at) == s.count else { return nil }
            return await given(Addresses.clean("https://" + t))
        }
        guard Addresses.reach(s, from) == s.count else { return nil }
        let url = Addresses.clean(t), k = await known()
        if let f = k.pick(url) { keep(f); return url }
        return k.home(url) ? url : nil
    }
    /// What an address that ends at `e` could go on with.
    private static func behind(_ s: Signs, _ e: Int) -> Signs { Array(s[e..<min(s.count, Addresses.reach(s, e) + 1)]) }
    /// `url` so that the screen reads just this as the link, whatever stands `behind` it.
    private func stand(_ url: String, _ behind: Signs) -> String {
        let t = url.replacingOccurrences(of: "|", with: "%7C"), u = Addresses.signs(t)
        guard let from = Addresses.scheme(u, 0) else { return t }
        return last == 60 && behind.first == 62 || Addresses.end(u + behind, from) == u.count ? t : "<\(t)>"
    }

    /// A link of the answer with its `words` and the address `to`, as it is written now. Nil when it leads to no web page.
    private func link(_ words: String, _ to: String, _ whole: String) async -> String? {
        let short = !Addresses.isWeb(to)
        if short, !Addresses.isShort(to) { return ["https://", "http://"].contains(where: to.lowercased().hasPrefix) ? await said(words) : nil }
        let url = Addresses.clean(short ? "https://" + to : to), k = await known()
        /// The address is the last of a link, and its words can hold the same.
        func with(_ new: String) -> String {
            guard let at = whole.range(of: "](", options: .backwards), let r = whole.range(of: to, range: at.upperBound..<whole.endIndex) else { return whole }
            return whole.replacingCharacters(in: r, with: new)
        }
        if let f = k.pick(url) {
            keep(f)
            return short ? with(f.url.prefix { $0 != ":" } + "://" + to) : url == to ? whole : whole.replacingOccurrences(of: to, with: url)
        }
        if k.home(url) { return short ? with(url) : whole }
        // `f[i](x.y)` can be code, and without a scheme nothing makes it a link.
        if short { return nil }
        // A sentence sign that came into the address.
        let u = Addresses.signs(url)
        if let from = Addresses.scheme(u, 0), let (e, f) = k.read(u, from, { Addresses.words(u[..<$0]) }) { keep(f); return whole.replacingOccurrences(of: to, with: Addresses.words(u[..<e])) }
        // Where the check cannot tell, the person can still read the address and try it.
        let bare = Self.bare(url)
        if words.allSatisfy(\.isWhitespace) { return bare }
        let w = await said(words)
        return k.unsure && !w.contains(bare) ? "\(w) (\(bare))" : w
    }

    /// The words of a link that lost its address. An address among them would become a link of its own.
    private func said(_ words: String) async -> String { await Self.of(words, known) }

    private enum State { case none, open, whole }
    /// Whether the bracket at `at` begins a link, as far as `s` goes.
    private static func written(_ s: Signs, _ text: NSString, _ at: Int) -> State {
        var i = at + 1, inner = false
        while true {
            if i - at > most { return .none }
            if i >= s.count { return .open }
            let c = s[i]
            if c == 10, s[i - 1] == 10 { return .none }
            if c == 91 { if inner { return .none }; inner = true }
            if c == 93 {
                if i + 1 == s.count { return .open }
                if !inner { break }
                if s[i + 1] == 40 { return .none }
                inner = false
            }
            i += 1
        }
        if s[i + 1] != 40 { return .none }
        i += 2
        while i < s.count, Addresses.isBlank(s[i]) { if s[i] == 10 || i - at > 2 * most { return .none }; i += 1 }
        if i == s.count { return .open }
        // The address goes on as long as it is one, and may be long. A title behind it is short.
        let start = i, angle = s[i] == 60
        while i < s.count, s[i] != 10, angle ? s[i] != 62 : !Addresses.isBlank(s[i]) {
            if !angle, s[i] == 41, Markdown.linkAt(text, at) != nil { return .whole }
            i += 1
        }
        if i == s.count { return .open }
        let more = s[i...].firstIndex(of: 10) ?? s.count
        if let m = Markdown.linkAt(text, at) { return m.end <= more ? .whole : .none }
        let title = s[(angle ? i + 1 : i)..<max(more, angle ? i + 1 : i)].drop(while: Addresses.isBlank)
        return more < s.count || more - i > most || i == start || title.first.map { ![34, 39, 41].contains($0) } == true ? .none : .open
    }

    /// The words or the title of a link are not longer. A bracket that never closes holds nothing back for longer.
    private static let most = 300
    private static let scheme = Finder("(?i)https?://")

    /// As words. One address can hold another one, which would become a link of its own.
    private static func bare(_ link: String) -> String {
        var s = scheme.replacing(link) { _ in "" }
        if s.hasPrefix("www.") { s.removeFirst(4) }
        while s.hasSuffix("/") { s.removeLast() }
        return s.isEmpty ? link : s
    }

    /// A part whose words are no marks of the page, or one mark.
    private static let marks = try! NSRegularExpression(pattern: #"(<!--.*?(?:-->|$)|<(script|style|textarea)\b.*?(?:</\2\s*>|$))|<[a-z](?:[^>"']++|"[^"]*+"|'[^']*+')*+>"#, options: [.caseInsensitive, .dotMatchesLineSeparators])
    private static let target = Pattern(#"\s(?:xlink:)?href\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s>"']+))"#, .caseInsensitive)
    /// The same for a web page that the assistant wrote: a link in its `html` that no real source gave loses its address. Only the marks of the page itself are read, so code that it shows and its scripts stay as they are.
    static func ofPage(_ html: String, _ known: () async -> FoundLinks.Known) async -> String {
        let s = html as NSString
        var out = "", at = 0
        for mark in marks.matches(in: html, range: NSRange(location: 0, length: s.length)) where mark.range(at: 1).location == NSNotFound {
            for m in target.each(s.substring(with: mark.range)) {
                let to = Addresses.clean((m.groups.dropFirst().first { !$0.isEmpty } ?? "").trimmingCharacters(in: .whitespacesAndNewlines))
                guard Addresses.isWeb(to) else { continue }
                let k = await known()
                if k.pick(to) != nil || k.home(to) { continue }
                let from = mark.range.location + m.range.location
                out += s.substring(with: NSRange(location: at, length: from - at)); at = from + m.range.length
            }
        }
        return at == 0 ? html : out + s.substring(from: at)
    }

    /// A `text` that is there as a whole.
    static func of(_ text: String, _ known: @escaping () async -> FoundLinks.Known) async -> String {
        guard text.contains(where: { "/?#(".contains($0) }) else { return text }
        let l = AnswerLinks(known)
        return await l.add(text) + l.end()
    }
}

/// What this chat has while a turn runs. It is looked up only when an address comes, and again after a round of calls: what they said is in
/// no word that the model wrote before.
@MainActor final class TurnLinks {
    private let look: ([Step], [KeptCall]) async -> FoundLinks.Known
    private(set) var calls: [KeptCall] = []
    private var steps: [Step] = [], known: FoundLinks.Known?
    init(_ look: @escaping ([Step], [KeptCall]) async -> FoundLinks.Known) { self.look = look }
    func at(_ steps: [Step]) { self.steps = steps }
    /// A call as the model saw it. In memory only: what `Kept` leaves out is in no row, and it still is a source of this answer.
    func heard(_ c: KeptCall) { calls.append(c) }
    func round() { known = nil }
    func now() async -> FoundLinks.Known {
        if let known { return known }
        let k = await look(steps, calls)
        known = k
        return k
    }
}
