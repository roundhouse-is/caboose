import Foundation
import UserNotifications

/// Notification delivery, MorningNotice/digest dedup, lock-screen redaction, and dueDay reminders
/// for standing watches. Shares the 64-notice `PlannedNotices` ceiling with runs, bills, letters, and folders.
enum WatchBell {
    nonisolated static let front = "watch:"
    nonisolated static let digestFront = "watchdigest:"
    nonisolated static let dueFront = "watchdue:"
    nonisolated static let stillFront = "watchstill:"
    nonisolated static let kind = "standing_watch"
    nonisolated static let saidKeysDefaultsKey = "watch.saidKeys"
    nonisolated static let dueRemindersDefaultsKey = "watch.dueReminders"
    nonisolated static let stillNotifiedDefaultsKey = "watch.stillNotified"

    private nonisolated struct SaidStore: Codable {
        var day: String
        var keys: [String]
    }

    nonisolated struct DueReminder: Codable, Equatable, Sendable {
        var eventId: String
        var watchId: String
        var day: String
        var title: String
    }

    static var category: UNNotificationCategory {
        UNNotificationCategory(
            identifier: kind,
            actions: [],
            intentIdentifiers: [],
            hiddenPreviewsBodyPlaceholder: StandingWatchRules.lockedNoticeBody
        )
    }

    nonisolated static func watchId(from identifier: String) -> UUID? {
        for prefix in [front, dueFront, stillFront] where identifier.hasPrefix(prefix) {
            let tail = identifier.dropFirst(prefix.count).split(separator: ":").first
            return tail.flatMap { UUID(uuidString: String($0)) }
        }
        return nil
    }

    nonisolated static func isWatchNotice(_ identifier: String) -> Bool {
        identifier.hasPrefix(front) || identifier.hasPrefix(digestFront) || identifier.hasPrefix(dueFront) || identifier.hasPrefix(stillFront)
    }

    // MARK: MorningNotice / digest deduplication keys

    static func saidKeys(today: Day, defaults: UserDefaults = .standard) -> Set<String> {
        guard let data = defaults.data(forKey: saidKeysDefaultsKey),
              let saved = try? JSONDecoder().decode(SaidStore.self, from: data),
              saved.day == today.iso else {
            return []
        }
        return Set(saved.keys)
    }

    static func markSaid(_ keys: Set<String>, today: Day, defaults: UserDefaults = .standard) {
        guard !keys.isEmpty else { return }
        let merged = saidKeys(today: today, defaults: defaults).union(keys)
        if let encoded = try? JSONEncoder().encode(SaidStore(day: today.iso, keys: Array(merged).sorted())) {
            defaults.set(encoded, forKey: saidKeysDefaultsKey)
        }
    }

    // MARK: 1-tap dueDay reminders

    static func dueReminders(defaults: UserDefaults = .standard) -> [DueReminder] {
        guard let data = defaults.data(forKey: dueRemindersDefaultsKey),
              let rows = try? JSONDecoder().decode([DueReminder].self, from: data) else {
            return []
        }
        return rows
    }

    static func setDueReminder(_ reminder: DueReminder, defaults: UserDefaults = .standard) {
        var rows = dueReminders(defaults: defaults).filter { $0.eventId != reminder.eventId }
        rows.append(reminder)
        if let encoded = try? JSONEncoder().encode(rows) {
            defaults.set(encoded, forKey: dueRemindersDefaultsKey)
        }
        PlannedNotices.soon()
    }

    static func removeDueReminder(eventId: String, defaults: UserDefaults = .standard) {
        let rows = dueReminders(defaults: defaults).filter { $0.eventId != eventId }
        if let encoded = try? JSONEncoder().encode(rows) {
            defaults.set(encoded, forKey: dueRemindersDefaultsKey)
        }
        PlannedNotices.soon()
    }

    // MARK: WatchStill check-in dedup (once per window)

    static func wasCheckInNotified(_ windowKey: String, defaults: UserDefaults = .standard) -> Bool {
        let keys = defaults.stringArray(forKey: stillNotifiedDefaultsKey) ?? []
        return keys.contains(windowKey)
    }

    static func markCheckInNotified(_ windowKey: String, defaults: UserDefaults = .standard) {
        var keys = defaults.stringArray(forKey: stillNotifiedDefaultsKey) ?? []
        guard !keys.contains(windowKey) else { return }
        keys.append(windowKey)
        if keys.count > 200 { keys = Array(keys.suffix(200)) }
        defaults.set(keys, forKey: stillNotifiedDefaultsKey)
    }

    /// Delivers a calm `CHECK IN` notice for an open-ended watch (3m quiet / 6m old) once per window.
    /// Respects global pause, `notifyMode == .essential` (silent for `.quiet` and `.actionOnly`),
    /// quiet hours (22:00-07:00), and locked/health redaction.
    @MainActor
    @discardableResult
    static func deliverCheckIn(
        desk: WatchDesk,
        defaults: UserDefaults = .standard,
        now: Date = .now,
        zone: TimeZone = .current
    ) async -> Bool {
        guard !desk.allPaused else { return false }
        let today = Day(now, zone)
        let hour = Moment(now, zone).minute / 60
        guard !StandingWatchRules.isQuietHours(hour: hour) else { return false }
        guard let checkIn = desk.dueCheckIn(today: today, zone: zone),
              let watch = desk.watch(checkIn.watchId),
              watch.notifyMode == .essential else {
            return false
        }
        guard !wasCheckInNotified(checkIn.windowKey, defaults: defaults),
              !saidKeys(today: today, defaults: defaults).contains(checkIn.morningKey) else {
            return false
        }
        guard let settings = await Notices.center.settings(), settings.may else {
            return false
        }
        let hideDetails = settings.previews == .never || desk.healthLocked(watch)
        let c = redactedContent(
            title: hideDetails ? StandingWatchRules.lockedNoticeTitle : checkIn.title,
            body: hideDetails ? StandingWatchRules.lockedNoticeBody : checkIn.message,
            userInfo: ["watchId": watch.id.uuidString, "checkIn": checkIn.windowKey]
        )
        let req = UNNotificationRequest(identifier: "\(stillFront)\(watch.id.uuidString):\(checkIn.why)", content: c, trigger: nil)
        guard await Notices.center.add(req) else { return false }
        markCheckInNotified(checkIn.windowKey, defaults: defaults)
        markSaid([checkIn.morningKey], today: today, defaults: defaults)
        PlannedNotices.soon()
        return true
    }

    // MARK: Generic redacted notice content (locked screen names nothing)

    /// Every watch notice hides names, sites, and quotes on locked screens.
    static func redactedContent(title: String = StandingWatchRules.lockedNoticeTitle, body: String = StandingWatchRules.lockedNoticeBody, userInfo: [AnyHashable: Any] = [:]) -> UNMutableNotificationContent {
        let c = UNMutableNotificationContent()
        c.title = NoticeText.plain(title)
        c.body = NoticeText.plain(body)
        c.sound = .default
        c.categoryIdentifier = kind
        c.userInfo = userInfo
        return c
    }

    /// Delivers immediate ACTION/BLOCKED/FAILED/ENDED notices outside quiet hours and at most one
    /// daily digest for unsaid FYI updates. Records `morningKey` in `saidKeys` so neither the digest
    /// nor the 09:00 `MorningNotice` repeats the same event.
    @MainActor
    @discardableResult
    static func deliver(
        _ events: [WatchNoticeEvent] = [],
        desk: WatchDesk,
        defaults: UserDefaults = .standard,
        now: Date = .now,
        zone: TimeZone = .current
    ) async -> (sentImmediate: Int, sentDigest: Int, markedKeys: Set<String>) {
        // Merge unnotified persisted events so items held during quiet hours flush on the next check.
        var byEventId: [UUID: WatchNoticeEvent] = [:]
        var orderedIds: [UUID] = []
        for ev in desk.app.store.allWatchEvents where ev.notifiedAt == nil && !ev.dismissed && ev.level != .baseline {
            guard let watch = desk.watch(ev.watchId) else { continue }
            byEventId[ev.id] = WatchNoticeEvent(
                watchId: watch.id,
                eventId: ev.id,
                level: ev.level,
                title: ev.title,
                morningKey: ev.morningKey,
                policy: watch.notifyMode,
                dueDay: ev.dueDay,
                lockedTitle: StandingWatchRules.lockedNoticeTitle,
                lockedBody: StandingWatchRules.lockedNoticeBody
            )
            orderedIds.append(ev.id)
        }
        for ev in events where ev.level != .baseline {
            if byEventId[ev.eventId] == nil {
                guard desk.app.store.watchEvent(ev.eventId)?.notifiedAt == nil else { continue }
                byEventId[ev.eventId] = ev
                orderedIds.append(ev.eventId)
            }
        }
        let merged = orderedIds.compactMap { byEventId[$0] }
        guard !merged.isEmpty else { return (0, 0, []) }

        // Keep chat-linked threads updated with dedicated WATCH UPDATE cards even during quiet hours or when notices are off.
        for item in merged {
            guard let watch = desk.watch(item.watchId),
                  let chatId = watch.chatId,
                  let linkedChat = desk.app.store.chat(chatId.uuidString),
                  let ev = desk.app.store.watchEvent(item.eventId) else { continue }
            desk.seedUpdateCardIfMissing(ev, watch: watch, into: linkedChat)
        }

        let today = Day(now, zone)
        let hour = Moment(now, zone).minute / 60
        let pending = merged.map { ev in
            StandingWatchRules.PendingNotice(
                id: ev.eventId,
                watchId: ev.watchId,
                level: ev.level,
                title: ev.title,
                morningKey: ev.morningKey,
                policy: ev.policy,
                eventDayBypass: false,
                notifiedAt: desk.app.store.watchEvent(ev.eventId)?.notifiedAt
            )
        }
        let digestDay = defaults.string(forKey: WatchDesk.digestDayKey) ?? ""
        let plan = StandingWatchRules.planNotifications(
            events: pending,
            today: today,
            hour: hour,
            alreadySaidKeys: saidKeys(today: today, defaults: defaults),
            digestDay: digestDay
        )
        guard !plan.immediate.isEmpty || !plan.digest.isEmpty else {
            return (0, 0, [])
        }
        guard let settings = await Notices.center.settings(), settings.may else {
            return (0, 0, [])
        }

        let lockedAll = settings.previews == .never
        var sentImmediate = 0
        var sentDigest = 0
        var notifiedIds: [UUID] = []
        var reallySaid = Set<String>()

        for item in plan.immediate {
            let watch = desk.watch(item.watchId)
            let hideDetails = lockedAll || watch.map { desk.healthLocked($0) } == true
            // Even when unlocked, preview-hidden lock screens always see `hiddenPreviewsBodyPlaceholder`
            // from `WatchBell.category`. When previews are off or watch inherits health lock, body stays redacted too.
            let bodyText = hideDetails ? StandingWatchRules.lockedNoticeBody : (item.title.isEmpty ? StandingWatchRules.lockedNoticeBody : item.title)
            let titleText = hideDetails ? StandingWatchRules.lockedNoticeTitle : (watch?.title ?? StandingWatchRules.lockedNoticeTitle)
            let c = redactedContent(
                title: titleText,
                body: bodyText,
                userInfo: ["watchId": item.watchId.uuidString, "eventId": item.id.uuidString]
            )
            let req = UNNotificationRequest(identifier: "\(front)\(item.watchId.uuidString):\(item.id.uuidString)", content: c, trigger: nil)
            if await Notices.center.add(req) {
                sentImmediate += 1
                notifiedIds.append(item.id)
                if !item.morningKey.isEmpty { reallySaid.insert(item.morningKey) }
            }
        }

        if !plan.digest.isEmpty {
            let digestTitle = lockedAll ? StandingWatchRules.lockedNoticeTitle : "Your watches"
            let digestBody: String
            if lockedAll {
                digestBody = StandingWatchRules.lockedNoticeBody
            } else if plan.digest.count == 1, let only = plan.digest.first {
                let isHealth = desk.watch(only.watchId).map { desk.healthLocked($0) } == true
                digestBody = isHealth ? StandingWatchRules.lockedNoticeBody : only.title
            } else {
                digestBody = "\(plan.digest.count) new updates from your watches."
            }
            let c = redactedContent(title: digestTitle, body: digestBody, userInfo: ["digest": today.iso])
            let req = UNNotificationRequest(identifier: "\(digestFront)\(today.iso)", content: c, trigger: nil)
            if await Notices.center.add(req) {
                sentDigest = plan.digest.count
                for item in plan.digest {
                    notifiedIds.append(item.id)
                    if !item.morningKey.isEmpty { reallySaid.insert(item.morningKey) }
                }
                if let d = plan.digestDayToSave {
                    defaults.set(d, forKey: WatchDesk.digestDayKey)
                }
            }
        }

        if !reallySaid.isEmpty {
            markSaid(reallySaid, today: today, defaults: defaults)
        }
        if !notifiedIds.isEmpty {
            desk.markNotified(notifiedIds, at: now)
        }
        if !reallySaid.isEmpty || !notifiedIds.isEmpty {
            PlannedNotices.soon()
        }
        return (sentImmediate, sentDigest, reallySaid)
    }

    /// Scheduled `dueDay` reminders for `PlannedNotices` (respecting the 64-notice ceiling).
    @MainActor
    static func plannedDueReminders(
        defaults: UserDefaults = .standard,
        now: Date = .now,
        zone: TimeZone = .current
    ) -> [Planned] {
        let moment = Moment(now, zone)
        return dueReminders(defaults: defaults).compactMap { r in
            guard let day = Day(r.day) else { return nil }
            let at = Moment(day, MorningNotice.morning)
            guard at > moment else { return nil }
            // Keep locked-screen redaction consistent across every watch notice.
            let c = redactedContent(
                title: StandingWatchRules.lockedNoticeTitle,
                body: StandingWatchRules.lockedNoticeBody,
                userInfo: ["watchId": r.watchId, "eventId": r.eventId]
            )
            return Planned(id: "\(dueFront)\(r.watchId):\(r.eventId)", at: at.date(zone), content: c)
        }
    }
}
