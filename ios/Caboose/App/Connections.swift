import Foundation

/// One MCP server the user added. Its key or sign-in is in the Keychain under `id`.
nonisolated struct Connection: Codable, Identifiable, Equatable, Hashable {
    var id = UUID()
    var name: String, url: String, on = true
    /// The MCP version it last spoke, so the app need not ask again after a restart.
    var speaks: String?
    /// Whether a key or a sign-in was ever kept for it. One that never had any is used without asking the Keychain. Nil in an entry of an
    /// older version, until the Keychain has said.
    var sealed: Bool?

    /// The front of its tools' names.
    var prefix: String {
        let s = name.lowercased().replacing(/[^a-z0-9]+/, with: "_").trimmingCharacters(in: CharacterSet(charactersIn: "_"))
        return s.isEmpty ? "server" : String(s.prefix(32))
    }
    /// The names its tools go by in the prompt: 64 characters at most, without any that a model server refuses, and no two the same.
    func names(_ tools: [MCPTool]) -> [(name: String, tool: MCPTool)] {
        var used = Set<String>()
        return tools.map { t in
            let whole = String("\(prefix)__\(t.name.replacing(/[^A-Za-z0-9_-]/, with: "_"))".prefix(64))
            var n = whole, i = 2
            while !used.insert(n).inserted { n = whole.prefix(61) + "_\(i)"; i += 1 }
            return (n, t)
        }
    }
}

/// What is kept secret for one server or mailbox: a fixed key, an MCP sign-in, or a mail OAuth token.
nonisolated struct Secret: Codable, Equatable { var key = "", signIn: SignIn? = nil, mailOAuth: MailOAuthToken? = nil }

/// Where the secrets are. Reading the Keychain takes time and fails while the phone is locked, so what was read is remembered.
final class Secrets {
    private var known: [UUID: Secret] = [:]
    /// Those that never had a secret, so that what the Keychain says about them does not matter.
    private var none: Set<UUID> = []
    /// Told before the first secret of one of those is kept.
    var first: ((UUID) throws -> Void)?
    let saved: Bool
    private let keychain: (UUID) -> Keychain.Found, write: (String, String, Keychain.Drawer) throws -> Void
    /// How the drawers that hold no more than names are read.
    let drawer: (String, Keychain.Drawer) -> Keychain.Found
    init(saved: Bool = true, keychain: @escaping (UUID) -> Keychain.Found = { Keychain.look($0.uuidString, in: .connection) }, drawer: @escaping (String, Keychain.Drawer) -> Keychain.Found = { Keychain.look($0, in: $1) },
         write: @escaping (String, String, Keychain.Drawer) throws -> Void = { try Keychain.save($0, for: $1, in: $2) }) {
        self.saved = saved; self.keychain = keychain; self.write = write
        let shelf = shelf
        self.drawer = saved ? drawer : { shelf.texts["\($1.rawValue)/\($0)"].map { .text($0) } ?? .gone }
    }
    /// What the drawers hold when nothing is saved.
    private final class Shelf { var texts: [String: String] = [:] }
    private let shelf = Shelf()
    /// Writes what `drawer` reads. An empty text takes the entry away.
    func keep(_ text: String, for account: String, in d: Keychain.Drawer) throws {
        if saved { try Keychain.save(text, for: account, in: d) } else { shelf.texts["\(d.rawValue)/\(account)"] = text.isEmpty ? nil : text }
    }
    func drop(_ account: String, in d: Keychain.Drawer) {
        if saved { Keychain.remove(account, in: d) } else { shelf.texts["\(d.rawValue)/\(account)"] = nil }
    }

    subscript(_ id: UUID) -> Secret { if case .there(let s) = look(id) { s } else { Secret() } }
    /// Whether a secret is there, is gone for good, or only cannot be opened just now.
    enum Look { case there(Secret), gone, notNow }
    func look(_ id: UUID) -> Look {
        if let s = known[id] { return .there(s) }
        guard saved, !none.contains(id) else { return .gone }
        switch keychain(id) {
        case .notNow: return .notNow
        case .gone: return .gone
        case .text(let raw):
            guard let s = try? JSONDecoder().decode(Secret.self, from: Data(raw.utf8)) else { return .gone }
            known[id] = s
            return .there(s)
        }
    }
    func shut(_ id: UUID) -> Bool { if case .notNow = look(id) { true } else { false } }
    func never(_ id: UUID) { none.insert(id) }
    func put(_ id: UUID, _ s: Secret) throws {
        known[id] = s
        // Without that word the next start would not look for it.
        if none.contains(id) { try first?(id); none.remove(id) }
        if saved { try write(String(decoding: JSONEncoder().encode(s), as: UTF8.self), id.uuidString, .connection) }
        late[id] = nil
    }
    func remove(_ id: UUID) { known[id] = nil; late[id] = nil; if saved { Keychain.remove(id.uuidString, in: .connection) } }

    /// What a service renewed and the Keychain did not take. The service may have dropped the old token already, so the new one counts from
    /// memory and is written again before each use, until it is taken or the app ends.
    private var late: [UUID: Secret] = [:], lateSingle: [Keychain.Drawer: String] = [:]
    func renew(_ id: UUID, _ s: Secret) { do { try put(id, s) } catch { late[id] = s } }
    func renew(_ s: String, in d: Keychain.Drawer) { do { try put(s, in: d) } catch { single[d] = s; lateSingle[d] = s } }
    func again() {
        for (id, s) in late { renew(id, s) }
        for (d, s) in lateSingle { renew(s, in: d) }
    }

    private var single: [Keychain.Drawer: String] = [:]
    /// The one secret of a drawer that holds no more.
    subscript(_ d: Keychain.Drawer) -> String { if case .text(let s) = look(d) { s } else { "" } }
    func look(_ d: Keychain.Drawer) -> Keychain.Found { single[d].map { .text($0) } ?? (saved ? drawer(d.rawValue, d) : .gone) }
    func put(_ s: String, in d: Keychain.Drawer) throws {
        if saved { try write(s, d.rawValue, d) }
        single[d] = s; lateSingle[d] = nil
    }
}

/// Sign-in at MCP servers: finding the service, registering, the browser, and renewing what it gave.
@Observable final class SignIns {
    enum State { case added, checking, signIn, ready, partial, fault }
    /// `detail` is a short line for the screen and never holds a token.
    struct Status: Equatable {
        var state: State, detail = "", checkedAt: Date? = nil, lastState: State? = nil
    }
    enum Outcome: Equatable { case done, open, needsClient(String), failed(String) }

    private(set) var states: [UUID: Status] = [:]
    #if DEBUG
    func seedState(_ id: UUID, _ s: State, detail: String = "") { setStatus(id, s, detail: detail) }
    #endif
    private func setStatus(_ id: UUID, _ state: State, detail: String = "") {
        let prev = states[id]
        let keptLast: State? = switch state {
        case .added, .checking, .fault: prev?.lastState ?? prev?.state
        case .ready, .partial, .signIn: state
        }
        states[id] = Status(
            state: state,
            detail: detail,
            checkedAt: state == .checking || state == .added ? prev?.checkedAt : .now,
            lastState: keptLast
        )
    }
    /// Servers whose sign-in ended by itself. A chat says so until it is back or the user closes the line. Signing out is not in here.
    private(set) var lost: Set<UUID> = []
    /// Servers whose list was open but whose call answered 401: the tool, and what the service said of its sign-in.
    @ObservationIgnored private var callAuth: [UUID: OAuth.Refused] = [:]
    private let secrets: Secrets, oauth: OAuth, now: () -> Date
    /// One renewal at a time for each server: many end the sign-in when an old refresh token comes twice.
    @ObservationIgnored private var renewing: [UUID: Task<Void, Error>] = [:]

    init(_ secrets: Secrets, _ ids: [UUID], oauth: OAuth = OAuth(), now: @escaping () -> Date = { .now }) {
        self.secrets = secrets; self.oauth = oauth; self.now = now
        for id in ids {
            if secrets.shut(id) { states[id] = Status(state: .fault, detail: KeyShut.words("sign-in")) }
            guard let s = secrets[id].signIn else { continue }
            if !s.valid { states[id] = Status(state: .signIn, detail: s.quiet ? "" : Self.ended); if !s.quiet { lost.insert(id) } }
        }
    }
    static let ended = "Sign-in expired. Sign in again."

    func status(_ id: UUID) -> Status { states[id] ?? Status(state: .added) }
    func needsSignIn(_ id: UUID) -> Bool { states[id]?.state == .signIn }
    /// Nothing of the server can be used before a sign-in. One tool that wants it does not take the open ones away.
    func closed(_ id: UUID) -> Bool { needsSignIn(id) && (callAuth[id] == nil || lost.contains(id)) }
    /// There is a sign-in to give up. A server that is open or has a key has none.
    func signedIn(_ id: UUID) -> Bool { secrets[id].signIn?.valid == true }
    func dismiss(_ id: UUID) { change(id) { $0?.quiet = true }; lost.remove(id) }

    /// What did not open is not written over, except by a person who signs in or out.
    private func change(_ id: UUID, chosen: Bool = false, _ f: (inout SignIn?) -> Void) {
        if !chosen, secrets.shut(id) { return }
        var s = secrets[id]
        f(&s.signIn)
        secrets.renew(id, s)
    }

    /// Told after each list of tools and each call that failed.
    /// Told of each report, for the last fault that the state report keeps.
    var note: ((UUID, Error?) -> Void)?
    /// A call answered 401 although the list was open: the server wants a sign-in all the same.
    func callRefused(_ id: UUID, _ tool: String, _ challenge: String?, _ e: Error) { callAuth[id] = OAuth.Refused(tool: tool, challenge: challenge); report(id, e) }
    /// The tool that was refused works again, as after a key was mended at the service.
    func callWorked(_ id: UUID, _ tool: String) { if callAuth[id]?.tool == tool { callAuth[id] = nil; report(id, nil) } }
    /// The person changed or refreshed the server, so what an earlier call said no longer counts.
    func callForgotten(_ id: UUID) { callAuth[id] = nil }
    func report(_ id: UUID, _ e: Error?) {
        note?(id, e)
        guard let e else { lost.remove(id); if states[id]?.state != .partial && callAuth[id] == nil { setStatus(id, .ready) }; return }
        if (e as? MCPFault)?.code == 401 {
            // The reason a lost sign-in gave is worth more than the 401 that follows it.
            if !lost.contains(id) { setStatus(id, .signIn) }
        } else { setStatus(id, .fault, detail: e.told("It did not answer as expected.")) }
    }

    /// One whole sign-in. `browser` shows the page and gives back the address it ended on.
    func signIn(_ c: Connection, client: String = "", clientSecret: String = "", browser: (URL) async throws -> URL) async -> Outcome {
        let was = states[c.id]
        states[c.id] = Status(state: .checking)
        do {
            guard case .protected(var s, let register) = try await oauth.probe(c.url, refused: callAuth[c.id]) else { states[c.id] = Status(state: .added); return .open }
            let old = secrets[c.id].signIn, typed = client.trimmingCharacters(in: .whitespacesAndNewlines)
            if !typed.isEmpty { s.client = typed; s.clientSecret = clientSecret.trimmingCharacters(in: .whitespacesAndNewlines) }
            else if let old, old.issuer == s.issuer, !old.client.isEmpty { s.client = old.client; s.clientSecret = old.clientSecret }
            else if let register {
                do { (s.client, s.clientSecret) = try await oauth.register(at: register) } catch let e as OAuthFault where e.kind != .network { return needsClient(c.id, e.message) }
            } else { return needsClient(c.id, "") }

            let verifier = PKCE.word(), state = PKCE.word(24)
            guard let page = oauth.page(s, challenge: PKCE.challenge(verifier), state: state) else { throw OAuthFault("The sign-in service gave an invalid address.") }
            states[c.id] = Status(state: .signIn, detail: "Waiting for the browser")
            let back: URL
            do { back = try await browser(page) } catch { return stopped(c.id, SignInPage.words(error)) }
            let said = Dictionary((URLComponents(url: back, resolvingAgainstBaseURL: false)?.queryItems ?? []).map { ($0.name, $0.value ?? "") }, uniquingKeysWith: { a, _ in a })
            guard said["state"] == state else { return stopped(c.id, "This answer does not belong to the sign-in that Caboose started. Try again.") }
            if let from = said["iss"], !OAuth.same(from, s.issuer) { return stopped(c.id, "The answer came from another service, so Caboose stopped.") }
            if let e = said["error"] { return stopped(c.id, e == "access_denied" ? "Sign-in was cancelled." : "The service refused the sign-in.") }
            guard let code = said["code"], !code.isEmpty else { return stopped(c.id, "The sign-in did not finish. Try again.") }
            states[c.id] = Status(state: .checking)
            let g = try await oauth.exchange(s, code: code, verifier: verifier)
            s.access = g.access; s.refresh = g.refresh; s.expires = expiry(g)
            if !g.scope.isEmpty { s.scope = g.scope }
            change(c.id, chosen: true) { $0 = s }
            callAuth[c.id] = nil
            states[c.id] = Status(state: .ready); lost.remove(c.id)
            return .done
        } catch {
            let why = error is CancellationError ? "Sign-in was cancelled." : error.told("It did not work. Try again.")
            if (error as? OAuthFault)?.kind == .client { change(c.id) { $0?.client = ""; $0?.clientSecret = "" } }
            states[c.id] = was?.state == .signIn ? Status(state: .signIn, detail: why) : Status(state: .fault, detail: why)
            return .failed(why)
        }
    }
    private func needsClient(_ id: UUID, _ why: String) -> Outcome { states[id] = Status(state: .signIn, detail: "It wants to know Caboose beforehand"); return .needsClient(why) }
    private func stopped(_ id: UUID, _ why: String) -> Outcome { states[id] = Status(state: .signIn, detail: why); return .failed(why) }
    private func expiry(_ g: Grant) -> Date? { g.seconds > 0 ? now().addingTimeInterval(Double(g.seconds)) : nil }

    /// The tokens are only forgotten here. The server is not told.
    func signOut(_ id: UUID) { change(id, chosen: true) { $0 = nil }; states[id] = Status(state: .signIn); lost.remove(id) }
    func forget(_ id: UUID) { states[id] = nil; lost.remove(id) }

    func bearer(_ id: UUID) -> Bearer {
        Bearer(token: { [weak self] in try await self?.token(id, rejected: $0) }, refused: { [weak self] in self?.hold(id, "The service did not accept the new sign-in.") })
    }

    /// Two refusals can be a bad hour of the service. What renews the sign-in stays, so that a later try needs no new one.
    private func hold(_ id: UUID, _ why: String) {
        guard secrets[id].signIn?.refresh.isEmpty == false else { return lose(id, why) }
        change(id) { $0?.access = ""; $0?.expires = nil }
        lost.insert(id)
        states[id] = Status(state: .signIn, detail: why)
    }

    private func lose(_ id: UUID, _ why: String, client: Bool = false) {
        change(id) { s in
            s?.access = ""; s?.refresh = ""; s?.expires = nil; s?.quiet = false
            // The service no longer knows the app, so the next sign-in registers it again.
            if client { s?.client = ""; s?.clientSecret = "" }
        }
        lost.insert(id)
        states[id] = Status(state: .signIn, detail: why)
    }

    private func token(_ id: UUID, rejected: String?) async throws -> String? {
        if let t = renewing[id] { _ = try? await t.value }
        secrets.again()
        // Asked without it, the service would say that nobody is signed in.
        if secrets.shut(id) { throw KeyShut("sign-in") }
        guard let s = secrets[id].signIn else { return nil }
        guard s.valid else { throw MCPFault.signIn }
        func holds(_ early: Double) -> Bool { !s.access.isEmpty && s.access != rejected && (s.expires.map { $0.addingTimeInterval(-early) > now() } ?? true) }
        if holds(60) { return s.access }
        guard !s.refresh.isEmpty else { lose(id, Self.ended); throw MCPFault.signIn }
        // A task of its own: a stop must not lose the new token of a service that has already dropped the old one.
        let t = renewing[id] ?? Task { defer { renewing[id] = nil }; try await renew(id, s) }
        renewing[id] = t
        do { try await t.value } catch let e as OAuthFault {
            switch e.kind {
            case .grant, .client: throw MCPFault.signIn
            case .network where holds(0): states[id] = Status(state: .partial, detail: "Could not renew the sign-in"); return s.access
            default: states[id] = Status(state: .fault, detail: e.message); throw MCPFault(e.message)
            }
        }
        return secrets[id].signIn?.access
    }

    private func renew(_ id: UUID, _ s: SignIn) async throws {
        do {
            let g = try await oauth.refresh(s)
            // Signed out, or in again, while this was under way.
            guard secrets[id].signIn?.refresh == s.refresh else { throw OAuthFault("The sign-in is no longer valid.", .grant) }
            change(id) { $0?.access = g.access; if !g.refresh.isEmpty { $0?.refresh = g.refresh }; $0?.expires = expiry(g) }
            callAuth[id] = nil
            if states[id]?.state == .partial { states[id] = Status(state: .ready) }
        } catch let e as OAuthFault where e.kind == .grant || e.kind == .client {
            if secrets[id].signIn?.refresh == s.refresh { lose(id, Self.ended, client: e.kind == .client) }
            throw e
        }
    }
}

/// The connected servers, their tools and their sign-ins.
@Observable final class Connections {
    private(set) var all: [Connection]
    let signIns: SignIns, tools: ServerTools
    private let file: URL, secrets: Secrets

    /// Public addresses only. Nothing here has a key.
    struct Suggestion { let name: String, url: String, blurb: String, tag: String }
    static let suggested = [Suggestion(name: "alphaXiv", url: "https://api.alphaxiv.org/mcp/v1", blurb: "Search and read research papers. Sign in with your alphaXiv account.", tag: "Sign in"),
                            Suggestion(name: "Readwise", url: "https://mcp2.readwise.io/mcp", blurb: "Your highlights and Reader library. Sign in with your Readwise account.", tag: "Sign in"),
                            Suggestion(name: "Wolfram", url: "https://agenttools.wolfram.com/mcp", blurb: "Exact math, units and facts from Wolfram|Alpha. Your questions go to Wolfram.", tag: "Add")]

    init(folder: URL, secrets: Secrets = Secrets()) {
        file = folder.appending(path: "connections.json"); self.secrets = secrets
        let list = (try? Data(contentsOf: file)).flatMap { try? JSONDecoder().decode([Connection].self, from: $0) } ?? []
        all = list
        for c in list where c.sealed == false { secrets.never(c.id) }
        let signIns = SignIns(secrets, list.map(\.id))
        self.signIns = signIns
        let heard = Heard()
        tools = ServerTools(connect: { c in
            var key = ""
            heard.shut.remove(c.id)
            switch secrets.look(c.id) {
            case .there(let s): key = s.key
            case .gone: break
            case .notNow: heard.shut.insert(c.id)
            }
            // Of one look: without its key the service would say that nobody is signed in, also when the Keychain opens a moment later.
            let bearer = heard.shut.contains(c.id) ? Bearer(token: { _ in throw KeyShut("sign-in") }, refused: {}) : signIns.bearer(c.id)
            return MCPClient(url: c.url, key: key, bearer: bearer, speaks: c.speaks, heard: { heard.to?(c.id, $0) })
        }, report: { signIns.report($0.id, $1) }, keeps: { !heard.shut.contains($0.id) })
        tools.acted = { signIns.callForgotten($0) }
        heard.to = { [weak self] id, v in self?.speaks(id, v) }
        secrets.first = { [weak self] id in
            do { try self?.seal(id, true) } catch { throw ToolFault("This iPhone could not write this down. Free some space, then try again.") }
        }
        for c in list where c.sealed == nil {
            switch secrets.look(c.id) {
            case .there: try? seal(c.id, true)
            case .gone: secrets.never(c.id); try? seal(c.id, false)
            case .notNow: break
            }
        }
    }
    /// Lets the clients reach the list, which does not exist yet while they are made.
    private final class Heard {
        var to: ((UUID, String) -> Void)?
        /// Those whose client was made while their secret did not open.
        var shut: Set<UUID> = []
    }
    /// On a fault the entry stays as it is on the disk, so that the next call writes it.
    private func seal(_ id: UUID, _ has: Bool) throws {
        guard let i = all.firstIndex(where: { $0.id == id }), all[i].sealed != has else { return }
        let was = all[i].sealed
        all[i].sealed = has
        do { try write() } catch { all[i].sealed = was; throw error }
    }
    private func speaks(_ id: UUID, _ version: String) {
        guard let i = all.firstIndex(where: { $0.id == id }), all[i].speaks != version else { return }
        all[i].speaks = version; save()
    }
    private func write() throws { try JSONEncoder().encode(all).write(to: file, options: .atomic) }
    private func save() { try? write() }

    /// Two servers never share a name, because the names of their tools start with it.
    func add(name: String, url: String, key: String) throws -> Connection {
        let at = url.trimmingCharacters(in: .whitespacesAndNewlines), given = name.trimmingCharacters(in: .whitespacesAndNewlines)
        let first = given.isEmpty ? Address.host(at) : String(given.prefix(40))
        var c = Connection(name: first, url: at), n = 2
        while all.contains(where: { $0.prefix == c.prefix || $0.name.caseInsensitiveCompare(c.name) == .orderedSame }) { c.name = "\(first) \(n)"; n += 1 }
        c.sealed = !key.isEmpty
        if key.isEmpty { secrets.never(c.id) } else { try secrets.put(c.id, Secret(key: key)) }
        all.append(c); save()
        return c
    }
    func turn(_ c: Connection, on: Bool) {
        guard let i = all.firstIndex(where: { $0.id == c.id }) else { return }
        all[i].on = on; save(); tools.forget(c.id)
    }
    func remove(_ c: Connection) { all.removeAll { $0.id == c.id }; save(); tools.forget(c.id); signIns.forget(c.id); secrets.remove(c.id) }
    func key(_ c: Connection) -> String { secrets[c.id].key }
    /// Writes the renewed sign-ins that the Keychain did not take, also those of mail, Drive and ChatGPT.
    func again() { secrets.again() }
    /// Its key or sign-in is there and does not open now.
    func shut(_ c: Connection) -> Bool { secrets.shut(c.id) }
    func hasKey(_ c: Connection) -> Bool { !key(c).isEmpty }

    func signIn(_ c: Connection, client: String = "", clientSecret: String = "", browser: (URL) async throws -> URL) async -> SignIns.Outcome {
        let r = await signIns.signIn(c, client: client, clientSecret: clientSecret, browser: browser)
        if r == .done || r == .open { _ = try? await tools.list(c, refresh: true) }
        return r
    }
    func signOut(_ c: Connection) { signIns.signOut(c.id); tools.forget(c.id) }

    /// The first server in use whose sign-in ended by itself.
    var ended: Connection? { all.first { $0.on && signIns.lost.contains($0.id) } }

    /// Said to the model when a service that is on could not be asked for this message of `chat`, because its key or its sign-in does not
    /// open now. `only` are the tools of a run: it hears of no other service.
    func shutTail(_ chat: String, only: [String]? = nil) -> String {
        let shut = tools.closed(chat), names = all.filter { c in c.on && shut.contains(c.id) && only?.contains { $0.hasPrefix("\(c.prefix)__") } != false }.map(\.name)
        guard !names.isEmpty else { return "" }
        let one = names.count == 1
        return "\n\n[\(names.joined(separator: ", ")) cannot be used in this answer: \(one ? KeyShut.why : KeyShut.whys). If the question needs \(one ? "it" : "them"), say so, and that nothing is lost and Caboose tries again with the next message.]"
    }

    /// The tools of every server that is on, for one message of `chat`.
    func offered(_ chat: String) async throws -> [Tool] {
        try await tools.tools(for: chat, all.filter(\.on)) { [signIns] in signIns.closed($0.id) }.flatMap { c, list in
            c.names(list).map { name, t in
                let title = ToolWords.title(t)
                return Tool(name: name, label: "\(title) on \(c.name)", icon: "point.3.connected.trianglepath.dotted", description: String(t.description.prefix(500)), usual: .ask, parameters: [],
                            ask: { a in ["\(title) on \(c.name)", ToolWords.values(a.json)].filter { !$0.isEmpty }.joined(separator: "\n") }, schema: t.schema, server: c.name, reads: t.readOnly && !t.destructive) { [weak self] a, context in
                    guard let self else { throw CancellationError() }
                    let client = tools.client(c), reply: MCPReply
                    do { reply = try await client.callWithPictures(t.name, a.json) } catch {
                        if (error as? MCPFault)?.code == 401 { signIns.callRefused(c.id, t.name, client.challenge, error) }
                        throw error
                    }
                    signIns.callWorked(c.id, t.name)
                    var lines = [reply.text]
                    for data in reply.pictures {
                        // A part of a job has no place in the chat, and its model gets words only.
                        guard let keep = context.keepPicture else { lines.append(ServicePicture.inPart); continue }
                        if let (kept, bytes) = try await keep(data) { context.onPicture(kept, bytes) } else { lines.append(MCPClient.badPicture) }
                    }
                    return lines.filter { !$0.isEmpty }.joined(separator: "\n")
                }
            }
        }
    }
}
