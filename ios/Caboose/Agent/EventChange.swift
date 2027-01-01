import Foundation

/// One change of the card that asks before `calendar_add`, by a tap or by voice. What is nil stays. `event` is the place in the call; without it
/// the change is for the only event, and a place, a reminder or `hidden` is for all of them. The same on both phones, see `event-card.json`.
nonisolated struct EventChange: Equatable {
    var event: Int?
    /// A date like 2027-03-05.
    var day: String?
    /// Minutes of the day. The end moves along with the start.
    var start: Int?, end: Int?
    /// How long.
    var minutes: Int?
    /// Minutes later, or earlier when below zero.
    var by: Int?
    var allDay: Bool?
    var title: String?, place: String?
    /// Minutes before the start, `EventPlan.none`, `EventPlan.evening` or `EventPlan.own`.
    var reminder: Int?
    /// A reminder at these minutes of the day: of a whole day on the day, else the last such time before the start.
    var remindAt: Int?
    /// Private: no kind and no reason in the calendar.
    var hidden: Bool?
    /// Whether it is left out.
    var out: Bool?

    init(event: Int? = nil, day: String? = nil, start: Int? = nil, end: Int? = nil, minutes: Int? = nil, by: Int? = nil, allDay: Bool? = nil, title: String? = nil, place: String? = nil, reminder: Int? = nil, hidden: Bool? = nil, out: Bool? = nil, remindAt: Int? = nil) {
        self.event = event; self.day = day; self.start = start; self.end = end; self.minutes = minutes; self.by = by; self.allDay = allDay; self.title = title; self.place = place; self.reminder = reminder; self.hidden = hidden; self.out = out; self.remindAt = remindAt
    }
    /// The same as a JSON object, for a change that was spoken. Throws words for the person.
    init(_ a: JSON) throws {
        func number(_ k: String) throws -> Int? {
            guard let v = a[k] else { return nil }
            guard let n = v.count else { throw ToolFault("I could not read \"\(k)\". It is a number.") }
            return n
        }
        func time(_ k: String) throws -> Int? {
            guard let t = a[k]?.word?.trimmingCharacters(in: .whitespacesAndNewlines) else { return nil }
            guard let m = t.wholeMatch(of: /(\d{1,2}):(\d{2})/), let h = Int(m.1), let n = Int(m.2), h < 24, n < 60 else { throw ToolFault("I could not read the time \"\(t.prefix(40))\". Use 14:30.") }
            return h * 60 + n
        }
        event = try number("event")
        if let d = a["day"]?.word?.trimmingCharacters(in: .whitespacesAndNewlines) {
            guard d.count == 10, When.date(d, zone: .gmt) != nil else { throw ToolFault("I could not read the day \"\(d.prefix(40))\". Use 2027-03-05.") }
            day = d
        }
        start = try time("start"); end = try time("end"); minutes = try number("minutes")
        // A small model gave "10:00" and beside it how far that is from the old start, and both together made it four at night.
        by = a["start"] == nil ? try number("by") : nil; allDay = a["all_day"]?.flag
        title = a["title"]?.word; place = a["place"]?.word; hidden = a["private"]?.flag; out = a["out"]?.flag
        if let w = a["reminder"]?.word {
            if w.contains(":") { remindAt = try time("reminder") } else if w == "own" { reminder = EventPlan.own } else {
                guard let m = EventWords.asked(w) else { throw ToolFault("I could not read \"reminder\". It is a number.") }
                reminder = m
            }
        }
    }
}

/// What became of a change: what one hears of it, or why it was not taken.
nonisolated enum EventChanged: Equatable { case taken(String), refused(String) }

/// The reminders that the calendar gives new events, as minutes before the start or `EventPlan.none`. Nil for a calendar that does not tell.
nonisolated struct UsualReminder: Equatable, Hashable, Codable { var timed: Int?, allDay: Int? }

/// The words of the card, in English in every region, since they are spoken and stand beside other English words.
nonisolated enum EventWords {
    static let appointment = "Appointment", evening = "The evening before", noReminder = "No reminder"
    /// Most calendars do not tell whether they give a reminder, so neither yes nor no would be true.
    static let own = "Up to the calendar"
    /// The reminder in the words that models write, such as "60", "1 hour before" or "evening before", or nil. A time of day is another thing.
    static func asked(_ said: String) -> Int? {
        let w = said.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        if ["none", "no", "no reminder", "-1"].contains(w) { return EventPlan.none }
        if w.wholeMatch(of: /(?:the )?evening(?: before)?/) != nil { return EventPlan.evening }
        guard let m = (w.hasPrefix("-") ? String(w.dropFirst()) : w).wholeMatch(of: /(\d+(?:\.\d+)?) ?(m|min|h|d|w)?[a-z]*(?: (?:before|early|earlier|prior)\b.*)?/), let n = Double(m.1), n < 1_000_000 else { return nil }
        return Int(n * (["h": 60, "d": 1_440, "w": 10_080][m.2.map(String.init) ?? ""] ?? 1))
    }
    /// The reminder in words, nil for one that nobody knows.
    static func remind(_ m: Int?, allDay: Bool) -> String {
        switch m { case nil: own; case EventPlan.none?: noReminder; case EventPlan.evening?: evening; case let m?: before(m, allDay: allDay) }
    }
    private static let long = Date.FormatStyle(locale: Locale(identifier: "en_GB"), calendar: gmt, timeZone: .gmt)
    private static let gmt: Calendar = { var c = Calendar(identifier: .gregorian); c.timeZone = .gmt; return c }()
    /// "Friday 5 March", with the year when it is another one.
    static func day(_ iso: String, year: Int) -> String {
        guard let d = When.date(iso, zone: .gmt) else { return iso }
        let c = gmt.dateComponents([.day, .year], from: d)
        return "\(weekday(iso)) \(c.day!) \(d.formatted(long.month(.wide)))" + (c.year == year ? "" : " \(c.year!)")
    }
    static func weekday(_ iso: String) -> String { When.date(iso, zone: .gmt).map { $0.formatted(long.weekday(.wide)) } ?? iso }
    static func clock(_ m: Int) -> String { String(format: "%02d:%02d", m / 60, m % 60) }
    /// "1 hour 30 minutes".
    static func length(_ m: Int) -> String {
        [m / 60 > 0 ? (m / 60 == 1 ? "1 hour" : "\(m / 60) hours") : "", m % 60 > 0 || m == 0 ? (m % 60 == 1 ? "1 minute" : "\(m % 60) minutes") : ""].filter { !$0.isEmpty }.joined(separator: " ")
    }
    /// A reminder of `m` minutes before the start. A whole day starts at midnight, so there it is a time of a day.
    static func before(_ m: Int, allDay: Bool) -> String {
        if allDay {
            if m == 360 { return evening }
            let days = Int((Double(m) / 1_440).rounded(.up)), at = clock(days * 1_440 - m)
            return days <= 0 ? "On the day at \(at)" : days == 1 ? "The day before at \(at)" : "\(days) days before at \(at)"
        }
        func n(_ k: Int, _ w: String) -> String { k == 1 ? "1 \(w) before" : "\(k) \(w)s before" }
        return m <= 0 ? "At the start" : m % 10_080 == 0 ? n(m / 10_080, "week") : m % 1_440 == 0 ? n(m / 1_440, "day") : m % 60 == 0 ? n(m / 60, "hour") : "\(m) min before"
    }
    static func low(_ s: String) -> String { s.prefix(1).lowercased() + s.dropFirst() }
    static func quoted(_ s: String) -> String { "\"\(CalendarRead.flat(s, 80))\"" }
}

/// The card that asks before `calendar_add`, as its arguments outside of any view, see docs/architecture/calendar-events.md. A tap and a spoken
/// change both call `change`. `add` is the yes and gives the call that is written. `spoken` is the card in words. Nothing here writes to a calendar.
extension EventPlan {
    // MARK: Changing it

    /// Takes `c` at once, or says why not. What is at the new time is looked for by itself.
    @discardableResult func change(_ c: EventChange) -> EventChanged {
        if closed { return .refused("This card is answered already.") }
        if let i = c.event, !events.contains(where: { $0.id == i }) { return .refused(events.count == 1 ? "There is only one event." : "There are only \(events.count) events.") }
        if c.out == true, events.count == 1 { return .refused("It is the only event. Say no to the card instead.") }
        let single = c.day != nil || c.start != nil || c.end != nil || c.minutes != nil || c.by != nil || c.allDay != nil || c.title != nil || c.out != nil
        let which: [Int]
        if let i = c.event { which = events.indices.filter { events[$0].id == i } } else if events.count == 1 { which = [0] } else if !single || kept.count == 1 { which = events.indices.filter { !events[$0].out } } else { return .refused("Which of the \(events.count) events?") }
        var next = events, words = ""
        do { for i in which { next[i] = try one(events[i], c); if words.isEmpty { words = said(events[i], next[i], c, which.count) } } } catch { return .refused(error.told("That does not work.")) }
        if next != events { take(next); Task { await lookAgain() } }
        return .taken(events.count > 1 && which.count == 1 && c.out == nil && !words.isEmpty ? "\(EventWords.quoted(events[which[0]].title)): \(words)" : words)
    }

    private func one(_ e: PlannedEvent, _ c: EventChange) throws -> PlannedEvent {
        var n = e
        if let out = c.out, c == EventChange(event: c.event, out: out) { n.out = out; return n }
        if e.fixed { throw ToolFault("\(EventWords.quoted(e.title)) is in your calendar already. Say in the chat what to change.") }
        n.hidden = c.hidden ?? e.hidden; n.out = c.out ?? e.out
        if let t = c.title {
            let name = CalendarRead.flat(t, 200)
            guard !name.isEmpty else { throw ToolFault("An event needs a title.") }
            if n.hidden { n.cover = name } else { n.fullTitle = name }
        } else if n.hidden, !e.hidden { n.cover = EventWords.appointment }
        if let p = c.place { n.place = CalendarRead.flat(p, 200) }
        try timed(&n, c)
        if let d = c.day, e.doubtful { n.picked = d }
        if let t = c.remindAt { n.reminder = reminder(at: t, n) } else if let r = c.reminder { n.reminder = r == Self.own ? nil : try reminder(r, n) } else if n.span.allDay != e.span.allDay, let r = e.reminder, r != Self.none, r != Self.evening {
            // Minutes before the start of a day are another time than minutes before an hour.
            n.reminder = nil
        }
        n.edited = true
        // An event that the person edited is never turned into a change of one that is there.
        n.change = nil
        if n.span != e.span || n.title != e.title { n.clashes = nil; n.again = false }
        return n
    }

    /// The minutes `m` that somebody asked for. "A day before" a whole day is the evening before, not midnight, and an hour before midnight is nothing that anybody wants.
    func reminder(_ m: Int, _ e: PlannedEvent) throws -> Int {
        if !e.span.allDay || m < 0 { return m }
        guard m >= 360 else { throw ToolFault("It is all day, so its reminder is the evening before or at a time, such as 08:00.") }
        let at = m % 1_440 == 0 ? m - 1_080 : m
        return at == 360 ? Self.evening : at
    }
    /// The reminder at a time of day: of a whole day on the day itself, else the last such time before the start.
    func reminder(at t: Int, _ e: PlannedEvent) -> Int {
        if e.span.allDay { return -max(t, 5) }
        let first = day(of: e), today = at(first, t)
        return Int(e.span.start.timeIntervalSince(today > e.span.start ? at(Self.moved(first, -1), t) : today) / 60)
    }
    /// The reminder that a call names for `e`. One that cannot be read is told, or it would be lost in silence.
    func reminder(said: String, _ e: PlannedEvent) throws -> Int? {
        var w = said.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        if w.hasPrefix("at ") { w = String(w.dropFirst(3)) }
        if w.isEmpty || w == "null" { return nil }
        // The card writes the minutes after midnight of a whole day below zero.
        if e.span.allDay, let n = Int(w), n < Self.none { return n }
        // Small models write the whole moment.
        if w.firstMatch(of: /^\d{4}-\d{2}-\d{2}[t ]\d{2}:/) != nil, let d = When.date(w.uppercased().replacingOccurrences(of: " ", with: "T"), zone: calendar.timeZone) {
            let m = Int((e.span.start.timeIntervalSince(d) / 60).rounded(.down))
            if m >= (e.span.allDay ? -1_440 : 0), m <= 80_640 { return e.span.allDay && m == 360 ? Self.evening : m }
        }
        if let m = EventWords.asked(w) { return try reminder(m, e) }
        guard let m = w.wholeMatch(of: /(\d{1,2}):(\d{2})(?::00)?/), let h = Int(m.1), let n = Int(m.2), h < 24, n < 60 else {
            throw ToolFault("I could not read the reminder \"\(said.prefix(40))\". Use how long before the start, such as 1 hour, \"evening before\" or a time such as 08:00. Nothing was added.")
        }
        return reminder(at: h * 60 + n, e)
    }

    func timed(_ n: inout PlannedEvent, _ c: EventChange) throws {
        let was = n.span, first = day(of: n), day = c.day ?? first
        if was.allDay, c.start == nil, c.allDay != false {
            guard c.end == nil, c.minutes == nil, c.by == nil else { throw ToolFault("\(EventWords.quoted(n.title)) is all day. Give it a time first.") }
            let by = Self.days(first, day)
            if by != 0 { set(&n, Self.moved(n.from, by), Self.moved(n.to, by)) }
            return
        }
        if c.allDay == true { set(&n, day, ""); return }
        guard was.allDay || c.day != nil || c.start != nil || c.by != nil || c.end != nil || c.minutes != nil else { return }
        let assumed = was.allDay || n.assumed, moves = was.allDay || c.day != nil || c.start != nil || c.by != nil
        var begin = was.start
        if moves {
            let clock = (c.start ?? (was.allDay ? 540 : minute(was.start))) + (c.by ?? 0), over = Int((Double(clock) / 1_440).rounded(.down))
            begin = at(Self.moved(day, over), clock - over * 1_440)
        }
        var end = begin.addingTimeInterval(was.allDay ? 3_600 : was.end.timeIntervalSince(was.start)), known = !assumed
        if let t = c.end {
            // Of an event of some days only the time of the last one changes. A shorter one that ends at an earlier hour goes over midnight.
            let today = date(begin)
            if end.timeIntervalSince(begin) >= 86_400 { end = at(date(end), t) } else {
                end = at(today, t)
                if end <= begin { end = at(Self.moved(today, 1), t); if end.timeIntervalSince(begin) > 43_200 { throw ToolFault("The end is before the start.") } }
            }
            guard end > begin else { throw ToolFault("The end is before the start.") }
            known = true
        }
        if let m = c.minutes {
            guard m > 0 else { throw ToolFault("An event lasts at least a minute.") }
            guard m <= 14 * 1_440 else { throw ToolFault("That is longer than two weeks.") }
            end = begin.addingTimeInterval(Double(m) * 60); known = true
        }
        set(&n, written(begin, n.from), known ? written(end, n.to.isEmpty ? n.from : n.to) : "")
    }
    private func set(_ n: inout PlannedEvent, _ from: String, _ to: String) {
        guard let s = When.Span(from, to, calendar: calendar) else { return }
        n.from = from; n.to = to; n.span = s; n.assumed = Self.guess(s, to, calendar.timeZone)
        n.zoneId = ""; n.zone = nil
    }

    // MARK: Its words

    /// What the calendar itself gives an event like `e`.
    func own(_ e: PlannedEvent) -> Int? { e.span.allDay ? usual.allDay : usual.timed }
    /// The reminder in words: what the person asked for, or what the calendar gives.
    func reminder(_ e: PlannedEvent) -> String { EventWords.remind(e.reminder ?? own(e), allDay: e.span.allDay) }
    /// The card as one hears it: what, when, how long and the first clash, then the question.
    var spoken: String { "\(facts) \(askedAloud)" }
    var facts: String {
        let l = kept
        if l.count == 1 {
            let e = l[0], long = e.span.allDay ? "" : ", for \(length(e))" + (e.assumed ? ", which is assumed" : "")
            return "\(e.title), \(e.waits ? (e.span.allDay ? "all day" : clock(e)) : moment(e))\(long)." + (e.waits ? "" : e.fixed ? " It is in your calendar, and something new goes into it." : e.again ? " It is in your calendar already." : e.near.first.map { " At the same time: \($0)." } ?? "")
        }
        return "\(l.count) events: " + l.prefix(5).map { "\($0.title), \(moment($0))" }.joined(separator: "; ") + (l.count > 5 ? "; and \(l.count - 5) more" : "") + "."
    }
    var askedAloud: String {
        let l = kept
        if let e = events.first(where: \.waits) {
            let d = e.days.map { EventWords.day($0, year: year) }, names = d.count < 2 ? d.joined() : d.dropLast().joined(separator: ", ") + " or " + d.last!
            return (l.count > 1 ? "For \(EventWords.quoted(e.title)) the" : "The") + " source says \(e.said), but the date is a \(EventWords.weekday(String(e.from.prefix(10)))). Which day is it: \(names)?"
        }
        return (!l.isEmpty && l.allSatisfy(\.fixed) ? "Shall I change " : "Shall I add ") + (l.count == 1 ? "it?" : "them?")
    }
    private func said(_ a: PlannedEvent, _ b: PlannedEvent, _ c: EventChange, _ of: Int) -> String {
        var l: [String] = []
        if c.out != nil, a.out != b.out { l.append("\(EventWords.quoted(b.title)) is \(b.out ? "left out" : "back in").") }
        if a.hidden != b.hidden { l.append(b.hidden ? "Private: it is called \"\(b.title)\", without a note." : "Not private: it is called \"\(b.title)\".") } else if a.title != b.title { l.append("Now called \"\(b.title)\".") }
        let first = EventWords.day(day(of: b), year: year)
        if a.span.allDay != b.span.allDay { l.append(b.span.allDay ? "Now all day." : "Now at \(clock(b)).") } else if a.span.start != b.span.start {
            l.append("Moved to \(b.span.allDay ? first : day(of: a) != day(of: b) ? "\(first), \(clock(b))" : clock(b)).")
        } else if b.picked != nil, a.picked == nil { l.append("It stays on \(moment(b)).") }
        if !a.span.allDay, !b.span.allDay, a.span.end.timeIntervalSince(a.span.start) != b.span.end.timeIntervalSince(b.span.start) || a.assumed && !b.assumed {
            l.append("Now \(length(b)), until \(date(b.span.end) == day(of: b) ? "" : EventWords.day(date(b.span.end), year: year) + ", ")\(EventWords.clock(minute(b.span.end))).")
        }
        if a.place != b.place { l.append(b.place.isEmpty ? "The place is taken off." : of > 1 ? "The place of all \(of) is \(b.place)." : "The place is \(b.place).") }
        if a.reminder != b.reminder { l.append(reminder(b) == EventWords.noReminder ? "No reminder." : "Reminder\(of > 1 ? " for all \(of)" : ""): \(EventWords.low(reminder(b))).") }
        return l.joined(separator: " ")
    }
    /// What the model reads beside the result, since it only knows its own call. Empty when the card was left as it was.
    var told: String {
        var l: [String] = []
        let changed = kept.compactMap { e -> String? in
            guard let was = given[e.id] else { return nil }
            let what = [!e.hidden && e.fullTitle != was.fullTitle ? "title" : "", e.span != was.span ? "time" : "", e.place != was.place ? "place" : "", e.reminder != was.reminder ? "reminder" : "", was.hidden && !e.hidden ? "private setting" : ""].filter { !$0.isEmpty }.map { "the \($0)" }
            return what.isEmpty ? nil : (what.count == 1 ? what[0] : what.dropLast().joined(separator: ", ") + " and " + what.last!) + " of \(EventWords.quoted(e.title))"
        }
        if !changed.isEmpty { l.append("\(EventPlan.saved): \(changed.joined(separator: "; ")).") }
        let own = kept.filter { $0.hidden && given[$0.id]?.hidden != true }, before = kept.filter { $0.hidden && given[$0.id]?.hidden == true }, left = events.filter(\.out)
        if !own.isEmpty { l.append("The user made \(own.map { EventWords.quoted($0.title) }.joined(separator: ", ")) private: no kind and no reason in its title or notes. Keep that in later changes.") }
        if !before.isEmpty { l.append(Self.hides(before)) }
        if !left.isEmpty { l.append("Left out by the user, so do not add it again unasked: \(left.map { EventWords.quoted($0.title) }.joined(separator: ", ")).") }
        return l.joined(separator: " ")
    }

    static func hides(_ l: [PlannedEvent]) -> String { "\(l.map { EventWords.quoted($0.title) }.joined(separator: ", ")) \(l.count == 1 ? "is" : "are") private, as the user asked: no kind and no reason in the title or notes. Keep that in later changes." }
    /// The reminder of `e` for a line about it, when the person asked for one.
    func reminded(_ e: PlannedEvent) -> String { e.reminder == nil ? "" : "Reminder: \(EventWords.low(reminder(e)))" }

    /// What follows an event in the result of a write.
    func more(_ e: PlannedEvent) -> String { reminded(e).isEmpty ? "" : ". \(reminded(e))" }
    /// The end of that result, for a call that nobody saw a card of: the card says it itself, see `told`.
    var hides: String { events.contains(where: \.hidden) ? "\n" + Self.hides(events.filter(\.hidden)) : "" }

    // MARK: Days and clocks

    private var year: Int { calendar.component(.year, from: now) }
    func minute(_ d: Date) -> Int { let c = calendar.dateComponents([.hour, .minute], from: d); return c.hour! * 60 + c.minute! }
    /// The date of a moment here, like 2027-03-05.
    func date(_ d: Date) -> String { let c = calendar.dateComponents([.year, .month, .day], from: d); return String(format: "%04d-%02d-%02d", c.year!, c.month!, c.day!) }
    /// The first day of an event.
    func day(of e: PlannedEvent) -> String { e.span.allDay ? String(e.from.prefix(10)) : date(e.span.start) }
    private func at(_ day: String, _ minute: Int) -> Date {
        let d = day.split(separator: "-").compactMap { Int($0) }
        return calendar.date(from: DateComponents(year: d[0], month: d[1], day: d[2], hour: minute / 60, minute: minute % 60)) ?? now
    }
    /// A time as `like` has it: with its offset to UTC, or the clock here.
    private func written(_ d: Date, _ like: String) -> String {
        let offset = like.count > 16 ? like.firstMatch(of: /(Z|[+-]\d{2}:\d{2})$/).map { String($0.1) } : nil
        let zone = offset.map { o in o == "Z" ? .gmt : TimeZone(secondsFromGMT: (o.hasPrefix("-") ? -60 : 60) * ((Int(o.dropFirst().prefix(2)) ?? 0) * 60 + (Int(o.suffix(2)) ?? 0))) ?? .gmt } ?? calendar.timeZone
        var c = Calendar(identifier: .gregorian); c.timeZone = zone
        let p = c.dateComponents([.year, .month, .day, .hour, .minute], from: d)
        return String(format: "%04d-%02d-%02dT%02d:%02d", p.year!, p.month!, p.day!, p.hour!, p.minute!) + (offset ?? "")
    }
    private func clock(_ e: PlannedEvent) -> String { EventWords.clock(minute(e.span.start)) }
    private func length(_ e: PlannedEvent) -> String { EventWords.length(Int(e.span.end.timeIntervalSince(e.span.start) / 60)) }
    private func moment(_ e: PlannedEvent) -> String {
        let first = EventWords.day(day(of: e), year: year)
        if !e.span.allDay { return "\(first), \(clock(e))" }
        let last = date(e.span.end)
        return (last == day(of: e) ? first : "\(first) to \(EventWords.day(last, year: year))") + ", all day"
    }
    /// The reminder that is written, as minutes before the start: the person's choice, or what the calendar gives. Nil for none.
    func alarm(_ e: PlannedEvent) -> Int? { let m = minutes(e) ?? own(e); return m == Self.none ? nil : m }
    /// The minutes before the start that the person's choice means. The evening before is at six.
    func minutes(_ e: PlannedEvent) -> Int? { minutes(e.reminder, e) }
    func minutes(_ r: Int?, _ e: PlannedEvent) -> Int? {
        guard r == Self.evening else { return r }
        return e.span.allDay ? 360 : Int(e.span.start.timeIntervalSince(at(Self.moved(day(of: e), -1), 1_080)) / 60)
    }
}
