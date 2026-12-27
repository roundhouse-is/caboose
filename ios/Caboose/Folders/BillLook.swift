import Foundation

/// How far Your bills is in one mailbox: `judged` of about `of` mails of the span, back to the time `back`, or through all of it when that is nil.
nonisolated struct BoxReach: Equatable, Sendable { let boxId: Int, judged: Int, of: Int, back: Date?, whole: Bool }

/// One look through the mailboxes of Your bills, see "How the look works" in docs/architecture/folders.md. It goes over the whole span: first the
/// headers of all mails, then the model says from which senders bills come, then only the mails of those are fetched and judged one by one.
/// Once the span is done, every new mail is judged by itself. Every step is kept, so a look that breaks off goes on where it was. A mailbox counts as checked only when nothing of its span is left.
/// The same as `BillLook` of the Android app.
final class BillLook {
    private let w: FolderWork, id: UUID, at: Date, today: Day, progress: (Int, Int) -> Void
    private var heads: [MailHead], said: [String: MailSenderSaid], spans: [Int: MailBoxSpan]
    /// The server is away: nothing is decided, and what is left waits for the next look.
    private var silent = false
    private var errors: [Int: any Error] = [:]
    /// Mails that got no answer from a server that is there, by mailbox. They are asked about once more at the end.
    private var later: [Int: [(FolderMail, Mail)]] = [:]
    /// How often the model is asked about one mail or one sender before it counts as unsure.
    private static let tries = 3
    /// So many times numbered anew without a finished span between, and the headers are not fetched again until the numbers stay.
    private static let restless = 2
    private static let moved = "It gives its mails new numbers at every sign-in, so Caboose could not go through them."

    init(_ w: FolderWork, _ f: Folder, at: Date, today: Day, progress: @escaping (Int, Int) -> Void) {
        self.w = w; id = f.id; self.at = at; self.today = today; self.progress = progress
        heads = w.store.billHeads(f.id)
        said = Dictionary(w.store.billSenders(f.id).map { ($0.sender, $0) }) { a, _ in a }
        spans = Dictionary(w.store.billSpans(f.id).map { ($0.boxId, $0) }) { a, _ in a }
    }

    private var kept: Folder? { w.store.folder(id).flatMap { $0.state == .kept ? $0 : nil } }
    /// True while the look may go on in `box`: the person may close the folder or switch the mailbox off meanwhile, and a mailbox that wants a sign-in shuts.
    private func goes(_ box: Int) -> Bool { kept?.boxIds.contains(box) == true && w.mail.reads(box) }

    func run() async throws -> [String] {
        guard let f = kept else { return [] }
        let boxes = w.mail.boxes().filter { f.boxIds.contains($0.id) }, use = boxes.filter { w.mail.reads($0.id) }
        guard let first = boxes.first else { return [] }
        // Says why the only mailbox cannot be read.
        if use.isEmpty { try await w.mail.session(first.id) { _ in } }
        await each(use) { try await self.headers($0) }
        try Task.checkCancellation()
        await each(use.filter { errors[$0.id] == nil }) { try await self.again($0) }
        try Task.checkCancellation()
        await senders()
        try Task.checkCancellation()
        if !silent { await each(use.filter { errors[$0.id] == nil }) { try await self.mails($0) } }
        try Task.checkCancellation()
        let out = boxes.filter { b in !use.contains { $0.id == b.id } && b.read }
        let open = use.filter { !finish($0) }
        if kept != nil { dropSenders() }
        if open.isEmpty, out.isEmpty, let f = kept { f.checked = at }
        w.save()
        w.silent.ids.formUnion(errors.filter { ($0.value as? MailFault)?.kind != .noSearch }.keys)
        if !errors.isEmpty, errors.count == use.count {
            if use.count == 1, let e = errors.values.first { throw e }
            throw ToolFault(use.map { "\($0.address): \(why(errors[$0.id]!))" }.joined(separator: ". ") + ".")
        }
        return out.map { "\($0.address) \(w.mail.signInLine($0))." } + use.compactMap { b in errors[b.id].map { $0 is ToolFault ? "\(b.address): \(why($0))." : "\(b.address) could not be reached." } }
    }

    private func why(_ e: any Error) -> String {
        let s = e is MailFault || e is ToolFault ? e.told("") : "did not answer in time"
        return s.hasSuffix(".") ? String(s.dropLast()) : s
    }

    /// `work` for each mailbox beside the others. An error of one is noted and keeps none of the others from their work.
    private func each(_ l: [Mailbox], _ work: @escaping @MainActor @Sendable (Mailbox) async throws -> Void) async {
        let tasks = l.map { b in Task { do { try await work(b) } catch { self.errors[b.id] = error } } }
        await withTaskCancellationHandler { for t in tasks { await t.value } } onCancel: { tasks.forEach { $0.cancel() } }
    }

    /// The days that a look covers: all of the chosen span until it was finished once, then what came since. A search goes by whole days in the time of the mail server.
    private func since(_ span: MailBoxSpan?) -> String {
        guard let done = span?.doneAt else { let s = kept?.told.billsSince ?? ""; return s.isEmpty ? BillMail.sinceDate(today: today).iso : s }
        return Day(done, w.zone).plus(days: -2).iso
    }

    /// A mail that needs no judgement any more. What an earlier version left out is judged once more, while the span was not finished yet.
    private func decided(_ m: FolderMail, first: Bool) -> Bool { !(first && m.place == .out && !m.byPerson && m.fits == .no && m.subject.isEmpty && m.text.isEmpty) }

    private func plan(_ b: Mailbox) -> ReadPlan.Batcher {
        let cur = w.store.cursors(id).first { $0.boxId == b.id }
        return cur?.causeOrNil() == .slow ? .init(ReadPlan.maxBatch >> min(cur?.failures ?? 0, 3)) : .init()
    }

    private func span(_ box: Int) -> MailBoxSpan {
        if let s = spans[box] { return s }
        let s = MailBoxSpan(id, box)
        w.store.context.insert(s); spans[box] = s
        return s
    }

    private func headers(_ b: Mailbox) async throws {
        let first = spans[b.id]?.doneAt == nil, criteria = try ImapSearch.build(after: since(spans[b.id])), plan = plan(b), pause = w.pause
        let known = Set((kept?.mails ?? []).filter { !$0.isPaper && decided($0, first: first) }.map(FolderFit.same))
        try await w.mail.session(b.id) { [self] box in
            let found = try await box.uids(criteria)
            guard goes(b.id) else { return }
            let s = span(b.id)
            // The mailbox numbers its mails anew. What was judged is known by its Message-ID.
            if s.uidValidity != found.validity {
                heads.filter { $0.boxId == b.id }.forEach(w.store.context.delete)
                heads.removeAll { $0.boxId == b.id }
                if s.uidValidity != 0 { s.moved += 1 }
                s.uidValidity = found.validity; s.open = true; s.left = 0
                w.save()
                if s.moved >= Self.restless { throw ToolFault(Self.moved) }
            }
            let had = Set(heads.filter { $0.boxId == b.id }.map(\.uid)), new = found.uids.filter { !had.contains($0) }
            s.open = true; s.left = new.count
            w.save()
            try await MailSpan.steps(new, plan, most: ReadPlan.maxBatch, pause: pause, fetch: { try await box.heads($0) }) { _, got, left in
                guard goes(b.id) else { return false }
                for m in got {
                    let at = m.date ?? .distantPast, key = m.id.isBlank ? "\(b.id):\(m.uid):\(at.timeIntervalSince1970)" : m.id
                    // The person's own mails are no bills, and one that is not from whom it names is never one, as before.
                    let done = m.from.lowercased() == b.address.lowercased() || FolderFit.failed(m.parsed.header("authentication-results")) || known.contains(key)
                    let h = MailHead(id, b.id, m.uid, sender: m.from, name: MailText.header(m.name), subject: MailText.header(m.subject), at: at,
                                     listed: !m.parsed.header("list-id").isBlank || !m.parsed.header("list-unsubscribe").isBlank)
                    if done { h.close() }
                    w.store.context.insert(h); heads.append(h)
                }
                s.left = left
                w.save()
                if first { say() }
                return true
            }
        }
    }

    /// The mark of a sender that a look has to go through once more, kept for each mailbox under `mark`.
    static let again = 2.0
    static func mark(_ box: Int, _ sender: String) -> String { "\(box)\n\(sender)" }

    /// Opens the mails of the senders that the person called senders of bills once more, those that are in the folder or were answered by the
    /// person left aside. No words of a judged mail are kept, so the mailbox is asked for them.
    private func again(_ b: Mailbox) async throws {
        let start = Self.mark(b.id, ""), told = kept?.told.billsSince ?? "", after = told.isEmpty ? BillMail.sinceDate(today: today).iso : told
        for (key, row) in said where row.chance >= Self.again && key.hasPrefix(start) {
            let who = String(key.dropFirst(start.count)), criteria = try ImapSearch.build(from: who, after: after), plan = plan(b), pause = w.pause
            try await w.mail.session(b.id) { [self] box in
                let found = try await box.uids(criteria)
                guard found.validity == spans[b.id]?.uidValidity else { throw ToolFault(Self.moved) }
                try await MailSpan.steps(found.uids, plan, most: ReadPlan.maxBatch, pause: pause, fetch: { try await box.heads($0) }) { _, got, _ in
                    guard goes(b.id), let f = kept else { return false }
                    let old = Dictionary(f.mails.filter { !$0.isPaper }.map { (FolderFit.same($0), $0) }) { a, _ in a }
                    let had = Dictionary(heads.filter { $0.boxId == b.id }.map { ($0.uid, $0) }) { a, _ in a }
                    var drop = Set<Int>()
                    for m in got where m.from.lowercased() == who && !FolderFit.failed(m.parsed.header("authentication-results")) {
                        let at = m.date ?? .distantPast
                        if let o = old[m.id.isBlank ? "\(b.id):\(m.uid):\(at.timeIntervalSince1970)" : m.id] { if decided(o, first: true) { continue }; drop.insert(o.id) }
                        if let h = had[m.uid] { w.store.context.delete(h); heads.removeAll { $0 === h } }
                        let h = MailHead(id, b.id, m.uid, sender: m.from, name: MailText.header(m.name), subject: MailText.header(m.subject), at: at,
                                         listed: !m.parsed.header("list-id").isBlank || !m.parsed.header("list-unsubscribe").isBlank)
                        w.store.context.insert(h); heads.append(h)
                    }
                    if !drop.isEmpty { f.mails.removeAll { drop.contains($0.id) } }
                    w.save()
                    return true
                }
            }
            guard goes(b.id) else { return }
            // The sender by itself counts as one that sends bills, so its mails are read and not asked about.
            row.chance = 1
            if let s = said[who] { s.chance = 1 } else { let s = MailSenderSaid(id, who, chance: 1); w.store.context.insert(s); said[who] = s }
            w.save()
        }
    }

    /// True when the server answers a question that it has no reason to refuse. Asked after one that got no answer, so that a mail which the
    /// server always refuses does not look like a server that is away.
    private func answers() async -> Bool {
        if await w.billMail(BillMail.harmless) != nil { return true }
        silent = true
        return false
    }

    /// One sender of the span and those of its mails whose subject the model did not see yet.
    private final class Asked {
        let sender: String, heads: [MailHead], all: [BillMail.SenderMail]
        var rest: [(subject: String, mails: [Int])], tries = 0
        init(_ sender: String, _ heads: [MailHead]) {
            self.sender = sender; self.heads = heads
            all = heads.map { .init(name: $0.name, sender: $0.sender, subject: $0.subject, at: $0.at, listed: $0.listed) }
            rest = BillMail.subjects(all)
        }
        var newest: Date { all.map(\.at).max() ?? .distantPast }
    }

    private func keep(_ x: Asked, _ chance: Double) {
        if let old = said[x.sender] { old.chance = chance; return }
        let row = MailSenderSaid(id, x.sender, chance: chance)
        w.store.context.insert(row); said[x.sender] = row
    }

    /// Asks about the senders of the mails of an unfinished span, the newest first. A sender is asked about until bills may come from there or
    /// all its different subjects were shown. A question without an answer is asked again in halves, so a slow server gets fewer senders at a time.
    private func senders() async {
        let on = Set(spans.values.filter { $0.doneAt == nil && goes($0.boxId) }.map(\.boxId))
        let wait = heads.filter { on.contains($0.boxId) && !$0.done && !$0.asked && !$0.sender.isEmpty }
        var queue = Dictionary(grouping: wait) { $0.sender.lowercased() }.filter { (said[$0.key]?.chance ?? 0) < BillMail.senderMaybe }.map { Asked($0.key, $0.value) }
            .filter { !$0.rest.isEmpty }.sorted { ($0.newest, $0.sender) > ($1.newest, $1.sender) }
        var size = BillMail.sendersAtOnce, most = size, good = 0, failed = Set<Int>()
        while !queue.isEmpty {
            guard kept != nil, !Task.isCancelled else { return }
            let batch = Array(queue.prefix(size)), shown = batch.map { BillMail.some(of: $0.rest) }
            queue.removeFirst(batch.count)
            let got = await w.billSenders(zip(batch, shown).map { x, l in BillMail.senderFacts(x.all, l.map(\.subject)) })
            guard kept != nil, !Task.isCancelled else { return }
            guard let got else {
                good = 0
                if batch.count > 1 {
                    queue.insert(contentsOf: batch, at: 0)
                    if !failed.insert(batch.count).inserted { most = batch.count / 2 }
                    size = batch.count / 2
                    continue
                }
                guard await answers() else { return }
                let x = batch[0]
                x.tries += 1
                // It gets no answer whatever is asked beside it, so its mails are looked at.
                if x.tries == Self.tries { keep(x, 0.5); w.save() } else { queue.append(x) }
                continue
            }
            good += 1
            if good == 2 { size = min(most, size * 2); good = 0 }
            for (i, x) in batch.enumerated() {
                // No readable answer about one of them is no reason to leave its mails out.
                let chance = (i < got.count ? got[i] : nil) ?? 0.5
                keep(x, chance)
                if chance >= BillMail.senderMaybe { continue }
                for n in shown[i].flatMap(\.mails) { x.heads[n].seen() }
                let seen = Set(shown[i].map(\.subject))
                x.rest.removeAll { seen.contains($0.subject) }
                if !x.rest.isEmpty { queue.append(x) }
            }
            w.save()
        }
    }

    /// What is still to be judged in the mailbox `box`, the newest first.
    private func left(_ box: Int) -> [MailHead] { heads.filter { $0.boxId == box && $0.open(said[$0.sender.lowercased()]?.chance) }.sorted { $0.uid > $1.uid } }

    private func mails(_ b: Mailbox) async throws {
        guard let s = spans[b.id], goes(b.id) else { return }
        let todo = left(b.id), plan = plan(b), pause = w.pause
        guard !todo.isEmpty else { return }
        let byUid = Dictionary(todo.map { ($0.uid, $0) }) { a, _ in a }
        try await w.mail.session(b.id) { [self] box in
            guard try await box.uids("UID \(todo[0].uid)").validity == s.uidValidity else { throw ToolFault(Self.moved) }
            try await MailSpan.steps(todo.map(\.uid), plan, most: ReadPlan.bodyBatch, pause: pause, fetch: { try await box.starts($0) }) { uids, got, _ in
                let here = Set(got.map(\.uid))
                var placed: [FolderMail] = [], done = uids.filter { !here.contains($0) }
                for x in got {
                    var m = FolderWork.row(b, x)
                    m.found = at; m.text = BillMail.withLinks(m.text, x.parsed.named, m.sender)
                    if let row = await judge(m, x) { placed.append(row); done.append(x.uid) } else if await answers() { later[b.id, default: []].append((m, x)) } else { break }
                }
                return keep(placed, done.compactMap { byUid[$0] }, b, first: s.doneAt == nil) && !silent
            }
        }
        for n in 2...Self.tries {
            for (m, x) in later.removeValue(forKey: b.id) ?? [] {
                try Task.checkCancellation()
                var row = silent ? nil : await judge(m, x)
                if row == nil, !silent, await answers(), n == Self.tries { row = unsure(m) }
                if let row { _ = keep([row], [x.uid].compactMap { byUid[$0] }, b, first: s.doneAt == nil) } else { later[b.id, default: []].append((m, x)) }
            }
        }
    }

    /// Keeps the judged `placed` and that the mails `done` need nothing more. False when the look may not go on in `b`.
    private func keep(_ placed: [FolderMail], _ done: [MailHead], _ b: Mailbox, first: Bool) -> Bool {
        guard goes(b.id), let f = kept else { return false }
        var all = f.mails
        let old = Dictionary(all.enumerated().filter { !$1.isPaper }.map { (FolderFit.same($1), $0) }) { a, _ in a }
        var added: [FolderMail] = [], seen = Set<String>()
        for m in placed where seen.insert(FolderFit.same(m)).inserted {
            var m = m
            if let i = old[FolderFit.same(m)] {
                if !decided(all[i], first: first) { m.id = all[i].id; all[i] = m }
            } else { m.id = f.numbered(); added.append(m) }
        }
        if !placed.isEmpty { f.mails = all + added }
        done.forEach { $0.close() }
        w.save()
        if first { say() }
        return true
    }

    private func unsure(_ m: FolderMail) -> FolderMail { var m = m; m.place = .waits; m.why = .unsure; m.fits = .unsure; return m }

    /// `m` with its place: in with a bill or a payment note, waiting for the person when the model is not sure, and bare when it is something else. Nil without an answer.
    private func judge(_ m: FolderMail, _ x: Mail) async -> FolderMail? {
        var out = m
        func bare() -> FolderMail { var b = FolderWork.bare(m); b.place = .out; b.fits = .no; b.found = at; return b }
        if m.own || m.failed || MailText.suspicious(m.subject, m.text) { return bare() }
        let told = (kept?.mails ?? []).filter { $0.byPerson && !$0.isPaper }
        let facts = BillMail.MailFacts(senderName: BillMail.who(m.name, m.sender), subject: m.subject, files: x.parsed.attachments.map(\.name),
                                       snippet: String(FolderRead.fresh(m.text).prefix(FolderWork.snippet)), listed: m.newsletter, said: BillMail.examples(told))
        guard let odds = await w.billMail(facts), !odds.isEmpty else { return nil }
        switch BillMail.triage(odds) {
        case BillMail.triageBill, BillMail.triagePaid: out.place = .inside; out.fits = .yes
        case BillMail.triageOther: return bare()
        default:
            // What the model is sure of counts. Where it is not, the person's last word on this sender answers, so nothing is asked twice.
            switch told.filter({ $0.sender.lowercased() == m.sender.lowercased() }).max(by: { $0.at < $1.at })?.place {
            case .inside: out.place = .inside; out.fits = .unsure
            case .out: return bare()
            default: return unsure(m)
            }
        }
        return out
    }

    /// Once a span is done its senders go. One that also wrote to a mailbox with an open span stays until that one is done.
    private func dropSenders() {
        guard spans.values.contains(where: { $0.doneAt != nil }) else { return }
        let open = Set(spans.values.filter { $0.doneAt == nil }.map(\.boxId))
        let needed = Set(heads.filter { !$0.done && open.contains($0.boxId) }.map { $0.sender.lowercased() })
        for (key, row) in said where !needed.contains(key) && !(row.chance >= Self.again && kept?.boxIds.contains { key.hasPrefix(Self.mark($0, "")) } == true) { w.store.context.delete(row); said[key] = nil }
    }

    /// Notes how far `b` came. True when its span is done.
    private func finish(_ b: Mailbox) -> Bool {
        guard kept != nil else { return false }
        let error = errors[b.id], s = span(b.id), done = error == nil && !silent && s.left == 0 && left(b.id).isEmpty && goes(b.id)
        if done { s.doneAt = at; s.open = false; s.moved = 0; heads.filter { $0.boxId == b.id }.forEach { $0.close() } }
        let cause: ReadCause? = if let error { w.mail.works(b) ? ReadLine.cause((error as? MailFault)?.kind, noNetwork: !w.network()) : .signedOut } else if silent { .server } else { nil }
        let rows = w.store.cursors(id), now = w.now()
        // A row without a mailbox is from an earlier version.
        rows.filter { $0.boxId == 0 }.forEach(w.store.context.delete)
        let row = rows.first { $0.boxId == b.id } ?? { let r = MailCursor(folderId: id, boxId: b.id); w.store.context.insert(r); return r }()
        let state = cause.map { ReadRetry.afterFailure(.init(cause: row.causeOrNil(), failures: row.failures), cause: $0, now: now) } ?? ReadRetry.afterGood()
        row.apply(.init(since: since(s), uidValidity: s.uidValidity), cause: state.cause, nextAt: cause == nil ? nil : ReadRetry.nextAt(state, now: now), failures: state.failures)
        return done
    }

    private func say() {
        let r = Self.reach(Array(spans.values), heads, said.mapValues(\.chance)), of = r.reduce(0) { $0 + $1.of }
        if of > 0 { progress(r.reduce(0) { $0 + $1.judged }, of) }
    }

    /// How far the look is in each mailbox. A mail of a sender that sends no bills is judged with its header. All mails that are newer than the
    /// day given are judged, or the whole span is.
    static func reach(_ spans: [MailBoxSpan], _ heads: [MailHead], _ said: [String: Double]) -> [BoxReach] {
        let all = Dictionary(grouping: heads, by: \.boxId)
        return spans.sorted { $0.boxId < $1.boxId }.map { s in
            let l = all[s.boxId] ?? [], open = l.filter { $0.open(said[$0.sender.lowercased()]) }
            return BoxReach(boxId: s.boxId, judged: l.count - open.count, of: l.count + s.left, back: open.map(\.at).max() ?? (s.left > 0 ? l.map(\.at).min() : nil), whole: s.finished)
        }
    }
}

extension FolderWork {
    /// True when Your bills `f` has a mailbox whose span was not looked through to its end and that does not wait for its next try.
    func unfinished(_ f: Folder) -> Bool {
        guard f.isBills, f.state == .kept else { return false }
        let spans = store.billSpans(f.id), waits = store.cursors(f.id), now = now()
        return mail.boxes().filter { f.boxIds.contains($0.id) && mail.reads($0.id) }.contains { b in
            guard spans.first(where: { $0.boxId == b.id })?.finished != true else { return false }
            guard let c = waits.first(where: { $0.boxId == b.id }), c.causeOrNil() != nil else { return true }
            return c.nextAt.map { $0 <= now } ?? false
        }
    }
    /// True when the span of every mailbox that is on for Your bills `f` was looked through to its end.
    func through(_ f: Folder) -> Bool {
        let done = Set(store.billSpans(f.id).filter(\.finished).map(\.boxId))
        return mail.boxes().filter { f.boxIds.contains($0.id) }.allSatisfy { done.contains($0.id) }
    }
    /// True while the first look of `f` goes on, see `BillsPage.first`.
    func firstLook(_ f: Folder) -> Bool {
        let spans = store.billSpans(f.id), waits = store.cursors(f.id)
        return BillsPage.first(mail.boxes().filter { f.boxIds.contains($0.id) }.map { b in (spans.first { $0.boxId == b.id }?.doneAt != nil, waits.first { $0.boxId == b.id }?.causeOrNil() != nil) })
    }

    /// What the person's answer about a sender changed, for `undoAnswer`: the `mails` as they were, and the marks that the next look goes through `again`.
    struct Answered { let mails: [FolderMail], again: [String] }

    /// The person's answer for the `mails` of one sender that may be bills. After a yes the next look fetches the other mails of that sender and
    /// judges those that were left out again, with this answer as an example. A no is kept with the mails alone and shuts nobody out, see `BillLook`.
    func answerBills(_ f: Folder, _ mails: Set<Int>, bill: Bool) -> Answered {
        let who = Set(f.mails.filter { mails.contains($0.id) }.map { $0.sender.lowercased() }), old = decide(f, mails, belongs: bill)
        return Answered(mails: old, again: bill ? senderAgain(f, who) : [])
    }
    /// Undo of `answerBills`. What was judged again meanwhile stays judged.
    func undoAnswer(_ f: Folder, _ a: Answered) async {
        await undo(f, mails: a.mails)
        store.billSenders(f.id).filter { a.again.contains($0.sender) }.forEach { $0.chance = 1 }
        save()
    }
    /// Lets the next look go through the mails of `senders` in each mailbox once more. Nothing of a judged mail is kept, so it asks the mailbox for them.
    @discardableResult private func senderAgain(_ f: Folder, _ senders: Set<String>) -> [String] {
        // The span counts as not looked through, so that the work goes on also when the app ends before the look.
        let spans = store.billSpans(f.id), had = store.billSenders(f.id)
        spans.forEach { $0.open = true }
        let keys = spans.flatMap { s in senders.filter { !$0.isBlank }.map { BillLook.mark(s.boxId, $0) } }
        for k in keys { if let r = had.first(where: { $0.sender == k }) { r.chance = BillLook.again } else { store.context.insert(MailSenderSaid(f.id, k, chance: BillLook.again)) } }
        save()
        return keys
    }
    /// The person says that `m` of the mailbox `box` is a bill: it is put in, and the other mails of its sender are judged again.
    func addBillMail(_ f: Folder, _ box: Mailbox, _ m: Mail) async throws -> AddMailResult {
        let r = try await addMail(f, box, m)
        senderAgain(f, [m.from.lowercased()])
        return r
    }

    /// The person fills in what could not be read of the bill of step `entry`: its `amount` with its `currency` or that alone, its last `day`, or that there is
    /// no day. The bill says that it was typed. Or they answer a doubt: which `account` is right, that it is `owed` and has to be paid, that the money
    /// is `taken` by itself, or that there is `nothing` to pay, so that it is no bill. What counts for the other bills of the company goes there too, see `BillVendor`. Gives the step as it was, for Undo, or nil when there is no such bill.
    func fillBill(_ f: Folder, step entry: Int, amount: String = "", currency: String = "", day: Day? = nil, noDay: Bool = false,
                  account: String = "", owed: Bool = false, taken: Bool = false, nothing: Bool = false) -> FolderEntry? {
        guard let at = f.entries.firstIndex(where: { $0.id == entry && !$0.gone }), var i = FolderBill.of(BillVendor.free(f.entries[at])) else { return nil }
        func typed(_ s: String) -> [String] { i.typed.contains(s) ? i.typed : i.typed + [s] }
        if !amount.isBlank {
            guard let sum = BillMail.typedAmount(amount) else { return nil }
            i.amount = sum; i.currency = currency.trimmingCharacters(in: .whitespaces).uppercased(); i.check = false; i.why = ""; i.typed = typed(FolderBill.amount); i = FolderBill.own(i, FolderBill.amount)
        } else if !currency.isBlank { i.currency = currency.trimmingCharacters(in: .whitespaces).uppercased(); i.typed = typed(FolderBill.currency) }
        // An old bill of which they say that it has to be paid is not paid yet, and that is asked no more.
        if owed, i.why == FolderBill.paid || FolderState(f.mails, f.entries, zone: zone).unknownBills.contains(entry) { i.owed = true }
        if !account.isEmpty || owed { let m = f.mails.first { $0.id == f.entries[at].mail }; i = FolderBill.answered(i, m?.text ?? "", m.map(FolderBill.codes) ?? [], account: account) }
        if taken { i = BillVendor.with(i, BillVendor.taken); i.told = BillVendor.taken; i.alone = false }
        if let day { i.due = day.iso; i.counted = false; i.noDay = false; i.typed = typed(FolderBill.day) }
        else if noDay { i.due = ""; i.counted = false; i.noDay = true; i.alone = false; i.typed.removeAll { $0 == FolderBill.day } }
        if day != nil || noDay { i = FolderBill.own(i, FolderBill.day, FolderBill.noDay) }
        i.looked = true
        let old = f.entries[at]
        // The word of an old version that it is paid finds its bill by these words.
        let told = !currency.isBlank && amount.isBlank && !FolderState(f.mails, f.entries, zone: zone).paidWords(old).isEmpty
        f.entries[at].plan = FolderBill.write(i); f.entries[at].words = told ? old.words : FolderBill.words(i); f.entries[at].due = i.due
        if nothing { f.entries[at] = BillVendor.told(f.entries[at], BillVendor.nothing); f.entries[at].fixed = now(); f.entries[at].confirmed = false }
        settle(f)
        return old
    }
    /// The person says that the bills of `steps` are paid. Nobody knows since when, unless the word about the bill of its mail has the day, see `FolderState.asked`. Gives the entries that say so, for `untell`.
    func oldPaid(_ f: Folder, _ steps: Set<Int>) -> [Int] {
        guard f.state == .kept else { return [] }
        let at = now(), state = FolderState(f.mails, f.entries, zone: zone), asked = state.asked, cards = state.stepCards.filter { steps.contains($0.id) && $0.yours && FolderBill.of($0) != nil }
        func day(_ e: FolderEntry) -> String {
            guard let d = asked[e.id], let p = BillMail.paidOf(d), !p.undated else { return "" }
            return p.day.isEmpty ? Day(d.at, zone).iso : p.day
        }
        let new = cards.map { e in
            let day = day(e)
            return FolderEntry(id: f.numbered(), kind: .event, label: FolderEntry.done, words: FolderState.did(e.words), quote: "Done", mail: 0, message: UUID(), at: at, fix: .mine, fixed: at, plan: BillMail.writePaid(.init(day: day, undated: day.isEmpty, step: e.id)))
        }
        f.entries += new
        settle(f)
        return new.map(\.id)
    }

    /// The person said on the `day`, before the paper of `step` came here, that its bill is paid. A reminder that came after that day still asks,
    /// see `FolderState.paidBefore`. Gives the entry that says so, for `untell`, or nil when the bill is not here.
    func paidOn(_ f: Folder, step: Int, _ day: Day) -> Int? {
        guard f.state == .kept, let e = f.entries.first(where: { $0.id == step && !$0.gone && FolderBill.of($0) != nil }) else { return nil }
        let at = max(Moment(day, 720).date(zone), e.at.addingTimeInterval(0.001)), id = f.numbered()
        f.entries += [FolderEntry(id: id, kind: .event, label: FolderEntry.done, words: FolderState.did(e.words), quote: "Done", mail: 0, message: UUID(), at: at, fix: .mine, fixed: now(), plan: BillMail.writePaid(.init(day: day.iso, step: e.id)))]
        settle(f)
        return id
    }

    /// How far the look is in each mailbox of Your bills.
    func reach(_ id: UUID) -> [BoxReach] {
        BillLook.reach(store.billSpans(id), store.billHeads(id), Dictionary(store.billSenders(id).map { ($0.sender, $0.chance) }) { a, _ in a })
    }
    /// The same as so many of about so many, over all of them.
    func far(_ id: UUID) -> (judged: Int, of: Int) { let r = reach(id); return (r.reduce(0) { $0 + $1.judged }, r.reduce(0) { $0 + $1.of }) }

    /// The added papers of Your bills whose bill was turned into history because its day had passed, by version 0.18.1 or 0.19.0 or in another folder:
    /// the whole bill is still kept with that entry, so it is a bill again and no paper is sent a second time. Not one that the person put a word on,
    /// nor one that is listed already: these stay history and are not looked at again. The others are matched with the papers that are here, and so is
    /// each paper that came after one of them and was matched without it. No model is asked for that.
    @discardableResult func billsBack(_ f: Folder) async -> Bool {
        guard cameBack(f) else { return false }
        await joinBills(f.id, byModel: false)
        return true
    }
    /// Makes the papers among `entries` that came after one of the bills `here`, and were matched without it, wait to be matched again.
    static func rematch(_ entries: inout [FolderEntry], _ here: [FolderEntry]) {
        let all = entries.compactMap(FolderBill.of), heads = Set(all.map(\.into) + all.map(\.ask))
        for n in entries.indices where !entries[n].gone && !heads.contains(entries[n].id) {
            guard var i = FolderBill.of(entries[n]), i.join == BillJoin.new, i.rule == 0 else { continue }
            let before = here.filter { ($0.at, $0.id) < (entries[n].at, entries[n].id) }.compactMap { e in FolderBill.of(e).map { (e, $0) } }
            i.join = ""
            if !before.isEmpty, BillJoin.match(i, BillJoin.groups(before)) != .none { entries[n].plan = FolderBill.write(i) }
        }
    }
    private func cameBack(_ f: Folder) -> Bool {
        guard f.isBills, f.hasEvents else { return false }
        var entries = f.entries
        let turned = entries.indices.compactMap { n in FolderBill.turnedAway(entries[n]).map { (n, $0) } }
        guard !turned.isEmpty else { return false }
        let mails = f.mails, added = Set(mails.filter { $0.added && $0.place == .inside && $0.read }.map(\.id)), old = turned.filter { added.contains(entries[$0.0].mail) }
        guard !old.isEmpty else { return false }
        let word = Set(entries.filter { $0.fix != nil || $0.confirmed }.map(\.mail))
        let listed = entries.filter { !$0.gone }.compactMap { e in FolderBill.of(e).map { (e.mail, $0) } }
        let back = old.filter { n, i in !word.contains(entries[n].mail) && !listed.contains { $0.0 == entries[n].mail || BillJoin.listed(i, $0.1) } }
        for (n, _) in old where !back.contains(where: { $0.0 == n }) { entries[n].plan = nil }
        for (n, i) in back { entries[n].kind = .step; entries[n].label = FolderBill.pay; entries[n].yours = true; entries[n].due = i.due }
        // One of 0.18.1 has its check without the reason.
        entries = FolderBill.rechecked(entries, mails) ?? entries
        let here = back.map { entries[$0.0] }
        Self.rematch(&entries, here)
        f.entries = entries
        if !here.isEmpty { settle(f) }
        save()
        return !here.isEmpty
    }

    /// Once after the update that learned to keep a bill without an account: the mails and papers of Your bills that gave no bill are read again.
    /// What they gave stays until the new answer is here, so nothing is lost while the server is away. One that the person put a word on, or
    /// whose paper gave the bill, is not touched.
    func billsAgain(_ f: Folder) {
        guard f.isBills, !f.told.billsAgain else { return }
        let mails = f.mails, entries = f.entries, today = Day(now(), zone)
        let word = Set(entries.filter { $0.fix != nil || $0.confirmed }.map(\.mail)), bills = Set(entries.filter { !$0.gone && FolderBill.of($0) != nil }.map(\.mail))
        let again = Set(mails.filter { m in
            m.place == .inside && !m.own && !word.contains(m.id) && !mails.contains { $0.part == m.id && (bills.contains($0.id) || word.contains($0.id)) }
                && BillMail.mailLine(m, entries: entries, today: today, papers: mails) == BillMail.noBill
        }.map(\.id))
        if !again.isEmpty { f.mails = mails.map { old in var o = old; if again.contains(o.id) { o.read = false; o.readAt = nil; o.why = nil }; return o } }
        var t = f.told; t.billsAgain = true; f.told = t
        save()
    }
}
