import Foundation

/// The follow-up mail that the server wrote. `about` is the silence it is for, `facts` a mark of the entries it was written from, and `mail`
/// the one of the folder that it answers.
nonisolated struct FolderDraft: Codable, Equatable, Sendable { var about: String, facts: Int, mail: Int, to: String, subject: String, body: String }

/// The reply mail to a step. `step` is the entry it answers, `choice` the chosen option and the person's words, `mail` the mail it answers.
nonisolated struct FolderReplyDraft: Codable, Equatable, Sendable { var step: Int, choice: String, mail: Int, to: String, subject: String, body: String }

/// A candidate receipt mail found in trip dates, offered with one tap and never added silently.
nonisolated struct ReceiptOffer: Codable, Equatable, Sendable, Identifiable {
    var id: String { messageId.isEmpty ? "\(box):\(uid)" : messageId }
    var box: Int
    var uid: Int
    var messageId: String
    var subject: String
    var sender: String
    var senderName: String
    var at: Date
    var amount = ""
    /// True when the model judged it a trip receipt; false leaves it unticked by default in the picker.
    var ticked = true

    init(box: Int, uid: Int, messageId: String, subject: String, sender: String, senderName: String, at: Date, amount: String = "", ticked: Bool = true) {
        self.box = box; self.uid = uid; self.messageId = messageId; self.subject = subject
        self.sender = sender; self.senderName = senderName; self.at = at; self.amount = amount; self.ticked = ticked
    }

    init(from d: any Decoder) throws {
        let c = try d.container(keyedBy: CodingKeys.self)
        box = try c.decode(Int.self, forKey: .box)
        uid = try c.decode(Int.self, forKey: .uid)
        messageId = try c.decode(String.self, forKey: .messageId)
        subject = try c.decode(String.self, forKey: .subject)
        sender = try c.decode(String.self, forKey: .sender)
        senderName = try c.decode(String.self, forKey: .senderName)
        at = try c.decode(Date.self, forKey: .at)
        amount = try c.get(.amount, "")
        ticked = try c.get(.ticked, true)
    }
}

/// What a folder knows about its reminders, with the names that Android keeps it under. Days are as 2027-01-04.
nonisolated struct FolderTold: Codable, Equatable, Sendable {
    /// The person switched the reminders of this folder off.
    var off = false
    /// The day of the last notice. There is one a day.
    var day = ""
    /// What was said, or seen on the page, and on which day.
    var said: [String: String] = [:]
    /// What the person moved with Later, and to which day.
    var moved: [String: String] = [:]
    /// Answers whether two appointment or deadline entries are the same one moved, by their ids as "a:b".
    var movedSame: [String: Bool] = [:]
    var draft: FolderDraft?
    /// The replies that the server wrote for steps, kept until the step or the choice changes.
    var replies: [FolderReplyDraft] = []
    /// The day of a second notice, for a booking that changed shortly before it.
    var more = ""
    /// Trip-day receipt mails found in the mailbox, offered for one-tap add.
    var receipts: [ReceiptOffer] = []
    /// Message keys dismissed with "Not these", so they are not offered again.
    var notReceipts: [String] = []
    /// YYYY-MM-DD of the most recent "I ordered" tap in a health folder.
    var healthOrdered = ""
    /// Ids of papers/mails already read for health medicines and diagnoses.
    var health: [Int] = []
    /// Ids of health papers that had a Data Matrix code covered before leaving the phone.
    var covered: [Int] = []
    /// Day the folder was closed (YYYY-MM-DD), cleared when reopened.
    var closedOn = ""
    /// Term keys whose cancel row the person kept, so it does not come again for that term.
    var kept: [String] = []
    /// ISO day (`YYYY-MM-DD`) the person chose as the start of Your bills mail reading. Blank uses 12 months back.
    var billsSince = ""
    /// Pairs of folders that the person kept apart, as "a:b" with the smaller number first.
    var apart: [String] = []
    /// A folder that the person left whole until a new number comes, as the numbers sorted with a comma.
    var splitSkip = ""
    /// What a folder was when the person left Close unproposed, until the next mail or step.
    var closeSkip = ""
    /// How long each picture file rests after its server refused the look, by the file name.
    var pictureRests: [String: PictureRest] = [:]

    private static let most = 40
    private static func newest(_ d: [String: String]) -> [String: String] {
        d.count <= most ? d : Dictionary(uniqueKeysWithValues: d.sorted { ($0.value, $0.key) < ($1.value, $1.key) }.suffix(most).map { ($0.key, $0.value) })
    }
    mutating func say(_ keys: [String], _ on: Day) { said = Self.newest(said.merging(keys.map { ($0, on.iso) }) { was, _ in was }) }
    mutating func move(_ about: String, to: Day) { moved[about] = to.iso; moved = Self.newest(moved) }

    init() {}
    init(from d: any Decoder) throws {
        let c = try d.container(keyedBy: CodingKeys.self)
        off = try c.get(.off, false); day = try c.get(.day, ""); said = try c.get(.said, [:]); moved = try c.get(.moved, [:]); movedSame = try c.get(.movedSame, [:]); draft = try c.decodeIfPresent(FolderDraft.self, forKey: .draft)
        replies = try c.get(.replies, [])
        more = try c.get(.more, "")
        receipts = try c.get(.receipts, []); notReceipts = try c.get(.notReceipts, [])
        healthOrdered = try c.get(.healthOrdered, "")
        health = try c.get(.health, [])
        covered = try c.get(.covered, [])
        closedOn = try c.get(.closedOn, "")
        kept = try c.get(.kept, [])
        billsSince = try c.get(.billsSince, "")
        apart = try c.get(.apart, [])
        splitSkip = try c.get(.splitSkip, "")
        closeSkip = try c.get(.closeSkip, "")
        pictureRests = try c.get(.pictureRests, [:])
    }
    init(_ text: String) { self = (try? JSONDecoder().decode(Self.self, from: Data(text.utf8))) ?? Self() }
    var text: String { self == Self() ? "" : (try? JSONEncoder().encode(self)).map { String(decoding: $0, as: UTF8.self) } ?? "" }

    /// With the numbers that the entries and mails have elsewhere. What is about one without a number there is left out.
    func renumbered(_ entries: [Int: Int], _ mails: [Int: Int]) -> FolderTold {
        func key(_ k: String) -> String? {
            var p = k.split(separator: ":", omittingEmptySubsequences: false).map(String.init)
            guard p[0] != "silence" else { return k }
            guard p.count > 1, let n = Int(p[1]).flatMap({ entries[$0] }) else { return nil }
            p[1] = "\(n)"
            return p.joined(separator: ":")
        }
        func keys(_ d: [String: String]) -> [String: String] { Dictionary(d.compactMap { k, v in key(k).map { ($0, v) } }) { a, _ in a } }
        var t = self
        t.said = keys(said); t.moved = keys(moved)
        func pair(_ k: String) -> String? {
            let p = k.split(separator: ":", omittingEmptySubsequences: false).map(String.init)
            guard p.count == 2, let a = Int(p[0]), let b = Int(p[1]), let na = entries[a], let nb = entries[b] else { return nil }
            return FolderState.pairKey(na, nb)
        }
        t.movedSame = Dictionary(movedSame.compactMap { k, v in pair(k).map { ($0, v) } }) { a, _ in a }
        if let d = draft { t.draft = mails[d.mail].map { var d = d; d.mail = $0; return d } }
        t.replies = replies.compactMap { r in
            guard let s = entries[r.step], let m = mails[r.mail] else { return nil }
            var x = r; x.step = s; x.mail = m; return x
        }
        t.health = health.compactMap { mails[$0] }
        t.covered = covered.compactMap { mails[$0] }
        t.kept = kept.compactMap { k in
            let p = k.split(separator: ":", omittingEmptySubsequences: false).map(String.init)
            guard p.count > 1, p[0] == "cancel", let n = Int(p[1]).flatMap({ entries[$0] }) else { return k }
            var q = p; q[1] = "\(n)"; return q.joined(separator: ":")
        }
        return t
    }
}

/// One thing that is worth a notice from `at` on, until `end`. `about` is what it is about, which is also what Later moves, and `key` is this
/// one notice of it.
nonisolated struct Nudge: Equatable, Identifiable, Sendable {
    /// In the order in which a notice leads with them.
    enum Kind: Int { case moved, turn, medicine, silence, appointment, booking, change, trip }
    let kind: Kind, about: String, key: String, at: Moment, end: Moment?, entry: FolderEntry?, told: Bool
    var id: String { key }
    func due(_ now: Moment) -> Bool { at <= now && (end.map { now < $0 } ?? true) }
    /// A change of a booking in the last day before it does not wait for tomorrow.
    func urgent(_ now: Moment) -> Bool { kind == .moved && end.map { now >= $0.earlier(1_440) } == true }
    /// The step of the person that it speaks of.
    var step: Int? { kind == .turn || entry?.kind == .step ? entry?.id : nil }
}

/// When a folder has something to say, and in which words. Pure: the same entries, memory and time give the same reminders. The rules are those
/// of the Android app.
nonisolated struct FolderRemind: Sendable {
    private let s: FolderState, told: FolderTold, seen: Date?, now: Moment
    /// Days that the card of a letter takes care of, as `day` writes them.
    private let cards: Set<String>
    /// The trip of a trip folder, which adds its own notices.
    private let journey: Journey?
    /// The day of the last word from the others, and of the last one from anybody. What they said on the phone counts too.
    private let theirs: Day?, last: Day?
    /// Everything that is or will be worth a notice, also what was said already.
    private(set) var all: [Nudge] = []
    /// The words about bookings, by what they are about, with and without names.
    private var said: [String: Said] = [:]
    private struct Said: Sendable { let words: String, plain: String }

    init(_ s: FolderState, _ told: FolderTold, seen: Date?, now: Moment, cards: Set<String> = [], journey: Journey? = nil) {
        self.s = s; self.told = told; self.seen = seen; self.now = now; self.cards = cards; self.journey = journey
        let spoken = s.timeline.filter { $0.said || $0.label == FolderEntry.done }
        theirs = (s.inside.filter { !$0.own }.map(\.at) + spoken.filter { $0.label != FolderEntry.done }.map(\.at)).max().map(s.day)
        last = (s.inside.map(\.at) + spoken.map(\.at)).max().map(s.day)
        if !told.off { let b = bookings, j = journeys; said = b.said.merging(j.said) { a, _ in a }; all = (turn + medicines + silence + appointments + b.nudges + changes + j.nudges).sorted { ($0.kind.rawValue, $0.at) < ($1.kind.rawValue, $1.at) } }
    }

    /// What has to be said now.
    var due: [Nudge] { all.filter { !$0.told && $0.due(now) } }
    /// What a notice of now says: what is due, with what would come later today, since there is only one a day. A silence is never said ahead,
    /// because the answer can still come.
    var notice: [Nudge] {
        let due = due
        if due.isEmpty { return [] }
        return all.filter { n in due.contains(n) || !n.told && n.kind != .silence && n.at > now && n.at.day == now.day }.grouped(by: \.about).map { $0.all[0] }
    }
    /// A booking is ahead, or changed, so a change of it may speak up once more.
    var booked: Bool { all.contains { ($0.kind == .booking || $0.kind == .moved) && $0.end.map { now < $0 } == true } }
    /// What stands open on the page, said or not.
    func open(_ kind: Nudge.Kind) -> Nudge? { all.filter { $0.kind == kind && $0.due(now) && (told.moved[$0.about] ?? "") <= now.day.iso }.max { $0.at < $1.at } }
    /// The turn reminder of one step.
    func openTurn(_ entry: Int) -> Nudge? { all.filter { $0.kind == .turn && $0.entry?.id == entry && $0.due(now) && (told.moved[$0.about] ?? "") <= now.day.iso }.max { $0.at < $1.at } }
    /// When the next notice can come, or nil when nothing is ahead.
    var next: Moment? {
        all.filter { !$0.told && ($0.end.map { now < $0 } ?? true) }.compactMap { n in
            var t = max(n.at, now)
            if told.day == t.day.iso {
                let soon = n.kind == .moved && told.more != told.day ? n.end.map { max(t, $0.earlier(1_440)) } : nil
                t = soon.flatMap { $0.day == t.day ? $0 : nil } ?? Moment(t.day.plus(days: 1), Self.quietEnd)
            }
            t = Self.awake(t)
            // What is due now waits for a look at the mailbox or for the permission, and no clock helps with that.
            return t > now && (n.end.map { t < $0 } ?? true) ? t : nil
        }.min()
    }

    /// One notice of a later day.
    struct Planned: Equatable, Sendable { let at: Moment, nudges: [Nudge], lines: [String], plain: [String], moves: Bool }
    /// The notices from now on, if nothing changes, at most `most`. iOS shows them without Caboose, so each is made with the words of its day.
    func ahead(_ most: Int) -> [Planned] {
        var out: [Planned] = [], told = told, at = now
        // A day can also have nothing left to say.
        for _ in 0..<most * 2 where out.count < most {
            guard let t = FolderRemind(s, told, seen: seen, now: at, cards: cards, journey: journey).next else { break }
            let r = FolderRemind(s, told, seen: seen, now: t, cards: cards, journey: journey), l = r.notice
            at = t
            // A second notice of a day would take the place of the first, so what cannot wait is said when Caboose looks.
            if l.isEmpty || told.day == t.day.iso { continue }
            out.append(Planned(at: t, nudges: l, lines: r.lines(l, looked: false), plain: r.plain(l), moves: l.contains(where: r.canMove)))
            told.say(l.map(\.key), t.day); told.day = t.day.iso
        }
        return out
    }

    // MARK: What is worth a notice

    private struct Stage { let name: String, at: Moment, end: Moment? }
    /// `stages` as reminders. One that was moved comes on that day, and what lay before it is over.
    private func nudges(_ kind: Nudge.Kind, _ about: String, _ e: FolderEntry?, _ stages: [Stage], then: (Day) -> Stage = { Stage(name: $0.iso, at: Moment($0, Self.morning), end: nil) }) -> [Nudge] {
        let d = told.moved[about].flatMap { Day($0) }
        return (d.map { d in [then(d)] + stages.filter { $0.at.day > d } } ?? stages).map { x in
            let key = "\(about):\(x.name)"
            return Nudge(kind: kind, about: about, key: key, at: x.at, end: x.end, entry: e, told: told.said[key] != nil)
        }
    }

    private var turn: [Nudge] {
        s.openSteps.flatMap { e -> [Nudge] in
            guard let by = FolderCheck.date(e.due), !cards.contains(Self.day(.step, by.iso)) else { return [] }
            // A bill is said 3 days ahead, on its day and once on the day after, and nothing more until a paper or the person changes it.
            if FolderBill.of(e) != nil {
                return nudges(.turn, "turn:\(e.id):\(by.iso)", e, [Stage(name: "before", at: Moment(by.plus(days: -3), Self.morning), end: Moment(by, 0)), Stage(name: "last", at: Moment(by, Self.morning), end: Moment(by.plus(days: 1), 0)),
                                                                   Stage(name: "late", at: Moment(by.plus(days: 1), Self.morning), end: Moment(by.plus(days: 2), 0))])
            }
            // A day that has passed is said only when the person moved it there.
            return nudges(.turn, "turn:\(e.id):\(by.iso)", e, [Stage(name: "before", at: Moment(by.plus(days: -1), Self.morning), end: Moment(by, 0)), Stage(name: "last", at: Moment(by, Self.morning), end: Moment(by.plus(days: 1), 0))])
        }
    }

    private var closedRanges: [HealthOrders.Closed] { HealthOrders.closed(s.notices) }

    private var medicines: [Nudge] {
        s.medicines.filter { $0.sure && !$0.gone }.flatMap { e -> [Nudge] in
            let info = HealthOrders.parseInfo(e)
            guard info.stage != "collect" else { return [] }
            let plan = HealthOrders.plan(name: e.value, info: info, region: "", closed: closedRanges)
            guard let orderBy = plan.orderBy, let early = plan.early else { return [] }
            return nudges(
                .medicine,
                "med:\(e.id):\(orderBy.iso)",
                e,
                [
                    Stage(name: "early", at: Moment(early, Self.morning), end: Moment(orderBy, Self.morning)),
                    Stage(name: "day", at: Moment(orderBy, Self.morning), end: nil),
                ]
            )
        }
    }

    /// The day that the others promised has passed without a word from them.
    var late: Bool { if let last { s.promisedAll.contains { e in FolderCheck.date(e.value).map { $0 < now.day && $0 > last } == true } } else { false } }

    private var silence: [Nudge] {
        let n = s.next, since = last, promised = s.promisedAll.compactMap { FolderCheck.date($0.value) }
        guard n?.yours != true, let since, n != nil || !promised.isEmpty else { return [] }
        // It may be the answer. The page shows it, and nobody can say that there is none.
        let known = FolderKey(s.mails).senders
        if s.waiting.contains(where: { !$0.failed && known.contains(FolderFit.sender($0.sender)) && s.day($0.at) > since }) { return [] }
        let dates = Array(Set(promised + (n?.by.map { [$0] } ?? [])).filter { $0 > since }).sorted()
        func one(_ promise: Day?, _ first: Day) -> [Nudge] {
            let about = "silence:\(since.iso):\(promise?.iso ?? "")"
            let said = told.said.filter { $0.key.hasPrefix("\(about):") }.values.min().flatMap { Day($0) }
            return nudges(.silence, about, nil, [Stage(name: "1", at: Moment(first, Self.morning), end: nil)] + (said.map { [Stage(name: "2", at: Moment($0.plus(days: 7), Self.morning), end: nil)] } ?? []))
        }
        return dates.isEmpty ? one(nil, since.plus(days: 7)) : dates.flatMap { one($0, $0.plus(days: 1)) }
    }

    private var appointments: [Nudge] {
        s.timeline.filter { $0.current && $0.kind == .appointment && !cards.contains(Self.day(.appointment, $0.value)) }.flatMap { e -> [Nudge] in
            guard let d = FolderCheck.date(e.value) else { return [] }
            let end = FolderCheck.time(e.value).map { Moment(d, 60 * $0.hour + $0.minute) } ?? Moment(d.plus(days: 1), 0)
            return nudges(.appointment, "appointment:\(e.id):\(e.value)", e, [Stage(name: "before", at: Moment(d.plus(days: -1), Self.evening), end: end)]) { x in
                Stage(name: x.iso, at: max(Moment(x, Self.quietEnd), min(Moment(x, Self.morning), end.earlier(Self.ahead))), end: end)
            }
        }
    }

    /// The evening before each booking, and what a later mail did to one. The evening is that of the phone, since it tells where the person is,
    /// and it is counted from the moment itself, whatever day the place has then. With one booking it is no trip, and it has its evening all the same.
    private var bookings: (nudges: [Nudge], said: [String: Said]) {
        guard let t = FolderTrip.of(s, s.zone, least: 1, doubts: false) else { return ([], [:]) }
        let came = self.came, zone = s.zone, now = self.now.date(zone)
        var said: [String: Said] = [:]
        let old = t.stops.contains { came[$0.entry.mail] != nil } ? FolderTrip.of(s.without(Set(came.keys)), zone, least: 1, doubts: false) : nil
        func before(_ x: Stop) -> Stop? { let ids = Set(s.chain(x.entry).map(\.id)); return old?.stops.first { ids.contains($0.entry.id) } }
        func end(_ x: Stop) -> Moment { let m = Moment(t.begins(x), zone); return x.time == nil ? Moment(m.day.plus(days: 1), 0) : m }
        func late(_ end: Moment) -> (Day) -> Stage { { x in Stage(name: x.iso, at: max(Moment(x, Self.quietEnd), min(Moment(x, Self.morning), end.earlier(Self.ahead))), end: end) } }
        func moved(_ about: String, _ e: FolderEntry, _ end: Moment, _ words: Said) -> [Nudge] {
            guard let read = came[e.mail]?.readAt else { return [] }
            said[about] = words
            return nudges(.moved, about, e, [Stage(name: "", at: Self.awake(Moment(read, zone)), end: end)], then: late(end))
        }
        let travel = travelDays
        let ahead = t.stops.filter { !$0.leg.cancelled && !travel.contains(Moment(t.begins($0), zone).day) }.flatMap { x -> [Nudge] in
            // The booking is the same when a later mail only says it once more.
            let about = "booking:\(s.chain(x.entry)[0].id):\(x.start)", end = end(x)
            said[about] = Said(words: booked(x), plain: "A booking from a folder is \(day(x.day)).")
            return nudges(.booking, about, x.entry, [Stage(name: "before", at: Moment(Moment(t.begins(x), zone).day.plus(days: -1), Self.evening), end: end)], then: late(end))
        }
        let changed = t.stops.filter { came[$0.entry.mail] != nil }.flatMap { x -> [Nudge] in
            guard let o = before(x), let w = change(o, x) else { return [] }
            return moved("moved:\(x.entry.id)", x.entry, end(x), Said(words: w, plain: x.leg.cancelled ? "A booking from a folder is cancelled." : "A booking from a folder has changed."))
        }
        let short = t.tight(now).flatMap { g -> [Nudge] in
            guard let e = [g.leaves, g.arrives].map(\.entry).filter({ came[$0.mail] != nil }).max(by: { $0.at < $1.at }) else { return [] }
            let was = old?.tight(now).first { o in o.arrives.entry.id == before(g.arrives)?.entry.id && o.leaves.entry.id == before(g.leaves)?.entry.id }
            return was?.gap == g.gap ? [] : moved("tight:\(e.id)", e, end(g.leaves), Said(words: g.words, plain: "Two bookings from a folder have less time between them."))
        }
        return (ahead + changed + short, said)
    }

    // MARK: A trip folder

    private static let eve = "trip:eve:"
    /// The days a trip notice is for: the first day, each hop day and the last day.
    private func plan(_ j: Journey) -> (plan: TripPlan, days: [Day], trip: FolderTrip?)? {
        guard let a = j.frame.first, !j.frame.month else { return nil }
        let t = FolderTrip.of(s, s.zone, least: 1, doubts: false), p = TripPlan.of(j.frame, t?.booked() ?? [], hidden: j.hidden)
        return (p, Array(Set([a] + p.sections.dropFirst().compactMap(\.stop.from) + [j.frame.last].compactMap(\.self))).sorted(), t)
    }
    /// The days of the notices of a trip, so the booking notices of their evenings are left out.
    private var travelDays: Set<Day> { Set(journey.flatMap(plan)?.days ?? []) }

    /// The notices of a trip folder: the evening before each travel day, a week before when something is open, and the receipts after.
    private var journeys: (nudges: [Nudge], said: [String: Said]) {
        guard let j = journey, let a = j.frame.first, let p = plan(j) else { return ([], [:]) }
        let b = j.frame.last ?? a, name = j.name
        var said: [String: Said] = [:], out: [Nudge] = []
        for d in p.days {
            let about = Self.eve + d.iso
            said[about] = Said(words: eve(j, p.plan, p.trip, d, a, b), plain: "A trip from a folder is tomorrow.")
            out += nudges(.trip, about, nil, [Stage(name: "before", at: Moment(d.plus(days: -1), Self.evening), end: Moment(d, 0))])
        }
        let open = openWords
        if !open.isEmpty {
            let about = "trip:week:\(a.iso)"
            said[about] = Said(words: "\(name) trip in a week. Still open: \(open.joined(separator: "; ")).", plain: "Something in a folder waits for you.")
            out += nudges(.trip, about, nil, [Stage(name: "week", at: Moment(a.plus(days: -7), Self.morning), end: Moment(a, 0))])
        }
        if j.receipts > 0 {
            let about = "trip:after:\(b.iso)"
            said[about] = Said(words: "\(j.receipts == 1 ? "1 receipt" : "\(j.receipts) receipts") from your \(name) trip to look at", plain: "Something in a folder waits for you.")
            out += nudges(.trip, about, nil, [Stage(name: "after", at: Moment(b.plus(days: 1), Self.morning), end: nil)])
        }
        return (out, said)
    }

    /// What is still open before the trip: the steps that are the person's and what the others promised.
    private var openWords: [String] {
        func by(_ v: String) -> String { FolderCheck.date(v).map { ", by \(TripFrame.short($0))" } ?? "" }
        return s.openSteps.map { MailText.header($0.words) + by($0.due) } + s.promisedAll.compactMap { e -> String? in let w = MailText.header(e.words); return w.isBlank ? nil : w + by(e.value) }
    }

    private func eve(_ j: Journey, _ p: TripPlan, _ t: FolderTrip?, _ d: Day, _ a: Day, _ b: Day) -> String {
        if d == a { return "\(j.name) trip tomorrow." + (t?.beginning(d).first.map { " First: \(doing($0))." } ?? "") }
        if d == b {
            let way = t?.stops.filter { !$0.leg.cancelled && $0.leg.moves && $0.day == d }.min { ($0.time ?? .max) < ($1.time ?? .max) }
            let back = way == nil ? t?.stops.first { !$0.leg.cancelled && $0.returns && $0.endDay == d } : nil
            return "Home tomorrow." + (way.map { " \(viaWay($0))." } ?? back.map { " \(giveBack($0))." } ?? "")
        }
        guard let i = p.sections.firstIndex(where: { $0.stop.from == d }), i > 0 else { return "" }
        let from = p.sections[i - 1].stop.place, to = p.sections[i].stop.place, day = p.sections[i].days[0]
        if let id = day.hop, let x = t?.stops.first(where: { $0.entry.id == id }) { return "Tomorrow \(from) to \(to). \(viaWay(x))." }
        return day.gaps.contains { $0.kind == TripGap.hop } ? "Tomorrow you go from \(from) to \(to). No way in the folder yet." : "Tomorrow \(from) to \(to)."
    }
    private func viaWay(_ x: Stop) -> String { "\(x.leg.type.prefix(1).uppercased() + x.leg.type.dropFirst())\(x.time.map { " \(FolderTrip.shown($0))" } ?? "") from \(TripFrame.town(x.leg.from))" }
    private func spot(_ x: Stop) -> String {
        let n = x.leg.from.name, rest = n.hasPrefix(x.leg.name) ? String(n.dropFirst(x.leg.name.count)).trimmingCharacters(in: .whitespaces) : n.trimmingCharacters(in: .whitespaces)
        let at = rest.isEmpty ? n : rest
        return at.isEmpty ? "" : ", \(at)"
    }
    private func doing(_ x: Stop) -> String {
        let l = x.leg
        if l.moves { return viaWay(x) }
        if l.type == Leg.car { return "pick up the rental car" + (x.time.map { " at \(FolderTrip.shown($0))" } ?? "") + spot(x) }
        if l.type == Leg.stay { return "check in at \(l.name.isEmpty ? "your hotel" : l.name)" + (x.time.map { " from \(FolderTrip.shown($0))" } ?? "") }
        let title = l.title(x.entry.words)
        return title.prefix(1).lowercased() + title.dropFirst() + (x.time.map { " at \(FolderTrip.shown($0))" } ?? "")
    }
    private func giveBack(_ x: Stop) -> String {
        let car = x.leg.type == Leg.car
        return (car ? "Return the rental car" : "Check out of \(x.leg.name.isEmpty ? "your hotel" : x.leg.name)") + (x.endTime.map { " by \(FolderTrip.shown($0))" } ?? "") + (car ? spot(x) : "")
    }

    /// The mails that came in since the page was last seen, by their number.
    private var came: [Int: FolderMail] { Dictionary(s.inside.filter { $0.found != nil && !$0.own && $0.readAt ?? .distantPast > seen ?? .distantPast }.map { ($0.id, $0) }) { a, _ in a } }

    /// What a later mail changed and the person has not seen on the page. The next thing the others do is not one of them.
    private var changes: [Nudge] {
        let came = self.came
        let step = s.next.flatMap { $0.yours ? $0.entry?.id : nil }
        return s.timeline.filter { $0.current && !$0.said && !$0.posted }.flatMap { e -> [Nudge] in
            guard let m = came[e.mail], let read = m.readAt else { return [] }
            var day: Day?
            switch e.kind {
            case .step:
                guard e.id == step else { return [] }
                day = FolderCheck.date(e.due)
            // Said once more is no change.
            case .deadline, .appointment:
                guard let d = FolderCheck.date(e.value), s.timeline.first(where: { $0.kind == e.kind && $0.sure && $0.at < e.at })?.value != e.value else { return [] }
                day = d
            case .money: if s.timeline.contains(where: { $0.kind == .money && $0.at < e.at && FolderCheck.amount($0.value) == FolderCheck.amount(e.value) }) { return [] }
            case .event, .number, .person, .plan, .stage, .item, .expect, .returns, .act, .invoice, .medicine, .diagnosis, .notice, .bill, .subscription, .candidate, .term, .spend, .route: return []
            }
            return nudges(.change, "change:\(e.id)", e, [Stage(name: "", at: Self.awake(Moment(read, s.zone)), end: day.map { Moment($0.plus(days: 1), 0) })])
        }
    }

    // MARK: Words

    /// Says whose clock it is when the phone shows another one.
    private func clock(_ x: Stop) -> String {
        let z = x.leg.from.zone, at = Moment(x.day, x.time ?? 720)
        if let rules = Zones.of(z), rules.secondsFromGMT(for: at.date(rules)) == s.zone.secondsFromGMT(for: at.date(s.zone)) { return "" }
        return ", \(Zones.shown(z))"
    }
    /// A flight with its number is known without where it goes.
    private func name(_ x: Stop) -> String {
        var l = x.leg
        if l.moves && !l.number.isEmpty { l.to = TripSpot(); return l.title() }
        return l.type == Leg.stay ? "Check in at \(l.name.isEmpty ? "your hotel" : l.name)" : l.title(x.entry.words)
    }
    private func gate(_ l: Leg) -> String? { FolderTrip.clock(l.closes).map { "gate closes \(FolderTrip.shown($0))" } }
    private func day(_ d: Day) -> String { d == now.day ? "today" : d == now.day.plus(days: 1) ? "tomorrow" : "on \(d.full)" }
    /// What the evening before says.
    private func booked(_ x: Stop) -> String {
        let l = x.leg, first = name(x) + " " + day(x.day)
        if l.moves { return first + ((gate(l) ?? x.time.map { "leaves \(FolderTrip.shown($0))" }).map { ", \($0)\(clock(x))" } ?? "") }
        guard let t = x.time else { return first }
        return first + (l.type == Leg.stay ? " from " : " at ") + FolderTrip.shown(t) + clock(x)
    }
    /// What a later mail did to the booking `o`, which is `x` now. Nil when it says the same once more.
    private func change(_ o: Stop, _ x: Stop) -> String? {
        let name = x.leg.type == Leg.stay ? x.leg.title(x.entry.words) : name(x)
        if x.leg.cancelled { return o.leg.cancelled ? nil : "\(name) \(day(o.day)) is cancelled" }
        if Bookings.sameStart(o.start, x.start) { return nil }
        let to = x.time.map(FolderTrip.shown) ?? "", more = (gate(x.leg).map { ", \($0)" } ?? "") + (to.isEmpty ? "" : clock(x))
        if o.day == x.day { return "\(name) \(day(x.day)) moved from \(o.time.map(FolderTrip.shown) ?? "") to \(to)\(more)" }
        return "\(name) moved from \(FolderTrip.on(o.day)) to \(FolderTrip.on(x.day))" + (to.isEmpty ? "" : " at \(to)") + more
    }

    /// Whether Later can still move `n` to tomorrow. What has an hour of its own cannot wait past it.
    func canMove(_ n: Nudge) -> Bool {
        if n.kind == .medicine { return true }
        if n.kind == .trip && n.about.hasPrefix(Self.eve) { return false }
        return ![Nudge.Kind.appointment, .booking, .moved].contains(n.kind) || n.end.map { $0.earlier(Self.ahead) >= Moment(now.day.plus(days: 1), Self.quietEnd) } ?? true
    }
    /// The mail that ends the silence `n` is written.
    func ready(_ n: Nudge) -> Bool { told.draft?.about == n.about }
    /// The title of the follow-up ask, with the other side of the folder when it is known.
    var ask: String { Self.askTitle(s.other) }
    /// The wait under the ask, with the folder that is waiting.
    func newsLine(_ folder: String) -> String { Self.newsLine(quiet: quiet, folder: folder) }

    /// A step, a day and its change are one thing. A connection that got short is one of its own.
    private func things(_ l: [Nudge]) -> [Nudge] { (l.filter(Self.came) + l.filter { !Self.came($0) }).grouped { n in n.about.hasPrefix("tight:") ? n.about : n.entry.map { "\($0.id)" } ?? n.about }.map { $0.all[0] } }
    /// A change that a paper of a bill asks again with: its line says what came, not the day.
    private static func came(_ n: Nudge) -> Bool { n.kind == .change && n.entry.flatMap(FolderBill.of).map { !$0.kind.isEmpty } == true }
    /// "A reminder came with a fee of 2.50 EUR": what a paper of a bill that asks again says, or nil for an invoice.
    func paperCame(_ i: FolderBill.Info) -> String? {
        let fee = i.lines.filter { $0.label != "claim" }.reduce(0) { $0 + (BillTotals.cents($1.amount.filter { $0.isNumber || $0 == "." || $0 == "," }) ?? 0) }
        let with = fee > 0 ? " with a fee of \(BillJoin.plain(fee))" + (i.currency.isEmpty ? "" : " \(i.currency)") : ""
        switch i.kind {
        case BillJoin.reminder: return "A reminder came\(with)"
        case BillJoin.finalNotice: return "A final notice came\(with)"
        case BillJoin.collector: return "A letter from a collector came\(with)"
        default: return nil
        }
    }
    /// What a notice says about `l`, one line for each thing. `looked`: the mailbox was asked just now.
    func lines(_ l: [Nudge], looked: Bool) -> [String] { things(l).map { words($0, looked: looked) } }
    func words(_ n: Nudge, looked: Bool = true) -> String {
        let e = n.entry, what = MailText.header(e?.words ?? "")
        func named(_ other: String) -> String { what.isBlank ? other : what }
        switch n.kind {
        case .turn:
            guard let by = last(e) else { return what }
            if let e, FolderBill.of(e) != nil { return by < now.day ? "A bill is late" : by == now.day ? "A bill is due today" : "A bill is due on \(by.year == now.day.year ? by.short : by.long)" }
            return by == now.day ? "Today is the last day: \(what)" : by == now.day.plus(days: 1) ? "\(what), by tomorrow" : by < now.day ? "\(what). It was due by \(by.full)" : "\(what), by \(by.full)"
        case .medicine:
            let name = MailText.header(e?.value ?? "")
            let action = HealthWords.orderAction(name, patient: s.patient)
            guard let orderBy = e.flatMap({ HealthOrders.plan(name: name, info: HealthOrders.parseInfo($0), region: "", closed: closedRanges, patient: s.patient).orderBy }) else { return action }
            if orderBy <= now.day { return "\(action) today" }
            if now.day.days(to: orderBy) <= 7 { return "\(action) by \(HealthOrders.weekdayName(orderBy))" }
            return "\(action) by \(orderBy.full)"
        case .silence: return looked ? quiet + (ready(n) ? " A mail is ready" : "") : blind(n)
        case .appointment: return "\(named("An appointment")) \(when(e))"
        case .booking, .moved, .trip: return said[n.about]?.words ?? ""
        case .change:
            switch e?.kind {
            case .step: return e.flatMap(FolderBill.of).flatMap(paperCame) ?? "Your turn: \(what)" + (last(e).map { ", by \($0.full)" } ?? "")
            case .money: return "New amount: \(e?.value ?? "")" + (what.isBlank ? "" : ", \(what)")
            default: return "New date: \(e.map(FolderState.shown) ?? "")" + (what.isBlank ? "" : ", \(what)")
            }
        }
    }
    /// The same without the folder and what it is about, for an iPhone that shows notices while it is locked.
    func plain(_ l: [Nudge]) -> [String] {
        things(l).map { n in
            switch n.kind {
            case .turn: let by = last(n.entry); return by == now.day ? "Last day today: something in a folder." : by == now.day.plus(days: 1) ? "Something in a folder has its last day tomorrow." : "Something in a folder waits for you."
            case .medicine: return HealthWords.reminderPlain
            case .silence: return blind(n)
            case .appointment: return "An appointment from a folder is \(when(n.entry))."
            case .change: return "Something in a folder has changed."
            case .booking, .moved, .trip: return said[n.about]?.plain ?? ""
            }
        }.grouped { $0 }.map(\.key)
    }
    /// A notice that was planned ahead cannot say that no answer came, because nobody has looked.
    private func blind(_ n: Nudge) -> String { n.key.hasSuffix(":1") && !n.about.hasSuffix(":") ? "An answer was due yesterday. Open to see if it came." : "No news when Caboose last looked. Open to see if something came." }
    private func last(_ e: FolderEntry?) -> Day? { e.flatMap { FolderCheck.date($0.due) } }
    private func when(_ e: FolderEntry?) -> String {
        guard let e, let d = FolderCheck.date(e.value) else { return "" }
        return (d == now.day ? "today" : d == now.day.plus(days: 1) ? "tomorrow" : "on \(d.full)") + (FolderCheck.time(e.value).map { String(format: " at %02d:%02d", $0.hour, $0.minute) } ?? "")
    }
    /// How long nothing has come, or only that when no mail of theirs is in the folder.
    var quiet: String { theirs.map { "No news since \($0.year == now.day.year || $0 > now.day.plus(months: -6) ? $0.short : $0.long)." } ?? "No answer yet." }

    static func askTitle(_ who: String?) -> String {
        guard let who = who?.trimmingCharacters(in: .whitespacesAndNewlines), !who.isEmpty else { return "Ask for news" }
        return "Ask \(who) for news"
    }
    static func newsLine(quiet: String, folder: String) -> String {
        let q = quiet.trimmingCharacters(in: .whitespacesAndNewlines)
        let bare = q.hasSuffix(".") ? String(q.dropLast()).trimmingCharacters(in: .whitespacesAndNewlines) : q
        return folder.isBlank ? bare : "\(bare) · \(folder)"
    }
    static func mailButton(ready: Bool) -> String { ready ? "Check the mail" : "Write the mail" }
    /// A mail reminder's title today, as the ask that follows it.
    static func mailAskTitle(_ title: String, titleToday: Bool = true) -> String {
        let t = title.trimmingCharacters(in: .whitespacesAndNewlines)
        guard titleToday, !t.isEmpty else { return askTitle(nil) }
        var who = t
        if t.lowercased().hasPrefix("no reply from ") {
            who = String(t.dropFirst("no reply from ".count))
            if who.hasSuffix(" yet") { who = String(who.dropLast(4)) }
        } else if t.lowercased().hasPrefix("could not check for a reply from ") {
            who = String(t.dropFirst("could not check for a reply from ".count))
        }
        let trimmed = who.trimmingCharacters(in: .whitespacesAndNewlines)
        return askTitle(trimmed.isEmpty ? nil : trimmed)
    }
    static func day(_ kind: FolderEntry.Kind, _ value: String) -> String { "\(kind.rawValue):\(value)" }
    private static let morning = 9 * 60, evening = 18 * 60
    /// Minutes before an appointment after which a reminder of it is too late.
    private static let ahead = 120
    private static let quietStart = 22 * 60, quietEnd = 7 * 60
    static func asleep(_ t: Moment) -> Bool { t.minute >= quietStart || t.minute < quietEnd }
    /// `t`, or the end of the quiet hours that it falls in.
    static func awake(_ t: Moment) -> Moment { asleep(t) ? Moment(t.minute < quietEnd ? t.day : t.day.plus(days: 1), quietEnd) : t }
}

private nonisolated extension FolderState {
    /// The folder as it was before the mails `gone` came.
    func without(_ gone: Set<Int>) -> FolderState { FolderState(mails, Self.settle(given.filter { $0.said || $0.posted || !gone.contains($0.mail) }, mails, zone: zone), zone: zone) }
}

private nonisolated extension Moment {
    func earlier(_ minutes: Int) -> Moment { minutes <= minute ? Moment(day, minute - minutes) : Moment(day.plus(days: -1), minute - minutes + 1_440) }
}
