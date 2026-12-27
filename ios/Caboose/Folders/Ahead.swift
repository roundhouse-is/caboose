import Foundation

/// The two notices about bookings: the evening before, for all of tomorrow, and the time to go. What neither of them can say comes in the
/// morning of its day. Pure: the same moments and the same time give the same notices, so what is planned is worked out again each time and
/// nothing planned is kept. The moments are those of `MomentCard`. The Android app has the same rules, and both read ahead.json.
nonisolated enum Ahead {
    /// A moment that can speak up. `hidden`: it is of Your health and the lock is on, so no notice says what it is. `covered`: the card of a
    /// letter says it the evening before. `folder` is where it stands. `plan`: when to leave for it, where that is known. `rang`: when its notice
    /// came, so that a new travel time does not bring it once more.
    struct One: Equatable, Sendable {
        let card: MomentCard.Card
        var hidden = false, covered = false, folder: UUID?, plan: Leave.Plan?, rang: Date?
        /// The ticket of its card whose code is kept, see `TicketKept`.
        var ticket: String?
        /// What the evening asks about it, see `AheadAsk`.
        var ask: AheadAsk.Ask?
        /// What the phone remembers as said: another time is another notice, and the same booking in two folders is one.
        var key: String { "\(card.legType):\(card.role):\(Int(named.timeIntervalSince1970) / 60)" }
        /// Its name while only the time of boarding was known.
        var was: String? { card.boards.map { "\(card.legType):\(card.role):\(Int($0.timeIntervalSince1970) / 60)" } }
        /// A visit has only the clock of its mail, so the same visit keeps its name when the iPhone lands in another zone.
        private var named: Date { doctor ? Moment(card.day, card.time.flatMap(FolderTrip.clock) ?? 720).date(.gmt) : card.at }
        /// The way there can bring the notice sooner and never later.
        var alert: Date { [card.at - card.lead, plan.flatMap { $0.there ? nil : $0.leave - Leave.ready }, rang].compactMap(\.self).min() ?? card.at }
        var doctor: Bool { card.legType == Closing.appointment }
    }

    /// A notice. `locked` and `lockedText` are what a locked phone shows: what and when, and never where, which number or what for. `lead` names
    /// the thing where `locked` says less than `title`, for a phone whose notice has one title. `leave`: "Leave by 10:55", which `title` begins with
    /// already. Blank when it is not known, and for what is hidden. `head`: the title of the
    /// notice itself, which has only one. Where that says more than `locked`, `unseen` is all that iOS shows while previews are hidden.
    struct Say: Equatable, Sendable {
        let of: [One], title: String
        var text: String
        let locked: String, lockedText: String, lead: String, until: Date, quiet: Bool
        var leave = "", head = "", unseen = ""
        /// The one question of an evening notice, and the moment it is about.
        var ask: AheadAsk.Ask?, asked: One?
    }

    static let evening = 18 * 60
    static let morning = 7 * 60
    /// Two that come this close are one notice.
    private static let close: TimeInterval = 30 * 60
    static let unlock = "Unlock to see where", unlockHealth = "Unlock to see more", unlockBirthday = "Unlock to see whose", open = "Open it to read more."
    private static let ask = "Your rental car, return or pick-up?", which = "Open to say which."

    /// The birthdays of Your people in `folder`, which the evening before names as it names what is booked. They have no hour.
    static func birthdays(_ l: [People.Birthday], folder: UUID?, _ zone: TimeZone) -> [One] {
        l.map { b in
            var c = MomentCard.Card(day: b.day, title: b.title, place: b.from, entryId: b.entry, legType: People.birthday, sources: [b.entry], role: "\(b.entry)")
            c.at = Moment(b.day, 720).date(zone); c.past = Moment(b.day.plus(days: 1), 0).date(zone)
            return One(card: c, folder: folder)
        }
    }

    /// The moments of a folder. A doubtful booking speaks up on its page only, but for a return that another mail is sure of. `cards`: the days that the card of a letter takes care of, and
    /// `ended` those that are done on it. `looked`: see `AheadAsk.of`.
    static func of(_ s: FolderState, _ zone: TimeZone, cards: Set<String> = [], ended: Set<String> = [], hidden: Bool = false, folder: UUID? = nil, terms: AgreementTerms.Result? = nil, looked: [Int: Int] = [:]) -> [One] {
        func moments(_ t: FolderTrip?) -> [MomentCard.Card] { t.map { MomentCard.all($0, terms ?? AgreementTerms.of(s.given, mails: s.mails, zone: zone)) } ?? [] }
        var booked = returns(s, moments(FolderTrip.of(s, zone, least: 1, doubts: false))) { moments(FolderTrip.of(s, zone, least: 1)) }
        for i in booked.indices { booked[i].bring = BringLines.shown(booked[i].bring) { _, _ in nil } }
        let visits = s.timeline.filter { $0.current && $0.kind == .appointment }.compactMap { e -> One? in
            let day = FolderRemind.day(e.kind, e.value)
            return ended.contains(day) ? nil : visit(s, e, zone).map { One(card: $0, hidden: hidden, covered: cards.contains(day), folder: folder) }
        }
        // A booking that starts then is the same thing.
        .filter { v in !booked.contains { $0.at == v.card.at && $0.timed == v.card.timed } }
        return ordered(booked.map { One(card: $0, hidden: hidden, folder: folder) } + visits) { $0.card.at < $1.card.at }.map { o in var o = o; o.ask = AheadAsk.of(o.card, s, looked); return o }
    }

    /// `keys`, and the name that a flight of them has now that its departure is known, so that this brings no second notice.
    static func carried(_ all: [One], _ keys: Set<String>) -> Set<String> { keys.union(all.filter { $0.was.map(keys.contains) ?? false }.map(\.key)) }

    /// `l` with the returns that another mail tells, see `RentalEnd.End`. Of two times the first one counts: too early is a wait, too late is a fee.
    private static func returns(_ s: FolderState, _ l: [MomentCard.Card], _ doubtful: () -> [MomentCard.Card]) -> [MomentCard.Card] {
        if s.rentalEnds.isEmpty { return l }
        let all = l + doubtful()
        return s.rentalEnds.reduce(l) { out, e in
            func of(_ c: MomentCard.Card) -> Bool { c.legType == Leg.car && c.role == "end" && c.sources.contains(e.rental) }
            guard var c = all.first(where: of) else { return out }
            let had = ([c.time].compactMap(\.self) + c.times).compactMap(FolderTrip.clock), times = Set(had + e.times.compactMap(FolderTrip.clock)).sorted()
            if let t = times.first { c.at += TimeInterval((t - (had.min() ?? 720)) * 60); c.time = FolderTrip.shown(t) }
            c.times = []; c.conflict = false; c.asks = e.asks; c.told = times.count > 1 ? times.map(FolderTrip.shown) : []
            if e.asks { c.title = ask }
            return out.filter { !of($0) } + [c]
        }
    }

    private static func visit(_ s: FolderState, _ e: FolderEntry, _ zone: TimeZone) -> MomentCard.Card? {
        guard let d = FolderCheck.date(e.value) else { return nil }
        let t = FolderCheck.time(e.value), time = t.map(Leg.clock), words = MailText.header(e.words), leg = Leg(type: Closing.appointment, name: e.words)
        let at = Moment(d, t.map { 60 * $0.hour + $0.minute } ?? 720).date(zone), ids = s.chain(e).map(\.id)
        var c = MomentCard.Card(day: d, time: time, title: words.isBlank ? "Appointment" : words, place: e.place?.at ?? "", address: e.place?.address ?? "", lat: e.place?.lat ?? 0, lon: e.place?.lon ?? 0,
                                entryId: e.id, legType: Closing.appointment, sources: [e.id])
        c.at = at; c.past = t == nil ? Moment(d.plus(days: 1), 0).date(zone) : at + 7_200
        c.closed = s.closings.contains { $0.holds("start", leg, d, time, e.words, ids) }
        return c
    }

    /// `l` in the order of `less`, and what is equal in the order it had.
    private static func ordered<T>(_ l: [T], _ less: (T, T) -> Bool) -> [T] {
        l.enumerated().sorted { less($0.element, $1.element) || !less($1.element, $0.element) && $0.offset < $1.offset }.map(\.element)
    }
    private static func distinct(_ l: [One]) -> [One] { var seen = Set<[String]>(); return l.filter { seen.insert([$0.key, $0.card.title]).inserted } }

    // MARK: When

    /// The hours in which the evening notice can come: from 18:00 until the quiet hours.
    static func isEvening(_ t: Moment) -> Bool { t.minute >= evening && !FolderRemind.asleep(t) }

    /// The one notice for all of `day`, in the order of that day: what has a time first. The day is that of the phone, counted from the instant.
    /// `today`: midnight has passed since it came.
    static func eveningOf(_ all: [One], _ day: Day, _ zone: TimeZone, today: Bool = false) -> Say? {
        daySay(all.filter { !$0.card.closed && !$0.covered && Day($0.card.at, zone) == day }, zone, today: today, until: Moment(day, morning).date(zone), asks: true)
    }

    /// What of today no evening named, `named`, and no time to go says, neither a coming one nor one of `said`: it has no time, or it was read or
    /// the phone came on when both were over. It comes from 07:00 until the quiet hours, and what `told` has stands until it is past.
    static func morning(_ all: [One], _ now: Date, _ zone: TimeZone, named: Set<String> = [], said: Set<String> = [], gone: Set<String> = [], told: Set<String> = []) -> Say? {
        let t = Moment(now, zone), awake = t.minute >= morning && !FolderRemind.asleep(t), over = named.union(said).union(gone)
        let l = all.filter { o in
            let c = o.card
            guard !c.closed, !o.covered, Day(c.at, zone) == t.day, !over.contains(o.key), now < c.past else { return false }
            return told.contains(o.key) || awake && (!c.timed || o.alert <= now && now < c.at)
        }
        return l.map(\.card.past).max().flatMap { daySay(l, zone, today: true, until: $0) }
    }

    private static func daySay(_ all: [One], _ zone: TimeZone, today: Bool, until: Date, asks: Bool = false) -> Say? {
        let l = ordered(distinct(all)) { a, b in a.card.timed == b.card.timed ? a.card.at < b.card.at : a.card.timed }
        guard let first = l.first else { return nil }
        // One question at a time. The next one stands there when this one has its answer.
        let at = asks ? l.firstIndex { $0.ask != nil } : nil, question = at.flatMap { l[$0].ask }
        let c = first.card, then = l.enumerated().dropFirst().map { i, o in "Then " + (o.hidden ? "an appointment" : later(o.card, zone)) + "." + (i == at && question?.words.isEmpty == false ? " " + (question?.words ?? "") : "") }
        let own = first.hidden ? [] : flight(first, zone) + [both(c), c.gateCloses.isEmpty ? "" : "Gate closes \(c.gateCloses).", c.bring.isEmpty ? "" : "Bring: \(undotted(c.bring.joined(separator: "; "))).", clocks(c, zone)]
        let day = today ? "Today" : "Tomorrow", fly = c.legType == Leg.flight && !c.goes.isEmpty && !first.hidden, bare = fly && (c.boarding || !c.timed)
        let on = day + (c.timed ? "\(c.boarding ? "," : "") \(by(c))\(there(c, zone))" : "") + ": ", short = first.doctor ? "\(today ? "Today" : "Tomorrow"): appointment" : on + thing(c)
        let text = (own + [at == 0 ? question?.words ?? "" : ""] + then).filter { !$0.isEmpty }.joined(separator: "\n")
        var say = Say(of: l, title: first.hidden ? short : bare ? "\(day): flight to \(c.goes)" : on + small(c), text: text.isEmpty && first.hidden ? open : text, locked: short, lockedText: first.doctor ? unlockHealth : c.legType == People.birthday ? unlockBirthday : unlock,
                   // The locked words of a visit leave the hour out as well.
                   lead: first.hidden || bare || small(c) == thing(c) ? "" : (first.doctor && c.timed ? "\(there(c, zone)), " : "") + c.title + ".", until: until, quiet: false, ask: question, asked: at.map { l[$0] })
        say.head = fly ? day + (bare ? "" : " " + there(c, zone)) + ": flight to \(c.goes)" : short
        if fly { say.unseen = "A flight \(day.lowercased())" }
        return say
    }
    /// What counts first of a journey: when and where one has to be, the seat, and when to leave. Of anything else only where it is.
    private static func flight(_ o: One, _ zone: TimeZone) -> [String] {
        let c = o.card
        guard Leg.ways.contains(c.legType) else { return [place(c)] }
        let bare = c.legType == Leg.flight && !c.goes.isEmpty && (c.boarding || !c.timed), who = c.people.filter { $0.lowercased().contains("seat ") }.joined(separator: "; ")
        let boards = c.boarding && bare, at = boards ? spot(c) : place(c)
        return [boards ? "Boarding \(hour(c))" + (at.isEmpty ? "." : " at \(at)") : at, boards ? told(c) : "", who.isEmpty ? "" : who + ".",
                bare ? (c.title.components(separatedBy: " to ").first ?? c.title) + "." : "", o.plan.map { Leave.leave($0, zone) + "." } ?? ""]
    }

    /// The moments with a time, together where their notices come close. Closed ones count, so that a word of the person does not move another notice.
    private static func together(_ all: [One]) -> [[One]] {
        ordered(distinct(all.filter(\.card.timed))) { ($0.alert, $0.card.at) < ($1.alert, $1.card.at) }.reduce(into: [[One]]()) { out, o in
            if let first = out.last?.first, o.alert <= first.alert + close { out[out.count - 1].append(o) } else { out.append([o]) }
        }
    }

    /// When the notice of each moment comes, by its key: with the first of those that it stands together with.
    static func starts(_ all: [One]) -> [String: Date] {
        Dictionary(together(all).flatMap { l in l.map { ($0.key, l[0].alert) } }) { first, _ in first }
    }

    /// The notice of now, which is the last one whose time has come. `gone`: what the person put away. What has begun is said no more, but a
    /// notice of `said` stands until its moment is past. In the quiet hours it makes no sound when an evening notice that rang `named` all of it.
    static func go(_ all: [One], _ now: Date, _ zone: TimeZone, gone: Set<String> = [], said: Set<String> = [], named: Set<String> = []) -> Say? {
        let l = (together(all).last { $0[0].alert <= now } ?? []).filter { !$0.card.closed && !gone.contains($0.key) && now < (said.contains($0.key) ? $0.card.past : $0.card.at) }
        guard let first = l.first, let until = l.map(\.card.past).max() else { return nil }
        func rest(_ o: One) -> [String] {
            let c = o.card
            return o.hidden ? [] : [o.plan.map { Leave.way($0, zone) + "." } ?? "", o.plan == nil ? "" : Leave.counted(c), place(c), both(c), c.gateCloses.isEmpty ? "" : "Gate closes \(c.gateCloses).", c.booking.isEmpty ? "" : "Booking \(c.booking).", clocks(c, zone)].filter { !$0.isEmpty }
        }
        func leaves(_ o: One) -> String {
            o.hidden ? "" : o.plan.map { Leave.leave($0, zone) } ?? ""
        }
        let others = l.dropFirst(), more = others.map { o in "\n" + ([title(o).hasSuffix("?") ? title(o) : title(o) + ".", leaves(o).isEmpty ? "" : leaves(o) + "."].filter { !$0.isEmpty } + rest(o)).joined(separator: " ") }.joined()
        // The one behind it is named once: as a line of its own in this notice, or here.
        let then = others.isEmpty && !first.hidden ? first.plan.map { $0.then.isEmpty ? "" : "\n" + $0.then } ?? "" : ""
        let text = (rest(first).joined(separator: " ") + more + then).trimmingCharacters(in: .whitespacesAndNewlines), leave = leaves(first), c = first.card
        return Say(of: l, title: leave.isEmpty ? title(first) : "\(leave): " + (c.asks ? title(first).prefix(1).lowercased() + title(first).dropFirst() : "\(small(c)), \(by(c))\(hour(c))"), text: text.isEmpty && first.hidden ? open : text, locked: short(first, zone), lockedText: others.map { "\(short($0, zone))\n" }.joined() + (first.doctor ? unlockHealth : unlock),
                   lead: first.hidden || own(first.card) ? "" : first.card.title + ".", until: until, quiet: FolderRemind.asleep(Moment(now, zone)) && l.allSatisfy { $0.covered || named.contains($0.key) }, leave: leave)
    }

    /// The times after `now` at which a notice comes: the evenings, the mornings of what no evening before them names, and the times to go. A
    /// phone that shows notices without Caboose plans all of them. `named`: what an evening or a morning has named.
    static func times(_ all: [One], _ now: Date, _ zone: TimeZone, said: Set<String> = [], days: Set<Day> = [], named: Set<String> = []) -> (evenings: [Day], mornings: [Day], goes: [Date]) {
        let open = all.filter { !$0.card.closed && !$0.covered }
        let evenings = Set(open.map { Day($0.card.at, zone) }).filter { !days.contains($0) && Moment($0.plus(days: -1), evening).date(zone) > now }
        let mornings = Set(open.filter { !$0.card.timed && !named.contains($0.key) }.map { Day($0.card.at, zone) }).filter { !evenings.contains($0) && Moment($0, morning).date(zone) > now }
        return (evenings.sorted(), mornings.sorted(), together(all).filter { l in l.contains { !$0.card.closed && !said.contains($0.key) } }.map { $0[0].alert }.filter { $0 > now })
    }
    /// The next time that a notice can come after `now`, or nil. `said` are the moments and `days` the evenings that were said already.
    static func next(_ all: [One], _ now: Date, _ zone: TimeZone, said: Set<String> = [], days: Set<Day> = [], named: Set<String> = []) -> Date? {
        let t = times(all, now, zone, said: said, days: days, named: named)
        return (t.evenings.map { Moment($0.plus(days: -1), evening).date(zone) } + t.mornings.map { Moment($0, morning).date(zone) } + t.goes).min()
    }

    // MARK: On the page

    /// The appointments that the page speaks of: from the evening before until they are past.
    static func visits(_ all: [One], _ now: Date, _ zone: TimeZone) -> [MomentCard.Card] {
        all.filter { $0.doctor && !$0.covered && !$0.card.closed && eve($0.card, zone) <= now && now < $0.card.past }.map(\.card)
    }
    /// The evening before `c`, from which on its page speaks of it.
    static func eve(_ c: MomentCard.Card, _ zone: TimeZone = .current) -> Date { Moment(Day(c.at, zone).plus(days: -1), evening).date(zone) }
    /// The appointments of today that are past without a word of the person.
    static func missed(_ all: [One], _ now: Date, _ zone: TimeZone) -> [MomentCard.Card] {
        all.filter { $0.doctor && !$0.covered && !$0.card.closed && $0.card.day == Day(now, zone) && $0.card.past <= now }.map(\.card)
    }

    // MARK: The words

    private static func by(_ c: MomentCard.Card) -> String { c.legType == Leg.stay && c.role == "start" ? "from " : c.role == "end" && !c.asks ? "by " : c.boarding ? "boarding " : "" }
    private static func hour(_ c: MomentCard.Card) -> String { c.time ?? c.times.joined(separator: " or ") }
    private static func own(_ c: MomentCard.Card) -> Bool { c.legType == Leg.car || c.legType == Leg.stay }
    private static func small(_ c: MomentCard.Card) -> String { own(c) ? c.title.prefix(1).lowercased() + c.title.dropFirst() : c.title }
    /// What it is without a name or a place.
    private static func thing(_ c: MomentCard.Card) -> String {
        own(c) ? small(c) : c.legType == Leg.table ? "a table" : c.legType == Leg.event ? "an event" : Leg.ways.contains(c.legType) ? "a \(c.legType)" : c.legType == Closing.appointment ? "an appointment" : c.legType == People.birthday ? "a birthday" : "a booking"
    }
    private static func title(_ o: One) -> String { o.hidden ? "Appointment, \(hour(o.card))" : o.card.asks ? "Your rental car, \(hour(o.card)), return or pick-up?" : "\(o.card.title), \(by(o.card))\(hour(o.card))" }
    private static func short(_ o: One, _ zone: TimeZone) -> String {
        let c = o.card, end = c.role == "end", at = by(c)
        let name = c.legType == Leg.car ? c.asks ? "Car return or pick-up" : end ? "Car return" : "Pick-up" : c.legType == Leg.stay ? end ? "Check-out" : "Check-in" : c.legType == Leg.table ? "Table" : c.legType == Leg.event ? "Event"
            : Leg.ways.contains(c.legType) ? c.legType.prefix(1).uppercased() + c.legType.dropFirst() : "Booking"
        return (o.doctor ? "Appointment, \(hour(c))" : "\(name) \(at.isEmpty ? "at " : at)\(hour(c))") + (here(c, zone).map { ", \($0) on your phone" } ?? "")
    }
    private static func later(_ c: MomentCard.Card, _ zone: TimeZone) -> String {
        if c.asks { return (c.timed ? "\(there(c, zone)): " : "") + "\(small(c)) \(undotted(which))" }
        let company = c.companyShown, house = company.isEmpty ? "" : c.legType == Leg.stay ? c.role == "end" ? " of \(company)" : " at \(company)" : ", \(company)"
        let clock = here(c, zone).map { _ in ", " + (far(c, zone) ? "\(hour(c)) " : "") + Zones.shown(c.zoneId) } ?? ""
        return (c.timed ? "\(by(c))\(there(c, zone)): \(c.title)" : small(c)) + house + (c.gateCloses.isEmpty ? "" : ", gate closes \(c.gateCloses)") + clock
    }
    /// "Boarding 11:00.", when the notice counts from the departure. The check names both already.
    private static func both(_ c: MomentCard.Card) -> String { c.both.isEmpty || !c.check.isEmpty && c.boards.map { $0 > c.at } == true ? "" : "\(c.both)." }
    /// Where to be, as the card says it, with what the card says of an address that no mail gave.
    private static func place(_ c: MomentCard.Card) -> String { [c.asks ? which : "", told(c), spot(c)].filter { !$0.isEmpty }.joined(separator: " ") }
    private static func spot(_ c: MomentCard.Card) -> String {
        let line = c.placeLine, start = "\(c.title), ", bare = line.hasPrefix(start) ? String(line.dropFirst(start.count)) : line
        let at = [bare, line.contains(c.placeShown) ? "" : c.placeShown, c.gateLine].filter { !$0.isEmpty && $0 != c.title }.joined(separator: ", ")
        return (c.places.count > 1 ? "Two places are told: \(c.places.joined(separator: " and "))." : at.isEmpty ? "" : "\(at).") + [c.found, c.coverLine].filter { !$0.isEmpty }.map { " \(undotted($0))." }.joined()
    }
    /// "Two times are told: 10:00 and 17:00.", blank when there is one.
    static func told(_ c: MomentCard.Card) -> String {
        !c.check.isEmpty ? c.check : c.told.isEmpty ? "" : "\(c.told.count == 2 ? "Two" : "\(c.told.count)") times are told: \(c.told.dropLast().joined(separator: ", ")) and \(c.told[c.told.count - 1])."
    }
    private static func undotted(_ s: String) -> String { var s = s; while s.hasSuffix(".") { s.removeLast() }; return s }
    /// "19:05 on your phone", blank when both show the same.
    static func onPhone(_ c: MomentCard.Card, _ zone: TimeZone) -> String { here(c, zone).map { "\($0) on your phone" } ?? "" }
    /// The hour on the phone, when its clock shows another one than that of the place.
    private static func here(_ c: MomentCard.Card, _ zone: TimeZone) -> String? {
        guard let at = stated(c), let z = Zones.of(c.zoneId), z.secondsFromGMT(for: at) != zone.secondsFromGMT(for: at) else { return nil }
        return FolderTrip.shown(Moment(at, zone).minute)
    }
    /// The time as the mail has it, on the clocks of its place. `Card.at` can be later: nobody checks in before the landing.
    private static func stated(_ c: MomentCard.Card) -> Date? {
        guard let z = Zones.of(c.zoneId), let t = (c.time ?? c.times.first).flatMap(FolderTrip.clock) else { return nil }
        return Moment(c.day, t).date(z)
    }
    /// True when the place has another date then than the phone.
    private static func far(_ c: MomentCard.Card, _ zone: TimeZone) -> Bool { here(c, zone) != nil && stated(c).map { Day($0, zone) } != c.day }
    /// The hour beside "Tomorrow": that of the place, but where the place has another date the word and the hour would not belong together.
    private static func there(_ c: MomentCard.Card, _ zone: TimeZone) -> String { far(c, zone) ? here(c, zone) ?? "" : hour(c) }
    private static func clocks(_ c: MomentCard.Card, _ zone: TimeZone) -> String {
        here(c, zone).map { "\(hour(c))\(far(c, zone) ? " on \(FolderTrip.on(c.day))" : "") is \(Zones.shown(c.zoneId)), \($0) on your phone." } ?? ""
    }
}
