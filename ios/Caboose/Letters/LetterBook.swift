import Foundation
import SwiftData
import UserNotifications

/// The cards of letters in a store. Every change of one goes through here, so that its notices and the title of its chat stay in line with it.
struct LetterBook {
    let store: Store

    private var all: [(entry: Entry, note: LetterNote)] {
        let kind = Entry.Kind.letter.rawValue
        let found = (try? store.context.fetch(FetchDescriptor<Entry>(predicate: #Predicate { $0.kindName == kind }, sortBy: [SortDescriptor(\.created, order: .reverse)]))) ?? []
        return found.filter { $0.chat != nil }.compactMap { e in e.letter.map { (e, $0) } }
    }
    /// The contacts of earlier letters, to notice one that is new.
    var known: [Known] { LetterCheck.known(all.map { ($0.note.letter, $0.entry.created) }) }

    /// Gives the card before and after, or nil when nothing changed.
    @discardableResult func change(_ e: Entry, now: Date = .now, _ f: (LetterNote) -> LetterNote) -> (was: LetterNote, now: LetterNote)? {
        guard e.modelContext != nil, !e.isDeleted, let was = e.letter, case var new = f(was), new != was else { return nil }
        var last = was.reminders.map(\.id).max() ?? 0
        new.reminders = LetterSteps.follow(new, Moment(now, .current), was: was.letter).map { var t = $0; if t.id == 0 { last += 1; t.id = last }; return t }
        e.letter = new
        let today = Day(now, .current), title = LetterSay.chat(was.letter, today), next = LetterSay.chat(new.letter, today)
        // A title that the person or a model gave stays.
        if new.doneOn == nil, e.chat?.title == title { e.chat?.title = next }
        if new.kept, let f = new.home.flatMap(store.folder) { f.letter(e.id, done: LetterSteps.did(new, now: now)) }
        try? store.context.save()
        if !store.temporary {
            let old = Set(was.reminders.map(\.id)), stay = Set(new.reminders.map(\.id))
            LetterBell.drop(e.id, Array(old.subtracting(stay)))
            PlannedNotices.soon()
            let fresh = new.reminders.filter { !old.contains($0.id) }
            if !fresh.isEmpty { Task { await ring(e, new.letter, fresh) } }
        }
        return (was, new)
    }
    private func ring(_ e: Entry, _ l: Letter, _ times: [LetterTime]) async {
        for t in times {
            await LetterBell.set(e.id, l, t)
            // The card may have changed in the meantime.
            if e.isDeleted || e.letter?.reminders.contains(t) != true { LetterBell.drop(e.id, [t.id]) }
        }
    }

    private func entry(_ id: UUID) -> Entry? { try? store.context.fetch(FetchDescriptor<Entry>(predicate: #Predicate { $0.id == id })).first }
    /// The card that a notice is about.
    func entry(of notice: String) -> Entry? { LetterBell.parts(notice).flatMap { entry($0.card) } }
    /// What the cards say themselves about the days of the folder `id`, so that it does not say them once more.
    func told(_ id: UUID) -> Set<String> { Set(all.filter { $0.note.kept && $0.note.home == id }.flatMap { LetterSteps.told($0.note) }) }
    /// **Done** on a notice.
    func done(_ notice: String) {
        guard let (card, id) = LetterBell.parts(notice), let e = entry(card) else { return }
        change(e) { $0.did(LetterSteps.ends($0, id), Day(.now, .current)) }
    }
    /// The notices of all cards that are still to come.
    func ahead(_ now: Date = .now) -> [Planned] { let at = Moment(now, .current); return all.flatMap { e, n in n.ahead(at).compactMap { LetterBell.planned(e.id, n.letter, $0) } } }
    /// After a backup was opened: iOS knows nothing of the reminders in it, and still has those of the chats that are gone.
    func remindAgain() async {
        await LetterBell.clear()
        for p in ahead() { await p.add() }
    }
}

/// The notices of letters. They come on the iPhone alone, and they can be read on a locked one, so they have no name and not what a letter is about.
enum LetterBell {
    nonisolated static let front = "letter:", kind = "letter", done = "done"
    private static var center: UNUserNotificationCenter { .current() }

    nonisolated static func name(_ card: UUID, _ id: Int) -> String { "\(front)\(card.uuidString):\(id)" }
    nonisolated static func parts(_ name: String) -> (card: UUID, id: Int)? {
        let p = name.split(separator: ":")
        guard name.hasPrefix(front), p.count == 3, let card = UUID(uuidString: String(p[1])), let id = Int(p[2]) else { return nil }
        return (card, id)
    }
    /// The button needs the iPhone unlocked.
    static var category: UNNotificationCategory {
        UNNotificationCategory(identifier: kind, actions: [UNNotificationAction(identifier: done, title: "Done", options: .authenticationRequired)], intentIdentifiers: [], hiddenPreviewsBodyPlaceholder: "A reminder")
    }
    static func content(_ l: Letter, _ t: LetterTime, _ at: Moment) -> UNMutableNotificationContent {
        let c = UNMutableNotificationContent()
        c.title = "Letter"; c.body = LetterSteps.notice(t.items.map { l.items[$0] }, at); c.sound = .default; c.categoryIdentifier = kind
        return c
    }
    static func planned(_ card: UUID, _ l: Letter, _ t: LetterTime) -> Planned? {
        guard let at = t.time else { return nil }
        var p = Planned(id: name(card, t.id), at: at.date(), content: content(l, t, at))
        #if DEBUG
        p.turn = t.id
        #endif
        return p
    }
    static func set(_ card: UUID, _ l: Letter, _ t: LetterTime) async { await planned(card, l, t)?.add() }
    static func drop(_ card: UUID, _ ids: [Int]) {
        let names = ids.map { name(card, $0) }
        center.removePendingNotificationRequests(withIdentifiers: names); center.removeDeliveredNotifications(withIdentifiers: names)
    }
    fileprivate static func clear() async {
        center.removePendingNotificationRequests(withIdentifiers: await center.pendingNotificationRequests().map(\.identifier).filter { $0.hasPrefix(front) })
    }
}
