import Foundation

/// One mailbox that the user added. Its password is in the Keychain of this iPhone under `key`.
nonisolated struct Mailbox: Codable, Identifiable, Equatable, Hashable, Sendable {
    /// How the last connection went. A password that was refused takes the tools away, anything else is likely to pass.
    enum State: Codable, Equatable, Hashable { case ready, failed(MailFault.Kind) }
    var id = 0, key = UUID()
    var address: String, imap: String, imapPort = 993, smtp: String, smtpPort = 465, user: String, provider = "Other"
    /// The name that signed in for reading, when it is not `user`.
    var imapUser: String?
    var read = true, send = false
    /// In auto mode it still asks before a mail goes to an address that was only found in a mail.
    var asksFound = true
    var state = State.ready, checked: Date?

    init(_ address: String, _ p: Provider, user: String? = nil, imapPort: Int = 993) {
        self.address = address; imap = p.imap; smtp = p.smtp; smtpPort = p.smtpPort; provider = p.name; self.user = user ?? address; self.imapPort = imapPort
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

/// What can be done with a mailbox. A test has one without a server.
nonisolated protocol MailBackend: Sendable {
    /// The newest first. Their text is cut short.
    func list(all: Bool, _ criteria: String, _ limit: Int) async throws -> [Mail]
    func get(all: Bool, _ uid: Int) async throws -> Mail?
    /// One attachment, unpacked.
    func file(all: Bool, _ uid: Int, _ a: Parsed.Attachment) async throws -> Data?
    func saveDraft(_ raw: Data) async throws
    func send(_ to: [String], _ raw: Data) async throws
}

/// The servers of one mailbox. Each call opens a connection and closes it.
nonisolated struct MailServer: MailBackend {
    let box: Mailbox, password: String

    private func open<T>(_ act: (ImapClient) async throws -> T) async throws -> T {
        let c = ImapClient(try await MailSocket.open(box.imap, box.imapPort))
        do {
            try await c.greeting()
            try await c.login(box.imapUser ?? box.user, password)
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
        let c = SmtpClient(try await MailSocket.open(box.smtp, box.smtpPort, startTLS: box.startTLS))
        defer { c.close() }
        try await c.send(greets: !box.startTLS, box.user, password, from: box.address, to: to, raw)
    }
}

/// The mailboxes on this iPhone, the oldest first. They are in no backup: not in one of the iPhone and not in a file that Caboose makes.
@Observable final class Mailboxes {
    private struct Saved: Codable { var next = 1, all: [Mailbox] = [] }
    /// A number is never given twice, so the id of a message cannot lead into another mailbox later.
    private var saved: Saved { didSet { try? JSONEncoder().encode(saved).write(to: file, options: .atomic) } }
    private(set) var checking: Set<Int> = []
    private let file: URL, secrets: Secrets
    let found = FoundAddresses(), opened = OpenedFile()

    init(folder: URL, secrets: Secrets) {
        file = folder.appending(path: "mail.json"); self.secrets = secrets
        saved = (try? Data(contentsOf: file)).flatMap { try? JSONDecoder().decode(Saved.self, from: $0) } ?? Saved()
    }

    var all: [Mailbox] { saved.all }
    subscript(id: Int) -> Mailbox? { all.first { $0.id == id } }
    func password(_ b: Mailbox) -> String { secrets[b.key].key }
    /// Whether it can be used, as far as anybody knows. Being offline changes nothing, so a weak network does not change the prompt.
    func works(_ b: Mailbox) -> Bool { if case .failed(let k) = b.state, MailFault(k, "").refused { return false }; return !password(b).isEmpty }
    /// The mailbox of an address, however it is written.
    func find(_ address: String) -> Mailbox? { all.first { Providers.key($0.address) == Providers.key(address) } }
    func change(_ id: Int, _ f: (inout Mailbox) -> Void) { if let i = all.firstIndex(where: { $0.id == id }) { f(&saved.all[i]) } }

    /// Keeps a mailbox once its password has worked, and gives back its number. The switches of one that is there stay.
    func add(_ new: Mailbox, _ password: String) async throws -> Int {
        do { return try keep(await MailServer.named(new) { try await MailServer(box: $0, password: password).check() }, password) }
        catch let e as MailFault { throw e.kind == .offline ? MailFault(.offline, "No connection. Nothing was saved.") : e }
    }
    func keep(_ new: Mailbox, _ password: String) throws -> Int {
        var b = new
        b.state = .ready; b.checked = .now
        if let old = find(new.address) { b.id = old.id; b.key = old.key; b.read = old.read; b.send = old.send; b.asksFound = old.asksFound } else { b.id = saved.next }
        try secrets.put(b.key, Secret(key: password))
        if self[b.id] != nil { change(b.id) { $0 = b } } else { saved = Saved(next: saved.next + 1, all: all + [b]) }
        return b.id
    }
    func remove(_ b: Mailbox) {
        secrets.remove(b.key)
        saved.all.removeAll { $0.id == b.id }
        opened.forget()
        if all.isEmpty { found.forget() }
    }
    func check(_ b: Mailbox) async {
        guard !password(b).isEmpty, checking.insert(b.id).inserted else { return }
        defer { checking.remove(b.id) }
        do { try await MailServer(box: b, password: password(b)).check(); heard(b, nil) } catch { heard(b, error) }
    }
    /// How a connection went. Stopping one, or a mail in doubt, says nothing about the mailbox.
    func heard(_ b: Mailbox, _ e: Error?) {
        guard e == nil || e is MailFault, (e as? MailFault)?.kind != .unsure else { return }
        change(b.id) { $0.state = (e as? MailFault).map { .failed($0.kind) } ?? .ready; $0.checked = .now }
    }

    /// What the tools use.
    var desk: MailDesk {
        MailDesk(boxes: { self.all }, works: works, found: found, open: { b in MailServer(box: b, password: self.password(b)) }, heard: heard, opened: opened)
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
