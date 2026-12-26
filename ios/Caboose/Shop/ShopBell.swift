import Foundation
import UserNotifications

/// Delivers at most one deal notice per day via `Notices.center`, keeping details off the locked screen.
enum ShopBell {
    nonisolated static let front = "shopdeal:"
    nonisolated static let kind = "shop_deal"
    nonisolated static let noticeDayKey = "shop.noticeDay"

    static var category: UNNotificationCategory {
        UNNotificationCategory(
            identifier: kind,
            actions: [],
            intentIdentifiers: [],
            hiddenPreviewsBodyPlaceholder: DealNotice.lockedTitle
        )
    }

    static func dealId(from identifier: String) -> UUID? {
        guard identifier.hasPrefix(front) else { return nil }
        return UUID(uuidString: String(identifier.dropFirst(front.count)))
    }

    /// Tells of all `told` in one notice, the biggest drop by name. False when nothing went out.
    @discardableResult
    static func notifyIfNeeded(_ told: [(deal: ShopDeal, told: WatchRules.Told)], defaults: UserDefaults = .standard, now: Date = .now, zone: TimeZone = .current) async -> Bool {
        let here = Moment(now, zone)
        guard let big = WatchRules.biggest(told, { $0.told }), let at = DealNotice.at(lastNoticeDay: defaults.string(forKey: noticeDayKey).flatMap(Day.init), now: here) else { return false }
        guard let settings = await Notices.center.settings(), settings.may else { return false }

        let named = settings.previews != .never, words = WatchRules.notice(told.map(\.told))
        let content = UNMutableNotificationContent()
        content.title = named ? NoticeText.plain(words.title) : DealNotice.lockedTitle
        content.body = NoticeText.plain(named ? words.body : DealNotice.lockedBody)
        content.sound = .default
        content.categoryIdentifier = kind

        var trigger: UNNotificationTrigger?
        if at != here {
            let c = Calendar.current.dateComponents(in: zone, from: at.date(zone))
            trigger = UNCalendarNotificationTrigger(dateMatching: DateComponents(year: c.year, month: c.month, day: c.day, hour: c.hour, minute: c.minute), repeats: false)
        }
        let ok = await Notices.center.add(UNNotificationRequest(identifier: "\(front)\(big.deal.id.uuidString)", content: content, trigger: trigger))
        if ok { defaults.set(at.day.iso, forKey: noticeDayKey) }
        return ok
    }
}
