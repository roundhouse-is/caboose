import Foundation

/// What a folder says by itself, and what the person answers: reminders and the follow-up mail. Free of iOS like the rest of `FolderWork`.
extension FolderWork {
    /// A notice for now. `quiet`: it only tells of something that changed, so nobody has to be called for it.
    struct Notice { let nudges: [Nudge], lines: [String], moves: Bool, quiet: Bool }

    private var moment: Moment { Moment(now(), zone) }
    /// The reminders of `f` as they are now.
    func remind(_ f: Folder, _ state: FolderState? = nil) -> FolderRemind {
        let s = state ?? FolderState(f.mails, f.entries, zone: zone, cancels: f.told.cancels, owed: f.told.owed)
        let journey = f.kindName == Folder.tripKind ? s.frame(f.trip, line: f.shown, today: moment.day).map { Journey(frame: $0, receipts: f.told.receipts.count) } : nil
        return FolderRemind(s, f.told, seen: f.seen, now: moment, cards: LetterBook(store: store).told(f.id), journey: journey, trips: away(f, s))
    }

    /// The trips that count for the medicines of `f`: those of the person, for the folder about them.
    func away(_ f: Folder, _ s: FolderState) -> [HealthOrders.Away] { f.isHealth && s.patient.isEmpty ? PackDesk.away(store.folders, zone, moment.day) : [] }

    /// The same beside the main thread, for a page that has the state of `f` already.
    func remindApart(_ f: Folder, _ state: FolderState) async -> FolderRemind {
        let told = f.told, seen = f.seen, at = moment, cards = LetterBook(store: store).told(f.id), trips = away(f, state)
        return await Task.detached(priority: .userInitiated) { let r = FolderRemind(state, told, seen: seen, now: at, cards: cards, trips: trips); _ = r.moments; return r }.value
    }

    /// The day a trip folder closes by itself, or nil when it does not: another kind, closed already, or still open for what is open.
    func endDay(_ f: Folder) -> Day? {
        guard f.kindName == Folder.tripKind, f.state == .kept, !f.trip.closed else { return nil }
        let s = FolderState(f.mails, f.entries, zone: zone, cancels: f.told.cancels, owed: f.told.owed)
        guard let last = s.frame(f.trip, line: f.shown, today: moment.day)?.last else { return nil }
        let open = (s.openSteps.map(\.due) + s.promisedAll.map(\.value)).map { FolderCheck.date($0) }
        return TripClose.day(last: last, open: open, receipts: !f.told.receipts.isEmpty)
    }
    /// Closes the trip folders whose time has come. Gives the ones that closed.
    @discardableResult func closeAfterTrips(_ folders: [Folder]) -> [UUID] {
        let closing = folders.filter { f in endDay(f).map { moment.day >= $0 } == true }
        for f in closing { var t = f.trip; t.closed = true; f.trip = t; var td = f.told; td.closedOn = moment.day.iso; f.told = td; f.state = .closed }
        if !closing.isEmpty { save() }
        return closing.map(\.id)
    }
    private func note(_ f: Folder, _ to: (inout FolderTold) -> Void) {
        var new = f.told
        to(&new)
        if new != f.told { f.told = new; save() }
    }
    /// The person says whether the two payments of `key` are one, see `FolderExpenses.twins`. Nil takes the answer back.
    func samePayment(_ f: Folder, _ key: String, _ yes: Bool?) { note(f) { $0.movedSame[key] = yes } }

    /// iOS has shown what was planned until now, so it was said.
    func caughtUp(_ f: Folder, now at: Date? = nil) {
        let now = at ?? now(), over = f.bells.filter { $0.at <= now }
        if over.isEmpty { return }
        f.bells.removeAll { $0.at <= now }
        note(f) { t in for b in over { let day = Day(b.at, zone); t.say(b.keys, day); t.day = max(t.day, day.iso) } }
        save()
    }

    /// What has to be said about the folder now, marked as said. Nil when there is nothing, in the quiet hours, and after the one notice of the
    /// day, but a booking that changed in its last day may speak up once more, and so does what the person moved to this evening.
    func notice(_ f: Folder) -> Notice? {
        caughtUp(f)
        let t = moment
        guard f.state == .kept, !FolderRemind.asleep(t) else { return nil }
        let r = remind(f), due = r.due, evening = due.contains(where: \.evening)
        let again = f.told.day == t.day.iso, once = again && f.told.more != t.day.iso && due.contains { $0.urgent(t) }
        if again && !once && !evening { return nil }
        let l = r.notice.filter { !again || $0.evening || once && $0.urgent(t) }
        guard l.contains(where: due.contains) else { return nil }
        note(f) { $0.say(l.map(\.key), t.day); $0.day = t.day.iso; if once { $0.more = t.day.iso } }
        return Notice(nudges: l, lines: r.lines(l), moves: l.contains(where: r.canMove), quiet: l.allSatisfy { $0.kind == .change })
    }

    /// The page was opened. What it shows now needs no notice any more.
    func seen(_ f: Folder) {
        guard f.state == .kept else { return }
        caughtUp(f)
        let r = remind(f), shown = r.due + r.all.filter { $0.kind == .silence && $0.due(moment) && looked(f, $0) }
        note(f) { $0.say(shown.map(\.key), moment.day) }
    }
    /// Every mailbox answered since `n` was due, and what came is read, so it is known whether the answer is there.
    func looked(_ f: Folder, _ n: Nudge) -> Bool { Moment(f.checked, zone) >= n.at && Self.unread(f).isEmpty }

    /// The person did what was asked of them. Gives the entry that says so, for `untell`, or nil when it is not their turn. `step` is the one
    /// that they were asked about, when that was a while ago, or a bill of which nobody knows whether it is paid. After nil nobody may say Done.
    @discardableResult func done(_ f: Folder, step: Int? = nil) -> Int? {
        guard f.state == .kept else { return nil }
        let s = FolderState(f.mails, f.entries, zone: zone, cancels: f.told.cancels, owed: f.told.owed)
        let e = step.flatMap { id in s.stepCards.first { $0.id == id && $0.yours && $0.sure } } ?? (step == nil ? s.next?.yours == true ? s.next?.entry : nil : nil)
        guard let e, e.sure else { return nil }
        let at = now(), id = f.numbered()
        f.entries += [FolderEntry(id: id, kind: .event, label: FolderEntry.done, words: FolderState.did(e.words), quote: "Done", mail: 0, message: UUID(), at: at, fix: .mine, fixed: at, plan: BillMail.paidPlan(e))]
        note(f) { $0.replies.removeAll { $0.step == e.id } }
        settle(f)
        return id
    }
    /// The person closed the moment of `card`: Picked up, Returned, Done. Gives the entry that says so, for `reopen`, or nil when it is closed
    /// already or gone. Nothing else of the folder changes, so no server is asked.
    @discardableResult func close(_ f: Folder, _ card: MomentCard.Card) -> Int? {
        let s = FolderState(f.mails, f.entries, zone: zone, cancels: f.told.cancels, owed: f.told.owed), word = card.closing, role = Closing.role(card.role)
        guard f.state == .kept, !word.isEmpty, let e = s.given.first(where: { $0.id == card.entryId }) else { return nil }
        let stop = FolderTrip.of(s, zone, least: 1)?.stops.first { $0.entry.id == e.id }, end = role == "end"
        guard let leg = card.legType == Closing.appointment ? Leg(type: Closing.appointment, name: e.words) : stop?.leg else { return nil }
        let day = (end ? stop?.endDay : stop?.day) ?? card.day, time = stop.map { (end ? $0.endTime : $0.time).map(FolderTrip.shown) } ?? card.time
        let ids = s.given.filter { card.sources.contains($0.id) }.flatMap(s.chain).map(\.id).reduce(into: [Int]()) { if !$0.contains($1) { $0.append($1) } }
        if s.closings.contains(where: { $0.holds(role, leg, day, time, e.words, ids) }) { return nil }
        let at = now(), id = f.numbered()
        f.entries += [FolderEntry(id: id, kind: .closed, label: role, words: e.words, value: day.iso + (time.map { "T\($0)" } ?? ""), quote: word, mail: 0, message: UUID(), at: at, fix: .mine, fixed: at,
                                  plan: Closing(role: role, leg: leg, entries: ids).text)]
        save()
        return id
    }
    /// Undo of `close`: the word of the person goes, and all else is as it was.
    func reopen(_ f: Folder, _ closing: Int) { f.entries.removeAll { $0.id == closing && $0.kind == .closed }; save() }

    /// Moves what the reminders are `about`, as far as each can still wait: what ends today to 18:00, all else to tomorrow, or by `days`. Gives what
    /// was moved before, for Undo.
    @discardableResult func later(_ f: Folder, _ about: [String], days: Int? = nil) -> [String: String] {
        let was = f.told.moved, r = remind(f), now = moment
        note(f) { t in
            for n in r.all.grouped(by: \.about).map({ $0.all[0] }) where about.contains(n.about) && r.canMove(n) {
                if let days { t.move(n.about, to: now.day.plus(days: days)) } else { t.later(n.about, ends: r.ends(n), now) }
            }
        }
        return was
    }
    func moved(_ f: Folder, _ was: [String: String]) { note(f) { $0.moved = was } }
    func turn(_ f: Folder, reminders on: Bool) { note(f) { $0.off = !on } }

    /// Marks a health medicine as ordered on `on`. Returns previous entry and previous `told.healthOrdered` for Undo.
    @discardableResult func markOrdered(_ f: Folder, entryId: Int, on: Day) -> (old: FolderEntry, wasOrdered: String)? {
        guard f.state == .kept else { return nil }
        var all = f.entries
        guard let i = all.firstIndex(where: { $0.id == entryId && $0.kind == .medicine && !$0.gone }) else { return nil }
        let old = all[i]
        let wasOrdered = f.told.healthOrdered
        var info = HealthOrders.parseInfo(old)
        info = HealthOrders.ordered(info, on: on)
        all[i].plan = HealthOrders.encode(info)
        f.entries = all
        note(f) { $0.healthOrdered = on.iso }
        settle(f)
        return (old, wasOrdered)
    }

    /// Marks a health medicine as collected on `on`. Returns previous entry for Undo.
    @discardableResult func markCollected(_ f: Folder, entryId: Int, on: Day) -> FolderEntry? {
        guard f.state == .kept else { return nil }
        var all = f.entries
        guard let i = all.firstIndex(where: { $0.id == entryId && $0.kind == .medicine && !$0.gone }) else { return nil }
        let old = all[i]
        var info = HealthOrders.parseInfo(old)
        info = HealthOrders.collected(info, on: on)
        all[i].plan = HealthOrders.encode(info)
        f.entries = all
        settle(f)
        return old
    }

    func restoreHealthOrdered(_ f: Folder, entry: FolderEntry, healthOrdered: String) {
        if let i = f.entries.firstIndex(where: { $0.id == entry.id }) {
            var all = f.entries; all[i] = entry; f.entries = all
        }
        settle(f)
        note(f) { $0.healthOrdered = healthOrdered }
    }

    // MARK: The reply mail to a question

    /// The reply for `step` with `option` and the person's own `words`. Kept until the step or the choice changes.
    func replyDraft(_ id: UUID, step: Int, option: ReplyOption?, words: String) async throws -> FolderReplyDraft {
        guard let f = store.folder(id), f.state == .kept else { throw ToolFault("This folder is closed.") }
        let s = FolderState(f.mails, f.entries, zone: zone, cancels: f.told.cancels, owed: f.told.owed)
        guard let e = f.entries.first(where: { $0.id == step }) else { throw ToolFault("That step is no longer here.") }
        guard let m = FolderReply.source(s, e) else { throw ToolFault("That step cannot be answered by mail.") }
        let choices = FolderReply.options(e), picked: ReplyOption?
        if let option {
            guard let hit = choices.first(where: { $0.words.caseInsensitiveCompare(option.words) == .orderedSame && $0.quote == option.quote }) else { throw ToolFault("That choice is no longer in the mail.") }
            picked = hit
        } else { picked = nil }
        let said = String(words.trimmingCharacters(in: .whitespacesAndNewlines).prefix(1_000))
        let key = FolderReply.choiceKey(picked, said)
        if let had = f.told.replies.first(where: { $0.step == e.id && $0.choice == key && $0.mail == m.id }) { return had }
        let thread = FolderReply.thread(s, m), input = FolderReply.input(thread, picked, words: said, zone: zone)
        let model = try await model()
        let source = thread.map(\.text).joined(separator: "\n") + "\n" + (picked?.words ?? "") + "\n" + (picked?.quote ?? "")
        var body: String?
        for _ in 0..<2 where body == nil { body = FolderReply.taken(try await model.ask(FolderReply.ask, input), source: source, words: said) }
        guard let body else { throw ToolFault("Your server wrote nothing that agrees with this mail. Write it yourself or try again.") }
        let d = FolderReplyDraft(step: e.id, choice: key, mail: m.id, to: m.sender, subject: FolderReply.subject(m.subject), body: body)
        guard let cur = store.folder(id), cur.state == .kept else { throw ToolFault("This folder is closed.") }
        note(cur) { $0.replies = Array(($0.replies.filter { $0.step != e.id } + [d]).suffix(20)) }
        return d
    }

    /// `d` as the call of a mail tool, with the mailbox that received the mail and the thread of that mail.
    func replyCall(_ id: UUID, _ d: FolderReplyDraft) async throws -> Arguments {
        guard let f = store.folder(id), let m = f.mails.first(where: { $0.id == d.mail }) else { throw ToolFault("The mail that this answers is no longer in the folder.") }
        guard let b = mail.boxes().first(where: { $0.id == m.box }) else { throw ToolFault("The mailbox of this folder is no longer on this iPhone.") }
        guard mail.works(b) else { throw ToolFault("\(b.address) needs you to sign in again, see Settings, Connections.") }
        var a: [JSON.Field] = [.init("to", .string(d.to)), .init("subject", .string(d.subject)), .init("body", .string(d.body)), .init("account", .string(b.address))]
        if !m.messageId.isBlank {
            if m.uid > 0 { a.append(.init("reply_to_id", .string(MailId(box: m.box, all: true, uid: m.uid).text))) }
            else if let uid = try await mail.place(of: m.messageId, m.box, m.uid) { a.append(.init("reply_to_id", .string(MailId(box: m.box, all: true, uid: uid).text))) }
        }
        guard let call = Arguments(JSON.object(a).encoded) else { throw ToolFault("That did not work.") }
        return call
    }

    /// The person needs no news of what is open now. It is asked again only about what a later mail brings. Gives the way back.
    func notNeeded(_ f: Folder) -> () -> Void {
        let was = f.told.unneeded, to = remind(f).heard
        note(f) { $0.unneeded = to }
        return { note(f) { $0.unneeded = was } }
    }
    /// The reply went out, as `messageId`. The folder has it at once, and the step is answered by that mail.
    func replySent(_ f: Folder, _ d: FolderReplyDraft, _ messageId: String) {
        let all = f.mails
        guard let m = all.first(where: { $0.id == d.mail }) else { return }
        let at = now(), mailId: Int
        if !messageId.isBlank, let existing = all.first(where: { $0.own && $0.messageId == messageId }) {
            mailId = existing.id
        } else {
            var new = FolderMail()
            new.id = f.numbered(); new.box = m.box; new.messageId = messageId; new.refs = [m.messageId]; new.sender = mail.boxes().first { $0.id == m.box }?.address ?? ""
            new.subject = d.subject; new.at = at; new.text = d.body; new.own = true; new.place = .inside; new.byPerson = true; new.found = at
            f.mails = all + [new]
            mailId = new.id
        }
        if let step = f.entries.first(where: { $0.id == d.step }), step.kind == .step, step.yours, step.label != "visit", FolderBill.of(step) == nil {
            let mailAt = f.mails.first(where: { $0.id == mailId })?.at ?? at
            let since = max(step.at, step.mine ? step.fixed ?? step.at : step.at)
            let doneAt = mailAt > since ? mailAt : since.addingTimeInterval(0.001)
            let words = FolderState.did(step.words)
            if !f.entries.contains(where: { $0.label == FolderEntry.done && !$0.said && !$0.posted && $0.mail == mailId && $0.words == words }) {
                f.entries += [FolderEntry(id: f.numbered(), kind: .event, label: FolderEntry.done, words: words, quote: FolderEntry.answered, mail: mailId, at: doneAt)]
            }
        }
        note(f) { $0.replies.removeAll { $0.step == d.step } }
        settle(f)
    }

    // MARK: The follow-up mail

    /// The follow-up for the silence there is now, kept until something changes. Nil when there is none, or nobody to write to.
    func draft(_ id: UUID) async throws -> FolderDraft? {
        guard let f = store.folder(id), f.state == .kept else { return nil }
        let s = FolderState(f.mails, f.entries, zone: zone, cancels: f.told.cancels, owed: f.told.owed), r = remind(f)
        guard let n = r.open(.silence), let to = FolderFollow.answered(s.mails, s.given) else { return nil }
        let facts = FolderFollow.facts(s, f.shown, quiet: r.quiet, late: r.late), mark = FolderFollow.mark(facts), name = f.shown
        if let d = f.told.draft, d.about == n.about, d.facts == mark { return d }
        let m = try await model(), input = MailText.wrap(id: "folder", from: "The folder", subject: name, date: "", body: facts)
        var body: String?
        for _ in 0..<2 where body == nil { body = FolderFollow.taken(s, try await m.ask(FolderFollow.ask, input)) }
        guard var body else { throw ToolFault("Your server wrote nothing that agrees with this folder. Try again.") }
        if let number = FolderFollow.number(s), !FolderCheck.has(body, number) { body += "\n\n\(number)" }
        let d = FolderDraft(about: n.about, facts: mark, mail: to.id, to: to.sender, subject: "Re: " + Self.reply.replacing(to.subject) { _ in "" }.trimmingCharacters(in: .whitespaces), body: body)
        // The folder may be gone or closed by now.
        guard let f = store.folder(id), f.state == .kept else { return nil }
        note(f) { $0.draft = d }
        return d
    }

    /// `d` as the call of a mail tool, so that it goes the same way as every mail. The mail that it answers is looked up, since numbers change.
    func call(_ f: Folder, _ d: FolderDraft) async throws -> Arguments {
        guard let m = f.mails.first(where: { $0.id == d.mail }) else { throw ToolFault("The mail that this answers is no longer in the folder.") }
        guard let b = mail.boxes().first(where: { $0.id == m.box }) else { throw ToolFault("The mailbox of this folder is no longer on this iPhone.") }
        var a: [JSON.Field] = [.init("to", .string(d.to)), .init("subject", .string(d.subject)), .init("body", .string(d.body)), .init("account", .string(b.address))]
        if !m.messageId.isBlank, let uid = try await mail.place(of: m.messageId, m.box, m.uid) { a.append(.init("reply_to_id", .string(MailId(box: m.box, all: true, uid: uid).text))) }
        guard let call = Arguments(JSON.object(a).encoded) else { throw ToolFault("That did not work.") }
        return call
    }

    /// The mail went out, as `messageId`. The folder has it at once, and the copy that a later look finds is known by that id.
    func sent(_ f: Folder, _ d: FolderDraft, _ messageId: String) {
        let all = f.mails
        guard let m = all.first(where: { $0.id == d.mail }) else { return }
        if !all.contains(where: { $0.messageId == messageId }) {
            var new = FolderMail()
            new.id = f.numbered(); new.box = m.box; new.messageId = messageId; new.refs = [m.messageId]; new.sender = mail.boxes().first { $0.id == m.box }?.address ?? ""
            new.subject = d.subject; new.at = now(); new.text = d.body; new.own = true; new.place = .inside; new.found = now()
            f.mails = all + [new]
        }
        note(f) { $0.draft = nil }
        settle(f)
    }
}
