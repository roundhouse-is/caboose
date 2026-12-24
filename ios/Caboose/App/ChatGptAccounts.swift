import Foundation

/// One registration of Caboose with a ChatGPT account: the id that OpenAI issued and who signed in with it. It outlives the tokens, so that
/// the next sign-in is the same one. Two of them may have the same email, for two workspaces.
struct ChatGptAccount: Codable, Equatable, Identifiable, CustomStringConvertible {
    var client: String, subject: String, email = ""
    /// The address of the server that uses it, see `ChatGpt.address`.
    var server = ""
    var idToken = "", access = "", refresh = "", scopes: Set<String> = []
    var ends = Date.distantPast
    /// OpenAI wants no new token before. Nil when it did not say.
    var from: Date?
    /// Signing out has begun. Nothing is sent any more, and the token is only there to be ended.
    var leaving = false
    /// OpenAI does not know the issued id any more, so the next sign-in has to be a new registration.
    var gone = false

    var id: String { client }
    var signedIn: Bool { !leaving && !(access.isEmpty && refresh.isEmpty) }
    /// Signed in is not yet allowed to use the plan.
    var mayChat: Bool { signedIn && scopes.contains(ChatGpt.planScope) }
    var out: ChatGptAccount { ChatGptAccount(client: client, subject: subject, email: email, server: server, gone: gone) }
    var description: String { "ChatGptAccount(redacted)" }
}

/// What is asked of the browser. It lives only as long as the page is open.
struct ChatGptAttempt { var state = PKCE.word(24), nonce = PKCE.word(24), verifier = PKCE.word(), callback = "", client = "" }

/// The ChatGPT accounts of this iPhone and their tokens. They are in the Keychain, for this device only. Tokens are renewed by one caller at
/// a time, and never by the task of a message: Stop would otherwise throw away a token that was just replaced.
@Observable final class ChatGptAccounts {
    private struct Kept: Codable {
        var accounts: [ChatGptAccount] = []
        /// Names this phone to OpenAI, the same for every account and sign-in. It is no secret and says nothing about anybody. A new phone
        /// gets its own, so it is in no backup.
        var host = "urn:uuid:\(UUID().uuidString.lowercased())"
        /// The id of a first registration whose code was not taken. The next attempt goes on with it.
        var issued = ""
        var welcomed = false
    }
    private var kept: Kept { didSet { store() } }
    private let secrets: Secrets
    @ObservationIgnored private let now: () -> Date
    @ObservationIgnored private let pauses: [Duration]
    /// Told the address of a server whose sign-in ended at OpenAI.
    @ObservationIgnored var lost: (String) -> Void = { _ in }
    /// A sign-out that OpenAI did not confirm, until somebody has read it.
    var unsure = false

    init(_ secrets: Secrets, now: @escaping () -> Date = { .now }, pauses: [Duration] = [.seconds(1), .seconds(4)]) {
        self.secrets = secrets; self.now = now; self.pauses = pauses
        kept = (try? JSONDecoder().decode(Kept.self, from: Data(secrets[.chatgpt].utf8))) ?? Kept()
        shut = secrets.look(.chatgpt) == .notNow
    }
    /// The accounts are there, and the Keychain does not give them now. Nothing is written until it does.
    private(set) var shut = false
    /// Takes the accounts as soon as they open, and with them what came meanwhile.
    func reopen() {
        guard shut else { return }
        let found = secrets.look(.chatgpt)
        guard found != .notNow else { return }
        shut = false
        guard case .text(let s) = found, var old = try? JSONDecoder().decode(Kept.self, from: Data(s.utf8)) else { return }
        for a in kept.accounts {
            old.accounts.removeAll { $0.client == a.client }
            if !a.server.isEmpty { for i in old.accounts.indices where old.accounts[i].server == a.server { old.accounts[i].server = "" } }
            old.accounts.append(a)
        }
        if !kept.issued.isEmpty { old.issued = kept.issued }
        old.welcomed = old.welcomed || kept.welcomed
        kept = old
    }
    /// What the Keychain does not take stays good until the app ends.
    private func store() { reopen(); if !shut, let d = try? JSONEncoder().encode(kept) { try? secrets.put(String(decoding: d, as: UTF8.self), in: .chatgpt) } }

    var all: [ChatGptAccount] { kept.accounts }
    /// Written down when it is first needed.
    func host() -> String { store(); return kept.host }
    var issued: String { kept.issued }
    func of(_ server: String) -> ChatGptAccount? { server.isEmpty ? nil : all.first { $0.server == server } }
    func by(_ client: String) -> ChatGptAccount? { all.first { $0.client == client } }
    private func save(_ a: ChatGptAccount) { if let i = all.firstIndex(where: { $0.client == a.client }) { kept.accounts[i] = a } else { kept.accounts.append(a) } }
    private func drop(_ client: String) { kept.accounts.removeAll { $0.client == client } }

    /// True once, for the first account that may use its plan.
    func firstTime() -> Bool { let first = !kept.welcomed; if first { kept.welcomed = true }; return first }
    /// A sign-in that ended in another way than with a code is no reason to go on with its id.
    func forgetIssued() { if !kept.issued.isEmpty { kept.issued = "" } }

    // MARK: Signing in

    private static let away = OAuthFault("Cannot reach ChatGPT. Check the connection and start again.", .network)

    /// Trades the code of `a` for tokens and keeps them when everything about them is right. `client` is the issued id.
    @discardableResult func take(_ a: ChatGptAttempt, code: String, client: String) async throws -> ChatGptAccount {
        let known = by(client), t: ChatGpt.Tokens, keys: String
        do { t = try await ChatGpt.exchange(client, code: code, verifier: a.verifier, callback: a.callback) } catch let e as ChatGpt.Refused {
            // OpenAI wants the next try to use the issued id. It belongs to one account and workspace, so after a second no it is let go.
            if known == nil { kept.issued = e.code == "invalid_grant" && a.client.isEmpty ? client : "" }
            throw OAuthFault(e.status >= 500 ? "ChatGPT has a fault. Try again in a moment." : "ChatGPT did not take the sign-in. The reason can be the plan: this needs ChatGPT Plus or Pro, and the free plan does not work. If you have one of them, start again.",
                             e.code == "invalid_grant" ? .grant : .rules, fine: ChatGpt.fine(e.code, e.status))
        } catch { throw Self.away }
        do { keys = try await ChatGpt.signingKeys() } catch { throw Self.away }
        let who = try IdToken.check(t.id, keys: keys, issuer: ChatGpt.issuer, client: client, nonce: a.nonce, now: now())
        if let known, known.subject != who.subject { throw OAuthFault("This is another ChatGPT account than before. Sign in with the same one, or choose Use another account.") }
        return try await alone { [self] in
            let scopes = (t.scopes ?? []).filter { !t.access.isEmpty || $0 != ChatGpt.planScope }
            let new = ChatGptAccount(client: client, subject: who.subject, email: who.email, server: by(client)?.server ?? "", idToken: t.id, access: t.access, refresh: t.refresh, scopes: scopes, ends: now() + Double(t.seconds), from: t.from)
            save(new); forgetIssued()
            return new
        }
    }

    /// `client` now answers for `server`. Another account that did is kept, without a server.
    func bind(_ client: String, _ server: String) {
        for i in kept.accounts.indices where kept.accounts[i].client != client && kept.accounts[i].server == server { kept.accounts[i].server = "" }
        if var a = by(client), a.server != server { a.server = server; save(a) }
    }

    // MARK: Tokens

    /// The token for a request, renewed shortly before it ends.
    func token(_ server: String) async throws -> String {
        let a = try ready(server)
        if !due(a) { return a.access }
        return try await alone { [self] in let a = try ready(server); return due(a) ? try await renewed(a) : a.access }
    }
    /// After OpenAI refused the token `used`: another one, or nil when there is none to try. It throws when the sign-in has ended.
    func other(_ server: String, than used: String) async throws -> String? {
        try await alone { [self] in
            let a = try ready(server)
            if a.access != used { return a.access }
            if let from = a.from, now() < from { return nil }
            let new = try await renewed(a, must: true)
            return new == used ? nil : new
        }
    }

    private func ready(_ server: String) throws -> ChatGptAccount {
        reopen()
        if shut, of(server) == nil { throw ChatGptFault.shut }
        guard let a = of(server), a.signedIn else { throw ChatGptFault.signedOut }
        guard a.mayChat else { throw ChatGptFault.planOff }
        return a
    }
    private func due(_ a: ChatGptAccount) -> Bool { now() >= a.ends - 300 && (now() >= a.from ?? .distantPast || now() >= a.ends - 30) }

    @ObservationIgnored private var turn: Task<Void, Never>?
    private func alone<T: Sendable>(_ act: @escaping () async throws -> T) async throws -> T {
        let before = turn, mine = Task { await before?.value; return try await act() }
        turn = Task { _ = await mine.result }
        return try await mine.value
    }

    /// The words for a refresh token that is worth nothing any more.
    private static let ended: Set = ["invalid_grant", "invalid_refresh_token", "token_expired", "refresh_token_expired", "refresh_token_invalidated", "refresh_token_reused"]
    private static let noClient = "invalid_client"

    private func renewed(_ a: ChatGptAccount, must: Bool = false) async throws -> String {
        let t: ChatGpt.Tokens
        do { t = try await ChatGpt.refresh(a.client, a.refresh) } catch {
            if let e = error as? ChatGpt.Refused, Self.ended.contains(e.code) || e.code == Self.noClient || a.refresh.isEmpty {
                // The ID token stays: it only says which account to offer next time.
                var b = a.out
                b.idToken = a.idToken; b.gone = e.code == Self.noClient
                save(b); lost(a.server)
                throw ChatGptFault.signedOut
            }
            // Anything else may pass, and says nothing about the sign-in.
            if !must, now() < a.ends { return a.access }
            if let e = error as? ChatGpt.Refused { throw ChatGptFault.later(e.status) }
            throw ServerError.unreachable.by(ChatGpt.name)
        }
        // It can have got another server meanwhile.
        var b = by(a.client) ?? a
        b.access = t.access; b.scopes = t.scopes ?? a.scopes; b.ends = now() + Double(t.seconds); b.from = t.from
        if !t.refresh.isEmpty { b.refresh = t.refresh }
        save(b)
        guard b.mayChat else { throw b.leaving ? ChatGptFault.signedOut : ChatGptFault.planOff }
        return b.access
    }

    // MARK: Signing out

    /// Signs `client` out: no request goes out from now on, the sign-in is ended at OpenAI and the tokens are deleted. The registration stays
    /// for the next time unless `forget`. False when OpenAI did not confirm it.
    @discardableResult func leave(_ client: String, forget: Bool) async -> Bool {
        guard var a = by(client) else { return true }
        func clear() { if forget { drop(client) } else if let a = by(client) { save(a.out) } }
        if a.refresh.isEmpty { clear(); return true }
        a.leaving = true
        if forget { a.server = "" }
        save(a)
        let done = try? await alone { [self] in
            defer { clear() }
            let last = by(client)?.refresh ?? ""
            for i in 0...pauses.count {
                do { return try await ChatGpt.revoke(client, last) } catch { if i < pauses.count { try? await Task.sleep(for: pauses[i]) } }
            }
            return false
        }
        if done != true { unsure = true }
        return done == true
    }
    /// Ends what a process that was killed had begun.
    func sweep() async { for a in all where a.leaving { await leave(a.client, forget: a.server.isEmpty) } }
}
