import EventKit
import Foundation

/// A reminder in Reminders, as a card and a correction need it.
nonisolated struct PlainReminder: Equatable, Sendable { var id: String, title: String, due: Date?, done = false }

/// Reminders of this iPhone. A test and a seeded chat put their own here.
nonisolated struct ReminderBook: Sendable {
    /// The reminder with this id. Nil when it is not there. It throws when Reminders cannot be read, so that is never taken for gone.
    var find: @Sendable (String) async throws -> PlainReminder?
    /// Gives it another title and time. False when it is not there any more.
    var change: @Sendable (String, String, Date?) async throws -> Bool
    var remove: @Sendable (String) async throws -> Bool
    /// The id of the new one, and whether an earlier try had added it after all.
    var add: @Sendable (String, Date?) async throws -> (id: String, late: Bool)

    /// The id of an open one with these words and this time.
    var same: @Sendable (String, Date?) async throws -> String? = { _, _ in nil }

    static let phone = ReminderBook(find: { try await Phone.reminder($0) }, change: { try await Phone.changeReminder($0, title: $1, due: $2) }, remove: { try await Phone.removeReminder($0) },
                                    add: { try await Phone.saveReminder($0, $1) }, same: { try await Phone.sameReminder($0, $1) })
    #if DEBUG
    /// A list in memory, for tests and seeded chats.
    static func inMemory(_ all: [PlainReminder] = []) -> ReminderBook {
        let l = Shelf(all)
        return ReminderBook(find: { await l.find($0) }, change: { await l.change($0, $1, $2) }, remove: { await l.remove($0) }, add: { (await l.add($0, $1), false) }, same: { await l.same($0, $1) })
    }
    private actor Shelf {
        var all: [PlainReminder], next = 1
        init(_ all: [PlainReminder]) { self.all = all }
        func find(_ id: String) -> PlainReminder? { all.first { $0.id == id } }
        func same(_ title: String, _ due: Date?) -> String? { all.first { $0.title.caseInsensitiveCompare(title) == .orderedSame && $0.due == due && !$0.done }?.id }
        func change(_ id: String, _ title: String, _ due: Date?) -> Bool {
            guard let i = all.firstIndex(where: { $0.id == id }) else { return false }
            all[i] = PlainReminder(id: id, title: title, due: due); return true
        }
        func remove(_ id: String) -> Bool { let n = all.count; all.removeAll { $0.id == id }; return all.count < n }
        func add(_ title: String, _ due: Date?) -> String { let id = "r\(next)"; next += 1; all.append(PlainReminder(id: id, title: title, due: due)); return id }
    }
    #endif

    private static let replyTime = try! NSRegularExpression(pattern: #"(?i)(?<![\d:.+-])(?:(\d{1,2})(?::(\d{2}))?\s*([ap])(\.m\.|m)(?![\p{L}\d:])|(\d{1,2}):(\d{2})(?::\d{2})?(?![\d:]|\s*[ap](?:\.m\.|m)(?![\p{L}\d:])))"#)

    static func words(_ d: Date?) -> String { d.map { When.full($0) } ?? "no time" }

    static func clock12(_ d: Date, zone: TimeZone = .current) -> String {
        let f = DateFormatter()
        f.locale = Locale(identifier: "en_US_POSIX")
        f.timeZone = zone
        f.dateFormat = "h:mm a"
        return f.string(from: d)
    }

    static func saidTime(_ d: Date, zone: TimeZone = .current) -> String {
        let w = When.full(d)
        return w.range(of: #"\b[ap]\.?m\.?"#, options: [.regularExpression, .caseInsensitive]) != nil ? w : "\(w) (\(clock12(d, zone: zone)))"
    }

    /// Fixes a single opposite-half-of-day time mention matching a reminder's clock face, e.g. "9 PM" or "21:00" for 09:00.
    /// Returns nil when multiple times are mentioned or when the hour/minute does not match the reminder.
    static func fixMeridiem(_ answer: String, hour: Int, minute: Int) -> String? {
        let ns = answer as NSString
        let all = replyTime.matches(in: answer, range: NSRange(location: 0, length: ns.length))
        guard all.count == 1, let m = all.first else { return nil }
        func group(_ i: Int) -> String { m.range(at: i).location == NSNotFound ? "" : ns.substring(with: m.range(at: i)) }
        let expectedFace = hour % 12 == 0 ? 12 : hour % 12
        let expectedPm = hour >= 12
        let g1 = group(1)
        if !g1.isEmpty {
            guard let h = Int(g1) else { return nil }
            let g2 = group(2)
            let min = g2.isEmpty ? 0 : (Int(g2) ?? -1)
            let g3 = group(3)
            let isPm = g3.lowercased() == "p"
            guard h == expectedFace, min == minute, isPm != expectedPm else { return nil }
            let upper = g3.first?.isUppercase == true
            let flipped = upper ? (expectedPm ? "P" : "A") : (expectedPm ? "p" : "a")
            return ns.replacingCharacters(in: m.range(at: 3), with: flipped)
        }
        guard let h24 = Int(group(5)), let min = Int(group(6)), h24 == (hour + 12) % 24, min == minute else { return nil }
        return ns.replacingCharacters(in: m.range, with: String(format: "%02d:%02d", hour, minute))
    }

    /// Short-circuits an already-set open future reminder before asking or adding a second one.
    static func already(_ b: ReminderBook, _ a: Arguments, now: Date = .now) async -> String? {
        let title = a.text("title")
        guard !title.isEmpty else { return nil }
        let dueText = a.text("due")
        if dueText.isEmpty {
            guard let id = try? await b.same(title, nil), let there = try? await b.find(id), !there.done else { return nil }
            return "Already set, so no second reminder was added: \"\(there.title)\"."
        }
        guard let due = When.date(dueText), due > now, let id = try? await b.same(title, due) else { return nil }
        let there = try? await b.find(id)
        if there?.done == true { return nil }
        return "Already set, so no second reminder was added: \"\(there?.title ?? title)\" for \(saidTime(there?.due ?? due))."
    }

    /// The call of `reminder_add`: a new reminder, or the one it takes the place of with other words and another time.
    func run(_ a: Arguments, _ c: ToolContext) async throws -> String {
        let title = a.text("title")
        guard !title.isEmpty else { throw ToolFault("There was nothing to be reminded of.") }
        let due = When.date(a.text("due"))
        if !a.text("due").isEmpty, due == nil { throw ToolFault("I could not read the time \"\(a.text("due"))\". Use 2026-12-19T21:40.") }
        var card = FactCard(FactCard.reminder)
        card.title = title; card.due = due?.ms ?? 0
        if let old = await c.corrects.old, try await change(old.id, title, due ?? old.due) {
            let now = due ?? old.due
            card.ref = old.id; card.state = FactCard.changed; card.due = now?.ms ?? 0; card.was = old.due?.ms ?? 0; card.had = old.title
            await c.onCard(card)
            return "Reminder changed from \(old.due.map { Self.saidTime($0) } ?? "no time") to \(now.map { Self.saidTime($0) } ?? "no time"): \(title). There is one reminder, not two."
        }
        // The turn was cut and goes on, and may have set it just before that.
        if c.resumed, let there = try? await same(title, due) {
            card.ref = there; card.state = FactCard.set
            await c.onCard(card)
            return "Added the reminder \"\(title)\"" + (due.map { " for \(Self.saidTime($0))" } ?? "") + ". An earlier try had added it after all, so it was not added twice."
        }
        if let due, due > .now, let there = try? await same(title, due) {
            card.ref = there; card.state = FactCard.set
            await c.onCard(card)
            return "Already set, so no second reminder was added: \"\(title)\" for \(Self.saidTime(due))."
        }
        let got = try await add(title, due)
        card.ref = got.id; card.state = FactCard.set
        await c.onCard(card)
        return "Added the reminder \"\(title)\"" + (due.map { " for \(Self.saidTime($0))" } ?? "") + "." + (got.late ? " An earlier try had added it after all, so it was not added twice." : "")
    }
}

/// How the reminder of a card stands in Reminders of this iPhone.
nonisolated enum ReminderStands: Equatable {
    /// `unknown` when Reminders cannot be read. `over` has rung, is ticked or its time is past. `other`: a later answer or the person gave it other words.
    case unread, unknown, set(Date?), out, over, other

    static func of(_ c: FactCard, _ r: PlainReminder?, now: Date) -> ReminderStands {
        guard let r else { return c.state != FactCard.out && c.due > 0 && c.due <= now.ms ? .over : .out }
        if r.title != c.title { return .other }
        return r.done || r.due.map { $0 <= now } == true ? .over : .set(r.due)
    }
}

/// What the taps on the card do in Reminders, and the card after it. Nil when the reminder is not there any more.
nonisolated enum ReminderTaps {
    private static func held(_ b: ReminderBook, _ c: FactCard) async throws -> PlainReminder? { try await b.find(c.ref).flatMap { $0.title == c.title && !$0.done ? $0 : nil } }

    static func out(_ b: ReminderBook, _ c: FactCard, now: Date = .now) async throws -> FactCard? {
        guard let r = try await held(b, c), try await b.remove(r.id) else { return nil }
        var x = c
        x.changedAt = now.ms; x.was = 0; x.had = ""; x.state = FactCard.out; x.due = r.due?.ms ?? 0
        return x
    }
    /// Takes a new reminder out, and gives a changed one its earlier time and words. Nil also when it is another one since, or when there is no way back.
    static func undo(_ b: ReminderBook, _ c: FactCard, now: Date = .now) async throws -> FactCard? {
        guard FactCards.undoes(c, now: now.ms) else { return nil }
        // A later card or the person gave it another time, which stays.
        guard let there = try await held(b, c), (there.due?.ms ?? 0) == c.due else { return nil }
        if c.state != FactCard.changed { return try await out(b, c, now: now) }
        guard let r = try await held(b, c) else { return nil }
        var x = c
        x.changedAt = now.ms; x.was = 0; x.had = ""
        // None is what it had when it had no time.
        x.title = c.had.isBlank ? c.title : c.had; x.due = c.was; x.state = FactCard.set
        return try await b.change(r.id, x.title, c.was == 0 ? nil : Date(ms: c.was)) ? x : nil
    }
    static func move(_ b: ReminderBook, _ c: FactCard, to at: Date, now: Date = .now) async throws -> FactCard? {
        guard let r = try await held(b, c), try await b.change(r.id, r.title, at) else { return nil }
        var x = c
        x.state = FactCard.changed; x.was = r.due?.ms ?? 0; x.had = r.title; x.due = at.ms; x.changedAt = now.ms
        return x
    }
    static func again(_ b: ReminderBook, _ c: FactCard, now: Date = .now) async throws -> FactCard? {
        guard c.due == 0 || c.due > now.ms else { return nil }
        // A second tap finds it set.
        if try await held(b, c) != nil { return c }
        var x = c
        x.ref = try await b.add(c.title, c.due == 0 ? nil : Date(ms: c.due)).id
        x.state = FactCard.set; x.was = 0; x.had = ""; x.changedAt = now.ms
        return x
    }
}

/// "No, at 5" after a reminder was set means that one, and models answer it with a second reminder. So before the question the app finds out
/// whether the new call takes the place of a reminder that this chat has set, and then the one in Reminders is moved. In doubt it is one
/// more: a reminder too many is seen, one too few is missed.
nonisolated enum ReminderChange {
    /// What a call takes the place of, from the question to the run.
    actor Old { private(set) var old: PlainReminder?; func set(_ r: PlainReminder?) { old = r } }
    /// The reminders that a call of this turn has taken the place of. Each is replaced once, or the second call would write over the first.
    actor Moved {
        private(set) var ids = Set<String>()
        /// False when another call was first.
        func take(_ id: String) -> Bool { ids.insert(id).inserted }
    }
    static let seconds = 4.0, sure = 0.5
    /// Answers to look back.
    private static let answers = 3

    /// The reminders that the last answers have set, newest first. `steps` are those of the answers, oldest first.
    static func cards(_ steps: [[Step]]) -> [FactCard] { made(steps).filter { $0.kind == FactCard.reminder && $0.state != FactCard.out } }
    /// The cards of reminders and watches under the last answers.
    static func made(_ steps: [[Step]]) -> [FactCard] {
        var had = Set<String>()
        return steps.suffix(answers).reversed().flatMap { $0.compactMap(\.card) }.filter { !$0.lookup && had.insert($0.kind + $0.ref).inserted }
    }

    /// What models write for a reminder when nobody said what of.
    static func nameless(_ title: String) -> Bool { ["reminder", "a reminder", "remind me"].contains(title.trimmingCharacters(in: CharacterSet(charactersIn: " .")).lowercased()) }
    static func corrects(_ r: PlainReminder) -> String {
        "A reminder \"\(r.title)\" is set for \(ReminderBook.words(r.due)). Is the message a correction of that reminder, such as \"no, at 5\" or \"I meant Sunday\", so that the reminder at the old time is wrong now and has to go?"
    }
    /// Asked beside `corrects`: a small decision model says yes to that one for most messages about a reminder, and only the two together tell them apart.
    static func adds(_ r: PlainReminder) -> String {
        "A reminder \"\(r.title)\" is set for \(ReminderBook.words(r.due)). Does the person want one more reminder now, so that the earlier one stays set as well? They do when the message says also, too, another or again, or is about another thing."
    }

    /// The reminder that the call `a` takes the place of. `word` is asked when the server has no decision model. `moved` belongs to the turn.
    static func old(_ a: Arguments, cards: [FactCard], message: String, before: String, book: ReminderBook, moved: Moved, now: Date = .now,
                    decide: ([Question], JSON, Double) async -> Scored, word: (String, String, Double) async -> DecideWord?) async -> PlainReminder? {
        guard let r = await asked(a, cards: cards, message: message, before: before, book: book, taken: moved.ids, now: now, decide: decide, word: word), await moved.take(r.id) else { return nil }
        return r
    }
    private static func asked(_ a: Arguments, cards: [FactCard], message: String, before: String, book: ReminderBook, taken: Set<String>, now: Date,
                    decide: ([Question], JSON, Double) async -> Scored, word: (String, String, Double) async -> DecideWord?) async -> PlainReminder? {
        if message.isBlank || cards.isEmpty { return nil }
        var held: [PlainReminder] = []
        for c in cards where !taken.contains(c.ref) { if let r = try? await book.find(c.ref), r.title == c.title, !r.done, r.due.map({ $0 > now }) ?? true { held.append(r) } }
        if held.isEmpty { return nil }
        // "Remind me on Sunday at six", and a pause later "to pack the train tickets": the first has no name but the word itself.
        if !nameless(a.text("title")), let due = When.date(a.text("due")), let r = held.first(where: { nameless($0.title) && $0.due == due }) { return r }
        let state = JSON.object((before.isBlank ? [] : [.init("what the assistant said before", .string(String(before.suffix(500))))])
            + [.init("message", .string(String(message.prefix(1_500)))), .init("new reminder", .string("\(a.text("title")), \(ReminderBook.words(When.date(a.text("due"))))"))])
        let said = await decide(held.enumerated().flatMap { [Question(name: "moves\($0.offset)", words: corrects($0.element)), Question(name: "more\($0.offset)", words: adds($0.element))] }, state, seconds)
        switch said {
        case .of:
            func moves(_ i: Int) -> Double { said.chance("moves\(i)") ?? 0 }
            // The newest wins when two are as likely.
            return held.indices.filter { moves($0) >= sure && moves($0) > said.chance("more\($0)") ?? 0 }.max { (moves($0), -$0) < (moves($1), -$1) }.map { held[$0] }
        case .missing, .unread:
            for r in held where await word(corrects(r), state.encoded, seconds * 2) == .yes { if await word(adds(r), state.encoded, seconds * 2) == .no { return r } }
            return nil
        case .silent: return nil
        }
    }
}
