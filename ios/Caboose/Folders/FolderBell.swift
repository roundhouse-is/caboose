import UserNotifications

/// The part of a folder's page that a notice leads to, by what it was about.
nonisolated struct FolderSpot: Equatable {
    enum Part: Hashable { case next, quiet, news }
    let folder: UUID, part: Part
    init(folder: UUID, about: String) { self.folder = folder; part = about.hasPrefix("silence:") ? .quiet : about.hasPrefix("change:") ? .news : .next }
}

/// The notices of folders, as iOS shows them.
enum FolderBell {
    nonisolated static let front = "folder:", done = "folder done", later = "folder later", close = "folder close"
    nonisolated private static let about = "about", step = "step", kinds = ["folder", "folder later", "folder turn"]
    private static var center: UNUserNotificationCenter { .current() }

    /// What iOS allows. Its name and what is due stand in a notice only where a locked iPhone hides them.
    struct Leave {
        var may: Bool, named: Bool
        init(may: Bool, named: Bool) { self.may = may; self.named = named }
        init(_ s: UNNotificationSettings) { self.init(may: s.authorizationStatus == .authorized, named: s.showPreviewsSetting != .always) }
        static func now() async -> Leave { Leave(await center.notificationSettings()) }
    }

    /// A folder has one notice a day, so a new one takes the place of the last.
    nonisolated static func name(_ folder: UUID, _ day: Day) -> String { "\(front)\(folder.uuidString):\(day.iso)" }
    nonisolated static func folder(_ name: String) -> UUID? { name.hasPrefix(front) ? UUID(uuidString: String(name.dropFirst(front.count).prefix(36))) : nil }

    /// The buttons need the iPhone unlocked.
    static var categories: [UNNotificationCategory] {
        func button(_ id: String, _ title: String) -> UNNotificationAction { UNNotificationAction(identifier: id, title: title, options: .authenticationRequired) }
        let all = [button(done, "Done"), button(later, "Later"), button(close, "Close folder")]
        return kinds.enumerated().map { n, kind in UNNotificationCategory(identifier: kind, actions: Array(all.suffix(n + 1)), intentIdentifiers: [], hiddenPreviewsBodyPlaceholder: "A reminder") }
    }
    /// `moves`: it can still come tomorrow.
    static func content(_ folder: String, _ l: [Nudge], _ lines: [String], plain: [String], named: Bool, moves: Bool, quiet: Bool = false) -> UNMutableNotificationContent {
        let c = UNMutableNotificationContent(), step = l.first?.step
        c.title = named ? MailText.header(folder) : "Folder"; c.body = NoticeText.plain((named ? lines : plain).joined(separator: "\n"))
        c.categoryIdentifier = kinds[!moves ? 0 : step == nil ? 1 : 2]
        c.userInfo = [about: l.map(\.about)].merging(step.map { [Self.step: $0] } ?? [:]) { a, _ in a }
        if quiet { c.interruptionLevel = .passive } else { c.sound = .default }
        return c
    }
    /// What a button of the notice with `info` is about.
    nonisolated static func read(_ info: [AnyHashable: Any]) -> (about: [String], step: Int?) { (info[about] as? [String] ?? [], info[step] as? Int) }

    static func post(_ id: String, _ c: UNMutableNotificationContent) async { try? await center.add(UNNotificationRequest(identifier: id, content: c, trigger: nil)) }
    /// Takes away what is shown of the folders that are not in `keep`.
    static func clear(but keep: Set<UUID> = []) async {
        center.removeDeliveredNotifications(withIdentifiers: await center.deliveredNotifications().map(\.request.identifier).filter { folder($0).map { !keep.contains($0) } ?? false })
    }
    static func clear(_ id: UUID) async {
        center.removeDeliveredNotifications(withIdentifiers: await center.deliveredNotifications().map(\.request.identifier).filter { folder($0) == id })
    }
    /// A folder that is closed, deleted or silent says nothing any more.
    static func tidy() async { if let keep = Router.speaking { await clear(but: keep) } }
}
