import Foundation

/// The day of an event in a call, looked at before anybody is asked. Around the turn of the year a model writes the old year, so the event is
/// over, and beside a date it writes a weekday that nobody said, so the card asks which day is right. Both are put right here, without one more
/// round of the model. The Android app does the same, and both read `event-day.json`.
nonisolated enum EventDay {
    /// Asked for an event without a time, a model takes the minute of the clock in its message, or midnight: "lunch tomorrow, 13:07". Nobody
    /// says such a minute without its digits, so `words` have none.
    static func onlyNow(_ tool: String, _ at: Moment, _ words: String, _ now: Moment) -> Bool {
        guard tool == EventPlan.name, !words.contains(where: \.isNumber) else { return false }
        return at.minute == 0 ? !Finder("(?i)midnight|mitternacht").hit(words) : (now.minute - at.minute + 1_440) % 1_440 <= (at.minute % 5 == 0 ? 2 : 10)
    }
    static let noTime = "Not added yet: the user named no time, and the one in this call is a guess. Ask them for the time in one short question, or give the date alone when it is for the whole day."

    private static func list(_ tool: String) -> String? { switch tool { case EventPlan.name: "events"; case CalendarChange.name: "changes"; default: nil } }
    private static func word(_ e: JSON, _ k: String) -> String { (e[k]?.word ?? "").trimmingCharacters(in: .whitespacesAndNewlines) }
    private static func day(_ s: String) -> Day? { s.count == 10 || s.dropFirst(10).first.map { $0 == "T" || $0 == " " } == true ? Day(String(s.prefix(10))) : nil }
    /// The events of the call. One can stand in the call itself.
    private static func events(_ tool: String, _ a: JSON) -> [JSON]? { list(tool).flatMap { a[$0]?.items ?? (a["start"] == nil ? nil : [a]) } }

    /// A message of the person in `read`, and what came along with it: a photo or a file.
    /// `photo`: nobody but the model reads what is on it.
    static let ask = "ask", file = "file", photo = "photo"
    /// The tools that read nothing from which a new event can have its day: the person's own days, which are where a wrong one comes from, and what
    /// says no day at all. This is the one list of it, also for `ActCheck`.
    private static let own: Set = [EventPlan.name, CalendarChange.name, CalendarRead.name, "reminder_add", "device_info", "weather", "chats_search", "more_tools", "memory_save", "skill", "code_run", "ui_show"]
    /// Whether what `tool` gives can have the day of a new event.
    static func source(_ tool: String) -> Bool { !own.contains(tool) }
    /// Whether something else than the person's own words may have the day: a page, a mail, a picture, a file. `chat` has the messages and what came
    /// with or after each, the newest last. "Put the dates into my calendar" is often a message after the photo, so the two messages before count too.
    static func read(_ chat: [String]) -> Bool {
        lately(chat, 3).contains { $0 != ask && source($0) }
    }
    /// Whether the day and the time can be on a photo, so that no words can be held against them. A message that `names` a day or a time itself
    /// speaks of no earlier photo.
    static func pictured(_ chat: [String], names: Bool) -> Bool { lately(chat, names ? 1 : 3).contains(photo) }
    private static func lately(_ chat: [String], _ asks: Int) -> ArraySlice<String> { chat.dropFirst(chat.indices.filter { chat[$0] == ask }.suffix(asks).first ?? 0) }

    /// `said`: what the person wrote lately. `sourced`: something was read or sent along for the event, whose own words count, so the call stays as it is.
    static func settle(_ tool: String, _ a: JSON, said: [String], sourced: Bool, today: Day) -> JSON {
        guard !sourced, let key = list(tool), let all = events(tool, a) else { return a }
        let named = said.reduce(into: Set<Int>()) { $0.formUnion(FolderDates.weekdays($1)) }, out = all.map { one($0, said, named, today) }
        guard a[key]?.items != nil else { return out[0] }
        return .object((a.fields ?? []).map { $0.key == key ? .init(key, .array(out)) : $0 })
    }

    private static func one(_ e: JSON, _ said: [String], _ named: Set<Int>, _ today: Day) -> JSON {
        guard let fields = e.fields else { return e }
        // `Weekday` counts from Sunday, a `Day` from Monday.
        let want = Set(Weekday.named(word(e, "weekday")).map { ($0 + 5) % 7 + 1 }).intersection(named)
        let out = want.isEmpty ? fields.filter { $0.key != "weekday" } : fields
        guard let d = day(word(e, "start")) else { return .object(out) }
        let next = d.plus(months: 12)
        // Nearer to today a year later: nobody plans what was months ago. Who names the year means it.
        if next.day != d.day || today.days(to: next) >= d.days(to: today) || said.contains(where: { Finder("(?<!\\d)\(d.year)(?!\\d)").hit($0) }) { return .object(out) }
        // The weekday is what the person said, and the date is what the model made of it in the wrong year.
        guard let right = want.isEmpty || want.contains(next.weekday) ? next : [-1, 1, -2, 2, -3, 3].map({ next.plus(days: $0) }).first(where: { want.contains($0.weekday) && $0 >= today }) else { return .object(out) }
        let by = d.days(to: right)
        return .object(out.map { f in
            let s = word(e, f.key)
            guard ["start", "end", "reminder"].contains(f.key), let old = day(s) else { return f }
            return .init(f.key, .string(old.plus(days: by).iso + s.dropFirst(10)))
        })
    }

    /// When the one event of the call begins, at noon for a whole day. Nil for several, and for a change that leaves the day as it is.
    static func of(_ tool: String, _ a: JSON) -> Moment? {
        guard let all = events(tool, a), all.count == 1, case let s = word(all[0], "start"), let d = day(s) else { return nil }
        let t = s.dropFirst(11).prefix(5).split(separator: ":").compactMap { Int($0) }
        return Moment(d, t.count == 2 ? 60 * t[0] + t[1] : 720)
    }
}
