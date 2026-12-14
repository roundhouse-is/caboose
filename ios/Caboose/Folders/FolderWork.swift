import Foundation
import SwiftData

/// A model without tools. `room` is how many characters of mail one request may hold.
struct FolderModel { let room: Int, ask: (_ system: String, _ user: String) async throws -> String }

/// Finds the mails of a matter, reads them, and keeps the folder in line with what was read. What the person decides is done at once, also
/// while mails are read, so every step here looks at the folder as it is now.
struct FolderWork {
    let store: Store, mail: MailDesk, model: () async throws -> FolderModel
    var now: () -> Date = { .now }
    var zone = TimeZone.current
    var language = Locale.spoken

    private static let terms = 4, perTerm = 20, most = 40, snippet = 500

    /// Goes over long texts beside the screen.
    @concurrent nonisolated private static func beside<T: Sendable>(_ f: @Sendable () -> T) async -> T { f() }

    // MARK: Finding

    nonisolated private static func row(_ b: Mailbox, _ m: Mail) -> FolderMail {
        let check = m.parsed.header("authentication-results"), refs = m.parsed.header("references") + " " + m.parsed.header("in-reply-to")
        var out = FolderMail()
        out.box = b.id; out.uid = m.uid; out.messageId = m.id; out.refs = refs.split(whereSeparator: \.isWhitespace).map(String.init).grouped { $0 }.map(\.key)
        out.sender = m.from; out.name = MailText.header(m.name); out.subject = MailText.header(m.subject); out.at = m.date ?? .distantPast
        out.text = MailText.clean(m.parsed.text); out.hosts = hosts(m)
        // A sent mail was never checked. One that came in with the person's own address is like any other.
        out.own = m.from.lowercased() == b.address.lowercased() && check.isBlank
        out.newsletter = !m.parsed.header("list-id").isBlank || !m.parsed.header("list-unsubscribe").isBlank
        out.failed = FolderFit.failed(check)
        return out
    }
    nonisolated private static func hosts(_ m: Mail) -> [String] { Array(m.parsed.links.compactMap { URLComponents(string: $0)?.host }.grouped { $0 }.map(\.key).prefix(40)) }

    private func look(_ criteria: [String]) async throws -> [FolderMail] {
        let found = try await mail.look(criteria, Self.perTerm)
        return await Self.beside { found.map { Self.row($0.0, $0.1) } }
    }
    nonisolated private static func same(_ l: [FolderMail]) -> [FolderMail] { l.grouped { $0.messageId.isBlank ? "\($0.box):\($0.uid)" : $0.messageId }.map { $0.all[0] } }

    /// `l` with what the model says about each. A mail that talks to assistants is not shown to it and stays unsure.
    private func sort(_ name: String, _ l: [FolderMail]) async throws -> [FolderMail] {
        let asks = l.filter { !$0.own && !$0.failed && !MailText.suspicious($0.subject, $0.text) }, shown = Set(asks.map { [$0.box, $0.uid] })
        func unsure(_ m: FolderMail) -> FolderMail { var m = m; m.fits = .unsure; return m }
        var out = l.filter { !shown.contains([$0.box, $0.uid]) }.map { $0.own || $0.failed ? $0 : unsure($0) }
        guard !asks.isEmpty else { return out }
        let m = try await model()
        // The start of a mail says what it is about. All senders share a request here: what it says is only a proposal to the rules.
        let per = min(max(m.room / (Self.snippet + FolderRead.frame), 1), 30)
        for start in stride(from: 0, to: asks.count, by: per) {
            let pieces = asks[start..<min(start + per, asks.count)].map { FolderRead.Piece(mail: $0, text: String(FolderRead.fresh($0.text).prefix(Self.snippet))) }
            let input = FolderRead.input(name, pieces, zone: zone)
            var said = FolderRead.sorted(try await m.ask(FolderRead.sort, input), pieces)
            if said == nil { said = FolderRead.sorted(try await m.ask(FolderRead.sort, input), pieces) }
            out += said ?? pieces.map { unsure($0.mail) }
        }
        return out
    }
    private func others(but id: UUID? = nil) -> [FolderKey] { store.folders.filter { $0.id != id }.map { FolderKey($0.mails) } }

    /// Searches the mailboxes and keeps what it found as an offer. Nil when there is nothing.
    func find(_ name: String, _ words: [String]) async throws -> Folder? {
        let said = words.map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }.filter { $0.count > 1 }.grouped { $0.lowercased() }.map { $0.all[0] }
        let terms = said.isEmpty ? [name] : Array(said.prefix(Self.terms))
        let first = Self.same(try await look(terms.map { try ImapSearch.build(text: $0) })).sorted { $0.at > $1.at }.prefix(Self.most)
        guard !first.isEmpty else { return nil }
        var all = try await sort(name, Array(first))
        let start = FolderFit.start(all), others = others()
        if let start { all += try await wider(name, all, start, others) }
        if let start { all = FolderFit.settle(all, start, others) } else { for i in all.indices { all[i].place = .waits; all[i].why = .unsure } }
        let mails = all.filter { !FolderFit.stray($0, start) }.sorted { $0.at < $1.at }
        guard !mails.isEmpty else { return nil }
        let f = Folder(name: name, at: now())
        store.context.insert(f)
        f.mails = mails.map { m in var m = m; m.id = f.number(); return m }
        try store.context.save()
        return f
    }
    /// What the number and the sender of the first mails bring in besides them.
    private func wider(_ name: String, _ all: [FolderMail], _ start: FolderKey, _ others: [FolderKey]) async throws -> [FolderMail] {
        let since = Day(all.filter { $0.fits == .yes }.map(\.at).min() ?? now(), zone).plus(days: -7).iso
        let criteria = try start.numbers.map { try ImapSearch.build(text: $0) } + start.senders.map { try ImapSearch.build(from: $0, after: since) }
        let more = Array(Self.same(all + (try await look(criteria))).dropFirst(all.count))
        // Only those that no number and no thread places are asked about.
        let open = Set(FolderFit.settle(all + more, start, others).filter { $0.why == .unsure }.map { [$0.box, $0.uid] })
        return more.filter { !open.contains([$0.box, $0.uid]) } + (try await sort(name, more.filter { open.contains([$0.box, $0.uid]) }))
    }

    // MARK: What the person says

    /// The yes to the card. `ticked` are the mails that belong.
    func keep(_ f: Folder, _ ticked: Set<Int>) {
        guard f.state == .offer else { return }
        f.mails = f.mails.map { m in
            var m = m
            if ticked.contains(m.id) { m.place = .inside; m.why = nil; m.byPerson = true } else if m.place == .inside { m.place = .out; m.byPerson = true }
            return m
        }
        f.state = .kept
        save()
    }
    /// The word on a mail that waits. The rest of its thread, and for a yes the mails of its sender, follow by the rules.
    func decide(_ f: Folder, _ id: Int, belongs: Bool) {
        var all = f.mails
        guard let i = all.firstIndex(where: { $0.id == id }) else { return }
        all[i].place = belongs ? .inside : .out; all[i].why = nil; all[i].byPerson = true
        if belongs {
            let rest = all.filter { $0.place != .waits }
            all = rest + FolderFit.settle(all.filter { $0.place == .waits }, FolderKey(rest), others(but: f.id))
        } else {
            let thread = Set(FolderFit.ids(all[i]))
            for j in all.indices where all[j].place == .waits && FolderFit.ids(all[j]).contains(where: thread.contains) { all[j].place = .out; all[j].byPerson = true }
        }
        f.mails = all
        save()
    }
    /// The person looked at a doubtful entry and it is right.
    func confirm(_ f: Folder, _ id: Int) {
        f.entries = f.entries.map { e in var e = e; if e.id == id { e.confirmed = true }; return e }
        settle(f)
    }

    /// Puts in what a letter says, which counts like what a mail says.
    func add(_ f: Folder, _ new: [FolderEntry]) {
        f.entries += new.map { var e = $0; e.id = f.number(); return e }
        settle(f)
    }

    // MARK: Reading

    /// Brings marks and replacements in line with all entries, and takes back the sentences, which may say what no longer holds.
    private func settle(_ f: Folder) {
        f.entries = FolderState.settle(f.entries, f.mails, zone: zone)
        f.said = ""
        save()
    }
    private func save() { try? store.context.save() }
    private func one(_ id: UUID) throws -> Folder { if let f = store.folder(id) { f } else { throw CancellationError() } }

    /// Reads the mails of the folder that were not read yet, the oldest first, and then writes the sentences anew. `progress` gets how many of
    /// how many are done.
    func read(_ id: UUID, _ progress: (Int, Int) -> Void = { _, _ in }) async throws {
        let todo = Self.unread(try one(id))
        if !todo.isEmpty {
            progress(0, todo.count)
            try await copy(id, todo)
            try await entries(id, todo.map(\.id), progress)
        }
        try await say(id)
    }
    static func unread(_ f: Folder) -> [FolderMail] { f.mails.filter { $0.place == .inside && !$0.read }.reversed() }

    /// The search cuts long mails short, so each one is fetched once more. When that fails, the copy of the search stays.
    private func copy(_ id: UUID, _ todo: [FolderMail]) async throws {
        var off = Set<Int>()
        for m in todo where !off.contains(m.box) {
            do {
                guard let got = try await mail.whole(m.box, m.uid), got.id == m.messageId else { continue }
                let text = await Self.beside { MailText.clean(got.parsed.text) }, f = try one(id)
                f.mails = f.mails.map { old in var o = old; if o.id == m.id { o.text = text; o.hosts = Self.hosts(got) }; return o }
            } catch {
                try Task.checkCancellation()
                off.insert(m.box)
            }
        }
        save()
    }

    private func entries(_ id: UUID, _ todo: [Int], _ progress: (Int, Int) -> Void) async throws {
        let m = try await model(), system = FolderRead.entries(language), f = try one(id), name = f.name, zone = zone
        let batches = f.mails.filter { todo.contains($0.id) }.reversed().grouped(by: \.sender).flatMap { FolderRead.batches($0.all, room: m.room) }
        // A long mail is in several requests. It counts as read, with all of its entries, once each of them was answered.
        var open = Dictionary(batches.joined().map { ($0.mail.id, 1) }, uniquingKeysWith: +), found: [Int: [FolderEntry]] = [:], lost = Set<Int>()
        for batch in batches {
            let input = FolderRead.input(name, batch, zone: zone)
            var got: [FolderEntry]?
            for _ in 0..<2 where got == nil {
                let raw = try await m.ask(system, input)
                got = await Self.beside { FolderRead.parsed(raw, batch, zone: zone) }
            }
            try Task.checkCancellation()
            for p in batch { open[p.mail.id, default: 1] -= 1 }
            if let got { for e in got { found[e.mail, default: []].append(e) } } else { lost.formUnion(batch.map(\.mail.id)) }
            let ready = batch.map(\.mail.id).grouped { $0 }.map(\.key).filter { open[$0] == 0 && !lost.contains($0) }, f = try one(id)
            f.entries += ready.flatMap { found[$0] ?? [] }.map { e in var e = e; e.id = f.number(); return e }
            f.mails = f.mails.map { old in var o = old; if ready.contains(o.id) { o.read = true }; return o }
            settle(f)
            progress(open.count { $0.value == 0 }, todo.count)
        }
        if !lost.isEmpty { throw ToolFault(lost.count == 1 ? "1 mail could not be read." : "\(lost.count) mails could not be read.") }
    }

    /// Asks for the sentences, and once more when they hold something that no entry has. After that the app's own words stand.
    private func say(_ id: UUID) async throws {
        let f = try one(id), turn = f.turns, state = FolderState(f.mails, f.entries, zone: zone)
        guard f.said.isEmpty, state.timeline.contains(where: \.current) else { return }
        let m = try await model(), facts = state.facts(f.name)
        for _ in 0..<2 {
            let raw = try await m.ask(FolderRead.say(language), facts)
            // Something new is known by now, and the next reading writes about that.
            guard let f = store.folder(id), f.turns == turn else { return }
            if let t = await Self.beside({ state.taken(raw) }) { f.said = t; return save() }
        }
    }
}
