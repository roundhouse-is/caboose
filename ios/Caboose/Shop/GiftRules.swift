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

    private static func day(_ y: Int, _ m: Int, _ d: Int) -> Day? {
        Day(String(format: "%04d-%02d-%02d", y, m, d))
    }

    static func rows(events: [Event], picked: Set<String>, states: [State], today: String) -> [Row] {
        guard let now = Day(today), !picked.isEmpty else { return [] }
        let skipped = Set(states.filter { $0.state == GiftWord.skip }.map { "\($0.eventKey)\u{1F}\($0.day)" })
        let stopped = Set(states.filter { $0.state == GiftWord.stop }.map(\.eventKey))
        var out: [Row] = []
        for e in events {
            guard e.allDay, e.yearly, picked.contains(e.calendar), !e.title.isEmpty, let start = Day(e.day) else { continue }
            guard var occ = day(now.year, start.month, start.day) else { continue }
            if occ < now {
                guard let next = day(now.year + 1, start.month, start.day) else { continue }
                occ = next
            }
            if now < occ.plus(days: -14) || now > occ { continue }
            let key = GiftDays.key(e)
            if stopped.contains(key) || skipped.contains("\(key)\u{1F}\(occ.iso)") { continue }
            let person = states.last { $0.eventKey == key && $0.day == occ.iso && !$0.person.isEmpty }?.person ?? ""
            out.append(Row(eventKey: key, occasion: GiftWord.birthday, title: e.title,
                label: "A gift: \(e.title), \(ActionRules.dayText(occ))", day: occ.iso, dueDay: occ.iso, person: person))
        }
        var christmas = day(now.year, 12, 25)!
        if christmas < now { christmas = day(now.year + 1, 12, 25)! }
        let start = day(christmas.year, 12, 1)!
        if now >= start && now <= christmas && !stopped.contains(endKey) && !skipped.contains("\(endKey)\u{1F}\(christmas.iso)") {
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

    /// Only the shape "<name>'s birthday" says the title is a person, as the iPhone Birthdays calendar and most people write it.
    static func person(_ title: String) -> String {
        guard let m = title.firstMatch(of: /^\s*(.+?)\s*['\u{2019}]s\s+birthday\s*$/.ignoresCase()) else { return "" }
        return String(m.1).trimmingCharacters(in: .whitespaces)
    }

    static func of(occasion: String, title: String) -> Words {
        if occasion == GiftWord.christmas {
            return Words(person: "", menu: "Stop end-of-year reminders", said: "No more end-of-year reminders", listed: GiftDays.endLabel)
        }
        let who = person(title)
        if !who.isEmpty { return Words(person: who, menu: "No gifts for \(who)", said: "No more reminders for \(who)", listed: who) }
        return Words(person: "", menu: "Stop reminding me about this", said: "No more reminders for this", listed: title)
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

    /// The gift list and earlier ideas, at the tail of the first message as an attachment is.
    @MainActor static func tail(_ target: GiftTarget, rows: [ShopGift]) -> String {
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
        return "\n\n<gift_context>\nGift list for \(heading), from Your shopping:\n\(list)\n</gift_context>"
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
