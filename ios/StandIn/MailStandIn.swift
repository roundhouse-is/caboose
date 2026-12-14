import Foundation
import Network

/// A small IMAP and SMTP server for tests, without TLS. It holds a few mails and keeps what it was sent.
nonisolated final class MailStandIn: @unchecked Sendable {
    let password: String
    private let mails: [String], imap: NWListener, smtp: NWListener
    private let queue = DispatchQueue(label: "mail-stand-in"), lock = NSLock()
    private var said: [String] = [], mail: [String] = []
    /// The two ports, as the app is told them.
    var ports: String { "\(imap.port!.rawValue):\(smtp.port!.rawValue)" }
    var imapPort: Int { Int(imap.port!.rawValue) }
    /// What the app said to both, without the password.
    var commands: [String] { lock.withLock { said } }
    var sent: [String] { lock.withLock { mail } }

    init(password: String, _ mails: String...) throws {
        self.password = password; self.mails = mails.map { $0.replacing("\n", with: "\r\n") }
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

    private final class Talk { let c: NWConnection, imap: Bool; var had = "", data: String?; init(_ c: NWConnection, imap: Bool) { self.c = c; self.imap = imap } }
    private func say(_ c: NWConnection, _ lines: String...) { c.send(content: Data((lines.joined(separator: "\r\n") + "\r\n").utf8), completion: .contentProcessed { _ in }) }
    private func listen(_ t: Talk) {
        t.c.receive(minimumIncompleteLength: 1, maximumLength: 1 << 16) { [weak self] d, _, end, e in
            guard let self, let d, e == nil else { return t.c.cancel() }
            t.had += String(decoding: d, as: UTF8.self)
            while let r = t.had.range(of: "\r\n") {
                let line = String(t.had[..<r.lowerBound])
                t.had = String(t.had[r.upperBound...])
                if t.imap { read(line, t) } else { take(line, t) }
            }
            if end { t.c.cancel() } else { listen(t) }
        }
    }
    private func note(_ l: String) { lock.withLock { said.append(l) } }

    private func read(_ l: String, _ t: Talk) {
        let tag = l.prefix { $0 != " " }, rest = l.dropFirst(tag.count + 1)
        if rest.hasPrefix("LOGIN") {
            note("LOGIN")
            return say(t.c, rest.hasSuffix("\"\(password)\"") ? "\(tag) OK in" : "\(tag) NO [AUTHENTICATIONFAILED] Invalid credentials (Failure)")
        }
        note(String(rest))
        if rest.hasPrefix("UID SEARCH") { say(t.c, "* SEARCH " + mails.indices.map { "\($0 + 1)" }.joined(separator: " "), "\(tag) OK done") }
        else if rest.hasPrefix("UID FETCH"), let ids = rest.split(separator: " ").dropFirst(2).first {
            for i in ids.split(separator: ",").compactMap({ Int($0) }) where mails.indices.contains(i - 1) {
                say(t.c, "* \(i) FETCH (UID \(i) FLAGS () INTERNALDATE \"11-Dec-2026 10:00:00 +0000\" BODY[]<0> {\(mails[i - 1].utf8.count)}", mails[i - 1] + ")")
            }
            say(t.c, "\(tag) OK done")
        } else { say(t.c, "\(tag) OK done") }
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
