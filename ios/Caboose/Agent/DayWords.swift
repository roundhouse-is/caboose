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
    private static let asks = Finder("(?i)remind|erinner|reminder|sag mir|tell me|weck|wake")
    private static let sentence = Finder(#"(?<=[!?\n])\s*|(?<=\p{L}{2}\.)\s+"#)
    /// Words that make the day of the reminder another one than the day that is named, or more than one day.
    private static let open = any("(?:day|days|night|evening|morning|week|weeks|tag|tage|abend|woche|wochen) (?:before|vor|vorher|earlier|früher|after|nach|danach|später|later)|vorabend|vorher|davor|zuvor|beforehand|danach|"
        + "daily|weekly|täglich|wöchentlich|übernächste[nrsm]?|after next|next (?:month|year)|nächste[ns]? (?:monat|jahr)|(?:today|tomorrow|\(anyDay)) week|(?:a week|one week|fortnight) on|week (?:from|today|tomorrow)|ortszeit|utc|gmt")
    private static let elsewhere = Finder(#"\p{Lu}\p{L}+ time"# + e + #"|\p{Lu}\p{L}+er Zeit"# + e)
    private static let ordinal = Finder("(?i)" + b + #"(?:am|den|dem|the|on)\s+\d{1,2}(?:\.|st|nd|rd|th)(?![\p{L}\d])"#)
    private static let inMonth = Finder("(?i)" + b + #"(?:in|im|of)\s+(\p{L}{3,})"#)
    /// In front of a day it names what the reminder is about, an end, or a day that comes again: "about Monday", "bis Freitag", "every Monday".
    private static let about = Finder("(?i)" + b + "(?:of|about|by|before|until|till|after|since|from|bis|vor|nach|ab|seit|vom|zum|über|not|nicht|every|each|jede[nmrs]?|last|past|letzte[nrsm]?|first|second|third|fourth|erste[nrsm]?|zweite[nrsm]?|dritte[nrsm]?|black|good|ash|easter|cyber|herrn?|frau)"
        + #"\s+(?:the |dem |den |der )?$"#)
    /// What comes after it is told of the thing: "remind me that the bins go out on Monday".
    private static let clause = any("that|dass|because|weil")

    private static let nextWeek = "next week|(?:in der |die )?(?:nächste[nr]?|kommende[nr]?) woche"
    private static let restOfWeek = any(nextWeek)
    private static let dayOf = Finder("(?i)\(b)(?:(\(nextWeek))\\s+(?:on |am )?)?(?:(this|coming|next|diese[nm]?|kommende[nm]?|nächste[nm]?)\\s+)?(\(anyDay))(?:\\s*(?:morgen|früh|vormittag|mittag|nachmittag|abend|nacht))?(?:\\s+(\(nextWeek)))?\(e)")
    private static let inDays = Finder("(?i)\(b)in\\s+(\\d{1,3}|\(number.keys.sorted().joined(separator: "|")))\\s+(days?|tag(?:en)?|weeks?|wochen?)(?:['’]s? time)?\(e)")
    private static let afterTomorrow = any("(?:the )?day after tomorrow|übermorgen")
    private static let tomorrow = any("tomorrow|morgen")
    private static let today = any("today|tonight|this (?:morning|afternoon|evening)|heute")
    /// "Heute Morgen", "am Morgen", "guten Morgen" and "every morning" name no day after this one.
    private static let noTomorrow = Finder("(?i)\(b)(?:guten|goede|am|heute|gestern|diesen|den|der|dem|de|in|\(anyDay))\\s+$")

    /// The one day that `text` names, said on `today`, or nil when it names none, several, or one that could be about something else.
    static func of(_ text: String, _ today: Day) -> Said? {
        let all = quoted.replacing(text.precomposedStringWithCanonicalMapping) { _ in " " }
        // "Bins go out on Monday. Remind me." does not say when to remind.
        let parts = sentence.replacing(all) { _ in "\u{1}" }.components(separatedBy: "\u{1}"), asking = parts.filter(asks.hit)
        var left = (asking.isEmpty ? parts : asking).joined(separator: " ")
        if !FolderDates.find(all).isEmpty || ordinal.hit(all) || elsewhere.hit(all) || inMonth.groups(all).contains(where: { $0[1].flatMap(FolderDates.month) != nil }) { return nil }
        var out: [Said] = [], sure = true
        func take(_ f: Finder, skip: (String, String, String) -> Bool = { _, _, _ in false }, _ days: ([String]) -> [Day]) {
            let line = left as NSString
            for (at, g) in f.all(in: left) {
                let before = line.substring(to: at.location), words = line.substring(with: at)
                if skip(words, before, line.substring(from: at.upperBound)) { continue }
                if about.hit(before) || clause.hit(before) { sure = false }
                out.append(Said(words: words.trimmingCharacters(in: .whitespaces), days: days(g.map { $0 ?? "" })))
                left = (left as NSString).replacingCharacters(in: at, with: String(repeating: " ", count: at.length))
            }
        }
        func next(_ n: Int, from d: Day) -> Day { d.plus(days: (n - d.weekday + 7) % 7) }
        take(afterTomorrow) { _ in [today.plus(days: 2)] }
        if open.hit(left) { return nil }
        take(inDays) { g in
            let w = g[1].lowercased(), n = Int(w) ?? number[w] ?? 0, unit = g[2].lowercased()
            // "In acht Tagen" is a week from now.
            return unit.hasPrefix("w") ? [today.plus(days: 7 * n)] : n == 8 && unit.hasPrefix("tag") ? [today.plus(days: 7), today.plus(days: 8)] : [today.plus(days: n)]
        }
        take(dayOf) { g in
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
        }) { _ in [today.plus(days: 1)] }
        take(self.today) { _ in [today] }
        return out.count == 1 && sure && !restOfWeek.hit(left) ? out[0] : nil
    }

    private static func shown(_ d: Day) -> String {
        let f = DateFormatter()
        f.locale = Locale(identifier: "en_US_POSIX"); f.timeZone = .gmt; f.dateFormat = "EEE d MMM yyyy"
        return f.string(from: Moment(d, 720).date(.gmt))
    }
    /// The day that `text` names, when a reminder `at` is not on it. "Tonight at one" is the next date.
    static func doubt(_ text: String, _ at: Moment, _ today: Day) -> Said? {
        of(text, today).flatMap { $0.days.contains(at.day) || at.minute < 300 && $0.days.contains(at.day.plus(days: -1)) ? nil : $0 }
    }
    /// What the model is told when the call is for `day` and the words say another.
    static func told(_ said: Said, _ day: Day, _ today: Day) -> String {
        return "Not set yet: the user wrote \"\(said.words)\". Today is \(shown(today)), so that is \(meant(said)), and this call says \(shown(day)). Call the tool again now with that day and the same time. "
            + "Keep \(day.iso) only when the user asked for another day than the one they wrote, such as the day before it."
    }
    /// The day that `text` names, when a look at the calendar from `from` to `to` leaves it out. Up to noon of the next day it can be the night after.
    static func missed(_ text: String, _ from: Moment, _ to: Moment, _ today: Day) -> Said? {
        of(text, today).flatMap { s in
            s.days.contains { d in let next = d.plus(days: 1); return from < Moment(next, 0) && Moment(d, 0) < to || from.day == next && from.minute < 300 && !(Moment(next, 720) < to) } ? nil : s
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
