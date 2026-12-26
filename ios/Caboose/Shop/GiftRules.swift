import Foundation

/// The gift words shared by the rules, without touching the store model.
nonisolated enum GiftWord {
    static let birthday = "birthday", christmas = "christmas", other = "other"
    static let idea = "idea", bought = "bought", given = "given", skip = "skip"
    /// Never again for this event, whatever the year: `day` is empty.
    static let stop = "stop"
}

/// Pure rules for the gift steps in Your turn. Tested against `shopping.json["giftDays"]`.
nonisolated enum GiftDays {
    struct Event: Equatable, Sendable {
        var calendar = "", id = "", title = "", day = ""
        var yearly = true, allDay = true
    }
    struct State: Equatable, Sendable {
        var eventKey = "", occasion = "", title = "", day = "", person = "", state = ""
    }
    struct Row: Equatable, Sendable {
        var eventKey = "", occasion = "", title = "", label = "", day = "", dueDay = "", person = ""
    }

    /// The key of the end-of-year row; "christmas" as stored since round 2.
    static let endKey = "christmas", endTitle = "End of the year", endLabel = "End-of-year gifts"

    /// An event's own key: the calendar and its series id, or the calendar and its title when the calendar gives no id.
    static func key(_ e: Event) -> String {
        e.id.isEmpty ? "\(e.calendar):title:\(e.title.trimmingCharacters(in: .whitespaces).lowercased())" : "\(e.calendar):\(e.id)"
    }

    /// Somebody of Your people with their next birthday.
    struct Known: Equatable, Sendable { var key = "", name = "", day = "" }
    private static func key(_ p: FolderEntry) -> String { "person:\(Int64((p.at.timeIntervalSince1970 * 1000).rounded()))" }
    static func known(_ b: People.Birthday) -> Known { Known(key: key(b.who), name: b.name, day: b.day.iso) }

    /// What a gift for `p` is for: their next birthday, or nothing special where that is not known.
    static func target(_ p: People.Person, _ book: People.Book) -> GiftTarget {
        guard let b = book.birthdays.first(where: { $0.who.id == p.id }) else { return GiftTarget(occasion: GiftWord.other, title: p.name, eventKey: key(p.entry), person: p.name) }
        return GiftTarget(occasion: GiftWord.birthday, title: "\(p.name)'s birthday", day: b.day.iso, eventKey: known(b).key, person: p.name)
    }

    /// Whom of `book` a gift for `t` is for, nil where only a name says so: another Anna can have a birthday in the calendar. A calendar event is
    /// theirs with the name and the day.
    static func whose(_ t: GiftTarget, _ book: People.Book) -> People.Person? {
        let all = book.people.flatMap { [$0] + $0.close }
        if t.eventKey.hasPrefix("person:") { return all.first { key($0.entry) == t.eventKey } }
        guard let day = Day(t.day) else { return nil }
        let l = book.birthdays.filter { People.next($0.day.iso, today: day) == day && same(Event(title: t.title, day: t.day), day, Known(name: $0.name, day: t.day)) }
        return l.count == 1 ? all.first { $0.id == l[0].who.id } : nil
    }

    /// The event is the birthday of `k`: it has the whole name, or on the same day the first name.
    private static func same(_ e: Event, _ day: Day, _ k: Known) -> Bool {
        let said = Set(People.words(e.title)), name = People.words(k.name)
        guard let first = name.first else { return false }
        return name.count > 1 && said.isSuperset(of: name) || day.iso == k.day && said.contains(first)
    }

    /// The words of the name whose birthday the event is, else of its title.
    private static func name(_ e: Event) -> [String] {
        let w = People.words(GiftStop.person(e.title))
        return w.isEmpty ? [e.title.trimmingCharacters(in: .whitespaces).lowercased()] : w
    }

    private static func day(_ y: Int, _ m: Int, _ d: Int) -> Day? {
        Day(String(format: "%04d-%02d-%02d", y, m, d))
    }

    /// One row for each birthday. That of somebody in Your people, `people`, stands for the same one in a calendar, and the same one in two
    /// calendars is one. What was skipped or stopped for one of them is so for all. On the day before and on the day itself Your turn has the
    /// birthday of a person, so there is no gift row any more.
    static func rows(events: [Event], picked: Set<String>, states: [State], today: String, people: [Known] = []) -> [Row] {
        guard let now = Day(today) else { return [] }
        let skipped = Set(states.filter { $0.state == GiftWord.skip }.map { "\($0.eventKey)\u{1F}\($0.day)" })
        let stopped = Set(states.filter { $0.state == GiftWord.stop }.map(\.eventKey))
        var out: [Row] = []
        func add(_ keys: [String], _ title: String, _ day: Day) {
            if now < day.plus(days: -14) || keys.contains(where: { stopped.contains($0) || skipped.contains("\($0)\u{1F}\(day.iso)") }) { return }
            // The one that has a gift list already goes on with it.
            let key = keys.first { k in states.contains { $0.eventKey == k } } ?? keys[0]
            let person = states.last { $0.eventKey == key && $0.day == day.iso && !$0.person.isEmpty }?.person ?? ""
            out.append(Row(eventKey: key, occasion: GiftWord.birthday, title: title, label: "A gift: \(title), \(ActionRules.dayText(day))", day: day.iso, dueDay: day.iso, person: person))
        }
        // Someone born on 29 February has their birthday on the 28th in other years, as in Your people.
        let yearly = events.filter { $0.allDay && $0.yearly && picked.contains($0.calendar) && !$0.title.isBlank }
            .compactMap { e in Day(e.day).flatMap { People.next($0.iso, today: now) }.map { (e, $0) } }
        for k in people {
            guard let d = Day(k.day), now < d.plus(days: -1) else { continue }
            add([k.key] + yearly.filter { same($0.0, $0.1, k) }.map { key($0.0) }, "\(k.name)'s birthday", d)
        }
        // "Anna's birthday" and "Geburtstag von Anna Keller" are one, unless two of a longer name are on that day.
        for (d, all) in Dictionary(grouping: yearly.filter { e, d in !people.contains { same(e, d, $0) } }, by: \.1) {
            let full = Set(all.map { name($0.0) })
            var groups: [[String]: [Event]] = [:]
            for (e, _) in all { let n = name(e), l = full.filter { $0.count > n.count && $0.starts(with: n) }; groups[l.count == 1 ? l.first! : n, default: []].append(e) }
            for g in groups.values { add(g.map(key), g.reduce(g[0]) { name($1).count > name($0).count ? $1 : $0 }.title, d) }
        }
        var christmas = day(now.year, 12, 25)!
        if christmas < now { christmas = day(now.year + 1, 12, 25)! }
        let start = day(christmas.year, 12, 1)!
        if !picked.isEmpty && now >= start && now <= christmas && !stopped.contains(endKey) && !skipped.contains("\(endKey)\u{1F}\(christmas.iso)") {
            let person = states.last { $0.eventKey == endKey && $0.day == christmas.iso && !$0.person.isEmpty }?.person ?? ""
            out.append(Row(eventKey: endKey, occasion: GiftWord.christmas, title: endTitle,
                label: endLabel, day: christmas.iso, dueDay: christmas.iso, person: person))
        }
        return out.sorted { ($0.day, $0.title, $0.eventKey) < ($1.day, $1.title, $1.eventKey) }
    }
}

/// The row menu choice that stops an occasion for good, its undo line, and its name in Settings. Tested against `shopping.json["giftStop"]`.
nonisolated enum GiftStop {
    struct Words: Equatable, Sendable { var person = "", menu = "", said = "", listed = "" }

    /// "<name>'s birthday", as the iPhone Birthdays calendar has it, or one of the other shapes that `PeopleTake` knows, as "Geburtstag Anna".
    static func person(_ title: String) -> String {
        guard let m = title.firstMatch(of: /^\s*(.+?)\s*['\u{2019}]s\s+birthday\s*$/.ignoresCase()) else { return PeopleTake.whose(title) ?? "" }
        return String(m.1).trimmingCharacters(in: .whitespaces)
    }

    static func of(occasion: String, title: String) -> Words {
        if occasion == GiftWord.christmas {
            return Words(person: "", menu: "Stop end-of-year reminders", said: "No more end-of-year reminders", listed: GiftDays.endLabel)
        }
        let who = person(title)
        if !who.isEmpty { return Words(person: who, menu: "No gifts for \(who)", said: "No more gift reminders for \(who)", listed: who) }
        return Words(person: "", menu: "Stop reminding me about this", said: "No more gift reminders for this", listed: title)
    }
}

/// The gifts suggestion kind, under the shared quiet suggestion rules.
nonisolated enum GiftOffer {
    static func decide(ledger: SuggestionLedger, context: SuggestionContext, nowMs: Int64, timeZone: TimeZone = .current) -> SuggestionDecision {
        SuggestionRules.evaluate(ledger: ledger, kind: .gifts, context: context, nowMs: nowMs, timeZone: timeZone)
    }
}

/// A gift occasion as a list is known: a calendar event, the end of the year, or a named list by hand.
nonisolated struct GiftTarget: Codable, Equatable, Sendable {
    var occasion = "", title = "", day = "", eventKey = "", person = ""
    func key() -> String { eventKey.isEmpty ? "list:\(occasion):\(title.lowercased()):\(person.lowercased())" : eventKey }
}

nonisolated struct GiftCalendarInfo: Identifiable, Equatable, Sendable {
    let id: String, name: String, account: String, ticked: Bool
}

nonisolated enum GiftIdeas {
    static func message(_ target: GiftTarget) -> String {
        let title = target.title.isEmpty ? "a gift" : target.title
        if target.occasion == GiftWord.christmas { return "Gift ideas for the end of the year" }
        if !target.day.isEmpty, let d = Day(target.day) { return "Gift ideas for \(title) on \(ActionRules.dayText(d))" }
        return "Gift ideas for \(title)"
    }

    /// What the user wrote that `name` likes or does not like, in one line.
    static func about(_ name: String, _ likes: [String]) -> String {
        likes.isEmpty ? "" : "What \(name) likes, or does not, as the user wrote it in \(People.name): \(likes.joined(separator: "; "))\n"
    }
    /// Whom a gift is for, as `target` names them.
    static func whom(_ target: GiftTarget) -> String {
        let named = target.person.isBlank ? GiftStop.person(target.title) : target.person
        return named.isBlank ? target.title : named
    }

    /// The gift list and earlier ideas, at the tail of the first message as an attachment is. `likes` is what Your people has of the person.
    @MainActor static func tail(_ target: GiftTarget, rows: [ShopGift], likes: [String] = []) -> String {
        let mine = rows.filter { $0.state != GiftWord.skip && !$0.idea.isEmpty }.filter {
            target.eventKey.isEmpty ? giftKey($0) == target.key() : $0.eventKey == target.eventKey
        }
        let heading: String = {
            if target.occasion == GiftWord.christmas { return GiftDays.endTitle }
            if !target.day.isEmpty, let d = Day(target.day) { return "\(target.title) on \(ActionRules.dayText(d))" }
            return target.title
        }()
        let list: String = mine.isEmpty ? "No ideas are on this gift list yet." : mine.map { g in
            let price = g.price.isEmpty ? "" : ", \(g.price)"
            return "- \(g.idea)\(price) (\(GiftListRules.stateLabel(g.state)))"
        }.joined(separator: "\n")
        return "\n\n<gift_context>\nGift list for \(heading), from Your shopping:\n\(list)\n\(about(whom(target), likes))</gift_context>"
    }
}

/// One idea on the gift ideas card. Prices are the model's, never a deal.
nonisolated struct ShopIdeasNote: Codable, Equatable, Sendable {
    struct Idea: Codable, Equatable, Sendable {
        var idea = "", price = "", link = "", kept = false, giftId = ""
        /// Who gave the link, a word of `FoundLinks.From`. Nil also on a card from before this was checked.
        var from: String?

        var byHand: Bool { from == FoundLinks.From.person.rawValue }
        /// Where the card's Open goes, or empty.
        var opens: String { GiftPage.web(link) && ((from ?? "") != "" || !ShopLinks.isSearch(link)) ? link : "" }
        /// The price as the assistant gave it, and what it rests on.
        var priceLine: String {
            if price.isEmpty { return "" }
            if from == FoundLinks.From.search.rawValue { return "\(price) from a web search" }
            return "\(price.first!.isNumber ? "About " : "")\(price), an estimate"
        }
    }
    var kind = "ideas", forWhom = ""
    var ideas: [Idea] = []
    var occasion = "", title = "", day = "", eventKey = "", person = ""
    var at: Int64 = 0

    func target() -> GiftTarget { GiftTarget(occasion: occasion, title: title, day: day, eventKey: eventKey, person: person) }
    func encode() -> String {
        let e = JSONEncoder(); e.outputFormatting = [.sortedKeys]
        return (try? e.encode(self)).map { String(decoding: $0, as: UTF8.self) } ?? "{}"
    }
    /// Which kept ideas a card names, also one of a backup from an Android phone, which leaves out what is empty.
    static func named(_ text: String) -> [Idea] {
        (JSON.parse(text)?["ideas"]?.items ?? []).map { Idea(idea: $0["idea"]?.text ?? "", link: $0["link"]?.text ?? "", giftId: $0["giftId"]?.text ?? "") }.filter { !$0.giftId.isEmpty }
    }
    static func decode(_ text: String) -> ShopIdeasNote? { try? JSONDecoder().decode(ShopIdeasNote.self, from: Data(text.utf8)) }
}

@MainActor func giftKey(_ g: ShopGift) -> String {
    g.eventKey.isEmpty ? "list:\(g.occasion):\(g.title.lowercased()):\(g.person.lowercased())" : g.eventKey
}

/// The blocks of a gift list, one per occasion, newest day first.
nonisolated enum GiftListRules {
    struct Block: Identifiable {
        let key: String, occasion: String, title: String, day: String, person: String
        let rows: [ShopGift]
        var id: String { key }
        var heading: String { day.isEmpty ? title : "\(title), \(ActionRules.dayText(Day(day) ?? Day("2000-01-01")!))" }
    }

    static func stateLabel(_ state: String) -> String {
        switch state {
        case GiftWord.bought: "Bought"
        case GiftWord.given: "Given"
        default: "Idea"
        }
    }

    @MainActor static func blocks(_ rows: [ShopGift]) -> [Block] {
        let ideas = rows.filter { $0.state != GiftWord.skip && $0.state != GiftWord.stop && !$0.idea.isEmpty }
        var groups: [String: [ShopGift]] = [:]
        for g in ideas { groups[giftKey(g), default: []].append(g) }
        return groups.values.map { g in
            let first = g.min { ($0.createdAt, $0.id.uuidString) < ($1.createdAt, $1.id.uuidString) } ?? g[0]
            // Lists from before the neutral name still say "Christmas" in their title.
            let title = first.occasion == GiftWord.christmas ? GiftDays.endTitle : (first.title.isEmpty ? first.person : first.title)
            return Block(key: giftKey(first), occasion: first.occasion, title: title,
                day: first.day, person: first.person, rows: g.sorted { ($0.createdAt, $0.id.uuidString) < ($1.createdAt, $1.id.uuidString) })
        }.sorted { a, b in
            let ad = a.day.isEmpty ? "0000-00-00" : a.day, bd = b.day.isEmpty ? "0000-00-00" : b.day
            return (ad, a.title) > (bd, b.title)
        }
    }
}
