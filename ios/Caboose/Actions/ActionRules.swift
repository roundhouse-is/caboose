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
    case shopGift(GiftTarget)
    /// `last`: it is the last day.
    case pickup(id: String, last: Bool = false, unsure: Bool = false)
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

/// How soon a thing of the morning is lost, the soonest first.
nonisolated enum MorningRank: String, CaseIterable, Sendable { case late, day, ask, offer }

nonisolated struct MorningCandidate: Identifiable, Sendable {
    let id: String
    let label: String
    let at: Moment
    let overdue: Bool
    let ownTime: Bool
    var done: Bool = false
    var snoozedUntil: Day? = nil
    /// The name of its health folder while the lock is on, or blank. The notice then says no more than that something is there.
    var health = ""
    var rank = MorningRank.day
    /// What it is about when several candidates are one thing for the person, or blank when it is one by itself.
    var thing = ""
}

nonisolated struct MorningGathered: Sendable {
    let title: String
    let body: String
    let at: Moment
    let count: Int
    let lockedTitle: String
    let lockedBody: String
    let items: [MorningCandidate]
}

nonisolated struct MorningPlan: Sendable {
    let gathered: MorningGathered?
    let separate: [MorningCandidate]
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

    static func build(_ all: [ActionInput], today: Day) -> ActionBoard {
        let inputs = paired(all)
        let letterFolders = Set(inputs.filter { !$0.excluded && $0.kind == .letterStep && !$0.folderId.isEmpty }.map(\.folderId))

        let active = inputs.filter { item in
            if item.excluded { return false }
            if let s = item.snoozedUntil, s > today { return false }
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
        if item.kind == .watchStill { return .look }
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
        }
    }

    /// The second button beside the main one, for a parcel that came without a mail.
    static func secondButton(_ kind: ActionKind) -> String? {
        switch kind {
        case .orderLate, .orderMissing: "I have it"
        case .watchStill: "Stop watching"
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

/// What the morning notice says of a thing. There it stands without its row, so it says who, what and where.
nonisolated enum MorningWords {
    /// `words` on one line, and `place` where they belong.
    static func placed(_ words: String, _ place: String) -> String {
        var line = words.split(whereSeparator: \.isWhitespace).joined(separator: " ")
        if place.isBlank { return line }
        while line.hasSuffix(".") { line.removeLast() }
        return "\(line) · \(place.trimmingCharacters(in: .whitespacesAndNewlines))"
    }
    /// The wait of a `folder` for `who`, who last wrote on the day `since`. Without a look into the mailbox nobody can say that nothing came.
    static func news(_ who: String?, since: String?, folder: String, ready: Bool, looked: Bool) -> String {
        let wait = (since.map { "nothing \(looked ? "" : "seen ")since \($0)" } ?? "no answer yet") + (ready ? ", a mail is ready" : "")
        return placed("\(FolderRemind.askTitle(who)) (\(wait))", who?.isBlank == false ? "" : folder)
    }
    /// What to do about an order, with what was ordered. A `folder` of one is named "Shop: thing".
    static func order(_ title: String, _ folder: String) -> String { placed(title, folder.range(of: ": ").map { String(folder[$0.upperBound...]) } ?? folder) }
    static func letter(_ words: String, _ sender: String) -> String { placed(words.isBlank ? "A letter to look at" : words, sender) }
    static func bill(_ payee: String?) -> String { payee.map { $0.isBlank ? "" : placed("Pay \($0)", "") }.flatMap { $0.isEmpty ? nil : $0 } ?? "Pay a bill" }
}

nonisolated enum MorningNotice {
    static let lockedTitle = "Reminder"
    static let lockedBody = "Unlock to read it"

    static func plan(_ candidates: [MorningCandidate], today: Day) -> MorningPlan {
        let active = candidates.filter { !$0.done && ($0.snoozedUntil == nil || $0.snoozedUntil! <= today) }
        let timed = active.filter(\.ownTime)
        let morning = active.filter { !$0.ownTime }
        // All of one health folder is one line, which does not say what it is.
        var seen = Set<String>()
        let said = MorningRank.allCases.flatMap { rank in morning.filter { ($0.overdue ? .late : $0.rank) == rank } }
            .filter { seen.insert(!$0.health.isEmpty ? "health:\($0.health)" : !$0.thing.isEmpty ? "thing:\($0.thing)" : "id:\($0.id)").inserted }
        guard said.count >= 2, let earliest = morning.map(\.at).min() else {
            return MorningPlan(gathered: nil, separate: active)
        }
        let body = said.map { !$0.health.isEmpty ? "\($0.health): \(FolderShelfRules.oneToday)" : $0.overdue ? "\($0.label), overdue" : $0.label }
            .grouped { $0 }.map { $0.all.count > 1 ? "- \($0.all.count) × \($0.key)" : "- \($0.key)" }.joined(separator: "\n")
        let gathered = MorningGathered(
            title: "\(said.count) things for you",
            body: body,
            at: earliest,
            count: said.count,
            lockedTitle: lockedTitle,
            lockedBody: lockedBody,
            items: morning,
        )
        return MorningPlan(gathered: gathered, separate: timed)
    }
}
