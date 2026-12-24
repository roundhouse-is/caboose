import AuthenticationServices
import Foundation
import Testing
@testable import Caboose

@MainActor final class MailOAuthTests {
    private let web: StandIn
    private let folder = URL.temporaryDirectory.appending(path: "mail-oauth-\(UUID().uuidString)", directoryHint: .isDirectory)
    private let secrets = Secrets(saved: false)
    private let clock = Clock()

    private final class Clock: @unchecked Sendable {
        var now = Date(timeIntervalSince1970: 1_800_000_000)
    }

    nonisolated private final class ReplyBox: @unchecked Sendable {
        private let lock = NSLock()
        private var reply: StandIn.Reply
        private var count = 0
        init(_ initial: StandIn.Reply) { reply = initial }
        func get() -> StandIn.Reply { lock.withLock { count += 1; return reply } }
        func set(_ next: StandIn.Reply) { lock.withLock { reply = next } }
        var hits: Int { lock.withLock { count } }
    }

    init() async throws {
        web = try StandIn()
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
    }

    deinit {
        try? FileManager.default.removeItem(at: folder)
    }

    @Test func pkceAndAuthUrlMatchAndroidContract() throws {
        // RFC 7636 appendix B
        #expect(PKCE.challenge("dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk") == "E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM")
        #expect(PKCE.word().count >= 43)

        let url = try #require(MailOAuth.authURL(clientId: MailOAuth.msClient, tenant: "contoso.example", challenge: "CH", state: "ST", send: false, loginHint: "dana@work.example"))
        let c = try #require(URLComponents(url: url, resolvingAgainstBaseURL: false))
        let q = Dictionary((c.queryItems ?? []).map { ($0.name, $0.value ?? "") }, uniquingKeysWith: { a, _ in a })
        #expect(c.host == "login.microsoftonline.com")
        #expect(c.path == "/contoso.example/oauth2/v2.0/authorize")
        #expect(q["client_id"] == MailOAuth.msClient)
        #expect(q["redirect_uri"] == "is.roundhouse.caboose://oauth")
        #expect(q["code_challenge"] == "CH" && q["code_challenge_method"] == "S256")
        #expect(q["state"] == "ST" && q["response_type"] == "code" && q["login_hint"] == "dana@work.example")
        #expect(q["scope"] == "\(MailOAuth.msImap) offline_access")
        #expect(!(q["scope"] ?? "").contains("SMTP.Send"))

        let sendUrl = try #require(MailOAuth.authURL(clientId: MailOAuth.msClient, challenge: "CH", state: "ST", send: true))
        let sq = Dictionary((URLComponents(url: sendUrl, resolvingAgainstBaseURL: false)?.queryItems ?? []).map { ($0.name, $0.value ?? "") }, uniquingKeysWith: { a, _ in a })
        #expect((sq["scope"] ?? "").contains("SMTP.Send") && sendUrl.absoluteString.contains("/common/oauth2/v2.0/authorize"))
        #expect(MailOAuth.covers(granted: MailOAuth.msImap, send: false))
        #expect(!MailOAuth.covers(granted: MailOAuth.msImap, send: true))
        #expect(MailOAuth.covers(granted: "\(MailOAuth.msImap) \(MailOAuth.msSmtp)", send: true))
        #expect(MailOAuth.validTenant("") && MailOAuth.validTenant("0000-aaaa.example") && !MailOAuth.validTenant("a/b") && !MailOAuth.validTenant("a b"))
    }

    @Test func tokenPlanAndAdminApproval() {
        let now = clock.now
        #expect(TokenPlan.decide(expiresAt: now.addingTimeInterval(600), now: now, hasRefresh: true) == .use)
        #expect(TokenPlan.decide(expiresAt: now.addingTimeInterval(60), now: now, hasRefresh: true) == .refresh)
        #expect(TokenPlan.decide(expiresAt: now.addingTimeInterval(-1), now: now, hasRefresh: true) == .refresh)
        #expect(TokenPlan.decide(expiresAt: nil, now: now, hasRefresh: true) == .refresh)
        #expect(TokenPlan.decide(expiresAt: now.addingTimeInterval(-1), now: now, hasRefresh: false) == .signIn)

        #expect(MailAdminApproval.needed(error: "consent_required", detail: ""))
        #expect(MailAdminApproval.needed(error: "invalid_grant", detail: "AADSTS90094: needs admin"))
        #expect(MailAdminApproval.needed(error: "invalid_grant", detail: "AADSTS65001: no consent"))
        #expect(!MailAdminApproval.needed(error: "invalid_grant", detail: "AADSTS65004: declined"))
        #expect(!MailAdminApproval.possible(address: "sam@outlook.com") && MailAdminApproval.possible(address: "dana@work.example"))
        let adminUrl = MailAdminApproval.url(clientId: MailOAuth.msClient, tenant: "common", send: true)
        #expect(adminUrl.contains("/organizations/v2.0/adminconsent") && adminUrl.contains("SMTP.Send"))
    }

    @Test func signInFlowSavesTokensInKeychainOnlyAndHandlesFailures() async throws {
        let tokenResponse = ReplyBox(StandIn.Reply.json(200, #"{"access_token":"ACC-1","refresh_token":"REF-1","expires_in":3600,"scope":"https://outlook.office.com/IMAP.AccessAsUser.All offline_access"}"#))
        web.on("/token") { _ in tokenResponse.get() }
        web.on("/authorize") { req in
            let c = URLComponents(string: req.path)!
            let q = Dictionary((c.queryItems ?? []).map { ($0.name, $0.value ?? "") }, uniquingKeysWith: { a, _ in a })
            return StandIn.Reply(code: 302, type: "text/html", headers: ["Location": "is.roundhouse.caboose://oauth?code=C123&state=\(q["state"] ?? "")"], pieces: [])
        }

        let mailboxes = Mailboxes(folder: folder, secrets: secrets, oauthHosts: MailOAuthHosts(standIn: web.url), now: { self.clock.now }, oauthSession: URLSession(configuration: .ephemeral))
        let signIn = MailSignIn(hosts: MailOAuthHosts(standIn: web.url), now: { self.clock.now }, session: URLSession(configuration: .ephemeral))
        var seenStatuses: [MailSignIn.Status] = []

        let id = await signIn.run(
            address: "sam@outlook.com",
            send: false,
            mailboxes: mailboxes,
            browser: { url in
                seenStatuses.append(signIn.status)
                final class Stop: NSObject, URLSessionTaskDelegate {
                    func urlSession(_ s: URLSession, task: URLSessionTask, willPerformHTTPRedirection r: HTTPURLResponse, newRequest: URLRequest, completionHandler: @escaping (URLRequest?) -> Void) { completionHandler(nil) }
                }
                let (_, resp) = try await URLSession.shared.data(from: url, delegate: Stop())
                return URL(string: (resp as! HTTPURLResponse).value(forHTTPHeaderField: "Location")!)!
            },
            verify: { _, cred in
                seenStatuses.append(signIn.status)
                #expect(cred == .oauth("ACC-1"))
            }
        )

        let boxId = try #require(id)
        #expect(seenStatuses == [.waiting, .working])
        #expect(signIn.status == .done(boxId))
        let savedBox = try #require(mailboxes[boxId])
        #expect(savedBox.kind == .oauth && savedBox.oauthProvider == "microsoft" && !savedBox.send)
        let token = try #require(mailboxes.oauthToken(savedBox))
        #expect(token.access == "ACC-1" && token.refresh == "REF-1" && !token.description.contains("ACC-1") && !token.description.contains("REF-1"))

        // Tokens must live in Keychain/Secrets only, never in mail.json on disk.
        let diskJson = try String(contentsOf: folder.appending(path: "mail.json"), encoding: .utf8)
        #expect(!diskJson.contains("ACC-1") && !diskJson.contains("REF-1"))

        // Wrong state is rejected
        _ = await signIn.run(address: "sam@outlook.com", send: false, mailboxes: mailboxes, browser: { _ in URL(string: "is.roundhouse.caboose://oauth?code=C1&state=WRONG")! })
        if case .failed(let msg) = signIn.status { #expect(msg.contains("does not belong")) } else { Issue.record("Expected failed state mismatch") }

        // Admin consent required sets .needsAdmin
        _ = await signIn.run(address: "dana@work.example", send: false, mailboxes: mailboxes, browser: { url in
            let state = URLComponents(url: url, resolvingAgainstBaseURL: false)?.queryItems?.first { $0.name == "state" }?.value ?? ""
            return URL(string: "is.roundhouse.caboose://oauth?error=consent_required&error_description=AADSTS90094&state=\(state)")!
        })
        #expect(signIn.status == .needsAdmin)

        // Cancelled browser session
        _ = await signIn.run(address: "sam@outlook.com", send: false, mailboxes: mailboxes, browser: { _ in throw ASWebAuthenticationSessionError(.canceledLogin) })
        #expect(signIn.status == .failed("Sign-in was cancelled."))

        // Missing refresh token fails without saving
        tokenResponse.set(StandIn.Reply.json(200, #"{"access_token":"ACC-2","expires_in":3600}"#))
        let noRefresh = await signIn.run(address: "other@outlook.com", send: false, mailboxes: mailboxes, browser: { url in
            let state = URLComponents(url: url, resolvingAgainstBaseURL: false)?.queryItems?.first { $0.name == "state" }?.value ?? ""
            return URL(string: "is.roundhouse.caboose://oauth?code=C2&state=\(state)")!
        })
        #expect(noRefresh == nil && mailboxes.find("other@outlook.com") == nil)
    }

    @Test func tokenRefreshAndTransientVsInvalidGrantHandling() async throws {
        let tokenReply = ReplyBox(StandIn.Reply.json(200, #"{"access_token":"NEW-ACC","refresh_token":"NEW-REF","expires_in":3600,"scope":"https://outlook.office.com/IMAP.AccessAsUser.All offline_access"}"#))
        web.on("/token") { _ in tokenReply.get() }

        let mailboxes = Mailboxes(folder: folder, secrets: secrets, oauthHosts: MailOAuthHosts(standIn: web.url), now: { self.clock.now }, oauthSession: URLSession(configuration: .ephemeral))
        var box = Mailbox("sam@outlook.com", MailOAuth.outlook)
        box.kind = .oauth; box.oauthProvider = "microsoft"
        let id = try mailboxes.keepOAuth(box, token: MailOAuthToken(access: "ACC-1", refresh: "REF-1", expiresAt: clock.now.addingTimeInterval(600), scope: MailOAuth.msImap, clientId: MailOAuth.msClient, tenant: "common"))

        // Fresh token does not hit /token
        #expect(try await mailboxes.freshCredential(for: id) == .oauth("ACC-1"))
        #expect(tokenReply.hits == 0)

        // Within 120s of expiry triggers refresh and stores rotated tokens
        clock.now = clock.now.addingTimeInterval(500)
        #expect(try await mailboxes.freshCredential(for: id) == .oauth("NEW-ACC"))
        #expect(tokenReply.hits == 1)
        #expect(mailboxes.oauthToken(mailboxes[id]!)?.access == "NEW-ACC")
        #expect(mailboxes.oauthToken(mailboxes[id]!)?.refresh == "NEW-REF")

        // 503 transient failure keeps the account usable as offline without signing out
        clock.now = clock.now.addingTimeInterval(3600)
        tokenReply.set(StandIn.Reply.json(503, "{}"))
        do {
            _ = try await mailboxes.freshCredential(for: id)
            Issue.record("Expected offline error")
        } catch let e as MailFault {
            #expect(e.kind == .offline)
        }
        #expect(mailboxes.works(mailboxes[id]!))

        // invalid_grant ends the sign-in and sets signInNote
        tokenReply.set(StandIn.Reply.json(400, #"{"error":"invalid_grant"}"#))
        do {
            _ = try await mailboxes.freshCredential(for: id)
            Issue.record("Expected signInAgain error")
        } catch let e as MailFault {
            #expect(e.kind == .signInAgain)
        }
        #expect(mailboxes[id]?.state == .failed(.signInAgain))
        #expect(!mailboxes.works(mailboxes[id]!))
        #expect(mailboxes[id]?.signInNote == MailOAuth.endedNote)
    }

    @Test func imapAndSmtpXoauth2AgainstMailStandInAndSeveralAccounts() async throws {
        let standIn = try MailStandIn(
            password: "pw-1",
            oauthToken: "TOK-1",
            "From: Dana <dana@work.example>\nTo: sam@outlook.com\nSubject: Q4 plan\nDate: Fri, 11 Dec 2026 10:00:00 +0000\n\nReady.\n"
        )
        let mailboxes = Mailboxes(folder: folder, secrets: secrets, oauthHosts: MailOAuthHosts(standIn: web.url), now: { self.clock.now }, oauthSession: URLSession(configuration: .ephemeral))
        var ms = Mailbox("sam@outlook.com", MailOAuth.outlook)
        ms.kind = .oauth; ms.oauthProvider = "microsoft"
        ms.imap = "127.0.0.1"; ms.imapPort = standIn.imapPort; ms.smtp = "127.0.0.1"; ms.smtpPort = standIn.smtpPort
        let msId = try mailboxes.keepOAuth(ms, token: MailOAuthToken(access: "TOK-1", refresh: "REF-1", expiresAt: clock.now.addingTimeInterval(3600), scope: "\(MailOAuth.msImap) \(MailOAuth.msSmtp)", clientId: MailOAuth.msClient, tenant: "common"), send: true)

        // Second mailbox (app password) alongside Microsoft OAuth mailbox
        let kagiId = try mailboxes.keep(Mailbox("sam@kagimail.com", Providers.kagi), "app-pw")
        #expect(mailboxes.all.count == 2)
        #expect(mailboxes.works(mailboxes[msId]!) && mailboxes.works(mailboxes[kagiId]!))

        // Direct protocol test over ScriptedWire for IMAP + SMTP XOAUTH2 (local NWConnection without TLS via Debug or ScriptedWire)
        let imapWire = ScriptedWire("* OK ready\r\nA1 OK in\r\n")
        let imap = ImapClient(imapWire)
        try await imap.greeting()
        try await imap.authenticateXoauth2("sam@outlook.com", "TOK-1")
        #expect(imapWire.text.contains("A1 AUTHENTICATE XOAUTH2 \(ImapClient.xoauth2("sam@outlook.com", "TOK-1"))"))

        let imapRefused = ScriptedWire("* OK ready\r\n+ eyJzdGF0dXMiOiI0MDEifQ==\r\nA1 NO [AUTHENTICATIONFAILED] expired\r\n")
        let imap2 = ImapClient(imapRefused)
        try await imap2.greeting()
        do {
            try await imap2.authenticateXoauth2("sam@outlook.com", "BAD")
            Issue.record("Expected signInAgain")
        } catch let e as MailFault {
            #expect(e.kind == .signInAgain)
            #expect(imapRefused.text.hasSuffix("\r\n\r\n"))
        }

        let smtpWire = ScriptedWire("220 hi\r\n250-hello\r\n250 AUTH PLAIN XOAUTH2\r\n235 ok\r\n250 ok\r\n250 ok\r\n354 go\r\n250 queued\r\n221 bye\r\n")
        let msg = try MailBuilder.build(from: "sam@outlook.com", to: ["dana@work.example"], subject: "Hi", body: "Text", id: "<1@x>", date: clock.now)
        try await SmtpClient(smtpWire).send(greets: true, "sam@outlook.com", "TOK-1", from: "sam@outlook.com", to: ["dana@work.example"], msg, oauth: true)
        #expect(smtpWire.text.contains("AUTH XOAUTH2 \(ImapClient.xoauth2("sam@outlook.com", "TOK-1"))"))

        // Removing Kagi leaves Microsoft account and its Keychain token intact
        mailboxes.remove(mailboxes[kagiId]!)
        #expect(mailboxes.all.count == 1 && mailboxes.oauthToken(mailboxes[msId]!)?.access == "TOK-1")
    }
}

nonisolated private final class ScriptedWire: MailWire {
    private var rest: Data
    private(set) var written = Data()
    var text: String { String(latin: written) }
    init(_ script: String) { rest = Data(script.utf8) }
    func line() async throws -> String {
        guard let i = rest.firstIndex(of: 10) else { throw MailFault.offline }
        defer { rest = Data(rest[(i + 1)...]) }
        return String(latin: rest[..<i]).replacing("\r", with: "")
    }
    func bytes(_ n: Int) async throws -> Data { defer { rest = Data(rest.dropFirst(n)) }; return Data(rest.prefix(n)) }
    private var strict = StrictLines()
    func write(_ d: Data) async throws { let ok = strict.takes(d); #expect(ok, "a letter outside ASCII and outside a literal"); written.append(d) }
    func close() {}
}
