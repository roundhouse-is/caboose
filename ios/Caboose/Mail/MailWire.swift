import Foundation
import Network

/// Why a mail connection failed. The words never carry an address, a subject or a password.
nonisolated struct MailFault: Told, Equatable {
    enum Kind: String, Codable { case passwordRefused, appPasswordsOff, needsAppPassword, signInAgain, cert, offline, slow, other, unsure }
    let kind: Kind, errorDescription: String?
    init(_ kind: Kind, _ words: String) { self.kind = kind; errorDescription = words }
    static let offline = MailFault(.offline, "No connection.")
    /// The text of a mail was on its way and the server never said what became of it.
    static let unsure = MailFault(.unsure, "The connection ended while the mail was being sent. It may have gone out. Look in Sent before you send it again.")
    static let slow = MailFault(.slow, "The mail server asked Caboose to slow down.")
    /// The password or sign-in was refused, so reading or sending cannot continue until fixed.
    var refused: Bool { [.passwordRefused, .appPasswordsOff, .needsAppPassword, .signInAgain].contains(kind) }

    private static let throttle = Finder(#"(?i)(\[LIMIT\]|too many|throttl|rate.?limit|try again later|\[UNAVAILABLE\]|temporar)"#)
    /// What Google says to the normal password of an account that could use an app password.
    private static let normalPassword = Finder("(?i)(application-specific password|app password)")
    private static let closed = Finder(#"(?i)(less secure|\[WEBALERT|web login required|not enabled for imap)"#)

    /// What a refusal by IMAP or SMTP means. `text` is the server's words and is not kept.
    static func refusal(_ text: String) -> MailFault {
        if throttle.hit(text) { return slow }
        if normalPassword.hit(text) { return MailFault(.needsAppPassword, "That is your normal password. This account needs an app password, made for Caboose only.") }
        if closed.hit(text) { return MailFault(.appPasswordsOff, "This account does not let mail apps in with an app password. In an organisation, an administrator can allow it.") }
        return MailFault(.passwordRefused, "The mail server refused the password. It may have been revoked.")
    }

    /// A refused XOAUTH2 login. A fresh token that is refused means the sign-in ended, never a password.
    static func oauthRefusal(_ text: String) -> MailFault {
        throttle.hit(text) ? slow : MailFault(.signInAgain, "The mail server ended this sign-in. Sign in again.")
    }

    private static let certificate: Set<OSStatus> = [errSSLXCertChainInvalid, errSSLBadCert, errSSLUnknownRootCert, errSSLNoRootCert, errSSLCertExpired, errSSLCertNotYetValid, errSSLHostNameMismatch]
    static func of(_ e: Error) -> MailFault {
        if let f = e as? MailFault { return f }
        switch e as? NWError {
        case .tls(let s) where certificate.contains(s): return MailFault(.cert, "The server's certificate did not check out. Caboose will not connect.")
        case .tls: return MailFault(.cert, "The secure connection could not be made. Caboose will not connect.")
        case .posix, .dns: return offline
        default: return MailFault(.other, "The mail connection failed.")
        }
    }
}

/// Lines and bytes to a mail server. Small on purpose, so that the protocols are tested against a script.
nonisolated protocol MailWire: AnyObject {
    /// One line without its end.
    func line() async throws -> String
    func bytes(_ n: Int) async throws -> Data
    func write(_ d: Data) async throws
    func close()
}
extension MailWire {
    nonisolated func say(_ s: String) async throws { try await write(Data((s + "\r\n").utf8)) }
}

/// The connection of the phone to one mail server. The certificate and the name of the server are checked, and there is no way around either.
nonisolated final class MailSocket: MailWire {
    private let connection: NWConnection
    private var had = Data()

    /// With `startTLS` the server is asked in the clear to change to TLS, and nothing else is said before it has.
    static func open(_ host: String, _ port: Int, startTLS: Bool = false) async throws -> MailSocket {
        #if DEBUG
        if let p = Debug.mail { return try await connected(NWConnection(host: "127.0.0.1", port: port == 993 ? p.imap : p.smtp, using: .tcp)) }
        #endif
        guard let at = NWEndpoint.Port(rawValue: UInt16(clamping: port)), !host.isEmpty else { throw MailFault.offline }
        let tls = NWProtocolTLS.Options()
        sec_protocol_options_set_min_tls_protocol_version(tls.securityProtocolOptions, .TLSv12)
        let how = NWParameters(tls: tls, tcp: .init())
        if startTLS { how.defaultProtocolStack.applicationProtocols.append(NWProtocolFramer.Options(definition: StartTLS.definition)) }
        return try await connected(NWConnection(host: NWEndpoint.Host(host), port: at, using: how))
    }
    private static func connected(_ c: NWConnection) async throws -> MailSocket {
        let s = MailSocket(c)
        try await s.start()
        return s
    }
    private init(_ c: NWConnection) { connection = c }
    deinit { connection.cancel() }
    func close() { connection.cancel() }

    private func start() async throws {
        try await timed(15) { [connection] (done: CheckedContinuation<Void, Error>) in
            connection.stateUpdateHandler = { s in
                switch s {
                case .ready: connection.stateUpdateHandler = nil; done.resume()
                // It would wait for a better moment. A person who waits is better served by the reason.
                case .failed(let e), .waiting(let e): connection.stateUpdateHandler = nil; connection.cancel(); done.resume(throwing: e)
                case .cancelled: connection.stateUpdateHandler = nil; done.resume(throwing: NWError.posix(.ETIMEDOUT))
                default: break
                }
            }
            connection.start(queue: DispatchQueue(label: "mail"))
        }
    }

    /// Runs out, or is stopped, by closing the connection, which ends what waits on it.
    private func timed<T: Sendable>(_ seconds: Double, _ ask: @Sendable (CheckedContinuation<T, Error>) -> Void) async throws -> T {
        let c = connection, clock = Task { try await Task.sleep(for: .seconds(seconds)); c.cancel() }
        defer { clock.cancel() }
        do {
            return try await withTaskCancellationHandler { try await withCheckedThrowingContinuation { ask($0) } } onCancel: { c.cancel() }
        } catch {
            try Task.checkCancellation()
            throw MailFault.of(error)
        }
    }

    private func more() async throws {
        let c = connection
        let new: Data = try await timed(30) { done in
            c.receive(minimumIncompleteLength: 1, maximumLength: 65_536) { d, _, _, e in
                if let d, !d.isEmpty { done.resume(returning: d) } else { done.resume(throwing: e ?? NWError.posix(.ECONNRESET)) }
            }
        }
        had.append(new)
    }
    func line() async throws -> String {
        var from = had.startIndex
        while true {
            if let i = had[from...].firstIndex(of: 10) {
                let l = had[..<i]
                had = Data(had[(i + 1)...])
                return String(latin: l.last == 13 ? l.dropLast() : l)
            }
            guard had.count <= 100_000 else { throw MailFault(.other, "The mail server answered in a way Caboose does not understand.") }
            from = had.endIndex
            try await more()
        }
    }
    func bytes(_ n: Int) async throws -> Data {
        while had.count < n { try await more() }
        defer { had = Data(had.dropFirst(n)) }
        return Data(had.prefix(n))
    }
    func write(_ d: Data) async throws {
        let c = connection
        try await timed(30) { (done: CheckedContinuation<Void, Error>) in c.send(content: d, completion: .contentProcessed { e in if let e { done.resume(throwing: e) } else { done.resume() } }) }
    }
}

extension String {
    /// Each byte as the character of its number, so that nothing is lost.
    nonisolated init(latin d: Data) { self = String(data: d, encoding: .isoLatin1) ?? "" }
}

/// What SMTP says before TLS on port 587. It sits under TLS, so the app sees a connection that is secure from its first byte.
nonisolated private final class StartTLS: NWProtocolFramerImplementation {
    static let label = "STARTTLS"
    static let definition = NWProtocolFramer.Definition(implementation: StartTLS.self)
    private var replies = 0

    init(framer: NWProtocolFramer.Instance) {}
    func start(framer: NWProtocolFramer.Instance) -> NWProtocolFramer.StartResult { .willMarkReady }
    func handleInput(framer f: NWProtocolFramer.Instance) -> Int {
        while true {
            var line: String?
            _ = f.parseInput(minimumIncompleteLength: 1, maximumLength: 4_096) { b, _ in
                guard let b, let i = b.firstIndex(of: 10) else { return 0 }
                line = String(decoding: b[..<i], as: UTF8.self)
                return i + 1
            }
            guard let line else { return 1 }
            if line.dropFirst(3).first == "-" { continue }
            replies += 1
            guard line.hasPrefix(replies == 2 ? "250" : "220") else { f.markFailed(error: .posix(.EPROTO)); return 0 }
            switch replies {
            case 1: f.writeOutput(data: Data("EHLO \(SmtpClient.name)\r\n".utf8))
            case 2: f.writeOutput(data: Data("STARTTLS\r\n".utf8))
            default:
                f.passThroughInput(); f.passThroughOutput(); f.markReady()
                return 0
            }
        }
    }
    func handleOutput(framer: NWProtocolFramer.Instance, message: NWProtocolFramer.Message, messageLength: Int, isComplete: Bool) {}
    func wakeup(framer: NWProtocolFramer.Instance) {}
    func stop(framer: NWProtocolFramer.Instance) -> Bool { true }
    func cleanup(framer: NWProtocolFramer.Instance) {}
}
