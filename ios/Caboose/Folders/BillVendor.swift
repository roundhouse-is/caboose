import Foundation

/// What the person said of how a company bills, counted for its other bills of the same kind (docs/design/bills-folder.md, "An answer counts for
/// the next bill"). An answer is kept on the bill that it was given for. It only answers the same question again: a bill that asks nothing is never
/// changed by it. `follow` works out anew each time which bills follow an answer, so the order in which bills and answers came makes no
/// difference, and a bill whose reason to follow is gone asks again, as it did before. That they sent an invoice is remembered by `BillSide`. The
/// cases are in bills-vendor.json, which both apps are held to. Pure.
nonisolated enum BillVendor {
    /// The answers: there is no day to pay by, the money is taken by itself, and there is nothing to pay. That one bill is paid says nothing of another.
    static let noDay = FolderBill.noDay, taken = "taken", nothing = "nothing"
    /// A sum of more than this many times the largest one that the person called taken by itself is not the usual one, such as a year in place of a month. A smaller change is a new price or a colder winter.
    private static let usual = 2

    /// What a bill said before an answer changed it, to give it back exactly.
    struct Was: Codable, Equatable, Sendable {
        var paper = "", paid = "", check = false, why = "", noPay = "", codes: [String] = [], link = ""
        init(_ i: FolderBill.Info) { paper = i.paper; paid = i.paid; check = i.check; why = i.why; noPay = i.noPay; codes = i.codes; link = i.link }
        init(from d: Decoder) throws {
            let c = try d.container(keyedBy: CodingKeys.self)
            func text(_ k: CodingKeys) throws -> String { try c.decodeIfPresent(String.self, forKey: k) ?? "" }
            paper = try text(.paper); paid = try text(.paid); why = try text(.why); noPay = try text(.noPay); link = try text(.link)
            check = try c.decodeIfPresent(Bool.self, forKey: .check) ?? false; codes = try c.decodeIfPresent([String].self, forKey: .codes) ?? []
        }
        private enum CodingKeys: String, CodingKey { case paper, paid, check, why, noPay, codes, link }
    }

    /// The question that `i` asks, by the answer that an earlier bill may give, or blank.
    static func asks(_ i: FolderBill.Info) -> String {
        if !i.check { return i.missing == [FolderBill.day] ? noDay : "" }
        return switch i.why { case Bill.Kind.collected.rawValue: taken; case Bill.Kind.credit.rawValue: nothing; default: "" }
    }
    /// What the person answered about `i` itself, or blank.
    static func answer(_ i: FolderBill.Info) -> String { !i.follows.isEmpty ? "" : !i.told.isEmpty ? i.told : i.noDay ? noDay : "" }

    /// `i` with the `answer` in place.
    static func with(_ i: FolderBill.Info, _ answer: String) -> FolderBill.Info {
        var o = i
        switch answer {
        case noDay: o.noDay = true
        case taken: o = FolderBill.taken(i); o.was = Was(i)
        default: break
        }
        return o
    }
    private static func without(_ i: FolderBill.Info, _ answer: String) -> FolderBill.Info {
        var o = i
        o.told = ""; o.follows = ""; o.alone = false; o.was = nil
        if answer == noDay { o.noDay = false } else if let w = i.was { o.paper = w.paper; o.paid = w.paid; o.check = w.check; o.why = w.why; o.noPay = w.noPay; o.codes = w.codes; o.link = w.link }
        return o
    }
    private static func entry(_ e: FolderEntry, _ i: FolderBill.Info) -> FolderEntry { var e = e; e.plan = FolderBill.write(i); e.words = FolderBill.words(i); e.due = i.due; return e }
    private static func open(_ e: FolderEntry) -> FolderEntry { var e = e; e.fix = nil; e.fixed = nil; return e }
    private static func shut(_ e: FolderEntry) -> FolderEntry { var e = e; e.fix = .gone; return e }

    /// `e` as it is without the answer about another bill.
    static func free(_ e: FolderEntry) -> FolderEntry {
        guard e.kind == .step, e.label == FolderBill.pay, let i = FolderBill.of(e), !i.follows.isEmpty else { return e }
        let x = entry(e, without(i, i.follows))
        return i.follows == nothing && e.gone ? open(x) : x
    }
    /// `e` after the person gave `answer` about it.
    static func told(_ e: FolderEntry, _ answer: String) -> FolderEntry {
        let x = free(e)
        guard let i = FolderBill.of(x) else { return e }
        var o = with(i, answer)
        o.told = answer == noDay ? "" : answer; o.alone = false
        return answer == nothing ? shut(entry(x, o)) : entry(x, o)
    }

    private static func key(_ s: String) -> String { BillSections.payeeKey(s) }
    private static func same(_ a: String, _ b: String) -> Bool { a.isEmpty || b.isEmpty || a == b }
    /// True when the answer `a` about the bill `from` is one about `i` too: a bill of the same company and kind. One that
    /// settles or hides a bill is about no account that is not among `accounts`. That there is no day says nothing of the account.
    private static func fits(_ from: FolderBill.Info, _ i: FolderBill.Info, _ a: String, _ accounts: Set<String>) -> Bool {
        let who = key(from.payee)
        return !who.isEmpty && who == key(i.payee) && from.kind.isEmpty && i.kind.isEmpty && same(from.section, i.section) && same(key(from.creditor), key(i.creditor)) &&
            (a == noDay || i.account.isEmpty || accounts.contains(key(i.account))) &&
            // One that hides a bill is about the same kind of paper alone, and never about one that may be medical.
            (a != nothing || !key(from.paperWord).isEmpty && key(from.paperWord) == key(i.paperWord) && ![from, i].contains { $0.section.isEmpty || $0.section == "medical" })
    }
    /// The bills of `entries` of which the person gave the answer `a`, and that count for others.
    private static func sources(_ entries: [FolderEntry], _ a: String) -> [(e: FolderEntry, i: FolderBill.Info)] {
        entries.compactMap { e in FolderBill.of(e).flatMap { answer($0) == a && !$0.alone && e.gone == (a == nothing) ? (e, $0) : nil } }
    }
    /// The accounts of those of `l` that are of the company of `i`.
    private static func accounts(_ l: [FolderBill.Info], _ i: FolderBill.Info) -> Set<String> { Set(l.filter { key($0.payee) == key(i.payee) && $0.kind.isEmpty }.map { key($0.account) }.filter { !$0.isEmpty }) }

    /// `entries` where each open bill that asks what the person answered for another one of its company has that answer, and no other bill has.
    /// What would settle a bill or hide it needs more than the answer: the look at this very paper has to say the same (`FolderBill.Info.money`),
    /// and nothing else may be in doubt on it.
    static func follow(_ mails: [FolderMail], _ entries: [FolderEntry], zone: TimeZone, today: Day) -> [FolderEntry] {
        let free = entries.map(free), all = Dictionary(uniqueKeysWithValues: [noDay, taken, nothing].map { ($0, sources(free, $0)) })
        if all.values.allSatisfy(\.isEmpty) { return free }
        let state = FolderState(mails, free, zone: zone, today: today), at = Dictionary(free.indices.map { (free[$0].id, $0) }) { a, _ in a }
        var out = free
        for c in BillCases.of(state, zone: zone, today: today) {
            guard c.open, c.papers.count == 1, c.question == nil, c.asked == nil, c.again.isEmpty, BillsPage.asks(c), let n = at[c.id] else { continue }
            let e = free[n]
            guard e.fix == nil, !e.confirmed, let i = FolderBill.of(e) else { continue }
            let a = asks(i)
            if a.isEmpty { continue }
            let l = (all[a] ?? []).map(\.i), into = accounts(l, i)
            guard l.contains(where: { fits($0, i, a, into) && (a != taken || like($0, i)) }), a == noDay || sure(i, a, mails.first { $0.id == e.mail }) else { continue }
            var o = with(i, a)
            o.follows = a
            out[n] = a == nothing ? shut(entry(e, o)) : entry(e, o)
        }
        return out
    }
    private static func like(_ from: FolderBill.Info, _ i: FolderBill.Info) -> Bool {
        guard let one = BillTotals.cents(from.amount), let sum = BillTotals.cents(i.amount) else { return false }
        return sum <= one * usual && same(from.currency.uppercased(), i.currency.uppercased())
    }
    private static func sure(_ i: FolderBill.Info, _ a: String, _ paper: FolderMail?) -> Bool {
        guard !i.owed, BillTotals.cents(i.amount) != nil, let paper, !paper.text.isBlank, i.money == (a == taken ? "will_be_taken" : "back") else { return false }
        return FolderBill.reason(paper.text, FolderBill.codes(paper), i.amount, i.currency, server: nil, answered: i.why).isEmpty
    }

    /// `entries` after the person took back the answer on the bill `id`: it counts for no other bill any more, and is gone from this one.
    static func back(_ entries: [FolderEntry], _ id: Int) -> [FolderEntry] {
        guard let e = entries.first(where: { $0.id == id }), let i = FolderBill.of(e) else { return entries }
        let a = i.follows.isEmpty ? answer(i) : i.follows
        if a.isEmpty { return entries }
        let l = sources(entries, a), into = accounts(l.map(\.i), i).union([key(i.account)])
        return entries.map { x in
            if x.id == id {
                if !i.follows.isEmpty { return free(e) }
                let o = entry(e, without(i, a))
                return a == nothing ? open(o) : o
            }
            guard var s = l.first(where: { $0.e.id == x.id })?.i, fits(s, i, a, into) else { return x }
            var x = x
            s.alone = true; x.plan = FolderBill.write(s)
            return x
        }
    }

    /// The bills of `entries` that follow the answer that the person gave on the bill `id`, each by its sum and its day or number, or nil when it counts for no other.
    static func others(_ entries: [FolderEntry], _ id: Int, today: Day) -> [String]? {
        guard let e = entries.first(where: { $0.id == id }) else { return nil }
        // An invoice that they sent counts for the others by itself, see `BillSide.known`.
        if let i = BillSide.of(e) { return i.side != BillSide.sent || key(i.payee).isEmpty ? nil : entries.compactMap(BillSide.of).filter { $0.side.isEmpty && key($0.payee) == key(i.payee) }.map { name($0, today) } }
        guard let i = FolderBill.of(e) else { return nil }
        let a = answer(i)
        var bare = i
        bare.account = ""
        if a.isEmpty || i.alone || !fits(i, bare, a, []) { return nil }
        return entries.compactMap(FolderBill.of).filter { $0.follows == a && key($0.payee) == key(i.payee) }.map { name($0, today) }
    }
    /// "91.20 EUR due 4 Feb", or with its number when it has no day.
    private static func name(_ i: FolderBill.Info, _ today: Day) -> String {
        let sum = BillTotals.shown(i.amount, i.currency)
        if let day = Day(i.due) { return "\(sum) due \(BillCases.short(day, today))" }
        return i.number.isEmpty ? sum : "\(sum) (\(i.number))"
    }

    /// The bills among `entries` that are none because there is nothing to pay, as the person said, by the mail or paper that they stand in and the mail that brought it.
    static func nothing(_ mails: [FolderMail], _ entries: [FolderEntry]) -> [Int: FolderEntry] {
        let part = Dictionary(mails.compactMap { m in m.part.map { (m.id, $0) } }) { a, _ in a }, out = entries.filter { e in e.gone && FolderBill.of(e).map { $0.told == nothing || $0.follows == nothing } == true }
        return Dictionary(out.flatMap { e in [e.mail, part[e.mail]].compactMap(\.self).map { ($0, e) } }) { _, b in b }
    }

    // MARK: The words

    /// What an answer says of a bill.
    static func says(_ answer: String) -> String { switch answer { case noDay: "No day to pay by"; case taken: "Taken by itself"; default: "Nothing to pay" } }
    /// The receipt `said` of an answer about a bill of `name`, with the `others` that have it too: the first few by name.
    static func receipt(_ said: String, _ others: [String]?, _ name: String) -> String {
        guard let others else { return said }
        let n = others.count, most = 3
        if n == 0 { return "\(said). Also for later bills of \(name) like this one" }
        return "\(said). Also for " + (n == 1 ? "1 other bill" : "\(n) other bills") + " of \(name): " + others.prefix(most).joined(separator: ", ") + (n > most ? " and \(n - most) more" : "")
    }
    /// Why the bill `i` of `name` asks nothing, when it follows an answer, else blank.
    static func line(_ i: FolderBill.Info, _ name: String) -> String { i.follows.isEmpty ? "" : "\(says(i.follows)), as you said for another bill of \(name)." }
    /// The same for a mail whose bill `i` is none, also when they said it of this very one.
    static func none(_ i: FolderBill.Info) -> String { let l = line(i, FolderBill.who(i.payee)); return l.isEmpty ? "Nothing to pay, as you said." : l }
    /// The answer that can be taken back on the bill `i` of `name`, or blank.
    static func note(_ i: FolderBill.Info, _ name: String) -> String {
        let a = i.follows.isEmpty ? answer(i) : i.follows
        if a.isEmpty { return "" }
        return says(a) + (i.alone || !i.kind.isEmpty || i.payee.isEmpty ? "" : ", also for other bills of \(name)")
    }
    static let takeBack = "Take back your answer", tookBack = "Your answer is taken back"
}
