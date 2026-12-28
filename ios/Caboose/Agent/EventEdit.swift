import Foundation

/// The short name by which the model means one event, or one day of a series: when it begins, and a check over the event and its title. Nothing
/// is kept for it, so it is good for as long as the event is the same, and an event that somebody moved or renamed is not found by it. Both
/// apps make it alike, see `calendar-change.json`.
nonisolated enum EventId {
    /// What an event is called since Caboose changed it, so that an older answer of the chat still names it.
    @MainActor private static var since: [String: String] = [:]

    /// Empty for an event that nothing names, such as one of a test.
    static func of(_ o: Occurrence) -> String { let k = key(o); return k.isEmpty ? "" : of(k, o.title, o.begin) }
    static func key(_ o: Occurrence) -> String { o.event.id.isEmpty ? o.uid : "phone:\(o.event.id)" }
    static func of(_ key: String, _ title: String, _ begin: Date) -> String {
        var h: UInt32 = 0x811c9dc5
        for b in "\(key)|\(title)".utf8 { h = (h ^ UInt32(b)) &* 0x01000193 }
        let check = String(h % (36 * 36 * 36 * 36), radix: 36)
        return String(Int((begin.timeIntervalSince1970 / 60).rounded(.down)), radix: 36) + "-" + String(repeating: "0", count: 4 - check.count) + check
    }
    /// When the event of `id` begins, or nil when that is no such name.
    static func begin(_ id: String) -> Date? {
        guard id.wholeMatch(of: /[0-9a-z]{1,8}-[0-9a-z]{4}/) != nil, let n = Int(id.prefix { $0 != "-" }, radix: 36) else { return nil }
        return Date(timeIntervalSince1970: Double(n) * 60)
    }
    @MainActor static func changed(_ was: String, _ now: String) { if was != now { since[was] = now; since[now] = nil } }
    @MainActor static func now(_ id: String) -> String {
        var s = id, n = 0
        while let next = since[s], n < 40 { s = next; n += 1 }
        return s
    }
    /// `id` without the marks that stand around it in a result.
    static func plain(_ id: String) -> String {
        let s = id.trimmingCharacters(in: CharacterSet(charactersIn: "{} \n")).lowercased()
        return s.hasPrefix("id:") ? String(s.dropFirst(3)).trimmed : s
    }
}

/// What is known of an event beside its words: whether it repeats, how many of its days were `changed` one by one, how many other people are
/// on the list, and who invited the person. `host` is empty when that was the person. `fixed`: its days are named one by one or by the hour, so
/// they cannot all move.
nonisolated struct EventFacts: Hashable, Sendable { var repeats = false, changed = 0, guests = 0, host = "", fixed = false }

/// One change as the call has it. What is empty stays as it is.
nonisolated struct EventEdit: Equatable { var id: String, title = "", start = "", end = "", place = "", notes = "", remove = false, series = false }

/// Nothing has to be done, because it is so already. The step is done, and nobody is asked.
nonisolated struct NothingToDo: Error { let message: String }

/// One event that is to become `now`, or to go when that is nil. `all`: every day of a series.
/// `remind`: its new reminder in minutes before the start or `EventPlan.none`, nil when that stays. `had`: the one it has.
nonisolated struct EventStep: Equatable, Sendable { let was: Occurrence, now: Occurrence?, facts: EventFacts, all: Bool; var remind: Int?, had: Int? }

/// What a change comes to, without a calendar. The texts are those of the Android app.
nonisolated enum EventEdits {
    static let most = 40
    private static func names(_ s: String) -> Set<String> { Set(s.lowercased().split { !$0.isLetter && !$0.isNumber }.map(String.init)) }
    /// The event of the same day with the name of a new one, or one name within the other, that begins at another time. Mostly it is the one that is meant.
    static func kin(_ title: String, _ begin: Date, _ there: [Occurrence], _ calendar: Calendar) -> Occurrence? {
        let new = names(title)
        let all = there.filter { o in
            let old = names(o.title)
            return !o.allDay && calendar.isDate(o.begin, inSameDayAs: begin) && !old.isEmpty && !new.isEmpty && (new.isSuperset(of: old) || old.isSuperset(of: new))
        }
        return all.contains { $0.begin == begin } ? nil : all.first
    }

    /// The event of `there` that a call for a new one means again, among those that Caboose has just `made` itself: the same title on the same day,
    /// where the first one was for the whole day or takes some of the same time. After "Put a haircut in my calendar on Thursday" and a pause, "At
    /// three" made a second one beside the first. Who moved or renamed it since gave it another name, so it is not found here.
    static func corrects(_ title: String, _ time: Range<Date>, allDay: Bool, _ there: [Occurrence], made: Set<String>, _ calendar: Calendar) -> Occurrence? {
        guard !allDay, !names(title).isEmpty else { return nil }
        let day = calendar.startOfDay(for: time.lowerBound), next = calendar.date(byAdding: .day, value: 1, to: day)!
        var seen: Set<String> = []
        let all = there.filter { o in
            guard made.contains(EventId.of(o)), names(o.title) == names(title), o.allDay || o.begin != time.lowerBound else { return false }
            guard o.allDay ? calendar.startOfDay(for: o.begin) == day && o.end <= next : o.begin < time.upperBound && o.end > time.lowerBound else { return false }
            return seen.insert(EventId.of(o)).inserted
        }
        return all.count == 1 ? all[0] : nil
    }

    static func of(_ a: Arguments) throws -> [EventEdit] {
        let given = a.json.fields?.first { $0.key == "changes" }?.value
        // Small models also send the list as a string.
        let list = given?.items ?? given?.text.flatMap { JSON.parse($0)?.items }
        let all = list.map { $0.compactMap { Arguments($0.encoded) } } ?? [a]
        guard !all.isEmpty else { throw ToolFault("There is no change in the call.") }
        guard all.count <= most else { throw ToolFault("That is more than \(most) events. Change them in several calls.") }
        return all.map { c in
            func w(_ k: String) -> String { c.text(k).trimmed }
            return EventEdit(id: w("id"), title: CalendarRead.flat(w("title"), 200), start: w("start").replacingOccurrences(of: " ", with: "T"), end: w("end").replacingOccurrences(of: " ", with: "T"),
                             place: CalendarRead.flat(w("location"), 300), notes: String(MailText.clean(w("notes")).prefix(2_000)), remove: c.yes("remove"), series: ["all", "true"].contains(w("series").lowercased()))
        }
    }

    /// `o` as it is after `e`. The length stays when only the start is given, and notes come below those that are there.
    static func after(_ o: Occurrence, _ e: EventEdit, _ c: Calendar) throws -> Occurrence {
        var n = o
        (n.begin, n.end, n.allDay) = try time(o, e, c)
        guard n.end >= n.begin else { throw ToolFault("\"\(CalendarRead.flat(o.title, 80))\" would end before it starts. Nothing was changed.") }
        // `calendar_read` writes the calendar behind the title, and a small model gives both back.
        let name = e.title.hasSuffix(" [\(o.calendar)]") ? String(e.title.dropLast(o.calendar.count + 3)) : e.title, more = !e.start.isEmpty || !e.end.isEmpty || !e.place.isEmpty || !e.notes.isEmpty
        // A name in other letters is meant only when nothing else is asked for.
        if !name.isEmpty, !more || name.caseInsensitiveCompare(o.title) != .orderedSame { n.title = name }
        if !e.place.isEmpty { n.place = e.place }
        n.notes = notes(o.notes, e.notes)
        return n
    }
    private static func notes(_ was: String, _ more: String) -> String {
        more.isEmpty || was.contains(more) ? was : was.isBlank ? more : String(was.reversed().drop { $0.isWhitespace }.reversed()) + "\n" + more
    }
    /// The notes of a text that has `own` of its own, when those of one of its days went from `was` to `now`.
    static func below(_ own: String, _ was: Occurrence, _ now: Occurrence) -> String {
        own == was.notes || !now.notes.hasPrefix(was.notes) ? now.notes : notes(own, String(now.notes.dropFirst(was.notes.count).drop { $0 == "\n" }))
    }
    private static func date(_ s: String, _ c: Calendar) -> Date? { s.count == 10 ? When.date(s, zone: c.timeZone).map { c.startOfDay(for: $0) } : nil }
    private static func time(_ o: Occurrence, _ e: EventEdit, _ c: Calendar) throws -> (Date, Date, Bool) {
        // A small model fills all fields. Midnight then stands for a day without a time, and an end at the start for none.
        func midnight(_ s: String) -> Bool { s.dropFirst(10).hasPrefix("T00:00") }
        let more = !e.place.isEmpty || !e.notes.isEmpty, next = midnight(e.end) && When.date(e.start, zone: c.timeZone).flatMap { c.date(byAdding: .day, value: 1, to: $0) } == When.date(e.end, zone: c.timeZone)
        let dayOnly = !o.allDay && midnight(e.start) && (e.start == e.end || more && (e.end.isEmpty || next))
        let from = date(dayOnly ? String(e.start.prefix(10)) : e.start, c), to = dayOnly ? nil : date(e.end, c)
        if o.allDay, from != nil || e.start.isEmpty {
            guard e.end.isEmpty || to != nil else { throw ToolFault("\"\(CalendarRead.flat(o.title, 80))\" is there all day. Give start and end with their time to change that. Nothing was changed.") }
            let begin = from ?? o.begin, days = c.dateComponents([.day], from: o.begin, to: o.end).day ?? 1
            return (begin, c.date(byAdding: .day, value: to == nil ? days : 1, to: to ?? begin)!, true)
        }
        /// A date keeps the time of day, and a time of day keeps the date.
        func at(_ s: String, _ d: Date?, _ was: Date, _ day: Date) throws -> Date {
            func clock(_ d: Date, _ h: Int, _ m: Int) -> Date { c.date(bySettingHour: h, minute: m, second: 0, of: d) ?? d }
            if let d { let t = c.dateComponents([.hour, .minute], from: was); return clock(d, t.hour!, t.minute!) }
            if let m = s.wholeMatch(of: /(\d{1,2}):(\d{2})/), let h = Int(m.1), let n = Int(m.2), h < 24, n < 60 { return clock(day, h, n) }
            guard let t = When.date(s, zone: c.timeZone) else { throw ToolFault("I could not read the time \"\(s.prefix(60))\". Use 2026-12-19T21:40. Nothing was changed.") }
            return t
        }
        let begin = e.start.isEmpty ? o.begin : try at(e.start, from, o.begin, o.begin)
        let end = e.end.isEmpty || dayOnly ? nil : try at(e.end, to, o.end, begin)
        return (begin, end.flatMap { $0 == begin ? nil : $0 } ?? begin + (o.allDay ? 3600 : o.end.timeIntervalSince(o.begin)), false)
    }

    /// The change that new words for an event which is there already come to, or nil when they say nothing new. `end` is nil when the source has none.
    static func again(_ o: Occurrence, place: String, notes more: String, end: Date?) -> Occurrence? {
        var n = o
        if let end, end > o.begin { n.end = end }
        if !place.isEmpty, !o.place.lowercased().contains(place.lowercased()) { n.place = place }
        n.notes = notes(o.notes, more)
        return n == o ? nil : n
    }

    /// Whether all days of a series can move from `was` to `now`: on each day only the time may become another one.
    static func movable(_ was: Occurrence, _ now: Occurrence, _ f: EventFacts, _ c: Calendar) -> Bool {
        was.begin == now.begin && was.end == now.end && was.allDay == now.allDay || !f.fixed && f.changed == 0 && !was.allDay && !now.allDay && c.isDate(was.begin, inSameDayAs: now.begin)
    }
    static let fixed = ToolFault("Caboose can move all days of a series only to another time on the same days, and only while none of them was changed alone. Nothing was changed. Offer to change single days, or the user does it in the calendar app.")

    /// What a person should look at before the yes. `now` is nil when the event is taken out. `kept`: Undo has all of it, with its people and its
    /// changed days.
    static func checks(_ now: Occurrence?, _ f: EventFacts, all: Bool, kept: Bool = false) -> [String] {
        let host = CalendarRead.flat(f.host, 60)
        return [
            !f.repeats ? "" : now != nil ? (all ? "This repeats. All of its days change, past ones too." : "This repeats. Only this day changes.") : all ? "This repeats. All of its days go, past ones too." : "This repeats. Only this day goes.",
            all && f.changed > 0 && (now != nil || !kept) ? (now != nil ? "Days that were changed alone stay as they are." : "Undo brings the series back without the days that were changed alone.") : "",
            !host.isEmpty ? "\(host) invited you. " + (now != nil ? "This changes your own calendar, and an update from there can change it back." : "Your calendar may tell them that you do not come.")
                : f.guests > 0 ? (f.guests == 1 ? "1 other person is" : "\(f.guests) other people are") + " invited. Your calendar may write to them about this." : "",
            now == nil && f.guests > 0 ? (kept ? "Undo puts it back, and your calendar may write to them again." : "Undo brings it back without the other people.") : "",
        ].filter { !$0.isEmpty }
    }
}
