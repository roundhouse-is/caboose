import UserNotifications

/// A notice that iOS shows at its time, whether Caboose runs or not.
struct Planned {
    let id: String, at: Date, content: UNMutableNotificationContent
    /// Set for one that comes at its moment, also in another time zone.
    var zone: TimeZone?
    /// What it is about, each thing in words for the gathered notice of the morning.
    var lines: [MorningBell.Line] = []
    /// It leads with something to do, so how many things can wait is its last line.
    var leads = false
    /// The person moved it to the evening, see `MorningNotice.later`.
    var evening = false
    /// The names of the notices whose place it takes.
    var stands: [String] = []
    #if DEBUG
    /// After how many times `CABOOSE_NOTICE_SECONDS` it comes in a test. 0 for one that keeps its time.
    var turn = 0
    private static var tried: Set<String> = []
    #endif

    /// The parts of a date and not a moment, so that 07:00 stays 07:00 in another time zone.
    private var trigger: UNNotificationTrigger {
        #if DEBUG
        if let s = Debug.notice, turn > 0 { return UNTimeIntervalNotificationTrigger(timeInterval: s * Double(turn), repeats: false) }
        #endif
        var parts = Calendar.current.dateComponents([.year, .month, .day, .hour, .minute, .second], from: at)
        if let zone { var c = Calendar(identifier: .gregorian); c.timeZone = zone; parts = c.dateComponents([.year, .month, .day, .hour, .minute, .second], from: at); parts.timeZone = zone }
        return UNCalendarNotificationTrigger(dateMatching: parts, repeats: false)
    }
    /// False when iOS does not take it.
    @discardableResult func add() async -> Bool {
        #if DEBUG
        // In a test it has come before its time is over, and must not come again.
        if Debug.notice != nil, turn > 0, !Self.tried.insert("\(id) \(content.body)").inserted { return true }
        #endif
        return await Notices.center.add(request)
    }
    var request: UNNotificationRequest { UNNotificationRequest(identifier: id, content: content, trigger: trigger) }
    fileprivate func same(_ r: UNNotificationRequest) -> Bool {
        let c = r.content
        guard c.title == content.title, c.body == content.body, c.categoryIdentifier == content.categoryIdentifier, c.threadIdentifier == content.threadIdentifier, c.summaryArgument == content.summaryArgument else { return false }
        // The buttons of such a notice act on what it carries.
        if AheadBell.mine(id) || content.categoryIdentifier.hasPrefix(MorningBell.kind), !(c.userInfo as NSDictionary).isEqual(to: content.userInfo) || (c.sound == nil) != (content.sound == nil) { return false }
        return (r.trigger as? UNCalendarNotificationTrigger)?.nextTriggerDate().map { abs($0.timeIntervalSince(at)) < 1 } ?? true
    }
}

/// All notices of the app that wait for their time. iOS keeps 64 of them and lets go of the others without a word, so the timetable, the
/// letters, the bills and the folders share that room here, and the nearest ones get it. The rest are planned when there is room again, which
/// is looked at whenever the app opens, something changes, or iOS starts the timetable.
enum PlannedNotices {
    nonisolated static let most = 64
    private static var center: any NoticeCenter { Notices.center }
    private static var last: Task<Void, Never>?, wait: Task<Void, Never>?

    /// The names of the nearest of `all`, when others already take up `taken` places.
    nonisolated static func nearest(_ all: [(id: String, at: Date)], taken: Int) -> Set<String> {
        Set(all.sorted { ($0.at, $0.id) < ($1.at, $1.id) }.prefix(max(0, most - taken)).map(\.id))
    }

    /// Brings what iOS has in line with what there is to say now, by the clock of the folders.
    static func fit(now: Date? = nil) async {
        let now = now ?? Router.now, before = last, task = Task { await before?.value; await once(now: now) }
        last = task
        await task.value
    }
    /// The same once the work at hand is done, so several changes in a row plan once. It also tells iOS when Caboose wants to be started.
    static func soon() {
        guard wait == nil else { return }
        wait = Task { wait = nil; Router.timetable?.plan() }
    }
    private static func once(now: Date) async {
        // What iOS has not said in time is looked at again at the next change.
        guard let settings = await center.settings() else { return }
        let moments = await Router.stand(FolderBell.Leave(settings), now: now)
        guard let all = Router.notices(FolderBell.Leave(settings), moments, now: now), let there = await center.pending() else { return }
        let unreadGifts = !(Router.shop?.giftEventsRead ?? false)
        let mine = there.filter { r in
            let prefixes = [RunBell.front, BillBell.front, LetterBell.front, FolderBell.front, AheadBell.front, MorningBell.front, ParcelBell.front, WatchBell.front, WatchBell.digestFront, WatchBell.dueFront, "shopreturn:", "shoprow:"]
            guard prefixes.contains(where: { r.identifier.hasPrefix($0) }) else { return false }
            // Until the gift calendar is read, its planned notices are left as they are.
            return !(unreadGifts && r.identifier.hasPrefix("shoprow:shop:gift:"))
        }
        // A place alert has no time and keeps its place.
        let pick = nearest(all.map { ($0.id, $0.at) }, taken: there.count - mine.count)
        let said = pick.union(all.filter { pick.contains($0.id) }.flatMap(\.stands))
        center.drop(pending: mine.map(\.identifier).filter { !pick.contains($0) })
        for n in all where pick.contains(n.id) && !mine.contains(where: { $0.identifier == n.id && n.same($0) }) { await n.add() }
        if let shop = Router.shop, shop.giftEventsRead {
            if settings.may { shop.rememberRowFirst(shop.rowFirstChosen.filter { said.contains("shoprow:\($0.key):\($0.value.iso)") }) }
            shop.forgetRowFirst(except: Set(shop.rowFirstChosen.keys))
        }
        Router.planned(said)
        await FolderBell.tidy()
    }
}
