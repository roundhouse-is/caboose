import Foundation

/// Your people as they follow from the entries of the folder, see docs/design/your-people.md. A person is an entry of the kind `person`, and all that
/// is known of them points at it with `FolderEntry.about`. The cases are in people.json, which both apps are held to. Pure. The same as `People`
/// of the Android app.
nonisolated enum People {
    static let name = "Your people"
    /// Why no mail, paper or reading goes into this folder.
    static let only = "Your people holds only what you write there."
    /// The kinds that only Your people has. The rest of the app draws and reminds of none of them.
    static let kinds: Set<FolderEntry.Kind> = [.date, .like, .allergy, .next, .owe]

    /// The labels of a date. The value of a birthday is a `Birth.value`.
    static let birthday = "birthday", once = "once", yearly = "yearly"
    /// The label of what was ticked off. Its value is the day of that.
    static let done = "done"
    /// The label of a person who is off the list and out of the chats.
    static let away = "away"

    /// Coming up looks so many days ahead.
    static let soon = 14
    /// So near, a day is shown with its weekday.
    private static let near = 31, far = 300
    /// From so many people on, the list has a search field.
    static let many = 8
    private static let oldest = 130, age = "age:"

    /// One line: what it is, more about it, and where it is from. `id` is the entry that a tap opens.
    struct Row: Equatable, Identifiable, Sendable { let id: Int, title: String; var line = "", extra = "" }
    /// A part of a page under its heading. With `ticks` each row has a box to tick off.
    struct Part: Equatable, Sendable { let head: String, rows: [Row]; var ticks = false }
    struct Page: Equatable, Sendable { let role: String, moment: Row?, parts: [Part] }
    /// Something that comes, or that is late.
    private struct Coming { let day: Day, line: String, row: Row }

    // MARK: Birthdays and ages

    /// `value` is a day as 1950-06-14, --06-14, 2021-05 or 2021, or an age as age:5. `echo` says what was understood.
    struct Birth: Equatable, Sendable { let value: String, echo: String }

    private static let months = ["january", "february", "march", "april", "may", "june", "july", "august", "september", "october", "november", "december"]
    private static func month(_ w: some StringProtocol) -> Int? { w.count < 3 ? nil : months.firstIndex { $0.hasPrefix(w.lowercased()) }.map { $0 + 1 } }
    private static func two(_ n: Int) -> String { n < 10 ? "0\(n)" : "\(n)" }

    /// What the person typed as a birthday or an age, or nil when it is neither. `monthFirst`: the region writes 6/14/2019.
    static func birth(_ text: String, today: Day, monthFirst: Bool = false) -> Birth? {
        var t = text.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        while t.hasSuffix(".") { t.removeLast() }
        func full(_ y: Int?, _ m: Int?, _ d: Int?) -> Birth? {
            guard let m, let d, let day = Day(String(format: "%04d-%02d-%02d", y ?? 2020, m, d)) else { return nil }
            guard let y else { return known("--\(two(m))-\(two(d))", today) }
            return day <= today && y > today.year - oldest ? known(day.iso, today) : nil
        }
        func n(_ s: Substring?) -> Int? { s.flatMap { Int($0) } }
        if let m = t.wholeMatch(of: /([0-9]{4})-([0-9]{1,2})-([0-9]{1,2})/) { return full(n(m.1), n(m.2), n(m.3)) }
        if let m = t.wholeMatch(of: /([0-9]{1,2})([.\/])([0-9]{1,2})(?:[.\/]([0-9]{4}))?/) {
            let us = monthFirst && m.2 == "/"
            return full(n(m.4), n(us ? m.1 : m.3), n(us ? m.3 : m.1))
        }
        if let m = t.wholeMatch(of: /([0-9]{1,2})(?:st|nd|rd|th|\.)?\s+(?:of\s+)?(\p{L}+)\.?,?(?:\s+([0-9]{4}))?/), let mo = month(m.2) { return full(n(m.3), mo, n(m.1)) }
        if let m = t.wholeMatch(of: /(\p{L}+)\.?\s+([0-9]{1,2})(?:st|nd|rd|th)?,?(?:\s+([0-9]{4}))?/) { return full(n(m.3), month(m.1), n(m.2)) }
        if let m = t.wholeMatch(of: /(\p{L}+)\.?\s+([0-9]{4})/) {
            guard let mo = month(m.1), let y = n(m.2), (y, mo) <= (today.year, today.month), y > today.year - oldest else { return nil }
            return known(String(format: "%04d-%02d", y, mo), today)
        }
        if t.wholeMatch(of: /[0-9]{4}/) != nil, let y = Int(t) { return y > today.year - oldest && y <= today.year ? known(t, today) : nil }
        if let m = t.wholeMatch(of: /([0-9]{1,3})(?:\s+years?(?:\s+old)?)?/), let a = n(m.1), a < oldest { return Birth(value: "\(age)\(a)", echo: "\(a) now. Caboose counts on from today") }
        return nil
    }
    private static func known(_ value: String, _ today: Day) -> Birth {
        let a = age(value, said: today, today: today)
        return Birth(value: value, echo: a.isEmpty ? "\(born(value)), year not known" : "\(born(value)), \(a) now")
    }

    /// The month and the day of `value`, when both are known.
    private static func monthDay(_ value: String) -> (month: Int, day: Int)? {
        if value.hasPrefix("--") { let p = value.dropFirst(2).split(separator: "-"); return p.count == 2 ? Int(p[0]).flatMap { m in Int(p[1]).map { (m, $0) } } : nil }
        return FolderCheck.date(value).map { ($0.month, $0.day) }
    }
    private static func title(_ month: Int) -> String { months[month - 1].prefix(1).uppercased() + months[month - 1].dropFirst() }
    /// "14 June 2019", "14 June", "May 2021" or "2021".
    private static func born(_ value: String) -> String {
        if value.hasPrefix(age) { return String(value.dropFirst(age.count)) }
        if value.hasPrefix("--") { return monthDay(value).map { "\($0.day) \(title($0.month))" } ?? "" }
        if value.count == 7, let m = Int(value.suffix(2)), (1...12).contains(m) { return "\(title(m)) \(value.prefix(4))" }
        return value.count == 4 ? value : Day(value)?.long ?? ""
    }
    /// What the person types to say `value` again.
    static func typed(_ value: String) -> String { born(value) }

    /// The age on `today` in words, blank when no year is known. An age that was said on `said` goes on by the months since then.
    static func age(_ value: String, said: Day, today: Day) -> String {
        let years: ClosedRange<Int>
        if value.hasPrefix("--") || value.isEmpty { return "" }
        if value.hasPrefix(age) {
            guard let n = Int(value.dropFirst(age.count)) else { return "" }
            let m = max(0, 12 * (today.year - said.year) + today.month - said.month), whole = n + m / 12
            years = whole...(m % 12 == 0 ? whole : whole + 1)
        } else if value.count == 4 {
            guard let y = Int(value) else { return "" }
            years = (today.year - y - 1)...(today.year - y)
        } else if value.count == 7 {
            guard let y = Int(value.prefix(4)), let m = Int(value.suffix(2)) else { return "" }
            let n = today.year - y
            years = today.month == m ? (n - 1)...n : today.month < m ? (n - 1)...(n - 1) : n...n
        } else {
            guard let b = FolderCheck.date(value) else { return "" }
            let n = today.year - b.year
            years = on(b.month, b.day, today.year) > today ? (n - 1)...(n - 1) : n...n
        }
        if years.upperBound < 1 { return "under 1" }
        let from = max(0, years.lowerBound)
        return from == years.upperBound ? "\(from)" : "\(from) or \(years.upperBound)"
    }

    /// The day in `year`, where 29 February is the 28th in most years.
    private static func on(_ month: Int, _ day: Int, _ year: Int) -> Day {
        Day(String(format: "%04d-%02d-%02d", year, month, day)) ?? Day(String(format: "%04d-%02d-01", year, month))!.plus(days: -1, months: 1)
    }
    /// The next time that `value` comes round, today included, or nil when its day is not known.
    static func next(_ value: String, today: Day) -> Day? {
        guard let (m, d) = monthDay(value) else { return nil }
        let this = on(m, d, today.year)
        return this >= today ? this : on(m, d, today.year + 1)
    }

    // MARK: The folder

    /// One person of the list, or somebody `close` to one, with what is known of them.
    struct Person: Identifiable, Sendable {
        let entry: FolderEntry, dates: [FolderEntry], likes: [FolderEntry], allergies: [FolderEntry], next: [FolderEntry], owe: [FolderEntry], close: [Person]
        var id: Int { entry.id }
        var birthday: FolderEntry? { dates.first { $0.label == People.birthday } }
        var away: Bool { entry.label == People.away }
        /// "Your partner", from "my partner" as it was typed.
        var role: String {
            let w = entry.words.trimmingCharacters(in: .whitespacesAndNewlines), r = w.lowercased().hasPrefix("my ") ? "Your " + w.dropFirst(3) : w
            return People.upper(r)
        }
        /// The name, or for somebody without one what they are, such as Mother.
        var name: String { let n = entry.value.trimmingCharacters(in: .whitespacesAndNewlines); return n.isEmpty ? role : n }
        var named: Bool { !entry.value.isBlank }
        func open(_ l: [FolderEntry]) -> [FolderEntry] { l.filter { $0.label != People.done } }
        var done: [FolderEntry] { (next + owe).filter { $0.label == People.done }.sorted { ($0.value, $0.id) > ($1.value, $1.id) } }
        /// This person and all that goes with them, for Take it out.
        var all: [FolderEntry] { [entry] + dates + allergies + likes + next + owe + close.flatMap(\.all) }
    }

    /// `sure` is the one that is meant, on whose page `close` stands when it is somebody close to them. `maybe` are several, and `away` says that
    /// one who is put away may be meant.
    struct Named: Sendable { var sure: Person?, close: Person?, maybe: [Person] = [], away = false; var none: Bool { sure == nil && maybe.isEmpty && !away } }

    /// A birthday with its `day`: `name` is whose, `title` says it, and `from` says to whom they are close. `entry` is the line of the birthday,
    /// `who` the entry of the person.
    struct Birthday: Sendable { let entry: Int, who: FolderEntry, name: String, day: Day, title: String, from: String }

    struct Book: Sendable {
        private let today: Day, zone: TimeZone
        private let everybody: [Person]
        /// The list from A to Z, and those who are put away.
        let people: [Person], away: [Person]
        private var moments: [(Person, Coming)] = []

        init(_ entries: [FolderEntry], today: Day, zone: TimeZone = .current) {
            self.today = today; self.zone = zone
            let held = entries.filter { !$0.gone }.sorted { $0.id < $1.id }, about = Dictionary(grouping: held) { $0.about ?? 0 }
            func person(_ e: FolderEntry, _ deep: Bool) -> Person {
                let l = about[e.id] ?? []
                func of(_ k: FolderEntry.Kind) -> [FolderEntry] { l.filter { $0.kind == k } }
                return Person(entry: e, dates: of(.date), likes: of(.like), allergies: of(.allergy), next: of(.next), owe: of(.owe), close: deep ? of(.person).map { person($0, false) } : [])
            }
            everybody = (about[0] ?? []).filter { $0.kind == .person }.map { person($0, true) }.sorted { (People.flat($0.name), $0.id) < (People.flat($1.name), $1.id) }
            people = everybody.filter { !$0.away }; away = everybody.filter(\.away)
            moments = people.compactMap { p in soon(p, whole: true).map { (p, $0) } }.sorted { a, b in (a.1.day, People.flat(a.0.name), a.0.id) < (b.1.day, People.flat(b.0.name), b.0.id) }
        }

        /// The one who has the whole `name`, also close to somebody or put away. A first name alone is somebody of the list with the birthday
        /// `birth`, or the only one of that name who has none yet.
        func has(_ name: String, _ birth: String = "") -> Person? {
            let all = everybody.flatMap { [$0] + $0.close }.filter(\.named), said = People.named(name)
            if let p = all.first(where: { People.named($0.name) == said }) { return p }
            let l = said.count == 1 ? all.filter { People.named($0.name).first == said[0] } : []
            return l.first { !birth.isEmpty && $0.birthday?.value.suffix(5) == birth.suffix(5) } ?? (l.count == 1 && l[0].birthday == nil ? l[0] : nil)
        }

        func person(_ id: Int) -> Person? { everybody.first { $0.id == id } }
        /// The person whose page the entry `id` is on.
        func of(_ id: Int) -> Person? { everybody.first { p in p.all.contains { $0.id == id } } }

        /// The first name where nobody else on the list has it, else the whole name. "Aunt Vera" stays whole.
        func short(_ p: Person) -> String {
            guard let first = People.first(p.name) else { return p.name }
            return everybody.contains { $0.id != p.id && People.flat(People.first($0.name) ?? $0.name) == People.flat(first) } ? p.name : first
        }

        /// One row for each person with something in the next `soon` days, the soonest of it.
        /// The next birthday of everybody on the list and of those close to them, by day. The day of the birth is none.
        var birthdays: [Birthday] {
            people.flatMap { p in ([p] + p.close).compactMap { x -> Birthday? in
                guard let b = x.birthday, let d = People.next(b.value, today: today) else { return nil }
                let t = turning(b, d)
                if t == People.bornToday { return nil }
                let name = x.named || x.id == p.id ? x.name : "\(short(p))'s \(People.lower(x.name))"
                return Birthday(entry: b.id, who: x.entry, name: name, day: d, title: t == "Birthday" ? "\(name)'s birthday" : "\(name) \(People.lower(t))", from: x.id == p.id ? "" : "Close to \(p.name)")
            } }.sorted { ($0.day, People.flat($0.name), $0.entry) < ($1.day, People.flat($1.name), $1.entry) }
        }
        var coming: [Row] { moments.map { Row(id: $0.id, title: short($0), line: $1.line) } }
        var all: [Row] { people.map(row) }
        /// What stands in one line about the folder.
        var stand: String { moments.first.map { "\(short($0.0)): \($0.1.line)" } ?? (people.isEmpty ? "Nobody here yet" : people.count == 1 ? "1 person" : "\(people.count) people") }

        private func row(_ p: Person) -> Row {
            let named = p.close.filter(\.named), names = named.isEmpty && p.role.isEmpty ? p.close : named
            let near = p.birthday.flatMap { People.next($0.value, today: today) }.flatMap { d in today.days(to: d) <= People.near && !moments.contains { $0.0.id == p.id } ? d : nil }
            return Row(id: p.id, title: p.name, line: names.isEmpty ? p.role : names.map(aged).joined(separator: ". "), extra: near.map { "Birthday \(day($0))" } ?? "")
        }

        /// Those of the list and of those put away that every word of `text` fits.
        func find(_ text: String) -> [Row] {
            let words = People.flat(text).split { " ,;".contains($0) }
            if words.isEmpty { return [] }
            return everybody.filter { p in
                let l = People.flat(p.all.filter { $0.label != People.done }.map { "\($0.kind == .person ? $0.value : "") \($0.words)" }.joined(separator: " "))
                return words.allSatisfy { l.contains($0) }
            }.map { $0.away ? Row(id: $0.id, title: $0.name, line: "Put away") : row($0) }
        }

        func page(_ p: Person) -> Page {
            let own = soon(p, whole: false)
            func steps(_ l: [FolderEntry]) -> [Row] {
                p.open(l).sorted { ($0.due.isEmpty ? "9" : $0.due, $0.id) < ($1.due.isEmpty ? "9" : $1.due, $1.id) }.map { Row(id: $0.id, title: $0.words, line: by($0) ?? wrote($0)) }
            }
            let dates = p.dates.filter { $0.id != own?.row.id }
            func at(_ e: FolderEntry) -> Day { (e.label == People.once ? FolderCheck.date(e.value) : People.next(e.value, today: today)) ?? today }
            let other = dates.filter { $0.label != People.birthday }
            let future = other.filter { at($0) >= today }.sorted { (at($0), $0.id) < (at($1), $1.id) }
            let past = other.filter { at($0) < today }.sorted { at($0) == at($1) ? $0.id < $1.id : at($0) > at($1) }
            return Page(role: p.named ? p.role : "", moment: own?.row, parts: [
                Part(head: "For next time", rows: steps(p.next), ticks: true),
                Part(head: "Open between you", rows: steps(p.owe), ticks: true),
                Part(head: "Close to \(short(p))", rows: p.close.map(close)),
                Part(head: "Dates", rows: (dates.filter { $0.label == People.birthday } + future + past).map(date)),
                Part(head: "Allergies", rows: p.allergies.map { Row(id: $0.id, title: $0.words) }),
                Part(head: "Likes", rows: p.likes.map { Row(id: $0.id, title: $0.words) }),
                Part(head: "", rows: p.done.isEmpty ? [] : [Row(id: 0, title: "Done", line: "\(p.done.count)")]),
            ].filter { !$0.rows.isEmpty })
        }

        private func close(_ c: Person) -> Row {
            let relation = c.named ? c.role : ""
            guard let b = c.birthday else { return Row(id: c.id, title: aged(c), line: relation) }
            func both(_ s: String, _ sep: String) -> String { relation.isEmpty ? People.upper(s) : relation + sep + s }
            let line = if let d = People.next(b.value, today: today), today.days(to: d) <= People.soon { both(People.upper(turns(b, d)), ". ") }
                else if b.value.hasPrefix(People.age) { both(saidAge(b), ". ") }
                else if b.value.hasPrefix("--") { both("birthday \(People.born(b.value))", ", ") }
                else { both("born \(People.born(b.value))", ", ") }
            return Row(id: c.id, title: aged(c), line: line)
        }
        private func aged(_ c: Person) -> String { let a = c.birthday.map(ageOf) ?? ""; return c.name + (a.isEmpty ? "" : ", \(a)") }
        private func ageOf(_ b: FolderEntry) -> String { People.age(b.value, said: Day(b.at, zone), today: today) }
        private func saidAge(_ b: FolderEntry) -> String { let d = Day(b.at, zone); return "You wrote \"\(b.value.dropFirst(People.age.count))\" in \(People.title(d.month)) \(d.year)" }

        /// What the sheet of one line says of it, over `wrote`.
        func details(_ e: FolderEntry) -> [String] {
            if e.kind == .person {
                let p = everybody.flatMap { $0.close + [$0] }.first { $0.id == e.id }
                let b = p?.birthday.map { date($0) }.map { "\($0.title): \($0.line)" }
                return [p.flatMap { $0.named && !$0.role.isEmpty ? $0.role : nil }, b].compactMap(\.self)
            }
            return e.kind == .date ? [date(e).line] : [by(e)].compactMap(\.self)
        }

        private func date(_ e: FolderEntry) -> Row {
            let comes = People.next(e.value, today: today)
            let title = e.label != People.birthday ? e.words : e.value.hasPrefix(People.age) ? "Age" : comes == nil ? "Born" : "Birthday"
            let line: String
            if e.label == People.birthday {
                let age = ageOf(e)
                if e.value.hasPrefix(People.age) { line = "\(age). \(saidAge(e))" }
                else if let d = comes, today.days(to: d) <= People.near { line = day(d) + (age.isEmpty ? "" : ", " + People.lower(turning(e, d))) }
                else { line = People.born(e.value) + (age.isEmpty ? "" : ", \(age) now") }
            } else if e.label == People.yearly {
                line = (comes.map { today.days(to: $0) <= People.near ? day($0) : $0.short } ?? "") + ", every year"
            } else { line = FolderCheck.date(e.value).map { day($0) + time(e) } ?? e.value }
            return Row(id: e.id, title: title, line: line)
        }
        private func time(_ e: FolderEntry) -> String { FolderCheck.time(e.value).map { ", " + String(format: "%02d:%02d", $0.hour, $0.minute) } ?? "" }

        /// The first that comes for `p` within `soon` days. With `whole` also the birthdays of those close to them and what is due.
        private func soon(_ p: Person, whole: Bool) -> Coming? {
            var l: [Coming] = []
            func ahead(_ d: Day) -> Int { today.days(to: d) }
            for e in p.dates {
                guard let d = e.label == People.once ? FolderCheck.date(e.value) : People.next(e.value, today: today), (0...People.soon).contains(ahead(d)) else { continue }
                let on = People.upper(near(d)) + (e.label == People.once ? time(e) : ""), born = People.born(e.value)
                if e.label == People.birthday {
                    let t = turning(e, d)
                    l.append(Coming(day: d, line: turns(e, d), row: t == People.bornToday ? Row(id: e.id, title: t, line: born) : Row(id: e.id, title: t, line: on, extra: ageOf(e).isEmpty ? "" : "Born \(born)")))
                } else {
                    l.append(Coming(day: d, line: "\(e.words), \(near(d))" + (d == today && e.label == People.once ? time(e) : ""), row: Row(id: e.id, title: e.words, line: on, extra: wrote(e))))
                }
            }
            if whole {
                for c in p.close {
                    guard let b = c.birthday, let d = People.next(b.value, today: today), ahead(d) <= People.soon else { continue }
                    let t = turns(b, d)
                    l.append(Coming(day: d, line: c.name + (ageOf(b).isEmpty ? ", " : " ") + People.lower(t), row: Row(id: b.id, title: c.name)))
                }
                for e in p.open(p.next) + p.open(p.owe) {
                    guard let d = FolderCheck.date(e.due), ahead(d) <= People.soon else { continue }
                    l.append(Coming(day: d, line: "\(e.words), " + (d < today ? "was due \(day(d))" : near(d)), row: Row(id: e.id, title: e.words)))
                }
            }
            // The first of those on one day.
            return l.reduce(nil) { a, b in a.map { b.day < $0.day ? b : $0 } ?? b }
        }

        /// "Turns 8", "Birthday" when the year is not known, or "Born today" on the first day.
        private func turning(_ b: FolderEntry, _ d: Day) -> String {
            if ageOf(b).isEmpty { return "Birthday" }
            let n = d.year - (Int(b.value.prefix(4)) ?? 0)
            return n == 0 ? People.bornToday : "Turns \(n)"
        }
        /// "Turns 8 on Sun 3 Jan", or "Birthday today".
        private func turns(_ b: FolderEntry, _ d: Day) -> String {
            let t = turning(b, d)
            return t == People.bornToday ? t : t + (today.days(to: d) > 1 ? " on " : " ") + near(d)
        }
        private func by(_ e: FolderEntry) -> String? { FolderCheck.date(e.due).map { $0 < today ? "Was due \(day($0))" : "By \(near($0))" } }
        private func near(_ d: Day) -> String { switch today.days(to: d) { case 0: "today"; case 1: "tomorrow"; default: day(d) } }
        /// The year stands only where the day alone would be taken for another one.
        private func day(_ d: Day) -> String {
            let s = "\(d.full.prefix(3)) \(d.day) \(People.title(d.month).prefix(3))"
            return (0...People.far).contains(today.days(to: d)) || d < today && d.year == today.year ? s : "\(s) \(d.year)"
        }
        /// Where a line is from.
        func wrote(_ e: FolderEntry) -> String { "You wrote this \(on(e.at))" }
        /// The same of a private note, and when it was changed on another day.
        func wrote(_ n: PrivateNote) -> String { "You wrote this \(on(n.at))" + (n.changed.map { on($0) == on(n.at) ? "" : ", changed \(on($0))" } ?? "") }
        private func on(_ t: Date) -> String { let d = Day(t, zone); return d == today ? "today" : "on \(day(d))" }
        func ticked(_ e: FolderEntry) -> String { FolderCheck.date(e.value).map { "Ticked off \(day($0))" } ?? "" }

        /// Those of the list that `text` looks for, and then those that it names, themselves or somebody close to them.
        func asked(_ text: String) -> [Int] {
            let on = Set(people.map(\.id)); var seen = Set<Int>()
            return (find(text).map(\.id) + there(text).map(\.id)).filter { on.contains($0) && seen.insert($0).inserted }
        }

        /// Those of the list that `text` names, themselves or by somebody close to them.
        func there(_ text: String) -> [Person] {
            let said = Set(People.words(text))
            // The first name, or another part of a name that is no small word such as "de". "Sams" is of Sam in some languages.
            func names(_ p: Person) -> Bool {
                People.words(p.name).filter { !People.titles.contains($0) }.enumerated().contains { i, n in (i == 0 || n.count > 3) && (said.contains(n) || said.contains(n + "s")) }
            }
            let l = people.filter { names($0) || $0.close.contains(where: names) }
            // "Anna Keller" is not the other Anna.
            let whole = l.filter { let n = People.named($0.name); return n.count > 1 && said.isSuperset(of: n) }
            return l.filter { p in whole.contains { $0.id == p.id } || !whole.contains { People.named($0.name).first == People.named(p.name).first } }
        }

        /// Whether `text` has a name of `p`, or of somebody close to them, as a name: two parts of it, or the first one with a capital inside a sentence. "Will it rain" names nobody, and a family
        /// name alone, such as Keller or Koch, only after a title.
        func written(_ p: Person, _ text: String) -> Bool {
            let said = Set(People.words(text)), whole = text as NSString
            func names(_ parts: [String], _ w: String) -> Bool { parts.contains { w == $0 || w == $0 + "s" } }
            return ([p] + p.close).filter(\.named).contains { x in
                let parts = People.words(x.name).filter { !People.titles.contains($0) }
                if parts.count(where: { said.contains($0) || said.contains($0 + "s") }) > 1 { return true }
                return People.word.places(text).contains { r in
                    let w = whole.substring(with: r), before = whole.substring(to: r.location).trimmingCharacters(in: .whitespacesAndNewlines)
                    // "In May" is the month more often than a friend.
                    let titled = People.words(before).last.map(People.titles.contains) ?? false
                    guard w.first?.isUppercase == true, FolderDates.month(w) == nil, let last = before.last, titled || !".!?".contains(last) else { return false }
                    return names(titled ? parts : Array(parts.prefix(1)), People.flat(w))
                }
            }
        }

        /// Whom a `name` in the message `text` means, themselves or somebody close to them.
        func named(_ name: String, _ text: String) -> Named {
            let said = People.named(name)
            if said.isEmpty { return Named() }
            func fits(_ n: String) -> Bool { let l = People.named(n); return said.allSatisfy { x in l.contains { People.same(x, $0) } } && (said.count > 1 || l.first.map { People.same(said[0], $0) } == true || said[0].count > 3) }
            var hits: [(p: Person, close: Person?)] = everybody.flatMap { p in (fits(p.name) ? [(p, nil)] : []) + p.close.filter { $0.named && fits($0.name) }.map { (p, $0) } }
            // "Anna Keller" may be told as Anna.
            if hits.count > 1 {
                let t = People.words(text), one = hits.filter { h in let l = People.named((h.close ?? h.p).name); return l.count > 1 && l.allSatisfy { n in t.contains { People.same($0, n) } } }
                if one.count == 1 { hits = one }
            }
            if hits.count == 1 { return hits[0].p.away ? Named(away: true) : Named(sure: hits[0].p, close: hits[0].close) }
            if hits.isEmpty {
                let role = people.filter { !$0.entry.words.isBlank && People.named($0.entry.words) == said }
                if role.count == 1 { return Named(sure: role[0]) }
                // The list has "Ada", and the message says "Ada Lovelace".
                hits = everybody.filter { p in let l = People.named(p.name); return !l.isEmpty && l.allSatisfy { n in said.contains { People.same($0, n) } } }.map { ($0, nil) }
            }
            var seen = Set<Int>()
            return Named(maybe: hits.map(\.p).filter { !$0.away && seen.insert($0.id).inserted }, away: hits.contains { $0.p.away })
        }

        /// What a chat gets to read, a line each, with those of `first` before all others. Nobody who is put away and nothing that is done is in it.
        func told(_ first: [Int] = [], /** Nobody but them. */ alone: Bool = false) -> [String] {
            var seen = Set<Int>()
            let order = (first.compactMap(person).filter { !$0.away } + (alone ? [] : moments.map(\.0) + people)).filter { seen.insert($0.id).inserted }
            return order.flatMap { p -> [String] in
                func birth(_ b: FolderEntry) -> String { let a = ageOf(b); return b.value.hasPrefix(People.age) ? a : People.born(b.value) + (a.isEmpty ? "" : ", \(a) now") }
                func due(_ e: FolderEntry) -> String { e.words + (FolderCheck.date(e.due).map { ", by \($0.long)" } ?? "") }
                func words(_ e: FolderEntry) -> String { e.words.trimmingCharacters(in: .whitespacesAndNewlines) }
                var l: [String] = []
                for c in p.close {
                    let b = c.birthday.map { ($0.value.hasPrefix(People.age) ? "" : "born ") + birth($0) } ?? ""
                    l.append("Close to them: " + [c.name, c.named ? words(c.entry) : "", b].filter { !$0.isEmpty }.joined(separator: ", "))
                }
                if let b = p.birthday { l.append((b.value.hasPrefix(People.age) ? "Age: " : "Birthday: ") + birth(b)) }
                for e in p.dates where e.label != People.birthday { if let d = FolderCheck.date(e.value) { l.append("\(e.words): " + (e.label == People.yearly ? "every year on \(d.short)" : d.long + time(e))) } }
                l += p.allergies.map { "Allergies: \($0.words)" } + p.likes.map { "Likes: \($0.words)" } + p.open(p.next).map { "For next time: \(due($0))" } + p.open(p.owe).map { "Open between them and the user: \(due($0))" }
                return [p.name + (p.entry.words.isBlank || !p.named ? "" : ": \(words(p.entry))")] + l.map { "- \($0)" }
            }
        }
    }

    private static let word = Finder(#"[\p{L}\p{N}]+"#)
    /// For the tail of the first message of a chat, as `HealthFacts.hint`: a question names a friend, and not the folder `name`.
    static func hint(_ name: String) -> String { "\n\n[The user keeps notes about friends and family in their folder \(MailText.header(name)): birthdays, children, what they like, what is open between them. When the message is about somebody the user knows, read that folder with the folder tool before you answer or ask. For anything else leave it closed.]" }

    private static let titles: Set<String> = ["aunt", "uncle", "auntie", "grandma", "grandpa", "granny", "nana", "mr", "mrs", "ms", "miss", "dr", "prof", "frau", "herr", "tante", "onkel", "oma", "opa"]
    private static func first(_ name: String) -> String? {
        let p = name.split(separator: " ")
        guard p.count == 2 else { return nil }
        var t = flat(String(p[0]))
        while t.hasSuffix(".") { t.removeLast() }
        return titles.contains(t) ? nil : String(p[0])
    }
    static func flat(_ s: String) -> String { s.folding(options: [.diacriticInsensitive, .caseInsensitive], locale: Locale(identifier: "en")).lowercased().trimmingCharacters(in: .whitespacesAndNewlines) }
    private static let pronouns: Set<String> = ["he", "she", "they", "him", "her", "it", "er", "sie", "es", "ihm", "ihn", "ihr"]
    private static let mine: Set<String> = ["my", "our", "mein", "meine", "meiner", "meinem", "meinen", "unser", "unsere"]
    /// The words of a name, without "Aunt" and "my", unless there is nothing else.
    fileprivate static func named(_ s: String) -> [String] { let l = words(s).filter { !mine.contains($0) }, n = l.filter { !titles.contains($0) }; return n.isEmpty ? l : n }
    /// `said` is `name`, also with the s of "Sams".
    fileprivate static func same(_ said: String, _ name: String) -> Bool { said == name || said == name + "s" }
    static func alike(_ said: String, _ name: String) -> Bool { let a = named(said), b = named(name); return !a.isEmpty && a.count == b.count && zip(a, b).allSatisfy(same) }
    /// What of `name` can be a name: "Nora" of "my friend Nora".
    static func proper(_ name: String) -> String { name.split(separator: " ").filter { $0.first?.isUppercase == true && !mine.union(pronouns).contains(flat(String($0))) }.joined(separator: " ") }
    static func words(_ s: String) -> [String] { flat(s).split { !$0.isLetter && !$0.isNumber }.map(String.init).filter { $0 != "s" } }
    fileprivate static let bornToday = "Born today"
    fileprivate static func lower(_ s: String) -> String { s.prefix(1).lowercased() + s.dropFirst() }
    static func upper(_ s: String) -> String { s.prefix(1).uppercased() + s.dropFirst() }
}

/// What the person writes into Your people. No mailbox and no model has a part in it, so nothing is asked after a change. What is taken out
/// leaves the iPhone at once: nothing reads it a second time, so no mark has to keep it away. The same as `PeopleWork` of the Android app.
extension FolderWork {
    struct PeopleWas {
        let entries: [FolderEntry], added: [Int]
        /// The private notes that changed or went, and the new ones.
        var notes: [PrivateNote] = [], newNotes: [Int] = []
    }
    /// The `about` of an added entry that is about the first added one, which has no number before.
    nonisolated static let first = -1

    /// Your people, made once. One that was closed is given as it is.
    @discardableResult func startPeople() -> Folder {
        let all = store.everyFolder.filter { $0.isPeople && ($0.state == .kept || $0.state == .closed) }
        if let f = all.first(where: { $0.state == .kept }) ?? all.first { return f }
        let f = Folder(name: People.name, at: now())
        f.kindName = Folder.people; f.recipe = Recipes.builtin(Folder.people).map(Recipes.text) ?? ""; f.state = .kept; f.said = Folder.none
        store.context.insert(f); store.number(f); save()
        return f
    }
    /// Writes `change` over the entries with their numbers, adds `add` and drops `drop` in one go. Gives what `undoPeople` needs.
    @discardableResult func savePeople(_ f: Folder, change: [FolderEntry] = [], add: [FolderEntry] = [], drop: Set<Int> = []) -> PeopleWas? {
        guard f.isPeople, f.state == .kept else { return nil }
        let held = f.entries, new = Dictionary(change.map { ($0.id, $0) }) { a, _ in a }, t = now()
        func mine(_ e: FolderEntry) -> FolderEntry { var e = e; e.quote = "Added by you"; e.mail = 0; e.message = nil; e.fix = .mine; e.fixed = t; if e.at == .distantPast { e.at = t }; return e }
        var added: [Int] = []
        let more = add.map { a in var e = mine(a); e.id = f.numbered(); if e.about == Self.first { e.about = added.first }; added.append(e.id); return e }
        f.entries = held.filter { !drop.contains($0.id) }.map { e in new[e.id].map(mine) ?? e } + more
        // What is private about somebody goes with them.
        let gone = drop.isEmpty ? [] : f.privates.filter { drop.contains($0.about) }
        if !gone.isEmpty { f.privates = f.privates.filter { !drop.contains($0.about) } }
        save()
        return PeopleWas(entries: held.filter { drop.contains($0.id) || new[$0.id] != nil }, added: added, notes: gone)
    }
    /// Writes `words` as a private note about `person`, or over `old`. Nil when the folder is not open or the person is not there.
    @discardableResult func keepPrivate(_ f: Folder, _ person: Int, _ words: String, over old: PrivateNote? = nil) -> PeopleWas? {
        let said = words.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !said.isEmpty, f.isPeople, f.state == .kept, f.entries.contains(where: { $0.id == person && $0.kind == .person && ($0.about ?? 0) == 0 }) else { return nil }
        var l = f.privates
        if let old {
            guard let i = l.firstIndex(where: { $0.id == old.id }) else { return nil }
            let held = l[i]
            l[i].words = said; l[i].changed = now(); f.privates = l; save()
            return PeopleWas(entries: [], added: [], notes: [held])
        }
        let n = PrivateNote(id: f.numbered(), about: person, words: said, at: now())
        f.privates = l + [n]; save()
        return PeopleWas(entries: [], added: [], newNotes: [n.id])
    }
    @discardableResult func dropPrivate(_ f: Folder, _ id: Int) -> PeopleWas? {
        guard let held = f.privates.first(where: { $0.id == id }) else { return nil }
        f.privates = f.privates.filter { $0.id != id }; save()
        return PeopleWas(entries: [], added: [], notes: [held])
    }
    /// Writes several people at once, each group as the one of `savePeople`. One `undoPeople` takes them all back.
    @discardableResult func savePeople(_ f: Folder, groups: [[FolderEntry]]) -> PeopleWas? {
        // Each has a time of their own, since a gift list knows them by it.
        let t = now(), done = groups.enumerated().compactMap { i, l in savePeople(f, add: l.map { var e = $0; e.at = t + Double(i) / 1000; return e }) }
        return done.isEmpty ? nil : PeopleWas(entries: done.flatMap(\.entries), added: done.flatMap(\.added))
    }
    /// Puts back what `was` has: changed entries as they were, dropped ones under their old numbers, and what was added goes.
    func undoPeople(_ f: Folder, _ was: PeopleWas) {
        // What was written since about somebody who goes now would stay in the store where no page shows it.
        var gone = Set(was.added)
        while true { let more = gone.union(f.entries.filter { gone.contains($0.about ?? 0) }.map(\.id)); if more == gone { break }; gone = more }
        let old = gone.union(was.entries.map(\.id))
        f.entries = (f.entries.filter { !old.contains($0.id) } + was.entries).sorted { $0.id < $1.id }
        let went = Set(was.newNotes + was.notes.map(\.id)), notes = f.privates
        if !went.isEmpty || notes.contains(where: { gone.contains($0.about) }) { f.privates = notes.filter { !went.contains($0.id) && !gone.contains($0.about) } + was.notes }
        save()
    }
    /// Undo on `card`, see `PeopleCard.back`.
    func backPeople(_ f: Folder, _ card: PeopleCard) -> PeopleCard.Back {
        let b = card.back(f.entries + f.privates.map(PeopleCard.stands)), put = Dictionary(b.put.map { ($0.id, $0) }) { a, _ in a }
        f.entries = f.entries.filter { !b.drop.contains($0.id) }.map { put[$0.id] ?? $0 }
        if b.drop.contains(where: { $0 < 0 }) { f.privates = f.privates.filter { !b.drop.contains(-$0.id) } }
        save()
        return b
    }
    /// Ticks the entry `id` off, or opens it again.
    @discardableResult func tickPeople(_ f: Folder, _ id: Int, _ done: Bool) -> PeopleWas? {
        guard var e = f.entries.first(where: { $0.id == id && ($0.kind == .next || $0.kind == .owe) && ($0.label == People.done) != done }) else { return nil }
        e.label = done ? People.done : ""; e.value = done ? Day(now(), zone).iso : ""
        return savePeople(f, change: [e])
    }

    /// Remembers which birthdays of the calendar were left out.
    func leaveOut(_ f: Folder, _ keys: Set<String>) {
        if keys.isEmpty { return }
        var t = f.told; t.leftOut += keys.subtracting(t.leftOut).sorted(); f.told = t; save()
    }
}
