import Foundation

/// A link between a medicine and a diagnosis entry, stored inside `MedicineInfo.links`.
nonisolated struct MedicineLink: Codable, Equatable, Hashable, Sendable {
    var diagnosis: Int
    /// "letter" or "person".
    var by: String
    /// YYYY-MM-DD.
    var day: String
}

/// Extra fields on a health medicine entry, stored as JSON in `FolderEntry.plan`.
nonisolated struct MedicineInfo: Codable, Equatable, Sendable {
    var perDay: Double?
    var asNeeded = false
    var pack: Int?
    var began = ""
    var left: Int?
    var counted = ""
    var needs: Int?
    /// "order" or "collect".
    var stage = "order"
    var ordered = ""
    var links: [MedicineLink] = []

    enum CodingKeys: String, CodingKey {
        case perDay = "per_day"
        case asNeeded = "as_needed"
        case pack
        case began
        case left
        case counted
        case needs
        case stage
        case ordered
        case links
    }

    init() {}

    init(from decoder: any Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        if let d = try? c.decodeIfPresent(Double.self, forKey: .perDay) {
            perDay = d
        } else if let s = try? c.decodeIfPresent(String.self, forKey: .perDay), let d = Double(s) {
            perDay = d
        }
        asNeeded = (try? c.decodeIfPresent(Bool.self, forKey: .asNeeded)) ?? false
        pack = try? c.decodeIfPresent(Int.self, forKey: .pack)
        began = (try? c.decodeIfPresent(String.self, forKey: .began)) ?? ""
        left = try? c.decodeIfPresent(Int.self, forKey: .left)
        counted = (try? c.decodeIfPresent(String.self, forKey: .counted)) ?? ""
        needs = try? c.decodeIfPresent(Int.self, forKey: .needs)
        let st = (try? c.decodeIfPresent(String.self, forKey: .stage)) ?? ""
        stage = st.isEmpty ? "order" : st
        ordered = (try? c.decodeIfPresent(String.self, forKey: .ordered)) ?? ""
        links = (try? c.decodeIfPresent([MedicineLink].self, forKey: .links)) ?? []
    }
}

/// Phone metadata for the "Your practice" `person` entry, stored as JSON in `FolderEntry.plan`.
nonisolated struct PracticeInfo: Codable, Equatable, Sendable {
    var phone = ""
}

/// The region used for health order wording, E-Rezept hints, and call cards.
nonisolated enum HealthRegion {
    static var current: String {
        #if DEBUG
        let env = ProcessInfo.processInfo.environment
        if let r = env["CABOOSE_SEED_REGION"]?.trimmingCharacters(in: .whitespacesAndNewlines), !r.isEmpty {
            return r.uppercased()
        }
        if env["CABOOSE_SEED_HEALTH"] != nil {
            return "DE"
        }
        #endif
        return Locale.current.region?.identifier.uppercased() ?? ""
    }
}

/// Pure repeat-order math, wording, sorting, and accessibility text for health medicines.
nonisolated enum HealthOrders {
    static let defaultNeeds = 5
    private static let shortWeekdays = ["Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun"]
    private static let longWeekdays = ["Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday"]
    private static let shortMonths = ["Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"]
    private static let longMonths = ["January", "February", "March", "April", "May", "June", "July", "August", "September", "October", "November", "December"]

    struct OrderPlan: Equatable, Sendable {
        var runsOut: Day?
        var orderBy: Day?
        var early: Day?
        var ready: Day?
        var turnTitle: String?
        var turnDue: Day?
        var line: String?
    }

    struct OrderWords: Equatable, Sendable {
        var lines: [String]
        var card: String?
    }

    static func parseInfo(_ e: FolderEntry) -> MedicineInfo {
        guard let raw = e.plan, raw.trimmingCharacters(in: .whitespacesAndNewlines).hasPrefix("{"),
              let data = raw.data(using: .utf8),
              let info = try? JSONDecoder().decode(MedicineInfo.self, from: data) else {
            return MedicineInfo()
        }
        return info
    }

    static func encode(_ info: MedicineInfo) -> String {
        let encoder = JSONEncoder()
        encoder.outputFormatting = [.sortedKeys]
        guard let data = try? encoder.encode(info) else { return "{}" }
        return String(decoding: data, as: UTF8.self)
    }

    static func practice(in entries: [FolderEntry]) -> (entry: FolderEntry, phone: String)? {
        guard let e = entries.last(where: { $0.kind == .person && $0.label == "practice" && $0.sure && !$0.gone }) else {
            return nil
        }
        var phone = ""
        if let raw = e.plan, let data = raw.data(using: .utf8),
           let info = try? JSONDecoder().decode(PracticeInfo.self, from: data) {
            phone = info.phone.trimmingCharacters(in: .whitespacesAndNewlines)
        }
        return (e, phone)
    }

    static func encodePractice(_ info: PracticeInfo) -> String {
        let encoder = JSONEncoder()
        encoder.outputFormatting = [.sortedKeys]
        guard let data = try? encoder.encode(info) else { return "{}" }
        return String(decoding: data, as: UTF8.self)
    }

    /// Steps back `count` working days (Monday to Friday). If the resulting day is a weekend, steps back to Friday.
    static func stepBackWorking(_ from: Day, _ count: Int) -> Day {
        var d = from
        var remaining = max(0, count)
        while remaining > 0 {
            d = d.plus(days: -1)
            if d.weekday <= 5 {
                remaining -= 1
            }
        }
        while d.weekday > 5 {
            d = d.plus(days: -1)
        }
        return d
    }

    /// Steps forward `count` working days (Monday to Friday).
    static func stepForwardWorking(_ from: Day, _ count: Int) -> Day {
        var d = from
        var remaining = max(0, count)
        while remaining > 0 {
            d = d.plus(days: 1)
            if d.weekday <= 5 {
                remaining -= 1
            }
        }
        return d
    }

    /// The day the current pack or pill count runs out.
    static func runsOut(_ info: MedicineInfo) -> Day? {
        guard !info.asNeeded, let perDay = info.perDay, perDay > 0 else { return nil }
        let start: Day
        let units: Int
        if let countDay = Day(info.counted), let left = info.left, left > 0 {
            start = countDay
            units = left
        } else if let beganDay = Day(info.began), let pack = info.pack, pack > 0 {
            start = beganDay
            units = pack
        } else {
            return nil
        }
        let days = Int(floor(Double(units) / perDay + 1e-9))
        guard days > 0 else { return nil }
        return start.plus(days: days - 1)
    }

    static func plan(name: String, info: MedicineInfo, region: String) -> OrderPlan {
        let needs = info.needs ?? defaultNeeds
        let runs = runsOut(info)
        if info.stage == "collect" {
            let ready = Day(info.ordered).map { stepForwardWorking($0, needs) }
            guard let ready else {
                return OrderPlan(runsOut: runs, orderBy: nil, early: nil, ready: nil, turnTitle: nil, turnDue: nil, line: nil)
            }
            if region.uppercased() == "DE" {
                return OrderPlan(runsOut: runs, orderBy: nil, early: nil, ready: ready, turnTitle: HealthWords.redeemAction(name), turnDue: ready, line: HealthWords.redeemLineDE)
            }
            return OrderPlan(runsOut: runs, orderBy: nil, early: nil, ready: ready, turnTitle: HealthWords.collectAction(name), turnDue: ready, line: nil)
        }
        guard let runs else {
            return OrderPlan(runsOut: nil, orderBy: nil, early: nil, ready: nil, turnTitle: nil, turnDue: nil, line: nil)
        }
        let orderBy = stepBackWorking(runs, needs)
        let early = stepBackWorking(orderBy, 3)
        return OrderPlan(runsOut: runs, orderBy: orderBy, early: early, ready: nil, turnTitle: HealthWords.orderAction(name), turnDue: orderBy, line: nil)
    }

    /// Marks a medicine as ordered on `day`.
    static func ordered(_ info: MedicineInfo, on day: Day) -> MedicineInfo {
        var next = info
        next.stage = "collect"
        next.ordered = day.iso
        return next
    }

    /// Marks a medicine as collected on `day`: starts the next pack, clears the pill count, and returns to stage "order".
    static func collected(_ info: MedicineInfo, on day: Day) -> MedicineInfo {
        var next = info
        next.began = day.iso
        next.left = nil
        next.counted = ""
        next.stage = "order"
        next.ordered = ""
        return next
    }

    /// Lines for the Order now sheet, and the optional quarterly card line in Germany.
    static func words(region: String, name: String, strength: String, pack: Int?, orderedThisQuarter: Bool) -> OrderWords {
        let med = [name.trimmingCharacters(in: .whitespaces), strength.trimmingCharacters(in: .whitespaces)]
            .filter { !$0.isEmpty }
            .joined(separator: " ")
        let en = pack.map { "I would like a repeat prescription for \(med), pack of \($0)." }
            ?? "I would like a repeat prescription for \(med)."
        if region.uppercased() == "DE" {
            let de = pack.map { "Ich hätte gern ein Folgerezept für \(med), Packung mit \($0) Stück." }
                ?? "Ich hätte gern ein Folgerezept für \(med)."
            return OrderWords(lines: [de, en], card: orderedThisQuarter ? nil : HealthWords.cardLineDE)
        }
        return OrderWords(lines: [en], card: nil)
    }

    static func sameQuarter(_ a: Day, _ b: Day) -> Bool {
        a.year == b.year && (a.month - 1) / 3 == (b.month - 1) / 3
    }

    static func orderedThisQuarter(entries: [FolderEntry], told: FolderTold, today: Day) -> Bool {
        if let d = Day(told.healthOrdered), sameQuarter(d, today) { return true }
        return entries.contains { e in
            guard e.kind == .medicine, !e.gone else { return false }
            let info = parseInfo(e)
            return Day(info.ordered).map { sameQuarter($0, today) } ?? false
        }
    }

    static func shortDay(_ d: Day) -> String {
        "\(shortWeekdays[d.weekday - 1]) \(d.day) \(shortMonths[d.month - 1])"
    }

    static func weekdayName(_ d: Day) -> String {
        longWeekdays[d.weekday - 1]
    }

    static func formatDose(_ perDay: Double) -> String {
        if perDay == floor(perDay) {
            return "\(Int(perDay)) a day"
        }
        let s = String(format: "%.2f", perDay).replacingOccurrences(of: #"\.?0+$"#, with: "", options: .regularExpression)
        return "\(s) a day"
    }

    static func spokenUnit(_ strength: String) -> String {
        var out = strength
        let replacements: [(String, String)] = [
            (#"\bmcg\b"#, "micrograms"),
            (#"\bmg\b"#, "milligrams"),
            (#"\bml\b"#, "millilitres"),
            (#"\bg\b"#, "grams"),
        ]
        for (pattern, word) in replacements {
            out = out.replacingOccurrences(of: pattern, with: word, options: [.regularExpression, .caseInsensitive])
        }
        return out
    }

    static func spokenDose(_ perDay: Double) -> String {
        switch perDay {
        case 0.5: "half a day"
        case 1: "one a day"
        case 2: "two a day"
        case 3: "three a day"
        case 4: "four a day"
        default: formatDose(perDay)
        }
    }

    static func spokenRow(name: String, strength: String, info: MedicineInfo, plan: OrderPlan, region: String) -> String {
        let head = [name, spokenUnit(strength)].filter { !$0.isEmpty }.joined(separator: " ")
        if info.asNeeded {
            return "\(head). \(HealthWords.asNeeded)."
        }
        let dosePart = info.perDay.map { ", \(spokenDose($0))" } ?? ""
        if info.stage == "collect", let ready = plan.ready {
            let verb = region.uppercased() == "DE" ? "Redeem" : "Collect"
            return "\(head)\(dosePart). \(verb) by \(ready.weekdayNameLong) \(ready.day) \(longMonths[ready.month - 1])."
        }
        if let orderBy = plan.orderBy {
            return "\(head)\(dosePart). Order by \(orderBy.weekdayNameLong) \(orderBy.day) \(longMonths[orderBy.month - 1])."
        }
        let missing = info.perDay == nil ? HealthWords.addPerDay : HealthWords.addPackSize
        return "\(head). \(missing)."
    }

    static func rowSubtitle(info: MedicineInfo, plan: OrderPlan, region: String) -> String {
        if info.asNeeded { return HealthWords.asNeeded }
        guard let perDay = info.perDay, perDay > 0 else { return HealthWords.addPerDay }
        let dose = formatDose(perDay)
        if info.stage == "collect", let ready = plan.ready {
            let d = shortDay(ready)
            return region.uppercased() == "DE" ? "\(dose). \(HealthWords.redeemByLine(d))" : "\(dose). \(HealthWords.collectByLine(d))"
        }
        guard let orderBy = plan.orderBy else { return HealthWords.addPackSize }
        return "\(dose). \(HealthWords.orderByLine(shortDay(orderBy)))"
    }

    /// Sort order: current with order/ready day ascending, then as-needed, then missing pack or dose.
    static func sorted(_ entries: [FolderEntry], region: String) -> [FolderEntry] {
        entries.filter { $0.sure && !$0.gone }.sorted { a, b in
            let ia = parseInfo(a), ib = parseInfo(b)
            let pa = plan(name: a.value, info: ia, region: region)
            let pb = plan(name: b.value, info: ib, region: region)
            func rank(_ i: MedicineInfo, _ p: OrderPlan) -> (Int, String) {
                if let due = p.turnDue { return (0, due.iso) }
                if i.asNeeded { return (1, "") }
                return (2, "")
            }
            let ra = rank(ia, pa), rb = rank(ib, pb)
            if ra != rb { return ra < rb }
            return a.value.localizedCaseInsensitiveCompare(b.value) == .orderedAscending
        }
    }
}

private nonisolated extension Day {
    var weekdayNameLong: String { HealthOrders.weekdayName(self) }
}
