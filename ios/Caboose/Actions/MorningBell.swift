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

    /// One thing of a notice, in words that stand alone.
    nonisolated struct Line: Equatable, Sendable {
        let label: String
        var rank = MorningRank.day, overdue = false
        /// See `MorningCandidate.thing`. It counts within one notice.
        var thing = ""
    }

    nonisolated struct SourceItem: Sendable {
        let planned: Planned
        /// A notice of a folder or a letter can be about several things.
        let lines: [Line]
        let ownTime: Bool
        /// See `MorningCandidate.health`.
        var health = ""
    }

    static func wrap(_ p: Planned, label: String, rank: MorningRank = .day, overdue: Bool = false, health: String = "", zone: TimeZone = .current) -> SourceItem {
        wrap(p, lines: [Line(label: label, rank: rank, overdue: overdue)], health: health, zone: zone)
    }
    static func wrap(_ p: Planned, lines: [Line], health: String = "", zone: TimeZone = .current) -> SourceItem {
        let comp = Calendar.current.dateComponents(in: zone, from: p.at)
        let isMorning = comp.hour == 9 && comp.minute == 0
        return SourceItem(planned: p, lines: lines, ownTime: !isMorning, health: health)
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
            // One notice alone keeps its own title and buttons, whatever it is about.
            guard group.count(where: { !$0.ownTime }) > 1 else { out.append(contentsOf: group.map(\.planned)); continue }
            let candidates = group.flatMap { item in
                item.lines.enumerated().map { n, line in
                    MorningCandidate(
                        id: n == 0 ? item.planned.id : "\(item.planned.id)#\(n)",
                        label: line.label,
                        at: Moment(item.planned.at, zone),
                        overdue: line.overdue,
                        ownTime: item.ownTime,
                        health: item.health,
                        rank: line.rank,
                        thing: line.thing.isEmpty ? "" : "\(item.planned.id):\(line.thing)"
                    )
                }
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
