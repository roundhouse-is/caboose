import Foundation
import Network

/// A small IMAP and SMTP server for tests, without TLS. It holds a few mails and keeps what it was sent.
nonisolated final class MailStandIn: @unchecked Sendable {
    let password: String
    /// What is attached to the last mail.
    struct File { let name: String, type: String, data: Data }
    private let files: [File]
    private var held: [String]
    private let imap: NWListener, smtp: NWListener
    private let queue = DispatchQueue(label: "mail-stand-in"), lock = NSLock()
    private var said: [String] = [], mail: [String] = [], put: [String] = []
    /// The two ports, as the app is told them.
    var ports: String { "\(imap.port!.rawValue):\(smtp.port!.rawValue)" }
    var imapPort: Int { Int(imap.port!.rawValue) }
    /// What the app said to both, without the password.
    var commands: [String] { lock.withLock { said } }
    private var mails: [String] { lock.withLock { held } }
    /// One more comes in.
    func add(_ m: String) { lock.withLock { held.append(m.replacing("\n", with: "\r\n")) } }
    var sent: [String] { lock.withLock { mail } }
    /// What the app put into a folder of the mailbox, such as a draft.
    var saved: [String] { lock.withLock { put } }

    convenience init(password: String, _ mails: String..., files: [File] = []) throws { try self.init(password: password, mails: mails, files: files) }
    init(password: String, mails: [String], files: [File] = []) throws {
        self.password = password; self.files = files
        var mails = mails
        if !files.isEmpty, let last = mails.popLast(), let end = last.range(of: "\n\n") {
            let parts = files.map { "Content-Type: \($0.type); name=\"\($0.name)\"\nContent-Transfer-Encoding: base64\nContent-Disposition: attachment; filename=\"\($0.name)\"\n\n\(Self.packed($0))" }
            mails.append("\(last[..<end.lowerBound])\nContent-Type: multipart/mixed; boundary=B1\n\n" + (["Content-Type: text/plain; charset=utf-8\n\n\(last[end.upperBound...])"] + parts).map { "--B1\n\($0)\n" }.joined() + "--B1--\n")
        }
        held = mails.map { $0.replacing("\n", with: "\r\n") }
        imap = try NWListener(using: .tcp, on: .any); smtp = try NWListener(using: .tcp, on: .any)
        for (l, greeting) in [(imap, "* OK ready"), (smtp, "220 ready")] {
            let ready = DispatchSemaphore(value: 0)
            l.stateUpdateHandler = { if case .ready = $0 { ready.signal() } }
            l.newConnectionHandler = { [weak self] c in
                guard let self else { return c.cancel() }
                c.start(queue: queue); say(c, greeting); listen(Talk(c, imap: l === imap))
            }
            l.start(queue: queue)
            guard ready.wait(timeout: .now() + 5) == .success else { throw CocoaError(.fileReadUnknown) }
        }
    }
    deinit { imap.cancel(); smtp.cancel() }

    private final class Talk { let c: NWConnection, imap: Bool; var fresh = true, had = "", data: String?, tag = "", left = 0; init(_ c: NWConnection, imap: Bool) { self.c = c; self.imap = imap } }
    private func say(_ c: NWConnection, _ lines: String...) { c.send(content: Data((lines.joined(separator: "\r\n") + "\r\n").utf8), completion: .contentProcessed { _ in }) }
    private func listen(_ t: Talk) {
        t.c.receive(minimumIncompleteLength: 1, maximumLength: 1 << 16) { [weak self] d, _, end, e in
            guard let self, let d, e == nil else { return t.c.cancel() }
            // A TLS hello is not a command, however its random bytes fall. It is hung up on, and nothing of it is kept.
            if t.fresh, d.starts(with: [0x16, 0x03]) { return t.c.cancel() }
            t.fresh = false
            t.had += String(decoding: d, as: UTF8.self)
            while let r = t.had.range(of: "\r\n") {
                let line = String(t.had[..<r.lowerBound])
                t.had = String(t.had[r.upperBound...])
                if t.imap, t.left > 0 { keep(line, t) } else if t.imap { read(line, t) } else { take(line, t) }
            }
            if end { t.c.cancel() } else { listen(t) }
        }
    }
    private func note(_ l: String) { lock.withLock { said.append(l) } }

    private static func packed(_ f: File) -> String { f.data.base64EncodedString(options: [.lineLength76Characters, .endLineWithLineFeed]) }
    /// The shape of the last mail, and one part of it.
    private var structure: String {
        "((\"TEXT\" \"PLAIN\" (\"CHARSET\" \"utf-8\") NIL NIL \"7BIT\" 20 1 NIL NIL NIL NIL)" + files.map { f in
            let type = f.type.split(separator: "/")
            return "(\"\(type[0])\" \"\(type[1])\" (\"NAME\" \"\(f.name)\") NIL NIL \"BASE64\" \(f.data.count * 78 / 57) NIL (\"ATTACHMENT\" (\"FILENAME\" \"\(f.name)\")) NIL NIL)"
        }.joined() + " \"MIXED\" (\"BOUNDARY\" \"B1\") NIL NIL NIL)"
    }

    private func read(_ l: String, _ t: Talk) {
        let tag = l.prefix { $0 != " " }, rest = l.dropFirst(tag.count + 1)
        if rest.hasPrefix("LOGIN") {
            note("LOGIN")
            return say(t.c, rest.hasSuffix("\"\(password)\"") ? "\(tag) OK in" : "\(tag) NO [AUTHENTICATIONFAILED] Invalid credentials (Failure)")
        }
        note(String(rest))
        if rest.hasPrefix("APPEND"), let m = rest.firstMatch(of: /\{(\d+)\}$/), let n = Int(m.1) {
            t.tag = String(tag); t.left = n + 2; t.data = ""
            return say(t.c, "+ go")
        }
        // A search by number finds those, and any other finds all.
        if rest.hasPrefix("UID SEARCH") {
            let asked = rest.firstMatch(of: /^UID SEARCH UID ([\d,]+)$/).map { $0.1.split(separator: ",").compactMap { Int($0) }.filter { mails.indices.contains($0 - 1) } }
            say(t.c, "* SEARCH " + (asked ?? mails.indices.map { $0 + 1 }).map(String.init).joined(separator: " "), "\(tag) OK done")
        }
        else if rest.contains("BODYSTRUCTURE") { say(t.c, "* 1 FETCH (UID 1 BODYSTRUCTURE \(structure))", "\(tag) OK done") }
        else if let m = rest.firstMatch(of: /BODY\.PEEK\[(\d+)\]/), let n = Int(m.1), files.indices.contains(n - 2) {
            let d = Self.packed(files[n - 2])
            say(t.c, "* 1 FETCH (UID 1 BODY[\(n)]<0> {\(d.utf8.count)}", d + ")", "\(tag) OK done")
        }
        else if rest.hasPrefix("UID FETCH"), let ids = rest.split(separator: " ").dropFirst(2).first {
            for i in ids.split(separator: ",").compactMap({ Int($0) }) where mails.indices.contains(i - 1) {
                say(t.c, "* \(i) FETCH (UID \(i) FLAGS () INTERNALDATE \"11-Dec-2026 10:00:00 +0000\" BODY[]<0> {\(mails[i - 1].utf8.count)}", mails[i - 1] + ")")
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
        if let d = t.data {
            guard l == "." else { t.data = d + l + "\r\n"; return }
            lock.withLock { mail.append(d) }
            t.data = nil
            return say(t.c, "250 queued")
        }
        note(l.hasPrefix("AUTH") ? "AUTH" : l)
        switch l.prefix(4) {
        case "EHLO": say(t.c, "250-stand-in", "250 AUTH PLAIN")
        case "AUTH": say(t.c, Data(base64Encoded: String(l.dropFirst(11))).map { String(decoding: $0, as: UTF8.self).hasSuffix("\0\(password)") } == true ? "235 in" : "535 5.7.8 Username and Password not accepted")
        case "DATA": t.data = ""; say(t.c, "354 go")
        case "QUIT": say(t.c, "221 bye")
        default: say(t.c, "250 ok")
        }
    }
}
