import Foundation
import UserNotifications

/// Gathers same-day morning reminders into a single notice while keeping timed notices separate.
enum MorningBell {
    nonisolated static let front = "morning:"
    nonisolated static let kind = "morning"

    nonisolated static func name(_ day: Day) -> String { "\(front)\(day.iso)" }

    static var category: UNNotificationCategory {
        UNNotificationCategory(
            identifier: kind,
            actions: [],
            intentIdentifiers: [],
            hiddenPreviewsBodyPlaceholder: MorningNotice.lockedTitle
        )
    }

    nonisolated struct SourceItem: Sendable {
        let planned: Planned
        let label: String
        let overdue: Bool
        let ownTime: Bool
        /// See `MorningCandidate.health`.
        var health = ""
    }

    static func wrap(_ p: Planned, label: String, overdue: Bool = false, health: String = "", zone: TimeZone = .current) -> SourceItem {
        let comp = Calendar.current.dateComponents(in: zone, from: p.at)
        let isMorning = comp.hour == 9 && comp.minute == 0
        return SourceItem(planned: p, label: label, overdue: overdue, ownTime: !isMorning, health: health)
    }

    static func gather(_ items: [SourceItem], named: Bool, zone: TimeZone = .current) -> [Planned] {
        var byDay: [Day: [SourceItem]] = [:]
        var order: [Day] = []
        for item in items {
            let day = Day(item.planned.at, zone)
            if byDay[day] == nil { order.append(day) }
            byDay[day, default: []].append(item)
        }

        var out: [Planned] = []
        for day in order {
            guard let group = byDay[day] else { continue }
            let candidates = group.map { item in
                MorningCandidate(
                    id: item.planned.id,
                    label: item.label,
                    at: Moment(item.planned.at, zone),
                    overdue: item.overdue,
                    ownTime: item.ownTime,
                    health: item.health
                )
            }
            let plan = MorningNotice.plan(candidates, today: day)
            if let gathered = plan.gathered {
                let c = UNMutableNotificationContent()
                c.title = named ? gathered.title : gathered.lockedTitle
                c.body = NoticeText.plain(named ? gathered.body : gathered.lockedBody)
                c.sound = .default
                c.categoryIdentifier = kind
                out.append(Planned(id: name(day), at: gathered.at.date(zone), content: c))
                let sepIds = Set(plan.separate.map(\.id))
                out.append(contentsOf: group.filter { sepIds.contains($0.planned.id) }.map(\.planned))
            } else {
                out.append(contentsOf: group.map(\.planned))
            }
        }
        return out
    }
}
