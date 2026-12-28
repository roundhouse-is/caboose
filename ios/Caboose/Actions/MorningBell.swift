import Foundation
import UserNotifications

/// The one notice of the morning for what would cost something if it waited longer, led by the most urgent thing. iOS shows it without Caboose,
/// so each day is planned ahead with its own words. Timed reminders keep their own notices. See docs/architecture/scheduling.md.
enum MorningBell {
    nonisolated static let front = "morning:"
    nonisolated static let kind = "morning"
    nonisolated static let done = "morning done", later = "morning later"
    /// What the notice shows, each thing with the day it ends or blank. Later moves all of it.
    nonisolated private static let items = "items"

    nonisolated static func name(_ day: Day, evening: Bool = false) -> String { "\(front)\(day.iso)\(evening ? "@18" : "")" }

    /// What the person can say of the one thing of a notice, by how its id begins. Of several only Later is about all.
    nonisolated private static let buttons = [("letter:", "Done"), ("shop:carrier:", "Done"), ("bill:", "I paid it"), ("shop:return:", "Keeping it")]
    nonisolated static func button(_ id: String) -> String? { buttons.first { id.hasPrefix($0.0) }?.1 }
    nonisolated private static func category(_ button: String?) -> String { button.map { "\(kind) \($0.lowercased())" } ?? kind }
    /// The buttons need the iPhone unlocked.
    static var categories: [UNNotificationCategory] {
        ([nil] + Set(buttons.map(\.1)).sorted()).map { b in
            UNNotificationCategory(
                identifier: category(b),
                actions: (b.map { [($0, done)] } ?? []).map { UNNotificationAction(identifier: $0.1, title: $0.0, options: .authenticationRequired) } + [UNNotificationAction(identifier: later, title: "Later", options: .authenticationRequired)],
                intentIdentifiers: [],
                hiddenPreviewsBodyPlaceholder: MorningNotice.lockedTitle
            )
        }
    }

    /// One thing of a notice, in words that stand alone, see `MorningCandidate`.
    nonisolated struct Line: Equatable, Sendable {
        var id = ""
        let label: String
        var place = "", day: Day? = nil
    }

    nonisolated struct SourceItem: Sendable {
        let planned: Planned
        /// A notice of a folder or a letter can be about several things.
        let lines: [Line]
        let ownTime: Bool
        /// It was moved to the evening.
        var evening = false
        /// A folder says it itself when nothing else rings, see `MorningCandidate.own`.
        var own = false
        /// See `MorningCandidate.health`.
        var health = ""
    }

    static func wrap(_ p: Planned, lines: [Line], evening: Bool = false, own: Bool = false, health: String = "", zone: TimeZone = .current) -> SourceItem {
        SourceItem(planned: p, lines: lines, ownTime: !evening && Moment(p.at, zone).minute != MorningNotice.morning, evening: evening, own: own, health: health)
    }
    /// A thing that has no notice of its own to fall back to.
    static func item(_ id: String, _ at: Moment, _ line: Line, evening: Bool = false, health: String = "", zone: TimeZone = .current) -> SourceItem {
        wrap(Planned(id: id, at: at.date(zone), content: UNMutableNotificationContent()), lines: [line], evening: evening, health: health, zone: zone)
    }

    /// `waits`: what is there on a day and does not ring.
    static func gather(_ all: [SourceItem], waits: (Day) -> [MorningCandidate] = { _ in [] }, zone: TimeZone = .current) -> [Planned] {
        struct When: Hashable { let day: Day, evening: Bool }
        var out = all.filter(\.ownTime).map(\.planned)
        #if DEBUG
        let own = Set(out.map(\.id))
        #endif
        for (when, group) in all.filter({ !$0.ownTime }).grouped(by: { When(day: Day($0.planned.at, zone), evening: $0.evening) }) {
            let rings = group.flatMap { i in i.lines.map { MorningCandidate(id: $0.id, label: $0.label, place: $0.place, day: $0.day, evening: i.evening, own: i.own, health: i.health) } }
            let ids = Set(rings.map(\.id))
            let plan = MorningNotice.plan(rings + (when.evening ? [] : waits(when.day).filter { !ids.contains($0.id) }), today: when.day, evening: when.evening)
            guard let g = plan.gathered else {
                out += group.map(\.planned).map { p in
                    if p.leads, let more = MorningNotice.waiting(plan.waits) { p.content.body += "\n\(more)" }
                    return p
                }
                continue
            }
            let one = g.items.count == 1 ? g.items.first : nil
            let c = content(g.title, g.body, one.flatMap { $0.health.isEmpty ? $0.id : nil }, g.items.reduce(into: [:]) { $0[$1.id] = $1.day?.iso ?? "" })
            // One thing leads to itself, several to Your turn.
            var p = Planned(id: one == nil ? name(when.day, evening: when.evening) : group[0].planned.id, at: Moment(when.day, when.evening ? MorningNotice.evening : MorningNotice.morning).date(zone), content: c)
            p.stands = group.map(\.planned.id)
            #if DEBUG
            p.turn = group.map(\.planned.turn).max() ?? 0
            #endif
            out.append(p)
        }
        #if DEBUG
        // In a test each morning has its turn, else the notices of two mornings come at once.
        for (n, i) in out.indices.filter({ out[$0].turn > 0 && !own.contains(out[$0].id) }).sorted(by: { out[$0].at < out[$1].at }).enumerated() { out[i].turn = n + 1 }
        #endif
        return out
    }
    /// `one`: the id of the only thing, whose button it has.
    static func content(_ title: String, _ body: String, _ one: String?, _ shown: [String: String]) -> UNMutableNotificationContent {
        let c = UNMutableNotificationContent()
        c.title = title
        c.body = NoticeText.plain(body)
        c.sound = .default
        c.categoryIdentifier = category(one.flatMap(button))
        c.userInfo = [items: shown]
        return c
    }
    /// What the notice with `info` shows.
    nonisolated static func read(_ info: [AnyHashable: Any]) -> [String: String] { info[items] as? [String: String] ?? [:] }
}
