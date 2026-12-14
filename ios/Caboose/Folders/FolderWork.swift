import Foundation
import SwiftData

/// A model without tools. `room` is how many characters of mail one request may hold.
struct FolderModel { let room: Int, ask: (_ system: String, _ user: String) async throws -> String }

/// Finds the mails of a matter, reads them, and keeps the folder in line with what was read. What the person decides is done at once, also
/// while a mailbox or a model is asked, so every step here looks at the folder as it is now.
struct FolderWork {
    let store: Store, mail: MailDesk, model: () async throws -> FolderModel
    var now: () -> Date = { .now }
    var zone = TimeZone.current
    var language = Locale.spoken

    private static let terms = 4, perTerm = 20, perLook = 50, most = 40, snippet = 500
    /// Seconds until a mailbox is looked at again.
    static let pause = 300.0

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

    /// What the mailboxes have for `criteria`, and why some of them could not say.
    private func search(_ criteria: [String], _ most: Int = FolderWork.perTerm) async throws -> (mails: [FolderMail], missed: [String]) {
        let (found, missed) = try await mail.look(criteria, most)
        return (await Self.beside { found.map { Self.row($0.0, $0.1) } }, missed)
    }
    nonisolated private static func same(_ l: [FolderMail]) -> [FolderMail] { l.grouped(by: FolderFit.same).map { $0.all[0] } }
    /// Everything with the numbers of `key`, and what its senders and the person wrote to each other after the day `since`.
    private static func around(_ key: FolderKey, since: String, numbersToo: Bool = false) throws -> [String] {
        try key.numbers.map { try ImapSearch.build(text: $0, after: numbersToo ? since : "") }
            + key.senders.flatMap { [try ImapSearch.build(from: $0, after: since), try ImapSearch.build(to: $0, after: since)] }
    }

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
        let first = Self.same(try await search(terms.map { try ImapSearch.build(text: $0) }).mails).sorted { $0.at > $1.at }.prefix(Self.most)
        guard !first.isEmpty else { return try offer(name, []) }
        var all = try await sort(name, Array(first))
        guard let start = FolderFit.start(all) else {
            for i in all.indices { all[i].place = .waits; all[i].why = .unsure }
            return try offer(name, all.filter { !FolderFit.stray($0, nil) })
        }
        let others = others(), since = Day(all.filter { $0.fits == .yes }.map(\.at).min() ?? now(), zone).plus(days: -7).iso
        all = try await wider(name, all, start, others, Self.around(start, since: since))
        return try offer(name, FolderFit.settle(all, start, others).filter { !FolderFit.stray($0, start) })
    }
    /// `all` with what the search `wide` finds besides.
    private func wider(_ name: String, _ all: [FolderMail], _ start: FolderKey, _ others: [FolderKey], _ wide: [String]) async throws -> [FolderMail] {
        let more = Array(Self.same(all + (try await search(wide).mails)).dropFirst(all.count))
        return all + (try await asked(name, more) { FolderFit.settle(all + $0, start, others) })
    }
    /// `l` with the word of the model on those that nothing else placed.
    private func asked(_ name: String, _ l: [FolderMail], _ placed: ([FolderMail]) -> [FolderMail]) async throws -> [FolderMail] {
        let open = Set(placed(l).filter { $0.why == .unsure }.map(FolderFit.same)), ask = l.filter { open.contains(FolderFit.same($0)) }
        return l.filter { !open.contains(FolderFit.same($0)) } + (ask.isEmpty ? [] : try await sort(name, ask))
    }
    /// Keeps what was found as an offer, or gives the folder that the person has for it.
    private func offer(_ name: String, _ mails: [FolderMail]) throws -> Folder? {
        // Asked for twice, it is the one that is there. A card that nobody answered makes way for the newer one.
        let twins = store.everyFolder.filter { $0.state != .removed && FolderFit.twin(mails, $0.mails) }
        if let there = twins.first(where: { $0.state == .kept }) ?? twins.first(where: { $0.state == .closed }) { return there }
        twins.forEach(store.context.delete)
        guard !mails.isEmpty else { return named(name) }
        let f = Folder(name: name, at: now())
        store.context.insert(f)
        store.number(f)
        f.mails = mails.sorted { $0.at < $1.at }.map { m in var m = m; m.id = f.numbered(); return m }
        try store.context.save()
        return f
    }
    /// The folder with this very name, for when no search can be made.
    func named(_ name: String) -> Folder? { store.shelf.first { $0.name.lowercased() == name.trimmingCharacters(in: .whitespaces).lowercased() } }

    // MARK: Looking again

    /// Whether the mailboxes have not been looked at for a while, or the person asks for it. Never for a closed folder.
    func due(_ f: Folder, asked: Bool = false) -> Bool { f.state == .kept && (asked || !(0..<Self.pause).contains(now().timeIntervalSince(f.checked))) }

    /// Looks for mails that came since the last look and places them by the rules. What fits is in and gets read next, the rest waits. Gives why
    /// a mailbox could not be asked, one sentence for each.
    func look(_ id: UUID) async throws -> [String] {
        guard let f = open(id) else { return [] }
        let at = now(), name = f.name, old = f.mails, key = FolderKey(old), others = others(but: id)
        // A search goes by whole days in the time of the mail server.
        let since = Day(f.checked, zone).plus(days: -2).iso, known = try Self.around(key, since: since, numbersToo: true)
        let (found, missed) = try await search(known.isEmpty ? [ImapSearch.build(text: name, after: since)] : known, Self.perLook)
        let new = Array(Self.same(old + found).dropFirst(old.count))
        if !new.isEmpty {
            func waits(_ l: [FolderMail]) -> [FolderMail] { l.filter { $0.place == .waits && !$0.byPerson } }
            let came = try await asked(name, new) { FolderFit.settle(waits(old) + $0, key, others) }
            // The person may have decided something while the model was asked.
            guard let f = open(id) else { return [] }
            let all = f.mails, still = FolderKey(all), placed = FolderFit.settle(waits(all) + came, still, others), moved = Dictionary(placed.filter { $0.id != 0 }.map { ($0.id, $0) }) { a, _ in a }
            f.mails = all.map { moved[$0.id] ?? $0 } + placed.filter { $0.id == 0 }.compactMap { m in
                guard var m = !FolderFit.stray(m, still) ? m : m.fits == .no ? Self.bare(m) : nil else { return nil }
                m.id = f.numbered(); m.found = at
                return m
            }
        }
        // What one mailbox could not say is looked for again from the same day.
        if missed.isEmpty { open(id)?.checked = at }
        save()
        return missed
    }
    /// What the model called something else stays known by its id alone, so that the next look does not ask again.
    private static func bare(_ m: FolderMail) -> FolderMail {
        var out = FolderMail()
        out.box = m.box; out.uid = m.uid; out.messageId = m.messageId; out.at = m.at; out.fits = m.fits; out.place = m.place
        return out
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
        settle(f)
    }
    /// The word on a mail. The rest of its thread, and for a yes the mails of its sender, follow by the rules. A mail that was in the folder goes
    /// by itself when other mails of the thread stay. Gives the mails as they were, for `undo`.
    @discardableResult func decide(_ f: Folder, _ id: Int, belongs: Bool) -> [FolderMail] {
        let old = f.mails
        guard let m = old.first(where: { $0.id == id }) else { return [] }
        let thread = Set(FolderFit.ids(m)).subtracting(FolderKey(old.filter { $0.id != id }).ids)
        var all = old.map { o in
            var o = o
            if o.id == id { o.place = belongs ? .inside : .out; o.why = nil; o.byPerson = true }
            else if !belongs, o.place == .waits, FolderFit.ids(o).contains(where: thread.contains) { o.place = .out; o.byPerson = true }
            return o
        }
        if belongs {
            let rest = all.filter { $0.place != .waits }
            all = rest + FolderFit.settle(all.filter { $0.place == .waits }, FolderKey(rest), others(but: f.id))
        }
        f.mails = all
        // A mail that only waited gave the page nothing that would have to go.
        if m.place == .inside { settle(f) } else { save() }
        let now = Dictionary(all.map { ($0.id, $0) }) { a, _ in a }
        return old.filter { now[$0.id] != $0 }
    }
    /// Puts back mails and entries as they were before the last word of the person.
    func undo(_ f: Folder, mails: [FolderMail] = [], entries: [FolderEntry] = []) {
        if !mails.isEmpty { f.mails = f.mails.map { m in mails.first { $0.id == m.id } ?? m } }
        if !entries.isEmpty { f.entries = f.entries.map { e in entries.first { $0.id == e.id } ?? e } }
        settle(f)
    }
    /// What is right, as `new` with other words, value, day or turn. No later reading changes it. Gives the entry as it was.
    @discardableResult func correct(_ f: Folder, _ new: FolderEntry) -> [FolderEntry] {
        change(f, new.id) { e in
            let was = e.was.flatMap { $0.isEmpty ? nil : $0 } ?? (e.value.isEmpty ? e.words : e.value)
            e.words = new.words; e.value = new.value; e.label = new.label; e.yours = new.yours; e.due = new.due
            e.confirmed = false; e.fix = .mine; e.fixed = now(); e.was = was
        }
    }
    /// The person says that this is not so.
    @discardableResult func takeOut(_ f: Folder, _ id: Int) -> [FolderEntry] { change(f, id) { $0.fix = .gone; $0.fixed = now(); $0.confirmed = false } }
    /// The person looked at a doubtful entry and it is right.
    func confirm(_ f: Folder, _ id: Int) { change(f, id) { $0.confirmed = true } }
    @discardableResult private func change(_ f: Folder, _ id: Int, _ to: (inout FolderEntry) -> Void) -> [FolderEntry] {
        var all = f.entries
        guard let i = all.firstIndex(where: { $0.id == id }) else { return [] }
        let old = all[i]
        to(&all[i])
        f.entries = all
        settle(f)
        return [old]
    }

    /// Puts in what a letter says, which counts like what a mail says.
    func add(_ f: Folder, _ new: [FolderEntry]) {
        f.entries += new.map { var e = $0; e.id = f.numbered(); return e }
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
    /// The folder while it is open. Nothing is looked for and nothing is read for another one.
    private func open(_ id: UUID) -> Folder? { store.folder(id).flatMap { $0.state == .kept ? $0 : nil } }
    private func one(_ id: UUID) throws -> Folder { if let f = open(id) { f } else { throw CancellationError() } }

    /// Reads the mails of the folder that were not read yet, the oldest first, and then writes the sentences anew. `progress` gets how many of
    /// how many are done.
    func read(_ id: UUID, _ progress: (Int, Int) -> Void = { _, _ in }) async throws {
        guard let f = open(id) else { return }
        let todo = Self.unread(f)
        if !todo.isEmpty {
            progress(0, todo.count)
            try await copy(id, todo)
            try await entries(id, todo.map(\.id), progress)
        }
        if open(id)?.said == "" { progress(0, 0); try await say(id) }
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
            let ready = batch.map(\.mail.id).grouped { $0 }.map(\.key).filter { open[$0] == 0 && !lost.contains($0) }, at = now(), f = try one(id)
            f.entries += ready.flatMap { found[$0] ?? [] }.map { e in var e = e; e.id = f.numbered(); return e }
            f.mails = f.mails.map { old in var o = old; if ready.contains(o.id) { o.read = true; o.readAt = at }; return o }
            settle(f)
            progress(open.count { $0.value == 0 }, todo.count)
        }
        if !lost.isEmpty { throw ToolFault(lost.count == 1 ? "1 mail could not be read." : "\(lost.count) mails could not be read.") }
    }

    /// Asks for the sentences, and once more when they hold something that no entry has. After that the app's own words stand.
    private func say(_ id: UUID) async throws {
        let f = try one(id), name = f.name, state = FolderState(f.mails, f.entries, zone: zone), facts = state.facts(name)
        guard state.timeline.contains(where: \.current) else { return }
        let m = try await model()
        var said: String?
        for _ in 0..<2 where said == nil {
            let raw = try await m.ask(FolderRead.say(language), facts)
            said = await Self.beside { state.taken(raw) }
        }
        // The person may have corrected something meanwhile. Then it is asked again.
        guard let f = open(id), FolderState(f.mails, f.entries, zone: zone).facts(name) == facts else { return }
        f.said = said ?? Folder.none
        save()
    }
}
