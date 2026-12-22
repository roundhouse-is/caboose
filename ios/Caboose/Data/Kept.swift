import Foundation

/// What of a call may be saved with a chat, in the steps under an answer and in what the next turn sends again (`KeptTurn`). The results of a connected server can come from a mailbox or a password store, and nothing
/// says which, so codes, passwords and the addresses of sign-in links are taken out of them. The app's own tools keep what they said,
/// because it is the user's own data in the user's own chat or comes from the open web. Only private keys and the tokens of well-known
/// services are taken out there too. The rules and their tests are those of the Android app, see docs/architecture/context-engine.md.
nonisolated enum Kept {
    static let hidden = "[not kept]"
    /// The tools whose results stay. A new tool has to be thought about.
    static let whole: Set<String> = Set([SkillTool.name, "web_search", "web_fetch", "memory_save", "memory_search", "image_generate", "calendar_add", "reminder_add", "alarm_set", "timer_set", ContactsRead.name, PastChats.name, Cards.name, DocWrite.name, DocRead.name, MapLink.name, Research.name, CodeRun.name, "bill_read", LetterTool.name, ShopTool.name, Clip.name, ReadOut.name, SelfHelp.statusName, SelfHelp.changeName, WeatherTool.name, SetUpLinkTool.name, NotForMeTool.name]).union(BrowserTools.names)

    /// The tools whose results come from other people, so they are treated like those of a connected server.
    static let blanked: Set<String> = MailTools.names.union([Delegate.name, CalendarRead.name])
    /// What Nowledge Mem holds is the user's own data too.
    private static func stays(_ tool: String) -> Bool { whole.contains(tool) || MemTools.names.contains(tool) }
    /// The tools whose results are gone after the answer, with what the person reads in their place.
    static let gone = [WhereTool.name: "Position read. Not kept.", NearTool.name: "The details of the trip are not kept."]

    /// `words` as the next turn may see them. Doing it twice gives the same.
    static func result(_ tool: String, _ words: String) -> String { gone[tool] == nil ? clean(tool, words) : "[Not kept after the answer. Call the tool again if it is needed.]" }
    /// `words` as a step may hold them. Why nothing was read is in the app's own words, and stays.
    static func step(_ tool: String, _ words: String, _ state: Step.State) -> String {
        guard let line = gone[tool], !words.isEmpty, state == .done, words != WhereTool.named else { return clean(tool, words) }
        return line
    }
    private static func clean(_ tool: String, _ words: String) -> String { stays(tool) || tool == MoreTools.name ? keys(words) : blank(words) }

    static func saved(_ s: Step) -> Step {
        var s = s
        s.arguments = arguments(s.tool, s.arguments)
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
    private static let names = #"password|passwort|passwd|passcode|pin|secret|api[ _-]?key|access[ _-]?token"#
    /// The name of a field that holds a secret, with what people write before it, such as db_password and userPassword.
    private static let secretField = #"(?:[\w .-]{0,40}?(?:password|passwort|passwd|passphrase|passcode|secret|(?:api|secret|private|access)[ _-]?key|(?:access|refresh|auth|bearer|session|id)[ _-]?token)|(?:[\w .-]{0,40}[ _.-])?(?:pin|pwd|otp))"#
    /// Such a field in JSON, or in JSON inside a string, with all of its value: a password can have spaces and commas. The end can be cut off.
    private static let field = Finder(#"(?is)((\\*)"\#(secretField)\2"\s*:\s*\2")(?!\[not|\2").*?(?=(?<!\\)\2"|$)"#)
    /// In a call, where a code is as secret as a password.
    private static let secretName = Finder(#"(?i)^(?:\#(secretField)|token|code|(?:verification|security|login|one[ _-]?time|auth|sms)[ _-]?code)$"#)
    /// The quotes are those of JSON.
    private static let named = Finder(#"(?i)(\b(?:\#(names))\b\\?"?\s*(?:is\s*)?[:=]\s*\\?"?)(?!\[not)([^\s"\\<,;}\]]{4,})"#)
    private static let link = Finder(#"https?://[^\s<>"')\]]+"#)
    private static let signIn = Finder(#"(?i)(sign|log)[ _-]?in|verify|confirm|reset|magic|token|otp|auth"#)

    private static func keys(_ s: String) -> String { keyBlocks.reduce(s) { t, f in f.replacing(t) { _ in hidden } } }

    private static func blank(_ s: String) -> String {
        var t = link.replacing(keys(s)) { m in
            signIn.hit(m[0]) && !m[0].contains("/[not") ? m[0].split(separator: "/", omittingEmptySubsequences: false).prefix(3).joined(separator: "/") + "/\(hidden)" : m[0]
        }
        let codes = Self.codes(t)
        t = named.replacing(field.replacing(t) { $0[1] + hidden }) { $0[1] + hidden }
        // The longest first, so that a code inside another one does not break it.
        for c in codes.sorted(by: { $0.count > $1.count }) { t = Finder("(?<![A-Za-z0-9])\(c)(?![A-Za-z0-9])").replacing(t) { _ in hidden } }
        return t
    }

    private static let keyword = Finder(#"(?i)\b(code|verification|one-time|otp|passcode|security code|sign in|login|log in)\b"#)
    private static let shapes = [#"(?<![A-Za-z0-9/.:,\-$#£€])\d{4,8}(?![A-Za-z0-9/:\-]|[.,]\d)"#, #"(?<![A-Za-z0-9])(?=[A-Z0-9]*\d)(?=[A-Z0-9]*[A-Z])[A-Z0-9]{6,8}(?![A-Za-z0-9])"#].map { Finder($0) }
    private static let phoneBefore = Finder(#"\d[ \-]$"#), phoneAfter = Finder(#"^[ \-]\d"#)
    private static let countBefore = Finder(#"(?i)(#|ref\.?:?\s?|\$)\s*$"#), countAfter = Finder(#"(?i)^\s?(usd|eur|gbp|dollars?|euros?|%|am|pm)\b"#)

    /// What looks like a code for one use: within 80 characters after a word that announces one, and no year, price or phone number.
    private static func codes(_ s: String) -> Set<String> {
        let text = s as NSString
        var out = Set<String>()
        for k in keyword.places(s) {
            let window = text.substring(with: NSRange(location: k.upperBound, length: min(80, text.length - k.upperBound))), w = window as NSString
            for r in shapes.flatMap({ $0.places(window) }) {
                let v = w.substring(with: r), before = w.substring(to: r.lowerBound), after = w.substring(from: r.upperBound)
                if v.count == 4, let year = Int(v), (1990...2100).contains(year) { continue }
                if phoneBefore.hit(before) || phoneAfter.hit(after) || countBefore.hit(before) || countAfter.hit(after) { continue }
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
