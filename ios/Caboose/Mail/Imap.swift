import Foundation

/// A command as it goes over the line. A quoted string may hold only 7-bit characters (RFC 3501), so one with other letters goes as a literal: its
/// length in bytes, the word of the server to go on, and then the bytes. The rest of the app writes every string quoted and does not have to know.
nonisolated enum ImapLine {
    /// What is sent at once, each but the first after the server said to go on. It counts in bytes, since an accent joins the quote before it.
    static func parts(_ command: String) -> [Data] {
        let all = Array(command.utf8), quote = UInt8(ascii: "\""), escape = UInt8(ascii: "\\")
        var out: [Data] = [], now = Data(), i = 0
        while i < all.count {
            if all[i] != quote { now.append(all[i]); i += 1; continue }
            var plain = Data(); let from = i
            i += 1
            while i < all.count, all[i] != quote { if all[i] == escape, i + 1 < all.count { i += 1 }; plain.append(all[i]); i += 1 }
            i += 1
            if plain.allSatisfy({ $0 < 128 }) { now.append(contentsOf: all[from..<min(i, all.count)]) } else {
                out.append(now + Data("{\(plain.count)}".utf8)); now = plain
            }
        }
        return out + [now]
    }

    /// The name of a folder as a server knows it. LIST gives names in this form already; other letters go in the modified UTF-7 of RFC 3501. A server
    /// that sent them as they are left one character for each byte.
    static func folder(_ name: String) -> String {
        if name.utf8.allSatisfy({ $0 < 128 }) { return name }
        let real = name.data(using: .isoLatin1).flatMap { String(data: $0, encoding: .utf8) } ?? name
        var out = "", other: [UInt8] = []
        func flush() {
            if !other.isEmpty { out += "&" + Data(other).base64EncodedString().replacing("=", with: "").replacing("/", with: ",") + "-" }
            other = []
        }
        for u in real.unicodeScalars {
            if (0x20...0x7e).contains(u.value) { flush(); out += u == "&" ? "&-" : String(u) } else { for x in String(u).utf16 { other += [UInt8(x >> 8), UInt8(x & 0xff)] } }
        }
        flush()
        return out
    }
}

/// Search terms from what a tool was asked. Strings are quoted and lose their line breaks, so nothing in them can add a command.
nonisolated enum ImapSearch {
    static let utf8 = "CHARSET UTF-8 "
    static func quote(_ s: String) -> String {
        var out = "\""
        for u in s.unicodeScalars where u != "\0" {
            if u == "\\" || u == "\"" { out.unicodeScalars.append("\\") }
            out.unicodeScalars.append(u == "\r" || u == "\n" ? " " : u)
        }
        out.unicodeScalars.append("\"")
        return out
    }
    /// Letters that can be written in two ways, as ü, go in the short one that nearly all mails use.
    private static func word(_ s: String) -> String { quote(s.precomposedStringWithCanonicalMapping) }
    static func date(_ iso: String) throws -> String {
        guard let d = day("yyyy-MM-dd").date(from: String(iso.trimmingCharacters(in: .whitespaces).prefix(10))) else { throw ToolFault("Dates look like 2026-12-19.") }
        return day("dd-MMM-yyyy").string(from: d)
    }
    private static func day(_ format: String) -> DateFormatter {
        let f = DateFormatter()
        f.locale = Locale(identifier: "en_US_POSIX"); f.timeZone = .gmt; f.dateFormat = format; f.isLenient = false
        return f
    }
    /// The searches that find a sender's mails: by From, by To, and by its words, which a mail forwarded by somebody else holds in its text.
    static func forSender(_ sender: String, after: String = "") throws -> [String] {
        [try build(from: sender, after: after), try build(to: sender, after: after), try build(text: sender, after: after)]
    }
    /// One key that is true when any of `keys` is. Halved again and again, so that many keys do not nest deep in the server.
    static func anyOf(_ keys: [String]) -> String {
        if keys.count == 1 { return keys[0] }
        let half = (keys.count + 1) / 2
        return "OR \(anyOf(Array(keys[..<half]))) \(anyOf(Array(keys[half...])))"
    }
    /// The mails of the conversations that `ids` belong to. An answer from another mail program may name none of them, so with `subjects` also
    /// those with one of these words since the day before, from `by` when that is given. Never a draft.
    static func talk(_ ids: [String], _ subjects: [(String, Date)] = [], by: String = "") -> String {
        let keys = ids.flatMap { let q = quote($0); return ["HEADER Message-ID \(q)", "HEADER References \(q)", "HEADER In-Reply-To \(q)"] }
            + subjects.map { s, at in "(" + (by.isEmpty ? "" : "FROM \(quote(by)) ") + "SUBJECT \(word(s)) SINCE \(day("dd-MMM-yyyy").string(from: at.addingTimeInterval(-86_400))))" }
        let all = "UNDRAFT " + anyOf(keys)
        return all.utf8.allSatisfy { $0 < 128 } ? all : "\(utf8)\(all)"
    }
    static func byId(_ id: String) -> String { "HEADER Message-ID \(quote(id))" }
    /// Full criteria from several terms joined by OR, with the common window kept once.
    static func orCriteria(_ criteria: [String], since: String = "") -> String {
        let clean = criteria.map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }.filter { !$0.isEmpty }
        if clean.count <= 1 { return clean.first ?? "ALL" }
        let joined = clean.joined(separator: " ")
        // Each quoted string is found first and stays as it is, so that words such as "SINCE 2020" in one are left alone.
        let pattern = try? NSRegularExpression(pattern: #"("(?:[^"\\]|\\.)*")|\s*\b(?:SINCE|BEFORE) \S+"#, options: .dotMatchesLineSeparators)
        let range = NSRange(joined.startIndex..., in: joined)
        let windows = (pattern?.matches(in: joined, range: range) ?? []).filter { $0.range(at: 1).location == NSNotFound }
            .compactMap { Range($0.range, in: joined).map { joined[$0].trimmingCharacters(in: .whitespaces) } }
        var seen = Set<String>()
        let window = windows.filter { seen.insert($0).inserted }.joined(separator: " ")
        let keys = clean.map { c -> String in
            let bare = c.hasPrefix(utf8) ? String(c.dropFirst(utf8.count)) : c
            return pattern?.stringByReplacingMatches(in: bare, range: NSRange(bare.startIndex..., in: bare), withTemplate: "$1").trimmingCharacters(in: .whitespacesAndNewlines) ?? bare
        }.map { $0.isEmpty ? "ALL" : $0 }.reduce(into: [String]()) { if !$0.contains($1) { $0.append($1) } }
        let head = keys.dropFirst().reduce(keys[0]) { "OR (\($0)) (\($1))" }
        let all = ([head] + (window.isEmpty ? [] : [window])).joined(separator: " ")
        return all.utf8.allSatisfy { $0 < 128 } ? all : "CHARSET UTF-8 \(all)"
    }
    static func split(_ text: String) -> [String] {
        text.split { $0.isWhitespace || $0 == "," || $0 == ";" }.map { $0.trimmingCharacters(in: CharacterSet(charactersIn: "\".")) }.filter { !$0.isEmpty }
            .reduce(into: [String]()) { out, w in if !out.contains(where: { $0.lowercased() == w.lowercased() }) { out.append(w) } }
    }
    /// The single words of a subject and a text, to look for them one by one. A name often stands in the sender and not in the subject. Empty
    /// when that is no wider search.
    static func words(_ subject: String, _ text: String) -> [String] {
        let one = split("\(subject) \(text)")
        return subject.isBlank && one.count < 2 ? [] : one
    }
    /// `words`: each has to be somewhere in the mail, its head included. `any`: one of them is enough.
    static func build(from: String = "", to: String = "", subject: String = "", text: String = "", after: String = "", before: String = "", unread: Bool = false, attachment: Bool = false, words: [String] = [], any: [String] = []) throws -> String {
        var parts = [("FROM", from), ("TO", to), ("SUBJECT", subject), ("TEXT", text)].filter { !$0.1.isBlank }.map { "\($0.0) \(word($0.1))" } + words.map { "TEXT \(word($0))" }
        if !any.isEmpty { parts.append(anyOf(any.map { "TEXT \(word($0))" })) }
        if !after.isBlank { parts.append("SINCE \(try date(after))") }
        if !before.isBlank { parts.append("BEFORE \(try date(before))") }
        if unread { parts.append("UNSEEN") }
        if attachment { parts.append(#"HEADER Content-Type "multipart/mixed""#) }
        let all = parts.isEmpty ? "ALL" : parts.joined(separator: " ")
        return all.utf8.allSatisfy { $0 < 128 } ? all : "CHARSET UTF-8 \(all)"
    }
}

/// One session. Mail is read with PEEK in a folder that was opened read only, so no flag ever changes.
nonisolated final class ImapClient {
    struct Reply { let ok: Bool, text: String, lines: [(text: String, literals: [Data])] }
    struct Fetched { let uid: Int, flags: String, arrived: Date?, data: Data }
    static let mostLiteral = 2_000_000

    private let wire: MailWire
    private var n = 0
    init(_ wire: MailWire) { self.wire = wire }

    func greeting() async throws {
        let l = try await wire.line()
        guard l.hasPrefix("* OK") || l.hasPrefix("* PREAUTH") else { throw MailFault.no("greeting", l) }
    }

    private static let literal = Finder(#"(?s)^(.*)\{(\d+)\}$"#)
    private func whole(_ first: String, _ most: Int) async throws -> (String, [Data]) {
        var text = "", literals: [Data] = [], line = first
        while let m = Self.literal.groups(line).first, let size = m[2].flatMap({ Int($0) }) {
            guard size <= most else { throw MailFault(.other, "The message is too large to read.") }
            text += (m[1] ?? "") + "\u{1}"
            literals.append(try await wire.bytes(size))
            line = try await wire.line()
        }
        return (text + line, literals)
    }

    func command(_ c: String, most: Int = mostLiteral) async throws -> Reply {
        n += 1
        let tag = "A\(n) "
        var left = ImapLine.parts(tag + c).map { $0 + Data("\r\n".utf8) }[...]
        try await wire.write(left.removeFirst())
        var lines: [(text: String, literals: [Data])] = []
        while true {
            let l = try await wire.line()
            if l.hasPrefix("+"), let next = left.popFirst() { try await wire.write(next); continue }
            if l.hasPrefix(tag) {
                let rest = l.dropFirst(tag.count), status = rest.prefix { $0 != " " }
                return Reply(ok: status.uppercased() == "OK", text: String(rest.dropFirst(status.count + 1)), lines: lines)
            }
            if l.hasPrefix("*") { lines.append(try await whole(l, most)) }
        }
    }
    /// `name` is the kind of command, for the log.
    @discardableResult private func need(_ name: String, _ c: String) async throws -> Reply {
        let r = try await command(c)
        guard r.ok else { throw MailFault.no(name, r.text) }
        return r
    }
    /// The password was on its way when the line was cut. That is no answer, and a server that does it is not asked again at once.
    private func signIn<T>(_ act: () async throws -> T) async throws -> T {
        do { return try await act() } catch let e as MailFault where e.kind == .offline { throw MailFault(.other, "The mail server ended the connection during the sign-in.") }
    }

    func login(_ user: String, _ password: String) async throws {
        guard (user + password).unicodeScalars.allSatisfy({ !"\r\n\0".unicodeScalars.contains($0) }) else { throw MailFault(.passwordRefused, "The password has a character a mail server cannot take.") }
        let r = try await signIn { try await command("LOGIN \(ImapSearch.quote(user)) \(ImapSearch.quote(password))") }
        guard r.ok else { throw MailFault.login(r.text) }
    }
    /// XOAUTH2 initial response: `user=<address>^Aauth=Bearer <token>^A^A`, base64 encoded.
    static func xoauth2(_ user: String, _ token: String) -> String {
        Data("user=\(user)\u{01}auth=Bearer \(token)\u{01}\u{01}".utf8).base64EncodedString()
    }
    func authenticateXoauth2(_ user: String, _ token: String) async throws { try await signIn { try await xoauth2Login(user, token) } }
    private func xoauth2Login(_ user: String, _ token: String) async throws {
        n += 1
        let tag = "A\(n) "
        try await wire.say("\(tag)AUTHENTICATE XOAUTH2 \(Self.xoauth2(user, token))")
        while true {
            let l = try await wire.line()
            // A refusal arrives as a continuation holding a base64 error; an empty line asks for the tagged NO.
            if l.hasPrefix("+") { try await wire.say(""); continue }
            if l.hasPrefix(tag) {
                let rest = l.dropFirst(tag.count)
                if rest.uppercased().hasPrefix("OK") { return }
                throw MailFault.oauthLogin(String(rest))
            }
        }
    }
    private static let validity = Finder(#"(?i)\[UIDVALIDITY (\d+)\]"#)
    /// Opens a folder read only. Gives its UIDVALIDITY, 0 when the server names none.
    @discardableResult func examine(_ folder: String = "INBOX") async throws -> Int {
        try await need("EXAMINE", "EXAMINE \(ImapSearch.quote(ImapLine.folder(folder)))").lines.lazy.compactMap { l in Self.validity.groups(l.text).first?[1].flatMap { Int($0) } }.first ?? 0
    }
    func search(_ criteria: String) async throws -> [Int] {
        let letters = !criteria.utf8.allSatisfy { $0 < 128 }
        let r = try await command("UID SEARCH \(letters && !criteria.hasPrefix(ImapSearch.utf8) ? ImapSearch.utf8 : "")\(criteria)")
        guard r.ok else {
            // A server need not know UTF-8. When a search without words works, it was the letters. To leave out the charset would search for something else.
            let known = letters ? try await command("UID SEARCH UID 1").ok : false
            throw MailFault.search(r.text, letters: known)
        }
        return r.lines.filter { $0.text.hasPrefix("* SEARCH") }.flatMap { $0.text.split(separator: " ").compactMap { Int($0) } }.sorted()
    }

    private static let uid = Finder(#"UID (\d+)"#), flags = Finder(#"FLAGS \(([^)]*)\)"#), date = Finder(#"INTERNALDATE "([^"]+)""#)
    /// The first `most` bytes of each message.
    func fetch(_ uids: [Int], most: Int) async throws -> [Fetched] { try await fetched(uids, "[]<0.\(most)>") }
    /// One part of each message, such as some of its headers.
    func fetch(_ uids: [Int], part: String) async throws -> [Fetched] { try await fetched(uids, "[\(part)]") }
    private func fetched(_ uids: [Int], _ what: String) async throws -> [Fetched] {
        guard !uids.isEmpty else { return [] }
        return try await need("FETCH", "UID FETCH \(uids.map(String.init).joined(separator: ",")) (UID FLAGS INTERNALDATE BODY.PEEK\(what))").lines.compactMap { l in
            func part(_ f: Finder) -> String? { f.groups(l.text).first?[1] }
            guard l.text.contains(" FETCH "), let data = l.literals.first, let uid = part(Self.uid).flatMap({ Int($0) }) else { return nil }
            return Fetched(uid: uid, flags: part(Self.flags) ?? "", arrived: part(Self.date).flatMap { Mime.date($0.trimmingCharacters(in: .whitespaces), "d-MMM-yyyy HH:mm:ss Z") }, data: data)
        }
    }

    /// Numbers as a server takes them, with those that follow each other as one range.
    static func set(_ uids: [Int]) -> String {
        var out: [ClosedRange<Int>] = []
        for u in Set(uids).sorted() { if let l = out.last, l.upperBound == u - 1 { out[out.count - 1] = l.lowerBound...u } else { out.append(u...u) } }
        return out.map { $0.count == 1 ? "\($0.lowerBound)" : "\($0.lowerBound):\($0.upperBound)" }.joined(separator: ",")
    }
    private static func arrived(_ text: String) -> Date? { date.groups(text).first?[1].flatMap { Mime.date($0.trimmingCharacters(in: .whitespaces), "d-MMM-yyyy HH:mm:ss Z") } }
    /// When each of `uids` came.
    func arrivals(_ uids: [Int]) async throws -> [Int: Date] {
        var out: [Int: Date] = [:]
        for from in stride(from: 0, to: uids.count, by: 500) {
            for l in try await need("FETCH", "UID FETCH \(Self.set(Array(uids[from..<min(from + 500, uids.count)]))) (UID INTERNALDATE)").lines {
                if let uid = Self.uid.groups(l.text).first?[1].flatMap({ Int($0) }) { out[uid] = Self.arrived(l.text) }
            }
        }
        return out
    }
    /// The header of each message with the names of its files, without its text.
    func rows(_ uids: [Int]) async throws -> [(Fetched, [Parsed.Attachment])] {
        guard !uids.isEmpty else { return [] }
        return try await need("FETCH", "UID FETCH \(uids.map(String.init).joined(separator: ",")) (UID FLAGS INTERNALDATE BODYSTRUCTURE BODY.PEEK[\(MailSpan.heads)])").lines.compactMap { l in
            // A name of a file can be a literal too, so the header is the one behind its own word.
            guard l.text.contains(" FETCH "), let uid = Self.uid.groups(l.text).first?[1].flatMap({ Int($0) }), let at = l.text.range(of: "BODY[", options: .caseInsensitive) else { return nil }
            let before = l.text[..<at.lowerBound].count { $0 == "\u{1}" }
            guard l.literals.indices.contains(before) else { return nil }
            return (Fetched(uid: uid, flags: Self.flags.groups(l.text).first?[1] ?? "", arrived: Self.arrived(l.text), data: l.literals[before]), MailParts.attachments(l.text, l.literals) ?? [])
        }
    }

    /// The files of a mail, with none of them loaded. Nil when the server does not say.
    func attachments(_ uid: Int) async throws -> [Parsed.Attachment]? {
        try await command("UID FETCH \(uid) (UID BODYSTRUCTURE)").lines.lazy.compactMap { MailParts.attachments($0.text, $0.literals) }.first
    }
    /// One part of a mail as it was sent, up to `most` bytes.
    func part(_ uid: Int, _ number: String, most: Int) async throws -> Data? {
        let r = try await command("UID FETCH \(uid) (UID BODY.PEEK[\(number)]<0.\(most)>)", most: most)
        guard r.ok else { throw MailFault(.other, "The mail server did not give the attachment.") }
        return r.lines.first { $0.text.contains(" FETCH ") }?.literals.first
    }

    private static let folder = Finder(#"(?s)^\* LIST \(([^)]*)\) (?:"[^"]*"|NIL) (.+)$"#)
    /// The folders by their names, each with its flags.
    func folders() async throws -> [(name: String, flags: String)] {
        try await command(#"LIST "" "*""#).lines.compactMap { l in
            guard let m = Self.folder.groups(l.text).first, let flags = m[1], let raw = m[2]?.trimmingCharacters(in: .whitespaces) else { return nil }
            // A name is an atom, a quoted string or a literal.
            if raw == "\u{1}", let d = l.literals.last { return (String(latin: d), flags) }
            guard raw.count > 1, raw.hasPrefix("\""), raw.hasSuffix("\"") else { return (raw, flags) }
            return (String(raw.dropFirst().dropLast()).replacing(/\\(.)/) { $0.1 }, flags)
        }
    }
    /// The folder that carries a special-use flag such as `\Drafts`.
    func special(_ flag: String, or other: String) async throws -> String {
        try await folders().first { $0.flags.range(of: flag, options: .caseInsensitive) != nil }?.name ?? other
    }

    func append(_ folder: String, _ message: Data) async throws {
        n += 1
        let tag = "A\(n) "
        try await wire.say("\(tag)APPEND \(ImapSearch.quote(ImapLine.folder(folder))) (\\Draft) {\(message.count)}")
        let go = try await wire.line()
        guard go.hasPrefix("+") else { throw MailFault.no("APPEND", go) }
        try await wire.write(message + Data("\r\n".utf8))
        while true {
            let l = try await wire.line()
            guard l.hasPrefix(tag) else { continue }
            guard l.dropFirst(tag.count).uppercased().hasPrefix("OK") else { throw MailFault.no("APPEND", l) }
            return
        }
    }

    func close() async { _ = try? await command("LOGOUT"); wire.close() }
}
