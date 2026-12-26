import Foundation
import Network

/// What a mail server that keeps to RFC 3501 takes: no letter outside ASCII, but in a literal.
nonisolated struct StrictLines {
    private var line: [UInt8] = [], literal = 0
    /// Whether it takes `d`, which goes on where the last one ended.
    mutating func takes(_ d: Data) -> Bool {
        for b in d {
            if literal > 0 { literal -= 1; continue }
            if b > 127 { return false }
            line.append(b)
            if b == 10 { literal = Self.literal(String(decoding: line, as: UTF8.self).replacing("\r\n", with: "")) ?? 0; line = [] }
        }
        return true
    }
    /// The bytes that follow a line which ends with their number.
    static func literal(_ l: String) -> Int? { l.firstMatch(of: /\{(\d+)\}$/).flatMap { Int($0.1) } }
    static func quoted(_ s: String) -> String { "\"" + s.replacing("\\", with: "\\\\").replacing("\"", with: "\\\"") + "\"" }
}

/// A small IMAP and SMTP server for tests, without TLS. It holds a few mails and keeps what it was sent. As a strict server does, it refuses a letter
/// outside ASCII that is not in a literal, and one in a search without its charset. `commands` has each literal as a quoted string.
nonisolated final class MailStandIn: @unchecked Sendable {
    let password: String
    let oauthToken: String?
    /// A file of a mail. With an `id` it stands inside the mail with that Content-ID, as a logo does, else it is an attachment.
    struct File { let name: String, type: String, data: Data; var id: String? }
    /// The files of each mail, by its number from 1.
    private let files: [Int: [File]]
    private let sifts: Bool
    private var held: [String]
    private var imap: NWListener!, smtp: NWListener!
    private let queue = DispatchQueue(label: "mail-stand-in"), lock = NSLock()
    private var said: [String] = [], mail: [String] = [], put: [String] = [], no: [String: String?] = [:]
    /// From now on every command that begins with `what`, or the `greeting`, gets this answer. Nil hangs up, and an empty one says nothing.
    func refuse(_ what: String, _ answer: String?) { lock.withLock { no[what] = .some(answer) } }
    func heal() { lock.withLock { no = [:] } }
    private func refusal(_ l: String) -> String?? { lock.withLock { no.first { l.hasPrefix($0.key) }.map(\.value) } }
    /// The two ports, as the app is told them.
    var ports: String { "\(imap.port!.rawValue):\(smtp.port!.rawValue)" }
    var imapPort: Int { Int(imap.port!.rawValue) }
    var smtpPort: Int { Int(smtp.port!.rawValue) }
    /// What the app said to both, without the password.
    var commands: [String] { lock.withLock { said } }
    private var mails: [String] { lock.withLock { shelves.map { $0.folders[at] ?? [] } ?? held } }
    /// Several folders in place of the one: what LIST says of each, and their mails by its name. A header X-Flags holds the flags of a mail.
    private var shelves: (list: [String], folders: [String: [String]])?, at = "INBOX"
    func shelve(_ list: [String], _ folders: [String: [String]]) { lock.withLock { shelves = (list, folders.mapValues { $0.map { $0.replacing("\n", with: "\r\n") } }) } }
    private static func flags(_ m: String) -> String { m.firstMatch(of: /\r\nX-Flags: ([^\r]*)/).map { String($0.1) } ?? "" }
    /// One more comes in.
    func add(_ m: String) { lock.withLock { held.append(m.replacing("\n", with: "\r\n")) } }
    var sent: [String] { lock.withLock { mail } }
    /// What the app put into a folder of the mailbox, such as a draft.
    var saved: [String] { lock.withLock { put } }

    convenience init(password: String, oauthToken: String? = nil, _ mails: String..., files: [File] = []) throws { try self.init(password: password, oauthToken: oauthToken, mails: mails, files: files) }
    /// `files` go with the last mail, `each` with the mail of that number from 1.
    /// With `sifts` a search by sender, receiver, subject or words finds only the mails that have them, as a real server does.
    init(password: String, oauthToken: String? = nil, mails: [String], files: [File] = [], each: [Int: [File]] = [:], sifts: Bool = false, ports: NWListener.Ports = .run) throws {
        self.password = password; self.oauthToken = oauthToken; self.sifts = sifts
        var all = each
        if !files.isEmpty, !mails.isEmpty { all[mails.count, default: []] += files }
        self.files = all
        held = mails.enumerated().map { i, m in Self.parted(m, all[i + 1] ?? []).replacing("\n", with: "\r\n") }
        func open(_ greeting: String, imap: Bool) throws -> NWListener {
            try .opened({ .loopback() }, on: queue, ports: ports) { [weak self] c in
                guard let self else { return c.cancel() }
                c.start(queue: queue)
                if imap, let no = refusal("greeting") { guard let no else { return c.cancel() }; say(c, no) } else { say(c, greeting) }
                listen(Talk(c, imap: imap))
            }
        }
        imap = try open("* OK ready", imap: true); smtp = try open("220 ready", imap: false)
    }
    deinit { imap?.cancel(); smtp?.cancel() }

    private final class Talk { let c: NWConnection, imap: Bool; var fresh = true, had = Data(), open = "", literal: Int?, data: String?, tag = "", left = 0, oauthPending = false, at = "INBOX"; init(_ c: NWConnection, imap: Bool) { self.c = c; self.imap = imap } }
    private func say(_ c: NWConnection, _ lines: String...) { c.send(content: Data((lines.joined(separator: "\r\n") + "\r\n").utf8), completion: .contentProcessed { _ in }) }
    private func listen(_ t: Talk) {
        t.c.receive(minimumIncompleteLength: 1, maximumLength: 1 << 16) { [weak self] d, _, end, e in
            guard let self, let d, e == nil else { return t.c.cancel() }
            // A TLS hello is not a command, however its random bytes fall. It is hung up on, and nothing of it is kept.
            if t.fresh, d.starts(with: [0x16, 0x03]) { return t.c.cancel() }
            t.fresh = false
            t.had += d
            while true {
                if let n = t.literal {
                    guard t.had.count >= n else { break }
                    t.open += StrictLines.quoted(String(decoding: t.had.prefix(n), as: UTF8.self))
                    t.had = Data(t.had.dropFirst(n)); t.literal = nil
                }
                guard let r = t.had.range(of: Data("\r\n".utf8)) else { break }
                let line = Data(t.had[..<r.lowerBound]), words = String(decoding: line, as: UTF8.self)
                t.had = Data(t.had[r.upperBound...])
                if t.imap, t.left > 0 { keep(words, t) } else if t.imap, !t.oauthPending { command(words, strict: line.allSatisfy { $0 < 128 }, t) } else if t.imap { read(words, t) } else { take(words, t) }
            }
            if end { t.c.cancel() } else { listen(t) }
        }
    }
    /// One line of a command, which goes on after each literal.
    private func command(_ line: String, strict: Bool, _ t: Talk) {
        t.open += line
        let whole = t.open, tag = whole.prefix { $0 != " " }, rest = String(whole.dropFirst(tag.count + 1))
        guard strict else { t.open = ""; return say(t.c, "\(tag) BAD Could not parse command") }
        // The mail that is put into a folder is the only literal that is not a word.
        if let n = StrictLines.literal(line), rest.firstMatch(of: /^APPEND .+ \(.*\) \{\d+\}$/) == nil {
            t.open = String(whole.dropLast("{\(n)}".count)); t.literal = n
            return say(t.c, "+ go")
        }
        t.open = ""
        let letters = !rest.utf8.allSatisfy { $0 < 128 }
        if rest.hasPrefix("UID SEARCH"), letters, !rest.contains("CHARSET UTF-8 ") { return say(t.c, "\(tag) BAD Could not parse command") }
        if !rest.hasPrefix("LOGIN"), !rest.hasPrefix("AUTHENTICATE"), let no = refusal(rest) { note(rest); return answer(no, tag, t) }
        read(whole, t)
    }
    private func answer(_ no: String?, _ tag: Substring, _ t: Talk) { if let no { if !no.isEmpty { say(t.c, "\(tag) \(no)") } } else { t.c.cancel() } }
    private func note(_ l: String) { lock.withLock { said.append(l) } }

    private static func packed(_ f: File) -> String { f.data.base64EncodedString(options: [.lineLength76Characters, .endLineWithLineFeed]) }
    /// The mail `m` with `files` as the parts after its text. Its own type of plain text gives way to the one of several parts.
    private static func parted(_ m: String, _ files: [File]) -> String {
        guard !files.isEmpty, let end = m.range(of: "\n\n") else { return m }
        let head = m[..<end.lowerBound].split(separator: "\n", omittingEmptySubsequences: false).filter { !$0.lowercased().hasPrefix("content-type:") }.joined(separator: "\n")
        let parts = files.map { f in
            let place = f.id.map { "Content-ID: <\($0)>\nContent-Disposition: inline; filename=\"\(f.name)\"" } ?? "Content-Disposition: attachment; filename=\"\(f.name)\""
            return "Content-Type: \(f.type); name=\"\(f.name)\"\nContent-Transfer-Encoding: base64\n\(place)\n\n\(packed(f))"
        }
        return "\(head)\nContent-Type: multipart/mixed; boundary=B1\n\n" + (["Content-Type: text/plain; charset=utf-8\n\n\(m[end.upperBound...])"] + parts).map { "--B1\n\($0)\n" }.joined() + "--B1--\n"
    }
    /// The shape of the mail `uid`.
    private func structure(_ uid: Int) -> String {
        let text = "(\"TEXT\" \"PLAIN\" (\"CHARSET\" \"utf-8\") NIL NIL \"7BIT\" 20 1 NIL NIL NIL NIL)", l = files[uid] ?? []
        guard !l.isEmpty else { return text }
        return "(" + text + l.map { f in
            let type = f.type.split(separator: "/"), place = f.id == nil ? "ATTACHMENT" : "INLINE"
            return "(\"\(type[0])\" \"\(type[1])\" (\"NAME\" \"\(f.name)\") \(f.id.map { "\"<\($0)>\"" } ?? "NIL") NIL \"BASE64\" \(f.data.count * 78 / 57)\(type[0] == "text" ? " 1" : "") NIL (\"\(place)\" (\"FILENAME\" \"\(f.name)\")) NIL NIL)"
        }.joined() + " \"MIXED\" (\"BOUNDARY\" \"B1\") NIL NIL NIL)"
    }
    /// A day such as 20-Jan-2027 as a number that can be compared.
    private static func days(_ t: String) -> Int? {
        let p = t.lowercased().split(separator: "-"), names = ["jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec"]
        guard p.count == 3, let d = Int(p[0]), let m = names.firstIndex(of: String(p[1])), let y = Int(p[2]) else { return nil }
        return (y * 12 + m) * 31 + d
    }
    private static func fits(_ m: String, _ command: Substring) -> Bool {
        let head = (m.components(separatedBy: "\r\n\r\n").first ?? m).components(separatedBy: "\r\n")
        func header(_ n: String) -> String { head.filter { $0.lowercased().hasPrefix(n) }.joined().lowercased() }
        // The terms as the grammar has them: OR takes the two that follow, and a bracket holds several that all count.
        let words = command.matches(of: /"((?:[^"\\]|\\.)*)"|[()]|[^ ()"]+/).map { ($0.1.map { String($0).replacing(/\\(.)/) { $0.1 }.lowercased() }, String($0.0)) }
        var i = 0
        func text() -> String { defer { i += 1 }; return i < words.count ? words[i].0 ?? "" : "" }
        func one() -> Bool {
            guard i < words.count else { return true }
            let k = words[i].1
            i += 1
            switch k {
            case "NOT": return !one()
            case "OR": let a = one(), b = one(); return a || b
            case "(": var ok = true; while i < words.count, words[i].1 != ")" { ok = one() && ok }; i += 1; return ok
            case "FROM": return header("from:").contains(text())
            case "TO": return header("to:").contains(text())
            case "SUBJECT": return header("subject:").contains(text())
            case "HEADER": let n = i < words.count ? words[i].1.lowercased() + ":" : ""; i += 1; return header(n).contains(text())
            case "TEXT": return m.lowercased().contains(text())
            case "SINCE", "BEFORE":
                i += 1
                guard i <= words.count, let asked = days(words[i - 1].1), let sent = days(header("date:").replacing(/^date:\s*(\w+,)?\s*/, with: "").split(separator: " ").prefix(3).joined(separator: "-")) else { return true }
                return k == "SINCE" ? sent >= asked : sent < asked
            case "UNSEEN": return !flags(m).contains("\\Seen")
            case "UNDRAFT": return !flags(m).contains("\\Draft")
            default: return true
            }
        }
        var ok = true
        while i < words.count { ok = one() && ok }
        return ok
    }
    /// When a mail came: the day in its header where the server sifts, so that a test can have old and new ones.
    private func came(_ i: Int) -> String {
        let day = mails[i - 1].firstMatch(of: /\r\nDate: (?:\w+, )?(\d{1,2}) (\w{3}) (\d{4}) ([\d:]{8} [+-]\d{4})/)
        return sifts ? day.map { "\($0.1)-\($0.2)-\($0.3) \($0.4)" } ?? "11-Dec-2026 10:00:00 +0000" : "11-Dec-2026 10:00:00 +0000"
    }
    private func numbers(_ ids: Substring) -> [Int] {
        ids.split(separator: ",").flatMap { p in let l = p.split(separator: ":").compactMap { Int($0) }; return l.count == 2 ? Array(l[0]...l[1]) : l }.filter { mails.indices.contains($0 - 1) }
    }
    private static func uid(_ command: Substring) -> Int { command.firstMatch(of: /^UID FETCH (\d+)\s/).flatMap { Int($0.1) } ?? 0 }

    private static func bearerMatches(_ b64: String, expected: String) -> Bool {
        guard let d = Data(base64Encoded: b64) else { return false }
        let s = String(decoding: d, as: UTF8.self)
        return s.contains("\u{01}auth=Bearer \(expected)\u{01}\u{01}")
    }

    private func read(_ l: String, _ t: Talk) {
        if t.oauthPending {
            t.oauthPending = false
            return say(t.c, "\(t.tag) NO [AUTHENTICATIONFAILED] Invalid credentials")
        }
        let tag = l.prefix { $0 != " " }, rest = l.dropFirst(tag.count + 1)
        if rest.hasPrefix("LOGIN") {
            note("LOGIN")
            if let no = refusal("LOGIN") { return answer(no, tag, t) }
            return say(t.c, rest.hasSuffix(StrictLines.quoted(password)) ? "\(tag) OK in" : "\(tag) NO [AUTHENTICATIONFAILED] Invalid credentials (Failure)")
        }
        if rest.hasPrefix("AUTHENTICATE XOAUTH2 ") {
            note("AUTHENTICATE XOAUTH2")
            if let no = refusal("AUTHENTICATE") { return answer(no, tag, t) }
            let token = oauthToken ?? password
            let payload = String(rest.dropFirst("AUTHENTICATE XOAUTH2 ".count))
            if Self.bearerMatches(payload, expected: token) {
                return say(t.c, "\(tag) OK in")
            }
            t.tag = String(tag); t.oauthPending = true
            return say(t.c, "+ eyJzdGF0dXMiOiI0MDEifQ==")
        }
        note(String(rest))
        if let m = rest.wholeMatch(of: /EXAMINE "(.*)"/) {
            guard lock.withLock({ shelves.map { $0.folders[String(m.1)] != nil } ?? true }) else { return say(t.c, "\(tag) NO no such folder") }
            t.at = String(m.1)
        }
        lock.withLock { at = t.at }
        if rest.hasPrefix("LIST"), let list = lock.withLock({ shelves?.list }) { list.forEach { say(t.c, "* LIST \($0)") }; return say(t.c, "\(tag) OK done") }
        if rest.hasPrefix("APPEND"), let m = rest.firstMatch(of: /\{(\d+)\}$/), let n = Int(m.1) {
            t.tag = String(tag); t.left = n + 2; t.data = ""
            return say(t.c, "+ go")
        }
        // A search by number finds those, and any other finds all unless it sifts.
        if rest.hasPrefix("UID SEARCH") {
            // Only Gmail knows this word.
            if let m = rest.wholeMatch(of: /UID SEARCH UID ([\d,]+) X-GM-RAW "in:sent"/) {
                guard let sent = lock.withLock({ shelves?.folders["[Gmail]/Sent Mail"] }) else { return say(t.c, "\(tag) BAD unknown") }
                return say(t.c, "* SEARCH " + numbers(m.1).filter { sent.contains(mails[$0 - 1]) }.map(String.init).joined(separator: " "), "\(tag) OK done")
            }
            let asked = rest.firstMatch(of: /^UID SEARCH UID ([\d,]+)$/).map { $0.1.split(separator: ",").compactMap { Int($0) }.filter { mails.indices.contains($0 - 1) } }
            let all = mails.indices.map { $0 + 1 }.filter { !sifts || Self.fits(mails[$0 - 1], rest) }
            say(t.c, "* SEARCH " + (asked ?? all).map(String.init).joined(separator: " "), "\(tag) OK done")
        }
        else if let m = rest.wholeMatch(of: /UID FETCH ([\d,:]+) \(UID INTERNALDATE\)/) {
            for i in numbers(m.1) { say(t.c, "* \(i) FETCH (UID \(i) INTERNALDATE \"\(came(i))\")") }
            say(t.c, "\(tag) OK done")
        }
        else if let m = rest.firstMatch(of: /^UID FETCH ([\d,]+) \(UID FLAGS INTERNALDATE BODYSTRUCTURE BODY\.PEEK\[HEADER/) {
            for i in numbers(m.1) {
                let head = (mails[i - 1].components(separatedBy: "\r\n\r\n").first ?? "") + "\r\n\r\n"
                say(t.c, "* \(i) FETCH (UID \(i) FLAGS () INTERNALDATE \"\(came(i))\" BODYSTRUCTURE \(structure(i)) BODY[HEADER.FIELDS (FROM)] {\(head.utf8.count)}", head + ")")
            }
            say(t.c, "\(tag) OK done")
        }
        else if rest.contains("BODYSTRUCTURE") { let u = Self.uid(rest); say(t.c, "* 1 FETCH (UID \(u) BODYSTRUCTURE \(structure(u)))", "\(tag) OK done") }
        else if let m = rest.firstMatch(of: /BODY\.PEEK\[(\d+)\]/), let n = Int(m.1), case let u = Self.uid(rest), let l = files[u], l.indices.contains(n - 2) {
            let d = Self.packed(l[n - 2])
            say(t.c, "* 1 FETCH (UID \(u) BODY[\(n)]<0> {\(d.utf8.count)}", d + ")", "\(tag) OK done")
        }
        else if rest.hasPrefix("UID FETCH"), let ids = rest.split(separator: " ").dropFirst(2).first {
            for i in ids.split(separator: ",").compactMap({ Int($0) }) where mails.indices.contains(i - 1) {
                say(t.c, "* \(i) FETCH (UID \(i) FLAGS (\(Self.flags(mails[i - 1]))) INTERNALDATE \"11-Dec-2026 10:00:00 +0000\" BODY[]<0> {\(mails[i - 1].utf8.count)}", mails[i - 1] + ")")
            }
            say(t.c, "\(tag) OK done")
        } else { say(t.c, "\(tag) OK done") }
    }
    /// A line of a mail that is put into a folder of the mailbox.
    private func keep(_ l: String, _ t: Talk) {
        t.data = (t.data ?? "") + l + "\r\n"; t.left -= l.utf8.count + 2
        guard t.left <= 0 else { return }
        lock.withLock { put.append(t.data ?? "") }
        t.data = nil
        say(t.c, "\(t.tag) OK APPEND done")
    }
    private func take(_ l: String, _ t: Talk) {
        if t.oauthPending {
            t.oauthPending = false
            return say(t.c, "535 5.7.8 Authentication unsuccessful")
        }
        if let d = t.data {
            guard l == "." else { t.data = d + l + "\r\n"; return }
            lock.withLock { mail.append(d) }
            t.data = nil
            return say(t.c, "250 queued")
        }
        note(l.hasPrefix("AUTH") ? "AUTH" : l)
        switch l.prefix(4) {
        case "EHLO": say(t.c, "250-stand-in", "250 AUTH PLAIN XOAUTH2")
        case "AUTH":
            if l.hasPrefix("AUTH XOAUTH2 ") {
                let token = oauthToken ?? password
                let payload = String(l.dropFirst("AUTH XOAUTH2 ".count))
                if Self.bearerMatches(payload, expected: token) {
                    say(t.c, "235 in")
                } else {
                    t.oauthPending = true
                    say(t.c, "334 eyJzdGF0dXMiOiI0MDEifQ==")
                }
            } else {
                say(t.c, Data(base64Encoded: String(l.dropFirst(11))).map { String(decoding: $0, as: UTF8.self).hasSuffix("\0\(password)") } == true ? "235 in" : "535 5.7.8 Username and Password not accepted")
            }
        case "DATA": t.data = ""; say(t.c, "354 go")
        case "QUIT": say(t.c, "221 bye")
        default: say(t.c, "250 ok")
        }
    }
}
