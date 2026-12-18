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

    @discardableResult
    static func notifyIfNeeded(
        deals: [(deal: ShopDeal, watchTitle: String)],
        defaults: UserDefaults = .standard,
        now: Date = .now,
        zone: TimeZone = .current
    ) async -> Bool {
        guard !deals.isEmpty else { return false }
        let nowMoment = Moment(now, zone)
        let lastDay = defaults.string(forKey: noticeDayKey).flatMap(Day.init)
        let items = deals.map { DealNotice.Item(title: $0.watchTitle, foundAt: Moment($0.deal.at, zone)) }
        let plan = DealNotice.plan(deals: items, lastNoticeDay: lastDay, now: nowMoment)
        guard plan.send != .none else { return false }
        guard let settings = await Notices.center.settings(), settings.may else { return false }

        let firstDeal = deals.min { $0.deal.at < $1.deal.at }!.deal
        let named = settings.previews != .never
        let content = UNMutableNotificationContent()
        content.title = named ? plan.title : plan.lockedTitle
        content.body = NoticeText.plain(named ? plan.body : plan.lockedBody)
        content.sound = .default
        content.categoryIdentifier = kind

        let trigger: UNNotificationTrigger?
        let noticeDay: Day
        if plan.send == .at, let at = plan.at {
            let comps = Calendar.current.dateComponents(in: zone, from: at.date(zone))
            trigger = UNCalendarNotificationTrigger(
                dateMatching: DateComponents(year: comps.year, month: comps.month, day: comps.day, hour: comps.hour, minute: comps.minute),
                repeats: false
            )
            noticeDay = at.day
        } else {
            trigger = nil
            noticeDay = nowMoment.day
        }

        let req = UNNotificationRequest(identifier: "\(front)\(firstDeal.id.uuidString)", content: content, trigger: trigger)
        let ok = await Notices.center.add(req)
        if ok {
            defaults.set(noticeDay.iso, forKey: noticeDayKey)
        }
        return ok
    }
}
