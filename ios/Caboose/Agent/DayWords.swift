import Foundation

/// The day that the person named in words, against the day of a reminder: "tomorrow", "übermorgen", "next Monday", "in three days". Models get it
/// wrong at the end of a month and beside a weekend. Only English and German words count, and only when the message names one day. The Android app
/// does the same, and both read `day-words.json`.
nonisolated enum DayWords {
    /// What the words can mean. More than one day where people do not agree, such as "next Monday" on a Friday.
    struct Said { let words: String, days: [Day] }

    private static let week = ["monday|montag", "tuesday|dienstag", "wednesday|mittwoch", "thursday|donnerstag", "friday|freitag", "saturday|samstag|sonnabend", "sunday|sonntag"]
    private static let anyDay = week.joined(separator: "|")
    private static let number: [String: Int] = {
        let l = ["one|a|an|einem|einer|ein|eine", "two|zwei", "three|drei", "four|vier", "five|fünf", "six|sechs", "seven|sieben", "eight|acht", "nine|neun", "ten|zehn"]
        var out = ["fourteen": 14, "vierzehn": 14]
        for (i, w) in l.enumerated() { for x in w.split(separator: "|") { out[String(x)] = i + 1 } }
        return out
    }()
    private static let b = #"(?<![\p{L}\d'’-])"#, e = #"(?![\p{L}\d]|['’-]\p{L})"#
    private static func any(_ s: String) -> Finder { Finder("(?i)\(b)(?:\(s))\(e)") }

    private static let quoted = Finder(#""[^"]*"|„[^“”"]*[“”"]|“[^”]*”|«[^»]*»|»[^«]*«"#)
    private static let asks = Finder("(?i)remind|erinner|sag mir|tell me|weck|wake")
    /// The person asks for themselves. A mail that they pasted can have the word "reminder" too.
    private static let asksMe = any("remind (?:me|us)|erinner[et]? (?:mich|uns)|(?:mich|uns)\(e)[^.!?\\n]*erinnern|(?:set|add|create|make|stell|stelle|setz|setze)\(e)[^.!?\\n]*(?:reminder|erinnerung)|sag mir|tell me|weck mich|wake me")
    private static let begins = any("remind (?:me|us)|erinner[et]? (?:mich|uns)")
    private static let sentence = Finder(#"(?<=[!?\n])\s*|(?<=\p{L}{2}\.)\s+"#)
    /// Words that make the day of the reminder another one than the day that is named, or more than one day.
    private static let open = any("(?:day|days|night|evening|morning|week|weeks|tag|tage|abend|woche|wochen) (?:before|vor|vorher|earlier|früher|after|nach|danach|später|later)|vorabend|vorher|davor|zuvor|beforehand|danach|"
        + "daily|weekly|täglich|wöchentlich|übernächste[nrsm]?|after next|next (?:month|year)|nächste[ns]? (?:monat|jahr)|(?:today|tomorrow|\(anyDay)) week|(?:a week|one week|fortnight) on|week (?:from|today|tomorrow)|ortszeit|utc|gmt|"
        + #"weekend|wochenende|every|jede[nmrs]?|starting|beginning|beginnend|in (?:[\p{L}\d]+ ){1,3}(?:minutes?|minuten?|hours?|stunden?|months?|monat(?:en)?|years?|jahr(?:en)?)"#)
    private static let elsewhere = Finder(#"\p{Lu}\p{L}+ time"# + e + #"|\p{Lu}\p{L}+er Zeit"# + e)
    private static let ordinal = Finder("(?i)" + b + #"(?:am|den|dem|the|on)\s+\d{1,2}(?:\.|st|nd|rd|th)(?![\p{L}\d])"#)
    private static let inMonth = Finder("(?i)" + b + #"(?:in|im|of)\s+(\p{L}{3,})"#)
    /// In front of a day it names what the reminder is about, an end, or a day that comes again: "about Monday", "bis Freitag", "every Monday".
    private static let about = Finder("(?i)" + b + "(?:of|about|by|before|until|till|after|since|from|bis|vor|nach|ab|seit|vom|zum|über|not|nicht|every|each|jede[nmrs]?|last|past|letzte[nrsm]?|first|second|third|fourth|erste[nrsm]?|zweite[nrsm]?|dritte[nrsm]?|black|good|ash|easter|cyber|herrn?|frau)"
        + #"\s+(?:the |dem |den |der )?$"#)
    /// What comes after it is told of the thing: "remind me that the bins go out on Monday".
    private static let clause = any("that|dass|because|weil")

    private static let forIt = Finder("(?i)" + b + #"(?:for|für)\s+(?:the |den )?$"#)
    private static let reminderFor = Finder(#"(?i)(?:remind(?:er)?|reminder|alarm|wecker|erinnerung|erinnere|me|mich|it|one|eine)\s+(?:for|für)\s+(?:the |den )?$"#)
    private static let hour = #"(?:at|um|gegen|by)\s+(?:half |halb |quarter |viertel )?(?:\d|noon|midnight|mittag|one|two|three|four|five|six|seven|eight|nine|ten|eleven|twelve|ein|zwei|drei|vier|fünf|sechs|sieben|acht|neun|zehn|elf|zwölf)|\d{1,2}(?:[:.]\d{2}|\s*(?:am|pm|uhr))"#
    /// "Remind me at 8 to pack for tomorrow": the time has been said, and the day comes with the thing.
    private static let timeThenThing = Finder("(?is)\(b)(?:\(hour)).*\(b)(?:to|an|of|about|zu|die|das|der)\\s")
    private static let timeNext = Finder("(?i)^[\\s,]*(?:in the morning |in the evening |früh |abend )?(?:\(hour))")
    /// What may stand between a day and "remind me" that belongs to it. Else it is the day of something else: "Tomorrow I have an exam, remind me at 8".
    private static let beside = any("\(hour)|\\d+|uhr|o['’]clock|(?:in the |am )?(?:morning|afternoon|evening|night|morgen|vormittag|mittag|nachmittag|abend|nacht)|früh|please|bitte|can|could|will|would|you|kannst|könntest|du|and|und|half|halb|past|quarter|viertel|to|vor|nach|\(number.keys.sorted().joined(separator: "|"))|eleven|twelve|elf|zwölf")
    /// "The Friday report", "book Saturday lunch", "tomorrow night's game" name a thing by its day.
    private static let dayBefore = Finder("(?i)(?:^|[,.;:!?(]|\(b)(?:on|am|for|für|me|mich|mir|us|uns|bitte|please|free|frei|and|und|or|oder|at|today|heute))\\s*$")
    private static let noun = Finder("(?i)^\\s+(?!(?:at|um|gegen|to|an|zu|that|dass|of|about|for|für|on|in|please|bitte|morning|afternoon|evening|night|noon|midday|früh|morgens?|mittags?|abends?|nachts?|vormittags?|nachmittags?|nacht|from|around|ab|and|und|or|oder|when|wenn|if|between|zwischen|early|late)\(e))\\p{L}")
    private static let whose = Finder("(?i)^(?:\\s+\\p{L}+)?['’]s\(e)")

    private static let nextWeek = "next week|(?:in der |die )?(?:nächste[nr]?|kommende[nr]?) woche"
    private static let restOfWeek = any(nextWeek)
    private static let dayOf = Finder("(?i)\(b)(?:(\(nextWeek))\\s+(?:on |am )?)?(?:(this|coming|next|diese[nm]?|kommende[nm]?|nächste[nm]?)\\s+)?(\(anyDay))(?:\\s*(?:morgen|früh|vormittag|mittag|nachmittag|abend|nacht))?(?:\\s+(\(nextWeek)))?\(e)")
    private static let inDays = Finder("(?i)\(b)in\\s+(\\d{1,3}|\(number.keys.sorted().joined(separator: "|")))\\s+(days?|tag(?:en)?|weeks?|wochen?)(?:['’]s? time)?\(e)")
    private static let afterTomorrow = any("(?:the )?day after tomorrow|übermorgen")
    private static let tomorrow = any("tomorrow|morgen")
    private static let today = any("today|tonight|this (?:morning|afternoon|evening)|heute")
    /// "Heute Morgen", "am Morgen", "guten Morgen" and "every morning" name no day after this one.
    private static let noTomorrow = Finder("(?i)\(b)(?:guten|goede|god|hver|hvar|varje|denne|deze|elke|iedere|jeden|am|heute|gestern|diesen|den|der|dem|de|in|\(anyDay))\\s+$")

    /// Who says "tomorrow" before five in the morning may mean the day that has just begun.
    private static let night = 300

    /// The one day that `text` names, said at `now`, or nil when it names none, several, or one that could be about something else.
    static func of(_ text: String, _ now: Moment) -> Said? {
        let today = now.day
        func later(_ n: Int) -> [Day] { (now.minute < night ? [today.plus(days: n - 1)] : []) + [today.plus(days: n)] }
        let all = quoted.replacing(text.precomposedStringWithCanonicalMapping) { _ in " " }
        // "Bins go out on Monday. Remind me." does not say when to remind.
        let parts = sentence.replacing(all) { _ in "\u{1}" }.components(separatedBy: "\u{1}"), mine = parts.filter(asksMe.hit), asking = mine.isEmpty ? parts.filter(asks.hit) : mine
        // Without a request for themselves nobody knows whether a line is the person's or from something that they pasted.
        if mine.isEmpty, all.trimmingCharacters(in: .whitespacesAndNewlines).contains("\n") { return nil }
        var left = (asking.isEmpty ? parts : asking).joined(separator: " ")
        let reminds = asks.hit(left)
        if !FolderDates.find(all).isEmpty || ordinal.hit(all) || elsewhere.hit(all) || inMonth.groups(all).contains(where: { $0[1].flatMap(FolderDates.month) != nil }) { return nil }
        var out: [Said] = [], sure = true
        func take(_ f: Finder, skip: (String, String, String) -> Bool = { _, _, _ in false }, thing: ([String], String, String) -> Bool = { _, _, _ in false }, _ days: ([String]) -> [Day]) {
            let line = left as NSString
            for (at, g) in f.all(in: left) {
                let before = line.substring(to: at.location), words = line.substring(with: at), after = line.substring(from: at.upperBound)
                if skip(words, before, after) { continue }
                if about.hit(before) || clause.hit(before) || whose.hit(after) { sure = false }
                if reminds, forIt.hit(before) && !reminderFor.hit(before) || timeThenThing.hit(before) && !timeNext.hit(after) { sure = false }
                if let a = begins.places(after).first, beside.replacing((after as NSString).substring(to: a.location), { _ in " " }).contains(where: { $0.isLetter || $0.isNumber }) { sure = false }
                if thing(g.map { $0 ?? "" }, before, after) { sure = false }
                out.append(Said(words: words.trimmingCharacters(in: .whitespaces), days: days(g.map { $0 ?? "" })))
                left = (left as NSString).replacingCharacters(in: at, with: String(repeating: " ", count: at.length))
            }
        }
        func next(_ n: Int, from d: Day) -> Day { d.plus(days: (n - d.weekday + 7) % 7) }
        take(afterTomorrow) { _ in later(2) }
        if open.hit(left) { return nil }
        take(inDays) { g in
            let w = g[1].lowercased(), n = Int(w) ?? number[w] ?? 0, unit = g[2].lowercased()
            // "In acht Tagen" is a week from now.
            return unit.hasPrefix("w") ? later(7 * n) : n == 8 && unit.hasPrefix("tag") ? [today.plus(days: 7), today.plus(days: 8)] : later(n)
        }
        take(dayOf, thing: { g, before, after in [g[1], g[2], g[4]].allSatisfy(\.isEmpty) && !dayBefore.hit(before) && noun.hit(after) }) { g in
            let name = g[3].lowercased(), n = (week.firstIndex { $0.split(separator: "|").contains(Substring(name)) } ?? 0) + 1, how = g[2].lowercased()
            let soon = next(n, from: today), coming = next(n, from: today.plus(days: 1))
            func each(_ l: [Day]) -> [Day] { l.reduce(into: []) { if !$0.contains($1) { $0.append($1) } } }
            // A week begins on Monday or on Sunday.
            if !g[1].isEmpty || !g[4].isEmpty { return each([1, 7].map { next(n, from: today.plus(days: 7 - (today.weekday - $0 + 7) % 7)) }) }
            if how.hasPrefix("this") || how.hasPrefix("diese") { return [soon] }
            if how == "next" || how.hasPrefix("nächst") { return [coming, coming.plus(days: 7)] }
            return how.isEmpty ? each([soon, coming]) : [coming]
        }
        take(tomorrow, skip: { w, before, after in
            w.lowercased() == "morgen" && (noTomorrow.hit(before) || (before.isBlank ? [",", "!", "."].contains(after.trimmingCharacters(in: .whitespaces).prefix(1)) : w.hasPrefix("M")))
        }) { _ in later(1) }
        take(self.today) { _ in [today] }
        return out.count == 1 && sure && !restOfWeek.hit(left) ? out[0] : nil
    }

    private static func shown(_ d: Day) -> String {
        let f = DateFormatter()
        f.locale = Locale(identifier: "en_US_POSIX"); f.timeZone = .gmt; f.dateFormat = "EEE d MMM yyyy"
        return f.string(from: Moment(d, 720).date(.gmt))
    }
    /// The day that `text` names, when a reminder `at` is not on it. "Tonight at one" is the next date.
    static func doubt(_ text: String, _ at: Moment, _ now: Moment) -> Said? {
        of(text, now).flatMap { $0.days.contains(at.day) || at.minute < 300 && $0.days.contains(at.day.plus(days: -1)) ? nil : $0 }
    }
    /// The same for the weekday alone, by the names that the phone's language data has, in a language that `of` does not read. Only where the
    /// text names one weekday and no date.
    static func weekday(_ text: String, _ at: Moment, _ now: Moment) -> Said? {
        let here = quoted.replacing(text.precomposedStringWithCanonicalMapping) { _ in " " }, days = FolderDates.weekdays(here)
        guard days.count == 1, let day = days.first, day != at.day.weekday, !dayOf.hit(here), FolderDates.find(here).isEmpty,
              let word = Finder(#"\p{L}+(?:-\p{L}+)?"#).groups(here).compactMap({ $0[0] }).first(where: { !FolderDates.weekdays($0).isEmpty }) else { return nil }
        let soon = now.day.plus(days: (day - now.day.weekday + 7) % 7)
        return Said(words: word, days: soon == now.day ? [soon, soon.plus(days: 7)] : [soon])
    }
    private static let ordinals = { let few = "first second third fourth fifth sixth seventh eighth ninth tenth eleventh twelfth thirteenth fourteenth fifteenth sixteenth seventeenth eighteenth nineteenth twentieth".split(separator: " ").map(String.init)
        return few + few.prefix(9).map { "twenty[- ]\($0)" } + ["thirtieth", "thirty[- ]first"] }()
    /// Speech recognition writes "on the fifth", and a model took that for a Friday. A thing after it, or its month, makes it another word: "on the fifth floor".
    private static let onThe = Finder("(?i)" + b + #"(?:(?:on|for) the (?:(\d{1,2})(?:st|nd|rd|th)|("# + ordinals.joined(separator: "|") + #"))|am (\d{1,2})\.)(?=\s*(?:$|[,.;!?]|(?:at|um|from|von|to|bis|in the (?:morning|afternoon|evening))(?![\p{L}\d])))"#)
    /// The day of the month that `text` names, when `at` is on another one.
    static func monthDay(_ text: String, _ at: Moment, _ now: Moment) -> Said? {
        let here = quoted.replacing(text.precomposedStringWithCanonicalMapping) { _ in " " }, all = onThe.groups(here)
        guard all.count == 1, let whole = all[0][0], FolderDates.find(here).isEmpty, !dayOf.hit(here) else { return nil }
        let n = (all[0][1] ?? all[0][3]).flatMap { Int($0) } ?? all[0][2].flatMap { w in ordinals.firstIndex { Finder("(?i)^(?:\($0))$").hit(w) } }.map { $0 + 1 } ?? 0
        guard (1...31).contains(n), at.day.day != n, let to = (0...61).lazy.map({ now.day.plus(days: $0) }).first(where: { $0.day == n }) else { return nil }
        return Said(words: whole.trimmingCharacters(in: .whitespaces), days: [to])
    }
    /// The day that `text` names when `at` is on another one, by all that this knows.
    static func other(_ text: String, _ at: Moment, _ now: Moment) -> Said? { doubt(text, at, now) ?? weekday(text, at, now) ?? monthDay(text, at, now) }

    /// What the model is told when the call is for `day` and the words say another.
    static func told(_ said: Said, _ day: Day, _ today: Day) -> String {
        return "Not set yet: the user wrote \"\(said.words)\". Today is \(shown(today)), so that is \(meant(said)), and this call says \(shown(day)). Call the tool again now with that day and the same time. "
            + "Keep \(day.iso) only when the user asked for another day than the one they wrote, such as the day before it."
    }
    /// The day that `text` names, when a look at the calendar from `from` to `to` leaves it out. Up to noon of the next day it can be the night after, and "on Monday" can be the one that is over.
    static func missed(_ text: String, _ from: Moment, _ to: Moment, _ now: Moment) -> Said? {
        of(text, now).flatMap { s in
            (s.days + s.days.map { $0.plus(days: -7) }).contains { d in let next = d.plus(days: 1); return from < Moment(next, 0) && Moment(d, 0) < to || from.day == next && from.minute < 300 && !(Moment(next, 720) < to) } ? nil : s
        }
    }
    static func toldRead(_ said: Said, _ from: Moment, _ to: Moment, _ today: Day) -> String {
        let last = to.minute == 0 && from < to ? to.day.plus(days: -1) : to.day
        return "Not read yet: the user wrote \"\(said.words)\". Today is \(shown(today)), so that is \(meant(said)), and this call reads \(shown(from.day))\(from.day < last ? " to " + shown(last) : ""). Call the tool again now for that day, with the same time if it has one. "
            + "Keep \(from.day.iso) only when the user asked for another day than the one they wrote, such as the day before it."
    }
    private static func meant(_ said: Said) -> String { said.days.map { "\(shown($0)) (\($0.iso))" }.joined(separator: " or ") }
    /// The line on the card when the model stays with its day.
    static func card(_ said: Said) -> String { "You wrote \"\(said.words)\", which is \(said.days.map(shown).joined(separator: " or "))." }
}
