import Foundation

/// The card of what `calendar_read` found: the entries of a day or of several, or the one booking that was asked for.
nonisolated enum DayCard {
    /// `moments` as the result names them, and `shown` the events behind those of the calendar. `whole`: every source was read. `more`: events
    /// that the result leaves out. `shut`: the folders about health while the lock is on. What comes from them is saved as an appointment
    /// without its words, also when they are open now: the card stays in the chat.
    static func of(_ moments: [Moments.Moment], _ shown: [Occurrence], _ w: CalendarRead.Window, _ words: String, _ zone: TimeZone, _ now: Date, whole: Bool,
                   more: Int = 0, health: Set<UUID> = [], shut: Set<UUID> = [], trips: Set<UUID> = []) -> FactCard? {
        if moments.isEmpty { return nil }
        let rows = moments.map { row($0, shown, health, shut) }
        // Only when it was asked for by its words. For a whole day with one entry the day is the answer.
        if moments.count == 1, !words.isBlank, more == 0, let s = moments[0].sources.first(where: { $0.from == "folder" && $0.folderId.map(trips.contains) == true }), let folder = s.folderId, let entry = s.entryId {
            var c = FactCard(FactCard.booking, at: now)
            c.title = rows[0].text; c.first = String(rows[0].start.prefix(10)); c.last = c.first; c.ref = "\(entry)"
            var r = rows[0]
            r.kind = "entry"; r.ref = "\(entry)"; r.folder = folder.uuidString
            c.rows = [r]
            return c
        }
        let from = FactCards.iso(w.from, zone), to = FactCards.iso(w.to, zone)
        let days = from.hasSuffix("T00:00") && to.hasSuffix("T00:00") && !w.cut
        // A time on another clock cannot be set against one of this phone.
        let here = moments.allSatisfy { m in [m.start, m.end].compactMap(\.self).allSatisfy { ($0.zone ?? "").isBlank || Moments.sameClock($0, zone) } }
        var c = FactCard(FactCard.day, at: now)
        c.first = String(from.prefix(10)); c.last = String(FactCards.iso(w.to.addingTimeInterval(-0.001), zone).prefix(10))
        c.whole = whole && words.isBlank && days && here
        c.rows = Array(rows.prefix(FactCards.most)); c.more = max(0, rows.count - FactCards.most) + more
        return c
    }

    /// The `row` of `m` with its times on the clock of this phone, so that they can be held against a time that was asked for.
    static func here(_ row: FactRow, _ m: Moments.Moment, _ zone: TimeZone) -> FactRow {
        func at(_ p: Moments.Point?, _ s: String) -> String { guard s.count >= 16, let p, !Moments.sameClock(p, zone) else { return s }; return String(FactCards.iso(Moments.instant(p, zone), zone).prefix(16)) }
        var r = row
        r.start = at(m.start, row.start); r.end = at(m.end, row.end)
        return r
    }

    private static func text(_ p: Moments.Point?) -> String {
        guard let p else { return "" }
        return p.date.iso + (p.minute.map { String(format: "T%02d:%02d", $0 / 60, $0 % 60) } ?? "")
    }

    private static func row(_ m: Moments.Moment, _ shown: [Occurrence], _ health: Set<UUID>, _ shut: Set<UUID>) -> FactRow {
        let event = m.sources.first { $0.from == "calendar" }.flatMap { shown.indices.contains($0.ref) ? shown[$0.ref] : nil }
        let entry = m.sources.first { $0.folderId != nil }, folder = entry?.folderId
        let closed = m.sources.contains { $0.from == "private" } || folder.map(shut.contains) == true, cancelled = m.state == "cancelled"
        let sub = cancelled ? "Cancelled" : !m.place.isBlank ? m.place : m.sources.first { $0.from != "calendar" }?.name ?? ""
        return FactRow(closed ? FactCards.hidden : Moments.flat(m.what), sub: closed ? "" : Moments.flat(sub), start: text(m.start), end: closed ? "" : text(m.end),
                       kind: closed ? "private" : entry != nil ? "entry" : "event", free: cancelled || event.map { $0.free || $0.answer == .declined } == true,
                       ref: entry.map { $0.entryId.map { "\($0)" } ?? "" } ?? event?.event.id ?? "", folder: folder?.uuidString ?? "", health: folder.map(health.contains) == true, way: !closed && m.role == "departs")
    }
}
