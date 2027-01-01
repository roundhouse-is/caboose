import Foundation

/// What has to happen next, and who has to do it. `by` is the last day, or the day that was promised.
nonisolated struct NextStep: Equatable { let yours: Bool, words: String, by: Day?, since: Day, entry: FolderEntry? }

/// Everything on the page that follows from the entries. Pure, so the same entries always give the same page.
/// A value that is worked out when it is asked for first. The copies of a state share it.
nonisolated final class WorkedOut<T: Sendable>: @unchecked Sendable {
    private let lock = NSLock()
    private var kept: T?
    func callAsFunction(_ make: () -> T) -> T { lock.withLock { if let kept { return kept }; let v = make(); kept = v; return v } }
}

nonisolated struct FolderState: Sendable {
    private let steps = WorkedOut<[FolderEntry]>(), unknown = WorkedOut<[BillCase]>()
    private static let steps = #"\b(\d+|one|two|three|four|five|six|seven|eight|nine|ten|eleven|twelve)\s+(open\s+)?steps?\b"#
    let mails: [FolderMail], zone: TimeZone, given: [FolderEntry]
    /// The day it is, for what stands now: an absence whose day has passed is over.
    let today: Day
    private let newest: [FolderEntry], now: [FolderEntry], byId: [Int: FolderEntry]
    /// The entries that no stored link puts behind another one.
    private let free: Set<Int>
    /// Newest first. Numbers and people have a part of their own.
    let timeline: [FolderEntry], numbers: [FolderEntry]
    /// What speaks against a word of the person and waits for their answer.
    let asks: [FolderEntry]
    /// The papers stand apart from the mails, since one says nothing about who wrote last.
    let inside: [FolderMail], waiting: [FolderMail], papers: [FolderMail]
    /// The mails that gave an entry which the person took out.
    private let emptied: Set<Int>
    /// The papers that the person sent, with the mails that brought them: nothing on them is theirs to pay.
    private let notOwed: Set<Int>
    /// Health medicines, diagnoses, findings, care steps and safety-net items kept separately from timeline, numbers and next step.
    let medicines: [FolderEntry]
    let diagnoses: [FolderEntry]
    let findings: [FolderEntry]
    let careSteps: [FolderEntry]
    let safetyNets: [FolderEntry]
    let notices: [FolderEntry]
    /// The folder's people, the practice and patient included; the People part reads this list.
    let people: [FolderEntry]
    /// Candidate doctor cards read from Find a doctor.
    let candidates: [FolderEntry]
    /// Term facts, oldest first, kept out of the timeline.
    let terms: [FolderEntry]
    /// What says that a bill is paid, by the step of that bill.
    private let payments: [Int: [FolderEntry]]
    /// The bills read from papers, oldest first, with what each said. See `FolderBill`. Read once: a page of 500 bills asks for them many times.
    let bills: [(FolderEntry, FolderBill.Info)]
    /// The cases that `bills` make.
    let groups: [BillJoin.Group]
    private let billSteps: Set<Int>
    /// What the person closed of the bookings. Only `FolderTrip`, `Ahead` and the count of today read it.
    let closings: [Closing.Kept]
    /// What may be the return of a rental or the start of another car, for the page to ask, see `RentalEnd`.
    let rentalAsks: [RentalEnd.Ask]
    /// The returns that another mail tells, for the notices, see `Ahead`.
    let rentalEnds: [RentalEnd.End]
    /// Patient name when this health folder is for someone else, or empty for the user's own folder.
    let patient: String
    /// The bookings that do not run because their ticket is cancelled, see `TicketCancel.lost`.
    private(set) var lost: Set<Int> = []
    let cancels: [CancelTold]?
    /// Whether the others owe something, see `FolderTold.owed`. Nil where nobody looked: then every step says whose turn it is.
    let owed: Owed?
    /// The journey, when the bookings make one.
    private(set) var trip: FolderTrip?
    /// The day view of a trip folder, which one booking is enough for.
    private(set) var dayTrip: FolderTrip?

    /// Where and when the trip is, from what the person set, the bookings and the `line`. Nil while nothing gives a place or a day.
    func frame(_ data: TripData, line: String, today: Day, calendar: [TripEvent] = []) -> TripFrame? {
        let f = TripFrame.of(data, FolderTrip.of(self, zone, least: 1, doubts: false)?.booked() ?? [], line: line, calendar: calendar, today: today)
        return f.empty ? nil : f
    }

    /// Medicines, diagnoses, findings, care steps, safety nets, notices, candidate cards, the practice and the patient stay out of the ordinary page; only the health parts read them.
    static func health(_ e: FolderEntry) -> Bool { e.kind == .medicine || e.kind == .diagnosis || e.kind == .finding || e.kind == .careStep || e.kind == .safetyNet || e.kind == .notice || e.kind == .candidate || (e.kind == .person && (e.label == "practice" || e.label == "patient")) }

    /// `cancels` is what was said about cancelled tickets, see `FolderTold.cancels`. Nil where nobody looked: then no booking goes with its ticket,
    /// since the person may have said that it stands.
    init(_ mails: [FolderMail], _ entries: [FolderEntry], zone: TimeZone = .current, today: Day = Day(.now, .current), cancels: [CancelTold]? = nil, owed: Owed? = nil) {
        let entries = BoardingCode.known(mails, entries, zone)
        // Only a folder with a journey has the pages for every traveller that `BringSame.task` knows. What the person wrote or confirmed stays.
        let travels = entries.contains { Leg.of($0)?.moves == true }
        let visible = FolderPapers.counted(mails, entries)
        let live = Self.live(visible, mails), gone = Set(live.filter(\.gone).map(\.id))
        let kept = live.filter { !gone.contains($0.id) && !($0.replaced.map(gone.contains) ?? false) }, ids = Set(kept.filter { !Self.quiet($0, mails, entries) }.map(\.id))
        let told = RentalEnd.of(RentalSame.of(kept.map { e in var e = e; if let r = e.replaced, !ids.contains(r) { e.replaced = nil }; return e }, mails, zone), mails, zone)
        rentalAsks = told.asks; rentalEnds = told.ends
        let asked = Set(told.asks.map(\.id)), put = Dictionary(told.entries.map { ($0.id, $0) }) { a, _ in a }
        let visibleSorted = told.entries.sorted { ($0.at, $0.id) > ($1.at, $1.id) }
        let all = visibleSorted.filter { !Self.health($0) && !People.kinds.contains($0.kind) && $0.kind != .term && $0.kind != .closed && !Self.quiet($0, mails, entries) && !(travels && $0.kind == .step && $0.mail > 0 && !$0.said && !$0.added && $0.fix == nil && !$0.confirmed && !$0.words.isBlank && BringSame.task($0.words).isEmpty) }
        func known(_ e: FolderEntry) -> Bool { e.kind == .number || e.kind == .person }
        free = Set(entries.filter { $0.replaced == nil }.map(\.id))
        self.mails = mails; self.zone = zone; self.today = today; self.cancels = cancels; self.owed = owed; given = visible.filter { !asked.contains($0.id) }.map { $0.kind == .plan ? put[$0.id] ?? $0 : $0 }; newest = all
        let owing = Self.bills(all), groups = BillJoin.groups(owing)
        bills = owing; self.groups = groups; billSteps = Set(owing.map(\.0.id))
        now = all.filter(\.current); payments = Self.shared(Self.payments(now, all), groups); byId = Dictionary(all.map { ($0.id, $0) }) { a, _ in a }
        medicines = visibleSorted.filter { $0.kind == .medicine }
        diagnoses = visibleSorted.filter { $0.kind == .diagnosis }
        findings = visibleSorted.filter { $0.kind == .finding }
        careSteps = visibleSorted.filter { $0.kind == .careStep }
        safetyNets = visibleSorted.filter { $0.kind == .safetyNet }
        notices = visibleSorted.filter { $0.kind == .notice }
        people = visibleSorted.filter { $0.kind == .person && !$0.gone }
        candidates = visibleSorted.filter { $0.kind == .candidate && !$0.gone }
        terms = visibleSorted.filter { $0.kind == .term }
        closings = visibleSorted.compactMap { e in
            guard let c = Closing.of(e), let d = FolderCheck.date(e.value) else { return nil }
            let own = entries.filter { c.entries.contains($0.id) }
            let others = own.isEmpty ? [] : Set(entries.filter { o in own.contains { BookingTerms.apart($0, o) } }.map(\.id)).subtracting(c.entries)
            return .init(closing: c, words: e.words, day: d, time: FolderCheck.time(e.value).map(Leg.clock), on: Day(e.at, zone), others: others)
        }
        patient = visibleSorted.first { $0.kind == .person && $0.label == "patient" }?.value.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        timeline = all.filter { !known($0) && $0.kind != .subscription && $0.doubt != .asks }
        asks = all.filter { $0.doubt == .asks && !$0.sure }
        emptied = Set(visible.filter { $0.gone && !$0.said }.map(\.mail))
        // The papers, and the mails they came with, that are invoices of the person or may be: nothing on them is to pay, see `BillSide`.
        let theirs = Set(visible.filter { BillSide.of($0) != nil }.map(\.mail) + owing.filter { BillSide.asks($0.1) }.map(\.0.mail)).filter { $0 > 0 }
        let notOwed = theirs.isEmpty ? theirs : theirs.union(mails.filter { theirs.contains($0.id) }.compactMap(\.part))
        self.notOwed = notOwed
        // An account that the person did not choose for the bill of its paper, or has not chosen yet: nothing gives it as the one to pay into.
        func rejected(_ e: FolderEntry) -> Bool {
            func plain(_ a: String) -> String { a.filter { !$0.isWhitespace }.uppercased() }
            return e.kind == .number && e.label == FolderBill.account && !e.said && !e.added && e.fix == nil
                && (notOwed.contains(e.mail) || owing.contains { b, i in b.mail == e.mail && !b.said && !b.added && (i.account.isEmpty ? i.looked : plain(i.account) != plain(e.value) || i.check && i.why == FolderBill.account) })
        }
        numbers = all.reversed().filter { known($0) && ($0.replaced == nil || !$0.sure) && !rejected($0) }
        inside = mails.filter { $0.place == .inside && !$0.isPaper }; waiting = mails.filter { $0.place == .waits }
        papers = mails.filter { $0.isPaper && !FolderPapers.gone($0, mails) }
        if let cancels { lost = TicketCancel.lost(self, cancels) }
        trip = FolderTrip.of(self, zone, doubts: true)
        dayTrip = trip ?? FolderTrip.of(self, zone, least: 1, doubts: true)
    }

    /// The accounts among `numbers` of the open bills whose page asks which of two accounts is right, see `BillCase.held`.
    var heldAccounts: Set<Int> {
        let l = numbers.filter { $0.kind == .number && $0.label == FolderBill.account && !$0.said && !$0.added }
        guard !l.isEmpty, bills.count > 1 else { return [] }
        let papers = Set(BillCases.of(self, zone: zone, today: today).filter { $0.held != nil }.flatMap { $0.papers.map(\.mail) })
        return Set(l.filter { papers.contains($0.mail) }.map(\.id))
    }
    func day(_ d: Date) -> Day { Day(d, zone) }
    /// The journey that the page of a folder shows. One that is a trip, or that the person said is none, stays as it is; another one needs more
    /// than appointments of the person.
    func journey(trip isTrip: Bool, not: Bool) -> FolderTrip? { isTrip ? dayTrip : trip.flatMap { $0.ownDays && !not ? nil : $0 } }
    @MainActor func journey(_ f: Folder) -> FolderTrip? { journey(trip: f.kindName == Folder.tripKind, not: f.trip.not) }
    func mail(_ e: FolderEntry) -> FolderMail? { e.said ? nil : mails.first { $0.id == e.mail } }
    /// True for a step or a promise that only says that somebody is away, which is no step at all. The page leaves it out.
    func quiet(_ e: FolderEntry) -> Bool { Self.quiet(e, mails, given) }
    /// What the reading of `m` says about an absence.
    private static func absences(_ m: FolderMail, _ all: [FolderEntry]) -> [FolderEntry] { all.filter { $0.kind == .event && $0.label == FolderEntry.away && !$0.said && $0.mail == m.id } }
    /// True for a step or a promise of an automatic answer that only says that somebody is away. That a program sent a mail is not enough,
    /// since notices, tickets and bills are sent the same way: the reading has to say that the mail is about an absence. In doubt the entry
    /// stays, so a step of the person with a day, a bill, and what the person corrected or confirmed are never left out.
    static func absent(_ e: FolderEntry, _ m: FolderMail, _ all: [FolderEntry]) -> Bool {
        guard e.kind == .step || e.kind == .deadline, !e.said, m.answer, e.fix == nil, !e.confirmed, FolderBill.of(e) == nil else { return false }
        let away = absences(m, all)
        guard !away.isEmpty else { return false }
        guard let day = FolderCheck.date(e.kind == .step ? e.due : e.value) else { return e.kind == .step }
        // The day somebody is back is no promise. Any other day is one.
        return !e.yours && away.contains { FolderDates.find($0.quote).contains { $0.names(day) } }
    }
    static func quiet(_ e: FolderEntry, _ mails: [FolderMail], _ all: [FolderEntry]) -> Bool {
        guard e.kind == .step || e.kind == .deadline, !e.said, !e.posted, let m = mails.first(where: { $0.id == e.mail }) else { return false }
        return absent(e, m, all)
    }
    /// True when a program sent `m` and the reading says that it is about an absence.
    static func away(_ m: FolderMail, _ all: [FolderEntry]) -> Bool { m.auto && !absences(m, all).isEmpty }
    /// The steps of `entries` whose link rests on an old rule, each with the link that holds now: they gave way to a step of the other side,
    /// or to one that only says that somebody is away. Every other link stays, since those of an earlier version can rest on an answer of the
    /// decision model that is kept nowhere else, as when two folders were put together.
    static func misplaced(_ entries: [FolderEntry], _ mails: [FolderMail], _ zone: TimeZone, sameTask: @escaping (FolderEntry, FolderEntry) -> Bool? = { _, _ in nil }) -> [FolderEntry] {
        let byId = Dictionary(entries.map { ($0.id, $0) }) { a, _ in a }
        let ids = Set(entries.filter { e in
            guard e.kind == .step, let n = e.replaced.flatMap({ byId[$0] }), n.kind == .step else { return false }
            return n.yours != e.yours || quiet(n, mails, entries)
        }.map(\.id))
        guard !ids.isEmpty else { return [] }
        return settle(entries, mails, zone: zone, sameTask: sameTask).compactMap { n in
            guard ids.contains(n.id), var e = byId[n.id], e.replaced != n.replaced else { return nil }
            e.replaced = n.replaced
            return e
        }
    }
    /// True when the sentence of a doubtful `e` stands in its paper, but the reading went across the columns of the paper, so the check could
    /// not find it whole. The page says so once for the paper, see `scrambled`, and the row asks nothing.
    func unchecked(_ e: FolderEntry) -> Bool {
        guard e.doubt == .compare && !e.sure, let m = mail(e) else { return false }
        let p = FolderPapers.speaker(m, mails)
        return p.isPaper && FolderPapers.columns(p) && FolderCheck.scattered(p.text, e.quote)
    }
    /// The papers that have such entries, with those entries.
    var scrambled: [(paper: FolderMail, entries: [FolderEntry])] {
        let l = newest.filter { !$0.gone && unchecked($0) }
        return mails.compactMap { m in let mine = l.filter { $0.mail == m.id }; return mine.isEmpty ? nil : (m, mine) }
    }
    /// What `e` came from, in a word: paper, letter or mail.
    func from(_ e: FolderEntry) -> String { e.posted ? "letter" : mail(e)?.isPaper == true ? "paper" : "mail" }
    /// True for a booking whose day stands nowhere in the paper or mail it came from.
    func dayless(_ e: FolderEntry) -> Bool { e.kind == .plan && mail(e).map { !PlanCheck.dayIn(e.value, FolderPapers.speaker($0, mails).text) } == true }
    var empty: Bool { newest.isEmpty }
    var promised: FolderEntry? { now.first { $0.kind == .deadline } }
    /// Every current promise of the others, newest first.
    var promisedAll: [FolderEntry] { now.filter { $0.kind == .deadline } }
    /// The day they promised, when it is no earlier than `since`, the day the turn began. One before it was of an earlier round.
    private func promise(_ since: Day) -> Day? { promised.flatMap { FolderCheck.date($0.value) }.flatMap { $0 >= since ? $0 : nil } }

    /// The booking that `e` holds, cancelled also when only its ticket is.
    func leg(_ e: FolderEntry) -> Leg? {
        guard var l = Leg.of(e) else { return nil }
        if lost.contains(e.id) { l.cancelled = true }
        return l
    }
    /// The bookings that hold now, one entry for each.
    var plans: [FolderEntry] { now.filter { $0.kind == .plan } }
    /// Every booking read from a source, including one replaced later and a doubtful one.
    var bookedEntries: [FolderEntry] { newest.filter { $0.kind == .plan && !$0.gone } }
    /// Every booking read from a source, including one taken out, for deciding what a ticket term has already been read as.
    var writtenBookings: [FolderEntry] { Self.live(given, mails).filter { $0.kind == .plan } }
    /// The cover steps of uncovered trains, open or done.
    var coverSteps: [FolderEntry] { newest.filter { $0.kind == .step && $0.label == "cover" } }
    /// True when the person marked `e` done, by a word, by an answering mail or by the card of a letter.
    func stepDone(_ e: FolderEntry) -> Bool {
        guard e.kind == .step else { return false }
        let since = max(e.at, e.mine ? e.fixed ?? e.at : e.at)
        return ended(e) != nil || redone(e) != nil || answeredByMail(e, since) != nil || didAt(e, since) != nil
    }
    /// The bookings of the trip, including a doubtful one that must show as doubtful instead of vanishing.
    var planEntries: [FolderEntry] { newest.filter { $0.kind == .plan && ($0.current || ($0.replaced == nil && $0.doubt == .compare)) } }
    /// The entries about the booking of `e`, oldest first, and `e` itself last. Doubtful ones are not in it.
    func chain(_ e: FolderEntry) -> [FolderEntry] { newest.filter { $0.replaced == e.id && $0.sure && $0.id != e.id }.sorted { ($0.at, $0.id) < ($1.at, $1.id) } + [e] }
    /// The parts of the rental of `e` that only `RentalSame` and `RentalEnd` join, `e` itself among them: no link is stored, so what is said of the
    /// one has to be said of all.
    func parts(_ e: FolderEntry) -> Set<Int> {
        guard free.contains(e.id), byId[e.id] != nil, Leg.of(e)?.type == Leg.car else { return [e.id] }
        func head(_ id: Int) -> Int { var x = id, seen: Set<Int> = []; while seen.insert(x).inserted, let r = byId[x]?.replaced { x = r }; return x }
        let h = head(e.id)
        return Set(newest.filter { free.contains($0.id) && Leg.of($0)?.type == Leg.car && head($0.id) == h }.map(\.id)).union([e.id])
    }
    /// The place that was looked up for the booking `e`, also for another part of its rental in the same town: the newest that has an address.
    func place(_ e: FolderEntry) -> TripPlace? {
        let ids = parts(e)
        if ids.count < 2 { return e.place }
        func town(_ x: FolderEntry) -> String { Leg.of(x).map(RentalBranch.town) ?? "" }
        let here = town(whole(e))
        let all = chain(e).filter { x in
            if x.id == e.id { return true }
            let t = town(x)
            return ids.contains(x.id) && (t.isEmpty || here.isEmpty || BookingTerms.near(TripSpot(name: t), TripSpot(name: here)))
        }.compactMap(\.place)
        return all.last { !$0.address.isEmpty } ?? all.last
    }
    /// True when `e` says of `old` only at what time of the same day it is.
    static func timed(_ old: FolderEntry, _ e: FolderEntry) -> Bool {
        old.kind == e.kind && old.value.count == 10 && FolderCheck.date(old.value) != nil && FolderCheck.time(e.value) != nil && e.value.hasPrefix(old.value)
    }
    /// A day alone says nothing new about a booking that had a time on that day.
    static func held(_ old: String, _ new: String) -> String { new.count == 10 && old.hasPrefix(new) ? old : new }
    /// True when an appointment or deadline has the same kind, day, time and words: the same one, settled in code.
    static func equalMoved(_ a: FolderEntry, _ b: FolderEntry) -> Bool {
        let ta = FolderCheck.time(a.value), tb = FolderCheck.time(b.value)
        return a.kind == b.kind && FolderCheck.date(a.value) == FolderCheck.date(b.value) && ta?.hour == tb?.hour && ta?.minute == tb?.minute && plain(a.words) == plain(b.words)
    }

    /// What took the place of `e`, when it says something else.
    func changed(_ e: FolderEntry) -> FolderEntry? {
        guard var x = e.replaced.flatMap({ byId[$0] }) else { return nil }
        var seen: Set<Int> = []
        while let r = x.replaced, seen.insert(x.id).inserted, let n = byId[r] { x = n }
        return x.id != e.id && (x.value != e.value || x.kind == .step) ? x : nil
    }
    /// What `e` took the place of, when that said something else. A step is only the same thing told anew when it is of the same side and its
    /// mail gave no other step of that side: else the old one was about something else.
    func before(_ e: FolderEntry) -> FolderEntry? {
        func alone(_ e: FolderEntry) -> Bool { !newest.contains { $0.id != e.id && $0.kind == .step && $0.yours == e.yours && $0.said == e.said && $0.mail == e.mail && $0.message == e.message } }
        return newest.first { $0.replaced == e.id && changed($0) != nil && (e.kind != .step || $0.yours == e.yours && alone(e)) }
    }
    /// The entry of the person that `e` speaks against, or nil when they took out what it says.
    /// `same` is what the decision model said of pairs, see `FolderTold.movedSame`.
    func against(_ e: FolderEntry, _ same: [String: Bool] = [:]) -> FolderEntry? {
        if e.kind == .plan { return newest.first { $0.mine && $0.current && $0.at < e.at && Leg.rank($0, e) > 0 } }
        let l = newest.filter { $0.mine && $0.kind == e.kind && $0.at < e.at && $0.current && (Self.single.contains(e.kind) || Self.equal(e.kind, Self.held(e), $0.was ?? "")) && same[Self.pairKey($0.id, e.id)] != false }
        guard e.kind == .appointment || e.kind == .deadline else { return l.first }
        // A folder can hold several days of the person: it is the one that was found to be the same, or that has the same words, and only then the newest.
        return l.first { same[Self.pairKey($0.id, e.id)] == true } ?? l.first { Self.plain($0.words) == Self.plain(e.words) } ?? l.first { Self.calledAlike($0, e) } ?? l.first
    }

    /// What the person has not seen yet. `mails` gave no entry, and `waiting` is how many more wait for them.
    struct News { var entries: [FolderEntry] = [], mails: [FolderMail] = [], waiting = 0; var none: Bool { entries.isEmpty && mails.isEmpty && waiting == 0 } }
    /// What came in after `since`, the `Folder.seen` of the last visit.
    func news(_ since: Date?) -> News {
        let l = Self.fresh(mails, since), came = l.filter { $0.place == .inside }, open = Set(asks.map(\.id))
        let ids = Set(came.map(\.id)).union(since.map { s in papers.filter { !$0.own && $0.found != FolderMail.old && ($0.readAt ?? .distantPast) > s }.map(\.id) } ?? [])
        let new = newest.filter { !$0.said && ids.contains($0.mail) && ($0.replaced == nil || !$0.sure) && !open.contains($0.id) }, told = Set((new + asks).map(\.mail)).union(emptied)
        return News(entries: new, mails: came.filter { !told.contains($0.id) }, waiting: l.count - came.count)
    }
    /// The mails of others that gave the page something after `since`. None before the first look.
    static func fresh(_ mails: [FolderMail], _ since: Date?) -> [FolderMail] { since.map { s in mails.filter { !$0.own && !$0.isPaper && ($0.news ?? .distantPast) > s } } ?? [] }

    /// The number of this kind that was known before the doubtful `e`.
    func known(_ e: FolderEntry) -> FolderEntry? { numbers.first { $0.sure && $0.label == "phone" && $0.at < e.at && $0.value != e.value } }

    /// True when a visit step's day had passed when a newer mail came. Any other late step stays open until it is done or taken out.
    private func over(_ e: FolderEntry) -> Bool {
        guard e.kind == .step, e.label == "visit", !billSteps.contains(e.id), let d = FolderCheck.date(e.due) else { return false }
        return inside.contains { !$0.failed && day($0.at) > d }
    }
    /// When the card of its letter said that the step `e` is done, or nil. It is the step of the letter itself or one that asks for the same in
    /// its place, unless that came later.
    private func ended(_ e: FolderEntry) -> Date? {
        let from = max(e.at, e.mine ? e.fixed ?? e.at : e.at)
        func about(_ d: FolderEntry, _ s: FolderEntry) -> Bool { s.kind == .step && Self.same(s, done: d) && (s.id == e.id || last(s) == e.id && Self.alike(s, e)) }
        return now.filter { d in d.posted && d.label == FolderEntry.done && d.at >= from && newest.contains { about(d, $0) } }.map(\.at).min()
    }
    /// True when the person sent `m` in answer to `src`. Without a source mail or thread reference any own mail counts.
    static func answers(src: FolderMail?, _ m: FolderMail) -> Bool {
        guard let src, !m.refs.isEmpty else { return true }
        let ids = Set(([src.messageId] + src.refs).filter { !$0.isEmpty })
        return m.refs.contains { ids.contains($0) }
    }
    /// True when the person sent `m` in answer to the mail of `e`. Without a thread reference any own mail counts.
    func answers(_ e: FolderEntry, _ m: FolderMail) -> Bool { Self.answers(src: mail(e), m) }
    /// When an own mail actually answered `e`, as recorded by `FolderWork.replySent` or the decision model in `FolderWork.read`.
    private func answeredByMail(_ e: FolderEntry, _ since: Date) -> Date? {
        guard e.label != "visit", !billSteps.contains(e.id) else { return nil }
        return now.filter { d in
            d.label == FolderEntry.done && d.mail > 0 && !d.said && !d.posted && d.quote == FolderEntry.answered && d.at > since &&
                Self.plain(d.words) == Self.plain(Self.did(e.words)) && mail(d).map { $0.own && answers(e, $0) } == true
        }.map(\.at).min()
    }
    /// The bills of `now` that something says are paid. An entry names its bill. One of version 0.18.1 has only its words, which the bill of every
    /// month shares: it is about the nearest earlier bill with these words and about no other. What the person wrote in words of their own is about
    /// a bill when the folder held only that one.
    private static func payments(_ now: [FolderEntry], _ all: [FolderEntry]) -> [Int: [FolderEntry]] {
        let done = now.filter { $0.kind == .event && $0.label == FolderEntry.done }
        guard !done.isEmpty else { return [:] }
        let bills = all.filter { $0.yours && FolderBill.of($0) != nil }.map { (step: $0, from: max($0.at, $0.mine ? $0.fixed ?? $0.at : $0.at), words: plain(did($0.words))) }
        var out: [Int: [FolderEntry]] = [:]
        // Two entries of 0.18.1 are about two bills, so each takes one that no other has.
        var taken = Set(done.compactMap { BillMail.paidOf($0)?.step }.filter { $0 != 0 })
        for d in done.sorted(by: { ($0.at, $0.id) < ($1.at, $1.id) }) {
            let said = BillMail.paidOf(d)
            if let step = said?.step, step != 0 { out[step, default: []].append(d); continue }
            let before = bills.filter { $0.from <= d.at }, words = plain(d.words)
            let same = before.filter { $0.words == words }, free = same.filter { !taken.contains($0.step.id) }, near = (free.isEmpty ? same : free).max { ($0.step.at, $0.step.id) < ($1.step.at, $1.step.id) }
            if let near { taken.insert(near.step.id) }
            if let b = near ?? (d.said && said == nil && d.quote != "Done" && before.count == 1 ? before[0] : nil) { out[b.step.id, default: []].append(d) }
        }
        return out
    }
    /// The words that settle a bill: those about it, and for the newest paper of a case those about its copies too, see `BillJoin.Group.told`.
    /// When a later full-sum reminder arrives after the owner paid their partial share, the earlier share-stated payment keeps owner debt closed.
    private static func shared(_ words: [Int: [FolderEntry]], _ groups: [BillJoin.Group]) -> [Int: [FolderEntry]] {
        guard !words.isEmpty else { return words }
        return groups.reduce(into: words) { out, g in
            var l = g.all.flatMap { x in (words[x.id] ?? []).filter { g.told(x, $0.at) } }
            if l.isEmpty, g.isInsurerRestReminder({ words[$0.id]?.isEmpty == false }) {
                l = g.all.filter { $0.id != g.newest.id && $0.info.shareStated && !$0.info.isRefundFlow }.flatMap { words[$0.id] ?? [] }
            }
            if !l.isEmpty { out[g.newest.id] = l }
        }
    }
    func paidWords(_ e: FolderEntry) -> [FolderEntry] { payments[e.id] ?? [] }
    /// The word that the bill of step `e` is paid, the newest, or nil.
    func paidBy(_ e: FolderEntry) -> FolderEntry? { payments[e.id]?.max { $0.at < $1.at } }
    private var words: [(FolderEntry, BillMail.PaidProof)] { now.filter { $0.kind == .event && $0.label == FolderEntry.done }.compactMap { e in BillMail.paidOf(e).map { (e, $0) } } }
    /// The word that the bill of a mail is paid, for the steps of the bills of its papers of which nobody knows whether they are the one.
    var asked: [Int: FolderEntry] { Dictionary(words.sorted { $0.0.at < $1.0.at }.flatMap { e, p in p.asks.map { ($0, e) } }) { _, b in b } }
    /// The word about the bill of a mail that the bills `steps` of its papers have now, the newest, or nil.
    func paidOver(_ steps: Set<Int>) -> FolderEntry? { words.filter { _, p in p.of != nil && (steps.contains(p.step) || p.asks.contains(where: steps.contains)) }.max { $0.0.at < $1.0.at }?.0 }
    /// True when the person said after `since` that they did `e`. A Done on a card ends only the step with its words, and one of a bill only that bill, see `paidBy`.
    private func didAt(_ e: FolderEntry, _ since: Date) -> Date? {
        if billSteps.contains(e.id) { return payments[e.id]?.map(\.at).min() }
        return now.filter { d in d.label == FolderEntry.done && d.said && d.at > since && (d.quote != "Done" || Self.plain(d.words) == Self.plain(Self.did(e.words))) }.map(\.at).min()
    }
    /// When the person said that they did the step `e`, which a later mail asks for again. The model is told what was done, and a step that has to
    /// be done once more gets words that say so, so the same words are the same step. Never a bill: next month's has the same words.
    private func redone(_ e: FolderEntry) -> Date? {
        guard e.yours, !billSteps.contains(e.id) else { return nil }
        return now.filter { $0.said && $0.label == FolderEntry.done && $0.at < e.at && Self.plain($0.words) == Self.plain(Self.did(e.words)) }.map(\.at).min()
    }
    /// The entry that holds in the place of `e`.
    private func last(_ e: FolderEntry) -> Int {
        var x = e, seen: Set<Int> = []
        while let r = x.replaced, seen.insert(x.id).inserted, let new = byId[r] { x = new }
        return x.id
    }
    /// `done` is the word of the card of a letter that its step `e` is done. The words are those that the letter gave, also after the person wrote
    /// others.
    static func same(_ e: FolderEntry, done d: FolderEntry) -> Bool {
        let was = e.mine ? e.was ?? "" : ""
        return e.posted && e.mail == d.mail && e.quote == d.quote && d.words == did(was.isEmpty ? e.words : was)
    }
    static func did(_ words: String) -> String { "Done: \(words)" }
    /// The step of an earlier mail that each new step of `found` would take the place of, paired with it, when their words differ. A mail with two
    /// steps of one side asks for two things, and what the person wrote or said stays theirs.
    static func again(_ found: [FolderEntry], _ known: [FolderEntry]) -> [(new: FolderEntry, old: FolderEntry)] {
        Dictionary(grouping: found.filter { $0.kind == .step }) { "\($0.mail) \($0.message?.uuidString ?? "") \($0.yours)" }.values.compactMap { $0.count == 1 ? $0[0] : nil }.compactMap { e in
            known.filter { $0.kind == .step && $0.current && $0.yours == e.yours && $0.at < e.at && $0.fix == nil && !$0.said }.max { ($0.at, $0.id) < ($1.at, $1.id) }
                .flatMap { plain($0.words) == plain(e.words) ? nil : (e, $0) }
        }
    }
    /// The last step of a chain can be about something else.
    private static func alike(_ a: FolderEntry, _ b: FolderEntry) -> Bool { plain(a.words) == plain(b.words) || !a.due.isEmpty && a.due == b.due && a.label == b.label }

    /// The steps of bills that a later paper of their case has taken over, see `BillJoin.superseded`.
    private var taken: Set<Int> { BillJoin.superseded(groups) }
    /// The steps of cases that a receipt, paid invoice, direct debit, insurer-pays-all, or paid-full refund settles, whatever the order within one mail.
    private var settledCases: Set<Int> { Set(groups.filter { $0.done || $0.effectiveInsurerPaysAll || $0.newest.info.isRefundFlow }.flatMap { $0.all.map(\.id) }) }
    /// The start and leg of `x` as the chain of newer readings leaves it, as `FolderTrip.of` reads them.
    private func effective(_ x: FolderEntry) -> (String, Leg)? {
        var old: (String, Leg)?
        for n in chain(x) {
            guard let l = Leg.of(n) else { continue }
            if let o = old {
                let held = Self.held(o.0, n.value)
                old = (held, o.1.with(l, sameStart: Bookings.sameStart(held, o.0)))
            } else { old = (n.value, l) }
        }
        return old
    }
    /// `e` with what the other parts of its rental tell, for a reader of one entry. Every other entry is as it is.
    func whole(_ e: FolderEntry) -> FolderEntry {
        guard parts(e).count > 1 || (Leg.of(e)?.type == Leg.car && chain(e).count > 1), let (start, leg) = effective(e) else { return e }
        var e = e; e.value = start; e.plan = leg.text; return e
    }
    /// True when a ticket for the part of this uncovered train is in the folder now.
    private func covered(_ e: FolderEntry) -> Bool {
        guard e.kind == .step, e.label == "cover", let part = CoverPart.parse(e.plan), let day = FolderCheck.date(part.start) else { return false }
        func same(_ a: String, _ b: String) -> Bool { !a.isEmpty && !b.isEmpty && Self.plain(a) == Self.plain(b) }
        return plans.contains { x in
            guard let (start, l) = effective(x) else { return false }
            return l.moves && !l.cancelled && !l.notCovered && FolderCheck.date(start) == day && same(part.from, l.from.name.isEmpty ? l.from.code : l.from.name) && same(part.to, l.to.name.isEmpty ? l.to.code : l.to.name)
        }
    }
    private var activeSteps: [FolderEntry] {
        let taken = taken, settled = settledCases, partly = groups.filter { $0.rest != nil || $0.owed.isSplitShare || $0.owed.unstatedShare || $0.owed.shareCurrencyMismatch }
        return now.filter { e in
            guard e.kind == .step, !over(e), !taken.contains(e.id), !settled.contains(e.id), !covered(e), !(e.label == FolderBill.pay && notOwed.contains(e.mail) && !billSteps.contains(e.id)) else { return false }
            return true
        }.map { e in
            // What is left to pay of a bill, or the owner's stated share / unstated gate.
            guard let g = partly.first(where: { $0.newest.id == e.id }) else { return e }
            let owed = g.owed
            var e = e; e.words = FolderBill.words(owed); e.plan = FolderBill.write(owed); return e
        }
    }
    private var pendingSteps: [FolderEntry] { newest.filter { $0.kind == .step && $0.yours && $0.doubt == .new && !$0.sure } }
    private func endedSteps(_ all: [FolderEntry]) -> [Int: Date] {
        Dictionary((all + pendingSteps).compactMap { e in (ended(e) ?? redone(e)).map { (e.id, $0) } }) { a, _ in a }
    }
    /// Every open step of the folder, the person's first and then the others, soonest first.
    var stepCards: [FolderEntry] { steps(openCards) }
    private func openCards() -> [FolderEntry] {
        let all = activeSteps, done = endedSteps(all)
        return all.filter { e in
            if e.kind == .safetyNet || done[e.id] != nil || (e.doubt == .new && !e.sure) { return false }
            if !e.yours { return true }
            let since = max(e.at, e.mine ? e.fixed ?? e.at : e.at)
            return answeredByMail(e, since) == nil && didAt(e, since) == nil
        }.sorted { a, b in
            let ay = a.yours ? 0 : 1, by = b.yours ? 0 : 1
            return (ay, a.due.isEmpty ? "9999" : a.due, a.id) < (by, b.due.isEmpty ? "9999" : b.due, b.id)
        }
    }
    /// Every open step of the person, soonest first. An answer by mail or a word that it is done leaves no row.
    var openSteps: [FolderEntry] { let unknown = unknownBills; return stepCards.filter { $0.yours && !unknown.contains($0.id) } }
    /// The steps of the bills of which nobody knows whether they are paid, see `BillCases.unknown`. They stay on the page, and nothing calls them open, due or late.
    var unknownBills: Set<Int> { Set(unknownCases.flatMap { $0.papers.map(\.step) }) }
    /// Also what may be a second copy of a bill that is listed, what the person may have sent themselves, and insurer bills whose share is unstated or has a currency mismatch.
    private var unknownCases: [BillCase] { unknown { bills.isEmpty ? [] : BillCases.of(self, zone: zone, today: today).filter { $0.unknown || $0.open && ($0.compare?.rule == BillJoin.copy || BillSide.asks($0.info) || $0.info.unstatedShare || $0.info.shareCurrencyMismatch) } } }
    /// The open bills that are not called late on the day after theirs, because a direct debit may have paid them and the page asks that then. Notices are planned ahead.
    var collectedBills: Set<Int> {
        guard bills.contains(where: { BillPaper.settled.contains($0.1.paper) }) else { return [] }
        return Set(BillCases.of(self, zone: zone, today: today.plus(days: 365)).filter { c in
            guard c.unknown, let ask = c.compare, let due = c.due else { return false }
            return max(ask.here.info.paid, ask.there.info.paid) <= due.plus(days: 1).iso
        }.map(\.id))
    }
    /// Those of `unknownBills` that wait for the person's answer, see `BillCase.asked`: one step for each bill, soonest first. A notice asks about them, and does not call them open.
    var askedBills: [FolderEntry] {
        let l = Set(unknownCases.filter { $0.asked != nil }.map(\.id))
        return l.isEmpty ? [] : stepCards.filter { l.contains($0.id) && $0.yours }.sorted { ($0.due.isEmpty ? "9999" : $0.due, $0.id) < ($1.due.isEmpty ? "9999" : $1.due, $1.id) }
    }
    /// How many steps are said to be open.
    private var openCount: Int { let unknown = unknownBills; return stepCards.count { !unknown.contains($0.id) } }
    private static func bills(_ newest: [FolderEntry]) -> [(FolderEntry, FolderBill.Info)] { newest.reversed().compactMap { e in FolderBill.of(e).map { (e, $0) } } }

    /// The people who wrote by themselves that they are away, with the day they come back, soonest first. One line per person and day.
    var away: [(words: String, until: Day?)] {
        var out: [(String, Day?)] = []
        for m in mails.filter({ $0.auto && $0.place == .inside }).sorted(by: { ($0.at, $0.id) < ($1.at, $1.id) }) {
            let said = Self.absences(m, given).filter(\.sure)
            // A reply that says it in two languages gives two events of one absence: the earliest by time, then id, is the one shown.
            guard let e = said.min(by: { ($0.at, $0.id) < ($1.at, $1.id) }) else { continue }
            let sent = day(m.at)
            // The day is the one that its own sentence names. Without a year it is the next such day.
            func named(_ s: SeenDay) -> Day? {
                func of(_ y: Int) -> Day? { Day(String(format: "%04d-%02d-%02d", y, s.month, s.day)) }
                if let y = s.year { return of(y) }
                return of(sent.year).flatMap { $0 < sent ? of(sent.year + 1) : $0 }
            }
            let until = said.flatMap { FolderDates.find($0.quote).compactMap(named) }.max()
            // A notice stands until its day has passed, and not after a later mail that is no automatic reply from the same sender.
            let over = until.map { $0 < today } == true || mails.contains { $0.id != m.id && $0.place == .inside && !$0.auto && $0.sender.caseInsensitiveCompare(m.sender) == .orderedSame && $0.at > m.at }
            if !over { out.append((e.words, until)) }
        }
        var seen = Set<String>()
        return out.filter { seen.insert("\($0.0)\u{0}\($0.1?.iso ?? "")").inserted }.sorted { a, b in
            switch (a.1, b.1) {
            case let (x?, y?): x != y ? x < y : a.0 < b.0
            case (nil, _?): false
            case (_?, nil): true
            default: a.0 < b.0
            }
        }.map { (words: MailText.header($0.0), until: $0.1) }
    }

    /// Whose turn it is. Nil when nothing is open, also when the others have the turn and owe nothing, see `FolderOwed.none`.
    var next: NextStep? { turn.flatMap { FolderOwed.none(self, owed, $0) ? nil : $0 } }
    private var turn: NextStep? {
        let all = activeSteps, new = pendingSteps, done = endedSteps(all)
        func due(_ e: FolderEntry) -> (String, Int) { (e.due.isEmpty ? "9999" : e.due, e.id) }
        let unknown = unknownBills, steps = all.filter { done[$0.id] == nil && !unknown.contains($0.id) }, people = steps.filter(\.yours)
        func answeredAt(_ e: FolderEntry) -> Date? {
            let since = max(e.at, e.mine ? e.fixed ?? e.at : e.at)
            return answeredByMail(e, since) ?? didAt(e, since)
        }
        let mineOpen = people.filter { answeredAt($0) == nil }
        // Once the person did their part, what the others then said they would do is what is waited for, with its day.
        let did = mineOpen.isEmpty ? people.compactMap(answeredAt).max() : nil
        let theirs = did.flatMap { at in steps.filter { !$0.yours && $0.at > at }.min { due($0) < due($1) } }
        func doneAt(_ e: FolderEntry) -> (Date, String, Int) { (answeredAt(e) ?? .distantPast, e.due.isEmpty ? "9999" : e.due, e.id) }
        guard let e = mineOpen.min(by: { due($0) < due($1) }) ?? theirs ?? people.max(by: { doneAt($0) < doneAt($1) }) ?? steps.min(by: { due($0) < due($1) }) else {
            // Only doubtful ones are left, and what they ask for is not repeated here.
            if let e = new.first(where: { done[$0.id] == nil }) { return NextStep(yours: true, words: "Look at what is marked New", by: nil, since: day(e.at), entry: e) }
            return done.values.max().map { NextStep(yours: false, words: "You did your part. Wait for \(they)", by: promise(day($0)), since: day($0), entry: nil) }
        }
        let due = FolderCheck.date(e.due)
        guard e.yours else { return NextStep(yours: false, words: e.words, by: due ?? promise(day(e.at)), since: day(e.at), entry: e) }
        // Who says after their answer that it is still their turn knows better than the order of the mails.
        let since = max(e.at, e.mine ? e.fixed ?? e.at : e.at)
        if e.label != "visit", let answered = answeredByMail(e, since) { return NextStep(yours: false, words: "You answered. Wait for \(they)", by: promise(day(answered)), since: day(answered), entry: nil) }
        if let did = didAt(e, since) { return NextStep(yours: false, words: "You did your part. Wait for \(they)", by: promise(day(did)), since: day(did), entry: nil) }
        return NextStep(yours: true, words: e.words, by: due, since: day(e.at), entry: e)
    }

    /// The other side, by the name most of the mails have, or nil when none of theirs is in the folder.
    var other: String? {
        let names = inside.filter { !$0.own }.grouped { $0.name.isBlank ? Providers.domain($0.sender) : $0.name }
        return names.max { $0.all.count < $1.all.count }.flatMap { $0.key.isBlank ? nil : $0.key }
    }
    /// The other side, by the name most of the mails have.
    var they: String { other ?? "an answer" }

    /// Where it stands in the app's own words. They say less than a model would, and nothing that is not in an entry.
    func own(_ at: Date = .now, hasMail: Bool = true) -> String {
        if let trip { return trip.said(at) }
        var first = hasMail ? "No mail yet." : "No papers yet."
        let today = day(at)
        let coming = timeline.filter { e in e.current && e.kind == .appointment && Self.lastDay(e).map { $0 >= today } == true }.min { $0.value < $1.value }
        let n = next, open = openCount, count = open > 1 ? "\(open) open steps. " : ""
        if let n {
            first = count + (n.yours ? "Your turn: \(n.words)" + (n.by.map { ", by \($0.full)." } ?? ".") : "Waiting for \(they) since \(n.since.full).")
        } else if let c = coming {
            // The day of a mail is only that: what the mail tells of has a day of its own, or none.
            first = "\(c.words): \(Self.shown(c))."
        } else if let last = timeline.first(where: { $0.current && $0.kind == .event }) {
            first = "\(!last.added && !last.posted && mail(last)?.isPaper == false ? "Mail of " : "")\(day(last.at).full): \(last.words)."
        } else if let m = inside.first {
            first = "The last mail came on \(day(m.at).full)."
        } else if let dt = dayTrip {
            if let next = dt.next(at).first { first = "Next: \(next.words), on \(next.day.full)." }
            else if let s = dt.stops.first { first = "\(s.day.full): \(s.leg.title(s.entry.words))." }
            else if !papers.isEmpty { first = papers.count == 1 ? "1 paper." : "\(papers.count) papers." }
        } else if let appt = timeline.first(where: { $0.current && $0.kind == .appointment && FolderCheck.date($0.value) != nil }), let d = FolderCheck.date(appt.value) {
            first = "\(d.full): \(appt.words)."
        } else if !papers.isEmpty {
            first = papers.count == 1 ? "1 paper." : "\(papers.count) papers."
        }
        // What a calendar mail says stands there also while somebody has a turn.
        let meet = coming.flatMap { c in n != nil && c.label == Invites.label && n?.by != FolderCheck.date(c.value) ? "\(c.words): \(Self.shown(c))." : nil }
        guard let p = promised, let d = if let n { promise(n.since) } else { FolderCheck.date(p.value) } else { return [first, meet, awayLine].compactMap(\.self).joined(separator: " ") }
        return "\([first, "\(p.words.isBlank ? "Promised for" : p.words): \(d.full).", meet, awayLine].compactMap { $0 }.joined(separator: " "))"
    }

    /// What is known about an absence, as information: "HR is away until 4 January." Nil when nobody is away.
    var awayLine: String? { away.first.map { (words, until) in until != nil && !FolderDates.namesDay(words) ? "\(words), until \(until!.full)." : "\(words)." } }

    /// The sentences on top, with the count line in front once when several steps are open.
    func summary(_ said: String, hasMail: Bool = true) -> String {
        let text = said.trimmingCharacters(in: .whitespacesAndNewlines)
        let base = text.isEmpty ? own(hasMail: hasMail) : text
        let open = openCount
        guard open > 1 else { return base }
        let line = "\(open) open steps."
        return base.hasPrefix(line) || base.range(of: Self.steps, options: [.regularExpression, .caseInsensitive]) != nil ? base : "\(line) \(base)"
    }

    /// What the model gets to write the sentences from. Only what holds now is in it. `today` stands in it, and every day before it is marked as
    /// over, so that a day that has passed is never told as one to come.
    func facts(_ name: String, today: Day) -> String {
        func over(_ d: Day?) -> String { d.map { $0 < today } == true ? " (over)" : "" }
        var out = "Today: \(today.full)\nThe matter: \(name)\nThe other side: \(they)\n"
        if let n = next, n.entry?.sure != false {
            // Without an entry the words are the page's own, which say nothing of what was done.
            out += "Next, \(n.yours ? "the person has to do this" : "the others have to act"), since \(n.since.full)" + (n.entry == nil ? "" : ": \(n.words)") + (n.by.map { ", by \($0.full)\(over($0))" } ?? "") + "\n"
        }
        for e in timeline.filter({ $0.current && $0.kind != .step }).prefix(12) {
            let past = Self.dated.contains(e.kind) ? over(Self.lastDay(e)) : ""
            var shown = Self.shown(e)
            if e.kind == .expect {
                let to = e.due.isEmpty ? "" : " to \(e.due)"
                shown = e.value + to
                if let d = Day(e.due), d < today { shown += " (over)" }
            }
            // Beside its own day, the one on which the mail came was taken for it.
            let told = !e.said && (Self.dated.contains(e.kind) || calendar(e)) ? "" : " (\(e.said ? "the person said it on" : "told in a mail of") \(day(e.at).full))"
            out += "\(e.kind.rawValue)\(told): \(e.words)" + (shown.isEmpty ? "" : ": \(shown)\(e.kind == .expect ? "" : past)") + "\n"
        }
        return out
    }
    private static let dated: Set<FolderEntry.Kind> = [.deadline, .appointment, .plan]

    /// A day of an entry that holds now went by after `from` and up to `to`. The sentences may tell it as one to come.
    func passed(from: Day, to: Day) -> Bool {
        now.flatMap { [Self.dated.contains($0.kind) ? $0.value : "", $0.due] }.compactMap { FolderCheck.date($0) }.contains { $0 >= from && $0 < to }
    }

    /// Every day, amount and number in `text` stands in an entry that holds now.
    func holds(_ text: String) -> Bool {
        // The count line is the page's own, and it is true when it counts the open steps.
        let open = openCount, count = open > 1 ? "\(open) open steps. " : ""
        let plain = !count.isEmpty && text.hasPrefix(count) ? String(text.dropFirst(count.count)) : text
        let named = now.flatMap { [$0.kind == .deadline || $0.kind == .appointment || $0.kind == .expect ? $0.value : "", $0.due] }.compactMap { FolderCheck.date($0) }
        // The day on which a mail came is that of what it tells only when that has no other day.
        let told = now.filter { $0.said || !calendar($0) && (!Self.dated.contains($0.kind) || FolderCheck.date($0.value) == nil) }.map { day($0.at) }
        let since = next.flatMap { n in n.entry.map(calendar) == true ? nil : n.since }
        let days = Set(named + told + away.compactMap(\.until) + [since].compactMap(\.self)), seen = FolderDates.find(plain)
        func fits(_ s: SeenDay) -> Bool { !s.unsure && days.contains { s.names($0) && (s.weekday ?? $0.weekday) == $0.weekday } }
        guard seen.allSatisfy(fits), FolderDates.weekdays(plain).allSatisfy({ w in days.contains { $0.weekday == w } }) else { return false }
        if mistaken(plain, seen) { return false }
        let rest = seen.reversed().reduce(plain) { ($0 as NSString).replacingCharacters(in: $1.at, with: " ") }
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
    /// Whether a calendar wrote the mail of `e`. The day on which such a mail came says nothing of its event.
    private func calendar(_ e: FolderEntry) -> Bool { e.mail > 0 && given.contains { $0.label == Invites.label && $0.mail == e.mail } }

    /// The last day of `e`: of a visit over several days that is not its first.
    static func lastDay(_ e: FolderEntry) -> Day? {
        let start = FolderCheck.date(e.value)
        let end = e.kind == .appointment ? FolderCheck.date(e.due) : nil
        return end.flatMap { d in start.map { d >= $0 } != false ? d : nil } ?? start
    }

    /// True when a sentence gives a thing a day that is not its own: another entry has that day, or it is only that on which a mail came, while the
    /// entry that the sentence speaks of has another. A sentence with several days is held only against the days of all entries.
    private func mistaken(_ text: String, _ seen: [SeenDay]) -> Bool {
        func words(_ s: String) -> Set<String> { Set(Self.word.groups(s.lowercased()).compactMap { $0[0].map { String($0.prefix(5)) } }) }
        let mine = now.filter { Self.dated.contains($0.kind) && FolderCheck.date($0.value) != nil }, n = text as NSString
        guard !mine.isEmpty else { return false }
        func days(_ e: FolderEntry) -> [Day] { [FolderCheck.date(e.value), FolderCheck.date(e.due), (Leg.of(e)?.end).flatMap { FolderCheck.date($0) }].compactMap(\.self) }
        let ends = Self.sentence.places(text).map { $0.location + $0.length }.filter { p in !seen.contains { NSLocationInRange(p - 1, $0.at) } }
        return Dictionary(grouping: seen) { s in ends.count { $0 <= s.at.location } }.contains { i, l in
            guard l.count == 1, let s = l.first else { return false }
            let from = i == 0 ? 0 : ends[i - 1], to = i < ends.count ? ends[i] : n.length, after = s.at.location + s.at.length
            let told = words(n.substring(with: NSRange(location: from, length: s.at.location - from)) + " " + n.substring(with: NSRange(location: after, length: max(0, to - after))))
            func score(_ e: FolderEntry) -> Int { words(e.words).intersection(told).count }
            let best = mine.filter { !days($0).contains(where: s.names) }.map(score).max() ?? 0
            let right = mine.filter { days($0).contains(where: s.names) }.map(score).max() ?? -1
            let other = now.filter { e in !mine.contains { $0.id == e.id } && (s.names(day(e.at)) || FolderCheck.date(e.due).map(s.names) == true) }.map(score).max() ?? 0
            return best > 0 && best > right && best >= other
        }
    }
    private static let word = Finder(#"[\p{L}\p{N}]{3,}"#), sentence = Finder(#"[.!?;]+(?=\s|$)"#)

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
        if e.kind == .plan { return Leg.of(e)?.line(e.value) ?? e.value }
        guard e.kind == .deadline || e.kind == .appointment, let d = FolderCheck.date(e.value) else { return e.value }
        return d.full + (FolderCheck.time(e.value).map { " at \(clock($0))" } ?? "") + (lastDay(e).flatMap { $0 > d ? " to \($0.full)" : nil } ?? "")
    }

    // MARK: What holds

    /// The entries whose mail is in the folder. Those of a mail that was taken out are kept beside, in case it comes back.
    private static func live(_ entries: [FolderEntry], _ mails: [FolderMail]) -> [FolderEntry] {
        let out = Set(mails.filter { $0.place != .inside || FolderPapers.gone($0, mails) }.map(\.id))
        return entries.filter { $0.said || !out.contains($0.mail) }
    }
    /// Of these a later mail of the same kind speaks against the person's earlier word, so they have to decide.
    private static let single: Set<FolderEntry.Kind> = [.deadline, .appointment, .step]
    static func pairKey(_ a: Int, _ b: Int) -> String { a <= b ? "\(a):\(b)" : "\(b):\(a)" }
    /// Whether two entries are one, as the decision model said before. Nil when it was not asked. `kept` is `FolderTold.movedSame`.
    static func answered(_ kept: [String: Bool]) -> (FolderEntry, FolderEntry) -> Bool? {
        { a, b in a.kind == b.kind && (a.kind == .appointment || a.kind == .deadline || a.kind == .step) ? kept[pairKey(a.id, b.id)] : nil }
    }
    static func plain(_ s: String) -> String { s.filter { $0.isLetter || $0.isNumber }.lowercased() }
    /// The words of two entries share a word of some length, or one is in the other.
    private static func calledAlike(_ a: FolderEntry, _ b: FolderEntry) -> Bool {
        func words(_ e: FolderEntry) -> Set<String> { Set(e.words.lowercased().split { !$0.isLetter && !$0.isNumber }.filter { $0.count > 3 }.map(String.init)) }
        let x = plain(a.words), y = plain(b.words)
        return !x.isEmpty && !y.isEmpty && (x.contains(y) || y.contains(x) || !words(a).isDisjoint(with: words(b)))
    }
    /// Nobody could say whether `e` is the day `h` of the person moved, so they are asked where it may be: it is called alike and names
    /// another day that is still to come. Anything else stands beside theirs with its own reminder.
    private static func mayMove(_ e: FolderEntry, _ h: FolderEntry, _ sent: Day) -> Bool {
        guard let to = FolderCheck.date(e.value) else { return false }
        return to >= sent && to != FolderCheck.date(h.value) && calledAlike(e, h)
    }
    private static func held(_ e: FolderEntry) -> String { e.value.isEmpty ? e.words : e.value }
    private static func equal(_ kind: FolderEntry.Kind, _ a: String, _ b: String) -> Bool {
        if kind == .money, let x = FolderCheck.amount(a) { return FolderCheck.amount(b) == x }
        return plain(a) == plain(b)
    }
    /// `e` says what the person changed or took out with `d`.
    private static func repeats(_ e: FolderEntry, _ d: FolderEntry) -> Bool {
        guard e.kind == d.kind else { return false }
        // A bill of another mail is the same one by its number, or by its sender, sum and day together. Two bills may have one day, and a reminder asks again.
        // Which one a bill that the person called none hides was decided when it came, see `BillVendor.follow`.
        if d.gone, e.mail != d.mail, let i = FolderBill.of(e) { return FolderBill.of(d).map { $0.kind == i.kind && !BillVendor.called($0) && BillJoin.listed(i, $0) } == true }
        if d.gone, equal(e.kind, held(e), held(d)) || e.kind == .step && !e.due.isEmpty && e.due == d.due && e.label == d.label { return true }
        guard let was = d.was, !was.isEmpty else { return false }
        return !equal(e.kind, held(d), was) && equal(e.kind, held(e), was)
    }
    private static func agrees(_ e: FolderEntry, _ d: FolderEntry) -> Bool { equal(e.kind, held(e), held(d)) && e.due == d.due }

    /// Marks what a stranger could have asked for and says which entry took the place of which. Only the time of the mail counts, so the order
    /// in which the mails were read changes nothing.
    ///
    /// What the person wrote or took out stands above that. A mail that they did not know of when they decided and that says otherwise only
    /// asks, see `FolderEntry.Doubt`.
    static func settle(_ entries: [FolderEntry], _ mails: [FolderMail], zone: TimeZone = .current, sameTask: @escaping (FolderEntry, FolderEntry) -> Bool? = { _, _ in nil }) -> [FolderEntry] {
        let counted = FolderPapers.counted(mails, entries)
        let now = live(counted, mails), ids = Set(now.map(\.id)), stored = Set(counted.map(\.id))
        let prior = Dictionary(counted.compactMap { e in e.replaced.map { (e.id, $0) } }, uniquingKeysWith: { a, _ in a })
        var settling = Settling(now, mails, zone, sameTask)
        let settled = settling.result().map { e -> FolderEntry in
            guard e.replaced == nil, e.kind == .appointment || e.kind == .deadline, let r = prior[e.id], stored.contains(r), !ids.contains(r) else { return e }
            var e = e; e.replaced = r; return e
        }
        return entries.filter { !ids.contains($0.id) } + settled
    }

    private struct Settling {
        private static let flaggedKinds: Set<FolderEntry.Kind> = [.step, .deadline, .appointment, .event]
        let all: [FolderEntry], mails: [FolderMail], zone: TimeZone, doubts: Doubts
        let sameTask: (FolderEntry, FolderEntry) -> Bool?
        /// What says the same as a word of the person, with the entry that holds in its place.
        var follows: [Int: Int] = [:]
        init(_ entries: [FolderEntry], _ mails: [FolderMail], _ zone: TimeZone, _ sameTask: @escaping (FolderEntry, FolderEntry) -> Bool?) {
            all = entries.sorted { ($0.at, $0.id) < ($1.at, $1.id) }
            self.mails = mails; self.zone = zone; doubts = Doubts(entries: entries, mails: mails); self.sameTask = sameTask
        }

        mutating func result() -> [FolderEntry] {
            var marked: [FolderEntry] = []
            // Oldest first, so that a number is known only when the one before it was not doubtful.
            for e in all {
                if e.kind == .term || e.kind == .closed { marked.append(e); continue }
                // What only says that somebody is away is no step: it asks nothing and takes nothing. It stays marked as it is.
                if FolderState.quiet(e, mails, all) { var q = e; q.replaced = nil; if q.doubt != .compare { q.doubt = nil }; marked.append(q); continue }
                let asks = e.fix == nil && !e.confirmed && (e.kind == .plan ? booked(e, marked) : speaksAgainst(e, marked))
                var e = e
                e.replaced = nil
                if e.doubt != .compare && e.doubt != .awaits && !(e.doubt == .new && Self.flaggedKinds.contains(e.kind)) { e.doubt = doubts.asked(e, marked) ? .new : asks ? .asks : nil }
                marked.append(e)
            }
            let sure = marked.filter { $0.sure && follows[$0.id] == nil && !FolderState.quiet($0, mails, all) }
            let ahead = Leg.follow(marked.filter { $0.kind == .plan && !$0.gone }) { $0.sure && follows[$0.id] == nil }
            let byId = Dictionary(marked.map { ($0.id, $0) }) { a, _ in a }
            return marked.map { e in
                var e = e
                if e.kind == .term || e.kind == .closed { return e }
                guard !e.gone else { return e }
                e.replaced = follows[e.id] ?? (e.kind == .plan ? ahead[e.id] : over(e, sure))
                // A number or name that is known for sure, or that the person put right, is no doubt where it comes again, whatever it is called there.
                if e.fix == nil, e.kind == .number || e.kind == .person, let to = e.replaced.flatMap({ byId[$0] }), to.sure, !to.gone { e.doubt = nil }
                return e
            }
        }
        /// For a booking: notes in `follows` when it says what the person wrote about this very booking, unless they took the word of a later
        /// mail since. True when it says otherwise and they have to decide.
        private mutating func booked(_ e: FolderEntry, _ marked: [FolderEntry]) -> Bool {
            guard let d = all.last(where: { $0.fix != nil && $0.id != e.id && !Self.together($0, e) && Leg.rank($0, e) > 0 }),
                  !all.contains(where: { $0.confirmed && $0.at > d.at && Leg.rank($0, d) > 0 }) else { return false }
            // Who only filled in a missing time said nothing about whether it takes place, so a cancellation needs no answer.
            if MissingTime.wrote(d), (marked.filter(\.sure) + [e]).contains(where: { $0.at > d.at && Leg.of($0)?.cancelled == true && Leg.rank($0, d) > 0 }) { return false }
            if later(e, d) {
                guard d.mine, Bookings.sameStart(d.value, e.value), Leg.of(d)?.cancelled == Leg.of(e)?.cancelled else { return true }
                follows[e.id] = d.id
            } else if d.gone, d.at > e.at { follows[e.id] = d.id }
            return false
        }
        private static func together(_ a: FolderEntry, _ b: FolderEntry) -> Bool { a.said == b.said && a.mail == b.mail && a.message == b.message }
        /// What took the place of `e`.
        private func over(_ e: FolderEntry, _ sure: [FolderEntry]) -> Int? {
            let after = sure.filter { $0.kind == e.kind && $0.at > e.at }
            /// Two calendar mails say themselves whether they are about one event.
            func invited(_ n: FolderEntry) -> Bool? {
                guard e.label == Invites.label, n.label == Invites.label, let a = mails.first(where: { $0.id == e.mail }), let b = mails.first(where: { $0.id == n.mail }) else { return nil }
                return Invites.same(a, b, zone)
            }
            func moved(_ n: FolderEntry) -> Bool { invited(n) ?? (FolderState.equalMoved(e, n) || sameTask(e, n) == true) }
            switch e.kind {
            // A newer deadline takes the place of an older one only when it is the same promise moved.
            case .deadline:
                return after.first { moved($0) }?.id
            case .expect, .returns: return after.last.flatMap { l in after.first { $0.at == l.at } }?.id
            // A newer step of the person takes the place of an older one of theirs only when it is the same task.
            case .step:
                // A bill is its own case: paying one, or a newer bill, never closes another.
                if FolderBill.of(e) != nil { return nil }
                let doneAfter = all.contains { $0.said && $0.label == FolderEntry.done && $0.at > e.at }
                // A step of the other side takes the place of this one only when the decision model says that it is the same task,
                // or when the person said Done since. Never only because it is newer.
                func replaces(_ n: FolderEntry) -> Bool {
                    guard FolderBill.of(n) == nil else { return false }
                    if e.yours != n.yours { return sameTask(e, n) == true || doneAfter && e.yours }
                    return !e.yours || n.said || doneAfter || FolderState.plain(FolderState.held(n)) == FolderState.plain(FolderState.held(e)) || sameTask(e, n) == true
                }
                let same = after.filter(replaces)
                return same.last.flatMap { l in same.first { $0.at == l.at } }?.id
                    // Two readings of one mail, as when two folders were put together: the first one stays.
                    ?? sure.filter { $0.kind == .step && $0.yours == e.yours && $0.at == e.at && $0.id < e.id && FolderBill.of($0) == nil && sameTask(e, $0) == true }.map(\.id).min()
            // One that was over when the newer mail came has taken place, and only a moved appointment takes its place.
            case .appointment:
                return after.first { n in (FolderState.lastDay(e).map { $0 >= Day(n.at, zone) } ?? true) && moved(n) }?.id
                    ?? sure.first { $0.kind == .event && $0.label == Invites.label && $0.at > e.at && invited($0) == true }?.id
            case .notice: return nil
            // What the person wrote comes first where two say the same.
            case .number, .person:
                let same = sure.filter { $0.kind == e.kind && FolderState.same($0, e) }
                return (same.first(where: \.mine) ?? same.first).flatMap { $0.id == e.id ? nil : $0.id }
            case .event, .money, .plan, .stage, .item, .act, .invoice, .medicine, .diagnosis, .finding, .careStep, .safetyNet, .bill, .subscription, .candidate, .term, .spend, .route, .closed, .date, .like, .allergy, .next, .owe: return nil
            }
        }

        private func later(_ e: FolderEntry, _ d: FolderEntry) -> Bool {
            guard e.at > d.at, e.said != d.said || e.mail != d.mail || e.message != d.message else { return false }
            guard let m = e.said ? nil : mails.first(where: { $0.id == e.mail }) else { return true }
            return m.readAt ?? .distantPast > d.fixed ?? .distantPast
        }
        /// What the person wrote and what still counts when `e` comes. A day that has passed and a step that was answered are history.
        private func holders(_ e: FolderEntry, _ before: [FolderEntry]) -> [FolderEntry] {
            all.filter { h in
                guard h.mine, h.kind == e.kind, h.at < e.at else { return false }
                // That the others would do something next is no word against what they then ask for.
                if h.said, (h.was ?? "").isEmpty, h.kind == .step, !h.yours { return false }
                // Of several appointments or promises only the same one says anything about `h`.
                func about(_ o: FolderEntry) -> Bool { o.kind == h.kind && (h.kind == .step || FolderState.equalMoved(o, h) || sameTask(o, h) == true) }
                if all.contains(where: { about($0) && $0.confirmed && !$0.gone && $0.at > h.at }) { return false }
                if before.contains(where: { about($0) && $0.sure && $0.at > h.at && !later($0, h) }) { return false }
                if let last = FolderCheck.date(h.kind == .step ? h.due : h.value), last < Day(e.at, zone) { return false }
                guard h.kind == .step else { return true }
                let from = max(h.at, h.fixed ?? h.at)
                func between(_ d: Date) -> Bool { d > from && d < e.at }
                let src = h.said || h.posted ? nil : mails.first { $0.id == h.mail }
                let answered = all.contains { d in
                    guard d.label == FolderEntry.done, !d.gone, between(d.at) else { return false }
                    if d.said { return true }
                    guard d.mail > 0, !d.posted, d.quote == FolderEntry.answered, FolderState.plain(d.words) == FolderState.plain(FolderState.did(h.words)), let m = mails.first(where: { $0.id == d.mail }) else { return false }
                    return m.own && FolderState.answers(src: src, m)
                }
                return !answered
            }
        }
        /// Notes in `follows` when `e` only repeats a word of the person. True when it says otherwise and they have to decide.
        private mutating func speaksAgainst(_ e: FolderEntry, _ before: [FolderEntry]) -> Bool {
            let named = e.kind == .number || e.kind == .person, single = FolderState.single.contains(e.kind)
            let holds = single ? holders(e, before).filter { later(e, $0) } : []
            let h = holds.last
            let known = e.kind == .appointment || e.kind == .deadline ? holds.last { agrees(e, $0) } : h.flatMap { agrees(e, $0) ? $0 : nil }
            if let known { follows[e.id] = known.id; return false }
            // A mail whose word the person took after that has settled it.
            let word = all.last { d in
                d.fix != nil && repeats(e, d) && (d.gone || named || !single && later(e, d))
                    && !all.contains { $0.confirmed && !$0.gone && $0.at > d.at && $0.kind == e.kind && equal(e.kind, held(e), held($0)) }
            }
            // The next thing the others do is no word against what the person wrote. An unrelated appointment or deadline stands beside theirs.
            guard let d = word else {
                guard !holds.isEmpty else { return false }
                if e.kind == .step { return e.yours }
                if e.kind == .appointment || e.kind == .deadline { return holds.contains { sameTask(e, $0) ?? FolderState.mayMove(e, $0, Day(e.at, zone)) } }
                return h.map { sameTask(e, $0) == true } ?? false
            }
            // It was history before that decision, and stays so.
            if single, all.contains(where: { $0.mine && $0.kind == e.kind && $0.at > e.at && $0.at < d.at }) { return false }
            if !named, later(e, d) { return true }
            follows[e.id] = d.id
            return false
        }
    }
    private static func same(_ a: FolderEntry, _ b: FolderEntry) -> Bool { plain(a.value) == plain(b.value) }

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
            let m = e.said ? nil : mails.first { $0.id == e.mail }, money = entries.filter { $0.kind == .money && $0.mail == e.mail && $0.message == e.message }
            switch e.kind {
            case .money: return e.label == "asked"
            case .plan:
                // A booking that says where to go and whom to call, other than before, or that comes from who may be forged.
                if m?.failed == true { return true }
                guard let n = Leg.of(e), let o = before.last(where: { $0.sure && $0.at < e.at && Leg.rank($0, e) > 0 }).flatMap(Leg.of) else { return false }
                return [(o.from.phone, n.from.phone), (o.from.address, n.from.address), (o.to.phone, n.to.phone), (o.to.address, n.to.address)].contains { !$0.isEmpty && !$1.isEmpty && Leg.plain($0) != Leg.plain($1) }
            case .number:
                guard ["phone", "account", "address"].contains(e.label) else { return false }
                // A bill that the person put in was read by rule; its account is checked where it is paid.
                if m?.added == true, e.label == "account", entries.contains(where: { $0.mail == e.mail && !e.said && FolderBill.of($0) != nil }) { return false }
                // The airline, the hotel and the others of a trip each have a number of their own.
                let travel = Set(entries.filter { $0.kind == .plan }.compactMap { p in p.said ? nil : mails.first { $0.id == p.mail }?.sender })
                let old = before.filter { $0.sure && $0.kind == .number && $0.label == e.label && $0.at < e.at }
                    .filter { o in m.map { !travel.contains($0.sender) || (o.said ? nil : mails.first { $0.id == o.mail })?.sender == $0.sender } ?? true }
                return !old.contains { same($0, e) } && (!old.isEmpty || e.label == "account" || m?.failed == true)
            case .step:
                // Who may be forged can write what they like as the label, so the link and the amount count as well.
                guard e.yours, !(FolderBill.of(e) != nil && m?.failed != true) else { return false }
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
