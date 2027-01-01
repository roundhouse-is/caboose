import Foundation
import SwiftData

/// One page for one matter, such as a repair. The texts of its mails are copied, so it can be read without a connection and after a mail is
/// gone. Mails and entries are kept as data inside the folder, so they always go with it.
@Model final class Folder {
    /// `offer`: on a card in a chat, and nobody has said yes yet. `closed`: still there to read, but nothing is looked for and nothing is read.
    /// `removed`: deleted on its page, where it can still be undone.
    enum State: String, Codable { case offer, kept, closed, removed }
    /// The model was asked for the sentences and nothing that it wrote holds.
    static let none = " "
    static let healthKind = "health"
    /// The kind of Your bills, drawn by its recipe.
    nonisolated static let bills = "bills"
    /// A trip folder: its page is drawn from the frame of the trip.
    static let tripKind = "trip"
    /// The kind of Your people, drawn by its recipe from what the person wrote.
    nonisolated static let people = "people"
    var id = UUID()
    /// What a backup and a chat call it, where the `id` is too long. 0 until it has one, see `Store.number`.
    var code = 0
    var name = ""
    /// The name the person gave it. Empty when it goes by `name`. Later naming never writes it.
    var given = ""
    /// Empty for regular folders, "health" for Your health, "bills" for Your bills.
    var kindName = ""
    /// Its `Recipe` as text, checked when it was kept. Empty for the general folder, or a page in code. The default lets an older store open.
    var recipe = ""
    /// Unused since round 1: kept in the schema only. One lock now covers every health folder, see `AppLock`.
    var locked = false
    var stateName = State.offer.rawValue
    var created = Date.now
    /// When every mailbox was last looked at for it. One that could not be reached leaves it as it was.
    var checked = Date.now
    /// The sentences on top as the model wrote them from the entries. Empty when it has to be asked. Where it is blank the app writes them, see
    /// `FolderState.own`.
    var said = ""
    /// The newest `FolderMail.news` that the person has had on the page. Nil before the first look, when everything is new and nothing has to be
    /// pointed out.
    private(set) var seen: Date?
    /// How many mails are in it and how many of them are news, so that a list does not have to read them.
    var inside = 0
    var fresh = 0
    /// The number that the next mail or entry gets, and how often something changed.
    var next = 1
    var turns = 0
    /// The mailboxes turned on for this folder, with a comma between their numbers. Empty means none: a source is off until turned on.
    var boxes = ""
    var boxIds: Set<Int> { Set(boxes.split(separator: ",").compactMap { Int($0.trimmingCharacters(in: .whitespaces)) }) }
    func setBoxes(_ ids: Set<Int>) { boxes = ids.sorted().map(String.init).joined(separator: ",") }
    /// What the person set of a trip, and the stops of its line, as `TripData` text. Nil when nothing is set.
    var tripData: Data?
    var trip: TripData {
        get { tripData.flatMap { String(data: $0, encoding: .utf8) }.map(TripData.of) ?? TripData() }
        set { let t = newValue.text; tripData = t.isEmpty ? nil : Data(t.utf8) }
    }
    /// Its `FolderTold`, as text.
    var toldText = ""
    /// Its `bells`.
    var bellData = Data()
    @Attribute(.externalStorage) var mailData = Data()
    @Attribute(.externalStorage) var entryData = Data()
    /// Its `privates`, apart from the entries.
    var privateData = Data()

    init(name: String, at: Date) { self.name = name; created = at; checked = at }
    /// The name that is shown, sent to a model, matched and searched: the person's when there is one, else the app's.
    var shown: String { let g = given.trimmingCharacters(in: .whitespacesAndNewlines); return g.isEmpty ? name : g }
    var isHealth: Bool { kindName == Self.healthKind }
    var isBills: Bool { kindName == Self.bills }
    /// It asks only the mailboxes that were chosen for it, not all.
    var asksSome: Bool { isHealth || isBills }
    var isPeople: Bool { kindName == Self.people }
    /// Nothing goes from it to another folder or from another folder to it, and nothing tidies it.
    var apart: Bool { isHealth || isPeople }
    var state: State { get { State(rawValue: stateName) ?? .removed } set { stateName = newValue.rawValue } }

    /// What was said of its reminders, and the switch for them.
    var told: FolderTold { get { FolderTold(toldText) } set { toldText = newValue.text } }
    /// The notices that iOS was given for it, until their time is over.
    struct Bell: Codable, Equatable { let id: String, at: Date, keys: [String] }
    var bells: [Bell] {
        get { (try? JSONDecoder().decode([Bell].self, from: bellData)) ?? [] }
        set { bellData = newValue.isEmpty ? Data() : (try? JSONEncoder().encode(newValue)) ?? bellData }
    }

    /// The newest first.
    /// What the kept data holds. A folder of many hundred mails is read with these beside the main thread.
    nonisolated static func mails(_ d: Data) -> [FolderMail] { ((try? JSONDecoder().decode([FolderMail].self, from: d)) ?? []).sorted { ($0.at, $0.id) > ($1.at, $1.id) } }
    nonisolated static func entries(_ d: Data) -> [FolderEntry] { (try? JSONDecoder().decode([FolderEntry].self, from: d)) ?? [] }
    var mails: [FolderMail] {
        get { Self.mails(mailData) }
        set { mailData = (try? JSONEncoder().encode(newValue)) ?? mailData; inside = newValue.count { $0.place == .inside && !$0.isPaper }; fresh = FolderState.fresh(newValue, seen).count; turns += 1 }
    }
    var entries: [FolderEntry] {
        get { Self.entries(entryData) }
        set { entryData = (try? JSONEncoder().encode(newValue)) ?? entryData; turns += 1 }
    }
    /// Whether a bill in it asks the person to look at a sum, without reading all its entries.
    var asks: Bool { entryData.range(of: Data(#"\"check\":true"#.utf8)) != nil }
    /// Whether it may hold a bill that was made history of, see `FolderBill.turnedAway`, without reading all its entries.
    var hasEvents: Bool { entryData.range(of: Data(#""kind":"event""#.utf8)) != nil }
    /// Opens the steps that a step had replaced only for being newer, see `FolderState.misplaced`. The sentences go only when the page shows
    /// other steps or another headline after it. Gives the steps with another link, or nothing when all stays.
    func relink(_ zone: TimeZone) -> [FolderEntry] {
        let right = FolderState.misplaced(entries, mails, zone, sameTask: FolderState.answered(told.movedSame))
        link(right, zone)
        return right
    }
    private func link(_ changed: [FolderEntry], _ zone: TimeZone) {
        guard !changed.isEmpty else { return }
        let old = entries, all = mails, right = Dictionary(changed.map { ($0.id, $0) }) { a, _ in a }
        let new = old.map { right[$0.id] ?? $0 }
        func headline(_ s: FolderState) -> [String] { s.next.map { [$0.words, $0.by?.iso ?? "", "\($0.yours)"] } ?? [] }
        let before = FolderState(all, old, zone: zone), after = FolderState(all, new, zone: zone)
        entries = new
        if before.stepCards.map(\.id) != after.stepCards.map(\.id) || headline(before) != headline(after) { said = apart || isBills ? Self.none : "" }
    }
    /// The links of the steps `ids` with the answers that are kept now.
    func relink(_ ids: Set<Int>, _ zone: TimeZone) {
        let old = entries, by = Dictionary(old.map { ($0.id, $0) }) { a, _ in a }
        link(FolderState.settle(old, mails, zone: zone, sameTask: FolderState.answered(told.movedSame)).compactMap { n in
            guard ids.contains(n.id), var e = by[n.id], e.replaced != n.replaced else { return nil }
            e.replaced = n.replaced
            return e
        }, zone)
    }
    /// Puts the words and the facts of each paper onto one row that is in the folder, see `FolderPapers.handOff` and `FolderPapers.facts`. Also
    /// for a folder where an earlier version left them on a row that is out. True when something changed.
    @discardableResult func gather() -> Bool {
        let hand = FolderPapers.handOff(mails)
        if !hand.handed.isEmpty { mails = hand.rows; told = told.handed(hand.handed) }
        let facts = FolderPapers.facts(entries, hand.rows)
        if let facts { entries = facts }
        return !hand.handed.isEmpty || facts != nil
    }
    /// Brings marks and replacements in line with all entries, and takes back the sentences, which may say what no longer holds.
    func settle(_ zone: TimeZone = .current, sameTask: ((FolderEntry, FolderEntry) -> Bool?)? = nil) {
        gather()
        let ids = Set(entries.map(\.id))
        let mailIds = Set(mails.map(\.id))
        var t = told
        let pruned = t.movedSame.filter { k in
            let p = k.key.split(separator: ":", omittingEmptySubsequences: false).compactMap { Int($0) }
            return p.count == 2 && ids.contains(p[0]) && ids.contains(p[1])
        }
        let prunedAnswered = t.answeredRead.filter { k in
            let p = k.split(separator: ":", omittingEmptySubsequences: false).compactMap { Int($0) }
            return p.count == 2 && ids.contains(p[0]) && mailIds.contains(p[1])
        }
        if pruned.count != t.movedSame.count || prunedAnswered.count != t.answeredRead.count {
            t.movedSame = pruned; t.answeredRead = prunedAnswered; told = t
        }
        let known = t.movedSame
        entries = FolderState.settle(entries, mails, zone: zone, sameTask: sameTask ?? FolderState.answered(known))
        said = apart || isBills ? Self.none : ""
    }
    /// `done` is all that the card `letter` says is done now. What it said before and says no more is taken back.
    func letter(_ letter: UUID, done: [FolderEntry]) {
        func same(_ a: FolderEntry, _ b: FolderEntry) -> Bool { a.words == b.words && a.quote == b.quote }
        let all = entries, its = all.filter { $0.letter == letter }, old = its.filter { $0.label == FolderEntry.done }
        // It goes by the number that the rest of the letter has here.
        guard let place = its.first?.mail else { return }
        let gone = Set(old.filter { o in !done.contains { same($0, o) } }.map(\.id)), new = done.filter { d in !old.contains { same($0, d) } }
        if gone.isEmpty, new.isEmpty { return }
        entries = all.filter { !gone.contains($0.id) } + new.map { var e = $0; e.id = numbered(); e.mail = place; e.letter = letter; return e }
        settle()
    }
    func saw(_ news: Date) { seen = max(seen ?? news, news); fresh = FolderState.fresh(mails, seen).count }
    /// Puts back what a move changed, for Undo.
    func restoreMove(name: String, given: String, said: String, state: Folder.State, toldText: String, mails: [FolderMail], entries: [FolderEntry], next: Int, seen: Date?) {
        self.name = name; self.given = given; self.said = said; self.state = state; self.toldText = toldText
        self.mails = mails; self.entries = entries; self.next = next; self.seen = seen
    }
    func numbered() -> Int { defer { next += 1 }; return next }
}

/// A copy of one mail, or a paper with its words, which is read and checked the same way. See `FolderPapers`.
nonisolated struct FolderMail: Codable, Identifiable, Equatable, Sendable {
    /// Whether it belongs. `waits` is for the person, and `why` says the reason.
    enum Place: String, Codable { case inside = "in", waits, out }
    /// `big`, `full` and `many` are of a file of a mail that is not on the phone: too large, no room left in the folder, too many in one mail.
    /// `reading` marks a mail while the phone works on it, so a reading that ended with the app shows which mail took it down, and
    /// `unreadable` is a mail that could not be read, and nothing in the folder comes from it.
    /// `other` is a booking of a place of the trip on other days than its frame, with the question for the person ("Another trip to Selvhaven,
    /// 4 to 8 May?"). It is kept as `other:` and the question, the text of the Android app, so a backup carries it to either.
    /// `grouped` is a waiting mail hidden behind a representative row of the same sender and reason, kept as `grouped:` and the reason.
    enum Why: RawRepresentable, Codable, Hashable, Sendable {
        case failed, sender, number, two, unsure, big, full, many, reading, unreadable, other(String), grouped(String)
        static let otherPrefix = "other:"
        static let groupedPrefix = FolderFit.grouped
        private static let plain: [String: Why] = ["failed": .failed, "sender": .sender, "number": .number, "two": .two, "unsure": .unsure, "big": .big, "full": .full, "many": .many, "reading": .reading, "unreadable": .unreadable]
        init?(rawValue: String) {
            if rawValue.hasPrefix(Self.otherPrefix) { self = .other(String(rawValue.dropFirst(Self.otherPrefix.count))); return }
            if rawValue.hasPrefix(Self.groupedPrefix) { self = .grouped(String(rawValue.dropFirst(Self.groupedPrefix.count))); return }
            guard let w = Self.plain[rawValue] else { return nil }
            self = w
        }
        /// A switch, not a lookup: `==` of a type with a raw value may itself ask for it.
        var rawValue: String {
            switch self {
            case .failed: "failed"
            case .sender: "sender"
            case .number: "number"
            case .two: "two"
            case .unsure: "unsure"
            case .big: "big"
            case .full: "full"
            case .many: "many"
            case .reading: "reading"
            case .unreadable: "unreadable"
            case .other(let q): Self.otherPrefix + q
            case .grouped(let w): Self.groupedPrefix + w
            }
        }
        init(from d: Decoder) throws {
            let s = try d.singleValueContainer().decode(String.self)
            guard let w = Self(rawValue: s) else { throw DecodingError.dataCorrupted(.init(codingPath: d.codingPath, debugDescription: "Unknown reason \(s)")) }
            self = w
        }
        func encode(to e: Encoder) throws { var c = e.singleValueContainer(); try c.encode(rawValue) }
    }
    enum Fits: String, Codable { case yes, no, unsure }
    var id = 0
    /// Where it is: the number of the mailbox and its own in all mail.
    var box = 0, uid = 0
    var messageId = ""
    /// The Message-IDs that it answers.
    var refs: [String] = []
    var sender = "", name = "", subject = "", at = Date.distantPast, text = ""
    /// Of its links. No link is ever followed.
    var hosts: [String] = []
    /// The person wrote it.
    var own = false
    var newsletter = false
    /// The provider says that the sender is not who the mail names.
    var failed = false
    /// What the model said. Nil when it was not asked.
    var fits: Fits?
    /// The case or order number it is about. It stands in the mail.
    var number = ""
    var place = Place.waits, why: Why?
    /// The person decided `place`, so no rule changes it.
    var byPerson = false
    /// Its entries were made, and when. What was read before this was kept has no time.
    var read = false
    var readAt: Date?
    /// When it came in with a later look. Nil for those of the first search.
    var found: Date?
    /// The reservations in it as data for programs, see `MailData`.
    var data: String?
    /// The shape of its HTML as JSON of `MailLook`. Nil for a mail kept before it or with no HTML.
    var look: String?
    /// The title that the reading gave a paper. Nil when none or kept before it. Never its raw file name.
    var title: String?
    /// Nil for a mail. For a paper, how it came in. Then `subject` is its name and `text` its words.
    var paper: FolderPaper?
    /// The mail that the paper came with. Nil when the person put it in.
    var part: Int?
    /// The paper on the phone. Nil when there is none.
    var file: PaperFile?
    /// Of a mail, when its papers were kept. Of a paper, when its words were read.
    var filed: Date?
    /// For a paper read from a picture, who read it. Nil when it had its words already. `poor` says that the phone could not read it well.
    var reader: PaperReader?
    /// What the look of a picture decided: paper, screen, label, thing or unsure. Empty when it was not looked at or had its words already.
    private var lookKind: String?
    private var lookShows: String?
    private var lookAt: Date?
    private var lookBy: String?
    var photoKind: String { get { lookKind ?? "" } set { lookKind = newValue.isEmpty ? nil : newValue } }
    var shows: String { get { lookShows ?? "" } set { lookShows = newValue.isEmpty ? nil : newValue } }
    var lookedAt: Date? { get { lookAt } set { lookAt = newValue } }
    var photoBy: String { get { lookBy ?? "" } set { lookBy = newValue.isEmpty ? nil : newValue } }
    /// Kept as optional, so that mails stored before it read as written by a person.
    private var automatic: Bool?
    /// When the terms reader finished on this source, success or failure. Nil until it was asked.
    private var termsTime: Date?
    /// Why the terms read failed: timeout, unreadable or server. Nil when it worked or was not asked.
    private var termsProblem: String?
    /// When the reading was asked once more for a booking at a day and time from the terms.
    private var hintTime: Date?
    /// A program sent it by itself (RFC 3834): an absence, but also a notice, a booking or a bill.
    var auto: Bool { get { automatic ?? false } set { automatic = newValue ? true : nil } }
    /// A program sent it as the answer to a mail. A notice or a bill that starts a conversation names none.
    var answer: Bool { auto && refs.contains { !$0.isBlank } }
    var termsAt: Date { get { termsTime ?? .distantPast } set { termsTime = newValue.timeIntervalSince1970 > 0 ? newValue : nil } }
    var termsWhy: String { get { termsProblem ?? "" } set { termsProblem = newValue.isEmpty ? nil : newValue } }
    var hintAt: Date { get { hintTime ?? .distantPast } set { hintTime = newValue.timeIntervalSince1970 > 0 ? newValue : nil } }

    /// The Reply-To header as the mail gave it, when there was one.
    var replyTo: String?
    /// Of a paper of Your bills, the texts of the payment codes on its pages. Nil when nobody looked for them.
    var codes: [String]?

    /// The `found` of a mail of long ago that a later look brought into its folder, and of its papers.
    static let old = Date(milliseconds: -1)

    /// When the page last got something new from it. An `old` one is no news.
    var news: Date? {
        if found == Self.old { return nil }
        return switch place { case .inside: readAt; case .waits: found; case .out: nil }
    }
}

/// One thing that is known, with the sentence it comes from. Everything on the page is drawn from these. `at` is the time of its mail or
/// message, which alone decides what is newer.
nonisolated struct FolderEntry: Codable, Identifiable, Hashable, Sendable {
    /// `closed` is the word of the person that a moment of a booking is done, see `Closing`.
    enum Kind: String, Codable { case event, deadline, appointment, step, number, person, money, plan, stage, item, expect, returns, act, invoice, medicine, diagnosis, finding, careStep = "care_step", safetyNet = "safety_net", notice, bill, subscription, candidate, term, spend, route, closed, date, like, allergy, next, owe }
    /// `compare` when it does not agree with its sentence, `new` when a stranger could have asked for it, `asks` when it speaks against a decision
    /// of the person, `awaits` when read from a health paper and waiting for the person's Keep.
    enum Doubt: String, Codable { case compare, new, asks, awaits }
    /// What the person said about it: they wrote what it holds now, or they took it out. No reading changes that.
    enum Fix: String, Codable { case mine, gone }
    /// The `label` of an event with which the person did what was asked of them.
    static let done = "done"
    /// The `quote` of a `done` event whose own mail answered a step.
    static let answered = "Answered"
    /// The `label` of an event that says that somebody is away.
    static let away = "away"
    var id = 0
    var kind: Kind, label = "", words = ""
    /// A day or time as 2027-01-11 or 2027-01-11T10:30, an amount as 89.00 EUR, or the number or name itself.
    var value = ""
    /// Of a step: the person has to do it, and not the others.
    var yours = false
    /// The last day of a step.
    var due = ""
    var quote: String
    /// The id of its mail, below 0 for what came from a letter, and 0 for what the person said in the chat message `message`.
    var mail: Int
    var message: UUID?
    /// The card of that letter in a chat.
    var letter: UUID?
    var at: Date
    var doubt: Doubt?
    /// The person looked at a doubtful one and said that it is right.
    var confirmed = false
    /// The entry that holds in place of this one.
    var replaced: Int?
    var fix: Fix?
    /// When the person decided. A mail read after that is one they did not know of.
    var fixed: Date?
    /// What the mail said before the person wrote something else: the value, or the words of a kind without one.
    var was: String?
    /// Of a booking: its `Leg` as text.
    var plan: String?
    /// Of a tracking number: the carrier name.
    var who: String? = nil
    /// True when the person does this step by writing back to the sender.
    var reply: Bool? = false
    /// The choices the mail offers for a reply.
    var options: [ReplyOption]? = nil
    /// The place of an appointment or visit.
    var place: TripPlace? = nil
    /// In Your people: the number of the person that it is about. Nil for a person of the list.
    var about: Int? = nil

    /// The person added it directly from the folder page or a receipt.
    var added: Bool { mail == 0 && message == nil }
    var mine: Bool { fix == .mine }
    var gone: Bool { fix == .gone }
    /// The person said it in a chat. Then `quote` is in their own words, and it is `mine` from the start.
    var said: Bool { message != nil }
    /// It comes from a letter on paper, so no mail has it.
    var posted: Bool { mail < 0 }
    /// The page and the sentences may rest on it.
    var sure: Bool { !gone && (doubt == nil || confirmed || mine) }
    var current: Bool { sure && replaced == nil }
}

/// One choice in a mail that asks the person to pick one, with the words of the mail it comes from.
nonisolated struct ReplyOption: Codable, Equatable, Hashable, Sendable { var words = "", quote = "" }

/// Where a visit or appointment is: the name, address and town copied from the mail, and its position once found.
nonisolated struct TripPlace: Codable, Equatable, Hashable, Sendable {
    var at = "", address = "", town = ""
    var lat = 0.0, lon = 0.0
    /// For the branch of a rental that no mail placed: its opening hours, the site it was found on, and the day it was looked for.
    var hours = "", site = "", on = ""
    var empty: Bool { at.isEmpty && address.isEmpty && town.isEmpty }

    init(at: String = "", address: String = "", town: String = "", lat: Double = 0.0, lon: Double = 0.0, hours: String = "", site: String = "", on: String = "") {
        self.at = at; self.address = address; self.town = town; self.lat = lat; self.lon = lon; self.hours = hours; self.site = site; self.on = on
    }
    // Places stored before a field was added lack it, so every field may be missing.
    init(from d: Decoder) throws {
        let c = try d.container(keyedBy: CodingKeys.self)
        func s(_ k: CodingKeys) -> String { (try? c.decodeIfPresent(String.self, forKey: k)) ?? "" }
        func n(_ k: CodingKeys) -> Double { (try? c.decodeIfPresent(Double.self, forKey: k)) ?? 0 }
        self.init(at: s(.at), address: s(.address), town: s(.town), lat: n(.lat), lon: n(.lon), hours: s(.hours), site: s(.site), on: s(.on))
    }

    static func text(_ place: TripPlace?) -> String {
        guard let place, !place.empty, let data = try? JSONEncoder().encode(place) else { return "" }
        return String(decoding: data, as: UTF8.self)
    }
    static func parse(_ text: String?) -> TripPlace? {
        guard let text, !text.isEmpty, let data = text.data(using: .utf8) else { return nil }
        return try? JSONDecoder().decode(TripPlace.self, from: data)
    }
}

/// Extra fields on a paid money entry, kept inside `FolderEntry.plan`.
nonisolated struct ExpenseInfo: Codable, Equatable, Sendable {
    var day = ""
    var merchant = ""
    var paidWith = ""
    var otherAmount = ""
    var readings = 0
}

/// Receipt card stored in a chat message so any folder action (note, add, change, remove) can be undone.
nonisolated struct FolderReceipt: Codable, Equatable, Sendable {
    var folder: UUID
    var action: String
    var entries: [Int] = []
    var mails: [Int] = []
    var oldMails: [FolderMail] = []
    var oldEntries: [FolderEntry] = []
    var mailTitle = ""
    var mailMeta = ""
    var reading = false
    var undone = false
    var call = ""
    /// For an order kept through the folder tool: the order page was made, not joined.
    var created: Bool? = nil
    /// For a move made in a chat: what the move changed on both sides, so Undo puts them back.
    var move: FolderMoveReceipt? = nil
}

extension Store {
    func folder(_ id: UUID) -> Folder? { try? context.fetch(FetchDescriptor<Folder>(predicate: #Predicate { $0.id == id })).first }
    var everyFolder: [Folder] { (try? context.fetch(FetchDescriptor<Folder>(sortBy: [SortDescriptor(\.created, order: .reverse)]))) ?? [] }
    /// The open ones, the newest first.
    var folders: [Folder] { everyFolder.filter { $0.state == .kept } }
    /// Those that the person has, the open ones first.
    var shelf: [Folder] { let all = everyFolder; return all.filter { $0.state == .kept } + all.filter { $0.state == .closed } }
    /// Gives `f` a number that no other folder has. It is not the next one, so that an old chat does not lead to another folder.
    func number(_ f: Folder) {
        let taken = Set(everyFolder.filter { $0 !== f }.map(\.code))
        while f.code == 0 || taken.contains(f.code) { f.code = .random(in: 1_000...99_999) }
    }
    /// Takes away what was deleted before the app ended, and cards of the day before that nobody said yes to.
    func sweepFolders(_ now: Date = .now) {
        var candidates = Set<String>()
        for f in everyFolder {
            if f.state == .removed || f.state == .offer && now.timeIntervalSince(f.created) > 86_400 {
                candidates.formUnion(privates.hashes(of: f))
                erase(f)
            } else if f.code == 0 { number(f) }
        }
        freeExchanges()
        try? context.save()
        privates.settle()
        FolderFiles.tidy(self)
        privates.prune(candidates)
        privates.prune(before: now.milliseconds - 86_400_000)
        FolderFiles.raise(self)
    }
    /// The questions asked on the page of a folder that is gone come to Chats, as deleting a folder keeps the chats about it.
    func freeExchanges() {
        let asked = (try? context.fetch(FetchDescriptor<Chat>(predicate: #Predicate { $0.folder != nil }))) ?? []
        guard !asked.isEmpty else { return }
        let there = Set(everyFolder.map(\.id))
        // Those from private notes never come to Chats.
        for c in asked where c.person == 0 && c.folder.map({ !there.contains($0) }) == true { c.folder = nil }
        sweepPrivate()
    }
}
