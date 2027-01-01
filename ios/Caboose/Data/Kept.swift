import Foundation

/// What of a call may be saved with a chat, in the steps under an answer and in what the next turn sends again (`KeptTurn`). The results of a connected server can come from a mailbox or a password store, and nothing
/// says which, so codes, passwords and the addresses of sign-in links are taken out of them. The app's own tools keep what they said,
/// because it is the user's own data in the user's own chat or comes from the open web. Only private keys and the tokens of well-known
/// services are taken out there too. The rules and their tests are those of the Android app, see docs/architecture/context-engine.md.
nonisolated enum Kept {
    static let hidden = "[not kept]"
    /// The tools whose results stay. A new tool has to be thought about.
    static let whole: Set<String> = Set([SkillTool.name, "web_search", "web_fetch", "memory_save", "memory_search", "image_generate", "calendar_add", "calendar_change", "reminder_add", "alarm_set", "timer_set", ContactsRead.name, PastChats.name, Cards.name, DocWrite.name, DocRead.name, MapLink.name, Research.name, CodeRun.name, "bill_read", LetterTool.name, ShopTool.name, WatchTool.name, Clip.name, ReadOut.name, SelfHelp.statusName, SelfHelp.changeName, WeatherTool.name, SetUpLinkTool.name, NotForMeTool.name]).union(BrowserTools.names)

    /// The tools whose results come from other people, so they are treated like those of a connected server.
    static let blanked: Set<String> = MailTools.names.union([Delegate.name, CalendarRead.name]).union(ComputerTools.names)
    /// What Nowledge Mem holds is the user's own data too.
    private static func stays(_ tool: String) -> Bool { whole.contains(tool) || MemTools.names.contains(tool) }
    /// The tools whose results are gone after the answer, with what the person reads in their place.
    static let gone = [WhereTool.name: "Position read. Not kept.", NearTool.name: "The details of the trip are not kept."]

    /// `words` as the next turn may see them. Doing it twice gives the same.
    static func result(_ tool: String, _ words: String) -> String { gone[tool] == nil ? clean(tool, words) : goneWords }
    static let goneWords = "[Not kept after the answer. Call the tool again if it is needed.]"
    /// `words` as a step may hold them. Why nothing was read is in the app's own words, and stays.
    static func step(_ tool: String, _ words: String, _ state: Step.State) -> String {
        guard let line = gone[tool], !words.isEmpty, state == .done, words != WhereTool.named else { return clean(tool, words) }
        return line
    }
    private static func clean(_ tool: String, _ words: String) -> String { stays(tool) || tool == MoreTools.name ? keys(words) : blank(words) }

    static func saved(_ s: Step) -> Step {
        var s = s
        s.arguments = arguments(s.tool, s.arguments)
        if let finds = s.finds, !finds.allSatisfy(stays) { s.finds = finds.filter(stays) }
        if let parts = s.parts, !parts.isEmpty {
            s.result = ""
            s.parts = parts.map { p in
                var p = p
                p.name = blank(p.name)
                p.said = String(blank(p.said).prefix(400))
                return p
            }
            return s
        }
        // The words of a day come from mails too, so they follow the same rule as the result.
        if var c = s.card, blanked.contains(s.tool) {
            c.title = blank(c.title)
            c.rows = c.rows.map { var r = $0; r.text = blank(r.text); r.sub = blank(r.sub); return r }
            s.card = c
        }
        s.result = step(s.tool, s.result, s.state)
        if let c = s.readPage {
            var card = c
            card.title = keys(c.title)
            card.excerpt = keys(c.excerpt)
            card.reason = keys(c.reason)
            s.readPage = card
        }
        return s
    }

    /// What a call sent can hold a password too. It stays JSON, because the steps of an old chat are read from it.
    static func arguments(_ tool: String, _ raw: String) -> String {
        guard let all = JSON.parse(raw) else { return clean(tool, raw) }
        let server = !stays(tool)
        func tidy(_ j: JSON) -> JSON {
            switch j {
            case .string(let s): .string(clean(tool, s))
            case .array(let a): .array(a.map(tidy))
            case .object(let f): .object(f.map { .init($0.key, server && $0.value != .null && secretName.hit($0.key) ? .string(hidden) : tidy($0.value)) })
            default: j
            }
        }
        let now = tidy(all)
        return now == all ? raw : now.encoded
    }

    /// What an earlier version kept of a turn, by the rules of now.
    static func again(_ t: KeptTurn) -> KeptTurn {
        var t = t
        for r in t.rounds.indices {
            for c in t.rounds[r].calls.indices {
                let call = t.rounds[r].calls[c]
                t.rounds[r].calls[c].arguments = arguments(call.name, call.arguments); t.rounds[r].calls[c].result = result(call.name, call.result)
            }
        }
        return t
    }

    // MARK: Finding secrets

    private static let keyBlocks = [
        #"-----BEGIN [A-Z ]*PRIVATE KEY-----[\s\S]*?(-----END [A-Z ]*PRIVATE KEY-----|$)"#,
        #"\b(sk-[A-Za-z0-9_-]{16,}|gh[pousr]_[A-Za-z0-9]{20,}|github_pat_[A-Za-z0-9_]{20,}|xox[abprs]-[A-Za-z0-9-]{10,}|AKIA[A-Z0-9]{16}|AIza[A-Za-z0-9_-]{30,}|eyJ[A-Za-z0-9_-]{10,}\.[A-Za-z0-9_-]{10,}\.[A-Za-z0-9_-]+)"#,
    ].map { Finder($0) }
    private static let names = #"password|passwort|passwd|passcode|pin|secret|api[ _-]?key|access[ _-]?token|token"#
    private static let stopIs = #"not|wrong|invalid|expired|missing|empty|blank|locked|blocked|rejected|refused|accepted|saved|stored|changed|reset|hidden|shown|visible|correct|incorrect|right|good|bad|fine|ok|okay|still|always|never|also|already|just|very|too|here|there|working|broken|gone|lost|used|required|needed|optional|enabled|disabled|turned|being|getting|failing|failed|taken|sent|the|this|that|your|our|their|all|now|only|even|set|off|out|old|new|weak|strong|short|long|different|same|ready|done|cleared|deleted|removed|forgotten|masked|hard|easy|unknown|denied|revoked|paused|pending|copied|pasted|typed|entered|synced|shared|asked|checked|seen|kept|filled"#
    private static let appPassword = #"[A-Za-z0-9]{4}(?:[ \t]+[A-Za-z0-9]{4}){2,3}\b|\d{4}(?:[ \t]+\d{4})+\b"#
    /// The name of a field that holds a secret, with what people write before it, such as db_password and userPassword.
    private static let secretField = #"(?:[\w .-]{0,40}?(?:password|passwort|passwd|passphrase|passcode|secret|(?:api|secret|private|access)[ _-]?key|(?:access|refresh|auth|bearer|session|id)[ _-]?token)|(?:[\w .-]{0,40}[ _.-])?(?:pin|pwd|otp))"#
    /// Such a field in JSON, or in JSON inside a string, with all of its value: a password can have spaces and commas. The end can be cut off.
    private static let field = Finder(#"(?is)((\\*)"\#(secretField)\2"\s*:\s*\2")(?!\[not|\2").*?(?=(?<!\\)\2"|$)"#)
    /// In a call, where a code is as secret as a password.
    private static let secretName = Finder(#"(?i)^(?:\#(secretField)|token|code|(?:verification|security|login|one[ _-]?time|auth|sms)[ _-]?code)$"#)
    /// The quotes are those of JSON.
    private static let named = Finder(#"(?i)(\b(?:\#(names))\b(?:\\?"?\s*(?:is\s*)?[:=]\s*\\?"?|\s+is\s+(?!(?:\#(stopIs))\b)))(?!\[not)(?:\#(appPassword)|[^\s"\\<,;}\]]{4,})"#)
    private static let link = Finder(#"https?://[^\s<>"')\]]+"#)
    /// Words of a sign-in, also as a part of another one, as in `authkey`. They say something only beside a value that no person wrote: `/how-to-reset-your-router` is a page like any other.
    private static let signIn = Finder("(?i)(sign|log)[ _-]?in|(?<![a-z])(sign|log)[ _-]?on(?![a-z])|verif|confirm|reset|magic|token|otp|auth")
    private static let inner = Finder("(?<=[a-z0-9])(?=[A-Z])|%[0-9A-Fa-f]{2}")
    /// A value in an address whose name says that it is a secret, however short it is. A `pageToken` only names the next page.
    private static let codeField = Finder(#"(?i)[?&#;](?:\#(secretField)|[\w.-]{0,40}(?<!page)(?<!page[_.-])token|(?:(?:auth|login)[_-]?)?key|(?:(?:verification|verify|activation|confirmation|confirm|reset|security|login|access|magic|invite|one[_-]?time|auth|sms|otp)[_-]?)?code)=[^&#;]"#)
    /// The signs of a query in an address that stands inside another one, or in JSON.
    private static let packed = Finder(#"(?i)%(?:25)*(3f|26|3d|23)|\\u00(26|3d)"#)
    private static func unpack(_ url: String) -> String {
        packed.replacing(url) { m in switch (m[1] + m[2]).lowercased() { case "3f": "?"; case "26": "&"; case "3d": "="; default: "#" } }
    }
    private static func signsIn(_ url: String) -> Bool { codeField.hit(unpack(url)) || signIn.hit(inner.replacing(url) { _ in "-" }) && holdsSecret(url) }

    private static let code = Finder("%[0-9A-Fa-f]{2}"), piece = Finder("[A-Za-z]+|[0-9]+"), hump = Finder("[A-Z]?[a-z]+|[A-Z]+")
    /// No word sounds like that, apart from a few very long ones.
    private static let noSound = Finder("(?i)[b-df-hj-np-tv-xz]{5}")
    /// A value with so many signs outside of words was made by a machine. The number of an article or of a post has fewer.
    private static let random = 15
    /// Whether `v` looks generated rather than written as words or a plain number.
    static func isRandom(_ v: String) -> Bool {
        let l = code.replacing(v) { _ in "-" }.split { !($0.isASCII && ($0.isLetter || $0.isNumber)) }.map(String.init)
        let all = l.reduce(0) { $0 + $1.count }, odd = l.filter { !isWord($0) }.reduce(0) { $0 + $1.count }
        // One with dashes in it can have a part that looks like a word by chance.
        return odd >= random || all >= random && odd * 5 >= all * 4
    }
    /// Whether a part of the path or a value in `url` looks random. A readable one such as `a-long-list-of-recipes` does not.
    private static func holdsSecret(_ url: String) -> Bool {
        guard let from = url.range(of: "://")?.upperBound else { return false }
        return url[from...].split(omittingEmptySubsequences: false) { "/?&=#".contains($0) }.dropFirst().contains { isRandom(String($0)) }
    }
    /// Letters with the shape of words, such as `iPhone`, with a number before or after them, or a number: that of an order or an article can be long.
    private static func isWord(_ s: String) -> Bool {
        func parts(_ f: Finder, _ s: String) -> [String] { f.groups(s).compactMap(\.first).compactMap(\.self) }
        let l = parts(piece, s), letters = l.filter { $0.first?.isLetter == true }
        guard let w = letters.first else { return true }
        if l.count > 2 || letters.count > 1 || w.count >= random && noSound.hit(w) { return false }
        let h = parts(hump, w)
        return h.count == 1 || w.count >= 4 * h.count && h.count { !$0.lowercased().contains { "aeiouy".contains($0) } } < 2
    }
    /// Whether an address may stay with a chat, by the rules of `result` for text from other people.
    static func mayStay(_ url: String) -> Bool { blank(url) == url }
    /// The words of an answer hold its links whole, so leaving one out of the step hides nothing and only makes it a dead one in the next turn.
    private static func stays(_ f: FoundLinks.Found) -> Bool { f.answered == true || mayStay(f.url) }

    private static func keys(_ s: String) -> String { keyBlocks.reduce(s) { t, f in f.replacing(t) { _ in hidden } } }

    static func blank(_ s: String) -> String {
        var t = link.replacing(keys(s)) { m in
            signsIn(m[0]) && !m[0].contains("/[not") ? m[0].split(separator: "/", omittingEmptySubsequences: false).prefix(3).joined(separator: "/") + "/\(hidden)" : m[0]
        }
        // The digits of an address that may stay are no code, unless they stand beside it too.
        let codes = Self.codes(link.replacing(t) { String(repeating: " ", count: $0[0].utf16.count) })
        t = named.replacing(field.replacing(t) { $0[1] + hidden }) { $0[1] + hidden }
        // The longest first, so that a code inside another one does not break it.
        for c in codes.sorted(by: { $0.count > $1.count }) { t = Finder("(?<![A-Za-z0-9])\(c)(?![A-Za-z0-9])").replacing(t) { _ in hidden } }
        return t
    }

    private static let keyword = Finder(#"(?i)\b(code|verification|one-time|otp|passcode|security code|sign in|login|log in)\b"#)
    private static let shapes = [#"(?<![A-Za-z0-9/.:,\-$#£€])\d{4,8}(?![A-Za-z0-9/:\-]|[.,]\d)"#, #"(?<![A-Za-z0-9])(?=[A-Z0-9]*\d)(?=[A-Z0-9]*[A-Z])[A-Z0-9]{6,8}(?![A-Za-z0-9])"#].map { Finder($0) }
    private static let phoneBefore = Finder(#"\d[ \-]$"#), phoneAfter = Finder(#"^[ \-]\d"#)
    private static let countBefore = Finder(#"(?i)(#|ref\.?:?\s?|\$)\s*$"#), countAfter = Finder(#"(?i)^\s?(usd|eur|gbp|dollars?|euros?|%|am|pm)\b"#)
    private static let errorBefore = Finder(#"(?i)\b(?:error|err|errno|status|fehler)(?:[ _-]?code)?\s*[:=]?\s*$"#)

    /// What looks like a code for one use: within 80 characters after a word that announces one, and no year, price, error code or phone number.
    private static func codes(_ s: String) -> Set<String> {
        let text = s as NSString
        var out = Set<String>()
        for k in keyword.places(s) {
            let window = text.substring(with: NSRange(location: k.upperBound, length: min(80, text.length - k.upperBound))), w = window as NSString
            for r in shapes.flatMap({ $0.places(window) }) {
                let v = w.substring(with: r), before = w.substring(to: r.lowerBound), after = w.substring(from: r.upperBound)
                let absStart = k.upperBound + r.lowerBound
                let fullBefore = text.substring(with: NSRange(location: max(0, absStart - 32), length: absStart - max(0, absStart - 32)))
                if v.count == 4, let year = Int(v), (1990...2100).contains(year) { continue }
                if phoneBefore.hit(before) || phoneAfter.hit(after) || countBefore.hit(before) || errorBefore.hit(fullBefore) || countAfter.hit(after) { continue }
                out.insert(v)
            }
        }
        return out
    }
}

/// A pattern as both apps write it.
nonisolated struct Finder {
    private let r: NSRegularExpression
    init(_ pattern: String) { r = try! NSRegularExpression(pattern: pattern) }
    private func all(_ s: String) -> NSRange { NSRange(location: 0, length: (s as NSString).length) }
    func places(_ s: String) -> [NSRange] { r.matches(in: s, range: all(s)).map(\.range) }
    func hit(_ s: String) -> Bool { r.firstMatch(in: s, range: all(s)) != nil }
    /// Each match and its groups. A group that took no part is nil.
    func groups(_ s: String) -> [[String?]] {
        let text = s as NSString
        return r.matches(in: s, range: all(s)).map { m in (0..<m.numberOfRanges).map { m.range(at: $0).location == NSNotFound ? nil : text.substring(with: m.range(at: $0)) } }
    }
    /// Walks the matches in order until `body` says false, without building them all first.
    func until(_ s: String, _ body: ([String?]) -> Bool) {
        let text = s as NSString
        r.enumerateMatches(in: s, range: all(s)) { m, _, stop in
            guard let m else { return }
            let g = (0..<m.numberOfRanges).map { m.range(at: $0).location == NSNotFound ? nil : text.substring(with: m.range(at: $0)) }
            if !body(g) { stop.pointee = true }
        }
    }
    /// `with` gets the whole match and its groups.
    func replacing(_ s: String, _ with: ([String]) -> String) -> String {
        let text = s as NSString
        var out = "", at = 0
        for m in r.matches(in: s, range: all(s)) {
            out += text.substring(with: NSRange(location: at, length: m.range.lowerBound - at))
            out += with((0..<m.numberOfRanges).map { m.range(at: $0).location == NSNotFound ? "" : text.substring(with: m.range(at: $0)) })
            at = m.range.upperBound
        }
        return out + text.substring(from: at)
    }
}
