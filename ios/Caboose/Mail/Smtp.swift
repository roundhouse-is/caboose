import Foundation

/// A draft for the mail app of the phone. It is encoded, so that the text cannot add a header.
nonisolated enum Mailto {
    private static let free = CharacterSet(charactersIn: "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-._*@")
    static func url(_ to: [String], _ subject: String, _ body: String) -> URL? {
        // `URLQueryItem` leaves a plus as it is, and a mail app may read that as a blank.
        func part(_ s: String) -> String { s.addingPercentEncoding(withAllowedCharacters: free) ?? "" }
        return URL(string: "mailto:\(to.map(part).joined(separator: ","))?subject=\(part(MailBuilder.oneLine(subject)))&body=\(part(body))")
    }
}

/// Mail that goes out: plain text, no attachments, at most 50 recipients and 20 000 characters.
nonisolated enum MailBuilder {
    static let mostRecipients = 50, mostBody = 20_000
    private static let address = Finder(#"^[A-Za-z0-9._%+'-]+@[A-Za-z0-9-]+(\.[A-Za-z0-9-]+)+$"#)

    static func valid(_ a: String) -> Bool { address.hit(wire(a)) }
    /// `a` as it goes over the wire: a domain with letters outside ASCII in its xn-- form. The part before the "@" stays as it is.
    static func wire(_ a: String) -> String {
        guard let at = a.lastIndex(of: "@") else { return a }
        return a[...at] + host(String(a[a.index(after: at)...]))
    }
    /// Only letters, digits, hyphens and dots are turned, so that nothing else of an address is lost on the way.
    static func host(_ d: String) -> String {
        guard !d.utf8.allSatisfy({ $0 < 128 }), d.unicodeScalars.allSatisfy({ $0.properties.isAlphabetic || $0.properties.numericType != nil || $0.properties.generalCategory == .nonspacingMark || "-.".unicodeScalars.contains($0) }) else { return d }
        return URLComponents(string: "https://\(d.precomposedStringWithCanonicalMapping)")?.encodedHost ?? d
    }
    /// The addresses of `raw` as a person reads them before a mail goes: a domain that mixes letters that look alike, such as a Cyrillic "а" in
    /// a Latin name, in its xn-- form.
    static func shown(_ raw: String) -> String {
        guard !raw.utf8.allSatisfy({ $0 < 128 }) else { return raw }
        return split(raw).map { a in Providers.domain(a).split(separator: ".").contains { mixes(String($0)) } ? wire(a) : a }.joined(separator: ", ")
    }
    /// Latin, Greek, Cyrillic, Armenian or Cherokee letters beside letters of another script.
    private static func mixes(_ label: String) -> Bool {
        ["Latin", "Greek", "Cyrillic", "Armenian", "Cherokee"].contains { s in
            label.range(of: "\\p{\(s)}", options: .regularExpression) != nil && label.range(of: "[\\p{L}&&[^\\p{\(s)}]]", options: .regularExpression) != nil
        }
    }
    static func split(_ raw: String) -> [String] { raw.split { $0 == "," || $0 == ";" }.map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }.filter { !$0.isEmpty } }
    /// Anything that is not an address is an error, so that no header can come in through one.
    static func recipients(_ raw: String) throws -> [String] {
        let l = split(raw)
        guard !l.isEmpty else { throw ToolFault("There is no recipient.") }
        guard l.count <= mostRecipients else { throw ToolFault("At most \(mostRecipients) recipients.") }
        guard l.allSatisfy(valid) else { throw ToolFault("That is not an email address.") }
        return l
    }
    static func fits(_ body: String) throws { if body.count > mostBody { throw ToolFault("The message is longer than \(mostBody) characters.") } }

    static func oneLine(_ s: String) -> String { String(s.unicodeScalars.map { "\r\n\0".unicodeScalars.contains($0) ? " " : Character($0) }).trimmingCharacters(in: .whitespaces) }
    static func header(_ v: String) -> String {
        let t = oneLine(v)
        guard !t.utf8.allSatisfy({ (32...126).contains($0) }) else { return t }
        var words = [""]
        for c in t.unicodeScalars {
            if words[words.count - 1].utf8.count + String(c).utf8.count > 42 { words.append("") }
            words[words.count - 1].unicodeScalars.append(c)
        }
        return words.map { "=?UTF-8?B?\(Data($0.utf8).base64EncodedString())?=" }.joined(separator: "\r\n ")
    }
    static func id(_ from: String) -> String { "<\(UUID().uuidString.lowercased())@\(host(Providers.domain(from)))>" }

    /// Addresses of one header, on a new line where the next one would pass 78 characters. A line of a mail ends at 998.
    private static func fold(_ all: [String]) -> String {
        var lines = Array(all.prefix(1))
        for a in all.dropFirst() {
            if lines[lines.count - 1].utf8.count + a.utf8.count > 70 { lines[lines.count - 1] += ","; lines.append(a) } else { lines[lines.count - 1] += ", \(a)" }
        }
        return lines.joined(separator: "\r\n ")
    }

    static func build(from: String, to: [String], subject: String, body: String, id: String, date: Date, replyTo: String = "") throws -> Data {
        guard valid(from) else { throw ToolFault("The sender address is not valid.") }
        try fits(body)
        let f = DateFormatter()
        f.locale = Locale(identifier: "en_US_POSIX"); f.timeZone = .gmt; f.dateFormat = "EEE, d MMM yyyy HH:mm:ss Z"
        let heads = ["From: \(wire(from))", "To: \(fold(to.map(wire)))", "Subject: \(header(subject))", "Date: \(f.string(from: date))", "Message-ID: \(oneLine(id))"]
            + (replyTo.isBlank ? [] : ["In-Reply-To: \(oneLine(replyTo))", "References: \(oneLine(replyTo))"])
            + ["MIME-Version: 1.0", "Content-Type: text/plain; charset=UTF-8", "Content-Transfer-Encoding: base64", "", ""]
        let text = body.replacing(/\r\n|\r|\n/, with: "\r\n")
        return Data(heads.joined(separator: "\r\n").utf8) + Data(text.utf8).base64EncodedData(options: [.lineLength76Characters, .endLineWithCarriageReturn, .endLineWithLineFeed]) + Data("\r\n".utf8)
    }
}

/// Hands in one mail, with AUTH PLAIN or LOGIN. The connection is secure before this says anything.
nonisolated final class SmtpClient {
    static let name = "localhost"
    private let wire: MailWire
    init(_ wire: MailWire) { self.wire = wire }

    private func reply() async throws -> (code: Int, text: String) {
        var text: [String] = []
        while true {
            let l = try await wire.line()
            guard let code = Int(l.prefix(3)) else { throw MailFault(.other, "The mail server answered in a way Caboose does not understand.") }
            text.append(String(l.dropFirst(4)))
            if l.dropFirst(3).first != "-" { return (code, text.joined(separator: " ")) }
        }
    }
    @discardableResult private func need(_ ok: Int..., say: String) async throws -> String {
        try await wire.say(say)
        return try expect(ok, await reply())
    }
    @discardableResult private func expect(_ ok: [Int], _ r: (code: Int, text: String)) throws -> String {
        if ok.contains(r.code) { return r.text }
        if [530, 534, 535].contains(r.code) { throw MailFault.refusal(r.text) }
        if [421, 450, 451, 452].contains(r.code) { throw MailFault.slow }
        throw MailFault(.other, "The mail server refused the message (\(r.code)).")
    }

    /// `greets` is false when the greeting came before TLS. With `oauth` the password is an access token and login uses AUTH XOAUTH2.
    func send(greets: Bool, _ user: String, _ password: String, from: String, to: [String], _ message: Data, oauth: Bool = false) async throws {
        if greets { try expect([220], await reply()) }
        let can = try await need(250, say: "EHLO \(Self.name)").uppercased()
        func code(_ s: String) -> String { Data(s.utf8).base64EncodedString() }
        if oauth {
            guard can.contains("XOAUTH2") else { throw MailFault(.other, "This mail server has no sign-in for sending.") }
            try await wire.say("AUTH XOAUTH2 \(ImapClient.xoauth2(user, password))")
            let r = try await reply()
            if r.code == 334 {
                try await wire.say("")
                _ = try? await reply()
                throw MailFault.oauthRefusal("authentication failed")
            }
            if r.code != 235 {
                if [530, 534, 535].contains(r.code) { throw MailFault.oauthRefusal("authentication failed") }
                try expect([235], r)
            }
        } else if can.contains("AUTH"), can.contains("PLAIN") { try await need(235, say: "AUTH PLAIN \(code("\0\(user)\0\(password)"))") } else {
            try await need(334, say: "AUTH LOGIN")
            try await need(334, say: code(user))
            try await need(235, say: code(password))
        }
        try await need(250, say: "MAIL FROM:<\(MailBuilder.wire(from))>")
        for t in to { try await need(250, 251, say: "RCPT TO:<\(MailBuilder.wire(t))>") }
        try await need(354, say: "DATA")
        // From here on only an answer of the server says whether it has the mail.
        let end: (Int, String)
        do { try await wire.write(Self.stuffed(message)); end = try await reply() } catch { throw MailFault.unsure }
        try expect([250], end)
        _ = try? await need(221, say: "QUIT")
    }
    func close() { wire.close() }

    /// A line that begins with a dot gets another one, then comes the mark of the end.
    static func stuffed(_ m: Data) -> Data {
        var out = Data(), start = true
        for b in m {
            if start, b == 46 { out.append(46) }
            out.append(b); start = b == 10
        }
        while out.last == 10 || out.last == 13 { out.removeLast() }
        return out + Data("\r\n.\r\n".utf8)
    }
}
