import Foundation

/// What has to happen next, and who has to do it. `by` is the last day, or the day that was promised.
nonisolated struct NextStep: Equatable { let yours: Bool, words: String, by: Day?, since: Day, entry: FolderEntry? }

/// Everything on the page that follows from the entries. Pure, so the same entries always give the same page.
nonisolated struct FolderState: Sendable {
    let mails: [FolderMail], zone: TimeZone
    private let newest: [FolderEntry], now: [FolderEntry], byId: [Int: FolderEntry]
    /// Newest first. Numbers and people have a part of their own.
    let timeline: [FolderEntry], numbers: [FolderEntry]
    let inside: [FolderMail], waiting: [FolderMail]

    init(_ mails: [FolderMail], _ entries: [FolderEntry], zone: TimeZone = .current) {
        let all = entries.sorted { ($0.at, $0.id) > ($1.at, $1.id) }
        func known(_ e: FolderEntry) -> Bool { e.kind == .number || e.kind == .person }
        self.mails = mails; self.zone = zone; newest = all
        now = all.filter(\.current); byId = Dictionary(all.map { ($0.id, $0) }) { a, _ in a }
        timeline = all.filter { !known($0) }
        numbers = all.reversed().filter { known($0) && ($0.replaced == nil || !$0.sure) }
        inside = mails.filter { $0.place == .inside }; waiting = mails.filter { $0.place == .waits }
    }

    func day(_ d: Date) -> Day { Day(d, zone) }
    func mail(_ e: FolderEntry) -> FolderMail? { mails.first { $0.id == e.mail } }
    var empty: Bool { newest.isEmpty }
    var promised: FolderEntry? { now.first { $0.kind == .deadline } }

    /// What took the place of `e`, when it says something else.
    func changed(_ e: FolderEntry) -> FolderEntry? { e.replaced.flatMap { byId[$0] }.flatMap { $0.value != e.value || $0.kind == .step ? $0 : nil } }
    /// The number of this kind that was known before the doubtful `e`.
    func known(_ e: FolderEntry) -> FolderEntry? { numbers.first { $0.sure && $0.label == "phone" && $0.at < e.at && $0.value != e.value } }

    /// The last day of the step `e` had passed when a newer mail came.
    private func over(_ e: FolderEntry) -> Bool {
        guard let d = FolderCheck.date(e.due) else { return false }
        return inside.contains { !$0.own && !$0.failed && $0.at > e.at && day($0.at) > d }
    }
    var next: NextStep? {
        let steps = now.filter { $0.kind == .step && !over($0) }
        func due(_ e: FolderEntry) -> (String, Int) { (e.due.isEmpty ? "9999" : e.due, e.id) }
        guard let e = steps.filter(\.yours).min(by: { due($0) < due($1) }) ?? steps.first else {
            // Only doubtful ones are left, and what they ask for is not repeated here.
            return newest.first { $0.kind == .step && $0.yours && $0.doubt == .new }.map { NextStep(yours: true, words: "Look at what is marked New", by: nil, since: day($0.at), entry: $0) }
        }
        let promise = promised.flatMap { FolderCheck.date($0.value) }, due = FolderCheck.date(e.due)
        guard e.yours else { return NextStep(yours: false, words: e.words, by: due ?? promise, since: day(e.at), entry: e) }
        if let answered = inside.filter({ $0.own && $0.at > e.at }).map(\.at).min() { return NextStep(yours: false, words: "You answered. Wait for \(they)", by: promise, since: day(answered), entry: nil) }
        return NextStep(yours: true, words: e.words, by: due, since: day(e.at), entry: e)
    }

    /// The other side, by the name most of the mails have.
    var they: String {
        let names = inside.filter { !$0.own }.grouped { $0.name.isBlank ? Providers.domain($0.sender) : $0.name }
        return names.max { $0.all.count < $1.all.count }.flatMap { $0.key.isBlank ? nil : $0.key } ?? "an answer"
    }

    /// Where it stands in the app's own words. They say less than a model would, and nothing that is not in an entry.
    func own() -> String {
        var first = "No mails yet."
        if let n = next {
            first = n.yours ? "Your turn: \(n.words)" + (n.by.map { ", by \($0.full)." } ?? ".") : "Waiting for \(they) since \(n.since.full)."
        } else if let last = timeline.first(where: { $0.current && $0.kind == .event }) {
            first = "\(day(last.at).full): \(last.words)."
        } else if let m = inside.first { first = "The last mail came on \(day(m.at).full)." }
        guard let p = promised, let d = FolderCheck.date(p.value) else { return first }
        return "\(first) \(p.words.isBlank ? "Promised for" : p.words): \(d.full)."
    }

    /// What the model gets to write the sentences from. Only what holds now is in it.
    func facts(_ name: String) -> String {
        var out = "The matter: \(name)\nThe other side: \(they)\n"
        if let n = next, n.entry?.sure != false { out += "Next, \(n.yours ? "the person has to act" : "the others have to act"), since \(n.since.full): \(n.words)" + (n.by.map { ", by \($0.full)" } ?? "") + "\n" }
        for e in timeline.filter({ $0.current && $0.kind != .step }).prefix(12) {
            out += "\(e.kind.rawValue) (mail of \(day(e.at).full)): \(e.words)" + (e.value.isEmpty ? "" : ": \(Self.shown(e))") + "\n"
        }
        return out
    }

    /// Every day, amount and number in `text` stands in an entry that holds now.
    func holds(_ text: String) -> Bool {
        let named = now.flatMap { [$0.kind == .deadline || $0.kind == .appointment ? $0.value : "", $0.due] }.compactMap { FolderCheck.date($0) }
        let days = Set(named + now.map { day($0.at) } + [next?.since].compactMap(\.self)), seen = FolderDates.find(text)
        func fits(_ s: SeenDay) -> Bool { !s.unsure && days.contains { s.names($0) && (s.weekday ?? $0.weekday) == $0.weekday } }
        guard seen.allSatisfy(fits), FolderDates.weekdays(text).allSatisfy({ w in days.contains { $0.weekday == w } }) else { return false }
        let rest = seen.reversed().reduce(text) { ($0 as NSString).replacingCharacters(in: $1.at, with: " ") }
        let amounts = now.filter { $0.kind == .money }.compactMap { FolderCheck.amount($0.value) }
        var known = Set<String>()
        for e in now {
            known.formUnion(Self.tokens(e.words + " " + (e.kind == .number || e.kind == .person ? e.value : "")))
            if let t = FolderCheck.time(e.value) { known.insert(Self.clock(t)) }
        }
        return Self.tokens(rest).allSatisfy { t in
            if known.contains(t) { return true }
            let a = FolderCheck.amounts(t)
            return a.count == 1 && amounts.contains(a[0]) && !t.contains(where: \.isLetter)
        }
    }
    /// `text` when it is short, whole and `holds`, else nil.
    func taken(_ text: String) -> String? {
        let t = MailText.line(text.trimmingCharacters(in: .whitespacesAndNewlines))
        return (10...400).contains(t.count) && !t.contains("{") && holds(t) ? t : nil
    }

    private static let token = Finder(#"[\p{L}\p{N}]+(?:[-/.,:][\p{L}\p{N}]+)*"#)
    private static func tokens(_ s: String) -> [String] { token.groups(s).compactMap { $0[0] }.filter { $0.contains(where: \.isNumber) } }
    private static func clock(_ t: (hour: Int, minute: Int)) -> String { String(format: "%02d:%02d", t.hour, t.minute) }
    /// The value of `e` for a person.
    static func shown(_ e: FolderEntry) -> String {
        guard e.kind == .deadline || e.kind == .appointment, let d = FolderCheck.date(e.value) else { return e.value }
        return d.full + (FolderCheck.time(e.value).map { " at \(clock($0))" } ?? "")
    }

    // MARK: What holds

    /// Marks what a stranger could have asked for and says which entry took the place of which. Only the time of the mail counts, so the order
    /// in which the mails were read changes nothing.
    static func settle(_ entries: [FolderEntry], _ mails: [FolderMail], zone: TimeZone = .current) -> [FolderEntry] {
        let doubts = Doubts(entries: entries, mails: mails)
        var marked: [FolderEntry] = []
        // Oldest first, so that a number is known only when the one before it was not doubtful.
        for var e in entries.sorted(by: { ($0.at, $0.id) < ($1.at, $1.id) }) {
            e.replaced = nil
            if e.doubt != .compare { e.doubt = doubts.asked(e, marked) ? .new : nil }
            marked.append(e)
        }
        let sure = marked.filter(\.sure)
        return marked.map { e in
            var e = e
            let after = sure.filter { $0.kind == e.kind && $0.at > e.at }
            e.replaced = switch e.kind {
            case .deadline, .step: after.last.flatMap { l in after.first { $0.at == l.at } }?.id
            // One that was over when the newer mail came has taken place.
            case .appointment: after.last { n in FolderCheck.date(e.value).map { $0 >= Day(n.at, zone) } ?? true }?.id
            case .number, .person: sure.first { $0.kind == e.kind && same($0, e) }.flatMap { $0.id == e.id ? nil : $0.id }
            case .event, .money: nil
            }
            return e
        }
    }
    private static func same(_ a: FolderEntry, _ b: FolderEntry) -> Bool {
        func bare(_ s: String) -> String { s.filter { $0.isLetter || $0.isNumber }.lowercased() }
        return bare(a.value) == bare(b.value)
    }

    /// Finds what anybody could ask for in a mail: money, a number to call, an account to pay to.
    private struct Doubts {
        let entries: [FolderEntry], mails: [FolderMail]
        private func base(_ host: String) -> String { host.lowercased().split(separator: ".").suffix(2).joined(separator: ".") }
        private func foreign(_ m: FolderMail) -> Set<String> { Set(m.hosts.map(base)).subtracting([base(Providers.domain(m.sender))]) }
        /// `m` links to a site of somebody else and no mail before it did. The first mail of a folder has nothing to be held against.
        private func strange(_ m: FolderMail) -> Bool {
            let older = mails.filter { $0.place == .inside && !$0.failed && $0.at < m.at }
            return !older.isEmpty && !foreign(m).isSubset(of: older.reduce(into: Set<String>()) { $0.formUnion(foreign($1)) })
        }
        func asked(_ e: FolderEntry, _ before: [FolderEntry]) -> Bool {
            let m = mails.first { $0.id == e.mail }, money = entries.filter { $0.kind == .money && $0.mail == e.mail }
            switch e.kind {
            case .money: return e.label == "asked"
            case .number:
                guard ["phone", "account", "address"].contains(e.label) else { return false }
                let old = before.filter { $0.sure && $0.kind == .number && $0.label == e.label && $0.at < e.at }
                return !old.contains { same($0, e) } && (!old.isEmpty || e.label == "account" || m?.failed == true)
            case .step:
                // Who may be forged can write what they like as the label, so the link and the amount count as well.
                guard e.yours else { return false }
                if e.label == "pay" || m?.failed == true || money.contains(where: { $0.label == "asked" }) { return true }
                guard let m else { return false }
                if foreign(m).contains(where: { e.quote.range(of: $0, options: .caseInsensitive) != nil }) { return true }
                let sums = Set(money.compactMap { FolderCheck.amount($0.value) })
                return strange(m) && FolderCheck.amounts(e.quote).contains(where: sums.contains)
            default: return false
            }
        }
    }
}
