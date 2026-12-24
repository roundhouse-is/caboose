import Foundation

/// The addresses of Google that backups use. Only a debug build can change them.
nonisolated struct DriveHosts: Sendable {
    var auth = "https://accounts.google.com/o/oauth2/v2/auth", token = "https://oauth2.googleapis.com/token", api = "https://www.googleapis.com/drive/v3", upload = "https://www.googleapis.com/upload/drive/v3"
    init() {}
    init(standIn base: String) { auth = base + "/auth"; token = base + "/token"; api = base + "/drive/v3"; upload = base + "/upload/drive/v3" }
    /// An upload address comes from an answer, and the access token goes with it, so it has to be on the host that was asked.
    func owns(_ url: URL) -> Bool { URL(string: upload).map { $0.scheme == url.scheme && $0.host() == url.host() && $0.port == url.port } ?? false }
}

/// The sign-in for Drive. It is kept in the Keychain and nowhere else. Only the client that it was made with can renew it.
nonisolated struct DriveAccount: Codable, Equatable, CustomStringConvertible {
    var email: String, client: String, access: String, refresh: String, expires: Date, scope: String
    /// Why Google ended it. The address stays, so that the person knows which one to sign in with.
    var ended = ""
    var description: String { "DriveAccount(redacted)" }
}

/// The sign-in at Google for Drive alone, with PKCE and the app's own client. Nothing here revokes a sign-in at Google: that would end those
/// on the person's other phones too.
@Observable final class Drive {
    /// Files that this app made, and nothing else in the Drive.
    nonisolated static let scope = "https://www.googleapis.com/auth/drive.file"
    static let ended = "Google ended this sign-in. Sign in again to go on. The backups in your Drive are still there. It ends when you remove Caboose from your Google account, when it is not used for six months, and after 7 days while the Google Cloud project is in Testing mode."
    /// The client id comes from the build and is not in the sources, because Google does not allow that.
    static var built: String { (Bundle.main.object(forInfoDictionaryKey: "GoogleClient") as? String ?? "").trimmingCharacters(in: .whitespaces) }

    enum Status: Equatable { case idle, waiting, working, failed(String) }
    private(set) var account: DriveAccount?
    private(set) var status = Status.idle
    let hosts: DriveHosts, client: String
    private let secrets: Secrets, now: () -> Date
    @ObservationIgnored private var renewing: Task<String, Error>?
    @ObservationIgnored let carrier: any DriveCarrier
    /// How long to wait after so many misses.
    @ObservationIgnored var pause: (Int) async throws -> Void = { try await Task.sleep(for: .seconds(1 << ($0 - 1))) }

    init(_ secrets: Secrets, hosts: DriveHosts? = nil, client: String? = nil, carrier: any DriveCarrier = DriveSend.shared, now: @escaping () -> Date = { .now }) {
        #if DEBUG
        let base = hosts == nil ? Debug.drive : nil
        #else
        let base: String? = nil
        #endif
        self.hosts = hosts ?? base.map(DriveHosts.init(standIn:)) ?? DriveHosts()
        self.client = client ?? (base == nil ? Self.built : "stand-in.apps.googleusercontent.com")
        self.secrets = secrets; self.carrier = carrier; self.now = now
        read()
    }
    /// There is a sign-in, and the Keychain does not give it now.
    private(set) var shut = false
    private func read() {
        let found = secrets.look(.drive)
        shut = found == .notNow
        if case .text(let s) = found { account = try? JSONDecoder().decode(DriveAccount.self, from: Data(s.utf8)) }
    }
    func reopen() { if shut { read() } }
    private func keep(_ a: DriveAccount?) throws {
        try secrets.put(a.map { String(decoding: try JSONEncoder().encode($0), as: UTF8.self) } ?? "", in: .drive)
        account = a; shut = false
    }
    /// `keep` for what Google changed.
    private func renewed(_ a: DriveAccount) throws {
        secrets.renew(String(decoding: try JSONEncoder().encode(a), as: UTF8.self), in: .drive)
        account = a; shut = false
    }
    /// Without a client nobody can sign in, so Drive is not shown.
    var offered: Bool { !client.isEmpty || account != nil || shut }
    var ready: Bool { account.map(\.ended.isEmpty) ?? false }
    var api: DriveApi { DriveApi(hosts: hosts, carrier: carrier, pause: pause) { [weak self] in guard let self else { throw CancellationError() }; return try await token(refused: $0) } }

    // MARK: Signing in

    /// The way back for a client of the type iOS is its own id turned round.
    nonisolated static func callback(_ client: String) -> String { client.split(separator: ".").reversed().joined(separator: ".") }
    private static func redirect(_ client: String) -> String { callback(client) + ":/oauth" }

    static func page(_ hosts: DriveHosts, _ client: String, challenge: String, state: String, hint: String = "") -> URL? {
        let all = [("client_id", client), ("response_type", "code"), ("redirect_uri", redirect(client)), ("scope", scope), ("code_challenge", challenge), ("code_challenge_method", "S256"), ("state", state),
                   // Without consent Google sends a refresh token only the first time.
                   ("access_type", "offline"), ("prompt", "consent select_account")] + (hint.isEmpty ? [] : [("login_hint", hint)])
        return URL(string: hosts.auth)?.asking(all.map { URLQueryItem(name: $0.0, value: $0.1) })
    }

    /// `browser` shows a page until it comes back to the scheme that it is given. True when there is a sign-in now.
    func signIn(another: Bool = false, _ browser: (URL, String) async throws -> URL) async -> Bool {
        guard status != .waiting, status != .working else { return false }
        let verifier = PKCE.word(), state = PKCE.word(16)
        // An account keeps its client, because Google shows a client only the files that this client made.
        let client = another ? self.client : account?.client ?? self.client
        guard !client.isEmpty, let page = Self.page(hosts, client, challenge: PKCE.challenge(verifier), state: state, hint: another ? "" : account?.email ?? "") else { return false }
        status = .waiting
        do {
            let back: URL
            do { back = try await browser(page, Self.callback(client)) } catch { throw DriveFault(.signIn, SignInPage.words(error)) }
            let items = URLComponents(url: back, resolvingAgainstBaseURL: false)?.queryItems ?? []
            func item(_ n: String) -> String { items.first { $0.name == n }?.value ?? "" }
            if item("error") == "access_denied" { throw DriveFault(.signIn, "Sign-in was cancelled.") }
            guard item("state") == state, !item("code").isEmpty else { throw DriveFault(.signIn, "The sign-in did not finish. Start again.") }
            status = .working
            var a = DriveAccount(email: "", client: client, access: "", refresh: "", expires: .distantPast, scope: "")
            do { a = try await grant(["grant_type": "authorization_code", "code": item("code"), "redirect_uri": Self.redirect(client), "code_verifier": verifier], a) }
            catch let e as DriveFault where e.kind == .signIn { throw DriveFault(.signIn, "The sign-in was refused. Start again.") }
            // The person can untick a permission on Google's page.
            guard a.scope.split(separator: " ").contains(Substring(Self.scope)) else { throw DriveFault(.signIn, DriveFault.noScope) }
            guard !a.refresh.isEmpty else { throw DriveFault(.signIn, "Google gave no way to stay signed in. Start again.") }
            // This is also the first call, so an API that is switched off shows here and not at the first backup.
            let access = a.access
            a.email = try await DriveApi(hosts: hosts, carrier: carrier, pause: pause) { if $0.isEmpty { access } else { throw DriveFault(.signIn) } }.email()
            try keep(a)
            status = .idle
            return true
        } catch {
            status = .failed(error.told("The sign-in did not finish. Start again."))
            return false
        }
    }
    func calm() { if case .failed = status { status = .idle } }
    /// Forgets the sign-in on this iPhone.
    func disconnect() { renewing?.cancel(); renewing = nil; try? keep(nil); status = .idle }

    // MARK: Tokens

    /// A token that works, renewed when it is about to end. `refused` is the one that Google just turned down.
    func token(refused: String = "") async throws -> String {
        if let renewing { return try await renewing.value }
        secrets.again(); reopen()
        if shut { throw DriveFault(.busy, KeyShut.words("sign-in for Google Drive")) }
        guard let a = account else { throw DriveFault(.signIn, "Google Drive is not connected. Sign in first.") }
        if a.access != refused, a.expires.timeIntervalSince(now()) > 120 { return a.access }
        if a.refresh.isEmpty { throw end(a) }
        let t = Task { try await renew(a) }
        renewing = t
        defer { renewing = nil }
        return try await t.value
    }
    private func renew(_ a: DriveAccount) async throws -> String {
        let new: DriveAccount
        do { new = try await grant(["grant_type": "refresh_token", "refresh_token": a.refresh], a) } catch let e as DriveFault where e.kind == .signIn { throw account?.refresh == a.refresh ? end(a) : Self.changed }
        // The person may have signed out, or in with another account, while Google was answering.
        guard account?.refresh == a.refresh else { throw Self.changed }
        try renewed(new)
        return new.access
    }
    private static let changed = DriveFault(.signIn, "The Google account was changed. Try again.")
    private func end(_ a: DriveAccount) -> DriveFault {
        var a = a
        a.access = ""; a.refresh = ""; a.expires = .distantPast; a.ended = Self.ended
        try? renewed(a)
        return DriveFault(.signIn, Self.ended)
    }

    private func grant(_ form: [String: String], _ old: DriveAccount) async throws -> DriveAccount {
        var r = URLRequest(url: URL(string: hosts.token)!)
        let safe = CharacterSet(charactersIn: "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-._~")
        r.httpMethod = "POST"; r.setValue("application/x-www-form-urlencoded", forHTTPHeaderField: "Content-Type"); r.setValue("application/json", forHTTPHeaderField: "Accept")
        r.httpBody = Data(form.merging(["client_id": old.client]) { $1 }.sorted { $0.key < $1.key }.map { "\($0.key)=\($0.value.addingPercentEncoding(withAllowedCharacters: safe) ?? "")" }.joined(separator: "&").utf8)
        let a: DriveAnswer
        do { a = try await DriveApi.ask(r) } catch let e as DriveFault where e.kind == .offline { throw DriveFault(.offline, "Google cannot be reached. Check the network, then try again.") }
        let o = JSON.parse(String(decoding: a.data, as: UTF8.self)), why = o?["error"]?.text ?? ""
        if (200..<300).contains(a.code) {
            guard let access = o?["access_token"]?.text, !access.isEmpty else { throw DriveFault(.refused, "The sign-in service sent no access token.") }
            var new = old
            new.access = access; new.refresh = o?["refresh_token"]?.text ?? old.refresh; new.scope = o?["scope"]?.text ?? old.scope; new.ended = ""
            new.expires = now() + Double(o?["expires_in"]?.count ?? 0)
            return new
        }
        if ["invalid_grant", "interaction_required", "consent_required", "login_required"].contains(why) { throw DriveFault(.signIn) }
        if a.code == 429 || a.code >= 500 { throw DriveFault(.offline, "The sign-in service is unavailable (\(a.code)).") }
        if ["invalid_client", "unauthorized_client"].contains(why) { throw DriveFault(.refused, "The OAuth client id was not accepted. Check it.") }
        throw DriveFault(.refused, "The sign-in service refused the request (\(a.code)).")
    }
}
