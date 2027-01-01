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
    /// Answers whether two appointment or deadline entries are the same one moved, and what the person said about two payments, by their ids as "a:b".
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
    /// The birthdays of the calendar that the person left out, see `PeopleTake.Found.id`, so that they are not offered again.
    var leftOut: [String] = []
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
    /// Which ticket a mail cancels, as the decision model or the person said, so it is asked once and no later mail undoes it.
    var cancels: [CancelTold] = []
    /// The mails and papers whose numbers an earlier version read and `FolderWork.numbersAgain` went through, so each is asked about once.
    var numbersRead: [Int] = []
    /// Pairs of "stepId:mailId" that the decision model already said do not answer the step, so they are not asked again.
    var answeredRead: [String] = []
    /// The shop of this order was read by the shop that the mail names, see `ShopDesk.sellersAgain`.
    var sellerRead = false
    /// How often that reading gave nothing.
    var sellerTries = 0
    /// How often the server failed at it, so that it goes behind the others the next time.
    var sellerFails = 0
    /// The mails of Your bills that an earlier version found no bill in were put back for one more reading, see `FolderWork.billsAgain`.
    var billsAgain = false
    /// How often the newest bills without a kind were asked for it, see `FolderWork.kindsAgain`. At `FolderWork.kinds` that is done.
    var kinds = 0
    /// The person saw that the first look through the mailboxes of Your bills is done.
    var billsDone = false
    /// The mails that the person put into Your bills last, until they close the card that says what came of them.
    var added: [Int] = []
    /// The newest mail with which the folder was looked through for what a booking lacks, by the entry of the booking, see `FolderWork.lookAhead`.
    var looked: [Int: Int] = [:]
    /// How often the mails of any age with the numbers of the folder were looked for. At `FolderWork.backTries` that is done.
    var backTries = 0
    /// The day of the last such try. Blank for a folder whose first search did it.
    var backOn = ""
    /// There were more of them than one look takes, so only the newest are in. The page says so.
    var backMore = false
    /// What stopped the last look, until one goes through. Nil when all is well.
    var stop: LookStop?
    /// Whether the others still owe something, as asked with the newest mail, see `FolderOwed`.
    var owed: Owed?
    /// The person needs no news of what came up to this time. Nil when they never said so.
    var unneeded: Date?
    /// Recurring series keys the person marked "Not recurring".
    var notRecurringSeries: [String] = []
    /// Bill step IDs the person split out of a recurring series.
    var splitSeriesBills: [Int] = []
    /// Auto-pay overrides keyed by `merchantKey|currency` (`true` = Auto-pay, `false` = Pay by hand).
    var autoPaySeries: [String: Bool] = [:]
    /// Cached or owner-set category per normalized `merchantKey` (#466, #467).
    var merchantCategories: [String: BillCategories.CategoryEntry] = [:]
    /// Owner-merged merchant name variants mapping alias `merchantKey` to canonical `merchantKey`.
    var merchantVariants: [String: String] = [:]
    /// Health medicine entry IDs marked finished or stopped (shown in Past courses, excluded from repeat reminders).
    var endedMedicines: [Int] = []
    /// Health episode source paper IDs archived into Past episodes.
    var archivedEpisodes: [Int] = []
    /// Health follow-up/appointment care step entry IDs marked booked.
    var bookedCareSteps: [Int] = []
    /// Health care step or safety-net entry IDs hidden by the person.
    var hiddenCareSteps: [Int] = []
    /// Saved Explain summary text keyed by source paper ID string (no schema migration).
    var savedExplains: [String: String] = [:]

    private static let most = 40
    private static func newest(_ d: [String: String]) -> [String: String] {
        d.count <= most ? d : Dictionary(uniqueKeysWithValues: d.sorted { ($0.value, $0.key) < ($1.value, $1.key) }.suffix(most).map { ($0.key, $0.value) })
    }
    mutating func say(_ keys: [String], _ on: Day) { said = Self.newest(said.merging(keys.map { ($0, on.iso) }) { was, _ in was }) }
    mutating func move(_ about: String, to: Day) { moved[about + Self.evening] = nil; moved[about] = to.iso; moved = Self.newest(moved) }
    private static let evening = ":evening"
    /// Moves it to the evening of `today`. It stands beside `moved` in a form that an earlier version passes over, and that goes with a step to
    /// another folder.
    mutating func moveToEvening(_ about: String, _ today: Day) { moved[about + Self.evening] = today.iso; moved = Self.newest(moved) }
    /// What **Later** does at the time `now` with a thing that `ends` on a day, see `MorningNotice.later`.
    mutating func later(_ about: String, ends: Day?, _ now: Moment) {
        let to = MorningNotice.later(ends, now).day
        if to == now.day { moveToEvening(about, to) } else { move(about, to: to) }
    }
    func inEvening(_ about: String, _ today: Day) -> Bool { moved[about + Self.evening] == today.iso }
    /// The day until which Later hides `about`. What comes back this evening counts as tomorrow until then.
    func hidden(_ about: String, _ now: Moment) -> Day? {
        if inEvening(about, now.day), now.minute < MorningNotice.evening { return now.day.plus(days: 1) }
        return moved[about].flatMap { Day($0) }
    }

    /// What was read of the words of a paper goes with them: a row counts as read for health exactly when the row that gave it the words did.
    func handed(_ from: [Int: Int]) -> FolderTold {
        var t = self
        for (a, b) in from {
            if !health.contains(a) { t.health.removeAll { $0 == b } } else if !t.health.contains(b) { t.health.append(b) }
            if covered.contains(a), !t.covered.contains(b) { t.covered.append(b) }
            if numbersRead.contains(a), !t.numbersRead.contains(b) { t.numbersRead.append(b) }
            t.cancels = t.cancels.map { c in var c = c; if c.mail == a { c.mail = b }; if c.ticket == a { c.ticket = b }; return c }
        }
        return t
    }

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
        leftOut = try c.get(.leftOut, [])
        billsSince = try c.get(.billsSince, "")
        apart = try c.get(.apart, [])
        splitSkip = try c.get(.splitSkip, "")
        closeSkip = try c.get(.closeSkip, "")
        pictureRests = try c.get(.pictureRests, [:])
        cancels = try c.get(.cancels, [])
        numbersRead = try c.get(.numbersRead, []); answeredRead = try c.get(.answeredRead, []); sellerRead = try c.get(.sellerRead, false); sellerTries = try c.get(.sellerTries, 0); sellerFails = try c.get(.sellerFails, 0)
        billsAgain = try c.get(.billsAgain, false); kinds = try c.get(.kinds, 0); billsDone = try c.get(.billsDone, false)
        added = try c.get(.added, [])
        looked = try c.get(.looked, [:])
        backTries = try c.get(.backTries, 0); backOn = try c.get(.backOn, ""); backMore = try c.get(.backMore, false)
        stop = try c.decodeIfPresent(LookStop.self, forKey: .stop)
        owed = try c.decodeIfPresent(Owed.self, forKey: .owed); unneeded = try c.decodeIfPresent(Date.self, forKey: .unneeded)
        notRecurringSeries = try c.get(.notRecurringSeries, [])
        splitSeriesBills = try c.get(.splitSeriesBills, [])
        autoPaySeries = try c.get(.autoPaySeries, [:])
        merchantCategories = try c.get(.merchantCategories, [:])
        merchantVariants = try c.get(.merchantVariants, [:])
        endedMedicines = try c.get(.endedMedicines, [])
        archivedEpisodes = try c.get(.archivedEpisodes, [])
        bookedCareSteps = try c.get(.bookedCareSteps, [])
        hiddenCareSteps = try c.get(.hiddenCareSteps, [])
        savedExplains = try c.get(.savedExplains, [:])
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
        t.cancels = CancelTold.along(cancels) { mails[$0] }
        t.numbersRead = numbersRead.compactMap { mails[$0] }
        t.answeredRead = answeredRead.compactMap { k in
            let p = k.split(separator: ":", omittingEmptySubsequences: false).compactMap { Int($0) }
            guard p.count == 2, let s = entries[p[0]], let m = mails[p[1]] else { return nil }
            return "\(s):\(m)"
        }
        t.kept = kept.compactMap { k in
            let p = k.split(separator: ":", omittingEmptySubsequences: false).map(String.init)
            guard p.count > 1, p[0] == "cancel", let n = Int(p[1]).flatMap({ entries[$0] }) else { return k }
            var q = p; q[1] = "\(n)"; return q.joined(separator: ":")
        }
        t.splitSeriesBills = splitSeriesBills.compactMap { entries[$0] }
        t.endedMedicines = endedMedicines.compactMap { entries[$0] }
        t.archivedEpisodes = archivedEpisodes.compactMap { mails[$0] }
        t.bookedCareSteps = bookedCareSteps.compactMap { entries[$0] }
        t.hiddenCareSteps = hiddenCareSteps.compactMap { entries[$0] }
        t.savedExplains = Dictionary(savedExplains.compactMap { k, v in Int(k).flatMap { mails[$0] }.map { ("\($0)", v) } }) { a, _ in a }
        return t
    }
}

/// One thing that is worth a notice from `at` on, until `end`. `about` is what it is about, which is also what Later moves, and `key` is this
/// one notice of it.
nonisolated struct Nudge: Equatable, Identifiable, Sendable {
    /// In the order in which a notice leads with them.
    enum Kind: Int { case moved, turn, medicine, silence, change, trip }
    let kind: Kind, about: String, key: String, at: Moment, end: Moment?, entry: FolderEntry?, told: Bool
    /// It asks whether a bill is paid, see `FolderState.askedBills`.
    var question = false
    var id: String { key }
    func due(_ now: Moment) -> Bool { at <= now && (end.map { now < $0 } ?? true) }
    /// A change of a booking in the last day before it does not wait for tomorrow.
    func urgent(_ now: Moment) -> Bool { kind == .moved && end.map { now >= $0.earlier(1_440) } == true }
    static let atEvening = "T18", before = "before", early = "early"
    /// The person moved it to this evening, so it does not wait for tomorrow either.
    var evening: Bool { key.hasSuffix(Self.atEvening) }
    /// False for what costs nothing when it waits: an answer that did not come, a bill before its day, and a medicine before the day to order it.
    /// It stands under Your turn.
    var rings: Bool { !(kind == .silence || kind == .medicine && key.hasSuffix(":\(Self.early)") || bill && kind == .turn && key.hasSuffix(":\(Self.before)")) }
    var bill: Bool { entry.flatMap(FolderBill.of) != nil }
    /// The step of the person that it speaks of, which **Done** of a notice closes. A question is answered on the page of its bill.
    var step: Int? { question ? nil : kind == .turn || entry?.kind == .step ? entry?.id : nil }
}

/// When a folder has something to say, and in which words. Pure: the same entries, memory and time give the same reminders. The rules are those
/// of the Android app.
nonisolated struct FolderRemind: Sendable {
    private let s: FolderState, told: FolderTold, seen: Date?
    private var now: Moment
    /// Days that the card of a letter takes care of, as `day` writes them.
    private let cards: Set<String>
    /// The trip of a trip folder, which adds its own notices.
    private let journey: Journey?
    /// The trips to come, which can bring the day to order a medicine forward.
    private let trips: [HealthOrders.Away]
    /// The day of the last word from the others, and of the last one from anybody. What they said on the phone counts too.
    private let theirs: Day?, last: Day?
    /// Everything that is or will be worth a notice, also what was said already.
    private(set) var all: [Nudge] = []
    /// The words about bookings, by what they are about.
    private var said: [String: String] = [:]

    init(_ s: FolderState, _ told: FolderTold, seen: Date?, now: Moment, cards: Set<String> = [], journey: Journey? = nil, trips: [HealthOrders.Away] = []) {
        self.s = s; self.told = told; self.seen = seen; self.now = now; self.cards = cards; self.journey = journey; self.trips = trips
        let spoken = s.timeline.filter { $0.said || $0.label == FolderEntry.done }
        // An advert of theirs is no news while something is owed, so it does not start the wait anew.
        let since = told.owed.flatMap { $0.yes == true && $0.mail == FolderOwed.mails(s).last?.id ? $0.since : nil }, heard = s.inside.filter { m in since.map { m.at <= $0 } ?? true }
        theirs = (heard.filter { !$0.own }.map(\.at) + spoken.filter { $0.label != FolderEntry.done }.map(\.at)).max().map(s.day)
        last = (heard.map(\.at) + spoken.map(\.at)).max().map(s.day)
        if !told.off { let b = bookings, j = journeys; said = b.said.merging(j.said) { a, _ in a }; all = (turn + medicines + silence + b.nudges + changes + j.nudges).sorted { ($0.kind.rawValue, $0.at) < ($1.kind.rawValue, $1.at) } }
    }

    /// What has to be said now.
    var due: [Nudge] { all.filter { !$0.told && $0.rings && $0.due(now) } }
    /// What is there and can wait on the day of `at`, said or not. Of a later day only what has a day itself, because an answer can still come.
    func waiting(_ at: Moment? = nil) -> [Nudge] {
        all.filter { !$0.rings && $0.due(at ?? now) && ($0.kind != .silence || $0.due(now)) }.grouped(by: \.about).map { $0.all[0] }
    }
    /// The same reminders with the words of a later time.
    func on(_ at: Moment) -> FolderRemind { var r = self; r.now = at; return r }
    /// What a notice of now says: what is due, with what would come later today, since there is only one a day. What the person moved to the
    /// evening comes then.
    var notice: [Nudge] {
        let due = due
        if due.isEmpty { return [] }
        return all.filter { n in due.contains(n) || !n.told && n.rings && !n.evening && n.at > now && n.at.day == now.day }.grouped(by: \.about).map { $0.all[0] }
    }
    /// A booking is ahead, or changed, so a change of it may speak up once more.
    var booked: Bool { coming.contains { !$0.doctor } || all.contains { $0.kind == .moved && $0.end.map { now < $0 } == true } }
    /// The bookings and appointments of the folder, which have the two notices of `Ahead`. None when its reminders are off. The page asks for
    /// them at every change on the screen, so they are worked out once.
    var moments: [Ahead.One] { told.off ? [] : kept.once { Ahead.of(s, s.zone, cards: cards) } }
    private let kept = Kept()
    private final class Kept: @unchecked Sendable {
        private let lock = NSLock()
        private var all: [Ahead.One]?, bills: Set<Int>?
        /// Read only when a notice is about a bill.
        func medical(_ make: () -> Set<Int>) -> Set<Int> { lock.withLock { if let bills { return bills }; let new = make(); bills = new; return new } }
        func once(_ make: () -> [Ahead.One]) -> [Ahead.One] {
            lock.withLock {
                if let all { return all }
                let new = make()
                all = new
                return new
            }
        }
    }
    /// Those of `moments` that are still to come.
    var coming: [Ahead.One] { let at = now.date(s.zone); return moments.filter { !$0.covered && !$0.card.closed && $0.card.at > at } }
    /// What stands open on the page, said or not.
    func open(_ kind: Nudge.Kind) -> Nudge? { all.filter { $0.kind == kind && $0.due(now) && (told.hidden($0.about, now).map { $0 <= now.day } ?? true) }.max { $0.at < $1.at } }
    /// The turn reminder of one step.
    func openTurn(_ entry: Int) -> Nudge? { all.filter { $0.kind == .turn && $0.entry?.id == entry && $0.due(now) && (told.hidden($0.about, now).map { $0 <= now.day } ?? true) }.max { $0.at < $1.at } }
    /// When the next notice can come, or nil when nothing is ahead.
    var next: Moment? {
        all.filter { !$0.told && $0.rings && ($0.end.map { now < $0 } ?? true) }.compactMap { n in
            var t = max(n.at, now)
            if told.day == t.day.iso, !n.evening {
                let soon = n.kind == .moved && told.more != told.day ? n.end.map { max(t, $0.earlier(1_440)) } : nil
                t = soon.flatMap { $0.day == t.day ? $0 : nil } ?? Moment(t.day.plus(days: 1), Self.quietEnd)
            }
            t = Self.awake(t)
            // What is due now waits for a look at the mailbox or for the permission, and no clock helps with that.
            return t > now && (n.end.map { t < $0 } ?? true) ? t : nil
        }.min()
    }

    /// One notice of a later day.
    struct Planned: Equatable, Sendable { let at: Moment, nudges: [Nudge], lines: [String], things: [MorningBell.Line], moves: Bool }
    /// The notices from now on, if nothing changes, at most `most`. iOS shows them without Caboose, so each is made with the words of its day. `folder` is its name.
    func ahead(_ most: Int, folder: String = "") -> [Planned] {
        var out: [Planned] = [], told = told, at = now
        // A day can also have nothing left to say.
        for _ in 0..<most * 2 where out.count < most {
            guard let t = FolderRemind(s, told, seen: seen, now: at, cards: cards, journey: journey, trips: trips).next else { break }
            let r = FolderRemind(s, told, seen: seen, now: t, cards: cards, journey: journey, trips: trips), l = r.notice
            at = t
            // A second notice of a day would take the place of the first, so what cannot wait is said when Caboose looks.
            if l.isEmpty || told.day == t.day.iso && !l.contains(where: \.evening) { continue }
            out.append(Planned(at: t, nudges: l, lines: r.lines(l), things: r.alone(l, folder), moves: l.contains(where: r.canMove)))
            told.say(l.map(\.key), t.day); told.day = t.day.iso
        }
        return out
    }

    // MARK: What is worth a notice

    private struct Stage { let name: String, at: Moment, end: Moment? }
    /// `stages` as reminders. One that was moved comes on that day, and what lay before it is over.
    private func nudges(_ kind: Nudge.Kind, _ about: String, _ e: FolderEntry?, _ stages: [Stage], then: (Day) -> Stage = { Stage(name: $0.iso, at: Moment($0, Self.morning), end: nil) }) -> [Nudge] {
        let d = told.moved[about].flatMap { Day($0) }
        let l = told.inEvening(about, now.day) ? [Stage(name: now.day.iso + Nudge.atEvening, at: Moment(now.day, MorningNotice.evening), end: Moment(now.day.plus(days: 1), 0))] + stages.filter { $0.at.day > now.day }
            : d.map { d in [then(d)] + stages.filter { $0.at.day > d } } ?? stages
        return l.map { x in
            let key = "\(about):\(x.name)"
            return Nudge(kind: kind, about: about, key: key, at: x.at, end: x.end, entry: e, told: told.said[key] != nil, question: e.map { e in s.askedBills.contains { $0.id == e.id } } ?? false)
        }
    }

    private var turn: [Nudge] {
        let collected = s.collectedBills
        return (s.openSteps + s.askedBills).flatMap { e -> [Nudge] in
            guard let by = FolderCheck.date(e.due), !cards.contains(Self.day(.step, by.iso)) else { return [] }
            // A bill is said 3 days ahead, on its day and once on the day after, and nothing more until a paper or the person changes it.
            // Never fire a full-sum reminder while insurer share is unstated/mismatched, when insurer pays all, or for a paid-full refund bill.
            if let raw = FolderBill.of(e) {
                let info = effectiveBill(e, raw)
                if info.unstatedShare || info.shareCurrencyMismatch || info.insurerPaysAll || info.isRefundFlow { return [] }
                return nudges(.turn, "turn:\(e.id):\(by.iso)", e, [Stage(name: Nudge.before, at: Moment(by.plus(days: -3), Self.morning), end: Moment(by, 0)), Stage(name: "last", at: Moment(by, Self.morning), end: Moment(by.plus(days: 1), 0)),
                                                                   Stage(name: "late", at: Moment(by.plus(days: 1), Self.morning), end: Moment(by.plus(days: 2), 0))])
                    .filter { $0.at.day <= by || !collected.contains(e.id) }
            }
            // A day that has passed is said only when the person moved it there.
            return nudges(.turn, "turn:\(e.id):\(by.iso)", e, [Stage(name: Nudge.before, at: Moment(by.plus(days: -1), Self.morning), end: Moment(by, 0)), Stage(name: "last", at: Moment(by, Self.morning), end: Moment(by.plus(days: 1), 0))])
        }
    }

    private var closedRanges: [HealthOrders.Closed] { HealthOrders.closed(s.notices) }

    private var medicines: [Nudge] {
        let ended = Set(told.endedMedicines)
        return s.medicines.filter { $0.sure && !$0.gone && !ended.contains($0.id) }.flatMap { e -> [Nudge] in
            let info = HealthOrders.parseInfo(e)
            guard info.stage != "collect" else { return [] }
            let plan = HealthOrders.plan(name: e.value, info: info, region: "", closed: closedRanges, trips: trips)
            guard let orderBy = plan.orderBy, let early = plan.early else { return [] }
            return nudges(
                .medicine,
                "med:\(e.id):\(orderBy.iso)",
                e,
                [
                    Stage(name: Nudge.early, at: Moment(early, Self.morning), end: Moment(orderBy, Self.morning)),
                    Stage(name: "day", at: Moment(orderBy, Self.morning), end: nil),
                ]
            )
        }
    }

    /// The time up to which nothing is waited for any more once the person needs no news, see `FolderTold.unneeded`.
    var heard: Date { (s.inside.map(\.at) + s.timeline.filter { $0.said && $0.label != FolderEntry.done }.map(\.at)).max() ?? .distantPast }

    /// The day that the others promised has passed without a word from them.
    var late: Bool { if let last { s.promisedAll.contains { e in FolderCheck.date(e.value).map { $0 < now.day && $0 > last } == true } } else { false } }

    private var silence: [Nudge] {
        guard s.next?.yours != true, let since = last else { return [] }
        let newest = FolderOwed.mails(s).last, after = told.unneeded ?? .distantPast, owed = told.owed.flatMap { $0.mail == newest?.id ? $0 : nil }
        // After "Not needed" only what came later is waited for. A wait that no entry tells of then needs the word of the decision model.
        let n = s.next.flatMap { told.unneeded == nil || ($0.entry?.at ?? (owed?.yes == true ? newest?.at : nil) ?? .distantPast) > after ? $0 : nil }
        let promises = s.promisedAll.filter { $0.at > after }
        // The mails do not tell what the person heard on the phone or put right.
        let word = (promises + [n?.entry].compactMap { $0 }).contains(where: FolderOwed.word)
        if owed?.yes == false, !word { return [] }
        let open = owed?.yes == true && owed?.from != nil && (newest?.at ?? .distantPast) > after
        guard n != nil || !promises.isEmpty || open else { return [] }
        let promised = promises.compactMap { FolderCheck.date($0.value) }
        // It may be the answer. The page shows it, and nobody can say that there is none.
        let known = FolderKey(s.mails).senders
        if s.waiting.contains(where: { !$0.failed && known.contains(FolderFit.sender($0.sender)) && s.day($0.at) > since }) { return [] }
        let dates = Array(Set(promised + (n?.by.map { [$0] } ?? [])).filter { $0 > since }).sorted()
        func one(_ promise: Day?, _ first: Day) -> [Nudge] {
            let about = "silence:\(since.iso):\(promise?.iso ?? "")"
            let said = told.said.filter { $0.key.hasPrefix("\(about):") }.values.min().flatMap { Day($0) }
            return nudges(.silence, about, nil, [Stage(name: "1", at: Moment(first, Self.morning), end: nil)] + (said.map { [Stage(name: "2", at: Moment($0.plus(days: 7), Self.morning), end: nil)] } ?? []))
        }
        return dates.isEmpty ? one(nil, max(since.plus(days: 7), n == nil && promises.isEmpty ? owed?.from.flatMap { Day($0) } ?? since : since)) : dates.flatMap { one($0, $0.plus(days: 1)) }
    }

    /// What a later mail did to a booking. The booking itself, and an appointment, speak up through `Ahead`. With one booking it is no trip, and a
    /// change of it is said all the same.
    private var bookings: (nudges: [Nudge], said: [String: String]) {
        guard let t = FolderTrip.of(s, s.zone, least: 1, doubts: false) else { return ([], [:]) }
        let came = self.came, zone = s.zone, now = self.now.date(zone)
        var said: [String: String] = [:]
        let old = t.stops.contains { came[$0.entry.mail] != nil } ? FolderTrip.of(s.without(Set(came.keys)), zone, least: 1, doubts: false) : nil
        func before(_ x: Stop) -> Stop? { let ids = Set(s.chain(x.entry).map(\.id)); return old?.stops.first { ids.contains($0.entry.id) } }
        func end(_ x: Stop) -> Moment { let m = Moment(t.begins(x), zone); return x.time == nil ? Moment(m.day.plus(days: 1), 0) : m }
        func late(_ end: Moment) -> (Day) -> Stage { { x in Stage(name: x.iso, at: max(Moment(x, Self.quietEnd), min(Moment(x, Self.morning), end.earlier(Self.ahead))), end: end) } }
        func moved(_ about: String, _ e: FolderEntry, _ end: Moment, _ words: String) -> [Nudge] {
            guard let read = came[e.mail]?.readAt else { return [] }
            said[about] = words
            return nudges(.moved, about, e, [Stage(name: "", at: Self.awake(Moment(read, zone)), end: end)], then: late(end))
        }
        let changed = t.stops.filter { came[$0.entry.mail] != nil }.flatMap { x -> [Nudge] in
            guard let o = before(x), let w = change(o, x) else { return [] }
            return moved("moved:\(x.entry.id)", x.entry, end(x), w)
        }
        let short = t.tight(now).flatMap { g -> [Nudge] in
            guard let e = [g.leaves, g.arrives].map(\.entry).filter({ came[$0.mail] != nil }).max(by: { $0.at < $1.at }) else { return [] }
            let was = old?.tight(now).first { o in o.arrives.entry.id == before(g.arrives)?.entry.id && o.leaves.entry.id == before(g.leaves)?.entry.id }
            return was?.gap == g.gap ? [] : moved("tight:\(e.id)", e, end(g.leaves), g.words)
        }
        return (changed + short, said)
    }

    // MARK: A trip folder

    /// The notices of a trip folder: a week before when something is open, and the receipts after.
    private var journeys: (nudges: [Nudge], said: [String: String]) {
        guard let j = journey, let a = j.frame.first, !j.frame.month else { return ([], [:]) }
        let b = j.frame.last ?? a, name = j.name
        var said: [String: String] = [:], out: [Nudge] = []
        let open = openWords
        if !open.isEmpty {
            let about = "trip:week:\(a.iso)"
            said[about] = "\(name) trip in a week. Still open: \(open.joined(separator: "; "))."
            out += nudges(.trip, about, nil, [Stage(name: "week", at: Moment(a.plus(days: -7), Self.morning), end: Moment(a, 0))])
        }
        if j.receipts > 0 {
            let about = "trip:after:\(b.iso)"
            said[about] = "\(j.receipts == 1 ? "1 receipt" : "\(j.receipts) receipts") from your \(name) trip to look at"
            out += nudges(.trip, about, nil, [Stage(name: "after", at: Moment(b.plus(days: 1), Self.morning), end: nil)])
        }
        return (out, said)
    }

    /// What is still open before the trip: the steps that are the person's and what the others promised.
    private var openWords: [String] {
        func by(_ v: String) -> String { FolderCheck.date(v).map { ", by \(TripFrame.short($0))" } ?? "" }
        return s.openSteps.map { MailText.header($0.words) + by($0.due) } + s.promisedAll.compactMap { e -> String? in let w = MailText.header(e.words); return w.isBlank ? nil : w + by(e.value) }
    }

    /// The mails that came in since the page was last seen, by their number.
    private var came: [Int: FolderMail] { Dictionary(s.inside.filter { $0.found != nil && $0.found != FolderMail.old && !$0.own && $0.readAt ?? .distantPast > seen ?? .distantPast }.map { ($0.id, $0) }) { a, _ in a } }

    /// What a later mail changed and the person has not seen on the page. The next thing the others do is not one of them.
    private var changes: [Nudge] {
        let came = self.came
        let step = s.next.flatMap { $0.yours ? $0.entry?.id : nil }
        // A bill in question is never the next step. One that a paper asks for again is said all the same, and else the soonest when nothing else is to do.
        let again = s.askedBills.filter { FolderBill.of($0)?.kind.isEmpty == false }
        let asked = (again.isEmpty && step == nil ? Array(s.askedBills.prefix(1)) : again).map(\.id)
        return s.timeline.filter { $0.current && !$0.said && !$0.posted }.flatMap { e -> [Nudge] in
            guard let m = came[e.mail], let read = m.readAt else { return [] }
            var day: Day?
            switch e.kind {
            case .step:
                // A bill without a day from a mail of long ago is on the page. It is no news.
                if let raw = FolderBill.of(e) {
                    let info = effectiveBill(e, raw)
                    if !isRestReminder(e), info.unstatedShare || info.shareCurrencyMismatch || info.insurerPaysAll || info.isRefundFlow { return [] }
                }
                guard e.id == step || asked.contains(e.id) || isRestReminder(e), !(FolderBill.of(e) != nil && e.due.isEmpty && Day(e.at, s.zone) < now.day.plus(days: -30)) else { return [] }
                day = FolderCheck.date(e.due)
            // Said once more is no change.
            case .deadline, .appointment:
                guard let d = FolderCheck.date(e.value), s.timeline.first(where: { $0.kind == e.kind && $0.sure && $0.at < e.at })?.value != e.value else { return [] }
                day = d
            case .money: if s.timeline.contains(where: { $0.kind == .money && $0.at < e.at && FolderCheck.amount($0.value) == FolderCheck.amount(e.value) }) { return [] }
            case .event, .number, .person, .plan, .stage, .item, .expect, .returns, .act, .invoice, .medicine, .diagnosis, .finding, .careStep, .safetyNet, .notice, .bill, .subscription, .candidate, .term, .spend, .route, .closed, .date, .like, .allergy, .next, .owe: return []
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
        n.kind != .moved || n.end.map { $0.earlier(Self.ahead) >= Moment(now.day.plus(days: 1), Self.quietEnd) } ?? true
    }
    /// The mail that ends the silence `n` is written.
    func ready(_ n: Nudge) -> Bool { told.draft?.about == n.about }
    /// The title of the follow-up ask, with the other side of the folder when it is known.
    var ask: String { Self.askTitle(s.other) }
    /// The wait under the ask, with the folder that is waiting.
    func newsLine(_ folder: String) -> String { Self.newsLine(quiet: quiet, folder: folder) }

    /// A step, a day and its change are one thing. A connection that got short is one of its own. The question about a medical bill names none, so two
    /// of them with one day are asked about once.
    private func things(_ l: [Nudge]) -> [Nudge] {
        var asked: Set<String> = []
        return (l.filter(Self.came) + l.filter { !Self.came($0) }).grouped { n in n.about.hasPrefix("tight:") ? n.about : n.entry.map { "\($0.id)" } ?? n.about }.map { $0.all[0] }
            .filter { !$0.question || asked.insert(words($0)).inserted }
    }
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
    /// What a notice says about `l`, one line for each thing.
    func lines(_ l: [Nudge]) -> [String] { things(l).map(words) }
    /// The same for a notice that stands for several things, each with the day it ends.
    func alone(_ l: [Nudge], _ folder: String) -> [MorningBell.Line] { things(l).map { .init(id: $0.about, label: words($0), place: MailText.header(folder), day: ends($0)) } }
    /// The day that `n` ends, or nil when it has none.
    func ends(_ n: Nudge) -> Day? { n.kind == .turn ? last(n.entry) : n.kind == .medicine ? n.entry.flatMap(orderBy) : nil }
    private func orderBy(_ e: FolderEntry) -> Day? { HealthOrders.plan(name: MailText.header(e.value), info: HealthOrders.parseInfo(e), region: "", closed: closedRanges, patient: s.patient, trips: trips).orderBy }

    /// A step of a medical bill, which no notice names.
    private func unnamed(_ e: FolderEntry, _ i: FolderBill.Info) -> Bool { i.section == BillSections.medical || i.lock || medical.contains(e.id) }
    private var medical: Set<Int> { kept.medical { Set(BillCases.of(s, zone: s.zone, today: now.day).filter(\.medical).flatMap { c in c.papers.map(\.step) + [c.id] }) } }
    private func restReminderCase(_ e: FolderEntry) -> BillCase? {
        guard let g = s.groups.first(where: { $0.newest.id == e.id }),
              g.isInsurerRestReminder({ item in
                  guard let entry = s.bills.first(where: { b in b.0.id == item.id })?.0 else { return false }
                  return s.paidBy(entry) != nil
              }),
              let src = g.shareSource else { return nil }
        let info = BillJoin.Group.withInsurerShare(g.newest.info, from: src.info)
        var c = BillCases.case(g.newest.id, info, paid: nil, today: now.day, open: false)
        c.senderAsksRest = BillTotals.shown(src.info.insurerRest, src.info.currency)
        if g.hasUnexpectedFee(comparedTo: src.info) { c.reminderFeeFlag = "Fee not assigned yet - check reminder" }
        c.papers = g.all.map { CasePaper(step: $0.id, mail: 0, label: "", day: nil, info: $0.info) }
        return c
    }
    private func isRestReminder(_ e: FolderEntry) -> Bool { restReminderCase(e) != nil }
    /// Effective bill info for reminders: carries stated owner share across joined reminders so notices never show the full invoice sum.
    private func effectiveBill(_ e: FolderEntry, _ i: FolderBill.Info) -> FolderBill.Info {
        guard let g = s.groups.first(where: { $0.newest.id == e.id }) else { return i }
        return g.owed
    }
    /// "Water works, 84.20 EUR, due today", or the question whether it is paid. Uses owner share only for split bills.
    private func bill(_ e: FolderEntry, _ raw: FolderBill.Info, asks: Bool) -> String {
        let i = effectiveBill(e, raw)
        let say = asks ? MorningWords.paid : MorningWords.bill
        let base = say(MailText.header(i.from), FolderBill.sum(i) ?? "", last(e), now.day, unnamed(e, i))
        if !asks, !unnamed(e, i), i.isSplitShare {
            return "\(base). \(BillsPage.splitShortLine(i))"
        }
        return base
    }
    func words(_ n: Nudge) -> String {
        let e = n.entry, what = MailText.header(e?.words ?? ""), i = e.flatMap(FolderBill.of)
        if n.question, let e, n.kind == .turn || i.flatMap(paperCame) == nil { return bill(e, i ?? FolderBill.Info(), asks: true) }
        switch n.kind {
        case .turn:
            guard let e, let by = last(e) else { return what }
            return i.map { bill(e, $0, asks: false) } ?? MorningWords.step(what, by, now.day)
        case .medicine:
            let action = HealthWords.orderAction(MailText.header(e?.value ?? ""), patient: s.patient)
            guard let by = e.flatMap(orderBy) else { return action }
            if by <= now.day { return "\(action) today" }
            if now.day.days(to: by) <= 7 { return "\(action) by \(HealthOrders.weekdayName(by))" }
            return "\(action) by \(by.full)"
        case .silence: return quiet + (ready(n) ? " A mail is ready" : "")
        case .moved, .trip: return said[n.about] ?? ""
        case .change:
            switch e?.kind {
            case .step:
                guard let e, let i else { return "Your turn: \(what)" + (last(e).map { ", by \($0.full)" } ?? "") }
                if let rc = restReminderCase(e) {
                    if unnamed(e, i) { return "A reminder came" }
                    let fee = rc.reminderFeeFlag.isEmpty ? "" : " \(rc.reminderFeeFlag)"
                    return "Sender asks for the rest: \(rc.senderAsksRest).\(fee)"
                }
                let bill = bill(e, i, asks: false)
                if let came = paperCame(i) { return unnamed(e, i) ? came : "\(bill). \(came)" }
                return bill.hasPrefix("A bill") ? "A new\(bill.dropFirst())" : "New bill: \(bill)"
            case .money: return "New amount: \(e?.value ?? "")" + (what.isBlank ? "" : ", \(what)")
            default: return "New \(e.flatMap { e in s.before(e).map { FolderState.timed($0, e) } } == true ? "time" : "date"): \(e.map(FolderState.shown) ?? "")" + (what.isBlank ? "" : ", \(what)")
            }
        }
    }
    private func last(_ e: FolderEntry?) -> Day? { e.flatMap { FolderCheck.date($0.due) } }
    /// How long nothing has come, or only that when no mail of theirs is in the folder.
    var quiet: String { since.map { "No news since \($0)." } ?? "No answer yet." }
    private var since: String? { theirs.map { $0.year == now.day.year || $0 > now.day.plus(months: -6) ? $0.short : $0.long } }

    /// Ends the ask for good, see `FolderWork.notNeeded`.
    static let notNeeded = "Not needed"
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
    private static let morning = 9 * 60
    /// Minutes before a booking after which a reminder of its change is too late.
    private static let ahead = 120
    private static let quietStart = 22 * 60, quietEnd = 7 * 60
    static func asleep(_ t: Moment) -> Bool { t.minute >= quietStart || t.minute < quietEnd }
    /// `t`, or the end of the quiet hours that it falls in.
    static func awake(_ t: Moment) -> Moment { asleep(t) ? Moment(t.minute < quietEnd ? t.day : t.day.plus(days: 1), quietEnd) : t }
}

private nonisolated extension FolderState {
    /// The folder as it was before the mails `gone` came.
    func without(_ gone: Set<Int>) -> FolderState { FolderState(mails, Self.settle(given.filter { $0.said || $0.posted || !gone.contains($0.mail) }, mails, zone: zone), zone: zone, cancels: cancels, owed: owed) }
}

private nonisolated extension Moment {
    func earlier(_ minutes: Int) -> Moment { minutes <= minute ? Moment(day, minute - minutes) : Moment(day.plus(days: -1), minute - minutes + 1_440) }
}
