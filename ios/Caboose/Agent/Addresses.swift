import Foundation

/// The one way to find web addresses in a text, for what a source says, for what an answer says and for what the screen makes a link, and
/// the one way to tell whether two of them name the same place. So an address that a source gave counts in every form in which an answer
/// writes it. Tested on both phones against `link-forms.json`, which makes every form of a source with every form of an answer. A text is
/// read by its UTF-16 signs, as the Android app does.
nonisolated enum Addresses {
    typealias Signs = [UInt16]
    static func signs(_ s: String) -> Signs { Array(s.utf16) }
    static func words(_ s: ArraySlice<UInt16>) -> String { String(decoding: s, as: UTF16.self) }
    private static func sign(_ c: Character) -> UInt16 { c.utf16.first! }

    private static func isWord(_ u: UInt16) -> Bool {
        if u < 128 { return u >= 48 && u <= 57 || u >= 65 && u <= 90 || u >= 97 && u <= 122 }
        guard let s = Unicode.Scalar(u) else { return false }
        return switch s.properties.generalCategory { case .uppercaseLetter, .lowercaseLetter, .titlecaseLetter, .modifierLetter, .otherLetter, .decimalNumber: true; default: false }
    }
    static func isBlank(_ u: UInt16) -> Bool { u < 128 ? u == 32 || u >= 9 && u <= 13 || u >= 28 && u <= 31 : Unicode.Scalar(u)?.properties.isWhitespace == true }

    /// Whether `word`, in small letters of ASCII, stands at `i`.
    static func has(_ s: Signs, _ word: Signs, at i: Int) -> Bool {
        guard i >= 0, i + word.count <= s.count else { return false }
        for n in word.indices where s[i + n] != word[n] && !(s[i + n] >= 65 && s[i + n] <= 90 && s[i + n] + 32 == word[n]) { return false }
        return true
    }
    static let schemes = [signs("https://"), signs("http://")]
    /// Where the scheme that begins at `i` ends, or nil when none begins there.
    static func scheme(_ s: Signs, _ i: Int) -> Int? {
        guard i < s.count, s[i] | 32 == 104, let w = schemes.first(where: { has(s, $0, at: i) }) else { return nil }
        let end = i + w.count
        return end < s.count && (isWord(s[end]) || s[end] == 91) ? end : nil
    }
    static func isWeb(_ s: String) -> Bool { scheme(signs(String(s.prefix(16))), 0) != nil }

    // MARK: How far one goes

    /// Signs that no address goes past, however it was written.
    private static let stops = Set("<>\"\\`“”„«»‹›‘‚…、。，；：？！（）「」『』【】《》\u{AD}\u{200B}\u{200C}\u{200D}\u{2060}\u{FEFF}".utf16)
    private static let codes = ["&quot;", "&lt;", "&gt;", "&nbsp;", "&#34;", "&#60;", "&#62;"].map(signs)
    /// Signs that can belong to an address or to the text around it.
    private static let either = Set("'’\u{2013}\u{2014}|,;*()[]{}".utf16)
    /// Signs of the sentence, at the end of an address.
    private static let after = Set(".,;:!?*~'’\u{2013}([{".utf16)
    /// Other readings that are tried, on each side of the usual one.
    private static let most = 8

    /// Where an address must end whose words begin at `from`, behind its scheme.
    static func reach(_ s: Signs, _ from: Int) -> Int {
        var i = from
        while i < s.count {
            let c = s[i]
            if isBlank(c) || c < 32 || c >= 127 && c < 160 || stops.contains(c) || c == 38 && codes.contains(where: { has(s, $0, at: i) }) { break }
            i += 1
        }
        return i
    }

    /// Where a reader sees its end: without the signs of the sentence, a cell of a table or a bracket around it. `cell`: it stands in a row of a
    /// table, where `|` ends it. Elsewhere `|` between two words is a part of it.
    static func end(_ s: Signs, _ from: Int, reach r: Int? = nil, cell: Bool = false) -> Int {
        let reach = r ?? reach(s, from)
        var open: [UInt16] = [], i = from, host = true
        func word(_ i: Int) -> Bool { i >= from && i < reach && isWord(s[i]) }
        loop: while i < reach {
            let c = s[i]
            if c == 47 || c == 63 || c == 35 { host = false }
            switch c {
            case 40, 123: open.append(c)
            case 91: if i + 1 < reach, s[i + 1] == 94 { break loop }; open.append(c)
            case 41, 93, 125: if open.last == (c == 41 ? 40 : c - 2) { open.removeLast() } else { break loop }
            case 0x2014: break loop
            case 124: if cell || host || !word(i + 1) || scheme(s, i + 1) != nil { break loop }
            case 39, 0x2019, 0x2013: if host || !word(i - 1) || !word(i + 1) { break loop }
            case 44, 59: if host || scheme(s, i + 1) != nil { break loop }
            case 42: if host || i + 1 < reach && s[i + 1] == 42 { break loop }
            default: break
            }
            i += 1
        }
        return trim(s, from, i)
    }
    private static func trim(_ s: Signs, _ from: Int, _ to: Int) -> Int { var e = to; while e > from, after.contains(s[e - 1]) { e -= 1 }; return e }

    /// Every end that the address may have, the one of `end` first, then the longer and the shorter ones. A table without blanks, a list with
    /// commas or an address that ends in a full stop cannot be told from the text alone, so what a source gave decides.
    static func ends(_ s: Signs, _ from: Int, cell: Bool = false) -> [Int] {
        let reach = reach(s, from), usual = end(s, from, reach: reach, cell: cell)
        var out = [usual], longer = 0, shorter = 0
        func add(_ e: Int) -> Bool { if e <= from || out.contains(e) { return false }; out.append(e); return true }
        if usual < reach {
            for i in stride(from: reach, to: usual, by: -1) where i == reach || either.contains(s[i]) {
                if longer >= most { break }
                if add(i) { longer += 1 }
                let t = trim(s, from, i)
                if t > usual, add(t) { longer += 1 }
            }
        }
        if usual > from, s[usual - 1] == 95 || s[usual - 1] == 45, add(usual - 1) { shorter += 1 }
        let path = s[from..<usual].firstIndex { $0 == 47 || $0 == 63 || $0 == 35 } ?? usual
        for i in stride(from: usual - 1, to: path, by: -1) where [39, 0x2019, 0x2013, 44, 59, 91, 124].contains(s[i]) {
            if shorter >= most { break }
            let t = trim(s, from, i)
            if t > path, add(t) { shorter += 1 }
        }
        return out.filter { $0 > from }
    }

    // MARK: What a text holds

    /// An address as it is opened: `&amp;` of a page is a plain sign, and the scheme is written small.
    static func clean(_ url: String) -> String {
        guard let r = url.range(of: "://") else { return plainSigns(url) }
        return url[..<r.lowerBound].lowercased() + plainSigns(String(url[r.lowerBound...]))
    }
    private static let code = Finder("(?i)&(?:amp|#38|#x26);|&(?:#39|#x27|apos);|&#x2f;")
    private static func plainSigns(_ s: String) -> String {
        s.utf8.contains(38) ? code.replacing(s) { m in switch m[0].lowercased() { case "&amp;", "&#38;", "&#x26;": "&"; case "&#x2f;": "/"; default: "'" } } : s
    }

    /// One reading of an address in a text. Not `usual`: the text has more or less there than a reader would take.
    struct Reading { var url: String, usual: Bool }

    /// The addresses in `text` as a reader sees them.
    static func all(_ text: String) -> [String] {
        let s = signs(text)
        var out: [String] = [], seen = Set<String>()
        each(s) { from, scheme, cell in
            let e = end(s, from, cell: cell), u = clean(words(s[scheme..<e]))
            if e > from, seen.insert(u).inserted { out.append(u) }
            return e
        }
        return out
    }

    /// Every reading of the addresses that a source writes. `bare`: also those without `https://`, as people and papers write them.
    static func of(_ source: String, bare: Bool) -> [Reading] {
        let text = plain(source), s = signs(text)
        var out: [Reading] = [], at: [String: Int] = [:]
        func add(_ before: String, _ start: Int, _ from: Int, _ cell: Bool) -> Int {
            let l = ends(s, from, cell: cell)
            for (n, e) in l.enumerated() {
                let u = clean(before + words(s[start..<e]))
                if let i = at[u] { if n == 0 { out[i].usual = true } } else { at[u] = out.count; out.append(Reading(url: u, usual: n == 0)) }
            }
            return l.first ?? from
        }
        each(s) { from, scheme, cell in add("", scheme, from, cell) }
        if bare {
            var at = 0, cell = false
            for i in short.places(text).map(\.location) {
                if i >= at { cell = inRow(s, at, i, cell); at = add("https://", i, i, cell) } else { _ = add("https://", i, i, cell) }
            }
        }
        return out
    }
    private static func each(_ s: Signs, _ take: (_ from: Int, _ scheme: Int, _ cell: Bool) -> Int) {
        var i = 0, cell = false
        while i < s.count {
            if s[i] | 32 == 104, let from = scheme(s, i) { i = max(take(from, i, cell), from) } else {
                if s[i] == 124 { cell = true } else if s[i] == 10 { cell = false }
                i += 1
            }
        }
    }
    /// Whether a `|` stands before `to` in its line, outside of an address. `was`: one stood before `from`.
    private static func inRow(_ s: Signs, _ from: Int, _ to: Int, _ was: Bool) -> Bool {
        for i in stride(from: to - 1, through: from, by: -1) { if s[i] == 124 { return true }; if s[i] == 10 { return false } }
        return was
    }

    /// Text that stands in JSON has its own way to write some signs.
    private static func plain(_ s: String) -> String {
        s.utf8.contains(92) ? escape.replacing(s) { m in switch m[0].lowercased() { case "\\/": "/"; case "\\u0026": "&"; case "\\u0027": "'"; case "\\u003d": "="; case "\\\"": "\""; default: "\n" } } : s
    }
    private static let escape = Finder(#"(?i)\\(?:u0026|u0027|u003d|[/"nrt])"#)

    /// `teehaus.example/tea`, `192.168.1.5:3000`, `localhost:3000` and `nas:8080/admin`.
    private static let shortWords = {
        let word = #"[\p{L}\p{N}](?:[\p{L}\p{N}-]*[\p{L}\p{N}])?"#
        return #"(?<![\p{L}\p{N}_@/.:-])(?:\d{1,3}(?:\.\d{1,3}){3}(?::\d{1,5})?|(?:"# + word + #"\.)+(?:xn--[a-z0-9-]+|\p{L}{2,24})(?::\d{1,5})?|localhost(?::\d{1,5})?|\p{L}[\p{L}\p{N}-]*:(?:\d{4,5}|\d{2,5}(?=/)))(?![\p{L}\p{N}_@-]|\.\d)"#
    }()
    private static let short = Finder(shortWords), shortStart = Finder("^" + shortWords)
    /// The start of an address without its scheme, for a link of an answer that was written like that.
    static func isShort(_ to: String) -> Bool { !to.contains(where: \.isWhitespace) && shortStart.hit(to) }

    enum Site: Equatable { case none, open, at(Int) }
    /// The name of a site has no more signs.
    private static let name = 255
    /// Other alphabets have no blanks between words, so a whole sentence would wait for its end.
    private static func inName(_ u: UInt16) -> Bool { u < 0x250 && isWord(u) }
    /// Whether an address without its scheme can begin behind `u`.
    static func startsAfter(_ u: UInt16) -> Bool { !inName(u) && ![95, 64, 47, 46, 58, 45].contains(u) }
    /// Where the name of a site ends that begins at `i` without a scheme and has a path or a question behind it. `open`: the next words decide,
    /// unless this is `all`. A name alone can be a file, such as `main.py`.
    static func site(_ s: Signs, _ i: Int, all: Bool = true) -> Site {
        guard i < s.count, inName(s[i]) else { return .none }
        var e = i
        while e < s.count, e - i <= name, inName(s[e]) || s[e] == 45 || s[e] == 46 || s[e] == 58 { e += 1 }
        if e == s.count { return all ? .none : .open }
        return [47, 63, 35].contains(s[e]) && shortStart.places(words(s[i...e])).first?.length == e - i ? .at(e) : .none
    }

    // MARK: Which name the same place

    /// Its parts, each in one way of writing.
    struct Parts { var host: String, port: String, path: String, query: [(String, String)], place: String; var site: String { host + port } }

    static func parts(_ link: String) -> Parts? {
        let s = Array(plainSigns(link.trimmingCharacters(in: .whitespacesAndNewlines)).utf8), n = s.count
        func starts(_ w: String) -> Bool { let w = Array(w.utf8); return n > w.count && w.indices.allSatisfy { s[$0] == w[$0] || s[$0] | 32 == w[$0] } }
        guard isWeb(link.trimmingCharacters(in: .whitespacesAndNewlines)) else { return nil }
        let from = starts("https://") ? 8 : 7
        let at = s[from...].firstIndex { $0 == 47 || $0 == 63 || $0 == 35 } ?? n
        var name = s[from..<at], port = ""
        if let colon = name.lastIndex(of: 58) {
            let number = name[(colon + 1)...]
            if number.allSatisfy({ $0 >= 48 && $0 <= 57 }) {
                let p = String(decoding: number.drop { $0 == 48 }, as: UTF8.self)
                if !p.isEmpty, p != (from == 8 ? "443" : "80") { port = ":" + p }
                name = name[..<colon]
            }
        }
        let place = s[at...].firstIndex(of: 35) ?? n, asked = s[at..<place].firstIndex(of: 63) ?? place
        var query: [(String, String)] = []
        if asked < place {
            for p in s[(asked + 1)..<place].flatMap({ $0 == 43 ? Array("%20".utf8) : [$0] }).split(separator: 38) {
                let cut = p.firstIndex(of: 61) ?? p.endIndex, a = one(p[..<cut], "&=+#%"), b = one(p[min(cut + 1, p.endIndex)...], "&=+#%")
                if !a.isEmpty || !b.isEmpty { query.append((a, b)) }
            }
        }
        return Parts(host: host(name), port: port, path: one(flat(s[at..<asked])[...], "/?#%"), query: query, place: one(s[min(place + 1, n)...], "%"))
    }

    private static func host(_ name: ArraySlice<UInt8>) -> String {
        var h = one(name, "@:/?#").lowercased()
        while h.hasSuffix(".") { h.removeLast() }
        if h.hasPrefix("www.") { h.removeFirst(4) }
        return h.utf8.allSatisfy { $0 < 128 } ? h : URLComponents(string: "http://\(h)/")?.encodedHost?.lowercased() ?? h
    }

    /// `s` with every sign written as itself, whether it came as a code or not. Those of `keep` mean something else as a code and stay one.
    private static func one(_ s: ArraySlice<UInt8>, _ keep: String) -> String {
        if s.allSatisfy({ $0 < 128 && $0 != 37 }) { return String(decoding: s, as: UTF8.self) }
        func hex(_ b: UInt8) -> UInt8? { switch b { case 48...57: b - 48; case 65...70: b - 55; case 97...102: b - 87; default: nil } }
        let keep = Set(keep.utf8), digits = Array("0123456789ABCDEF".utf8)
        var out: [UInt8] = [], big: [UInt8] = [], i = s.startIndex
        while i < s.endIndex {
            guard s[i] == 37, i + 2 < s.endIndex, let a = hex(s[i + 1]), let b = hex(s[i + 2]) else { out.append(s[i]); big.append(s[i]); i += 1; continue }
            let c = a * 16 + b, code: [UInt8] = [37, digits[Int(a)], digits[Int(b)]]
            if c <= 32 || c == 127 || c < 128 && keep.contains(c) { out += code } else { out.append(c) }
            big += code; i += 3
        }
        // Bytes of another alphabet are no text, so they stay as they were sent.
        return String(validating: out, as: UTF8.self) ?? String(decoding: big, as: UTF8.self)
    }

    /// A path without its `.` and `..`, as a browser reads it.
    private static func flat(_ path: ArraySlice<UInt8>) -> [UInt8] {
        let text = String(decoding: path, as: UTF8.self)
        guard text.contains("/.") || text.contains("/%2") else { return Array(path) }
        var out: [Substring] = []
        for p in text.split(separator: "/", omittingEmptySubsequences: false).dropFirst() {
            switch p.lowercased().replacingOccurrences(of: "%2e", with: ".") {
            case ".": continue
            case "..": _ = out.popLast()
            default: out.append(p)
            }
        }
        return Array(("/" + out.joined(separator: "/")).utf8)
    }
}
