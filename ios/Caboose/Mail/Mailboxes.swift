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
    /// Blank until discovery was tried, else found, none, ask, refused, offline or error.
    var calendarState = ""
    var calendarNote = ""
    /// When calendars were last looked for.
    var calendarAt: Date?
    /// A calendar server that wants the login and is not of the mail provider, see `LoginHosts`. Blank for none.
    var calendarAsk = ""
    /// The person's answers: where the login may go, and where not.
    var calendarYes: Set<String> = [], calendarNo: Set<String> = []
    /// The places of calendars that refused the login, see `CalendarDesk.asked`. A new sign-in starts without them.
    var calendarRefused: [String: CalendarRefusal] = [:]
    /// How often in a row the server refused the stored sign-in, at times that lie apart, and when it did first. Two mark the mailbox, see `MailDoor`.
    var refusals = 0, refusedAt: Date?
    /// Since when this iPhone could not open the password.
    var shutSince: Date?
    /// Since when the server hung up at the sign-in or did not say whether the password is right.
    var silentSince: Date?
    /// The certificates that the person trusted, by host and port, see `HomeMail`, and one that waits for the answer.
    var certs: [String: String] = [:], cert: OwnCert?
    /// The same once it lasts for hours. A server may never say that a password is wrong, so then a new one is offered too.
    var silent: Date? { state == .failed(.other) && silentSince.map { (checked ?? $0).timeIntervalSince($0) >= MailDoor.silent } == true ? silentSince : nil }

    init(_ address: String, _ p: Provider, user: String? = nil, imapPort: Int? = nil) {
        self.address = address; imap = p.imap; smtp = p.smtp; smtpPort = p.smtpPort; provider = p.name; self.user = MailBuilder.wire(user ?? address); self.imapPort = imapPort ?? p.imapPort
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
        calendarAt = try c.decodeIfPresent(Date.self, forKey: .calendarAt)
        calendarAsk = try c.decodeIfPresent(String.self, forKey: .calendarAsk) ?? ""
        calendarYes = try c.decodeIfPresent(Set<String>.self, forKey: .calendarYes) ?? []
        calendarNo = try c.decodeIfPresent(Set<String>.self, forKey: .calendarNo) ?? []
        // Only times of tries: when they cannot be read the mailbox stays.
        calendarRefused = (try? c.decodeIfPresent([String: CalendarRefusal].self, forKey: .calendarRefused)) ?? [:]
        refusals = try c.decodeIfPresent(Int.self, forKey: .refusals) ?? 0
        refusedAt = try c.decodeIfPresent(Date.self, forKey: .refusedAt)
        shutSince = try c.decodeIfPresent(Date.self, forKey: .shutSince)
        silentSince = try c.decodeIfPresent(Date.self, forKey: .silentSince)
        certs = try c.decodeIfPresent([String: String].self, forKey: .certs) ?? [:]
        cert = try c.decodeIfPresent(OwnCert.self, forKey: .cert)
    }

    /// The calendars of the mailbox this one replaces. The answers about its login end with its mail server.
    mutating func takeCalendars(of old: Mailbox) {
        caldavCalendars = old.caldavCalendars; calendarAt = old.calendarAt
        func host(_ s: String) -> String { s.trimmingCharacters(in: .whitespaces).lowercased() }
        guard host(old.imap) == host(imap) else { return }
        calendarState = old.calendarState; calendarNote = old.calendarNote; calendarAsk = old.calendarAsk
        calendarYes = old.calendarYes; calendarNo = old.calendarNo
    }

    /// The port where SMTP changes to TLS before anything is said. Every other one is secure from the start.
    var startTLS: Bool { smtpPort == 587 }
}

/// One mail as it came from the server.
nonisolated struct Mail: Sendable {
    let uid: Int, from: String, name: String, to: String, subject: String, date: Date?, id: String, unread: Bool
    var parsed: Parsed
    /// Begun and never sent.
    var draft = false
    /// `uid` is one of the sent folder, because the mailbox has none for all mail.
    var sent = false
    /// What a chat knows the mail by, in the mailbox `box`.
    func ref(_ box: Int) -> String { MailId(box: box, place: sent ? .sent : .all, uid: uid).text }
}
extension Mail {
    nonisolated init(_ f: ImapClient.Fetched) {
        let p = Mime.parse(f.data), from = Mime.sender(p.header("from"))
        self.init(uid: f.uid, from: from.address, name: String(from.name.prefix(80)), to: p.header("to"), subject: p.header("subject"), date: Mime.date(p.header("date")) ?? f.arrived,
                  id: p.header("message-id"), unread: f.flags.range(of: "\\Seen", options: .caseInsensitive) == nil, parsed: p,
                  draft: f.flags.range(of: "\\Draft", options: .caseInsensitive) != nil)
    }
}

extension Mail {
    /// The original sender when a relay brought the mail to `box`.
    nonisolated func relayed(to box: Mailbox) -> (sender: String, name: String)? {
        Relay.original(parsed, address: box.address, provider: box.provider).map { ($0.sender, MailText.header($0.name)) }
    }
}

/// What one kept pass found and how far its cursor got.
nonisolated struct BackendLook: Sendable {
    var mails: [Mail]
    var cursor: ReadPlan.Cursor? = nil
    /// More mails fit than were asked for.
    var more = false
}

/// What can be done with a mailbox. A test has one without a server.
nonisolated protocol MailBackend: Sendable {
    /// The newest first. Their text is cut short.
    func list(all: Bool, _ criteria: String, _ limit: Int) async throws -> [Mail]
    func get(all: Bool, _ uid: Int) async throws -> Mail?
    /// The same mailbox with its folder of sent mail in place of the inbox.
    var sent: MailBackend { get }
    /// A search for a chat: the inbox and the sent mail, or with `all` all mail. Each hit has the rest of its conversation. When
    /// nothing has the words where they were looked for, `wider` looks for them in any place of the mail.
    func hits(_ criteria: String, _ limit: Int, all: Bool, wider: Wider?) async throws -> Looked
    /// One mail with the rest of its conversation.
    func talk(_ place: MailPlace, _ uid: Int) async throws -> Looked?
    /// What the person wrote in the conversations of `ids`, but the mails `known`, see `MailTalk.answers`.
    func answers(_ ids: [String], known: [String]) async throws -> [Placed]
    /// One kept pass over several criteria: a test without a server reads through `list`; the live server keeps one connection.
    func look(_ criteria: [String], _ limit: Int, cursor: ReadPlan.Cursor?, since: String) async throws -> BackendLook
    /// One attachment, unpacked.
    func file(all: Bool, _ uid: Int, _ a: Parsed.Attachment) async throws -> Data?
    func saveDraft(_ raw: Data) async throws
    func send(_ to: [String], _ raw: Data) async throws
    /// Does `act` on one connection that stays open for all that it asks.
    func session(_ act: @MainActor @Sendable (MailBackend) async throws -> Void) async throws
    /// The numbers of all mails that fit, newest first, and the UIDVALIDITY they hold for. Within `session`, as the two after it.
    func uids(_ criteria: String) async throws -> (validity: Int, uids: [Int])
    /// The headers of each, without its text.
    func heads(_ uids: [Int]) async throws -> [Mail]
    /// What `criteria` finds in all mail, the newest first. The times are there when they are asked for with `dates`.
    func found(_ criteria: String, dates: Bool) async throws -> MailsFound
    /// The headers of each with the names of its files, without its text.
    func rows(_ uids: [Int]) async throws -> [Mail]
    /// Each with the start of its text.
    func starts(_ uids: [Int]) async throws -> [Mail]
}

extension MailBackend {
    nonisolated var sent: MailBackend { self }
    func hits(_ criteria: String, _ limit: Int, all: Bool, wider: Wider? = nil) async throws -> Looked {
        var l = try await list(all: all, criteria, limit)
        if l.isEmpty, let wider = wider?.words { l = try await list(all: all, wider, limit) }
        return Looked(hits: l.map { MailHit(at: Placed(place: all ? .all : .inbox, mail: $0, own: false)) })
    }
    func talk(_ place: MailPlace, _ uid: Int) async throws -> Looked? {
        try await get(all: place == .all, uid).map { Looked(hits: [MailHit(at: Placed(place: place, mail: $0, own: false))]) }
    }
    func answers(_ ids: [String], known: [String]) async throws -> [Placed] { [] }
    func session(_ act: @MainActor @Sendable (MailBackend) async throws -> Void) async throws { try await act(self) }
    func uids(_ criteria: String) async throws -> (validity: Int, uids: [Int]) { (0, try await list(all: true, criteria, 100_000).map(\.uid).sorted(by: >)) }
    func heads(_ uids: [Int]) async throws -> [Mail] {
        let want = Set(uids)
        return try await list(all: true, "UID " + uids.map(String.init).joined(separator: ","), 100_000).filter { want.contains($0.uid) }
    }
    func starts(_ uids: [Int]) async throws -> [Mail] { try await heads(uids) }
    func rows(_ uids: [Int]) async throws -> [Mail] { try await heads(uids) }
    func found(_ criteria: String, dates: Bool) async throws -> MailsFound { MailsFound(mails: try await list(all: true, criteria, 5_000).map { ($0.uid, $0.date) }.sorted { $0.uid > $1.uid }) }
    func look(_ criteria: [String], _ limit: Int, cursor: ReadPlan.Cursor? = nil, since: String = "") async throws -> BackendLook {
        var out: [Mail] = [], more = false
        for c in criteria { let l = try await list(all: true, c, limit); out += l; more = more || l.count >= limit }
        return BackendLook(mails: out.sorted { ($0.date ?? .distantPast) > ($1.date ?? .distantPast) }, more: more)
    }
}

/// The servers of one mailbox. Each call opens a connection and closes it.
nonisolated struct MailServer: MailBackend {
    let box: Mailbox
    let credentialProvider: @Sendable () async throws -> MailCredential
    /// For a stored mailbox. What was just typed goes to the server without it and is wrong at once.
    var turn: MailTurn?
    /// See `MailBackend.sent`.
    private var inSent = false
    var connect: @Sendable (Mailbox) async throws -> MailWire = { try await MailSocket.open($0.imap, $0.imapPort, certs: $0.certs) }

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
        let c = try await signedIn()
        do {
            let r = try await act(c)
            await c.close()
            return r
        } catch { await c.close(); throw error }
    }
    private func signedIn() async throws -> ImapClient {
        guard let turn else { return try await signIn(try await credentialProvider()) }
        let cred = try await turn.enter()
        do {
            let c = try await signIn(cred)
            _ = await turn.left(nil)
            return c
        } catch { throw await turn.left(error) ?? error }
    }
    private func signIn(_ cred: MailCredential) async throws -> ImapClient {
        let c = ImapClient(try await connect(box))
        do {
            try await c.greeting()
            switch cred {
            case .password(let password): try await c.login(box.imapUser ?? box.user, password)
            case .oauth(let token): try await c.authenticateXoauth2(box.imapUser ?? box.user, token)
            }
            return c
        } catch { await c.close(); throw error }
    }
    private func examine(_ c: ImapClient, _ all: Bool) async throws {
        guard !all, inSent else { try await c.examine(all ? try await c.special("\\All", or: "INBOX") : "INBOX"); return }
        guard let name = MailPlaces(try await c.folders()).sent else { throw ToolFault("That message is not in the mailbox any more.") }
        try await c.examine(name)
    }
    var sent: MailBackend { var s = self; s.inSent = true; return s }
    @concurrent func hits(_ criteria: String, _ limit: Int, all: Bool, wider: Wider?) async throws -> Looked { try await open { try await MailTalk.look(MailRoom($0, own: box.address), criteria, limit, all: all, wider: wider) } }
    @concurrent func answers(_ ids: [String], known: [String]) async throws -> [Placed] { try await open { try await MailTalk.answers(MailRoom($0, own: box.address), ids, known: known) } }
    @concurrent func talk(_ place: MailPlace, _ uid: Int) async throws -> Looked? { try await open { try await MailTalk.read(MailRoom($0, own: box.address), place, uid) } }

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
    @concurrent func check() async throws {
        try await open { try await $0.examine() }
        // A certificate of a server at home that is not trusted yet is asked about now and not at the first mail. Anything else about sending is not.
        guard HomeMail.near(box.smtp) else { return }
        do { try await MailSocket.open(box.smtp, box.smtpPort, startTLS: box.startTLS, certs: box.certs).close() } catch let f as MailFault where f.cert != nil { throw f } catch { try Task.checkCancellation() }
    }
    /// One connection for the whole pass: one OR search for UIDs, then fetched in kept steps.
    @concurrent func look(_ criteria: [String], _ limit: Int, cursor: ReadPlan.Cursor?, since: String) async throws -> BackendLook {
        try await open { c in
            try await examine(c, true)
            // Up to `limit` for each criterion, as the folders document: one OR search would cap all the words together at `limit`.
            var found = Set<Int>(), more = false
            for one in criteria.isEmpty ? ["ALL"] : criteria { let l = try await c.search(one); more = more || l.count > limit; found.formUnion(l.sorted(by: >).prefix(limit)) }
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
            return BackendLook(mails: out, cursor: at, more: more)
        }
    }
    @concurrent func list(all: Bool, _ criteria: String, _ limit: Int) async throws -> [Mail] {
        try await open { c in
            try await examine(c, all)
            return try await Self.list(c, criteria, limit)
        }
    }
    @concurrent func get(all: Bool, _ uid: Int) async throws -> Mail? {
        try await open { c in
            try await examine(c, all)
            return try await Self.get(c, uid)
        }
    }
    @concurrent func file(all: Bool, _ uid: Int, _ a: Parsed.Attachment) async throws -> Data? {
        guard !a.part.isEmpty else { return nil }
        return try await open { c in
            try await examine(c, all)
            return try await Self.file(c, uid, a)
        }
    }
    @concurrent func session(_ act: @MainActor @Sendable (MailBackend) async throws -> Void) async throws {
        try await open { c in try await act(OpenMailbox(c, self)) }
    }
    static func list(_ c: ImapClient, _ criteria: String, _ limit: Int) async throws -> [Mail] {
        try await c.fetch(try await c.search(criteria).suffix(limit), most: 30_000).map(Mail.init).sorted { $0.uid > $1.uid }
    }
    static func get(_ c: ImapClient, _ uid: Int) async throws -> Mail? {
        guard var m = try await c.fetch([uid], most: 400_000).first.map(Mail.init) else { return nil }
        // The text is at the front. What was cut off can hold more files, so the server names them.
        if !m.parsed.attachments.isEmpty || m.parsed.header("content-type").lowercased().hasPrefix("multipart/"), let l = try await c.attachments(uid) { m.parsed.attachments = l }
        return m
    }
    static func file(_ c: ImapClient, _ uid: Int, _ a: Parsed.Attachment) async throws -> Data? {
        // Packed as base64 it is a third larger, with its line ends.
        try await c.part(uid, a.part, most: MailFile.most * 78 / 57 + 100).map { Mime.decoded($0, a.packed) }
    }
    @concurrent func saveDraft(_ raw: Data) async throws { try await open { c in try await c.append(try await c.special("\\Drafts", or: "Drafts"), raw) } }
    @concurrent func send(_ to: [String], _ raw: Data) async throws {
        let cred = try await credentialProvider()
        let c = SmtpClient(try await MailSocket.open(box.smtp, box.smtpPort, startTLS: box.startTLS, certs: box.certs))
        defer { c.close() }
        do { try await c.send(greets: !box.startTLS, box.user, cred.secret, from: box.address, to: to, raw, oauth: cred.isOAuth) } catch var f as MailFault {
            f.sending = f.refused
            throw f
        }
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
    @ObservationIgnored private var doors: [Int: MailDoor] = [:]
    /// How a stored mailbox is reached. A test has a server of its own.
    @ObservationIgnored var connect: @Sendable (Mailbox) async throws -> MailWire = { try await MailSocket.open($0.imap, $0.imapPort, certs: $0.certs) }
    /// Whether the iPhone has a network, for what the tools tell the model. Set by `AppModel`.
    @ObservationIgnored var network: () -> Bool = { true }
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
    func shut(_ b: Mailbox) -> Bool { secrets.shut(b.key) }
    /// One that does not open just now still counts, for a day.
    func hasCredential(_ b: Mailbox) -> Bool {
        switch secrets.look(b.key) {
        case .gone: false
        case .notNow: b.shutSince.map { now().timeIntervalSince($0) < 86_400 } ?? true
        case .there(let s):
            switch b.kind {
            case .password: !s.key.isEmpty
            case .oauth: s.mailOAuth.map { !$0.access.isEmpty || !$0.refresh.isEmpty } ?? false
            }
        }
    }
    /// Whether it can be used, as far as anybody knows. Being offline changes nothing, so a weak network does not change the prompt.
    func works(_ b: Mailbox) -> Bool { if case .failed(let k) = b.state, MailFault(k, "").refused { return false }; return hasCredential(b) }
    /// The mailbox of an address, however it is written.
    func find(_ address: String) -> Mailbox? { all.first { Providers.key($0.address) == Providers.key(address) } }
    func change(_ id: Int, _ f: (inout Mailbox) -> Void) { if let i = all.firstIndex(where: { $0.id == id }) { f(&saved.all[i]) } }
    func setCalendars(_ id: Int, _ list: [RemoteCalendar], state: String, note: String = "", ask: String = "", at: Date) {
        change(id) { $0.caldavCalendars = list; $0.calendarState = state; $0.calendarNote = note; $0.calendarAsk = ask; $0.calendarAt = at }
    }

    /// Keeps a mailbox once its password has worked, and gives back its number. The switches of one that is there stay.
    func add(_ new: Mailbox, _ password: String) async throws -> Int {
        do {
            let connect = self.connect
            return try keep(await MailServer.named(new) {
                var s = MailServer(box: $0, password: password)
                s.connect = connect
                try await s.check()
            }, password)
        } catch let e as MailFault {
            throw e.kind == .offline ? MailFault(.offline, "\(network() ? MailFault.didNotAnswer : MailFault.noNetwork) Nothing was saved.") : e
        }
    }
    func keep(_ new: Mailbox, _ password: String) throws -> Int {
        var b = new
        b.kind = .password; b.oauthProvider = ""; b.state = .ready; b.checked = .now; b.signInNote = ""
        b.refusals = 0; b.refusedAt = nil; b.shutSince = nil; b.silentSince = nil; b.cert = nil
        if let old = find(new.address) {
            b.id = old.id; b.key = old.key; b.read = old.read; b.send = old.send; b.asksFound = old.asksFound
            b.takeCalendars(of: old)
        } else { b.id = saved.next }
        try secrets.put(b.key, Secret(key: password))
        doors[b.id]?.forget()
        if self[b.id] != nil { change(b.id) { $0 = b } } else { saved = Saved(next: saved.next + 1, all: all + [b]) }
        return b.id
    }
    func keepOAuth(_ new: Mailbox, token: MailOAuthToken, send: Bool = false) throws -> Int {
        var b = new
        b.kind = .oauth; b.state = .ready; b.checked = .now; b.signInNote = ""
        b.refusals = 0; b.refusedAt = nil; b.shutSince = nil; b.silentSince = nil; b.cert = nil
        if let old = find(new.address) {
            b.id = old.id; b.key = old.key; b.read = old.read; b.send = old.send || send; b.asksFound = old.asksFound
            b.takeCalendars(of: old)
        } else {
            b.id = saved.next; b.send = send
        }
        try secrets.put(b.key, Secret(mailOAuth: token))
        doors[b.id]?.forget()
        if self[b.id] != nil { change(b.id) { $0 = b } } else { saved = Saved(next: saved.next + 1, all: all + [b]) }
        return b.id
    }
    func remove(_ b: Mailbox) {
        renewing[b.id]?.cancel(); renewing[b.id] = nil; doors[b.id]?.forget(); doors[b.id] = nil
        secrets.remove(b.key)
        saved.all.removeAll { $0.id == b.id }
        opened.forget()
        if all.isEmpty { found.forget() }
    }
    func freshCredential(for id: Int) async throws -> MailCredential {
        if let ongoing = renewing[id] { return try await ongoing.value }
        guard let b = self[id] else { throw MailFault(.notConnected, "Mail is not connected.") }
        secrets.again()
        if case .notNow = secrets.look(b.key) {
            if b.shutSince == nil { change(id) { $0.shutSince = now() } }
            throw MailFault(.locked, "This iPhone cannot open the saved password just now. Caboose tries again.")
        }
        if b.shutSince != nil { change(id) { $0.shutSince = nil } }
        if b.kind == .password {
            let pw = password(b)
            guard !pw.isEmpty else { throw MailFault(.notConnected, "Mail is not connected.") }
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
                    throw MailFault(.notConnected, "Mail is not connected.")
                }
                let updated = MailOAuthToken(access: access, refresh: refresh, expiresAt: expiresAt, scope: scope, clientId: token.clientId, tenant: token.tenant)
                secrets.renew(current.key, Secret(mailOAuth: updated))
                return .oauth(access)
            case .signInAgain, .needsAdmin:
                throw self.signInAgain(id, MailOAuth.endedNote, of: token)
            case .config(let line):
                throw self.signInAgain(id, line, of: token)
            case .transient(let line):
                throw MailFault(.offline, line)
            }
        }
        renewing[id] = task
        defer { renewing[id] = nil }
        return try await task.value
    }
    private func signInAgain(_ id: Int, _ line: String, of token: MailOAuthToken? = nil) -> MailFault {
        // Removed or signed in to again while the old token was asked for.
        if let token, self[id].flatMap(oauthToken)?.refresh != token.refresh { return MailFault(.notConnected, "Mail is not connected.") }
        change(id) { $0.signInNote = line; $0.state = .failed(.signInAgain) }
        return MailFault(.signInAgain, line)
    }

    /// Another number after each new sign-in, so that a try which began before it can tell.
    func signedIn(_ id: Int) -> Int { door(id).epoch }

    // MARK: The way in

    private func door(_ id: Int) -> MailDoor {
        if let d = doors[id] { return d }
        let d = MailDoor()
        doors[id] = d
        return d
    }
    /// With `tap` the person asked, and nobody waits for a time that has not come.
    private func turn(_ id: Int, tap: Bool) -> MailTurn {
        let door = door(id)
        return MailTurn(enter: { try await self.enter(door, id, tap) }, left: { await self.left(door, id, $0) })
    }
    private func enter(_ door: MailDoor, _ id: Int, _ tap: Bool) async throws -> MailCredential {
        let seen = door.tries
        await door.wait()
        door.began = door.epoch
        do {
            try Task.checkCancellation()
            if !tap, let f = door.shut(since: seen, now: now()) { throw f }
            if !tap, let b = self[id], b.refusals == 1, isSoon(b.refusedAt) { throw MailDoor.once }
            return try await freshCredential(for: id)
        } catch { door.free(); throw error }
    }
    private func left(_ door: MailDoor, _ id: Int, _ e: Error?) -> Error? {
        defer { door.free() }
        guard e == nil || e is MailFault else { return e }
        // It was about a mailbox that is gone by now, or about the password before this one.
        guard door.began == door.epoch, let b = self[id] else { return e.map { _ in MailFault(.notConnected, "Mail is not connected.") } }
        var told = e as? MailFault
        if let f = told, f.refused {
            let first = b.refusals == 0 || b.refusals == 1 && isSoon(b.refusedAt)
            if first { told = MailDoor.once }
            change(id) { $0.refusals = first ? 1 : 2; $0.silentSince = nil; if b.refusals == 0 { $0.refusedAt = now() } }
        } else if told == nil, b.refusals > 0 || b.silentSince != nil { change(id) { $0.refusals = 0; $0.refusedAt = nil; $0.silentSince = nil }
        } else if told?.kind == .other, b.silentSince == nil { change(id) { $0.silentSince = now() } }
        door.went(told, now: now())
        return told
    }
    /// The mailbox waits for its second try, so its password is tried nowhere else. With mail off there is no second try, and only the time counts.
    func rests(_ b: Mailbox) -> Bool { b.state == .failed(.refusedOnce) && (b.read || b.send || isSoon(b.refusedAt)) }
    /// Within half an hour after the first no. Nobody may be left who tries the mailbox again, so only the time counts.
    func justRefused(_ b: Mailbox) -> Bool { b.state == .failed(.refusedOnce) && isSoon(b.refusedAt) }
    private func isSoon(_ at: Date?) -> Bool { at.map { (0..<MailDoor.second).contains(now().timeIntervalSince($0)) } ?? false }

    /// Without `tap` it does not ask a server that needs time.
    func check(_ b: Mailbox, tap: Bool = true) async {
        guard hasCredential(b), checking.insert(b.id).inserted else { return }
        defer { checking.remove(b.id) }
        let door = door(b.id), began = door.epoch
        // Removed or signed in to again meanwhile: what the person did stands.
        func heard(_ b: Mailbox, _ e: Error?) { if door.epoch == began { self.heard(b, e) } }
        do {
            var s = MailServer(box: b) { try await self.freshCredential(for: b.id) }
            s.turn = turn(b.id, tap: tap); s.connect = connect
            try await s.check()
            heard(b, nil)
        } catch {
            heard(b, error)
        }
    }
    /// The person opens its page. That is no wish for a new sign-in, so it goes by the times of a job, and one that was refused rests for a minute.
    func visit(_ id: Int) async {
        guard let b = self[id], works(b) || !(0..<60).contains(now().timeIntervalSince(b.checked ?? .distantPast)) else { return }
        await check(b, tap: false)
    }
    /// Not connected, and Caboose may try what is stored by itself. One that was refused twice is left to the person.
    private func waits(_ b: Mailbox) -> Bool {
        guard case .failed(let k) = b.state else { return b.shutSince != nil }
        return !MailFault(k, "").refused
    }
    /// Marked by a version that took any no for a refused password. The stored sign-in was not tried a second time.
    private func doubtful(_ b: Mailbox) -> Bool {
        guard case .failed(let k) = b.state, MailFault(k, "").refused else { return false }
        return b.refusals < 2 && (k != .signInAgain || b.signInNote.isEmpty)
    }
    /// At the start of the app: tries every mailbox that waits for another try once with the stored password, one after another, before anybody is told
    /// to sign in again. The mark of an old version counts as the first no and goes away only with a result, so whatever stops this leaves the rest
    /// for the next time.
    func recheck(_ some: [Mailbox]) async {
        for id in some.map(\.id) {
            // Looked at one by one: the person may switch one off while another has its turn.
            guard let b = self[id], b.read || b.send, doubtful(b) || waits(b) else { continue }
            if doubtful(b) { change(id) { $0.refusals = 1; $0.refusedAt = nil } }
            await check(b, tap: false)
        }
    }

    /// The person looked at `c` and trusts it.
    func trust(_ id: Int, _ c: OwnCert) async {
        change(id) { $0.certs[c.place] = c.print }
        if let b = self[id] { await check(b) }
    }

    /// How a connection went. Stopping one, a mail in doubt or a search that a server would not do says nothing about the mailbox.
    func heard(_ b: Mailbox, _ e: Error?) {
        guard self[b.id] != nil, e == nil || e is MailFault, (e as? MailFault)?.passing != true else { return }
        change(b.id) {
            let kind = (e as? MailFault)?.kind
            $0.state = kind.map { .failed($0) } ?? .ready
            $0.cert = (e as? MailFault)?.cert
            if kind == nil { $0.signInNote = "" }
            $0.checked = now()
        }
        if let e { SelfHelpFaults.record("mail", "\(b.id)", e.told("the mail connection failed")) } else { SelfHelpFaults.clear("mail", "\(b.id)") }
    }

    /// What the tools use.
    var desk: MailDesk {
        MailDesk(boxes: { self.all }, works: works, found: found, open: { b in
            var s = MailServer(box: b) { try await self.freshCredential(for: b.id) }
            s.turn = self.turn(b.id, tap: false); s.connect = self.connect
            return s
        }, heard: heard, network: network, opened: opened)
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
