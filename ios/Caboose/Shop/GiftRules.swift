import Foundation

/// The gift words shared by the rules, without touching the store model.
nonisolated enum GiftWord {
    static let birthday = "birthday", christmas = "christmas", other = "other"
    static let idea = "idea", bought = "bought", given = "given", skip = "skip"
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

    private static func day(_ y: Int, _ m: Int, _ d: Int) -> Day? {
        Day(String(format: "%04d-%02d-%02d", y, m, d))
    }

    static func rows(events: [Event], picked: Set<String>, states: [State], today: String) -> [Row] {
        guard let now = Day(today), !picked.isEmpty else { return [] }
        let skipped = Set(states.filter { $0.state == GiftWord.skip }.map { "\($0.eventKey)\u{1F}\($0.day)" })
        var out: [Row] = []
        for e in events {
            guard e.allDay, e.yearly, picked.contains(e.calendar), !e.title.isEmpty, let start = Day(e.day) else { continue }
            guard var occ = day(now.year, start.month, start.day) else { continue }
            if occ < now {
                guard let next = day(now.year + 1, start.month, start.day) else { continue }
                occ = next
            }
            if now < occ.plus(days: -14) || now > occ { continue }
            let key = "\(e.calendar):\(e.id)"
            if skipped.contains("\(key)\u{1F}\(occ.iso)") { continue }
            let person = states.last { $0.eventKey == key && $0.day == occ.iso && !$0.person.isEmpty }?.person ?? ""
            out.append(Row(eventKey: key, occasion: GiftWord.birthday, title: e.title,
                label: "A gift: \(e.title), \(ActionRules.dayText(occ))", day: occ.iso, dueDay: occ.iso, person: person))
        }
        var christmas = day(now.year, 12, 25)!
        if christmas < now { christmas = day(now.year + 1, 12, 25)! }
        let start = day(christmas.year, 12, 1)!
        if now >= start && now <= christmas && !skipped.contains("christmas\u{1F}\(christmas.iso)") {
            let person = states.last { $0.eventKey == "christmas" && $0.day == christmas.iso && !$0.person.isEmpty }?.person ?? ""
            out.append(Row(eventKey: "christmas", occasion: GiftWord.christmas, title: "Christmas",
                label: "Christmas gifts", day: christmas.iso, dueDay: christmas.iso, person: person))
        }
        return out.sorted { ($0.day, $0.title, $0.eventKey) < ($1.day, $1.title, $1.eventKey) }
    }
}

/// The gifts suggestion kind, under the shared quiet suggestion rules.
nonisolated enum GiftOffer {
    static func decide(ledger: SuggestionLedger, context: SuggestionContext, nowMs: Int64, timeZone: TimeZone = .current) -> SuggestionDecision {
        SuggestionRules.evaluate(ledger: ledger, kind: .gifts, context: context, nowMs: nowMs, timeZone: timeZone)
    }
}

/// A gift occasion as a list is known: a calendar event, Christmas, or a named list by hand.
nonisolated struct GiftTarget: Codable, Equatable, Sendable {
    var occasion = "", title = "", day = "", eventKey = "", person = ""
    func key() -> String { eventKey.isEmpty ? "list:\(occasion):\(title.lowercased()):\(person.lowercased())" : eventKey }
}

nonisolated struct GiftCalendarInfo: Identifiable, Equatable, Sendable {
    let id: String, name: String, account: String, ticked: Bool
}

nonisolated enum GiftIdeas {
    static func message(_ target: GiftTarget) -> String {
        let title = target.title.isEmpty ? (target.occasion == GiftWord.christmas ? "Christmas" : "a gift") : target.title
        if target.occasion == GiftWord.christmas { return "Gift ideas for Christmas" }
        if !target.day.isEmpty, let d = Day(target.day) { return "Gift ideas for \(title) on \(ActionRules.dayText(d))" }
        return "Gift ideas for \(title)"
    }

    /// The gift list and earlier ideas, at the tail of the first message as an attachment is.
    @MainActor static func tail(_ target: GiftTarget, rows: [ShopGift]) -> String {
        let mine = rows.filter { $0.state != GiftWord.skip && !$0.idea.isEmpty }.filter {
            target.eventKey.isEmpty ? giftKey($0) == target.key() : $0.eventKey == target.eventKey
        }
        let heading: String = {
            if target.occasion == GiftWord.christmas { return "Christmas" }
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

/// One idea on the gift ideas card. Prices are the model's from a web search, never a deal.
nonisolated struct ShopIdeasNote: Codable, Equatable, Sendable {
    struct Idea: Codable, Equatable, Sendable {
        var idea = "", price = "", link = "", kept = false, giftId = ""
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
        let ideas = rows.filter { $0.state != GiftWord.skip && !$0.idea.isEmpty }
        var groups: [String: [ShopGift]] = [:]
        for g in ideas { groups[giftKey(g), default: []].append(g) }
        return groups.values.map { g in
            let first = g.min { ($0.createdAt, $0.id.uuidString) < ($1.createdAt, $1.id.uuidString) } ?? g[0]
            return Block(key: giftKey(first), occasion: first.occasion, title: first.title.isEmpty ? first.person : first.title,
                day: first.day, person: first.person, rows: g.sorted { ($0.createdAt, $0.id.uuidString) < ($1.createdAt, $1.id.uuidString) })
        }.sorted { a, b in
            let ad = a.day.isEmpty ? "0000-00-00" : a.day, bd = b.day.isEmpty ? "0000-00-00" : b.day
            return (ad, a.title) > (bd, b.title)
        }
    }
}
