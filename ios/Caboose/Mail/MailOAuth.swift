import Foundation

/// Microsoft OAuth tokens for one mail account, kept in the Keychain for this device only.
nonisolated struct MailOAuthToken: Codable, Equatable, Sendable, CustomStringConvertible {
    var access: String
    var refresh: String
    var expiresAt: Date
    var scope: String
    var clientId: String
    var tenant: String
    var description: String { "MailOAuthToken(redacted)" }
}

/// Microsoft Entra endpoints, or a stand-in base URL for tests.
nonisolated struct MailOAuthHosts: Sendable {
    private let standInBase: String?
    init(standIn base: String? = nil) { standInBase = base }

    func auth(tenant: String) -> String {
        standInBase.map { $0 + "/authorize" } ?? "https://login.microsoftonline.com/\(MailOAuth.tenant(tenant))/oauth2/v2.0/authorize"
    }
    func token(tenant: String) -> String {
        standInBase.map { $0 + "/token" } ?? "https://login.microsoftonline.com/\(MailOAuth.tenant(tenant))/oauth2/v2.0/token"
    }
    func adminConsent(tenant: String) -> String {
        if let standInBase { return standInBase + "/adminconsent" }
        let t = MailOAuth.adminTenant(tenant)
        return "https://login.microsoftonline.com/\(t)/v2.0/adminconsent"
    }
}

nonisolated enum TokenPlan {
    static let skewSeconds: TimeInterval = 120
    enum Step: Equatable, Sendable { case use, refresh, signIn }

    /// An access token is used until two minutes before it ends. Without a refresh token an ended one means signing in again.
    static func decide(expiresAt: Date?, now: Date, hasRefresh: Bool) -> Step {
        if let expiresAt, expiresAt.timeIntervalSince(now) > skewSeconds { return .use }
        return hasRefresh ? .refresh : .signIn
    }
}

nonisolated enum MailTokenOutcome: Equatable, Sendable, CustomStringConvertible {
    case ok(access: String, refresh: String, expiresAt: Date, scope: String)
    case signInAgain
    case needsAdmin
    case config(String)
    case transient(String)

    var description: String {
        switch self {
        case .ok: "MailTokenOutcome.ok(redacted)"
        case .signInAgain: "MailTokenOutcome.signInAgain"
        case .needsAdmin: "MailTokenOutcome.needsAdmin"
        case .config(let line): "MailTokenOutcome.config(\(line))"
        case .transient(let line): "MailTokenOutcome.transient(\(line))"
        }
    }
}

/// Microsoft sign-in for mail (Outlook.com and Microsoft 365): public client, PKCE, IMAP and SMTP XOAUTH2 scopes.
nonisolated enum MailOAuth {
    /// Microsoft requires `scheme://host`, unlike Google's single-slash custom redirect.
    static let redirectMs = "is.roundhouse.caboose://oauth"
    /// Caboose's own public client identifier (no secret). Matches Android's MailOAuth.MS_CLIENT.
    static let msClient = "ee3b6c4f-d821-41f8-8e34-1bc81ae32870"
    static let msImap = "https://outlook.office.com/IMAP.AccessAsUser.All"
    static let msSmtp = "https://outlook.office.com/SMTP.Send"
    static let outlook = Provider(name: "Outlook", imap: "outlook.office365.com", smtp: "smtp.office365.com", smtpPort: 587)
    static let endedNote = "Microsoft ended this sign-in. It ends when you change your password, an admin ends it, or it goes unused for 90 days."

    static let defaultSession: URLSession = {
        let c = URLSessionConfiguration.ephemeral
        c.httpCookieAcceptPolicy = .never
        c.timeoutIntervalForRequest = 20
        c.timeoutIntervalForResource = 20
        return URLSession(configuration: c)
    }()

    private static let tenantPattern = Finder("^[A-Za-z0-9.-]{1,100}$")
    private static let reSignIn: Set<String> = ["invalid_grant", "interaction_required", "consent_required", "login_required"]
    private static let reConfig: Set<String> = ["invalid_client", "unauthorized_client", "invalid_request", "redirect_uri_mismatch", "invalid_scope", "unsupported_grant_type"]

    static func clientId(_ own: String) -> String {
        let trimmed = own.trimmingCharacters(in: .whitespacesAndNewlines)
        return trimmed.isEmpty ? msClient : trimmed
    }

    static func tenant(_ raw: String) -> String {
        let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        return trimmed.isEmpty ? "common" : trimmed
    }

    static func validTenant(_ raw: String) -> Bool {
        tenantPattern.hit(tenant(raw))
    }

    fileprivate static func adminTenant(_ raw: String) -> String {
        let t = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        return (t.isEmpty || t == "common" || t == "consumers") ? "organizations" : t
    }

    static func scopes(send: Bool) -> [String] {
        [msImap] + (send ? [msSmtp] : []) + ["offline_access"]
    }

    static func covers(granted: String, send: Bool) -> Bool {
        let have = Set(granted.split { $0 == " " || $0 == "," }.map(String.init).filter { !$0.isEmpty })
        return scopes(send: send).filter { $0 != "offline_access" }.allSatisfy { have.contains($0) }
    }

    static func authURL(clientId: String, tenant: String = "", challenge: String, state: String, send: Bool, loginHint: String = "", hosts: MailOAuthHosts = .init()) -> URL? {
        var items = [
            URLQueryItem(name: "client_id", value: clientId.trimmingCharacters(in: .whitespacesAndNewlines)),
            URLQueryItem(name: "response_type", value: "code"),
            URLQueryItem(name: "redirect_uri", value: redirectMs),
            URLQueryItem(name: "scope", value: scopes(send: send).joined(separator: " ")),
            URLQueryItem(name: "code_challenge", value: challenge),
            URLQueryItem(name: "code_challenge_method", value: "S256"),
            URLQueryItem(name: "state", value: state),
        ]
        let hint = loginHint.trimmingCharacters(in: .whitespacesAndNewlines)
        if !hint.isEmpty { items.append(URLQueryItem(name: "login_hint", value: hint)) }
        return URL(string: hosts.auth(tenant: tenant))?.appending(queryItems: items)
    }

    struct Redirect: Equatable, Sendable {
        let code: String, state: String, error: String, detail: String
    }

    static func parseRedirect(_ url: URL) -> Redirect {
        let items = URLComponents(url: url, resolvingAgainstBaseURL: false)?.queryItems ?? []
        var map: [String: String] = [:]
        for item in items where map[item.name] == nil { map[item.name] = item.value ?? "" }
        return Redirect(code: map["code"] ?? "", state: map["state"] ?? "", error: map["error"] ?? "", detail: map["error_description"] ?? "")
    }

    static func parseToken(code: Int, body: String, now: Date, prevRefresh: String = "", prevScope: String = "", isFirst: Bool = false) -> MailTokenOutcome {
        let o = JSON.parse(body)
        if (200..<300).contains(code) {
            guard let access = o?["access_token"]?.text, !access.isEmpty else {
                return .config("The sign-in service sent no access token.")
            }
            let life = o?["expires_in"]?.count ?? 0
            let expiresAt = life > 0 ? now.addingTimeInterval(TimeInterval(life)) : Date.distantPast
            let refresh = o?["refresh_token"]?.text ?? prevRefresh
            let scope = o?["scope"]?.text ?? prevScope
            return .ok(access: access, refresh: refresh, expiresAt: expiresAt, scope: scope)
        }
        let err = o?["error"]?.text ?? ""
        let desc = o?["error_description"]?.text ?? ""
        if isFirst && MailAdminApproval.needed(error: err, detail: desc) { return .needsAdmin }
        if reSignIn.contains(err) { return .signInAgain }
        if code == 429 || code >= 500 { return .transient("The sign-in service is unavailable (\(code)).") }
        if reConfig.contains(err) { return .config(configLine(err: err, detail: desc)) }
        return .config("The sign-in service refused the request (\(code)).")
    }

    private static func configLine(err: String, detail: String) -> String {
        if detail.localizedCaseInsensitiveContains("client_secret") {
            return "This OAuth client wants a secret. Make a public client for Microsoft."
        }
        if err == "redirect_uri_mismatch" {
            return "The OAuth client does not list its redirect address. Add it and try again."
        }
        if err == "invalid_client" || err == "unauthorized_client" {
            return "The OAuth client id was not accepted. Check it."
        }
        return "The OAuth client is not set up for this sign-in."
    }

    @concurrent static func exchange(clientId: String, tenant: String, code: String, verifier: String, send: Bool, hosts: MailOAuthHosts = .init(), now: Date = .now, session: URLSession = defaultSession) async -> MailTokenOutcome {
        let scope = scopes(send: send).joined(separator: " ")
        let fields: [(String, String)] = [
            ("grant_type", "authorization_code"),
            ("code", code),
            ("redirect_uri", redirectMs),
            ("client_id", clientId.trimmingCharacters(in: .whitespacesAndNewlines)),
            ("code_verifier", verifier),
            ("scope", scope),
        ]
        return await post(url: hosts.token(tenant: tenant), form: fields, now: now, prevRefresh: "", prevScope: scope, isFirst: true, session: session)
    }

    @concurrent static func refresh(clientId: String, tenant: String, refreshToken: String, prevScope: String, hosts: MailOAuthHosts = .init(), now: Date = .now, session: URLSession = defaultSession) async -> MailTokenOutcome {
        let scope = prevScope.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ? scopes(send: false).joined(separator: " ") : prevScope
        let fields: [(String, String)] = [
            ("grant_type", "refresh_token"),
            ("refresh_token", refreshToken),
            ("client_id", clientId.trimmingCharacters(in: .whitespacesAndNewlines)),
            ("scope", scope),
        ]
        return await post(url: hosts.token(tenant: tenant), form: fields, now: now, prevRefresh: refreshToken, prevScope: prevScope, isFirst: false, session: session)
    }

    private static func post(url: String, form: [(String, String)], now: Date, prevRefresh: String, prevScope: String, isFirst: Bool, session: URLSession) async -> MailTokenOutcome {
        guard let target = URL(string: url) else { return .config("The sign-in page has an address that does not work.") }
        var req = URLRequest(url: target)
        req.httpMethod = "POST"
        req.httpBody = Data(OAuth.form(form).utf8)
        req.setValue("application/x-www-form-urlencoded", forHTTPHeaderField: "Content-Type")
        req.setValue("application/json", forHTTPHeaderField: "Accept")
        do {
            let (data, resp) = try await session.data(for: req, delegate: SameHost())
            let code = (resp as? HTTPURLResponse)?.statusCode ?? 0
            return parseToken(code: code, body: String(decoding: data, as: UTF8.self), now: now, prevRefresh: prevRefresh, prevScope: prevScope, isFirst: isFirst)
        } catch {
            return .transient("Could not reach the sign-in service.")
        }
    }
}

/// Work or school accounts where only an administrator can approve Caboose.
nonisolated enum MailAdminApproval {
    private static let code = Finder("AADSTS(90094|90093|65001)\\b")
    static let subject = "Please approve the app Caboose for my mail"

    static func needed(error: String, detail: String) -> Bool {
        error == "consent_required" || code.hit(detail)
    }

    static func possible(address: String) -> Bool {
        !Providers.microsoft.contains(Providers.domain(address.trimmingCharacters(in: .whitespacesAndNewlines)))
    }

    static func url(clientId: String, tenant: String, send: Bool, hosts: MailOAuthHosts = .init()) -> String {
        let items = [
            URLQueryItem(name: "client_id", value: clientId.trimmingCharacters(in: .whitespacesAndNewlines)),
            URLQueryItem(name: "scope", value: MailOAuth.scopes(send: send).joinBySpace()),
            URLQueryItem(name: "redirect_uri", value: MailOAuth.redirectMs),
            URLQueryItem(name: "state", value: "admin"),
        ]
        return URL(string: hosts.adminConsent(tenant: tenant))?.appending(queryItems: items).absoluteString ?? ""
    }

    static func message(clientId: String, tenant: String, address: String, send: Bool, hosts: MailOAuthHosts = .init()) -> String {
        let id = clientId.trimmingCharacters(in: .whitespacesAndNewlines)
        let addr = address.trimmingCharacters(in: .whitespacesAndNewlines)
        let smtpLine = send ? "- SMTP.Send, to send mail as that person\n" : ""
        return """
        Hello,

        I would like to use my work mail (\(addr)) in Caboose, an app on my phone. Microsoft says that an administrator has to approve the app first.

        App: Caboose
        Application (client) ID: \(id)
        Permissions, all delegated:
        - IMAP.AccessAsUser.All, to open the mailbox of the person who signs in
        \(smtpLine)- offline_access, to stay signed in

        To approve it, open this address and sign in as an administrator:
        \(url(clientId: id, tenant: tenant, send: send, hosts: hosts))

        This approves the app for the whole organisation. At the end the browser goes to an address that only the app on a phone can open, so it may show an error. The approval is saved by then.

        Caboose talks to Microsoft directly from the phone. The text of mails it reads for me goes to the AI server that I have set up in it.
        """
    }
}

private extension Array where Element == String {
    nonisolated func joinBySpace() -> String { joined(separator: " ") }
}

/// Interactive Microsoft OAuth sign-in flow for mail on iPhone.
@Observable final class MailSignIn {
    enum Status: Equatable {
        case idle
        case waiting
        case working
        case done(Int)
        case failed(String)
        case needsAdmin
    }

    private(set) var status: Status = .idle
    private let hosts: MailOAuthHosts
    private let now: () -> Date
    private let session: URLSession

    init(hosts: MailOAuthHosts = .init(), now: @escaping () -> Date = { .now }, session: URLSession = MailOAuth.defaultSession) {
        self.hosts = hosts
        self.now = now
        self.session = session
    }

    func reset() { status = .idle }

    func run(
        address: String,
        send: Bool,
        ownClientId: String = "",
        tenant: String = "",
        mailboxes: Mailboxes,
        old: Mailbox? = nil,
        browser: (URL) async throws -> URL,
        verify: ((Mailbox, MailCredential) async throws -> Void)? = nil
    ) async -> Int? {
        let trimmed = address.trimmingCharacters(in: .whitespacesAndNewlines)
        guard MailBuilder.valid(trimmed) else {
            status = .failed("Type your address first.")
            return nil
        }
        guard MailOAuth.validTenant(tenant) else {
            status = .failed("The tenant can hold only letters, digits, dots and hyphens.")
            return nil
        }
        let existingToken = old.flatMap { mailboxes.oauthToken($0) }
        let chosenClient = ownClientId.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
            ? (existingToken?.clientId ?? MailOAuth.msClient)
            : MailOAuth.clientId(ownClientId)
        let chosenTenant = tenant.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
            ? (existingToken?.tenant ?? "common")
            : MailOAuth.tenant(tenant)

        let verifier = PKCE.word()
        let state = PKCE.word(24)
        guard let url = MailOAuth.authURL(clientId: chosenClient, tenant: chosenTenant, challenge: PKCE.challenge(verifier), state: state, send: send, loginHint: trimmed, hosts: hosts) else {
            status = .failed("The sign-in page has an address that does not work.")
            return nil
        }

        status = .waiting
        let back: URL
        do {
            back = try await browser(url)
        } catch {
            status = .failed("Sign-in was cancelled.")
            return nil
        }

        let r = MailOAuth.parseRedirect(back)
        guard r.state == state else {
            status = .failed("This answer does not belong to the sign-in that Caboose started. Try again.")
            return nil
        }
        if !r.error.isEmpty || r.code.isEmpty {
            if MailAdminApproval.needed(error: r.error, detail: r.detail) {
                status = .needsAdmin
            } else {
                status = .failed(r.error == "access_denied" ? "Sign-in was cancelled." : "The sign-in did not finish. Start again.")
            }
            return nil
        }

        status = .working
        let outcome = await MailOAuth.exchange(clientId: chosenClient, tenant: chosenTenant, code: r.code, verifier: verifier, send: send, hosts: hosts, now: now(), session: session)
        let ok: (access: String, refresh: String, expiresAt: Date, scope: String)
        switch outcome {
        case .ok(let access, let refresh, let expiresAt, let scope):
            ok = (access, refresh, expiresAt, scope)
        case .signInAgain:
            status = .failed("The sign-in was refused. Start again.")
            return nil
        case .needsAdmin:
            status = .needsAdmin
            return nil
        case .config(let line), .transient(let line):
            status = .failed(line)
            return nil
        }
        guard !ok.refresh.isEmpty else {
            status = .failed("The sign-in gave no way to renew itself. Remove Caboose from your account's apps and try again.")
            return nil
        }

        var box = Mailbox(trimmed, MailOAuth.outlook)
        box.kind = .oauth
        box.oauthProvider = "microsoft"
        let token = MailOAuthToken(access: ok.access, refresh: ok.refresh, expiresAt: ok.expiresAt, scope: ok.scope, clientId: chosenClient, tenant: chosenTenant)
        do {
            if let verify {
                try await verify(box, .oauth(token.access))
            } else {
                try await MailServer(box: box, credential: .oauth(token.access)).check()
            }
            let id = try mailboxes.keepOAuth(box, token: token, send: send)
            status = .done(id)
            return id
        } catch let e as MailFault {
            let line = e.kind == .signInAgain
                ? "Microsoft did not accept this sign-in for \(trimmed). Choose that account in the browser."
                : e.told("The mail connection failed.")
            status = .failed(line)
            return nil
        } catch {
            status = .failed(error.told("The mail connection failed."))
            return nil
        }
    }
}
