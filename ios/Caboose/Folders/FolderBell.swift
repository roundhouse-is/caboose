import UserNotifications

/// The part of a folder's page that a notice leads to, by what it was about.
nonisolated struct FolderSpot: Equatable {
    enum Part: Hashable { case next, quiet, news, entry(Int), card(Int), ticket(String), bill(Int), pack, medicine(Int), order(Int) }
    /// What the about of a ticket begins with. Its id follows.
    static let ticket = "ticket:"
    /// What the about of a bill begins with. Its step follows, whose page shows it and asks whether it is paid.
    static let bill = "bill:"
    /// The packing list, a medicine of Your health, and the sheet that orders it.
    static let pack = "pack", medicine = "medicine:", order = "order:"
    let folder: UUID, part: Part
    init(folder: UUID, about: String) {
        self.folder = folder
        if about.hasPrefix(Self.ticket) { part = .ticket(String(about.dropFirst(Self.ticket.count))); return }
        if about.hasPrefix(Self.bill), let id = Int(about.dropFirst(Self.bill.count)) { part = .bill(id); return }
        if about == Self.pack { part = .pack; return }
        if about.hasPrefix(Self.medicine), let id = Int(about.dropFirst(Self.medicine.count)) { part = .medicine(id); return }
        if about.hasPrefix(Self.order), let id = Int(about.dropFirst(Self.order.count)) { part = .order(id); return }
        if let id = Self.entry(about) { part = .entry(id); return }
        part = about.hasPrefix("silence:") ? .quiet : about.hasPrefix("change:") ? .news : .next
    }
    /// The booking entry a notice names, from the about of a booking, moved booking or appointment.
    nonisolated static func entry(_ about: String) -> Int? {
        for prefix in ["booking:", "moved:", "appointment:"] where about.hasPrefix(prefix) {
            return Int(about.dropFirst(prefix.count).split(separator: ":").first ?? "")
        }
        return nil
    }
    /// The part of the page that shows what a notice names: its entry through the replacements to the one that holds now, and the next card
    /// when that folds it.
    nonisolated static func shown(_ part: Part, entries: [FolderEntry], card: MomentCard.Card?) -> Part {
        guard case .entry(var id) = part else { return part }
        let byId = Dictionary(entries.map { ($0.id, $0) }, uniquingKeysWith: { a, _ in a })
        var seen = Set<Int>()
        while let next = byId[id]?.replaced, byId[next] != nil, seen.insert(id).inserted { id = next }
        if let card, card.sources.contains(id) { return .card(card.entryId) }
        return .entry(id)
    }
}

/// The notices of folders, as iOS shows them.
enum FolderBell {
    nonisolated static let front = "folder:", done = "folder done", later = "folder later", close = "folder close", ordered = "folder ordered"
    nonisolated static let medicineCategory = "folder medicine", tripCategory = "folder trip", tripLaterCategory = "folder trip later"
    nonisolated private static let about = "about", step = "step", kinds = ["folder", "folder later", "folder news"], turn = "folder todo", turnBill = "folder todo bill", turnLater = "folder todo later"
    private static var center: any NoticeCenter { Notices.center }

    /// What iOS allows. A locked iPhone hides what a notice says, unless the person set it to show all. What it says of a medicine and of a parcel stands in a notice only where it is hidden.
    struct Leave {
        var may: Bool, named: Bool
        init(may: Bool, named: Bool) { self.may = may; self.named = named }
        init(_ s: NoticeSettings) { self.init(may: s.may, named: s.previews != .always) }
        /// Nothing may come when iOS did not say in time.
        static func now() async -> Leave { await center.settings().map(Leave.init) ?? Leave(may: false, named: false) }
    }

    /// A folder has one notice a day, so a new one takes the place of the last.
    nonisolated static func name(_ folder: UUID, _ day: Day) -> String { "\(front)\(folder.uuidString):\(day.iso)" }
    nonisolated static func folder(_ name: String) -> UUID? { name.hasPrefix(front) ? UUID(uuidString: String(name.dropFirst(front.count).prefix(36))) : nil }

    /// The buttons need the iPhone unlocked.
    static var categories: [UNNotificationCategory] {
        func button(_ id: String, _ title: String) -> UNNotificationAction { UNNotificationAction(identifier: id, title: title, options: .authenticationRequired) }
        let all = [button(done, "Done"), button(later, "Later"), button(close, "Close folder")]
        let med = UNNotificationCategory(identifier: medicineCategory, actions: [button(ordered, HealthWords.iOrdered), button(later, HealthWords.later)], intentIdentifiers: [], hiddenPreviewsBodyPlaceholder: HealthWords.reminderPlain)
        // The trip is not over when its notice comes: no Close folder beside it.
        let trip = [UNNotificationCategory(identifier: tripCategory, actions: [], intentIdentifiers: [], hiddenPreviewsBodyPlaceholder: "A reminder"), UNNotificationCategory(identifier: tripLaterCategory, actions: [button(later, "Later")], intentIdentifiers: [], hiddenPreviewsBodyPlaceholder: "A reminder")]
        // A thing to do is no reason to close its folder, and of several only Later is about all.
        // "Done" could mean that it was seen, and the bill is still to pay.
        let todo = [(turn, Array(all.prefix(2))), (turnBill, [button(done, "I paid it"), all[1]]), (turnLater, [all[1]])].map { UNNotificationCategory(identifier: $0.0, actions: $0.1, intentIdentifiers: [], hiddenPreviewsBodyPlaceholder: MorningNotice.lockedTitle) }
        return todo + trip + kinds.enumerated().map { n, kind in UNNotificationCategory(identifier: kind, actions: Array(all.suffix(n + 1)), intentIdentifiers: [], hiddenPreviewsBodyPlaceholder: "A reminder") } + [med]
    }
    /// What the person has to do leads with that, and what only changed leads with its folder. `moves`: it can still come later. `shut`: it is of Your health and the lock is on. A notice stays when the lock shuts, so it never says
    /// what is due, and nobody can say of it that it is done.
    static func content(_ folder: String, _ l: [Nudge], _ lines: [String], named: Bool, moves: Bool, quiet: Bool = false, shut: Bool = false) -> UNMutableNotificationContent {
        let c = UNMutableNotificationContent(), isMed = l.first?.kind == .medicine
        let step = shut ? nil : isMed ? l.first?.entry?.id : l.first?.step, lines = shut ? [HealthWords.shutNotice] : lines
        if isMed, !named {
            c.title = HealthWords.reminderTitle
            c.body = NoticeText.plain(HealthWords.reminderLockedBody)
            c.categoryIdentifier = shut ? (moves ? tripLaterCategory : tripCategory) : medicineCategory
        } else if leads(l), !shut {
            c.title = lines.first ?? ""
            c.body = NoticeText.plain(MorningNotice.body(MailText.header(folder), Array(lines.dropFirst()), 0))
            c.categoryIdentifier = lines.count > 1 || step == nil ? turnLater : isMed ? medicineCategory : l.first?.bill == true ? turnBill : turn
        } else {
            c.title = MailText.header(folder)
            c.body = NoticeText.plain(lines.joined(separator: "\n"))
            c.categoryIdentifier = shut || l.first?.kind == .trip ? (moves ? tripLaterCategory : tripCategory) : kinds[!moves ? 0 : step == nil ? 1 : 2]
        }
        let question = l.first.flatMap { n in n.question || n.kind == .turn && n.bill ? n.entry.map { [FolderSpot.bill + "\($0.id)"] } : nil } ?? []
        c.userInfo = [about: question + l.map(\.about)].merging(step.map { [Self.step: $0] } ?? [:]) { a, _ in a }
        if quiet { c.interruptionLevel = .passive } else { c.sound = .default }
        return c
    }
    /// The notice leads with something to do.
    static func leads(_ l: [Nudge]) -> Bool { l.first?.kind == .turn || l.first?.kind == .medicine }
    /// What a button of the notice with `info` is about.
    nonisolated static func read(_ info: [AnyHashable: Any]) -> (about: [String], step: Int?) { (info[about] as? [String] ?? [], info[step] as? Int) }

    /// False when iOS did not take it, or did not say so in time.
    static func post(_ id: String, _ c: UNMutableNotificationContent) async -> Bool { await center.add(UNNotificationRequest(identifier: id, content: c, trigger: nil)) }
    /// Takes away what is shown of the folders that are not in `keep`.
    static func clear(but keep: Set<UUID> = []) async {
        center.drop(shown: (await center.shown() ?? []).filter { folder($0).map { !keep.contains($0) } ?? false })
    }
    static func clear(_ id: UUID) async {
        center.drop(shown: (await center.shown() ?? []).filter { folder($0) == id })
    }
    /// A folder that is closed, deleted or silent says nothing any more.
    static func tidy() async { if let keep = Router.speaking { await clear(but: keep) } }
}
