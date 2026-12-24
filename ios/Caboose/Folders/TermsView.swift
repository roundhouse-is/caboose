import Foundation

/// Pure display rules for the summary card and All terms: which rows show for a kind, deadlines counted in code, and urgency.
nonisolated enum TermsView {
    struct Row: Equatable, Sendable {
        var label: String, value: String, line: AgreementTerms.TermLine, conflict: AgreementTerms.TermConflict? = nil
        var before: String { line.before.map(\.fact.summary).joined(separator: ", ") }
    }
    struct Deadline: Equatable, Sendable {
        var label: String, main: String, date: Day, days: String, level: String, line: AgreementTerms.TermLine
    }
    struct Card: Equatable, Sendable {
        var title: String, id: String, deadline: Deadline?, rows: [Row], count: Int, agreement: AgreementTerms.Agreement, today: Day
        var ended = false
        /// Which ticket it is, when the folder has more than one: the way and the day, without what the title says already.
        var trip = ""
    }

    private static let travel: Set = ["flight", "train", "bus", "boat", "stay", "car", "event"]
    private static let full = fmt("EEE d MMM yyyy")
    private static let fullTime = fmt("EEE d MMM yyyy, HH:mm")
    private static let short = fmt("EEE d MMM")
    private static let shortTime = fmt("EEE d MMM, HH:mm")
    private static func fmt(_ p: String) -> DateFormatter {
        let f = DateFormatter(); f.locale = Locale(identifier: "en_US_POSIX"); f.timeZone = .gmt; f.dateFormat = p; return f
    }
    private static func date(_ d: Day, _ minute: Int? = nil) -> Date {
        var c = Calendar(identifier: .gregorian); c.timeZone = .gmt
        var h = 12, m = 0
        if let minute { h = minute / 60; m = minute % 60 }
        return c.date(from: DateComponents(year: d.year, month: d.month, day: d.day, hour: h, minute: m)) ?? .distantPast
    }

    /// A ticket allows; a rental or a room asks the person to bring things and keep rules.
    static func title(_ kind: String) -> String {
        switch kind {
        case "flight", "train", "bus", "boat", "event": "What your ticket allows"
        case "car": "What to bring and the rules"
        case "stay": "What your booking allows"
        default: "What this commits you to"
        }
    }

    /// The adaptive key rows for each agreement kind, in the order of docs/design/terms-look.md.
    static func keyTopics(_ kind: String) -> [String] {
        switch kind {
        case "flight": return ["allowance.bag_checked", "allowance.bag_cabin", "allowance.bag_underseat", "rights.changes", "plan_tier", "rights.refunds"]
        case "subscription": return ["notice_cancel.notice", "notice_cancel.cancel_how", "notice_cancel.renewal", "price"]
        case "car": return ["allowance.fuel", "allowance.mileage", "price.deposit", "bring", "included.excess", "excluded.excess"]
        case "purchase": return ["dates_term", "included", "excluded", "rights.warranty"]
        case "insurance": return ["included", "excluded", "included.excess", "excluded.excess", "deadlines.claim"]
        case "lease", "telecom": return ["dates_term", "notice_cancel.notice", "notice_cancel.renewal", "price"]
        case "train", "bus", "boat": return ["plan_tier", "dates_term", "rights.changes", "allowance", "allowance.bag_cabin", "allowance.bag_checked", "bring"]
        case "stay": return ["deadlines.checkin", "deadlines.checkout", "rights.cancel_free", "price", "included"]
        case "event": return ["deadlines.doors", "bring", "rights.refunds", "item_rules.bags", "item_rules.transfer"]
        case "other": return ["plan_tier", "price", "included", "notice_cancel"]
        default: return ["plan_tier", "price", "rights.changes", "rights.refunds", "allowance.bag_checked", "notice_cancel.notice"]
        }
    }

    /// The value a row shows: a departure day and time is said as departure, never as a bare time.
    static func factValue(_ f: TermFact) -> String {
        guard let raw = f.detail["departs"], !raw.isEmpty, let t = FolderCheck.time(raw) ?? FolderTrip.clock(raw).map({ (hour: $0 / 60, minute: $0 % 60) }) else { return f.summary }
        let from = (f.detail["leaves_from"] ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
        return "Leaves \(Leg.clock(t))" + (from.isEmpty ? "" : " at \(from)")
    }

    private static let dateKeys = ["until", "end", "start", "window", "date", "cancel_by"]
    static func dateOf(_ f: TermFact) -> Day? {
        for k in dateKeys { if let v = f.detail[k], let d = FolderCheck.date(v) { return d } }
        return nil
    }
    private static func rawDate(_ f: TermFact) -> String {
        for k in dateKeys { if let v = f.detail[k], FolderCheck.date(v) != nil { return v } }
        return ""
    }
    static func whenText(_ f: TermFact, _ d: Day) -> String {
        if let t = FolderCheck.time(rawDate(f)) { return fullTime.string(from: date(d, t.hour * 60 + t.minute)) }
        return full.string(from: date(d))
    }
    static func shortWhen(_ f: TermFact, _ d: Day) -> String {
        if let t = FolderCheck.time(rawDate(f)) { return shortTime.string(from: date(d, t.hour * 60 + t.minute)) }
        return short.string(from: date(d))
    }

    static func daysText(_ date: Day, _ today: Day) -> String {
        let d = today.days(to: date)
        if d < 0 { return d == -1 ? "Ended 1 day ago" : "Ended \(-d) days ago" }
        if d == 0 { return "Today" }
        if d == 1 { return "1 day left" }
        return "\(d) days left"
    }
    static func urgency(_ kind: String, _ date: Day, _ today: Day) -> String {
        let d = today.days(to: date)
        if d < 0 { return "passed" }
        return d <= (travel.contains(kind) ? 3 : 14) ? "urgent" : "later"
    }
    private static func isDeadlineTopic(_ topic: String) -> Bool {
        topic.hasPrefix("deadlines") || topic == "rights.cancel_free" || topic == "rights.withdrawal" || topic == "rights.return" || topic == "notice_cancel.cancel_by" || topic == "notice_cancel.notice"
    }

    static func deadline(_ a: AgreementTerms.Agreement, kind: String, today: Day) -> Deadline? {
        let candidates: [(AgreementTerms.TermLine, Day)] = a.effective.compactMap { line in
            guard isDeadlineTopic(line.fact.topic), let d = dateOf(line.fact) else { return nil }
            return (line, d)
        }.sorted { x, y in
            let px = x.1 < today ? 1 : 0, py = y.1 < today ? 1 : 0
            if px != py { return px < py }
            if x.1 != y.1 { return x.1 < y.1 }
            return x.0.entry.at < y.0.entry.at
        }
        guard let pick = candidates.first else { return nil }
        let main = pick.0.fact.summary.isEmpty ? pick.0.fact.plainLabel : pick.0.fact.summary
        return Deadline(label: pick.0.fact.plainLabel, main: main, date: pick.1, days: daysText(pick.1, today), level: urgency(kind, pick.1, today), line: pick.0)
    }

    /// True only when the booking this agreement belongs to is found in `trip` and over; without one it still stands.
    static func ended(_ a: AgreementTerms.Agreement, _ today: Day, trip: FolderTrip? = nil) -> Bool {
        guard let trip else { return false }
        let dates = a.effective.compactMap { dateOf($0.fact) }
        if dates.contains(where: { !($0 < today) }) { return false }
        let stops = trip.stops.filter { BookingTerms.matches(a, $0, trip) }
        return !stops.isEmpty && stops.allSatisfy { BookingTerms.over($0, today) }
    }

    static func card(_ a: AgreementTerms.Agreement, kind: String, today: Day, trip: FolderTrip? = nil, sameBring: (String, String) -> Bool? = { _, _ in nil }) -> Card {
        let dl = deadline(a, kind: kind, today: today)
        var conflictsById: [Int: AgreementTerms.TermConflict] = [:]
        for c in a.conflicts { conflictsById[c.second.entry.id] = c }
        // Two lines of things to bring that the model compared stand joined or as two rows, so nothing is open between them.
        func joined(_ c: AgreementTerms.TermConflict) -> Bool {
            sameBring(c.first.fact.summary.trimmingCharacters(in: .whitespacesAndNewlines), c.second.fact.summary.trimmingCharacters(in: .whitespacesAndNewlines)) != nil
        }
        var rows: [Row] = []
        for topic in keyTopics(kind) {
            if rows.count >= 4 { break }
            let matches = a.effective.filter { $0.fact.topic == topic || (topic == "allowance" && $0.fact.topic.hasPrefix("allowance")) }
            let picked: [AgreementTerms.TermLine]
            let bringTopic = topic == "bring"
            if bringTopic {
                var all = matches
                for c in a.conflicts where c.topic == "bring" { all.append(c.first); all.append(c.second) }
                var seenIds = Set<Int>()
                let newest = all.filter { seenIds.insert($0.entry.id).inserted }.sorted { ($0.entry.at, $0.entry.id) > ($1.entry.at, $1.entry.id) }
                let keep = BringLines.shown(newest.map { $0.fact.summary }, same: sameBring)
                picked = keep.compactMap { s in newest.first { $0.fact.summary == s } }
            } else { picked = matches }
            for line in picked {
                if rows.count >= 4 { break }
                if let dl, line.entry.id == dl.line.entry.id { continue }
                rows.append(Row(label: line.fact.plainLabel, value: factValue(line.fact), line: line, conflict: bringTopic && conflictsById[line.entry.id].map(joined) == true ? nil : conflictsById[line.entry.id]))
            }
        }
        if rows.isEmpty, !a.effective.isEmpty {
            for line in a.effective.filter({ dl == nil || $0.entry.id != dl?.line.entry.id }).prefix(4) {
                rows.append(Row(label: line.fact.plainLabel, value: factValue(line.fact), line: line, conflict: conflictsById[line.entry.id]))
            }
        }
        return Card(title: a.name.isEmpty ? title(kind) : a.name, id: a.id, deadline: dl, rows: rows, count: a.effective.count, agreement: a, today: today, ended: ended(a, today, trip: trip),
                    trip: a.trip.filter { !a.name.contains($0.replacingOccurrences(of: "\u{A0}", with: " ")) }.joined(separator: ", "))
    }

    static func scopeText(_ fact: TermFact, kind: String) -> String {
        if fact.scope == TermFact.leg, !fact.leg.isEmpty {
            if kind == "flight" { return "Flight \(fact.leg)" }
            if kind == "train" { return "Train \(fact.leg)" }
            return "Leg \(fact.leg)"
        }
        if fact.scope == TermFact.item, !fact.item.isEmpty { return fact.item }
        return ""
    }
    static func sourceLine(_ line: AgreementTerms.TermLine) -> String { "\(line.source.name), \(line.source.date)" }
}
