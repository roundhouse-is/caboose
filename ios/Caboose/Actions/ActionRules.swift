import Foundation

nonisolated enum ActionKind: String, CaseIterable, Sendable {
    case approval
    case run
    case folderStep = "folder_step"
    case folderReply = "folder_reply"
    case folderDecide = "folder_decide"
    case folderSilence = "folder_silence"
    case letterStep = "letter_step"
    case bill
    case reminder
    case mailReminder = "mail_reminder"
    case replyDraft = "reply_draft"
    case parcelToday = "parcel_today"
    case returnDay = "return_day"
    case deal
    case orderLate = "order_late"
    case orderMissing = "order_missing"
    case carrierAsk = "carrier_asks"
    case watchStill = "watch_still"
    case subscriptionCancel = "subscription_cancel"
    case gift
    /// A parcel that waits at a shop or a locker, see `Parcel`.
    case pickup
    case watchAction = "watch_action"
    case watchBlocked = "watch_blocked"
    case watchFailed = "watch_failed"
    case watchCheckIn = "watch_check_in"
}

nonisolated enum ActionGroup: String, CaseIterable, Sendable {
    case ok
    case overdue
    case today
    case tomorrow
    case later
    case noday
    case look

    var title: String {
        switch self {
        case .ok: "Waiting for you"
        case .overdue: "Overdue"
        case .today: "Today"
        case .tomorrow: "Tomorrow"
        case .later: "Later"
        case .noday: "No day"
        case .look: "To look at"
        }
    }
}

nonisolated enum ActionTarget: Equatable, Sendable {
    case chatGate(gateId: UUID, chatId: UUID?, temporary: Bool)
    case runStop(number: Int, chatId: UUID?)
    case folderStep(folderId: UUID, entryId: Int)
    /// A birthday of Your people, on `day`.
    case birthday(folderId: UUID, entryId: Int, day: String)
    case folderReply(folderId: UUID, entryId: Int)
    case folderDecide(folderId: UUID, entryId: Int)
    case folderSilence(folderId: UUID, about: String)
    case letterStep(entryId: UUID, itemIndex: Int, folderId: UUID?)
    case billPay(entryId: UUID)
    case healthMedicine(folderId: UUID, entryId: Int, stage: String)
    case replyDraft(draftId: String, chatId: UUID?)
    case shopParcel(folderId: UUID, trackUrl: String)
    case shopReturn(folderId: UUID, returnUrl: String)
    case shopDeal(watchId: UUID, dealId: UUID)
    case shopOrderMail(folderId: UUID, kind: String)
    case shopCarrierAsk(folderId: UUID, actId: Int, trackUrl: String)
    case shopStill(watchId: UUID)
    case subscriptionCancel(folderId: UUID, entryId: Int, cancelBy: String)
    case billCase(folderId: UUID, stepId: Int)
    case shopGift(GiftTarget)
    /// `last`: it is the last day.
    case pickup(id: String, last: Bool = false, unsure: Bool = false)
    case standingWatch(watchId: UUID, eventId: UUID?, url: String)
    case plain(id: String)
    case none
}

nonisolated struct ActionInput: Sendable {
    let id: String
    let kind: ActionKind
    let title: String
    let fromKind: String
    let fromName: String
    let at: Int64
    var dueDay: Day? = nil
    var dueMinute: Int? = nil
    var folderId: String = ""
    var folderName: String = ""
    var snoozedUntil: Day? = nil
    var excluded: Bool = false
    var primaryButton: String = ""
    var detail: String = ""
    var target: ActionTarget = .none
    var gateSummary: String = ""
    var gateTool: String = ""
    /// The chat of the question is under the lock, which is shut. Then the row names neither the chat nor what would be done.
    var locked: Bool = false
    /// The name of the health folder that it is of, itself or by its chat. While the lock is shut Chats says no more than that.
    var health: String = ""
    /// The paper it stands on. Nil when that is not known, and then it is no other row's twin.
    var page: ActionPage? = nil
    /// The same letter, scanned in a chat, asks for the same thing. It has no row of its own, and Done ends both.
    var twin: ActionTarget? = nil
}

/// The `text` of a paper, and the sentence of it that asks.
nonisolated struct ActionPage: Sendable {
    let quote: String, text: String
    /// Every number of the page tells one letter from another, such as that of an invoice. The sentence is what two readings of one letter share.
    func same(_ o: ActionPage) -> Bool {
        let a = Self.plain(text), q = Self.plain(quote)
        return !a.isEmpty && (a == Self.plain(o.text) || Self.numbers(text) == Self.numbers(o.text) && !q.isEmpty && q == Self.plain(o.quote))
    }
    private static func plain(_ s: String) -> String { s.lowercased().filter { $0.isLetter || $0.isNumber } }
    private static func numbers(_ s: String) -> Set<Substring> { Set(s.split { !("0"..."9").contains($0) }.filter { $0.count >= 4 }) }
}

nonisolated struct ActionRow: Identifiable, Sendable {
    let id: String
    let kind: ActionKind
    let group: ActionGroup
    let title: String
    let whenText: String
    let fromText: String
    let overdue: Bool
    let button: String
    let menu: [String]
    let input: ActionInput
    var detail: String = ""
}

nonisolated struct ActionSection: Identifiable, Sendable {
    let group: ActionGroup
    let rows: [ActionRow]
    var id: String { group.rawValue }
}

nonisolated struct ActionBoard: Sendable {
    let sections: [ActionSection]
    let count: Int
    let overdueCount: Int
    var rows: [ActionRow] { sections.flatMap(\.rows) }
    var empty: Bool { sections.isEmpty }
    static let none = ActionBoard(sections: [], count: 0, overdueCount: 0)
}

nonisolated struct TurnCounts: Equatable, Sendable {
    let count: Int
    let overdue: Int
    let headerText: String?
    let seeAllText: String?
    let timetableCount: Int
}

nonisolated struct MorningCandidate: Identifiable, Sendable {
    let id: String
    /// What to do with its day, as a title: "Send the signed form today".
    let label: String
    /// Its folder or who it is from.
    var place = ""
    /// The day it ends. Nil when it has none.
    var day: Day? = nil
    /// False for what costs nothing when it waits: it stands under Your turn and never rings.
    var rings = true
    var ownTime = false
    var done: Bool = false
    var snoozedUntil: Day? = nil
    /// The person moved it to this evening, see `MorningNotice.later`. It then speaks beside the one notice of the day.
    var evening = false
    /// It is of a folder, which says it in a notice of its own when nothing else rings.
    var own = false
    /// The name of its health folder while the lock is on, or blank. The notice then says no more than that something is there.
    var health = ""
    /// What it is about when several candidates are one thing for the person, or blank when it is one by itself.
    var thing = ""
}

nonisolated struct MorningGathered: Sendable {
    let title: String
    let body: String
    /// The one line under the title while the notice is closed.
    let closed: String
    let count: Int
    let lockedTitle: String
    let lockedBody: String
    let items: [MorningCandidate]
}

/// `waits`: how many things can wait, which is the last line of whatever notice rings.
nonisolated struct MorningPlan: Sendable {
    let gathered: MorningGathered?
    let separate: [MorningCandidate]
    var waits = 0
}

/// Pure rules for Your turn, morning notice gathering, and count-only widget text. Tested against actions.json.
nonisolated enum ActionRules {
    private static let shortWeekdays = ["Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun"]
    private static let shortMonths = ["Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"]

    static func dayText(_ d: Day) -> String {
        "\(shortWeekdays[d.weekday - 1]) \(d.day) \(shortMonths[d.month - 1])"
    }

    static func timeText(_ minute: Int) -> String {
        String(format: "%02d:%02d", minute / 60, minute % 60)
    }

    static func parseMinute(_ hhmm: String) -> Int? {
        let p = hhmm.split(separator: ":")
        guard p.count >= 2, let h = Int(p[0]), let m = Int(p[1]), (0..<24).contains(h), (0..<60).contains(m) else { return nil }
        return h * 60 + m
    }

    private struct Asks: Hashable { let title: String, day: Day? }
    private static func asks(_ i: ActionInput) -> Asks { Asks(title: i.title.trimmingCharacters(in: .whitespaces).lowercased(), day: i.dueDay) }

    /// Fills in `page` from `pages`, by the ids of the rows, only where a letter and a folder ask for the same thing: it reads files.
    static func paged(_ all: [ActionInput], _ pages: [String: () -> ActionPage]) -> [ActionInput] {
        let had = all.filter { pages[$0.id] != nil }, both = Set(had.filter { $0.kind == .letterStep }.map(asks)).intersection(had.filter { $0.kind != .letterStep }.map(asks))
        return all.map { i in
            guard both.contains(asks(i)), let page = pages[i.id] else { return i }
            var i = i; i.page = page(); return i
        }
    }

    /// One row for a letter that was scanned in a chat and then put into a folder, where it was read again: the folder's, when both say the
    /// same words for the same day and stand on one `ActionPage`. Two letters can ask for the same thing on one day, and Done must not end both.
    /// A letter that is kept in a folder from its card is told by `folderId`.
    private static func paired(_ inputs: [ActionInput]) -> [ActionInput] {
        var letters = inputs.filter { !$0.excluded && $0.kind == .letterStep && $0.folderId.isEmpty && $0.dueDay != nil && $0.page != nil }, gone = Set<String>()
        let out = inputs.map { i -> ActionInput in
            guard !i.excluded, i.kind == .folderStep || i.kind == .folderReply, let page = i.page, let n = letters.firstIndex(where: { asks($0) == asks(i) && page.same($0.page!) }) else { return i }
            let letter = letters.remove(at: n); gone.insert(letter.id)
            var i = i; i.twin = letter.target; return i
        }
        return out.filter { !gone.contains($0.id) }
    }

    /// `later`: with what the person put off.
    static func build(_ all: [ActionInput], today: Day, later: Bool = false) -> ActionBoard {
        let inputs = paired(all)
        let letterFolders = Set(inputs.filter { !$0.excluded && $0.kind == .letterStep && !$0.folderId.isEmpty }.map(\.folderId))

        let active = inputs.filter { item in
            if item.excluded { return false }
            if !later, let s = item.snoozedUntil, s > today { return false }
            if (item.kind == .folderStep || item.kind == .folderReply), !item.folderId.isEmpty, !item.id.contains(":med:"), letterFolders.contains(item.folderId) { return false }
            if (item.kind == .reminder || item.kind == .mailReminder), let d = item.dueDay, d > today { return false }
            return true
        }

        let classified = active.map { item -> ActionRow in
            let g = groupOf(item, today: today)
            var menu = menuFor(item.kind)
            if item.kind == .parcelToday, case .shopParcel(_, let url) = item.target, url.isEmpty {
                menu.removeAll { $0 == "Track" }
            }
            var button = !item.primaryButton.isEmpty ? item.primaryButton : item.kind == .bill && (g == .overdue || g == .today) ? "Pay" : defaultButton(item.kind)
            if item.kind == .carrierAsk, case .shopCarrierAsk(_, _, let url) = item.target, url.isEmpty {
                menu.removeAll { $0 == "Track" }
                if item.primaryButton.isEmpty { button = "Done" }
            }
            if item.kind == .orderMissing { menu.removeAll { $0 == "Done" } }
            if case .birthday = item.target { menu = ["Open the folder"] }
            if case .shopGift(let t) = item.target { menu = [GiftStop.of(occasion: t.occasion, title: t.title).menu] }
            if item.kind == .watchAction || item.kind == .watchBlocked, case .standingWatch(_, _, let url) = item.target, url.isEmpty {
                button = "Open watch"
            }
            let title: String
            switch item.kind {
            case .folderSilence: title = FolderRemind.askTitle(item.fromName)
            case .mailReminder: title = FolderRemind.mailAskTitle(item.title)
            default: title = item.title
            }
            let detail = item.kind == .folderSilence ? FolderRemind.newsLine(quiet: item.title, folder: item.folderName) : item.detail
            return ActionRow(
                id: item.id,
                kind: item.kind,
                group: g,
                title: title,
                whenText: whenLabel(item, group: g),
                fromText: fromLabel(item),
                overdue: g == .overdue,
                button: button,
                menu: menu,
                input: item,
                detail: detail
            )
        }

        let byGroup = Dictionary(grouping: classified, by: \.group)
        let sections = ActionGroup.allCases.compactMap { g -> ActionSection? in
            let rows = sortGroup(g, byGroup[g] ?? [])
            return rows.isEmpty ? nil : ActionSection(group: g, rows: rows)
        }

        let count = sections
            .filter { $0.group == .ok || $0.group == .overdue || $0.group == .today }
            .flatMap(\.rows)
            .filter { r in
                if case .pickup(_, let last, _) = r.input.target { return last }
                return r.kind != .parcelToday
            }
            .count
        let overdueCount = byGroup[.overdue]?.count ?? 0
        return ActionBoard(sections: sections, count: count, overdueCount: overdueCount)
    }

    private static func groupOf(_ item: ActionInput, today: Day) -> ActionGroup {
        if item.kind == .approval || item.kind == .run { return .ok }
        if item.kind == .watchStill || item.kind == .watchCheckIn { return .look }
        if item.kind == .watchAction { return item.dueDay.map { $0 < today ? .overdue : .today } ?? .today }
        if item.kind == .watchBlocked || item.kind == .watchFailed { return .today }
        if item.kind == .orderMissing { return .today }
        if item.kind == .replyDraft || item.kind == .parcelToday || item.kind == .deal { return .today }
        // A parcel lies under Today for as long as it waits, and never as overdue.
        if case .pickup(_, _, let unsure) = item.target { return unsure ? .look : .today }
        guard let d = item.dueDay else { return .noday }
        if d < today { return .overdue }
        if d == today { return .today }
        if d == today.plus(days: 1) { return .tomorrow }
        return .later
    }

    private static func sortGroup(_ group: ActionGroup, _ rows: [ActionRow]) -> [ActionRow] {
        switch group {
        case .ok, .noday, .look:
            return rows.sorted { ($0.input.at, $0.id) < ($1.input.at, $1.id) }
        case .overdue, .today, .tomorrow, .later:
            return rows.sorted { a, b in
                let ad = a.input.dueDay?.iso ?? "9999-99-99", bd = b.input.dueDay?.iso ?? "9999-99-99"
                let am = a.input.dueMinute ?? Int.max, bm = b.input.dueMinute ?? Int.max
                return (ad, am, a.input.at, a.id) < (bd, bm, b.input.at, b.id)
            }
        }
    }

    static func whenLabel(_ item: ActionInput, group: ActionGroup) -> String {
        if item.kind == .approval { return "" }
        // A birthday row has its day in the title; the end-of-year row shows it here.
        if item.kind == .gift, case .shopGift(let t) = item.target, t.occasion != GiftWord.christmas { return "" }
        if item.kind == .run { return item.dueMinute.map { "Run at \(timeText($0))" } ?? "" }
        if item.kind == .replyDraft { return item.dueMinute.map { "Today \(timeText($0))" } ?? "Today" }
        if group == .overdue, let d = item.dueDay { return "Was due \(dayText(d))" }
        if group == .today { return item.dueMinute.map { "Today \(timeText($0))" } ?? "Today" }
        if group == .tomorrow { return item.dueMinute.map { "Tomorrow \(timeText($0))" } ?? "Tomorrow" }
        if group == .later, let d = item.dueDay { return "By \(dayText(d))" + (item.dueMinute.map { " \(timeText($0))" } ?? "") }
        if item.kind == .folderDecide { return "You decide" }
        return ""
    }

    static func fromLabel(_ item: ActionInput) -> String {
        if item.kind == .folderSilence { return "" }
        // The title already says it is a gift and for whom.
        if item.kind == .gift { return "" }
        if item.kind == .pickup { return item.fromName }
        if item.kind == .letterStep, !item.folderName.isEmpty { return "Letter from \(item.fromName) (\(item.folderName))" }
        if item.kind == .reminder { return "Reminder" }
        if item.kind == .run { return "Timetable" }
        if item.fromKind == "Mail", !item.fromName.isEmpty { return "Mail from \(item.fromName)" }
        if item.fromKind == "Letter", !item.fromName.isEmpty { return "Letter from \(item.fromName)" }
        if item.fromKind == "Folder", !item.fromName.isEmpty { return item.fromName }
        if !item.fromName.isEmpty { return "\(item.fromKind) \(item.fromName)" }
        return item.fromKind
    }

    static func defaultButton(_ kind: ActionKind) -> String {
        switch kind {
        case .approval: "Allow once"
        case .run: "Go on"
        case .folderStep, .letterStep, .reminder: "Done"
        case .folderReply: "Reply"
        case .bill, .folderDecide: "Open"
        case .mailReminder, .folderSilence: FolderRemind.mailButton(ready: false)
        case .replyDraft: "Open"
        case .parcelToday: "I have it"
        case .returnDay: "Keeping it"
        case .deal: "Look"
        case .orderLate, .orderMissing: "Write the mail"
        case .carrierAsk: "Track"
        case .watchStill: "Keep watching"
        case .subscriptionCancel: "Write to cancel"
        case .gift: "Gift ideas"
        case .pickup: "Picked up"
        case .watchAction, .watchBlocked: "Open page"
        case .watchFailed: "Check now"
        case .watchCheckIn: "Keep watching"
        }
    }

    /// The second button beside the main one, for a parcel that came without a mail.
    static func secondButton(_ kind: ActionKind) -> String? {
        switch kind {
        case .orderLate, .orderMissing: "I have it"
        case .watchStill, .watchCheckIn: "Stop watching"
        case .watchAction: "Done"
        case .subscriptionCancel: "Keep it"
        case .gift: "No gift this year"
        default: nil
        }
    }

    static func menuFor(_ kind: ActionKind) -> [String] {
        switch kind {
        case .approval: ["Open the chat"]
        case .run: ["Open the run"]
        case .folderStep: ["Later", "Open the folder"]
        case .folderReply: ["Done", "Later", "Open the folder"]
        case .letterStep: ["Later", "Open the letter"]
        case .bill, .mailReminder: ["Done", "Later"]
        case .folderSilence: [FolderRemind.notNeeded, "Later"]
        case .reminder: ["Later"]
        case .folderDecide: []
        case .replyDraft: ["Dismiss"]
        case .parcelToday: ["Track"]
        case .returnDay: ["Return it"]
        case .deal: ["Later"]
        case .orderLate: ["Later"]
        case .orderMissing: ["Done"]
        case .carrierAsk: ["Done"]
        case .watchStill: ["Stop watching"]
        case .subscriptionCancel: ["Open the folder"]
        case .gift: []
        case .pickup: ["Picked up", "Not my parcel", "Open mail"]
        case .watchAction: ["Done", "Open watch"]
        case .watchBlocked, .watchFailed: ["Open watch", "Stop watching"]
        case .watchCheckIn: ["Open watch", "Stop watching"]
        }
    }

    static func lockedText(_ kind: ActionKind) -> String? {
        switch kind {
        case .parcelToday: "A parcel today"
        case .returnDay: "A day to return something"
        case .deal: "A deal from your watches"
        case .orderLate, .orderMissing: "An order to ask about"
        case .carrierAsk: "A parcel needs you"
        case .watchStill: "A watch to look at"
        case .subscriptionCancel: "A subscription to cancel"
        case .gift: "A gift to think about"
        case .pickup: "A parcel to pick up"
        case .watchAction, .watchBlocked, .watchFailed, .watchCheckIn: "An update from your watches"
        default: nil
        }
    }

    static func widgetLine(count: Int, overdue: Int) -> String {
        TurnBadge.line(count: count, overdue: overdue)
    }
    /// The line over an empty chat, saying what its count counts.
    static func turnLine(count: Int, overdue: Int) -> String {
        "Your turn: \(count) for today" + (overdue > 0 ? ", \(overdue) overdue" : "")
    }

    static func turnCounts(_ board: ActionBoard, limit: Int) -> TurnCounts {
        let header: String? = board.count > 0
            ? "\(board.count) for today" + (board.overdueCount > 0 ? ", \(board.overdueCount) overdue" : "")
            : nil
        let seeAll: String? = board.rows.count > limit ? "See all" : nil
        return TurnCounts(count: board.count, overdue: board.overdueCount, headerText: header, seeAllText: seeAll, timetableCount: board.count)
    }

    /// Whether the groups get headings under Your turn. A lone Later group would stand as a second heading with nothing between, and its rows carry their days.
    static func groupHeadings(_ board: ActionBoard) -> Bool {
        board.sections.count != 1 || board.sections[0].group != .later
    }

    static func displayWhen(_ row: ActionRow, grouped: Bool = true) -> String {
        guard grouped else { return row.whenText }
        switch row.group {
        case .today:
            if row.whenText == "Today" { return "" }
            if row.whenText.hasPrefix("Today ") { return String(row.whenText.dropFirst("Today ".count)) }
            return row.whenText
        case .tomorrow:
            if row.whenText == "Tomorrow" { return "" }
            if row.whenText.hasPrefix("Tomorrow ") { return String(row.whenText.dropFirst("Tomorrow ".count)) }
            return row.whenText
        case .ok, .overdue, .later, .noday, .look:
            return row.whenText
        }
    }

    static func rowSpoken(_ row: ActionRow) -> String {
        var parts: [String] = []
        let whenShown = displayWhen(row, grouped: true)
        if row.overdue {
            parts.append("Overdue since \(whenShown.replacingOccurrences(of: "Was due ", with: "")).")
        } else if !whenShown.isEmpty {
            parts.append("\(whenShown).")
        }
        let end = row.title.hasSuffix(".") || row.title.hasSuffix("?") ? "" : "."
        parts.append("\(row.title)\(end)")
        let second = row.detail.isEmpty ? row.fromText : row.detail
        if !second.isEmpty { parts.append(second.hasSuffix(".") || second.hasSuffix("?") ? second : "\(second).") }
        if !row.button.isEmpty { parts.append("\(row.button).") }
        return parts.joined(separator: " ")
    }
}

/// What a notice says of a thing. There it stands without its row, so it says what to do and until when. The same words on both phones, see
/// morningWords in actions.json.
nonisolated enum MorningWords {
    private static func line(_ words: String) -> String { words.split(whereSeparator: \.isWhitespace).joined(separator: " ") }
    private static func bare(_ words: String) -> String { var l = line(words); while l.hasSuffix(".") { l.removeLast() }; return l }

    /// "today", "tomorrow", "yesterday" or `on` with the date.
    static func day(_ d: Day, _ today: Day, on: String = "on ") -> String {
        switch today.days(to: d) {
        case 0: "today"
        case 1: "tomorrow"
        case -1: "yesterday"
        default: on + (d.year == today.year || d > today && d < today.plus(months: 6) ? d.short : d.long)
        }
    }
    /// `words` on one line, and `place` where they belong.
    static func placed(_ words: String, _ place: String) -> String { place.isBlank ? line(words) : "\(bare(words)) · \(place.trimmingCharacters(in: .whitespacesAndNewlines))" }

    /// What to do and its last day.
    static func step(_ words: String, _ by: Day, _ today: Day) -> String {
        let what = bare(words).isEmpty ? "A letter to look at" : bare(words)
        return by == today ? "\(what) today" : by < today ? "\(what), was due \(day(by, today))" : "\(what) by \(day(by, today, on: ""))"
    }
    /// A bill with who it is to, the sum and the day. One that is `medical` is not named.
    static func bill(_ from: String, _ sum: String, _ by: Day?, _ today: Day, medical: Bool = false) -> String {
        if medical { return "A bill" + (by.map { " \($0 < today ? "was" : "is") due \(day($0, today))" } ?? "") }
        return [line(from).isEmpty ? "A bill" : line(from), sum, by.map { "\($0 < today ? "was " : "")due \(day($0, today))" } ?? ""].filter { !$0.isEmpty }.joined(separator: ", ")
    }
    /// The question about a bill of which nobody knows whether it is the one that was paid. It never says that it is owed.
    static func paid(_ from: String, _ sum: String, _ by: Day?, _ today: Day, medical: Bool = false) -> String {
        medical ? "Is this bill paid?" + (by.map { " It \($0 < today ? "was" : "is") due \(day($0, today))" } ?? "") : "\(bill(from, sum, by, today)). Is it paid?"
    }
    static func returns(_ item: String, _ last: Day, _ today: Day) -> String { "Last day to return: \(line(item))" + (last == today ? "" : ", \(day(last, today))") }
    /// The `title` of a cancel row, as said on the last days.
    static func cancel(_ title: String, _ by: Day, _ today: Day) -> String {
        guard by <= today.plus(days: 1), let at = title.range(of: " by ", options: .backwards) else { return title }
        return "\(title[..<at.lowerBound]) \(by == today ? "today" : "by \(day(by, today))"), if you want to"
    }
}

nonisolated enum MorningNotice {
    static let lockedTitle = "Reminder"
    static let lockedBody = "Unlock to read it"
    /// Minutes of the day.
    static let morning = 9 * 60, evening = 18 * 60

    /// When Later brings back a thing that ends on `day`: what ends today comes the same evening, all else tomorrow morning.
    static func later(_ day: Day?, _ now: Moment) -> Moment { day == now.day && now.minute < evening ? Moment(now.day, evening) : Moment(now.day.plus(days: 1), morning) }

    /// Said once Later is tapped.
    static func moved(_ day: Day?, _ now: Moment) -> String { later(day, now).day == now.day ? "Moved to this evening" : "Moved to tomorrow" }

    /// The line that says how many things can wait, or nil.
    static func waiting(_ n: Int) -> String? { n > 0 ? "\(n) more can wait" : nil }
    /// The text under the title: its `place`, then the `others`, then how many can wait.
    static func body(_ place: String, _ others: [String], _ waits: Int) -> String {
        ((place.isBlank ? [] : [place]) + others.map { "- \($0)" } + (waiting(waits).map { [$0] } ?? [])).joined(separator: "\n")
    }
    /// The one line of the closed notice: its `place`, and how many `others` there are, by the days they end.
    static func closed(_ place: String, _ others: [Day?], _ today: Day) -> String {
        guard !others.isEmpty else { return place }
        let more = "\(others.count) more" + (others.allSatisfy { $0.map { $0 <= today } == true } ? " for today" : others.allSatisfy { $0 == today.plus(days: 1) } ? " for tomorrow" : "")
        return place.isBlank ? more : "\(place), and \(more)"
    }

    /// One notice for the `candidates`: the most urgent thing that rings is the title, and what else is late or close stands under it. It is nil
    /// when nothing rings, and when the one thing there is has a folder that speaks for it. `evening`: the notice of the day has come, so only
    /// what was moved to the evening counts.
    static func plan(_ candidates: [MorningCandidate], today: Day, evening: Bool = false) -> MorningPlan {
        func rank(_ c: MorningCandidate) -> Int { c.day.map { $0 > today.plus(days: 1) ? rest : $0 < today ? 0 : $0 == today ? 1 : 2 } ?? rest }
        func sorted<T>(_ l: [T], _ key: (T) -> Int) -> [T] { l.enumerated().sorted { (key($0.element), $0.offset) < (key($1.element), $1.offset) }.map(\.element) }
        let active = candidates.filter { !$0.done && ($0.snoozedUntil == nil || $0.snoozedUntil! <= today) }
        let timed = active.filter(\.ownTime)
        // All of one health folder is one line, which does not say what it is.
        let things = active.filter { !$0.ownTime && (!evening || $0.evening) }.grouped { !$0.health.isEmpty ? "health:\($0.health)" : !$0.thing.isEmpty ? "thing:\($0.thing)" : "id:\($0.id)" }
            .map { sorted($0.all) { ($0.rings ? 0 : 10) + rank($0) } }
        let named = things.filter { $0[0].rings || rank($0[0]) < rest }, waits = things.count - named.count
        guard let first = sorted(named.indices.filter { named[$0][0].rings }, { rank(named[$0][0]) }).first else { return MorningPlan(gathered: nil, separate: timed, waits: things.count) }
        let lead = named[first], all = [lead] + sorted(named.indices.filter { $0 != first }.map { named[$0] }) { rank($0[0]) }
        if all.count == 1, lead[0].own { return MorningPlan(gathered: nil, separate: active.filter { c in c.ownTime || lead.contains { $0.id == c.id } }, waits: waits) }
        struct Line: Hashable { let label: String, place: String }
        let lines = all.map { $0[0] }.grouped { $0.health.isEmpty ? Line(label: $0.label, place: $0.place) : Line(label: "\($0.health): \(FolderShelfRules.oneToday)", place: "") }
        func many(_ n: Int, _ words: String) -> String { n > 1 ? "\(n) × \(words)" : words }
        let others = lines.dropFirst()
        return MorningPlan(
            gathered: MorningGathered(
                title: many(lines[0].all.count, lines[0].key.label),
                body: body(lines[0].key.place, others.map { many($0.all.count, MorningWords.placed($0.key.label, $0.key.place)) }, waits),
                closed: closed(lines[0].key.place, others.flatMap(\.all).map(\.day), today),
                count: all.count,
                lockedTitle: lockedTitle,
                lockedBody: lockedBody,
                items: all.flatMap { $0 }
            ),
            separate: timed,
            waits: waits
        )
    }
    /// What is late comes first, then what ends today, then tomorrow, then the rest.
    private static let rest = 3
}
