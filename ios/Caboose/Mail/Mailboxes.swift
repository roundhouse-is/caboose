import Foundation

/// What a mailbox authenticates with. Never logged.
nonisolated enum MailCredential: Sendable, Equatable, CustomStringConvertible {
    case password(String)
    case oauth(String)

    var secret: String { switch self { case .password(let s), .oauth(let s): s } }
    var isOAuth: Bool { if case .oauth = self { true } else { false } }
    var description: String { isOAuth ? "MailCredential.oauth(redacted)" : "MailCredential.password(redacted)" }
}

/// One mailbox that the user added. Its password or OAuth token is in the Keychain of this iPhone under `key`.
nonisolated struct Mailbox: Codable, Identifiable, Equatable, Hashable, Sendable {
    /// How the last connection went. A password or sign-in that was refused takes the tools away, anything else is likely to pass.
    enum State: Codable, Equatable, Hashable { case ready, failed(MailFault.Kind) }
    enum Kind: String, Codable, Equatable, Hashable, Sendable { case password = "imap_password", oauth = "imap_oauth" }

    var id = 0, key = UUID()
    var kind = Kind.password
    var address: String, imap: String, imapPort = 993, smtp: String, smtpPort = 465, user: String, provider = "Other"
    /// The name that signed in for reading, when it is not `user`.
    var imapUser: String?
    var oauthProvider = ""
    var read = true, send = false
    /// In auto mode it still asks before a mail goes to an address that was only found in a mail.
    var asksFound = true
    var state = State.ready, checked: Date?
    var signInNote = ""
    /// The CalDAV calendars found with this account's app password.
    var caldavCalendars: [RemoteCalendar] = []
    /// Blank until discovery was tried, else found, none, refused, offline or error.
    var calendarState = ""
    var calendarNote = ""

    init(_ address: String, _ p: Provider, user: String? = nil, imapPort: Int? = nil) {
        self.address = address; imap = p.imap; smtp = p.smtp; smtpPort = p.smtpPort; provider = p.name; self.user = user ?? address; self.imapPort = imapPort ?? p.imapPort
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        id = try c.decodeIfPresent(Int.self, forKey: .id) ?? 0
        key = try c.decodeIfPresent(UUID.self, forKey: .key) ?? UUID()
        kind = try c.decodeIfPresent(Kind.self, forKey: .kind) ?? .password
        address = try c.decode(String.self, forKey: .address)
        imap = try c.decode(String.self, forKey: .imap)
        imapPort = try c.decodeIfPresent(Int.self, forKey: .imapPort) ?? 993
        smtp = try c.decode(String.self, forKey: .smtp)
        smtpPort = try c.decodeIfPresent(Int.self, forKey: .smtpPort) ?? 465
        user = try c.decode(String.self, forKey: .user)
        provider = try c.decodeIfPresent(String.self, forKey: .provider) ?? "Other"
        imapUser = try c.decodeIfPresent(String.self, forKey: .imapUser)
        oauthProvider = try c.decodeIfPresent(String.self, forKey: .oauthProvider) ?? ""
        read = try c.decodeIfPresent(Bool.self, forKey: .read) ?? true
        send = try c.decodeIfPresent(Bool.self, forKey: .send) ?? false
        asksFound = try c.decodeIfPresent(Bool.self, forKey: .asksFound) ?? true
        state = try c.decodeIfPresent(State.self, forKey: .state) ?? .ready
        checked = try c.decodeIfPresent(Date.self, forKey: .checked)
        signInNote = try c.decodeIfPresent(String.self, forKey: .signInNote) ?? ""
        caldavCalendars = try c.decodeIfPresent([RemoteCalendar].self, forKey: .caldavCalendars) ?? []
        calendarState = try c.decodeIfPresent(String.self, forKey: .calendarState) ?? ""
        calendarNote = try c.decodeIfPresent(String.self, forKey: .calendarNote) ?? ""
    }

    /// The port where SMTP changes to TLS before anything is said. Every other one is secure from the start.
    var startTLS: Bool { smtpPort == 587 }
}

/// One mail as it came from the server.
nonisolated struct Mail: Sendable {
    let uid: Int, from: String, name: String, to: String, subject: String, date: Date?, id: String, unread: Bool
    var parsed: Parsed
}
extension Mail {
    nonisolated init(_ f: ImapClient.Fetched) {
        let p = Mime.parse(f.data), from = Mime.sender(p.header("from"))
        self.init(uid: f.uid, from: from.address, name: String(from.name.prefix(80)), to: p.header("to"), subject: p.header("subject"), date: Mime.date(p.header("date")) ?? f.arrived,
                  id: p.header("message-id"), unread: f.flags.range(of: "\\Seen", options: .caseInsensitive) == nil, parsed: p)
    }
}

/// What one kept pass found and how far its cursor got.
nonisolated struct BackendLook: Sendable {
    var mails: [Mail]
    var cursor: ReadPlan.Cursor? = nil
}

/// What can be done with a mailbox. A test has one without a server.
nonisolated protocol MailBackend: Sendable {
    /// The newest first. Their text is cut short.
    func list(all: Bool, _ criteria: String, _ limit: Int) async throws -> [Mail]
    func get(all: Bool, _ uid: Int) async throws -> Mail?
    /// One kept pass over several criteria: a test without a server reads through `list`; the live server keeps one connection.
    func look(_ criteria: [String], _ limit: Int, cursor: ReadPlan.Cursor?, since: String) async throws -> BackendLook
    /// One attachment, unpacked.
    func file(all: Bool, _ uid: Int, _ a: Parsed.Attachment) async throws -> Data?
    func saveDraft(_ raw: Data) async throws
    func send(_ to: [String], _ raw: Data) async throws
}

extension MailBackend {
    func look(_ criteria: [String], _ limit: Int, cursor: ReadPlan.Cursor? = nil, since: String = "") async throws -> BackendLook {
        var out: [Mail] = []
        for c in criteria { out += try await list(all: true, c, limit) }
        return BackendLook(mails: out.sorted { ($0.date ?? .distantPast) > ($1.date ?? .distantPast) })
    }
}

/// The servers of one mailbox. Each call opens a connection and closes it.
nonisolated struct MailServer: MailBackend {
    let box: Mailbox
    let credentialProvider: @Sendable () async throws -> MailCredential

    init(box: Mailbox, password: String) {
        self.box = box
        self.credentialProvider = { .password(password) }
    }
    init(box: Mailbox, credential: MailCredential) {
        self.box = box
        self.credentialProvider = { credential }
    }
    init(box: Mailbox, credentialProvider: @escaping @Sendable () async throws -> MailCredential) {
        self.box = box
        self.credentialProvider = credentialProvider
    }

    private func open<T>(_ act: (ImapClient) async throws -> T) async throws -> T {
        let cred = try await credentialProvider()
        let c = ImapClient(try await MailSocket.open(box.imap, box.imapPort))
        do {
            try await c.greeting()
            switch cred {
            case .password(let password): try await c.login(box.imapUser ?? box.user, password)
            case .oauth(let token): try await c.authenticateXoauth2(box.imapUser ?? box.user, token)
            }
            let r = try await act(c)
            await c.close()
            return r
        } catch { await c.close(); throw error }
    }
    private func examine(_ c: ImapClient, _ all: Bool) async throws { try await c.examine(all ? try await c.special("\\All", or: "INBOX") : "INBOX") }

    /// Finds the name that a server takes. At iCloud that can be the part before the @, and only for reading:
    /// https://support.apple.com/en-us/102525
    static func named(_ box: Mailbox, _ check: (Mailbox) async throws -> Void) async throws -> Mailbox {
        do { try await check(box); return box } catch let refused as MailFault where refused.kind == .passwordRefused && box.imap == Providers.iCloud.imap && box.user.contains("@") {
            var short = box
            short.imapUser = String(box.user.prefix { $0 != "@" })
            do { try await check(short); return short } catch is MailFault { throw refused }
        }
    }
    /// Signs in and looks into the inbox.
    @concurrent func check() async throws { try await open { try await $0.examine() } }
    /// One connection for the whole pass: one OR search for UIDs, then fetched in kept steps.
    @concurrent func look(_ criteria: [String], _ limit: Int, cursor: ReadPlan.Cursor?, since: String) async throws -> BackendLook {
        try await open { c in
            try await examine(c, true)
            // Up to `limit` for each criterion, as the folders document: one OR search would cap all the words together at `limit`.
            var found = Set<Int>()
            for one in criteria.isEmpty ? ["ALL"] : criteria { found.formUnion(try await c.search(one).sorted(by: >).prefix(limit)) }
            let uids = found.sorted(by: >)
            var out: [Mail] = []
            var plan = ReadPlan.Batcher()
            var pending = uids
            var at = ReadPlan.start(since: since, uidValidity: 0, uids: uids)
            while !pending.isEmpty {
                let batch = plan.next(pending)
                let chunks = stride(from: 0, to: batch.count, by: ReadPlan.bodyBatch).map { Array(batch[$0..<min($0 + ReadPlan.bodyBatch, batch.count)]) }
                for chunk in chunks {
                    let got = try await c.fetch(chunk, most: 30_000).map(Mail.init)
                    out += got
                    at = ReadPlan.done(at, fetched: chunk)
                    plan.onGood()
                }
                pending.removeFirst(batch.count)
            }
            return BackendLook(mails: out, cursor: at)
        }
    }
    @concurrent func list(all: Bool, _ criteria: String, _ limit: Int) async throws -> [Mail] {
        try await open { c in
            try await examine(c, all)
            return try await c.fetch(try await c.search(criteria).suffix(limit), most: 30_000).map(Mail.init).sorted { $0.uid > $1.uid }
        }
    }
    @concurrent func get(all: Bool, _ uid: Int) async throws -> Mail? {
        try await open { c in
            try await examine(c, all)
            guard var m = try await c.fetch([uid], most: 400_000).first.map(Mail.init) else { return nil }
            // The text is at the front. What was cut off can hold more files, so the server names them.
            if !m.parsed.attachments.isEmpty || m.parsed.header("content-type").lowercased().hasPrefix("multipart/"), let l = try await c.attachments(uid) { m.parsed.attachments = l }
            return m
        }
    }
    @concurrent func file(all: Bool, _ uid: Int, _ a: Parsed.Attachment) async throws -> Data? {
        guard !a.part.isEmpty else { return nil }
        return try await open { c in
            try await examine(c, all)
            // Packed as base64 it is a third larger, with its line ends.
            return try await c.part(uid, a.part, most: MailFile.most * 78 / 57 + 100).map { Mime.decoded($0, a.packed) }
        }
    }
    @concurrent func saveDraft(_ raw: Data) async throws { try await open { c in try await c.append(try await c.special("\\Drafts", or: "Drafts"), raw) } }
    @concurrent func send(_ to: [String], _ raw: Data) async throws {
        let cred = try await credentialProvider()
        let c = SmtpClient(try await MailSocket.open(box.smtp, box.smtpPort, startTLS: box.startTLS))
        defer { c.close() }
        try await c.send(greets: !box.startTLS, box.user, cred.secret, from: box.address, to: to, raw, oauth: cred.isOAuth)
    }
}

/// The mailboxes on this iPhone, the oldest first. They are in no backup: not in one of the iPhone and not in a file that Caboose makes.
@Observable final class Mailboxes {
    private struct Saved: Codable { var next = 1, all: [Mailbox] = [] }
    /// A number is never given twice, so the id of a message cannot lead into another mailbox later.
    private var saved: Saved { didSet { try? JSONEncoder().encode(saved).write(to: file, options: .atomic) } }
    private(set) var checking: Set<Int> = []
    private let file: URL, secrets: Secrets
    private let oauthHosts: MailOAuthHosts, now: () -> Date, oauthSession: URLSession
    @ObservationIgnored private var renewing: [Int: Task<MailCredential, Error>] = [:]
    let found = FoundAddresses(), opened = OpenedFile()

    init(folder: URL, secrets: Secrets, oauthHosts: MailOAuthHosts = .init(), now: @escaping () -> Date = { .now }, oauthSession: URLSession = MailOAuth.defaultSession) {
        file = folder.appending(path: "mail.json"); self.secrets = secrets
        self.oauthHosts = oauthHosts; self.now = now; self.oauthSession = oauthSession
        saved = (try? Data(contentsOf: file)).flatMap { try? JSONDecoder().decode(Saved.self, from: $0) } ?? Saved()
    }

    var all: [Mailbox] { saved.all }
    subscript(id: Int) -> Mailbox? { all.first { $0.id == id } }
    func password(_ b: Mailbox) -> String { secrets[b.key].key }
    func oauthToken(_ b: Mailbox) -> MailOAuthToken? { secrets[b.key].mailOAuth }
    func hasCredential(_ b: Mailbox) -> Bool {
        switch b.kind {
        case .password: !password(b).isEmpty
        case .oauth: oauthToken(b).map { !$0.access.isEmpty || !$0.refresh.isEmpty } ?? false
        }
    }
    /// Whether it can be used, as far as anybody knows. Being offline changes nothing, so a weak network does not change the prompt.
    func works(_ b: Mailbox) -> Bool { if case .failed(let k) = b.state, MailFault(k, "").refused { return false }; return hasCredential(b) }
    /// The mailbox of an address, however it is written.
    func find(_ address: String) -> Mailbox? { all.first { Providers.key($0.address) == Providers.key(address) } }
    func change(_ id: Int, _ f: (inout Mailbox) -> Void) { if let i = all.firstIndex(where: { $0.id == id }) { f(&saved.all[i]) } }
    func setCalendars(_ id: Int, _ list: [RemoteCalendar], state: String, note: String = "") {
        change(id) { $0.caldavCalendars = list; $0.calendarState = state; $0.calendarNote = note }
    }

    /// Keeps a mailbox once its password has worked, and gives back its number. The switches of one that is there stay.
    func add(_ new: Mailbox, _ password: String) async throws -> Int {
        do { return try keep(await MailServer.named(new) { try await MailServer(box: $0, password: password).check() }, password) }
        catch let e as MailFault { throw e.kind == .offline ? MailFault(.offline, "No connection. Nothing was saved.") : e }
    }
    func keep(_ new: Mailbox, _ password: String) throws -> Int {
        var b = new
        b.kind = .password; b.oauthProvider = ""; b.state = .ready; b.checked = .now; b.signInNote = ""
        if let old = find(new.address) {
            b.id = old.id; b.key = old.key; b.read = old.read; b.send = old.send; b.asksFound = old.asksFound
            b.caldavCalendars = old.caldavCalendars; b.calendarState = old.calendarState; b.calendarNote = old.calendarNote
        } else { b.id = saved.next }
        try secrets.put(b.key, Secret(key: password))
        if self[b.id] != nil { change(b.id) { $0 = b } } else { saved = Saved(next: saved.next + 1, all: all + [b]) }
        return b.id
    }
    func keepOAuth(_ new: Mailbox, token: MailOAuthToken, send: Bool = false) throws -> Int {
        var b = new
        b.kind = .oauth; b.state = .ready; b.checked = .now; b.signInNote = ""
        if let old = find(new.address) {
            b.id = old.id; b.key = old.key; b.read = old.read; b.send = old.send || send; b.asksFound = old.asksFound
            b.caldavCalendars = old.caldavCalendars; b.calendarState = old.calendarState; b.calendarNote = old.calendarNote
        } else {
            b.id = saved.next; b.send = send
        }
        try secrets.put(b.key, Secret(mailOAuth: token))
        if self[b.id] != nil { change(b.id) { $0 = b } } else { saved = Saved(next: saved.next + 1, all: all + [b]) }
        return b.id
    }
    func remove(_ b: Mailbox) {
        renewing[b.id]?.cancel(); renewing[b.id] = nil
        secrets.remove(b.key)
        saved.all.removeAll { $0.id == b.id }
        opened.forget()
        if all.isEmpty { found.forget() }
    }
    func freshCredential(for id: Int) async throws -> MailCredential {
        if let ongoing = renewing[id] { return try await ongoing.value }
        guard let b = self[id] else { throw MailFault(.passwordRefused, "Mail is not connected.") }
        if b.kind == .password {
            let pw = password(b)
            guard !pw.isEmpty else { throw MailFault(.passwordRefused, "Mail is not connected.") }
            return .password(pw)
        }
        guard let token = oauthToken(b) else {
            throw signInAgain(id, MailOAuth.endedNote)
        }
        switch TokenPlan.decide(expiresAt: token.expiresAt, now: now(), hasRefresh: !token.refresh.isEmpty) {
        case .use:
            return .oauth(token.access)
        case .signIn:
            throw signInAgain(id, MailOAuth.endedNote)
        case .refresh:
            break
        }
        let hosts = oauthHosts, clock = now, session = oauthSession
        let task = Task<MailCredential, Error> {
            let outcome = await MailOAuth.refresh(clientId: token.clientId, tenant: token.tenant, refreshToken: token.refresh, prevScope: token.scope, hosts: hosts, now: clock(), session: session)
            switch outcome {
            case .ok(let access, let refresh, let expiresAt, let scope):
                // Do not resurrect an account that was removed while the refresh was in flight.
                guard let current = self[id], current.key == b.key else {
                    throw MailFault(.passwordRefused, "Mail is not connected.")
                }
                let updated = MailOAuthToken(access: access, refresh: refresh, expiresAt: expiresAt, scope: scope, clientId: token.clientId, tenant: token.tenant)
                try secrets.put(current.key, Secret(mailOAuth: updated))
                return .oauth(access)
            case .signInAgain, .needsAdmin:
                throw self.signInAgain(id, MailOAuth.endedNote)
            case .config(let line):
                throw self.signInAgain(id, line)
            case .transient(let line):
                throw MailFault(.offline, line)
            }
        }
        renewing[id] = task
        defer { renewing[id] = nil }
        return try await task.value
    }
    private func signInAgain(_ id: Int, _ line: String) -> MailFault {
        change(id) { $0.signInNote = line; $0.state = .failed(.signInAgain) }
        return MailFault(.signInAgain, line)
    }
    func check(_ b: Mailbox) async {
        guard hasCredential(b), checking.insert(b.id).inserted else { return }
        defer { checking.remove(b.id) }
        do {
            try await MailServer(box: b) { try await self.freshCredential(for: b.id) }.check()
            heard(b, nil)
        } catch {
            heard(b, error)
        }
    }
    /// How a connection went. Stopping one, or a mail in doubt, says nothing about the mailbox.
    func heard(_ b: Mailbox, _ e: Error?) {
        guard e == nil || e is MailFault, (e as? MailFault)?.kind != .unsure else { return }
        change(b.id) {
            let kind = (e as? MailFault)?.kind
            $0.state = kind.map { .failed($0) } ?? .ready
            if kind == nil { $0.signInNote = "" }
            $0.checked = .now
        }
        if let e { SelfHelpFaults.record("mail", "\(b.id)", e.told("the mail connection failed")) } else { SelfHelpFaults.clear("mail", "\(b.id)") }
    }

    /// What the tools use.
    var desk: MailDesk {
        MailDesk(boxes: { self.all }, works: works, found: found, open: { b in MailServer(box: b) { try await self.freshCredential(for: b.id) } }, heard: heard, opened: opened)
    }
    /// The mail tools that the mailboxes allow. One that allows a tool is enough.
    var offered: Set<String> {
        let b = all.filter(works)
        return Set((b.contains(where: \.read) ? [MailTools.search, MailTools.read, MailTools.draft, MailTools.folder] : []) + (b.contains(where: \.send) ? [MailTools.send] : []))
    }
}

/// Addresses that stood in the text of a mail in the last hour. A mail to one of them is one that nobody typed.
final class FoundAddresses {
    private var seen: [String: Date] = [:]
    func note(_ text: String, now: Date = .now) { for a in MailText.addresses(text) { seen[a] = now } }
    func has(_ address: String, now: Date = .now) -> Bool { seen[address.lowercased()].map { now.timeIntervalSince($0) < 3_600 } ?? false }
    func forget() { seen = [:] }
}
