import Foundation
import SwiftData

/// A model without tools. `room` is how many characters of mail one request may hold.
struct FolderModel { let room: Int, ask: (_ system: String, _ user: String) async throws -> String }

/// One message of a chat, for a folder. Only those of the person can become entries. `text` holds no file and no quoted answer.
struct ChatLine: Equatable { let id: UUID, at: Date, text: String, mine: Bool; var pasted = false }

/// What one folder was before a move, enough to put it back exactly.
nonisolated struct FolderMoveSide: Codable, Equatable {
    let name: String, given: String, said: String, state: Folder.State, toldText: String
    let mails: [FolderMail], entries: [FolderEntry], next: Int, seen: Date?
    init(_ f: Folder) {
        name = f.name; given = f.given; said = f.said; state = f.state; toldText = f.toldText
        mails = f.mails; entries = f.entries; next = f.next; seen = f.seen
    }
}


/// What two folders put together are called, and the key for a pair kept apart.
nonisolated enum FolderJoin {
    static func name(_ keep: Folder, _ other: Folder) -> String {
        let given = keep.given.isBlank ? other.given : keep.given
        if !given.isBlank { return given }
        return (other.created < keep.created ? other : keep).name
    }
    static func apartKey(_ a: Int, _ b: Int) -> String { a <= b ? "\(a):\(b)" : "\(b):\(a)" }
}


/// What a tidy changed, and what it left because a folder changed since it was read.
struct TidyReceipt {
    struct FolderSnapshot {
        let id: UUID, name: String, given: String, said: String, state: Folder.State, toldText: String
        let mails: [FolderMail], entries: [FolderEntry], next: Int, seen: Date?
        init(_ f: Folder) {
            id = f.id; name = f.name; given = f.given; said = f.said; state = f.state; toldText = f.toldText
            mails = f.mails; entries = f.entries; next = f.next; seen = f.seen
        }
    }
    let oldFolders: [FolderSnapshot], oldMails: [FolderMail], oldEntries: [FolderEntry], made: Int, skipped: Int, summary: String
    /// Rows the person kept as they are.
    var kept = 0
}

/// What a move changed on both sides, enough to put either back exactly.
nonisolated struct FolderMoveReceipt: Codable, Equatable {
    let from: UUID, to: UUID, fromName: String, toName: String
    let oldFrom: FolderMoveSide
    let oldTo: FolderMoveSide?
    let createdTo: Bool, removedTo: Bool
    /// The rows that the move took out of the old folder. Nil on a card of an older version.
    var out: Set<Int>? = nil
}

/// Finds the mails of a matter, reads them, and keeps the folder in line with what was read. What the person decides is done at once, also
/// while a mailbox or a model is asked, so every step here looks at the folder as it is now.
struct FolderWork {
    /// The mailboxes that did not answer a search of this work.
    final class Silent { var ids: Set<Int> = [] }
    let silent = Silent()
    let store: Store, mail: MailDesk, model: () async throws -> FolderModel
    var now: () -> Date = { .now }
    var zone = TimeZone.current
    /// The English name of the person's language, see `PersonLanguage`.
    var language: String
    /// Whether the owner has to do a step the reading put on the other side, by the decision model. Nil when it has no answer.
    var owner: (_ line: String, _ task: String) async -> Bool? = { _, _ in nil }
    /// Whether a mail the person sent actually completes or answers an open step, by the decision model, see `FolderRead.answeredStep`. Nil when it has no answer.
    var answered: (_ step: FolderEntry, _ mail: FolderMail) async -> Bool? = { _, _ in nil }
    /// Whether a sentence of the person's own mail asks the others for something, by the decision model, see `FolderOwed.asks`. Nil when it has no answer.
    var asks: (_ line: String) async -> Bool? = { _ in nil }
    /// Whether the others still owe the person something, by the decision model, see `FolderOwed.questions`. Nil when it has no answer.
    var owes: (_ state: JSON) async -> FolderOwed.Said? = { _ in nil }
    /// Numbers that were read before this time were not held to the person's own matter, see `numbersAgain`.
    var numbersBefore = Date.distantPast
    /// Whether a paper is one that every customer gets alike, such as general terms, by the decision model, see `FolderRead.generic`. Nil when it has no answer.
    var generic: (_ state: JSON) async -> Bool? = { _ in nil }
    /// Whether a number is about the person's own matter, by the decision model, see `FolderRead.personal`. Nil when it has no answer.
    var personal: (_ state: JSON) async -> Bool? = { _ in nil }
    /// Whether a sentence of the person asks the assistant to do something rather than say what goes on, by the decision model. Nil when it has no answer.
    var request: (_ line: String) async -> Bool? = { _ in nil }
    /// Whether a mail entry asks an assistant to act or is from an advert, by the decision model, see `FolderRead.reviewed`. Nil when it has no answer.
    var mailCheck: (_ mail: FolderMail, _ entry: FolderEntry) async -> Bool? = { _, _ in nil }
    /// Whether two words for a step ask for the same thing, by the decision model. Nil when it has no answer.
    var same: (_ before: String, _ now: String) async -> Bool? = { _, _ in nil }
    /// Whether a later appointment or deadline is the same one moved, by the decision model. Nil when it has no answer.
    var moved: (_ a: FolderEntry, _ b: FolderEntry) async -> Bool? = { _, _ in nil }
    /// The chances that the decision model gives the sections of a bill, by key. Nil when it has no answer: the reading rules decide then.
    /// Optional hook to run automatic local-first + bare-name merchant resolution after `sectionBills` (#467).
    var resolveMerchants: ((UUID) async -> Void)? = nil
    var section: (_ facts: BillSections.Facts) async -> [String: Double]? = { _ in nil }
    /// Whether the words of a paper say what a question of `BillSide.proof` asks, by the decision model. False when it has no answer.
    var proven: (_ question: String, _ words: String) async -> Bool = { _, _ in false }
    /// The chances that the decision model gives whom a bill is owed to: `paid_to` or a line on top of the paper. Nil when it has no answer.
    var creditor: (_ facts: BillSections.Facts) async -> [String: Double]? = { _ in nil }
    /// The chances that a paper of Your bills follows one of the open cases, by `BillJoin.question`, or nil when the model gave none.
    var follows: (_ cases: [BillJoin.Group], _ info: FolderBill.Info) async -> [String: Double]? = { _, _ in nil }
    /// The chances that a mail belongs in Your bills as a bill, a payment confirmation, or neither. Nil when the model gave none.
    var billMail: (_ facts: BillMail.MailFacts) async -> [String: Double]? = { _ in nil }
    /// The chance of each sender that bills or payment notes come from there, nil for one without a readable answer, or nil when nobody answered. Without a judge every sender may have sent some.
    var billSenders: (_ facts: [BillMail.SenderFacts]) async -> [Double?]? = { l in l.map { _ in nil } }
    /// Between two steps of a look through a whole span, see `MailSpan`.
    var pause: () async throws -> Void = { try await Task.sleep(for: .milliseconds(MailSpan.pauseMs)) }
    /// Whether this iPhone has a network.
    var network: () -> Bool = { true }
    /// The chances of each ticket that a mail may cancel, see `TicketCancel.question`. Nil when the model gave none.
    var cancelled: (_ ask: TicketCancel.Ask, _ text: String) async -> [String: Double]? = { _, _ in nil }
    /// How sure the decision model is that a number of the kind other is needed on the day of its booking, see `TripNumbers.need`. Nil when it has no answer.
    var needed: (_ state: JSON) async -> Double? = { _ in nil }
    /// How the server reads the picture of a page, or nil when it has no model that can or nobody is set up: then the phone reads.
    var see: (() async -> (@Sendable (Data) async -> String?)?)?
    var look: (() async -> (@Sendable (Data) async -> PhotoLook.Outcome?)?)?
    /// False while the server or its seeing model is away, so no old picture is marked or rested by that.
    var lookReady: (() async -> Bool)?
    var pictureDocument: (_ words: String) async -> Bool? = { _ in nil }
    /// Whether a candidate mail is a cost of this trip, by the decision model. Nil when it has no answer.
    var receipt: (_ question: Question, _ state: JSON) async -> Bool? = { _, _ in nil }
    /// Whether the geocoder knows a word as a town, region or country. False when it cannot tell.
    var isPlace: (String) async -> Bool = { _ in false }
    /// How sure the decision model is that a line is about travel. Nil when there is no model.
    var travel: (String) async -> Double? = { _ in nil }
    /// Whether a paper that names no agreement belongs to one candidate of the same kind and sender, by the decision model. Nil when it has no answer.
    var links: (TermFact, [String]) async -> Bool? = { _, _ in nil }
    /// Whether a line says what to bring or to do before leaving, by the decision model. Nil when it has no answer, and then the line stays.
    var brings: (_ line: String) async -> Bool? = { _ in nil }
    /// Whether two bring lines of one booking ask for the same thing, by the decision model. Nil when it has no answer.
    var sameBring: (_ first: String, _ second: String) async -> Bool? = { _, _ in nil }
    /// Whether a mail belongs to a folder, by the decision model. Nil when it has no answer.
    var belongs: (_ question: Question, _ state: JSON) async -> Bool? = { _, _ in nil }
    /// Whether a mail could be about a folder at all, by the decision model or a word of the chat model. Nil when there is no answer.
    var could: (_ question: Question, _ state: JSON) async -> Bool? = { _, _ in nil }
    /// Whether two folders or two groups are one matter, by the decision model. Nil when it has no answer.
    var sameMatter: (_ question: Question, _ state: JSON) async -> Bool? = { _, _ in nil }
    /// True when a question to the decision model could not reach the server.
    var serverUnreachable: () -> Bool = { false }

    static let snippet = 500
    private static let terms = 4, perTerm = 20, perLook = 50, most = 40
    /// Of all mails with one number of a matter, the newest so many.
    private static let perNumber = 200
    /// So many days the mails of any age are looked for, when a mailbox does not answer.
    static let backTries = 3
    /// How much of a mail says what it is about, and how many days before it the other mails of its sender are looked for.
    private static let start = 4_000, back = 180
    private static let chatLine = 1_500, saidMost = 60
    static let reply = Finder(#"(?i)^(?:(?:re|fwd?|aw|wg|sv|vs|tr|rv|ref|odp|r|i)\s*(?:\[\d+\])?:\s*)+"#)
    /// Seconds until a mailbox is looked at again.
    static let pause = 300.0

    /// Goes over long texts beside the screen.
    @concurrent nonisolated private static func beside<T: Sendable>(_ f: @Sendable () -> T) async -> T { f() }

    // MARK: Finding

    nonisolated static func row(_ b: Mailbox, _ m: Mail) -> FolderMail {
        let check = m.parsed.header("authentication-results"), refs = m.parsed.header("references") + " " + m.parsed.header("in-reply-to")
        var out = FolderMail()
        // A forward keeps who sent it as sender, with the original sender retained inside the forwarded header block.
        let j = Forwarded.judge(sender: m.from, name: MailText.header(m.name), subject: MailText.header(m.subject), at: m.date ?? .distantPast, text: m.parsed.text, relayed: m.relayed(to: b))
        // A number of a folder is one of all mail or the inbox, so a mail of the sent folder has none, like a reply that this app sent.
        out.box = b.id; out.uid = m.sent ? 0 : m.uid; out.messageId = m.id; out.refs = refs.split(whereSeparator: \.isWhitespace).map(String.init).grouped { $0 }.map(\.key)
        out.sender = j.sender; out.name = j.name; out.subject = j.subject; out.at = j.at
        out.text = MailText.clean(m.parsed.text); out.hosts = hosts(m); out.data = m.parsed.data.isEmpty ? nil : m.parsed.data; out.look = m.parsed.look.isEmpty ? nil : m.parsed.look
        out.replyTo = m.parsed.header("reply-to").isBlank ? nil : MailText.header(m.parsed.header("reply-to"))
        // A sent mail was never checked. One that came in with the person's own address is like any other.
        out.own = m.from.lowercased() == b.address.lowercased() && check.isBlank
        out.newsletter = !m.parsed.header("list-id").isBlank || !m.parsed.header("list-unsubscribe").isBlank
        out.failed = FolderFit.failed(check)
        out.auto = Conversations.auto(m.parsed.header)
        return out
    }
    nonisolated private static func hosts(_ m: Mail) -> [String] { Array(m.parsed.links.compactMap { URLComponents(string: $0)?.host }.grouped { $0 }.map(\.key).prefix(40)) }

    /// What the mailboxes have for `criteria`, why some of them could not say, and whether one of them has `more` than was asked for.
    private func search(_ criteria: [String], _ most: Int = FolderWork.perTerm, _ reach: Reach = Reach()) async throws -> (mails: [FolderMail], missed: [String], more: Bool) {
        let (found, missed, more) = try await mail.look(criteria, most, only: reach.boxes) { silent.ids.formUnion($0) }
        return (await Self.beside { found.map { Self.row($0.0, $0.1) } }, missed, more)
    }
    nonisolated private static func same(_ l: [FolderMail]) -> [FolderMail] { l.grouped(by: FolderFit.same).map { $0.all[0] } }
    /// Everything with the numbers of `key`, from the day `since` on.
    private static func numbers(_ key: FolderKey, since: String) throws -> [String] { try key.numbers.map { try ImapSearch.build(text: $0, after: since) } }
    /// What the senders of `key` and the person wrote to each other after the day `since`.
    private static func senders(_ key: FolderKey, since: String) throws -> [String] { try key.written.flatMap { try ImapSearch.forSender($0, after: since) } }

    /// `l` with what the model says about each. `mails` and `entries` are what the folder has. A mail with no words is not shown to it and stays unsure.
    /// A no would take a mail away that `others` or its number speak for, so there it needs a second opinion.
    private func sort(_ name: String, _ l: [FolderMail], _ others: [FolderKey], in f: Folder? = nil, has mails: [FolderMail] = []) async throws -> [FolderMail] {
        let has = FolderRead.has(mails)
        let asks = l.filter { !$0.own && !$0.failed && !FolderFit.wordless($0) }, shown = Set(asks.map { [$0.box, $0.uid] })
        func unsure(_ m: FolderMail) -> FolderMail { var m = m; m.fits = .unsure; return m }
        var out = l.filter { !shown.contains([$0.box, $0.uid]) }.map { $0.own || $0.failed ? $0 : unsure($0) }
        guard !asks.isEmpty else { return out }
        let m = try await model()
        // The start of a mail says what it is about. All senders share a request here: what it says is only a proposal to the rules.
        let per = min(max((m.room - has.count) / (Self.snippet + FolderRead.frame), 1), 30)
        for start in stride(from: 0, to: asks.count, by: per) {
            let pieces = asks[start..<min(start + per, asks.count)].map { FolderRead.Piece(mail: $0, text: String(FolderRead.fresh($0.text).prefix(Self.snippet))) }
            let input = FolderRead.input(name, pieces, zone: zone, known: has)
            var said = FolderRead.sorted(try await m.ask(FolderRead.sort, input), pieces)
            if said == nil { said = FolderRead.sorted(try await m.ask(FolderRead.sort, input), pieces) }
            out += said ?? pieces.map { unsure($0.mail) }
        }
        let here = FolderKey(mails), at = TidyFolder(folder: f ?? Folder(name: name, at: now()), mails: mails, entries: f?.entries ?? [])
        for i in out.indices where out[i].fits == .no && FolderFit.doubt(out[i], here, others) {
            // With no text, such as a scan, a no is not enough.
            if FolderRead.fresh(out[i].text).isBlank { out[i].fits = .unsure } else if await could(FolderRead.could, FolderTidy.belongsState(at, out[i])) != false { out[i].fits = .unsure }
        }
        return out
    }
    private func others(but id: UUID? = nil) -> [FolderKey] { store.folders.filter { $0.id != id }.map { FolderKey.other($0.mails, matter: !$0.isBills && !$0.isHealth && !$0.isPeople && store.shopPage(for: $0.id) == nil) } }

    /// Where the guided start looks: the mailboxes `boxes`, all when nil, mails from `since` on, as 2026-09-15. `kept` keeps the folder at once,
    /// since the person asked for it, also when nothing was found.
    struct Reach { var boxes: Set<Int>?, since = "", kept = false }

    /// Searches the mailboxes and keeps what it found as an offer, with what the person said about it in `chat`. Nil when there is nothing.
    func find(_ name: String, _ words: [String], chat: [ChatLine] = [], reach: Reach = Reach(), _ progress: (String) -> Void = { _ in }) async throws -> Folder? {
        progress("Searching your mail")
        let said = words.map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }.filter { $0.count > 1 }.grouped { $0.lowercased() }.map { $0.all[0] }
        let terms = said.isEmpty ? [name] : Array(said.prefix(Self.terms))
        let first = Self.same(try await search(terms.map { try ImapSearch.build(text: $0, after: reach.since) }, Self.perTerm, reach).mails).sorted { $0.at > $1.at }.prefix(Self.most)
        guard !first.isEmpty else { return try await offer(name, [], chat, kept: reach.kept) }
        progress(first.count == 1 ? "Looking at 1 mail" : "Looking at \(first.count) mails")
        let others = others()
        var all = try await sort(name, Array(first), others)
        guard let start = FolderFit.start(all) else {
            for i in all.indices { all[i].place = .waits; all[i].why = .unsure }
            return try await offer(name, all.filter { !FolderFit.stray($0, nil) }, chat, kept: reach.kept)
        }
        let back: FolderTold?
        (all, back) = try await around(name, all, start, others, reach) { max($0.plus(days: -7).iso, reach.since) }
        return try await offer(name, FolderFit.settle(all, start, others).filter { !FolderFit.stray($0, start) }, chat, kept: reach.kept, back: back)
    }
    /// A folder for what the person wrote in one `line`, such as "my laptop repair", found with `reach`. The model names it and its search words,
    /// as for a chat.
    func begin(_ line: String, _ reach: Reach, trip: Bool = false, setup: TripData = TripData(), _ progress: (String) -> Void = { _ in }) async throws -> Folder {
        progress("Reading what you wrote")
        let words = String(line.trimmingCharacters(in: .whitespacesAndNewlines).prefix(Self.chatLine))
        let input = MailText.wrap(id: "line", from: "The person", subject: "", date: "", body: "Person: Keep track of \(words)")
        let m = try await model()
        var raw = try await m.ask(FolderRead.matterAsk(language), input)
        var got = FolderRead.matter(raw)
        if got == nil { raw = try await m.ask(FolderRead.matterAsk(language), input); got = FolderRead.matter(raw) }
        let name = Self.capital(got.map(\.name).flatMap { $0.isBlank ? nil : $0 } ?? words), terms = got?.search ?? []
        let since = now()
        let f = reach.boxes?.isEmpty == true ? empty(name) : try await find(name, terms.isEmpty ? [words] : terms, reach: Reach(boxes: reach.boxes, since: reach.since, kept: true), progress) ?? empty(name)
        // What the person typed is the title. The model's name only stays behind it, for Use Caboose's name.
        if f.given.isBlank, f.created >= since, case let given = FolderName.givenFor(Self.capital(words), f), !given.isEmpty { f.given = given; save() }
        await kind(f, words, said: FolderRead.place(raw), tapped: trip, setup: setup)
        // A trip is searched over the span of its frame at once, not at the next look.
        if f.kindName == Folder.tripKind { progress("Looking around the trip"); _ = try? await look(f.id) }
        return f
    }

    /// Rules 1 and 2 of `TripKind`, from the line: a trip folder keeps the place of its line as a stop. `setup` is what the person set on the
    /// steps of a new trip: the place of Where to? and the calendar switch.
    func kind(_ f: Folder, _ line: String, said: String, tapped: Bool, setup: TripData = TripData()) async {
        let data = f.trip
        let place = await TripKind.place(line, said: said, found: isPlace)
        let travel = place != nil && !tapped && f.kindName.isEmpty ? await travel(line) : nil
        let kind = TripKind.of(kind: f.kindName, tapped: tapped, not: data.not, line: line, place: place, travel: travel, held: 0, today: Day(now(), zone))
        if kind != f.kindName { f.kindName = kind }
        if kind == Folder.tripKind {
            var next = data
            next.not = false; next.calendar = data.calendar || setup.calendar
            let towns = (place.map { [TripStated(place: $0, source: TripStated.line)] } ?? []) + setup.stops
            for t in towns where !next.stops.contains(where: { TripFrame.same($0.place, t.place) }) {
                next.stops.append(t); if !next.seen.contains(t.place) { next.seen.append(t.place) }
            }
            if next != data { f.trip = next }
        }
        save()
    }

    /// Rule 3 of `TripKind`: a folder with two bookings that hold is a trip from that reading on, unless the person said Not a trip.
    func trips(_ folders: [Folder]) {
        var changed = false
        for f in folders where f.kindName.isEmpty && f.state == .kept && !f.trip.not {
            guard let trip = FolderTrip.of(FolderState(f.mails, f.entries, zone: zone), zone, doubts: false), !trip.ownDays else { continue }
            // A journey that was over when the old mails came in is not what the folder is about, and as a trip it would close by itself.
            if let back = Day(f.told.backOn), !trip.stops.contains(where: { ($0.endDay ?? $0.day) >= back }) { continue }
            f.kindName = Folder.tripKind; changed = true
        }
        if changed { save() }
    }

    /// Not a trip, or This is a trip, from the menu. Gives back the kind and data before, for Undo.
    @discardableResult func setTrip(_ f: Folder, on: Bool) -> (kind: String, trip: TripData) {
        let old = (f.kindName, f.trip)
        var data = f.trip; data.not = !on
        f.kindName = on ? Folder.tripKind : ""; f.trip = data
        save()
        return old
    }
    /// A kept folder named `name` with nothing in it yet.
    func empty(_ name: String = "New folder") -> Folder {
        let f = Folder(name: name.isBlank ? "New folder" : name.trimmingCharacters(in: .whitespacesAndNewlines), at: now())
        f.checked = Date(milliseconds: 0)
        f.state = .kept
        store.context.insert(f)
        store.number(f)
        save()
        return f
    }
    /// A kept health folder with no mail search and no sentences on top. When `patient` is non-empty, always creates a new folder for that person.
    @discardableResult func startHealth(patient: String = "") -> Folder {
        let clean = patient.trimmingCharacters(in: .whitespacesAndNewlines)
        if clean.isEmpty {
            let kept = store.folders.filter(\.isHealth)
            if let existing = kept.first(where: { $0.name == HealthWords.yourHealth }) ?? kept.first { return existing }
            let f = Folder(name: HealthWords.yourHealth, at: now())
            f.kindName = Folder.healthKind
            f.state = .kept
            f.said = Folder.none
            // The packing list of a trip goes by the numbers of the medicines. Those of a folder that was deleted never come again.
            let known = store.everyFolder.flatMap { let p = $0.trip.pack; return Array(p.ticks.keys) + p.out }.filter { $0.hasPrefix(Packing.med) }.compactMap { Int($0.dropFirst(Packing.med.count)) }
            f.next = (known.max() ?? 0) + 1
            store.context.insert(f)
            store.number(f)
            save()
            return f
        }
        let t = now()
        let f = Folder(name: HealthWords.someoneHealth(clean), at: t)
        f.kindName = Folder.healthKind
        f.state = .kept
        f.said = Folder.none
        f.entries = [FolderEntry(id: f.numbered(), kind: .person, label: "patient", words: "", value: clean, quote: "Added by you", mail: 0, at: t, confirmed: true, fix: .mine, fixed: t)]
        store.context.insert(f)
        store.number(f)
        save()
        return f
    }
    /// Your bills, made once: kept, with its recipe and the mailboxes the person turned on (empty by default).
    @discardableResult func startBills(boxes: Set<Int> = [], since: String = "") -> Folder {
        if let existing = store.folders.first(where: \.isBills) { return existing }
        let f = Folder(name: FolderBill.yours, at: now())
        f.kindName = Folder.bills
        f.recipe = Recipes.builtin(Folder.bills).map(Recipes.text) ?? ""
        f.state = .kept
        f.said = Folder.none
        if !boxes.isEmpty { f.setBoxes(boxes) }
        if !since.isEmpty { var t = f.told; t.billsSince = since; f.told = t }
        store.context.insert(f)
        store.number(f)
        save()
        return f
    }
    static func capital(_ s: String) -> String { s.prefix(1).uppercased() + s.dropFirst() }
    enum PutStatus { case added, already, movedFromWaits }
    struct AddMailResult {
        let status: PutStatus
        let mail: FolderMail
        var oldMail: FolderMail?
        var threadMails: [FolderMail] = []
    }

    /// Promotes the oldest untouched grouped sibling when a waiting representative leaves with no other visible row for its group.
    private static func promoteGrouped(in mails: inout [FolderMail], leaving: Set<FolderFit.WaitingGroup>) {
        for g in leaving {
            if mails.contains(where: { !$0.isPaper && $0.place == .waits && $0.why == g.why && FolderFit.sender($0.sender) == g.sender }) { continue }
            if let idx = mails.indices
                .filter({ FolderFit.isGroupedSibling(mails[$0], sender: g.sender, why: g.why) })
                .min(by: { (mails[$0].at, mails[$0].id) < (mails[$1].at, mails[$1].id) }) {
                mails[idx].place = .waits
                mails[idx].why = g.why
            }
        }
    }

    /// Puts the mail `m` of the mailbox `box` into the folder `f` by the person's word. False when it was in it already.
    func put(_ f: Folder, _ box: Mailbox, _ m: Mail) -> Bool {
        if f.isPeople { return false }
        let r = Self.row(box, m), all = f.mails
        if let had = all.first(where: { !$0.isPaper && !$0.messageId.isEmpty && $0.messageId == r.messageId }) {
            if had.place == .inside { return false }
            var next = all.map { o in var o = o; if o.id == had.id { o.place = .inside; o.why = nil; o.byPerson = true }; return o }
            if let g = FolderFit.waitingGroup(had) { Self.promoteGrouped(in: &next, leaving: [g]) }
            f.mails = next
        } else {
            var n = r
            n.id = f.numbered(); n.place = .inside; n.byPerson = true; n.fits = .yes; n.found = now()
            f.mails = all + [n]
        }
        settle(f)
        return true
    }

    /// Puts the mail `m` of `box` into folder `f` by the person's word, bringing earlier mails in the same thread and moving waiting mails in.
    func addMail(_ f: Folder, _ box: Mailbox, _ m: Mail) async throws -> AddMailResult {
        if f.isPeople { throw ToolFault(People.only) }
        let r = Self.row(box, m)
        let refs = Array(r.refs.prefix(10))
        var earlier: [FolderMail] = []
        if !refs.isEmpty {
            let criteria = refs.map { ImapSearch.byId($0) }
            if let (found, _, _) = try? await mail.look(criteria, 1, only: Set([box.id])) {
                earlier = found.map { Self.row($0.0, $0.1) }.filter { $0.at <= r.at && $0.messageId != r.messageId }
            }
        }
        var all = f.mails
        let same = all.first { !$0.isPaper && ((!$0.messageId.isEmpty && $0.messageId == r.messageId) || ($0.box == r.box && $0.uid != 0 && $0.uid == r.uid)) }
        // Your bills keeps a mail that it left out without its words, so the mail takes the place of that row.
        if let s = same, s.place == .out, s.sender.isEmpty, s.text.isEmpty { all.removeAll { $0.id == s.id } }
        else if let had = same {
            if had.place == .inside { return AddMailResult(status: .already, mail: had) }
            var moved = had
            moved.place = .inside; moved.why = nil; moved.byPerson = true; moved.found = now()
            var next = all.map { $0.id == had.id ? moved : $0 }
            // If a waiting representative leaves via manual add, promote one grouped sibling so it is never orphaned.
            if let g = FolderFit.waitingGroup(had) { Self.promoteGrouped(in: &next, leaving: [g]) }
            f.mails = next
            if had.read { settle(f) } else { save() }
            return AddMailResult(status: .movedFromWaits, mail: moved, oldMail: had)
        }
        var existing = Set(all.map(FolderFit.same))
        var addedThread: [FolderMail] = []
        let ts = now()
        for t in earlier where existing.insert(FolderFit.same(t)).inserted {
            var item = t
            item.id = f.numbered(); item.place = .inside; item.byPerson = true; item.fits = .yes; item.found = ts
            addedThread.append(item)
        }
        var main = r
        main.id = f.numbered(); main.place = .inside; main.byPerson = true; main.fits = .yes; main.found = ts
        f.mails = all + addedThread + [main]
        save()
        return AddMailResult(status: .added, mail: main, threadMails: addedThread)
    }

    /// Undoes an `addMail` or paper add by restoring moved mails and removing newly inserted mails/papers and their entries.
    func unadd(_ f: Folder, mailIds: [Int], oldMails: [FolderMail], entryIds: [Int]) {
        let oldById = Dictionary(oldMails.map { ($0.id, $0) }) { a, _ in a }
        let restoredIds = Set(oldMails.map(\.id))
        let restoredGroups = Set(oldMails.compactMap(FolderFit.waitingGroup))
        let isShopping = store.shopPage(for: f.id)?.isShopping == true
        let dropMailIds = Set(mailIds.filter { !restoredIds.contains($0) }).union(f.mails.filter { m in m.part.map { mailIds.contains($0) && !restoredIds.contains($0) } == true }.map(\.id))
        let dropEntryIds = Set(entryIds).union(f.entries.filter { dropMailIds.contains($0.mail) }.map(\.id))
        f.mails = f.mails.compactMap { m in
            if let old = oldById[m.id] { return old }
            if dropMailIds.contains(m.id) { return nil }
            // Only shopping folders collapse waiting mails into grouped:, so regular folders keep separate waiting rows intact.
            if isShopping, !restoredGroups.isEmpty, !m.byPerson,
               let g = FolderFit.waitingGroup(m), restoredGroups.contains(g) {
                var demoted = m
                demoted.place = .out
                demoted.why = .grouped(g.why.rawValue)
                return demoted
            }
            return m
        }
        if !dropEntryIds.isEmpty { f.entries.removeAll { dropEntryIds.contains($0.id) } }
        settle(f)
    }
    /// The mails that tools of a chat named by `ids`, numbered from 1, by those ids. For the line that offers a folder, see `FolderOffer`.
    func rows(_ ids: [String]) async throws -> [(id: String, mail: FolderMail)] {
        let got = try await mail.listed(ids)
        return await Self.beside { got.enumerated().map { i, x in var m = Self.row(x.box, x.mail); m.id = i + 1; return (x.id, m) } }
    }
    /// The same for a mail that the person has before them. It is sure to belong, unless the provider says that it is forged.
    func from(_ box: Mailbox, _ m: Mail, _ progress: (String) -> Void = { _ in }) async throws -> Folder? {
        progress("Reading the mail")
        var seed = await Self.beside { Self.row(box, m) }
        seed.fits = .yes
        let sender = seed.name.isBlank ? seed.sender : seed.name, short = String(Self.reply.replacing(seed.subject) { _ in "" }.trimmingCharacters(in: .whitespaces).prefix(60))
        let bare = short.isEmpty ? sender : short
        // A mail whose sender check failed is not shown to the model for this.
        if seed.failed { seed.place = .waits; seed.why = .failed; return try await offer(bare, [seed], []) }
        var name = bare
        let m = try await model(), piece = FolderRead.Piece(mail: seed, text: String(FolderRead.fresh(seed.text).prefix(min(m.room, Self.start)))), input = FolderRead.input(bare, [piece], zone: zone)
        var got = FolderRead.named(try await m.ask(FolderRead.nameAsk(language), input), seed)
        if got == nil { got = FolderRead.named(try await m.ask(FolderRead.nameAsk(language), input), seed) }
        if let got { name = got.name.isBlank ? bare : got.name; seed.number = got.number }
        progress("Looking for mails that belong to it")
        seed.place = .inside; seed.byPerson = true
        let start = FolderKey([seed]), others = others(), back = Day(seed.at, zone).plus(days: -Self.back)
        let (all, told) = try await around(name, [seed], start, others) { min(back, $0.plus(days: -7)).iso }
        // The yes is that of the button on the card, like for every other mail on it.
        return try await offer(name, FolderFit.settle(all, start, others).filter { !FolderFit.stray($0, start) }.map { m in var m = m; m.byPerson = false; return m }, [], back: told)
    }
    /// The same for the matter that a chat is about. Nil when it is about none, or when nothing was found and the person said nothing about it.
    func from(_ chat: [ChatLine], _ progress: (String) -> Void = { _ in }) async throws -> Folder? {
        progress("Reading this chat")
        let m = try await model()
        var left = m.room, lines: [String] = []
        for l in chat.reversed() {
            let line = (l.mine ? "Person: " : "Assistant: ") + l.text.trimmingCharacters(in: .whitespacesAndNewlines).prefix(Self.chatLine)
            left -= line.count + 1
            if left <= 0 { break }
            lines.append(line)
        }
        let input = MailText.wrap(id: "chat", from: "A chat", subject: "", date: "", body: lines.reversed().joined(separator: "\n"))
        var got = FolderRead.matter(try await m.ask(FolderRead.matterAsk(language), input))
        if got == nil { got = FolderRead.matter(try await m.ask(FolderRead.matterAsk(language), input)) }
        guard let got, !got.name.isBlank else { return nil }
        return try await find(got.name, got.search, chat: chat, progress)
    }
    /// `all` with the other mails of the matter. The numbers first: they say how far back it goes, and its senders are asked for from the day
    /// that `since` makes of its oldest mail. With it, what the folder keeps of that, or nil when a later look has to do it.
    private func around(_ name: String, _ all: [FolderMail], _ start: FolderKey, _ others: [FolderKey], _ reach: Reach = Reach(), since: (Day) -> String) async throws -> (mails: [FolderMail], told: FolderTold?) {
        var all = all, told: FolderTold?
        if !start.numbers.isEmpty {
            let far = start.numbers.allSatisfy(FolderFit.far), got = try await numbered(start.numbers, far ? Self.perNumber : Self.perTerm, reach)
            all = try await wider(name, all, start, others, got.mails)
            if far, got.missed.isEmpty { var t = FolderTold(); t.backTries = Self.backTries; t.backMore = got.more; told = t }
        }
        let oldest = FolderFit.settle(all, start, others).filter { $0.fits == .yes || $0.place == .inside }.map(\.at).min() ?? now()
        let wide = try Self.senders(start, since: since(Day(oldest, zone)))
        return (wide.isEmpty ? all : try await wider(name, all, start, others, search(wide, Self.perLook, reach).mails), told)
    }
    /// The mails of any age with one of `numbers`, up to `most` for each. A server also gives those where it is a part of a longer one.
    private func numbered(_ numbers: Set<String>, _ most: Int, _ reach: Reach) async throws -> (mails: [FolderMail], missed: [String], more: Bool) {
        var got = try await search(numbers.map { try ImapSearch.build(text: $0) }, most, reach)
        got.mails = got.mails.filter { m in numbers.contains { FolderFit.has(m, $0) } }
        return got
    }
    /// The `numbered` mails for a folder from before the first search went back to the oldest one. It is the heavy search, so it is asked for once a
    /// day at most and not for ever, and when it fails the new mails come all the same. Nil when it is done or not its day.
    private func back(_ f: Folder, _ key: FolderKey, _ today: Day) async throws -> (mails: [FolderMail], missed: [String], more: Bool)? {
        let far = key.numbers.filter(FolderFit.far)
        guard !f.isHealth, !far.isEmpty, f.told.backTries < Self.backTries, f.told.backOn != today.iso else { return nil }
        f.told.backTries += 1; f.told.backOn = today.iso
        save()
        do { return try await numbered(far, Self.perNumber, Reach()) } catch { try Task.checkCancellation(); return nil }
    }
    /// `all` with what a search `found` besides.
    private func wider(_ name: String, _ all: [FolderMail], _ start: FolderKey, _ others: [FolderKey], _ found: [FolderMail]) async throws -> [FolderMail] {
        let more = Array(Self.same(all + found).dropFirst(all.count))
        return all + (try await asked(name, more, others, has: all.filter { $0.fits == .yes }.map { m in var m = m; m.place = .inside; return m }) { FolderFit.settle(all + $0, start, others) })
    }
    /// `l` with the word of the model on those that nothing else placed.
    private func asked(_ name: String, _ l: [FolderMail], _ others: [FolderKey], in f: Folder? = nil, has: [FolderMail], _ placed: ([FolderMail]) -> [FolderMail]) async throws -> [FolderMail] {
        let open = Set(placed(l).filter { $0.why == .unsure || $0.why == .two }.map(FolderFit.same)), ask = l.filter { open.contains(FolderFit.same($0)) }
        return l.filter { !open.contains(FolderFit.same($0)) } + (ask.isEmpty ? [] : try await sort(name, ask, others, in: f, has: has))
    }
    /// Keeps what was found as an offer, or gives the folder that the person has for it.
    private func offer(_ name: String, _ mails: [FolderMail], _ chat: [ChatLine], kept: Bool = false, back: FolderTold? = nil) async throws -> Folder? {
        // Asked for twice, it is the one that is there. A card that nobody answered makes way for the newer one.
        let twins = store.everyFolder.filter { $0.state != .removed && store.shopPage(for: $0.id)?.isOrder != true && FolderFit.twin(mails, $0.mails) }
        if let there = twins.first(where: { $0.state == .kept }) ?? twins.first(where: { $0.state == .closed }) { return there }
        twins.forEach(store.context.delete)
        if mails.isEmpty, let there = named(name) { return there }
        var told = FolderRead.Told()
        // The mails are worth a card also when this part fails.
        do { told = try await heard(name, chat) } catch { try Task.checkCancellation(); if mails.isEmpty { throw error } }
        guard !mails.isEmpty || !told.entries.isEmpty else { return kept ? empty(name) : nil }
        let f = Folder(name: name, at: now())
        store.context.insert(f)
        store.number(f)
        f.mails = mails.sorted { $0.at < $1.at }.map { m in var m = m; m.id = f.numbered(); return m }
        f.entries = told.entries.map { e in var e = e; e.id = f.numbered(); return e }
        if let back { f.told = back }
        if kept { f.state = .kept; f.settle(zone) }
        try store.context.save()
        return f
    }
    /// The folder with this very name, for when no search can be made.
    func named(_ name: String) -> Folder? {
        let key = name.trimmingCharacters(in: .whitespaces).lowercased()
        return store.shelf.first { $0.shown.lowercased() == key || $0.name.lowercased() == key }
    }

    // MARK: Looking again

    /// Whether the mailboxes have not been looked at for a while, or the person asks for it. Never for a closed folder or without a mailbox.
    func due(_ f: Folder, asked: Bool = false) -> Bool { f.state == .kept && !f.isPeople && ReadLine.lookRuns(hasMail: !mail.boxes().isEmpty) && (asked || !(0..<Self.pause).contains(now().timeIntervalSince(f.checked)) || unfinished(f)) }

    /// Looks for mails that came since the last look and places them by the rules. What fits is in and gets read next, the rest waits. Gives why
    /// a mailbox could not be asked, one sentence for each. `far` hears how far the first look through the span of Your bills is.
    func look(_ id: UUID, _ far: @escaping (Int, Int) -> Void = { _, _ in }) async throws -> [String] {
        guard let f = open(id), !f.isPeople, ReadLine.lookRuns(hasMail: !mail.boxes().isEmpty) else { return [] }
        let at = now(), today = Day(at, zone)
        if f.isBills { return try await BillLook(self, f, at: at, today: today, progress: far).run() }
        let isHealth = f.isHealth
        let healthBoxes = isHealth ? f.boxIds : []
        if isHealth && healthBoxes.isEmpty { return [] }
        let name = f.shown, old = f.mails, key = FolderKey(old), others = others(but: id)
        // A search goes by whole days in the time of the mail server.
        let base = f.checked.timeIntervalSince1970 > 0 ? f.checked : f.created
        let since = isHealth && old.allSatisfy(\.isPaper) ? HealthMail.sinceDate(today: today).iso : Day(base, zone).plus(days: -2).iso
        let baseTerms = try Self.numbers(key, since: since) + Self.senders(key, since: since)
        let healthTerms = isHealth ? try HealthMail.searchTerms(folderName: name, entries: FolderPapers.counted(f.mails, f.entries)).map { try ImapSearch.build(text: $0, after: since) } : []
        let trip = f.kindName == Folder.tripKind ? tripSearch(f, old, today: today) : nil
        let tripTerms = try trip.map { t in try t.words.map { try ImapSearch.build(text: $0, after: t.since(since), before: t.before) } } ?? []
        var seenTerms = Set<String>()
        let known = (baseTerms + healthTerms + tripTerms).filter { seenTerms.insert($0).inserted }
        let reach = isHealth ? Reach(boxes: healthBoxes) : Reach()
        let (found, missed, _) = try await search(known.isEmpty ? [ImapSearch.build(text: name, after: since)] : known, Self.perLook, reach)
        // What the person put away is known here and stays away.
        let back = try await back(f, key, today), got = found + (back?.mails ?? [])
        let late = Set((back?.mails ?? []).map(FolderFit.same)).subtracting(found.map(FolderFit.same))
        let new = Array(Self.same(old + got + (await answers(old + got, reach))).dropFirst(old.count))
        let two = old.filter { FolderFit.open($0) && ($0.why == .two || $0.why == .number) }
        if !new.isEmpty || !two.isEmpty {
            func waits(_ l: [FolderMail]) -> [FolderMail] { l.filter(FolderFit.open) }
            let came = try await asked(name, new, others, in: f, has: old) { FolderFit.settle(waits(old) + $0, key, others) }
            // An earlier version asked about these without the word of the model. They wait on when it does not answer.
            let blank = two.filter { $0.fits == nil }
            var word: [Int: FolderMail] = [:]
            if !blank.isEmpty {
                do { for m in try await sort(name, blank, others, in: f, has: old) { word[m.id] = m } } catch { try Task.checkCancellation() }
            }
            // The person may have decided something while the model was asked, also in another folder.
            guard let f = open(id) else { return [] }
            let all = f.mails, still = FolderKey(all)
            let waiting = waits(all).map { m in
                guard let w = word[m.id] else { return m }
                var m = m; m.fits = w.fits; m.number = w.number; m.found = FolderMail.old
                return m
            }
            let placed = Self.other(FolderFit.settle(waiting + came, still, self.others(but: id)), trip?.frame), moved = Dictionary(placed.filter { $0.id != 0 }.map { ($0.id, $0) }) { a, _ in a }
            f.mails = all.map { moved[$0.id] ?? $0 } + placed.filter { $0.id == 0 }.compactMap { m in
                guard var m = !FolderFit.stray(m, still) ? m : m.fits == .no ? Self.bare(m) : nil else { return nil }
                m.id = f.numbered(); m.found = late.contains(FolderFit.same(m)) ? FolderMail.old : at
                return m
            }
        }
        if let back, let f = open(id) {
            if back.missed.isEmpty { f.told.backTries = Self.backTries }
            f.told.backMore = back.more
        }
        // What one mailbox could not say is looked for again from the same day.
        if missed.isEmpty, let f = open(id) {
            // A day that went by since the last look may stand in the sentences as one to come.
            if !f.said.isEmpty, FolderState(f.mails, f.entries, zone: zone).passed(from: Day(f.checked, zone), to: Day(at, zone)) { f.said = "" }
            f.checked = at
            if let w = trip?.window, f.trip.searched != w.key { var d = f.trip; d.searched = w.key; f.trip = d }
        }
        await lookReceipts(id, at: at)
        save()
        return missed
    }

    /// So many mails of a folder are asked about for the answers to them.
    private static let threads = 20
    /// What the person wrote in the conversations of `mails`, which a search for others need not give. One of the sent folder has no number of its
    /// own, like a reply that this app sent, because a number of a folder is one of all mail or the inbox.
    private func answers(_ mails: [FolderMail], _ reach: Reach) async -> [FolderMail] {
        var out: [FolderMail] = []
        for b in mail.boxes() where reach.boxes?.contains(b.id) ?? true {
            let of = mails.filter { $0.box == b.id && !$0.isPaper && !$0.messageId.isBlank }.sorted { $0.at > $1.at }
            let got = await mail.answers(b, of.filter { $0.place != .out }.prefix(Self.threads).map(\.messageId), known: of.filter(\.own).prefix(Self.threads).map(\.messageId))
            out += got.map { p in var m = Self.row(b, p.mail); m.own = true; if p.place != .all { m.uid = 0 }; return m }
        }
        return out
    }

    /// What a trip folder's look searches for: the `words` of its frame, over the `window` of its days. `again`: the frame's span is not the one
    /// last searched.
    private struct TripLook {
        let frame: TripFrame?, window: TripSearch.Window?, words: [String], again: Bool
        /// The span of the frame is searched from its start once, then only what came since `usual`.
        func since(_ usual: String) -> String { guard let window else { return usual }; return again ? window.from.iso : max(usual, window.from.iso) }
        var before: String { window?.until.plus(days: 1).iso ?? "" }
    }

    private func tripSearch(_ f: Folder, _ mails: [FolderMail], today: Day) -> TripLook {
        let data = f.trip
        let bookings = FolderTrip.of(FolderState(mails, f.entries, zone: zone), zone, least: 1, doubts: false)?.booked() ?? []
        let made = TripFrame.of(data, bookings, line: f.shown, calendar: [], today: today)
        let frame = made.empty ? nil : made, window = TripSearch.window(frame, today: today)
        return TripLook(frame: frame, window: window, words: frame.map { TripSearch.words($0, bookings) } ?? [], again: window.map { $0.key != data.searched } ?? false)
    }

    /// A mail that holds a booking at a place on days wholly outside the frame waits under Not sure about, with the question.
    nonisolated private static func other(_ mails: [FolderMail], _ frame: TripFrame?) -> [FolderMail] {
        guard let frame else { return mails }
        let today = frame.today
        return mails.map { m in
            guard !m.byPerson, m.place != .out, let data = m.data, !data.isBlank else { return m }
            let ask = Bookings.of(data, m.text).lazy.compactMap { b -> String? in
                TripSearch.outside(frame, leg: b.leg, start: b.start, today: today)
            }.first
            guard let ask else { return m }
            var m = m; m.place = .waits; m.why = .other(ask)
            return m
        }
    }

    /// Moves the mails and papers of `sourceIds` that hold a booking wholly outside the trip's frame to Not sure about.
    private func outsideTrip(_ id: UUID, _ sourceIds: Set<Int>, _ today: Day) {
        guard !sourceIds.isEmpty, let f = open(id), f.kindName == Folder.tripKind else { return }
        let state = FolderState(f.mails, f.entries, zone: zone)
        guard let frame = state.frame(f.trip, line: f.shown, today: today) else { return }
        let stops = FolderTrip.of(state, zone, least: 1, doubts: false)?.stops ?? []
        var changed = false
        f.mails = f.mails.map { m in
            guard sourceIds.contains(m.id), m.place == .inside else { return m }
            let ask = stops.filter { $0.entry.mail == m.id }.lazy.compactMap { s -> String? in
                TripSearch.outside(frame, leg: s.leg, start: s.start, today: today)
            }.first
            guard let ask else { return m }
            var o = m; o.place = .waits; o.why = .other(ask); changed = true
            return o
        }
        if changed { settle(f) }
    }

    private func lookReceipts(_ id: UUID, at: Date) async {
        guard let f = open(id) else { return }
        let existingMails = f.mails
        let state = FolderState(existingMails, f.entries, zone: zone)
        let isTrip = f.kindName == Folder.tripKind, day = Day(at, zone)
        guard let trip = (isTrip ? FolderTrip.of(state, zone, least: 1, doubts: false) : FolderTrip.of(state, zone, doubts: false)), isTrip || !trip.ownDays else { return }
        // The days of a trip folder are its frame's, also those that no booking holds.
        guard let win = (isTrip ? TripSearch.receipts(state.frame(f.trip, line: f.shown, today: day), today: day).map { (from: $0.from, before: $0.until) } : nil) ?? FolderExpenses.receiptWindow(trip: trip, today: day) else { return }
        let told = f.told
        guard let queries = try? FolderExpenses.queryTerms.map({ try ImapSearch.build(text: $0, after: win.from.iso, before: win.before.plus(days: 1).iso) }),
              let (found, _, _) = try? await search(queries, 15) else { return }
        let seenIds = Set(existingMails.map(\.messageId).filter { !$0.isEmpty })
        let seenUids = Set(existingMails.filter { $0.uid != 0 }.map { "\($0.box):\($0.uid)" })
        let dismissed = Set(told.notReceipts)
        let expenses = FolderExpenses.items(state: state, zone: zone)
        var candidates: [ReceiptOffer] = []
        for m in Self.same(found) {
            let key = FolderExpenses.receiptKey(m)
            let day = Day(m.at, zone)
            guard day >= win.from, day <= win.before,
                  !seenIds.contains(m.messageId), !seenUids.contains("\(m.box):\(m.uid)"),
                  !dismissed.contains(key), !dismissed.contains(m.messageId),
                  !m.own, !m.failed else { continue }
            // Without a decision model nothing is offered: a wrong receipt costs more than a missing one.
            guard let yes = await receipt(FolderRead.receipt, FolderExpenses.receiptAsk(m, trip, win, zone)), yes else { continue }
            let amt = Amounts.of(m.text).max { $0.value < $1.value }.map { "\($0.text) \($0.currency ?? "EUR")" } ?? ""
            let offer = ReceiptOffer(box: m.box, uid: m.uid, messageId: m.messageId, subject: m.subject, sender: m.sender, senderName: m.name, at: m.at, amount: amt)
            if !FolderExpenses.covered(offer, items: expenses, trip: trip, zone: zone) { candidates.append(offer) }
        }
        guard !candidates.isEmpty, let cur = open(id) else { return }
        let off = Set(cur.told.notReceipts)
        let fresh = candidates.filter { !off.contains($0.id) && !off.contains($0.messageId) }
        guard !fresh.isEmpty else { return }
        var seenOffer = Set<String>()
        let merged = Array((cur.told.receipts + fresh).filter { seenOffer.insert($0.id).inserted }.prefix(12))
        if merged != cur.told.receipts {
            var nextTold = cur.told; nextTold.receipts = merged; cur.told = nextTold
        }
        save()
    }

    func acceptReceipts(_ f: Folder, _ offers: [ReceiptOffer]) async throws {
        for o in offers {
            if let got = try? await mail.whole(o.box, o.uid), let box = mail.boxes().first(where: { $0.id == o.box }) {
                _ = try await addMail(f, box, got)
            }
        }
        let keys = Set(offers.map(\.id))
        var nextTold = f.told
        nextTold.receipts.removeAll { keys.contains($0.id) }
        f.told = nextTold
        save()
    }

    func dismissReceipts(_ f: Folder, _ offers: [ReceiptOffer]) {
        let keys = offers.map(\.id), keySet = Set(keys)
        var nextTold = f.told
        nextTold.receipts.removeAll { keySet.contains($0.id) }
        var seen = Set<String>()
        nextTold.notReceipts = Array((nextTold.notReceipts + keys).filter { seen.insert($0).inserted }.suffix(60))
        f.told = nextTold
        save()
    }
    /// What the model called something else stays known by its id alone, so that the next look does not ask again.
    static func bare(_ m: FolderMail) -> FolderMail {
        var out = FolderMail()
        out.box = m.box; out.uid = m.uid; out.messageId = m.messageId; out.at = m.at; out.fits = m.fits; out.place = m.place
        return out
    }

    // MARK: What the person says

    /// What the person says about the matter `name` in their own lines of `chat`. `open` is what they still have to do, `known` the days that the
    /// folder already holds.
    private func heard(_ name: String, _ chat: [ChatLine], open: String = "", known: [Day] = []) async throws -> FolderRead.Told {
        let mine = chat.filter { $0.mine && $0.text.contains { $0.isLetter || $0.isNumber } }.suffix(Self.saidMost)
        guard !mine.isEmpty else { return .init() }
        var messages: [Int: UUID] = [:], rows: [FolderMail] = []
        for (i, l) in mine.enumerated() {
            var m = FolderMail()
            m.id = i + 1; m.name = "The person"; m.at = l.at; m.text = MailText.clean(l.text); m.own = true
            rows.append(m); messages[m.id] = l.id
        }
        let m = try await model(), system = FolderRead.heard(language)
        let todo = open.isEmpty ? "" : "\n" + MailText.wrap(id: "open", from: "The folder", subject: "What the person still has to do", date: "", body: open)
        var all = FolderRead.Told()
        for b in FolderRead.batches(rows, room: m.room, messages: messages) {
            let input = FolderRead.input(name, b, zone: zone) + todo
            var got = FolderRead.told(try await m.ask(system, input), b, zone: zone, known: known)
            if got == nil { got = FolderRead.told(try await m.ask(system, input), b, zone: zone, known: known) }
            guard let got else { throw ToolFault("Your server's answer could not be read. Try again.") }
            all = all + got
        }
        all.entries = await FolderRead.unasked(all.entries, request)
        return all
    }
    /// The person tells the folder something in a chat, with the message `l`. It counts like a correction: from then on a later mail that says
    /// otherwise only asks. Gives the entries as they are kept. Nil for a folder that takes nothing in. `known` are the days that the folder
    /// already holds, which fill in a day without a month, such as "the 5th", when exactly one of them fits.
    func tell(_ id: UUID, _ l: ChatLine, known: [Day] = []) async throws -> FolderRead.Told? {
        guard let f = open(id) else { return nil }
        let next = FolderState(f.mails, f.entries, zone: zone).next, todo = next?.yours == true && next?.entry?.sure == true ? next?.words ?? "" : ""
        var told = try await heard(f.shown, [l], open: todo, known: known)
        if told.entries.isEmpty { return told }
        guard let f = open(id) else { return nil }
        // A model that calls twice for one message does not note it twice.
        let seeds = told.entries.enumerated().map { i, e in var x = e; x.id = -(i + 1); return x }
        let res = await askMovedKeys(f.entries + seeds, f.mails, f.told.movedSame)
        guard let cur = open(id) else { return nil }
        let old = cur.entries.filter { $0.message == l.id }
        func twin(_ e: FolderEntry) -> FolderEntry? { old.first { $0.kind == e.kind && $0.label == e.label && $0.value == e.value && $0.due == e.due && (!e.value.isEmpty || $0.quote == e.quote) } }
        var live: [FolderEntry] = [], remap: [Int: Int] = [:]
        for seed in seeds where twin(seed) == nil {
            var e = seed; e.id = cur.numbered(); remap[seed.id] = e.id; live.append(e)
        }
        cur.entries += live
        storeMoved(cur, res.answers, remap: remap)
        told.entries = told.entries.compactMap(twin).grouped { $0.id }.map { $0.all[0] } + live
        if !live.isEmpty { settle(cur) }
        return told
    }
    /// Takes back what `tell` kept, as if it had not been said.
    func untell(_ f: Folder, _ noted: [Int]) {
        f.entries.removeAll { $0.said && noted.contains($0.id) }
        settle(f)
    }
    /// Reads what `l` says in folder `id` without modifying the folder's stored entries.
    func tellPreview(_ id: UUID, _ l: ChatLine, open: String = "", known: [Day] = []) async throws -> FolderRead.Told {
        guard let f = self.open(id) else { return .init() }
        return try await heard(f.shown, [l], open: open, known: known)
    }
    /// The folders that can be asked, the open ones first.
    var all: [FolderWhole] { store.shelf.map { FolderWhole($0, zone: zone) } }

    /// The yes to the card. `ticked` are the mails that belong, and `without` is what the person said and does not want in it.
    func keep(_ f: Folder, _ ticked: Set<Int>, without: Set<Int> = []) {
        guard f.state == .offer else { return }
        if !without.isEmpty { f.entries.removeAll { without.contains($0.id) } }
        f.mails = f.mails.map { m in
            var m = m
            if ticked.contains(m.id) { m.place = .inside; m.why = nil; m.byPerson = true } else if m.place == .inside { m.place = .out; m.byPerson = true }
            return m
        }
        f.state = .kept
        settle(f)
    }
    /// The word on a mail. The rest of its thread, and for a yes the mails of its sender, follow by the rules. A mail that was in the folder goes
    /// by itself when other mails of the thread stay. Gives the mails as they were, for `undo`.
    @discardableResult func decide(_ f: Folder, _ id: Int, belongs: Bool) -> [FolderMail] { decide(f, Set([id]), belongs: belongs) }
    /// The same for several mails at once, such as a whole conversation, with one look at the page after it.
    @discardableResult func decide(_ f: Folder, _ ids: Set<Int>, belongs: Bool) -> [FolderMail] {
        let old = f.mails, picked = old.filter { ids.contains($0.id) }
        guard !picked.isEmpty else { return [] }
        let thread = Set(picked.flatMap(FolderFit.ids)).subtracting(FolderKey(old.filter { !ids.contains($0.id) }).ids)
        let grouped = Set(picked.compactMap(FolderFit.waitingGroup))
        var all = old.map { o in
            var o = o
            let inGroup = grouped.contains { FolderFit.isGroupedSibling(o, sender: $0.sender, why: $0.why) }
            if ids.contains(o.id) || inGroup { o.place = belongs ? .inside : .out; o.why = nil; o.byPerson = true }
            else if !belongs, o.place == .waits, FolderFit.ids(o).contains(where: thread.contains) { o.place = .out; o.byPerson = true }
            return o
        }
        let hand = FolderPapers.handOff(all); all = hand.rows
        if !hand.handed.isEmpty { f.told = f.told.handed(hand.handed) }
        if belongs, store.shopPage(for: f.id)?.isShopping != true {
            let rest = all.filter { $0.place != .waits }
            all = rest + FolderFit.settle(all.filter { $0.place == .waits }, FolderKey(rest), others(but: f.id))
        }
        f.mails = all
        if !belongs, FolderState(old, f.entries, zone: zone).trip != nil {
            let keys = picked.flatMap { m in [FolderExpenses.receiptKey(m), m.messageId].filter { !$0.isEmpty } }
            var told = f.told
            var seen = Set(told.notReceipts)
            told.notReceipts = Array((told.notReceipts + keys).filter { seen.insert($0).inserted }.suffix(60))
            f.told = told
        }
        // A mail that only waited gave the page nothing that would have to go.
        if picked.contains(where: { $0.place == .inside }) || f.gather() { settle(f) } else { save() }
        let now = Dictionary(all.map { ($0.id, $0) }) { a, _ in a }
        return old.filter { now[$0.id] != $0 }
    }

    // MARK: Moving by hand

    /// Moves the chosen `mails` and `entries` from `from` to `to`, as the person asked. A mail leaves a copy out in its old folder, with the rest
    /// of its thread, and goes in in the new one with its papers and the entries that came with it. Nil when there is nothing to move or the
    /// health lock keeps it where it is.
    func move(from: Folder, mails: [Int] = [], entries: [Int] = [], to: Folder, createdTo: Bool = false) -> FolderMoveReceipt? {
        guard from.id != to.id, from.state != .removed, to.state != .removed else { return nil }
        // A health paper stays behind the lock: nothing of Your health goes to another folder.
        if from.isHealth && !to.isHealth || from.isPeople || to.isPeople { return nil }
        let fromMails = from.mails, toMails = to.mails, fromEntries = from.entries, toEntries = to.entries
        let byId = Dictionary(fromMails.map { ($0.id, $0) }) { a, _ in a }
        var explicitMails = Set<Int>(), explicitPapers = Set<Int>(), directEntries = Set<Int>()
        for id in mails {
            guard let m = byId[id] else { continue }
            if m.isPaper {
                if m.added { explicitPapers.insert(id) } else if let part = m.part, byId[part] != nil { explicitMails.insert(part) } else { explicitPapers.insert(id) }
            } else { explicitMails.insert(id) }
        }
        for id in entries {
            guard let e = fromEntries.first(where: { $0.id == id }) else { continue }
            if !e.said && !e.added && e.mail > 0 {
                guard let m = byId[e.mail] else { directEntries.insert(id); continue }
                if m.isPaper {
                    if m.added { explicitPapers.insert(m.id) } else if let part = m.part, byId[part] != nil { explicitMails.insert(part) } else { explicitPapers.insert(m.id) }
                } else { explicitMails.insert(m.id) }
            } else { directEntries.insert(id) }
        }
        guard !explicitMails.isEmpty || !explicitPapers.isEmpty || !directEntries.isEmpty else { return nil }
        // The rest of the thread goes out of the old folder with a moved mail.
        var thread = explicitMails, threadIds = Set(explicitMails.flatMap { FolderFit.ids(byId[$0]!) })
        var grew = true
        while grew {
            grew = false
            for m in fromMails where !m.isPaper && !thread.contains(m.id) {
                let ids = FolderFit.ids(m)
                if ids.contains(where: threadIds.contains) { thread.insert(m.id); threadIds.formUnion(ids); grew = true }
            }
        }
        var movedPapers = explicitPapers
        for m in fromMails where m.isPaper {
            if let part = m.part, explicitMails.contains(part) { movedPapers.insert(m.id) }
        }
        var movedEntriesAll = directEntries
        for e in fromEntries where !e.said && !e.added && e.mail > 0 {
            if explicitMails.contains(e.mail) || movedPapers.contains(e.mail) || thread.contains(e.mail) && explicitMails.contains(e.mail) { movedEntriesAll.insert(e.id) }
        }
        guard !explicitMails.isEmpty || !movedPapers.isEmpty || !directEntries.isEmpty else { return nil }
        // What the person closed goes with its booking.
        movedEntriesAll.formUnion(Closing.along(fromEntries, movedEntriesAll))

        // If a waiting representative leaves, promote one grouped sibling so it is never orphaned.
        let leaving = Set(fromMails.filter { thread.contains($0.id) }.compactMap(FolderFit.waitingGroup))
        var oldMails = fromMails
        for i in oldMails.indices where !oldMails[i].isPaper && thread.contains(oldMails[i].id) {
            oldMails[i].place = .out; oldMails[i].byPerson = true; oldMails[i].why = nil
        }
        for i in oldMails.indices where oldMails[i].isPaper {
            if let part = oldMails[i].part, thread.contains(part) { oldMails[i].place = .out; oldMails[i].byPerson = true; oldMails[i].why = nil }
        }
        Self.promoteGrouped(in: &oldMails, leaving: leaving)
        let hand = FolderPapers.handOff(oldMails), stays = Set(hand.handed.values), at = now()
        // The facts of a paper go with it, so a copy that stays keeps the words and is not read for them once more.
        oldMails = hand.rows.map { m in var m = m; if stays.contains(m.id), !m.text.isBlank, !m.read { m.read = true; m.readAt = at }; return m }
        var newMails = toMails, newEntries = toEntries
        var idMap: [Int: Int] = [:], paperMap: [Int: Int] = [:]
        for id in explicitMails {
            guard let m = byId[id] else { continue }
            if let existing = newMails.first(where: { !$0.isPaper && $0.place == .inside && FolderFit.same($0) == FolderFit.same(m) }) {
                idMap[id] = existing.id
            } else {
                var copy = m
                copy.id = to.numbered(); copy.place = .inside; copy.byPerson = true; copy.why = nil
                idMap[id] = copy.id
                newMails.append(copy)
            }
        }
        func there(_ p: FolderMail, _ mails: [FolderMail]) -> FolderMail? {
            mails.first { $0.isPaper && ((p.added && $0.added && FolderFit.same($0) == FolderFit.same(p)) || (!p.added && !$0.added && !$0.messageId.isEmpty && $0.messageId == p.messageId)) }
        }
        for pid in movedPapers {
            guard let p = byId[pid] else { continue }
            if let existing = there(p, newMails) {
                paperMap[pid] = existing.id; continue
            }
            // A copy takes the words of its file along, unless the row that has them goes too. The facts stay with the row that they stand on.
            let voice = FolderPapers.speaker(p, fromMails)
            var copy = movedPapers.contains(voice.id) && there(voice, toMails) == nil ? p : FolderPapers.worded(p, fromMails, now: at)
            copy.id = to.numbered(); copy.place = .inside; copy.byPerson = true; copy.why = nil
            copy.part = p.part.flatMap { part in idMap[part] ?? (explicitMails.contains(part) ? idMap[part] : nil) }
            if p.added { copy.part = nil }
            paperMap[pid] = copy.id
            newMails.append(copy)
        }
        let movedEntries = fromEntries.filter { movedEntriesAll.contains($0.id) }.map { e -> FolderEntry in
            var x = e
            if !e.said && !e.added && e.mail > 0 { x.mail = idMap[e.mail] ?? paperMap[e.mail] ?? e.mail }
            return x
        }
        let movedIds = Set(movedEntries.map(\.id))
        newEntries += movedEntries
        let keptEntries = fromEntries.filter { !movedIds.contains($0.id) }
        // What a Later moved with a step follows its key to the new folder.
        var fromTold = from.told, toTold = to.told
        let keys = Dictionary(uniqueKeysWithValues: fromTold.moved.filter { k, _ in k.split(separator: ":").contains { Int($0).map(movedIds.contains) == true } })
        fromTold.moved = fromTold.moved.filter { !keys.keys.contains($0.key) }
        for (k, v) in keys { toTold.moved[k] = v }
        for c in CancelTold.along(fromTold.cancels, { idMap[$0] ?? paperMap[$0] }) where !toTold.cancels.contains(c) { toTold.cancels.append(c) }
        for m in fromTold.numbersRead.compactMap({ idMap[$0] ?? paperMap[$0] }) where !toTold.numbersRead.contains(m) { toTold.numbersRead.append(m) }
        if FolderState(fromMails, fromEntries, zone: zone).trip != nil {
            let keys = explicitMails.compactMap { byId[$0] }.flatMap { m in [FolderExpenses.receiptKey(m), m.messageId].filter { !$0.isEmpty } }
            var seen = Set(fromTold.notReceipts)
            fromTold.notReceipts = Array((fromTold.notReceipts + keys).filter { seen.insert($0).inserted }.suffix(60))
        }
        fromTold = fromTold.handed(hand.handed)
        let oldFrom = FolderMoveSide(from), oldTo = FolderMoveSide(to)
        from.mails = oldMails; from.entries = keptEntries; from.told = fromTold; from.said = ""
        to.mails = newMails; to.entries = newEntries; to.told = toTold; to.said = ""
        save()
        return FolderMoveReceipt(from: from.id, to: to.id, fromName: from.shown, toName: to.shown, oldFrom: oldFrom, oldTo: oldTo, createdTo: createdTo, removedTo: false,
                                 out: Set(oldMails.filter { $0.place == .out && byId[$0.id]?.place != .out }.map(\.id)))
    }

    /// Moves some items into a new folder, named from what was picked unless `name` says otherwise.
    func moveNew(from: Folder, mails: [Int] = [], entries: [Int] = [], name: String? = nil) -> FolderMoveReceipt? {
        let pickedMails = mails.compactMap { id in from.mails.first { $0.id == id } }
        let pickedEntries = entries.compactMap { id in from.entries.first { $0.id == id } }
        let clean = name.map(FolderName.normalized).flatMap { $0.isEmpty ? nil : $0 }
        let base = clean ?? FolderName.of(pickedMails, pickedEntries)
        let others = store.everyFolder.flatMap { [$0.shown, $0.name] }
        var title = base, n = 2
        while FolderName.problem(title, others: others) != nil { title = FolderName.normalized("\(base) \(n)"); n += 1 }
        let to = empty(title)
        guard let r = move(from: from, mails: mails, entries: entries, to: to, createdTo: true) else { store.context.delete(to); save(); return nil }
        return r
    }


    /// Puts folders `keep` and `other` together into `keep`, keeping one copy of a shared mail and both steps that the decision model says
    /// are one. Reminders are off only if both were off, and the name the person gave wins; otherwise the older folder's. Nil when they
    /// cannot be put together.
    func join(keep: Folder, other: Folder, name: String? = nil) async -> FolderMoveReceipt? {
        guard keep.id != other.id, keep.state != .removed, other.state != .removed else { return nil }
        if keep.apart || other.apart { return nil }
        if store.shopPage(for: keep.id) != nil || store.shopPage(for: other.id) != nil { return nil }
        let oldFrom = FolderMoveSide(keep), oldTo = FolderMoveSide(other)
        let keepMails = keep.mails, otherMails = other.mails
        let keepEntries = keep.entries, otherEntries = other.entries
        var mergedMails = keepMails
        var mailMap: [Int: Int] = [:]
        for pass in 0..<2 {
            for m in otherMails {
                if pass == 0 && m.isPaper { continue }
                if pass == 1 && !m.isPaper { continue }
                // A paper is known by its number, which counts in its own folder only, so none of the two folders is the other's.
                if !m.isPaper, let twin = mergedMails.first(where: { FolderFit.same($0) == FolderFit.same(m) }) {
                    mailMap[m.id] = twin.id
                    if twin.place != .inside, m.place == .inside, let i = mergedMails.firstIndex(where: { $0.id == twin.id }) {
                        mergedMails[i].place = .inside; mergedMails[i].byPerson = true; mergedMails[i].why = nil
                    }
                } else {
                    var copy = m
                    copy.id = keep.numbered(); copy.place = m.place
                    if m.isPaper, let part = m.part { copy.part = mailMap[part] ?? part }
                    mailMap[m.id] = copy.id
                    mergedMails.append(copy)
                }
            }
        }
        var entryMap: [Int: Int] = [:]
        var copiedFromOther = Set<Int>()
        var mergedEntries = keepEntries
        for e in otherEntries {
            var x = e
            x.id = keep.numbered(); entryMap[e.id] = x.id; copiedFromOther.insert(x.id)
            if !e.said && !e.added && e.mail > 0 { x.mail = mailMap[e.mail] ?? e.mail }
            mergedEntries.append(x)
        }
        for i in mergedEntries.indices {
            if let r = mergedEntries[i].replaced, let n = entryMap[r] { mergedEntries[i].replaced = n }
            if copiedFromOther.contains(mergedEntries[i].id) { mergedEntries[i] = FolderBill.renumbered(BillMail.renumbered(Closing.renumbered(mergedEntries[i], entryMap), entryMap, mails: mailMap), entryMap) }
        }
        let keepStepIds = keepEntries.filter { $0.kind == .step && !$0.gone }.map(\.id)
        var crossTwin: [(Int, Int)] = []
        var cache: [String: Bool] = [:]
        func key(_ a: String, _ b: String) -> String { a + "\u{1F}" + b }
        for bid in copiedFromOther {
            guard let b = mergedEntries.first(where: { $0.id == bid && $0.kind == .step && !$0.gone }) else { continue }
            for aid in keepStepIds {
                guard let a = mergedEntries.first(where: { $0.id == aid }), a.yours == b.yours else { continue }
                let k = key(a.words, b.words)
                if cache[k] == nil { cache[k] = await same(a.words, b.words) == true }
                if cache[k] == true { crossTwin.append((aid, bid)) }
            }
        }
        let kt = keep.told, ot = other.told
        let keepIds = Set(keepEntries.map(\.id)), otherIds = Set(otherEntries.map(\.id))
        func ids(_ k: String) -> (Int, Int)? {
            let p = k.split(separator: ":", omittingEmptySubsequences: false).compactMap { Int($0) }
            return p.count == 2 ? (p[0], p[1]) : nil
        }
        func remapPair(_ k: String) -> String? {
            guard let (a, b) = ids(k), let na = entryMap[a], let nb = entryMap[b] else { return nil }
            return FolderState.pairKey(na, nb)
        }
        var movedSame: [String: Bool] = [:]
        for (k, yes) in kt.movedSame { if let (a, b) = ids(k), keepIds.contains(a), keepIds.contains(b) { movedSame[k] = yes } }
        for (k, yes) in ot.movedSame { if let (a, b) = ids(k), otherIds.contains(a), otherIds.contains(b), let nk = remapPair(k) { movedSame[nk] = yes } }
        for (aid, bid) in crossTwin { movedSame[FolderState.pairKey(aid, bid)] = true }
        var settled = FolderState.settle(mergedEntries, mergedMails, zone: zone, sameTask: FolderState.answered(movedSame))
        let finalIds = Set(settled.map(\.id))
        movedSame = movedSame.filter { k in ids(k.key).map { finalIds.contains($0.0) && finalIds.contains($0.1) } == true }
        for (aid, bid) in crossTwin {
            guard let ai = settled.firstIndex(where: { $0.id == aid }), let bi = settled.firstIndex(where: { $0.id == bid }),
                  settled[ai].replaced == nil, settled[bi].replaced == nil else { continue }
            settled[bi].replaced = aid
        }
        settled = FolderBill.toTwins(settled)
        func remapKey(_ k: String) -> String {
            let p = k.split(separator: ":", omittingEmptySubsequences: false).enumerated().map { i, part -> String in
                if i > 0, let n = Int(part), let mapped = entryMap[n] { return String(mapped) }
                return String(part)
            }
            return p.joined(separator: ":")
        }
        func remapMap(_ m: [String: String]) -> [String: String] { Dictionary(uniqueKeysWithValues: m.map { (remapKey($0.key), $0.value) }) }
        var told = FolderTold()
        told.off = kt.off && ot.off
        told.day = max(kt.day, ot.day)
        told.said = remapMap(ot.said).merging(kt.said) { _, new in new }
        told.moved = remapMap(ot.moved).merging(kt.moved) { _, new in new }
        told.movedSame = movedSame
        told.draft = kt.draft ?? ot.draft.map { d in var d = d; d.mail = mailMap[d.mail] ?? d.mail; return d }
        told.replies = (kt.replies + ot.replies.map { r in var r = r; r.step = entryMap[r.step] ?? r.step; r.mail = mailMap[r.mail] ?? r.mail; return r }).reduce(into: []) { out, r in if !out.contains(r) { out.append(r) } }
        told.more = max(kt.more, ot.more)
        var seenReceipt = Set<String>()
        told.receipts = (kt.receipts + ot.receipts).filter { seenReceipt.insert($0.id).inserted }
        var seenNot = Set<String>()
        told.notReceipts = (kt.notReceipts + ot.notReceipts).filter { seenNot.insert($0).inserted }
        told.health = Array(Set(kt.health + ot.health.compactMap { mailMap[$0] })).sorted()
        told.numbersRead = kt.numbersRead + ot.numbersRead.compactMap { mailMap[$0] }.filter { !kt.numbersRead.contains($0) }
        let remappedAnswered = ot.answeredRead.compactMap { k -> String? in
            let p = k.split(separator: ":", omittingEmptySubsequences: false).compactMap { Int($0) }
            guard p.count == 2, let s = entryMap[p[0]], let m = mailMap[p[1]] else { return nil }
            return "\(s):\(m)"
        }
        var seenAnswered = Set<String>()
        told.answeredRead = (kt.answeredRead + remappedAnswered).filter { seenAnswered.insert($0).inserted }
        told.sellerRead = kt.sellerRead
        told.cancels = kt.cancels
        for c in CancelTold.along(ot.cancels, { mailMap[$0] }) where !told.cancels.contains(where: { $0.mail == c.mail && $0.not == c.not && (!c.not || $0.ticket == c.ticket) }) { told.cancels.append(c) }
        var seenApart = Set<String>()
        told.apart = (kt.apart + ot.apart).filter { seenApart.insert($0).inserted }
        let finalName = name.map(FolderName.normalized).flatMap { $0.isEmpty ? nil : $0 } ?? FolderJoin.name(keep, other)
        keep.mails = mergedMails; keep.entries = settled; keep.told = told
        keep.given = finalName == keep.name ? "" : finalName
        keep.state = keep.state == .kept || other.state == .kept ? .kept : .closed
        keep.said = ""
        other.state = .removed
        save()
        return FolderMoveReceipt(from: keep.id, to: other.id, fromName: oldFrom.name, toName: keep.shown, oldFrom: oldFrom, oldTo: oldTo, createdTo: false, removedTo: true)
    }


    /// Reads one folder or all open folders again and proposes the changes Tidy up can make.
    func tidy(_ id: UUID, all: Bool = false, today: Day = Day(.now, .current), progress: (Int, Int) -> Void = { _, _ in }) async -> [TidyProposal] {
        let folders = store.everyFolder.filter { $0.state == .kept || ($0.state == .closed && $0.id == id && !all) }
        let excluded = Set(folders.filter { store.shopPage(for: $0.id) != nil }.map(\.id))
        let tfs = folders.map { TidyFolder(folder: $0, mails: $0.mails, entries: $0.entries) }
        progress(0, folders.count)
        var asks = TidyAsks()
        asks.belongs = { [self] f, m in await belongs(FolderRead.belongs, FolderTidy.belongsState(f, m)) }
        asks.sameMatter = { [self] a, b in await sameMatter(FolderRead.sameMatter, FolderTidy.sameMatterState(a, b)) }
        asks.sameMatterGroups = { [self] f, a, b in await sameMatter(FolderRead.sameMatter, FolderTidy.sameMatterGroupsState(f, a, b)) }
        asks.receipt = { [self] f, m in
            guard let trip = FolderState(f.mails, f.entries, zone: zone).trip else { return nil }
            let win = FolderExpenses.receiptWindow(trip: trip, today: today) ?? (from: today, before: today)
            return await receipt(FolderRead.receipt, FolderExpenses.receiptAsk(m, trip, win, zone))
        }
        let out = await FolderTidy.propose(folders: tfs, focus: all ? nil : id, today: today, now: now(), zone: zone, asks: asks, excluded: excluded)
        progress(folders.count, folders.count)
        return out
    }

    /// Makes the ticked proposals, and keeps the rest as the person said, so they are not proposed again.
    func tidyMake(_ proposals: [TidyProposal], ticked: Set<String>) async -> TidyReceipt {
        let oldFolders = store.everyFolder.map(TidyReceipt.FolderSnapshot.init), oldMails = oldFolders.flatMap(\.mails), oldEntries = oldFolders.flatMap(\.entries)
        var made = 0, skipped = 0, kept = 0
        var applied: [TidyVerb] = []
        func current(_ id: UUID) -> TidyFolder? { store.folder(id).map { TidyFolder(folder: $0, mails: $0.mails, entries: $0.entries) } }
        // A row whose folder changed since it was read is left, before any change of this run touches it.
        var valid = Set<String>()
        for p in proposals where ticked.contains(p.key) {
            let nowMark: String?
            if p.verb == .move {
                if let a = current(p.folderId), let b = current(p.toId ?? p.folderId) { nowMark = FolderTidy.marks(a, b) } else { nowMark = nil }
            } else if p.verb == .putTogether {
                if let a = current(p.folderId), let b = current(p.otherId ?? p.folderId) { nowMark = FolderTidy.marks(a, b) } else { nowMark = nil }
            } else { nowMark = current(p.folderId).map(FolderTidy.mark) }
            if let nowMark, nowMark == p.mark { valid.insert(p.key) }
        }
        for p in proposals {
            if !ticked.contains(p.key) {
                kept += 1
                switch p.verb {
                case .move, .takeOut:
                    if let f = store.folder(p.folderId), let i = f.mails.firstIndex(where: { $0.id == p.mailId }) {
                        f.mails[i].place = .inside; f.mails[i].byPerson = true; f.mails[i].why = nil; f.said = ""
                    }
                case .putTogether:
                    let k = FolderJoin.apartKey(folderCode(p.folderId), folderCode(p.otherId ?? p.folderId))
                    for fid in [p.folderId, p.otherId].compactMap(\.self) { if let f = store.folder(fid), !f.told.apart.contains(k) { var t = f.told; t.apart.append(k); f.told = t } }
                case .split:
                    if let f = store.folder(p.folderId) { var t = f.told; t.splitSkip = p.numbers.joined(separator: ","); f.told = t }
                case .close:
                    if let f = store.folder(p.folderId), let tf = current(p.folderId) { var t = f.told; t.closeSkip = FolderTidy.closeMarker(tf); f.told = t }
                }
                continue
            }
            if !valid.contains(p.key) { skipped += 1; continue }
            var ok = true
            switch p.verb {
            case .move:
                if let f = store.folder(p.folderId), let t = store.folder(p.toId ?? p.folderId) { ok = move(from: f, mails: [p.mailId], entries: [], to: t) != nil } else { ok = false }
            case .takeOut:
                if let f = store.folder(p.folderId) { decide(f, p.mailId, belongs: false); save() } else { ok = false }
            case .putTogether:
                if let a = store.folder(p.folderId), let b = store.folder(p.otherId ?? p.folderId) { ok = await join(keep: a, other: b) != nil } else { ok = false }
            case .split:
                if let f = store.folder(p.folderId) {
                    let second = f.mails.filter { !$0.isPaper && $0.place == .inside && $0.number == (p.numbers.count > 1 ? p.numbers[1] : "") }
                    ok = moveNew(from: f, mails: second.map(\.id), entries: [], name: FolderName.of(second)) != nil
                } else { ok = false }
            case .close:
                if let f = store.folder(p.folderId) { f.state = .closed; save() } else { ok = false }
            }
            if ok { made += 1; applied.append(p.verb) } else { skipped += 1 }
        }
        if kept > 0 { save() }
        return TidyReceipt(oldFolders: oldFolders, oldMails: oldMails, oldEntries: oldEntries, made: made, skipped: skipped, summary: FolderTidy.doneSummary(applied, kept: kept), kept: kept)
    }
    private func folderCode(_ id: UUID) -> Int { store.folder(id)?.code ?? 0 }

    /// Takes back everything that `tidyMake` did.
    func undoMake(_ r: TidyReceipt) {
        let oldIds = Set(r.oldFolders.map(\.id))
        for f in store.everyFolder where !oldIds.contains(f.id) { store.erase(f) }
        for s in r.oldFolders {
            guard let f = store.folder(s.id) else { continue }
            f.restoreMove(name: s.name, given: s.given, said: s.said, state: s.state, toldText: s.toldText, mails: s.mails, entries: s.entries, next: s.next, seen: s.seen)
        }
        save()
    }

    /// Takes the move `r` back. A card in a chat can be weeks old, so only what the move changed goes back: what came in since stays, and so
    /// does what the person changed since. When the other folder was made by the move and goes away, what came in there goes to the one it was
    /// moved from.
    func undoMove(_ r: FolderMoveReceipt) {
        guard let from = store.folder(r.from) else { return }
        let to = store.folder(r.to), oldFrom = r.oldFrom, oldTo = r.oldTo
        func whole(_ f: Folder, _ o: FolderMoveSide) { f.restoreMove(name: o.name, given: o.given, said: o.said, state: o.state, toldText: o.toldText, mails: o.mails, entries: o.entries, next: o.next, seen: o.seen) }
        // Two folders put together can be taken apart for a few seconds only.
        if r.removedTo { whole(from, oldFrom); if let to, let oldTo { whole(to, oldTo) }; save(); return }
        func same(_ a: FolderMail, _ b: FolderMail) -> Bool { a.isPaper == b.isPaper && (a.isPaper ? a.subject == b.subject && a.at == b.at && a.messageId == b.messageId : FolderFit.same(a) == FolderFit.same(b)) }
        func same(_ a: FolderEntry, _ b: FolderEntry) -> Bool { a.id == b.id && a.at == b.at && a.kind == b.kind }
        // The copies that the move made go, and the rows that it took out are as before. What was read from them since stays read.
        var copies: [Int: Int] = [:]
        for m in to?.mails ?? [] where oldTo?.mails.contains(where: { $0.id == m.id }) != true { if let o = oldFrom.mails.first(where: { same($0, m) }) { copies[m.id] = o.id } }
        let outs = from.mails.compactMap { m in oldFrom.mails.first { $0.id == m.id && m.place == .out && $0.place != .out && r.out?.contains(m.id) != false } }
        let restoredGroups = Set(outs.compactMap(FolderFit.waitingGroup))
        let demoted = restoredGroups.isEmpty ? [] : from.mails.compactMap { m -> FolderMail? in
            guard !m.isPaper, !m.byPerson, m.place == .waits, let g = FolderFit.waitingGroup(m), restoredGroups.contains(g),
                  let orig = oldFrom.mails.first(where: { $0.id == m.id }),
                  FolderFit.isGroupedSibling(orig, sender: g.sender, why: g.why) else { return nil }
            return orig
        }
        let hand = FolderPapers.putBack(from.mails, outs + demoted), rows = Dictionary(hand.rows.map { ($0.id, $0) }) { a, _ in a }
        from.mails = from.mails.map { m in
            guard var o = rows[m.id] else { return m }
            if let c = to?.mails.first(where: { copies[$0.id] == o.id }), c.read, !o.read { o.read = true; o.readAt = c.readAt; if o.text.isBlank { o.text = c.text; o.filed = c.filed } }
            return o
        }
        // The entries of the move come back as they are now. One that went on to another folder stays there.
        var taken = Set<Int>()
        let kept = from.entries
        let before = oldFrom.entries.compactMap { o -> FolderEntry? in
            if let e = kept.first(where: { $0.id == o.id }) { return e }
            guard let to else { return o }
            guard let i = to.entries.indices.first(where: { i in !taken.contains(i) && same(to.entries[i], o) && oldTo?.entries.contains { same($0, o) } != true }) else { return nil }
            taken.insert(i)
            var e = to.entries[i]
            e.mail = o.mail
            return e
        }
        from.entries = before + kept.filter { e in !oldFrom.entries.contains { $0.id == e.id } }
        if let to {
            // What came in there since goes along with its mail, under a new number.
            let left = to.entries.indices.filter { !taken.contains($0) }.map { to.entries[$0] }
            let mails = to.mails.filter { m in copies[m.id] == nil && (r.createdTo || m.part.map { copies[$0] != nil } == true) }
            var ids = copies
            for m in mails { ids[m.id] = from.numbered() }
            from.mails += mails.map { var m = $0; m.id = ids[m.id]!; m.part = m.part.flatMap { ids[$0] }; return m }
            func goes(_ e: FolderEntry) -> Bool { r.createdTo || e.mail > 0 && ids[e.mail] != nil }
            from.entries += left.filter(goes).map { var e = $0; e.id = from.numbered(); e.mail = ids[e.mail] ?? e.mail; return e }
            to.mails = to.mails.filter { ids[$0.id] == nil }
            to.entries = left.filter { !goes($0) }
        }
        // The name, the state and the trip are not from the move. What it wrote into the rest is taken out again.
        let was = FolderTold(oldFrom.toldText), there = to?.told ?? FolderTold()
        let receipts = Set(oldFrom.mails.filter { copies.values.contains($0.id) }.flatMap { [FolderExpenses.receiptKey($0), $0.messageId] }).subtracting(was.notReceipts)
        var told = from.told.handed(hand.handed)
        told.moved = was.moved.merging(there.moved.filter { was.moved[$0.key] != nil }) { _, b in b }.merging(told.moved) { _, b in b }
        told.notReceipts.removeAll(where: receipts.contains)
        told.cancels = was.cancels + told.cancels.filter { !was.cancels.contains($0) }
        told.numbersRead = was.numbersRead + told.numbersRead.filter { !was.numbersRead.contains($0) }
        if told == was { from.toldText = oldFrom.toldText } else { from.told = told }
        from.said = from.mails == oldFrom.mails && from.entries == oldFrom.entries ? oldFrom.said : ""
        if from.state == .removed { from.state = oldFrom.state }
        if r.createdTo { if let to { store.context.delete(to) } } else if let to, let o = oldTo {
            let b = FolderTold(o.toldText)
            var rest = there
            rest.moved = rest.moved.filter { b.moved[$0.key] != nil || was.moved[$0.key] == nil }
            rest.cancels.removeAll { copies[$0.mail] != nil && !b.cancels.contains($0) }
            rest.numbersRead.removeAll { copies[$0] != nil }
            if rest == b { to.toldText = o.toldText } else { to.told = rest }
            to.said = to.mails == o.mails && to.entries == o.entries ? o.said : ""
        }
        save()
    }

    /// The person gives the folder `name`, or nil for Caboose's own name. Gives what `given` was, for Undo. The app's `name` is never touched.
    @discardableResult func rename(_ f: Folder, _ name: String?) -> String {
        let old = f.given
        let given = name.map { FolderName.givenFor($0, f) } ?? ""
        if f.given != given { f.given = given; save() }
        return old
    }
    /// Undo of `rename`: puts back what `given` was.
    func restoreGiven(_ f: Folder, _ given: String) { if f.given != given { f.given = given; save() } }
    /// The folder as it is now, unless it is gone. Your people is written by `savePeople` alone, which takes out all that is about a person with them.
    private func editable(_ f: Folder) -> Folder? {
        guard let cur = store.folder(f.id), cur.state != .removed, !cur.isPeople else { return nil }
        return cur
    }
    /// Puts back mails and entries as they were before the last word of the person.
    func undo(_ f: Folder, mails: [FolderMail] = [], entries: [FolderEntry] = []) async {
        guard let cur = editable(f) else { return }
        let had = Dictionary(uniqueKeysWithValues: cur.entries.map { ($0.id, $0) })
        let changed = Set(entries.compactMap { e -> Int? in
            guard let old = had[e.id] else { return e.id }
            return e.words != old.words || e.value != old.value || e.kind != old.kind ? e.id : nil
        })
        if !changed.isEmpty { dropMoved(cur, ids: changed) }
        if !mails.isEmpty {
            let back = FolderPapers.putBack(cur.mails, mails)
            cur.mails = cur.mails.map { m in back.rows.first { $0.id == m.id } ?? m }
            if !back.handed.isEmpty { cur.told = cur.told.handed(back.handed) }
        }
        if !entries.isEmpty { cur.entries = cur.entries.map { e in entries.first { $0.id == e.id } ?? e } }
        settle(cur)
        rejoined(cur, after: entries.compactMap { had[$0.id] })
    }
    /// Adds an entry typed directly on the folder page or copied from a receipt, with no model.
    @discardableResult func addTyped(_ f: Folder, _ entry: FolderEntry) -> FolderEntry {
        var e = entry
        e.id = f.numbered()
        e.mail = 0
        e.message = nil
        e.doubt = nil
        e.confirmed = false
        e.fix = .mine
        e.fixed = now()
        f.entries.append(e)
        settle(f)
        return e
    }
    func dropTyped(_ f: Folder, _ ids: [Int]) {
        let drop = Set(ids)
        f.entries.removeAll { drop.contains($0.id) }
        settle(f)
    }
    /// Puts the planned stops of `marks`, by the id of the entry, on another time or in another order. Gives them as they were.
    @discardableResult func plan(_ f: Folder, _ marks: [Int: StopMark]) -> [FolderEntry] {
        guard let cur = editable(f) else { return [] }
        let old = cur.entries.filter { marks[$0.id] != nil && StopMark.of($0) != nil }
        guard !old.isEmpty else { return [] }
        cur.entries = cur.entries.map { e in
            guard let m = marks[e.id], StopMark.of(e) != nil else { return e }
            var e = e; e.plan = m.text; e.fixed = now()
            return e
        }
        save()
        return old
    }
    /// Puts the stops `new` of a plan on `day` in place of those of an earlier one, and gives the person's own stops their `times`.
    func usePlan(_ f: Folder, _ day: Day, _ new: [FolderEntry], _ times: [Int: String]) -> Was {
        guard let cur = editable(f) else { return Was() }
        var was = Was()
        cur.entries = cur.entries.map { e in
            guard !e.gone, var m = StopMark.of(e), m.on == day.iso, m.made || times[e.id] != nil else { return e }
            was.entries.append(e)
            var e = e; e.fixed = now()
            if let about = times[e.id] { m.about = about; m.turn = nil; e.plan = m.text } else { e.fix = .gone }
            return e
        }
        for n in new { var e = n; e.id = cur.numbered(); e.fix = .mine; e.fixed = now(); cur.entries.append(e); was.added.append(e.id) }
        settle(cur)
        return was
    }
    /// Takes the stops of the plan off `day`. What the person put there stays. Gives them as they were.
    @discardableResult func clearPlan(_ f: Folder, _ day: Day) -> [FolderEntry] {
        guard let cur = editable(f) else { return [] }
        let old = cur.entries.filter { e in !e.gone && StopMark.of(e).map { $0.on == day.iso && $0.made } == true }, ids = Set(old.map(\.id))
        cur.entries = cur.entries.map { e in ids.contains(e.id) ? { var e = e; e.fix = .gone; e.fixed = now(); return e }() : e }
        settle(cur)
        return old
    }
    /// Notes `words` as what a plan of this trip goes by, in place of what the person said before in the words `old`.
    func goesBy(_ f: Folder, _ words: String, _ old: String) {
        guard let cur = editable(f) else { return }
        cur.entries = cur.entries.map { e in
            guard e.said, e.current, e.kind == .event, e.words == old else { return e }
            var e = e; e.fix = .gone; e.fixed = now()
            return e
        }
        var e = FolderEntry(kind: .event, words: words, value: "", quote: words, mail: 0, at: now())
        e.id = cur.numbered(); e.message = UUID()
        cur.entries.append(e)
        settle(cur)
    }
    /// What is right, as `new` with other words, value, day or turn. No later reading changes it. Gives the entry as it was.
    @discardableResult func correct(_ f: Folder, _ new: FolderEntry) async -> [FolderEntry] {
        guard let cur = editable(f), let old = cur.entries.first(where: { $0.id == new.id }) else { return [] }
        let was = old.was.flatMap { $0.isEmpty ? nil : $0 } ?? (old.value.isEmpty ? old.words : old.value)
        var updated = old
        updated.words = new.words; updated.value = new.value; updated.label = new.label; updated.yours = new.yours; updated.due = new.due; updated.plan = new.plan
        updated.confirmed = false; updated.fix = .mine; updated.fixed = now(); updated.was = was
        if updated.words != old.words || updated.value != old.value || updated.kind != old.kind { dropMoved(cur, ids: [new.id]) }
        guard let i = cur.entries.firstIndex(where: { $0.id == new.id }) else { return [] }
        cur.entries[i] = updated
        settle(cur)
        return [old]
    }
    /// The person writes the time that the booking `entry` left open. All else that is known of it stays. Gives the entry as it was.
    @discardableResult func writeTime(_ f: Folder, _ entry: Int, _ minutes: Int) async -> [FolderEntry] {
        guard var e = f.entries.first(where: { $0.id == entry && $0.kind == .plan }), let day = FolderCheck.date(e.value), FolderCheck.time(e.value) == nil else { return [] }
        e.value = "\(day.iso)T\(FolderTrip.shown(minutes))"
        return await correct(f, e)
    }
    /// The person picks `c` for the booking `entry`, see `BookingCompare.card`. Gives the entries as they were.
    @discardableResult func choose(_ f: Folder, _ entry: Int, _ c: BookingCompare.Choice) async -> [FolderEntry] {
        if !c.part.isEmpty { return await rental(f, entry, c.part) }
        var old: [FolderEntry] = []
        for e in [c.entry].compactMap(\.self) + c.also { old += await correct(f, e) }
        return old
    }
    /// The person says what a rental without a return is: `Leg.partEnd` of another one or a car of its own. Gives the entry as it was.
    @discardableResult func rental(_ f: Folder, _ id: Int, _ part: String) async -> [FolderEntry] {
        guard let cur = editable(f) else { return [] }
        return change(cur, id) { e in
            guard var l = Leg.of(e) else { return }
            l.part = part; e.plan = l.text; e.confirmed = true
        }
    }
    /// The person says that this is not so.
    @discardableResult func takeOut(_ f: Folder, _ id: Int) async -> [FolderEntry] {
        guard let cur = editable(f) else { return [] }
        // The parts of a rental that no stored link joins go together, see `FolderState.parts`.
        guard let e = cur.entries.first(where: { $0.id == id }) else { return [] }
        let more = e.kind == .plan ? FolderState(cur.mails, cur.entries, zone: zone).parts(e).subtracting([id]) : []
        let old = [e] + cur.entries.filter { more.contains($0.id) }, at = now()
        cur.entries = cur.entries.map { e in
            if e.id != id && !more.contains(e.id) { return e }
            var e = e; e.fix = .gone; e.fixed = at; e.confirmed = false; return e
        }
        settle(cur)
        return old
    }
    /// The person looked at a doubtful entry and it is right.
    @discardableResult func confirm(_ f: Folder, _ id: Int) async -> Was {
        guard let cur = editable(f) else { return Was() }
        if let e = cur.entries.first(where: { $0.id == id }), e.doubt == .asks, e.kind == .appointment || e.kind == .deadline,
           let held = FolderState(cur.mails, cur.entries, zone: zone).against(e, cur.told.movedSame) {
            storeMoved(cur, [FolderState.pairKey(e.id, held.id): true])
        }
        var old = Was(entries: change(cur, id) { $0.confirmed = true })
        guard let e = cur.entries.first(where: { $0.id == id }) else { return old }
        if e.kind == .plan, let l = Leg.of(e), l.notCovered, !l.coverQuote.isEmpty {
            let part = CoverPart(start: e.value, from: l.from.name.isEmpty ? l.from.code : l.from.name, to: l.to.name.isEmpty ? l.to.code : l.to.name)
            let has = cur.entries.contains { x in x.kind == .step && x.label == "cover" && CoverPart.parse(x.plan).map { $0.start == part.start && $0.from == part.from && $0.to == part.to } == true }
            if !has {
                var s = FolderEntry(kind: .step, label: "cover", words: l.coverStep(e.value), quote: l.coverQuote, mail: e.mail, message: e.message, at: e.at)
                s.yours = true; s.plan = part.text; s.id = cur.numbered()
                cur.entries.append(s); old.added = [s.id]
                settle(cur)
            }
        }
        return old
    }
    /// The person picked one side of a Compare of two terms: the other goes, and the chosen one stays.
    @discardableResult func chooseTerm(_ f: Folder, keep: Int, drop: Int) -> [FolderEntry] {
        let ids: Set<Int> = [keep, drop], old = f.entries.filter { ids.contains($0.id) }, at = now()
        var all = f.entries
        for i in all.indices where all[i].kind == .term && ids.contains(all[i].id) {
            if all[i].id == drop { all[i].fix = .gone; all[i].fixed = at; all[i].confirmed = false } else { all[i].confirmed = true }
        }
        f.entries = all
        settle(f)
        return old
    }
    /// The person keeps both sides of a Compare.
    @discardableResult func keepBothTerms(_ f: Folder, _ a: Int, _ b: Int) -> [FolderEntry] {
        let ids: Set<Int> = [a, b], old = f.entries.filter { ids.contains($0.id) }
        var all = f.entries
        for i in all.indices where all[i].kind == .term && ids.contains(all[i].id) { all[i].confirmed = true }
        f.entries = all
        settle(f)
        return old
    }
    /// Asks the terms reader to read one source again after a failed read.
    func retryTerms(_ id: UUID, mailId: Int) async {
        guard let f = open(id) else { return }
        f.mails = f.mails.map { m in var m = m; if m.id == mailId { m.termsAt = .distantPast; m.termsWhy = "" }; return m }
        save()
        await termsRead(id, onlyIds: [mailId])
        await cancelRead(id)
        await hintRead(id)
    }

    /// The person asks to read a mail or paper again, since it gave no bill: its entries go, and it is read from its own words as a new one.
    /// Its place in the folder stays.
    func readAgain(_ id: UUID, _ mailId: Int) {
        guard let f = open(id), let mail = f.mails.first(where: { $0.id == mailId && $0.read && $0.place == .inside }) else { return }
        // Its attached paper already gave the bill: reading the mail body again would make a second bill.
        let paperBill = !mail.isPaper && f.mails.contains { p in p.part == mailId && f.entries.contains { e in e.mail == p.id && !e.gone && (FolderBill.of(e) != nil || BillSide.of(e) != nil) } }
        if paperBill { return }
        let mine = f.entries.filter { $0.mail == mailId && ($0.fix == nil || $0.fix == .gone) }
        if !mine.isEmpty { f.entries.removeAll { e in mine.contains { $0.id == e.id } } }
        f.mails = f.mails.map { m in var m = m; if m.id == mailId { m.read = false; m.why = nil }; return m }
        settle(f)
    }
    @discardableResult private func change(_ f: Folder, _ id: Int, _ to: (inout FolderEntry) -> Void) -> [FolderEntry] {
        var all = f.entries
        guard let i = all.firstIndex(where: { $0.id == id }) else { return [] }
        let old = all[i]
        to(&all[i])
        f.entries = all
        settle(f)
        return [old]
    }

    /// Puts in what a letter says, which counts like what a mail says.
    func add(_ f: Folder, _ new: [FolderEntry]) async {
        guard let cur = editable(f) else { return }
        let seeds = new.enumerated().map { i, e in var x = e; x.id = -(i + 1); return x }
        let res = await askMovedKeys(cur.entries + seeds, cur.mails, cur.told.movedSame)
        guard let live = editable(f) else { return }
        var added: [FolderEntry] = [], remap: [Int: Int] = [:]
        for (i, e) in new.enumerated() {
            var x = e; x.id = live.numbered(); added.append(x); remap[-(i + 1)] = x.id
        }
        live.entries += added
        storeMoved(live, res.answers, remap: remap)
        settle(live)
    }

    // MARK: Reading

    func settle(_ f: Folder) { followed(f); f.settle(zone); save() }
    /// The other open bills of Your bills that ask what the person answered for one of the same company, and those that do not any more, see `BillVendor.follow`.
    func followed(_ f: Folder) {
        guard f.isBills else { return }
        let all = f.entries
        guard all.contains(where: { e in FolderBill.of(e).map { !$0.follows.isEmpty || !BillVendor.answer($0).isEmpty } == true }) else { return }
        let new = BillVendor.follow(f.mails, all, zone: zone, today: Day(now(), zone))
        if new != all { f.entries = new }
    }
    /// The other bills that have the answer about the bill `entry`, see `BillVendor.others`, or nil when it counts for no other.
    func others(_ f: Folder, _ entry: Int) -> [String]? { BillVendor.others(f.entries, entry, today: Day(now(), zone)) }
    /// The person takes back their answer on the bill of step `entry`, also one that they gave for another bill of its company. Gives the entries as they were, for Undo with `undo(_:entries:)`.
    @discardableResult func takeBack(_ f: Folder, _ entry: Int) -> [FolderEntry] {
        guard f.state == .kept else { return [] }
        let old = f.entries, new = BillVendor.back(old, entry), has = Dictionary(new.map { ($0.id, $0) }) { a, _ in a }
        guard new != old else { return [] }
        f.entries = new
        settle(f)
        let was = old.filter { has[$0.id] != $0 }
        rejoined(f, after: was)
        return was
    }
    func save() { try? store.context.save() }
    private static func movedLive(_ entries: [FolderEntry], _ mails: [FolderMail]) -> [FolderEntry] {
        let out = Set(mails.filter { $0.place != .inside || FolderPapers.gone($0, mails) }.map(\.id))
        return entries.filter { $0.said || !out.contains($0.mail) }
    }
    private func movedPairs(_ entries: [FolderEntry], _ mails: [FolderMail]) -> [(FolderEntry, FolderEntry)] {
        let live = Self.movedLive(entries, mails).filter { $0.sure && ($0.kind == .appointment || $0.kind == .deadline) }
        let current = live.filter { $0.id > 0 && $0.current }, fresh = live.filter { $0.id < 0 }, all = current + fresh
        var out: [(FolderEntry, FolderEntry)] = []
        for a in all { for b in all {
            guard b.kind == a.kind, b.at > a.at, a.id < 0 || b.id < 0 else { continue }
            if a.kind == .appointment, let d = FolderCheck.date(a.value), d < Day(b.at, zone) { continue }
            if FolderState.equalMoved(a, b) { continue }
            out.append((a, b))
        } }
        return out
    }
    /// Asks the moved question for live pairs without a kept answer. Answers stay keyed by entry ids, and cancellation keeps what already came.
    private func askMovedKeys(_ entries: [FolderEntry], _ mails: [FolderMail], _ kept: [String: Bool]) async -> (answers: [String: Bool], cancelled: Bool) {
        var answers: [String: Bool] = [:]
        for (a, b) in movedPairs(entries, mails) {
            let k = FolderState.pairKey(a.id, b.id)
            if kept[k] != nil || answers[k] != nil { continue }
            if Task.isCancelled { return (answers, true) }
            if let yes = await moved(a, b) { answers[k] = yes }
            if Task.isCancelled { return (answers, true) }
        }
        return (answers, false)
    }
    private static func remapPairKey(_ key: String, _ remap: [Int: Int]) -> String? {
        let p = key.split(separator: ":", omittingEmptySubsequences: false).compactMap { Int($0) }
        guard p.count == 2 else { return nil }
        let a = p[0], b = p[1]
        if a < 0, remap[a] == nil { return nil }; if b < 0, remap[b] == nil { return nil }
        return FolderState.pairKey(remap[a] ?? a, remap[b] ?? b)
    }
    /// Keeps new answers by entry pair ids; an answer already kept is never changed.
    private func storeMoved(_ f: Folder, _ answers: [String: Bool], remap: [Int: Int] = [:]) {
        guard !answers.isEmpty else { return }
        var t = f.told, m = t.movedSame, changed = false
        for (k, yes) in answers {
            guard let rk = Self.remapPairKey(k, remap), m[rk] == nil else { continue }
            m[rk] = yes; changed = true
        }
        if changed { t.movedSame = m; f.told = t }
    }
    private func askMovedStore(_ f: Folder, _ entries: [FolderEntry], _ mails: [FolderMail]) async -> Bool {
        let res = await askMovedKeys(entries, mails, f.told.movedSame)
        storeMoved(f, res.answers)
        return res.cancelled
    }
    /// Forgets the kept answers of the entries `ids`, so a changed or dropped entry is asked again at the next read. That two steps are one task
    /// is asked only once, and holds also when the person words it anew.
    private func dropMoved(_ f: Folder, ids changed: Set<Int>) {
        let ids = changed.subtracting(f.entries.filter { $0.kind == .step }.map(\.id))
        guard !ids.isEmpty else { return }
        var t = f.told
        let m = t.movedSame.filter { k in
            let p = k.key.split(separator: ":", omittingEmptySubsequences: false).compactMap { Int($0) }
            return p.count != 2 || (!ids.contains(p[0]) && !ids.contains(p[1]))
        }
        if m.count != t.movedSame.count { t.movedSame = m; f.told = t }
    }
    /// Entries that hold now, with links to entries whose mail is out cleared as the page shows them.
    func liveEntries(_ id: UUID) -> [FolderEntry] {
        guard let f = store.folder(id) else { return [] }
        let moved = f.told.movedSame
        let settled = FolderPapers.counted(f.mails, FolderState.settle(f.entries, f.mails, zone: zone, sameTask: FolderState.answered(moved))).filter { !$0.gone }
        let ids = Set(settled.map(\.id))
        return settled.map { e in var e = e; if let r = e.replaced, !ids.contains(r) { e.replaced = nil }; return e }
    }
    /// An earlier version put two folders together and kept nowhere that two steps are one. When the step that hid both no longer does, it is
    /// asked once more.
    private func retwin(_ id: UUID, _ freed: [FolderEntry]) async {
        var answers: [String: Bool] = [:]
        for (i, a) in freed.enumerated() {
            for b in freed.dropFirst(i + 1) { if let yes = await same(a.words, b.words) { answers[FolderState.pairKey(a.id, b.id)] = yes } }
        }
        guard answers.values.contains(true), let f = open(id) else { return }
        storeMoved(f, answers)
        f.relink(Set(freed.map(\.id)), zone)
        save()
    }
    /// Gives the calendar mails that an earlier version read the day of their event, see `Invites.late`.
    private func invited(_ f: Folder) -> Bool {
        guard !f.isBills, store.shopPage(for: f.id)?.isOrder != true else { return false }
        let (add, drop) = Invites.late(f.mails, f.entries, zone)
        guard !add.isEmpty else { return false }
        f.entries = f.entries.filter { !drop.contains($0.id) } + add.map { e in var e = e; e.id = f.numbered(); return e }
        return true
    }
    /// The folder while it is open. Nothing is looked for and nothing is read for another one.
    private func open(_ id: UUID) -> Folder? { store.folder(id).flatMap { $0.state == .kept ? $0 : nil } }
    private func one(_ id: UUID) throws -> Folder { if let f = open(id) { f } else { throw CancellationError() } }

    /// Reads the mails of the folder that were not read yet, the oldest first, and then writes the sentences anew. `progress` gets how many of
    /// how many are done.
    func read(_ id: UUID, _ progress: (Int, Int) -> Void = { _, _ in }) async throws {
        guard let f = open(id), !f.isPeople else { return }
        // A waiting receipt is read by the small list, once, and not again by the page that opens.
        if store.shopWaiting(for: id) != nil { return }
        // A mail still marked as being read took the app down with it. It is not read again, so the reading goes on past it.
        if f.mails.contains(where: { $0.why == .reading && !$0.read }) {
            let at = now()
            f.mails = f.mails.map { old in var o = old; if o.why == .reading && !o.read { o.why = .unreadable; o.read = true; o.readAt = at }; return o }
            save()
        }
        let caught = invited(f)
        if f.gather() || caught { settle(f) }
        let opened = f.relink(zone)
        if !opened.isEmpty { save(); await retwin(id, opened.filter { $0.yours && $0.current && FolderBill.of($0) == nil }) }
        guard open(id) != nil else { return }
        await billsBack(f)
        guard open(id) != nil else { return }
        billsAgain(f)
        var pendingPaid: [BillMail.PaidRead] = []
        let todo = Self.unread(f)
        if f.isHealth {
            if !todo.isEmpty {
                progress(0, todo.count)
                do {
                    _ = try await copy(id, todo)
                } catch is CancellationError {
                    throw CancellationError()
                } catch {
                    try Task.checkCancellation()
                }
                try Task.checkCancellation()
                if let cur = open(id) {
                    let ids = Set(todo.map(\.id)), readAt = now()
                    cur.mails = cur.mails.map { old in
                        var o = old
                        if ids.contains(o.id) { o.read = true; o.readAt = readAt }
                        return o
                    }
                    save()
                }
                progress(todo.count, todo.count)
            }
            try await readHealth(id)
        } else if !todo.isEmpty {
            progress(0, todo.count)
            let files = try await copy(id, todo)
            pendingPaid = try await entries(id, todo.map(\.id), files, progress)
        }
        if open(id)?.isBills == true { try await sideBills(id, fresh: Set(todo.map(\.id))); await joinBills(id); settlePaid(id, pendingPaid); await sectionBills(id); subscribeBills(id); try await kindsAgain(id); await resolveMerchants?(id) }
        if let cur = open(id), !cur.isHealth {
            let st = FolderState(cur.mails, cur.entries, zone: zone)
            if cur.kindName == Folder.tripKind || !st.plans.isEmpty || st.trip != nil || st.dayTrip != nil {
                await termsRead(id)
                await cancelRead(id)
                await hintRead(id)
            }
        }
        await answeredAgain(id)
        await bringAgain(id)
        await numbersAgain(id)
        await owedRead(id, came: !todo.isEmpty)
        if open(id)?.said == "" { progress(0, 0); try await say(id) }
    }

    /// Checks already-read own mails against open non-visit, non-bill steps so reading order and
    /// upgrades never leave an answered step open. Pairs rejected by the decision model are kept
    /// in `FolderTold.answeredRead` so they are not asked again; pairs whose DONE/ANSWERED event
    /// was taken out are skipped without touching Undo; without an answer nothing is noted.
    func answeredAgain(_ id: UUID) async {
        guard store.shopPage(for: id)?.isOrder != true, let f = open(id), !f.isPeople else { return }
        let mails = f.mails
        let ownMails = mails.filter { $0.own && !$0.isPaper && $0.place == .inside && $0.read && !FolderRead.fresh($0.text).isBlank }
            .sorted { ($0.at, $0.id) < ($1.at, $1.id) }
        if ownMails.isEmpty { return }
        let state = FolderState(mails, f.entries, zone: zone)
        let candidates = state.openSteps.filter { $0.label != "visit" && FolderBill.of($0) == nil }
        if candidates.isEmpty { return }
        var checked = Set(f.told.answeredRead)
        for e in candidates {
            let since = max(e.at, e.mine ? e.fixed ?? e.at : e.at)
            for m in ownMails {
                if m.at <= since || !state.answers(e, m) { continue }
                let key = "\(e.id):\(m.id)"
                if checked.contains(key) || Self.goneAnswered(f.entries, e, m) { continue }
                guard let yes = await answered(e, m) else { return }
                guard !Task.isCancelled, let cur = open(id) else { return }
                if !yes {
                    checked.insert(key)
                    if !cur.told.answeredRead.contains(key) {
                        var t = cur.told; t.answeredRead.append(key); cur.told = t
                        save()
                    }
                    continue
                }
                let nowMails = cur.mails
                let nowState = FolderState(nowMails, cur.entries, zone: zone)
                guard let stillOpen = nowState.openSteps.first(where: { $0.id == e.id && $0.label != "visit" && FolderBill.of($0) == nil }) else { break }
                guard let stillMail = nowMails.first(where: { $0.id == m.id && $0.own && !$0.isPaper && $0.place == .inside && $0.read }) else { continue }
                let sinceNow = max(stillOpen.at, stillOpen.mine ? stillOpen.fixed ?? stillOpen.at : stillOpen.at)
                guard nowState.answers(stillOpen, stillMail), stillMail.at > sinceNow, !Self.goneAnswered(cur.entries, stillOpen, stillMail) else { continue }
                cur.entries.append(FolderEntry(id: cur.numbered(), kind: .event, label: FolderEntry.done, words: FolderState.did(stillOpen.words), quote: FolderEntry.answered, mail: stillMail.id, at: stillMail.at))
                cur.settle(zone)
                save()
                break
            }
        }
    }

    private static func goneAnswered(_ entries: [FolderEntry], _ e: FolderEntry, _ m: FolderMail) -> Bool {
        let want = FolderState.plain(FolderState.did(e.words))
        return entries.contains { d in
            d.gone && d.label == FolderEntry.done && d.mail == m.id && !d.said && !d.posted &&
                d.quote == FolderEntry.answered && FolderState.plain(d.words) == want
        }
    }

    /// Looks at the kept bills of an earlier version that ask about their sum, see `FolderBill.rechecked`, and at those that it made history of, see
    /// `billsBack`: a folder without a mailbox reads nothing by itself, so they do not wait for a reading. Nothing is written when there are
    /// none. Only the section of a bill that came back is asked, since the papers of a medical one are under the lock. The entries of a folder are looked through beside the main thread, since this runs at each start.
    func recheckBills() async {
        var back: [UUID] = []
        for f in store.everyFolder where f.isBills && f.state == .kept && f.hasEvents {
            let id = f.id, data = f.entryData
            if await Task.detached(operation: { Folder.entries(data).contains { FolderBill.turnedAway($0) != nil } }).value, let f = open(id), await billsBack(f) { back.append(id) }
        }
        recheckSums()
        for id in back { await sectionBills(id) }
    }
    func recheckSums() {
        var any = false
        for f in store.everyFolder where f.asks { if let l = FolderBill.rechecked(f.entries, f.mails) { f.entries = l; any = true } }
        if any { save() }
    }

    /// Asks once about each line of what to bring that was read before, or had no answer then, whether it is one, see `BringSame.brings`. What the
    /// person wrote, corrected or confirmed is not asked about. Without an answer it waits.
    func bringAgain(_ id: UUID) async {
        func open(_ e: FolderEntry) -> TermFact? { TermFact.of(e).flatMap { $0.topic == "bring" && !$0.asked && e.mail > 0 && !e.said && !e.added && e.fix == nil && !e.confirmed ? $0 : nil } }
        for e in self.open(id)?.entries ?? [] {
            guard let f = open(e) else { continue }
            guard let yes = await brings(f.summary) else { return }
            // The person may have changed it meanwhile, or put the folder away.
            guard !Task.isCancelled, let cur = self.open(id) else { return }
            guard let i = cur.entries.firstIndex(where: { $0.id == e.id }), open(cur.entries[i]) == f else { continue }
            var g = f; g.asked = true
            cur.entries[i].plan = (yes ? g : f.ruled).text
            if !yes { cur.settle(zone) }
            save()
        }
    }

    /// Asks once for each newest mail, and once more when the person said something, whether the others still owe something, see `FolderOwed`.
    /// A wait that no step and no promise tells of, in a folder whose mail was not read just now, gets a day of its own, so folders that were read
    /// before this question existed do not all ask for news at once.
    private func owedRead(_ id: UUID, came: Bool) async {
        guard store.shopPage(for: id) == nil, let f = open(id), !f.isBills else { return }
        let t = f.told, s = FolderState(f.mails, f.entries, zone: zone, cancels: t.cancels), l = FolderOwed.mails(s, after: t.unneeded), today = Day(now(), zone)
        guard let newest = l.last else { return }
        let told = FolderOwed.told(s, after: t.unneeded), last = told.last?.at, had = t.owed.flatMap { $0.mail == newest.id ? $0 : nil }
        if had?.yes != nil, had?.told == last { return }
        let waits = s.next?.yours == false || !s.promisedAll.isEmpty, age = s.day(newest.at)
        guard waits || age >= today.plus(days: -FolderOwed.old) else { return }
        let from = had?.from ?? (came && age >= today.plus(days: -FolderOwed.days) ? today.iso : nil)
        // The day of the last word and not of now: weeks later a refund would be taken for paid.
        let said = await owes(FolderOwed.state(f.shown, s.day(max(newest.at, last ?? newest.at)), l, told, day: s.day)), sent = Array(l.suffix(FolderOwed.mails))
        guard !Task.isCancelled, let cur = open(id) else { return }
        var new = Owed(mail: newest.id, yes: said?.yes, from: from, told: last)
        if let said { new.since = sent.indices.last { !said.adverts.contains($0 + 1) }.map { sent[$0].at } ?? newest.at }
        if from == nil, !waits, said?.yes == true { new.from = FolderOwed.free(today, Set(store.folders.filter { $0.state == .kept }.compactMap { $0.told.owed?.from })).iso }
        guard new != cur.told.owed else { return }
        cur.told.owed = new
        // The sentences may say that the others have the turn.
        if new.yes == false, s.next?.yours == false { cur.said = "" }
        save()
    }

    /// Goes once through the numbers that an earlier version read, when register numbers, hotlines and penalties of a terms paper still counted
    /// as the person's. The questions are those of a new reading, see `FolderRead.own`. What the person wrote, corrected or confirmed is not
    /// asked about. One paper after the other is settled and noted, so it goes on where it stopped, and without an answer it waits.
    func numbersAgain(_ id: UUID) async {
        guard store.shopPage(for: id) == nil, let f = open(id) else { return }
        func old(_ e: FolderEntry) -> Bool { e.kind == .number && e.mail > 0 && e.message == nil && !e.said && !e.added && e.fix == nil && !e.confirmed }
        let byMail = Dictionary(grouping: f.entries.filter(old), by: \.mail), done = Set(f.told.numbersRead)
        for m in f.mails where m.read && byMail[m.id] != nil && !done.contains(m.id) && (m.readAt ?? .distantPast) < numbersBefore {
            var all = false
            if m.isPaper { guard let yes = await generic(FolderRead.generic(m)) else { return }; all = yes }
            var drop = Set<Int>()
            for e in byMail[m.id] ?? [] {
                if all { drop.insert(e.id); continue }
                guard let mine = await personal(FolderRead.personal(f.shown, e)) else { return }
                if !mine { drop.insert(e.id) }
            }
            // The person may have changed one meanwhile, or put the folder away.
            guard !Task.isCancelled, let cur = open(id) else { return }
            if cur.entries.contains(where: { drop.contains($0.id) && old($0) }) { cur.entries.removeAll { drop.contains($0.id) && old($0) }; cur.settle(zone) }
            if !cur.told.numbersRead.contains(m.id) { cur.told.numbersRead.append(m.id) }
            save()
        }
    }
    private func terms(_ f: Folder, _ told: [CancelTold]) -> AgreementTerms.Result {
        AgreementTerms.of(FolderPapers.counted(f.mails, f.entries), mails: f.mails, zone: zone, told: told)
    }
    /// Asks the decision model once which ticket a mail cancels that does not say so. Where it is not sure, the page asks the person.
    func cancelRead(_ id: UUID) async {
        guard let f = open(id) else { return }
        for a in terms(f, f.told.cancels).cancels where a.fresh {
            // Without an answer of the model it is a question for the person.
            let hit = await cancelled(a, open(id)?.mails.first { $0.id == a.mail.id }?.text ?? "").flatMap { TicketCancel.pick(a, $0) }
            guard !Task.isCancelled, let cur = open(id) else { return }
            // The person may have said something meanwhile, about this mail or about its tickets.
            guard terms(cur, cur.told.cancels).cancels.contains(where: { $0.fresh && $0.mail.id == a.mail.id }) else { continue }
            setCancels(cur, cur.told.cancels + [CancelTold(mail: a.mail.id, ticket: hit?.paper ?? 0, order: hit?.order ?? "", by: hit == nil ? CancelTold.ask : CancelTold.model)])
        }
    }
    private func setCancels(_ f: Folder, _ l: [CancelTold]) {
        guard l != f.told.cancels else { return }
        f.told.cancels = l; f.said = ""
        save()
    }
    /// The person says which `ticket` a `mail` cancels, or none of them. Gives what was settled before, for `undoCancels`.
    @discardableResult func cancels(_ f: Folder, mail: Int, _ ticket: TicketCancel.Ticket?) -> [CancelTold] {
        let old = f.told.cancels
        setCancels(f, old.filter { $0.mail != mail || $0.not && $0.ticket != ticket?.paper } + [CancelTold(mail: mail, ticket: ticket?.paper ?? 0, order: ticket?.order ?? "")])
        return old
    }
    /// Undo on a ticket marked as cancelled. What was chosen by the model or the person is open again, as a question. What the mail says itself
    /// does not hold for this ticket, whatever a later mail says. Gives what was settled before, for `undoCancels`.
    @discardableResult func stands(_ f: Folder, _ key: String) -> [CancelTold] {
        let old = f.told.cancels
        guard let m = terms(f, old).agreements.first(where: { $0.key == key })?.mark else { return old }
        var l = old
        // Each mail that marks it, so that no other one marks it again.
        for s in m.all {
            if !s.by.isEmpty { l = l.filter { $0.mail != s.mail || $0.not } + [CancelTold(mail: s.mail, ticket: m.ticket, order: m.order, by: CancelTold.ask)] }
            else if !l.contains(CancelTold(mail: s.mail, ticket: m.ticket, order: m.order, not: true)) { l.append(CancelTold(mail: s.mail, ticket: m.ticket, order: m.order, not: true)) }
        }
        setCancels(f, l)
        return old
    }
    /// Puts back what was settled before the person's last word about a cancelled ticket.
    func undoCancels(_ f: Folder, _ old: [CancelTold]) { setCancels(f, old) }

    /// When a ticket's terms name a departure day and time no booking of the folder has, reads that paper once more for its bookings with
    /// that day and time as the hint. Code only finds the missing time and compares it with the bookings; the model reads the booking from
    /// the paper. No booking is ever made from a term alone, and each source is asked once.
    func hintRead(_ id: UUID) async {
        guard let f = open(id) else { return }
        let state = FolderState(f.mails, f.entries, zone: zone)
        let missing = TripTickets.missing(AgreementTerms.of(state.given, mails: f.mails, zone: zone), state)
        guard !missing.isEmpty else { return }
        let bySource = Dictionary(grouping: missing, by: \.sourceId)
        let todo = f.mails.filter { m in bySource[m.id] != nil && m.hintAt.timeIntervalSince1970 <= 0 && m.place == .inside && !m.text.isBlank && FolderPapers.terms(m) && FolderPapers.ready(m, f.mails) }.sorted { $0.at < $1.at }
        guard !todo.isEmpty else { return }
        let m: FolderModel
        do { m = try await model() } catch { if Task.isCancelled { return }; return }
        let system = FolderRead.entries(language)
        for source in todo {
            guard let cur = open(id), let hints = bySource[source.id], !hints.isEmpty else { return }
            let pieces = [FolderRead.Piece(mail: source, text: source.text)]
            let input = FolderRead.input(cur.shown, pieces, zone: zone, known: FolderRead.known(FolderPapers.counted(cur.mails, cur.entries))) + "\n" + TripTickets.hint(hints)
            var parsed: [FolderEntry]?
            var failed = false
            do {
                for _ in 0..<2 {
                    let raw = try await m.ask(system, input)
                    parsed = FolderRead.parsed(raw, pieces, zone: zone)
                    if parsed != nil { break }
                }
            } catch {
                if Task.isCancelled { return }
                failed = true
            }
            if failed { continue }
            let got = parsed.map { TripTickets.onlyHint($0, hints) } ?? []
            let turned: [FolderEntry]
            if got.isEmpty {
                turned = []
            } else {
                let mailList = pieces.map(\.mail)
                let own = await FolderRead.own(await FolderOwed.handed(await FolderRead.turned(got) { line, task in await owner(line, task) }, mailList, { await asks($0) }), pieces,
                                               generic: { m in await generic(FolderRead.generic(m)) }, personal: { e in await personal(FolderRead.personal(cur.shown, e)) })
                let reviewed = await FolderRead.reviewed(own, mailList) { mail, entry in await mailCheck(mail, entry) }
                turned = await TripNumbers.asked(reviewed, needed)
            }
            guard let nowOpen = open(id) else { return }
            let existing = FolderPapers.counted(nowOpen.mails, nowOpen.entries)
            let fresh = turned.filter { e in !existing.contains { $0.kind == e.kind && $0.quote == e.quote && $0.label == e.label && $0.value == e.value && ($0.plan ?? "") == (e.plan ?? "") } }
                .map { e -> FolderEntry in
                    guard e.mail == source.id, !e.quote.isEmpty, FolderCheck.find(source.text, e.quote) == nil else { return e }
                    var x = e; x.doubt = .compare; return x
                }
            let joined = FolderPapers.fit(source, Bookings.join(source, fresh), nowOpen.mails, existing, zone: zone)
            nowOpen.mails = nowOpen.mails.map { o in var o = o; if o.id == source.id { o.hintAt = now() }; return o }
            if !joined.isEmpty {
                nowOpen.entries += joined.map { e in var e = e; e.id = nowOpen.numbered(); return e }
                settle(nowOpen)
            } else { save() }
        }
    }

    /// Matches verified creditor payment confirmations against open cases and records DONE events with proof.
    func settlePaid(_ id: UUID, _ reads: [BillMail.PaidRead]) {
        guard !reads.isEmpty, let f = open(id) else { return }
        let today = Day(now(), zone)
        var changed = false
        for r in reads {
            let state = FolderState(f.mails, f.entries.map(BillVendor.free), zone: zone)
            // A receipt that is its own case counts once; it does not also settle another case.
            if state.bills.contains(where: { $0.0.mail == r.mailId && $0.1.paper == BillPaper.receipt && $0.1.join != BillJoin.same }) { continue }
            let cases = BillCases.of(state, zone: zone, today: today)
            guard let hit = BillMail.matchPaid(r, cases: cases),
                  let step = state.bills.first(where: { $0.0.id == hit })?.0 else { continue }
            let paidDay = FolderCheck.date(r.day) ?? today
            let paidDate = max(Moment(paidDay, 720).date(zone), step.at.addingTimeInterval(0.001))
            let proof = BillMail.PaidProof(how: r.how, who: r.who, day: paidDay.iso, title: r.title, mail: r.mailId, step: step.id)
            var done = FolderEntry(id: f.numbered(), kind: .event, label: FolderEntry.done, words: FolderState.did(step.words), quote: r.quote, mail: r.mailId, at: paidDate)
            done.plan = BillMail.writePaid(proof)
            f.entries.append(done)
            changed = true
        }
        if changed { settle(f) }
    }

    /// Outcome of reading a shared bank statement once in memory. The statement is never persisted.
    struct StatementResult: Equatable, Sendable { var matches: [BillStatement.Match] = []; var serverError = false }

    /// Reads `statementText` once through the server model and matches outgoing payments to open cases. Never stores the statement.
    func checkStatement(_ id: UUID, text statementText: String) async -> StatementResult {
        guard let f = open(id), f.isBills else { return StatementResult() }
        let m: FolderModel
        do { m = try await model() } catch { return StatementResult(serverError: true) }
        let chunks = BillStatement.input(statementText, room: m.room)
        guard !chunks.isEmpty else { return StatementResult() }
        var payments: [BillStatement.Payment] = []
        for chunk in chunks {
            let raw: String
            do { raw = try await m.ask(BillStatement.read, chunk) } catch { return StatementResult(serverError: true) }
            payments += BillStatement.parse(raw, statementText: statementText)
        }
        let today = Day(now(), zone)
        let cases = BillCases.of(FolderState(f.mails, f.entries.map(BillVendor.free), zone: zone), zone: zone, today: today)
        return StatementResult(matches: BillStatement.match(payments, cases: cases))
    }

    /// Marks confirmed statement `matches` as paid with `how = statement`. Returns inserted entry ids for Undo.
    @discardableResult func applyStatementMatches(_ id: UUID, matches: [BillStatement.Match]) -> [Int] {
        guard !matches.isEmpty, let f = open(id) else { return [] }
        let today = Day(now(), zone)
        let state = FolderState(f.mails, f.entries.map(BillVendor.free), zone: zone)
        let openIds = Set(state.stepCards.map(\.id))
        var inserted: [Int] = []
        for m in matches where openIds.contains(m.caseId) {
            guard let step = state.bills.first(where: { $0.0.id == m.caseId })?.0 else { continue }
            let paidDay = FolderCheck.date(m.day) ?? today
            let paidDate = max(Moment(paidDay, 720).date(zone), step.at.addingTimeInterval(0.001))
            let proof = BillMail.PaidProof(how: BillMail.howStatement, day: paidDay.iso, step: step.id)
            var done = FolderEntry(id: f.numbered(), kind: .event, label: FolderEntry.done, words: FolderState.did(step.words), quote: m.quote, mail: 0, at: paidDate, fix: .mine, fixed: now())
            done.plan = BillMail.writePaid(proof)
            f.entries.append(done)
            inserted.append(done.id)
        }
        if !inserted.isEmpty { settle(f) }
        return inserted
    }

    /// Looks up the branch of each rental of a trip whose mails name the company and the town but no address, once per booking, and keeps what
    /// it found on the booking's entry. A later mail with an address stands in its place, see `FolderTrip.of`.
    func branches(_ id: UUID, _ web: some RentalBranch.Web) async {
        guard let f = open(id), f.kindName == Folder.tripKind else { return }
        let state = FolderState(f.mails, f.entries, zone: zone), today = Day(now(), zone), plans = Dictionary(f.entries.map { ($0.id, $0.plan) }) { a, _ in a }
        var done = Set<Int>()
        for st in FolderTrip.of(state, zone, least: 1, doubts: false)?.stops ?? [] where RentalBranch.wanted(st.leg, st.entry) && (state.place(st.entry)?.on ?? "").isEmpty && done.insert(st.entry.id).inserted {
            let p = await RentalBranch.find(st.leg.name, RentalBranch.town(st.leg), Providers.domain(state.mail(st.entry)?.sender ?? ""), today, web)
            // The folder may have changed while the web was asked: only the same booking, as it was, takes the place.
            guard let now = open(id) else { return }
            var all = now.entries
            guard let i = all.firstIndex(where: { $0.id == st.entry.id && $0.kind == .plan && $0.plan == plans[$0.id] }) else { continue }
            all[i].place = p
            now.entries = all
            save()
        }
    }

    /// Looks through the folder once for what each booking of the next two days lacks: its time, address, number or telephone. After that only
    /// when a new mail about it is there. What stands in a mail as the model says is kept with that mail, and all else stays open. A server that
    /// does not answer leaves it for the next time.
    func lookAhead(_ id: UUID) async {
        guard let f = open(id) else { return }
        let s = FolderState(f.mails, f.entries, zone: zone), start = now()
        for c in Ahead.of(s, zone).map(\.card) where !c.closed && !c.cancelled && !c.asks && c.at > start && c.at <= start + AheadLook.within {
            guard let e = s.given.first(where: { $0.id == c.entryId }), let cur = open(id) else { continue }
            let lacks = AheadLook.lacks(c), mails = AheadLook.about(c, e, s).sorted { $0.at < $1.at }
            guard !lacks.isEmpty, let newest = mails.map(\.id).max(), cur.told.looked[e.id] ?? 0 < newest else { continue }
            var found: [AheadLook.Found] = []
            do {
                let m = try await model()
                for pieces in FolderRead.batches(mails, room: m.room - AheadLook.ask.count) {
                    for _ in 0..<2 {
                        if let l = AheadLook.found(try await m.ask(AheadLook.ask, AheadLook.input(c, lacks, pieces, cur.shown, zone)), pieces, c, lacks) { found += l; break }
                    }
                }
            } catch { return }
            // The folder may have changed while the server read: only the same booking, as it was, takes it.
            guard let now = open(id), let i = now.entries.firstIndex(where: { $0.id == e.id }), now.entries[i].value == e.value, now.entries[i].plan == e.plan, !now.entries[i].mine, !now.entries[i].gone else { continue }
            let ids = Set(now.entries.map(\.id)), old = now.entries[i]
            now.told.looked = now.told.looked.filter { ids.contains($0.key) }.merging([e.id: newest]) { $1 }
            // An appointment keeps its one entry. A booking takes from another mail as from any that is read.
            let sure = AheadLook.sure(found), own = sure.filter { old.kind != .plan || $0.mail.id == old.mail }
            if !own.isEmpty { now.entries[i] = AheadLook.with(old, c, own) }
            for l in Dictionary(grouping: sure.filter { f in !own.contains(f) }, by: \.mail.id).sorted(by: { $0.key < $1.key }).map(\.value) {
                var new = AheadLook.with(old, c, l)
                new.id = now.numbered(); new.mail = l[0].mail.id; new.at = l[0].mail.at; new.quote = l[0].quote; new.doubt = nil; new.confirmed = false; new.replaced = nil
                now.entries.append(new)
            }
            if sure.isEmpty { save() } else { settle(now) }
        }
    }

    /// Reads the terms of each agreement paper in a trip folder with the separate focused `TermsRead.ask` call, one paper at a time.
    /// A failure is recorded on that source and never hides the other papers; a paper that yields nothing stores nothing.
    func termsRead(_ id: UUID, onlyIds: Set<Int>? = nil) async {
        guard let f = open(id) else { return }
        let all = f.mails
        let todo = all.filter { $0.place == .inside && $0.termsAt.timeIntervalSince1970 <= 0 && (onlyIds?.contains($0.id) ?? true) && FolderPapers.ready($0, all) && FolderPapers.terms($0) }.sorted { $0.at < $1.at }
        guard !todo.isEmpty else { return }
        let m: FolderModel
        do { m = try await model() } catch { if Task.isCancelled { return }; return }
        let system = TermsRead.ask(language: language)
        for source in todo {
            guard open(id) != nil else { return }
            if source.text.isBlank {
                if let cur = open(id) {
                    cur.mails = cur.mails.map { o in var o = o; if o.id == source.id { o.termsAt = now(); o.termsWhy = "unreadable" }; return o }
                    save()
                }
                continue
            }
            let text = source.text, chunks = TermsRead.pieces(text, room: max(600, m.room - 400))
            var found: [FolderEntry] = [], failed = ""
            for chunk in chunks {
                guard open(id) != nil else { return }
                let input = TermsRead.input(f.shown, source, text: chunk, zone: zone)
                var got: [FolderEntry]?
                for _ in 0..<2 where got == nil {
                    do {
                        let raw = try await m.ask(system, input)
                        got = TermsRead.parsed(raw, text: text, folderId: f.code, sourceId: source.id, at: source.at, zone: zone)
                    } catch {
                        if Task.isCancelled { return }
                        failed = TermsRead.reason(error); got = nil; break
                    }
                }
                if let got { found += got } else { if failed.isEmpty { failed = "server" }; break }
            }
            guard let cur = open(id) else { return }
            let existingNow = cur.entries, mailBy = Dictionary(cur.mails.map { ($0.id, $0) }) { a, _ in a }
            var linked: [FolderEntry] = []
            for var e in found {
                if var f = TermFact.of(e), f.topic == "bring", let yes = await brings(f.summary) { f.asked = true; e.plan = (yes ? f : f.ruled).text }
                guard let f = TermFact.of(e), f.agreementId.isEmpty, f.leg.isEmpty else { linked.append(e); continue }
                let candidates: [String] = existingNow.compactMap { x -> String? in
                    guard let tf = TermFact.of(x), !tf.agreementId.isEmpty, tf.agreementKind == f.agreementKind else { return nil }
                    guard mailBy[x.mail]?.sender.lowercased() == source.sender.lowercased() else { return nil }
                    return tf.agreementId
                }
                let unique = Array(Set(candidates))
                if unique.count == 1, await links(f, unique) == true, let id = unique.first {
                    var f2 = f; f2.agreementId = id
                    var e2 = e; e2.plan = f2.text
                    linked.append(e2)
                } else { linked.append(e) }
            }
            var seen = Set<String>()
            let existing = cur.entries.filter { $0.kind == .term && $0.mail == source.id }
            let fresh = linked.filter { e in
                let key = e.quote + "\u{0}" + e.label + "\u{0}" + e.value
                return seen.insert(key).inserted && !existing.contains { $0.quote == e.quote && $0.label == e.label && $0.value == e.value }
            }
            if failed.isEmpty, !fresh.isEmpty {
                cur.entries = cur.entries + fresh.map { var e = $0; e.id = cur.numbered(); return e }
            }
            cur.mails = cur.mails.map { o in var o = o; if o.id == source.id { o.termsAt = now(); o.termsWhy = failed }; return o }
            if failed.isEmpty, !fresh.isEmpty { settle(cur) } else { save() }
        }
    }

    /// Puts each bill of Your bills that has not been matched into its case, oldest first, by the table of `BillJoin`: the rows that code decides,
    /// then what the decision model says of the open cases, which only offers Compare. Nothing that fits makes a case of its own.
    /// Without `byModel` a paper that code does not decide waits for the next reading.
    func joinBills(_ id: UUID, byModel: Bool = true) async {
        guard let f = open(id) else { return }
        for first in Self.unmatched(f) {
            guard let f = open(id), let (info, groups) = Self.toMatch(f, first) else { continue }
            var got = info
            if let sure = Self.matched(info, groups) { got = sure } else {
                if !byModel { continue }
                let entries = f.entries.map(BillVendor.free)
                let open = Set(FolderState(f.mails, entries, zone: zone).stepCards.map(\.id))
                let candidates = BillJoin.candidates(groups.filter { open.contains($0.newest.id) })
                if !candidates.isEmpty, let head = BillJoin.follows(await follows(candidates, info)), groups.contains(where: { $0.head.id == head }) {
                    got.join = BillJoin.ask; got.ask = head; got.rule = 5
                } else { got.join = BillJoin.new }
            }
            // Not when the person answered while the model was asked.
            guard let f = open(id), let at = f.entries.firstIndex(where: { $0.id == first.id }), case var now = BillVendor.free(f.entries[at]), !now.gone, FolderBill.of(now)?.join.isEmpty == true else { continue }
            now.plan = FolderBill.write(got); f.entries[at] = now
            save()
        }
        if let f = open(id) { followed(f); save() }
    }
    /// The bills of `f` that have not been matched, oldest first. One that is none, as another of it was, waits until that one comes back.
    private static func unmatched(_ f: Folder) -> [FolderEntry] {
        f.entries.filter { FolderBill.of($0)?.follows != BillVendor.noBill }.map(BillVendor.free).filter { !$0.gone && FolderBill.of($0)?.join.isEmpty == true }.sorted { ($0.at, $0.id) < ($1.at, $1.id) }
    }
    /// The bill of `first` and the cases before it, or nil when it needs no match. A paper that follows is matched with the bills as they are without the answers of the person about others.
    private static func toMatch(_ f: Folder, _ first: FolderEntry) -> (FolderBill.Info, [BillJoin.Group])? {
        let entries = f.entries.map(BillVendor.free)
        guard let info = entries.first(where: { $0.id == first.id && !$0.gone }).flatMap(FolderBill.of), info.join.isEmpty, !BillSide.asks(info) else { return nil }
        return (info, BillJoin.groups(entries.filter { !$0.gone && $0.id != first.id && ($0.at, $0.id) < (first.at, first.id) }
            .sorted { ($0.at, $0.id) < ($1.at, $1.id) }.compactMap { e in FolderBill.of(e).flatMap { BillSide.asks($0) ? nil : (e, $0) } }))
    }
    /// What the table of `BillJoin` says of `info`, or nil when code does not decide it.
    private static func matched(_ info: FolderBill.Info, _ groups: [BillJoin.Group]) -> FolderBill.Info? {
        var got = info
        switch BillJoin.match(info, groups) {
        case .same(let head, let rule): got = BillJoin.joined(info, groups.first { $0.head.id == head }!, rule: rule)
        case .ask(let head, let rule): got.join = BillJoin.ask; got.ask = head; got.rule = rule
        case .none: return nil
        }
        // A paper of a case has the section of the case.
        if got.into + got.part != 0, let g = groups.first(where: { $0.all.contains { $0.id == got.into + got.part } }), !g.head.info.section.isEmpty {
            var leads = BillSections.leads(g.all.map(\.info)); leads.creditor = g.head.info.creditor
            got = BillSections.joined(got, leads)
        }
        return got
    }
    /// What came once more of a bill that is one again is matched with it at once, where code decides it.
    private func rejoined(_ f: Folder, after old: [FolderEntry]) {
        guard old.contains(where: { FolderBill.of($0).map { $0.told == BillVendor.noBill || $0.follows == BillVendor.noBill } == true }) else { return }
        for first in Self.unmatched(f) {
            guard let (info, groups) = Self.toMatch(f, first), let got = Self.matched(info, groups), let at = f.entries.firstIndex(where: { $0.id == first.id }) else { continue }
            f.entries[at] = BillVendor.free(f.entries[at]); f.entries[at].plan = FolderBill.write(got)
        }
        followed(f); save()
    }

    /// Fills the subscription fields of a case from a contract paper added later: a paper whose model reading kept subscription entries is
    /// matched to the newest subscription case of the same provider, and those fields fill the blanks. The model entries are then spent.
    func subscribeBills(_ id: UUID) {
        guard let f = open(id) else { return }
        let papers = Set(f.entries.filter { $0.kind == .subscription && $0.doubt == nil && !$0.gone }.map(\.mail))
        for paper in papers {
            guard let cur = open(id), let said = Optional(BillSubs.read(cur.entries, paper: paper)), !said.provider.isEmpty else { continue }
            let key = BillSections.payeeKey(said.provider)
            let target = cur.entries.filter { !$0.gone }.sorted { ($0.at, $0.id) < ($1.at, $1.id) }.last { e in
                guard let info = FolderBill.of(e) else { return false }
                let pick = BillSections.of(info, cur.mails.first { $0.id == e.mail }?.text ?? "")
                return pick.section == BillSections.subscriptions && (BillSections.payeeKey(info.payee) == key || BillSections.payeeKey(info.creditor) == key)
            }
            guard let target, let at = cur.entries.firstIndex(where: { $0.id == target.id && !$0.gone }), var fresh = FolderBill.of(cur.entries[at]) else { continue }
            fresh.sub = fresh.sub.merged(said)
            cur.entries[at].plan = FolderBill.write(fresh)
            for i in cur.entries.indices where cur.entries[i].kind == .subscription && cur.entries[i].mail == paper && !cur.entries[i].gone { cur.entries[i].fix = .gone }
            save()
        }
    }

    /// Once after the update that learned to read what a subscription is for: the newest two bills of each provider are asked about again, with the
    /// words of any reading, so that a person who has bills for months does not wait for the next ones. Only blank fields of the subscription are
    /// filled, and on a bill that the person put a word on only the kind. It is quiet: without an answer it is tried with a later look, `kinds` times
    /// at most.
    private func kindsAgain(_ id: UUID) async throws {
        guard let f = open(id), f.told.kinds < Self.kinds else { return }
        let tries = f.told.kinds, today = Day(now(), zone)
        func note(_ n: Int) { guard let f = store.everyFolder.first(where: { $0.id == id }) else { return }; var t = f.told; t.kinds = n; f.told = t; save() }
        let cases = BillCases.of(FolderState(f.mails, f.entries.map(BillVendor.free), zone: zone, today: today), zone: zone, today: today).filter { $0.section == BillSections.subscriptions && !$0.medical }
        var seen = Set<Int>()
        func day(_ c: BillCase) -> String { (c.paid ?? c.due)?.iso ?? "" }
        let newest = Dictionary(grouping: cases, by: { BillSections.payeeKey($0.name) }).values.flatMap { l in l.sorted { a, b in (day(a), a.id) > (day(b), b.id) }.prefix(2) }
        let todo: [FolderMail] = newest.filter { ($0.info.sub.kind ?? "").isEmpty }.sorted { $0.id < $1.id }.compactMap { c in
            guard let e = f.entries.first(where: { $0.id == c.id }), let m = f.mails.first(where: { $0.id == e.mail }), !m.text.isBlank, FolderPapers.ready(m, f.mails), seen.insert(m.id).inserted else { return nil }
            return m
        }
        guard !todo.isEmpty else { note(Self.kinds); return }
        do {
            let m = try await model(), system = FolderRead.entries(language)
            for mail in todo {
                // A long paper is asked in parts, and its first one says what it is for.
                guard let batch = FolderRead.batches([mail], room: m.room).first else { continue }
                guard let got = FolderRead.parsed(try await m.ask(system, FolderRead.input(f.shown, batch, zone: zone)), batch, zone: zone) else { continue }
                let said = BillSubs.read(got, paper: mail.id, sender: mail.sender)
                guard let cur = open(id) else { return }
                for at in cur.entries.indices where cur.entries[at].mail == mail.id && !cur.entries[at].gone {
                    guard var i = FolderBill.of(cur.entries[at]), (i.sub.kind ?? "").isEmpty else { continue }
                    if cur.entries[at].fix == nil, !cur.entries[at].confirmed { i.sub = said.merged(i.sub) } else { i.sub.kind = said.kind }
                    cur.entries[at].plan = FolderBill.write(i)
                }
                save()
            }
            note(Self.kinds)
        } catch { try Task.checkCancellation(); note(tries + 1) }
    }

    /// The person's answer to Compare for the bill of step `entry`: `same` joins it to the case that it was compared with, else it stays a case of
    /// its own, unless an older bill has its number too: that one is asked about next. A late bill and the direct debit that may have paid it are asked about without a word on their steps, so `other` names the second
    /// one: the debit joins the bill, or the bill keeps that it was not that. Gives the steps that changed as they were, for Undo with `undo(_:entries:)`, none when it was not asked about.
    @discardableResult func joinBill(_ f: Folder, step entry: Int, same: Bool, other: Int = 0) -> [FolderEntry] {
        guard let at = f.entries.firstIndex(where: { $0.id == entry && !$0.gone }), var info = FolderBill.of(f.entries[at]) else { return [] }
        guard info.join == BillJoin.ask else {
            let today = Day(now(), zone), paid = FolderState(f.mails, f.entries.map(BillVendor.free), zone: zone).groups
            let asked = BillCases.of(FolderState(f.mails, f.entries, zone: zone, today: today), zone: zone, today: today).contains { $0.compare.map { $0.rule == BillJoin.paidTwice && $0.step == entry && $0.there.step == other } == true }
            func whole(_ id: Int) -> BillJoin.Group? { paid.first { $0.all.contains { $0.id == id } } }
            if asked, let here = whole(entry), let there = whole(other), let last = f.entries.firstIndex(where: { $0.id == here.head.id }) {
                // Two paid bills that may be one: the later is a paper of the earlier, or both stay and nobody asks again.
                let old = f.entries[last]
                var i = here.head.info
                if same { i.join = BillJoin.same; i.into = there.head.id; i.ask = 0; i.rule = 0; i = BillSections.joined(i, there.head.info) }
                else { i.join = BillJoin.new; i.into = 0; i.ask = there.head.id; i.rule = BillJoin.paidTwice }
                f.entries[last].plan = FolderBill.write(i)
                followed(f); save()
                return [old]
            }
            guard let second = f.entries.firstIndex(where: { $0.id == other && !$0.gone }), let more = FolderBill.of(f.entries[second]), BillPaper.settled.contains(info.paper) != BillPaper.settled.contains(more.paper) else { return [] }
            let taken = BillPaper.settled.contains(info.paper), debit = taken ? at : second, bill = taken ? second : at
            var d = taken ? info : more, b = taken ? more : info
            let old = f.entries[same ? debit : bill]
            if same {
                d.join = BillJoin.same; d.into = f.entries[bill].id; d.ask = 0; d.rule = 0; d = BillSections.joined(d, b)
                f.entries[debit].plan = FolderBill.write(d)
            } else { b.apart = true; f.entries[bill].plan = FolderBill.write(b) }
            followed(f); save()
            return [old]
        }
        let old = f.entries[at]
        let free = f.entries.map(BillVendor.free), head = free.first { $0.id == info.ask && !$0.gone }.flatMap(FolderBill.of)
        let groups = FolderState(f.mails, free, zone: zone).groups
        /// Keeps the accounts of the bill that this one is not, and gives the next one to ask about.
        func refuse() -> (head: Int, rule: Int)? {
            info.refused += BillJoin.accounts(info.ask, groups).filter { !info.refused.contains($0) }
            return BillJoin.next(entry, info, not: info.ask, groups)
        }
        let ask = info.ask
        var held: [FolderEntry] = []
        if same, let head, let into = groups.first(where: { $0.all.contains { $0.id == ask } }) {
            if !BillJoin.lowers(info), into.items.count == 1, var paid = Optional(into.items[0].info), BillJoin.lowers(paid), BillJoin.less(paid, info), let receipt = f.entries.firstIndex(where: { $0.id == into.items[0].id }) {
                // What is for a part came before its bill, so the bill stays the one to pay and the paper is with it.
                let before = [old, f.entries[receipt]], leads = paid
                paid.join = BillJoin.new; paid.into = 0; paid.ask = 0; paid.part = entry; f.entries[receipt].plan = FolderBill.write(paid)
                if let word = groups.first(where: { $0.all.contains { $0.id == entry } })?.told.first(where: { BillJoin.of($0, into.items[0]) }) { info.parts.removeAll { Double($0.at) / 1000 == word.at } }
                info.join = BillJoin.new; info.ask = 0; info.rule = 0; f.entries[at].plan = FolderBill.write(BillSections.joined(info, leads))
                followed(f); save()
                return before
            }
            // The person told the part while its paper was asking, so the paper takes the place of the word.
            let word = into.told.first { BillJoin.of($0, .init(id: entry, info: info, at: old.at.timeIntervalSince1970)) }
            info = BillJoin.joined(info, into, rule: 0)
            if info.join == BillJoin.same { info.into = ask }
            info = BillSections.joined(info, head)
            if let word, info.part != 0 {
                for n in f.entries.indices where into.all.contains(where: { $0.id == f.entries[n].id }) {
                    guard var i = FolderBill.of(f.entries[n]), i.parts.contains(where: { Double($0.at) / 1000 == word.at }) else { continue }
                    held.append(f.entries[n]); i.parts.removeAll { Double($0.at) / 1000 == word.at }; f.entries[n].plan = FolderBill.write(i)
                }
            }
        } else if !same, let more = refuse() {
            info.ask = more.head; info.rule = more.rule
        } else {
            info.join = BillJoin.new
            if info.rule != BillJoin.settles { info.ask = 0 }
        }
        f.entries[at].plan = FolderBill.write(info)
        followed(f); save()
        return held + [old]
    }

    /// Marks a recurring series as "Not recurring", returning the previous `FolderTold` snapshot for Undo.
    @discardableResult func setNotRecurring(_ f: Folder, seriesKey: String, notRecurring: Bool = true) -> FolderTold {
        let old = f.told
        var t = old
        if notRecurring {
            if !t.notRecurringSeries.contains(seriesKey) { t.notRecurringSeries.append(seriesKey) }
        } else {
            t.notRecurringSeries.removeAll { $0 == seriesKey }
        }
        f.told = t
        save()
        return old
    }

    /// Splits one bill step out of its recurring series, returning the previous `FolderTold` snapshot for Undo.
    @discardableResult func setSplitSeriesBill(_ f: Folder, step: Int, split: Bool = true) -> FolderTold {
        let old = f.told
        var t = old
        if split {
            if !t.splitSeriesBills.contains(step) { t.splitSeriesBills.append(step) }
        } else {
            t.splitSeriesBills.removeAll { $0 == step }
        }
        f.told = t
        save()
        return old
    }

    /// Overrides auto-pay for a recurring merchant/currency series (`true` = Auto-pay, `false` = Pay by hand).
    @discardableResult func setAutoPaySeries(_ f: Folder, key: String, on: Bool?) -> FolderTold {
        let old = f.told
        var t = old
        t.autoPaySeries[key] = on
        f.told = t
        save()
        return old
    }

    /// Saves a category override or cached resolution for a normalized `merchantKey`, returning previous `FolderTold` for Undo.
    @discardableResult func setMerchantCategory(
        _ f: Folder,
        merchantKey: String,
        category: BillCategories.ShelfKey,
        source: String = BillCategories.sourceYou,
        confidence: Double = 1.0
    ) -> FolderTold {
        let old = f.told
        guard !merchantKey.isEmpty else { return old }
        var t = old
        t.merchantCategories[merchantKey] = BillCategories.CategoryEntry(
            category: category.rawValue,
            source: source,
            confidence: confidence,
            updatedAt: now().timeIntervalSince1970
        )
        f.told = t
        save()
        return old
    }

    /// Restores a previous `FolderTold` snapshot for Undo.
    func restoreTold(_ f: Folder, _ old: FolderTold) {
        f.told = old
        save()
    }

    /// Gives each bill of Your bills that has no section one, the oldest first: that of an earlier bill of the same payee that the person moved,
    /// else what the decision model says of the facts on its paper. With no answer nothing is kept, and the page draws the reading rules'
    /// section until one comes.
    func sectionBills(_ id: UUID) async {
        guard let f = open(id) else { return }
        let todo = f.entries.filter { !$0.gone && (FolderBill.of($0) ?? BillSide.of($0))?.section.isEmpty == true }.sorted { ($0.at, $0.id) < ($1.at, $1.id) }
        for first in todo {
            // An invoice that the person sent has one for the lock alone, as it may be of a treatment.
            guard let f = open(id), let info = FolderBill.of(first) ?? BillSide.of(first) else { return }
            let out = BillSide.of(first) != nil
            let earlier = f.entries.filter { !$0.gone && $0.id != first.id && ($0.at, $0.id) < (first.at, first.id) }.sorted { ($0.at, $0.id) < ($1.at, $1.id) }.compactMap(FolderBill.of)
            let pick: BillSections.Pick
            let facts = BillSections.facts(info.payee, f.mails.first { $0.id == first.mail }.map { FolderPapers.speaker($0, f.mails).text } ?? "")
            if let followed = BillSections.follow(info.payee, earlier) { pick = followed }
            else if let said = BillSections.pick(await section(facts)) { pick = said }
            else { continue }
            let owed = !out && info.creditor.isEmpty ? BillVisit.creditor(facts, await creditor(facts)) : info.creditor
            // Not when the person moved it while the model was asked.
            guard let f = open(id), let at = f.entries.firstIndex(where: { $0.id == first.id && !$0.gone }), var kept = FolderBill.of(f.entries[at]) ?? BillSide.of(f.entries[at]), kept.section.isEmpty else { continue }
            kept.section = pick.section; kept.how = pick.how; kept.creditor = owed
            if BillSide.of(f.entries[at]) != nil { f.entries[at].words = BillSide.words(kept) }
            f.entries[at].plan = FolderBill.write(kept)
            save()
        }
        if let f = open(id) { followed(f); save() }
    }

    /// How many bills of an earlier version are asked about in one reading, see `sideBills`.
    private static let oldSides = 5
    /// How often the bills without a kind are asked about, see `kindsAgain`.
    static let kinds = 3

    /// Asks the server's model once about each open bill of Your bills whose side the person is on and whether its money was taken, and about a
    /// paid one that lacks its name, sum or day, see `BillSide`. All that came with the mails and papers `fresh`, and of those that an earlier
    /// version kept a few at a time. Without an answer a bill waits for the next reading.
    func sideBills(_ id: UUID, fresh: Set<Int>) async throws {
        guard let f = open(id) else { return }
        let state = FolderState(f.mails, f.entries.map(BillVendor.free), zone: zone), texts = Dictionary(f.mails.map { ($0.id, $0.text) }) { a, _ in a }
        /// The bills whose case is not paid.
        func unpaid(_ s: FolderState) -> Set<Int> {
            let open = Set(s.stepCards.map(\.id))
            return Set(s.groups.filter { open.contains($0.newest.id) }.flatMap { $0.all.map(\.id) })
        }
        let cases = unpaid(state)
        let want = state.bills.filter { e, i in e.mail > 0 && e.fix == nil && !e.confirmed && BillSide.wants(i, texts[e.mail] ?? "") && (BillPaper.settled.contains(i.paper) || cases.contains(e.id)) }.map(\.0)
        let todo = want.filter { fresh.contains($0.mail) } + want.filter { !fresh.contains($0.mail) }.suffix(Self.oldSides)
        guard !todo.isEmpty else { return }
        let m: FolderModel
        do { m = try await model() } catch { try Task.checkCancellation(); return }
        let mails = Dictionary(f.mails.map { ($0.id, $0) }) { a, _ in a }, own = mail.boxes().map(\.address).filter { !$0.isBlank }
        func home(_ e: FolderEntry) -> FolderMail? { mails[e.mail].flatMap { p in p.isPaper ? p.part.flatMap { mails[$0] } : p } }
        // On one connection for each mailbox. To whom a mail went is not kept in the folder.
        final class Heads { var all: [Int: (to: [String], cc: [String])] = [:] }
        let heads = Heads()
        let senders = Dictionary(todo.compactMap(home).map { ($0.id, $0) }) { a, _ in a }
        for (box, l) in Dictionary(grouping: senders.values, by: \.box) where mail.reads(box) {
            do {
                try await mail.session(box) { server in
                    for m in l { if let got = try await server.get(all: true, m.uid), got.id == m.messageId { heads.all[m.id] = (BillSide.addresses(got.to), BillSide.addresses(got.parsed.header("cc"))) } }
                }
            } catch { try Task.checkCancellation() }
        }
        for first in todo {
            guard let paper = mails[first.mail], !paper.text.isBlank else { continue }
            let mail = home(first), head = mail.flatMap { heads.all[$0.id] }
            let facts = BillSide.Facts(paper: paper.text, own: own, day: Day(paper.at, zone), from: mail?.sender ?? "", name: mail?.name ?? "", to: head?.to ?? [], cc: head?.cc ?? [], subject: mail?.subject ?? "", words: paper.isPaper ? mail?.text ?? "" : "")
            let raw: String
            do { raw = try await m.ask(BillSide.reading, BillSide.input(facts, room: m.room)) } catch { try Task.checkCancellation(); return }
            var said = BillSide.parsed(raw, facts) ?? BillSide.Said()
            let offer = said.money == "will_be_taken" && !said.says.isEmpty && BillUnpaid.conditional(facts.paper, said.says)
            // Words that do not say it prove nothing, and neither do those that nobody could judge: the person is asked then.
            if !said.says.isEmpty, FolderBill.of(first).map({ BillPaper.settled.contains($0.paper) }) != true, let q = BillSide.proof(said.money), await !proven(q, said.says) { said.says = "" }
            // An offer to take the money, if the person likes, is no word that it will be taken.
            if offer { said.says = "" }
            guard let f = self.open(id) else { return }
            // Not when the person said something of it while the model was asked.
            var entries = f.entries.map(BillVendor.free)
            guard let at = entries.firstIndex(where: { $0.id == first.id && !$0.gone && $0.plan == first.plan && !$0.confirmed }), let kept = FolderBill.of(entries[at]) else { continue }
            let here = FolderState(f.mails, entries, zone: zone), now = entries[at], settled = BillPaper.settled.contains(kept.paper)
            // Paid by a word of the person that came meanwhile.
            if !settled, !unpaid(here).contains(first.id) { continue }
            // The person said that it is not paid after this paper of it had come.
            let days = Dictionary(f.entries.map { ($0.id, $0.at) }) { a, _ in a }
            let owed = here.groups.first { $0.all.contains { $0.id == now.id } }?.all.contains { x in x.info.owed && (days[x.id] ?? now.at, x.id) >= (now.at, now.id) } == true
            var base = kept
            base.marked = kept.marked && !owed
            var i = BillSide.filled(base, said, facts)
            i.looked = true; i.marked = kept.marked; i.money = offer ? "" : said.money
            if settled, !BillPaper.settled.contains(i.paper) { i.codes = FolderBill.codes(paper) }
            let side = BillSide.side(i, said, facts, BillSide.known(entries))
            if side == .sent {
                entries[at] = BillSide.sent(entries[at], i, by: false, lock: locked(here).contains(now.id))
                entries = Self.left(entries, [first.id])
            } else {
                if side == .doubt, !BillPaper.settled.contains(i.paper) { i = BillSide.asked(i) }
                entries[at].plan = FolderBill.write(i); entries[at].words = FolderBill.words(i); entries[at].due = i.due
            }
            f.entries = entries
            settle(f)
        }
    }
    /// The steps of the bills whose papers are under the lock, see `BillCase.medical`.
    private func locked(_ s: FolderState) -> Set<Int> { Set(BillCases.of(s, zone: zone, today: Day(now(), zone)).filter(\.medical).flatMap { $0.papers.map(\.step) }) }
    /// `entries` with the bills that were matched with one of `gone`, which is no bill any more, to be matched again.
    private static func left(_ entries: [FolderEntry], _ gone: Set<Int>) -> [FolderEntry] {
        entries.map { e in
            guard !gone.contains(e.id), let i = FolderBill.of(e), gone.contains(i.into) || gone.contains(i.ask) else { return e }
            var x = e; x.plan = FolderBill.write(FolderBill.unmatched(i)); return x
        }
    }

    /// The person's answer to "Did you send this invoice?" for the entry `entry`, also later, from a bill or from an invoice that they sent. The
    /// other bills that wait for the same answer get it too, and after a no those that counted as sent by the earlier yes alone. Gives the entries as they were, for Undo with `undo(_:entries:)`, or none when nothing changed.
    @discardableResult func sentBill(_ f: Folder, _ entry: Int, sent: Bool) async -> [FolderEntry] {
        guard f.state == .kept else { return [] }
        let raw = f.entries, old = raw.map(BillVendor.free), mails = Dictionary(f.mails.map { ($0.id, $0) }) { a, _ in a }
        guard old.contains(where: { $0.id == entry && !$0.gone }) else { return [] }
        func text(_ e: FolderEntry) -> String { mails[e.mail]?.text ?? "" }
        func codes(_ e: FolderEntry) -> [String] { mails[e.mail].map(FolderBill.codes) ?? [] }
        let state = FolderState(f.mails, old, zone: zone), lock = sent ? locked(state) : [], own = mail.boxes().map(\.address).filter { !$0.isBlank }
        // A reminder of the person is about the same invoice, so a case goes as a whole.
        let all = sent ? state.groups.first { $0.all.contains { $0.id == entry } }?.all.map(\.id) ?? [] : [entry], whole = Set(all)
        // The one who wrote the invoice itself is the company of the person, and not a collector whose letter is about it.
        let bills = old.filter { whole.contains($0.id) }.compactMap(FolderBill.of)
        let issuer = (bills.first { $0.kind.isEmpty } ?? bills.first { $0.kind != BillJoin.collector }).map { BillSections.payeeKey($0.payee) }
        func told(_ e: FolderEntry) -> FolderEntry? {
            let i = FolderBill.of(e)
            if sent { return i.flatMap { BillSide.sent(e, $0, by: true, lock: lock.contains(e.id), issuer: $0.kind != BillJoin.collector && BillSections.payeeKey($0.payee) == issuer) } }
            return i.map { BillSide.paying(e, FolderBill.unmatched($0), text(e), codes(e)) } ?? BillSide.back(e, text(e), codes(e))
        }
        func untold(_ e: FolderEntry) -> FolderEntry {
            guard var i = FolderBill.of(e) else { return e }
            var x = e; i.side = ""; x.plan = FolderBill.write(i); return x
        }
        var changed = Dictionary(old.filter { whole.contains($0.id) }.compactMap(told).map { ($0.id, $0) }) { a, _ in a }
        guard !changed.isEmpty else { return [] }
        let known = BillSide.known(old.map { changed[$0.id] ?? $0 })
        let here = old.first { $0.id == entry }.flatMap { BillSide.of($0) ?? FolderBill.of($0) }
        for o in old where !whole.contains(o.id) && !o.gone {
            // One that the person did not answer themselves rests on their yes for its company, and the letter of somebody else on that for its invoice.
            if !sent, let x = BillSide.of(o), x.side.isEmpty || x.side == BillSide.with && here.map({ BillSide.about(x, $0) }) == true {
                switch BillSide.answered(x, known, own) {
                case .sent?: break
                case .pay?: changed[o.id] = BillSide.back(o, text(o), codes(o)).map(untold)
                default: changed[o.id] = BillSide.askedAgain(o)
                }
                continue
            }
            guard let x = FolderBill.of(o), BillSide.asks(x) else { continue }
            switch BillSide.answered(x, known, own) {
            case .sent?: changed[o.id] = BillSide.sent(o, x, by: false, lock: lock.contains(o.id))
            case .pay?: changed[o.id] = untold(BillSide.paying(o, x, text(o), codes(o)))
            default: break
            }
        }
        let back = changed.values.filter { FolderBill.of($0) != nil }, gone = Set(changed.values.filter { BillSide.of($0) != nil }.map(\.id))
        var entries = Self.left(old.map { changed[$0.id] ?? $0 }, gone)
        Self.rematch(&entries, back)
        f.entries = entries
        settle(f)
        let new = Dictionary(entries.map { ($0.id, $0) }) { a, _ in a }
        await joinBills(f.id, byModel: false)
        return raw.filter { o in new[o.id] != old.first { $0.id == o.id } }
    }

    /// The papers of the bill of step `entry`.
    private func whole(_ f: Folder, _ entry: Int) -> Set<Int> {
        Set(BillJoin.groups(f.entries.filter { !$0.gone }.compactMap { e in FolderBill.of(e).map { (e, $0) } }).first { $0.all.contains { $0.id == entry } }?.all.map(\.id) ?? [])
    }
    /// The person says that what stands on step `entry` is no bill, open or paid: it leaves the bills and the sums with all its papers, and so does what comes once more of it, see `BillVendor.noBill`.
    /// The mails and papers stay. Gives the entries as they were, for Undo with `undo(_:entries:)`.
    @discardableResult func notBill(_ f: Folder, step entry: Int) -> [FolderEntry] {
        let own = whole(f, entry), old = f.entries
        guard f.state == .kept, !own.isEmpty else { return [] }
        f.entries = Self.left(BillVendor.besides(old, own, zone: zone).map { e in
            guard own.contains(e.id) else { return e }
            var x = BillVendor.told(e, BillVendor.noBill)
            x.fixed = now(); x.confirmed = false
            return x
        }, own)
        settle(f)
        let new = Dictionary(f.entries.map { ($0.id, $0) }) { a, _ in a }
        return old.filter { new[$0.id] != $0 }
    }
    /// The person gives the bill of step `entry` the `name` that it is shown by, with all its papers. The one that was read, or a blank one, takes theirs away. Gives the entries as they were, for Undo with `undo(_:entries:)`.
    @discardableResult func nameBill(_ f: Folder, step entry: Int, name: String) -> [FolderEntry] {
        let own = whole(f, entry), state = FolderState(f.mails, f.entries, zone: zone), typed = MailText.header(name).trimmingCharacters(in: .whitespaces)
        guard f.state == .kept else { return [] }
        let read = f.entries.filter { own.contains($0.id) }.compactMap(FolderBill.of).map { FolderBill.who($0.creditor.isEmpty ? $0.payee : $0.creditor) }.first { !$0.isEmpty }, said = typed == read ? "" : typed
        var old: [FolderEntry] = []
        for at in f.entries.indices where own.contains(f.entries[at].id) {
            guard var i = FolderBill.of(f.entries[at]), i.named != said else { continue }
            old.append(f.entries[at])
            i.named = said; f.entries[at].plan = FolderBill.write(i)
            // The word of an old version that it is paid finds its bill by these words.
            if state.paidWords(f.entries[at]).isEmpty { f.entries[at].words = FolderBill.words(i) }
        }
        followed(f); save()
        return old
    }

    /// The person moves the bill of step `entry` to `section`, with all its papers. Gives their steps as they were, for Undo with `undo(_:entries:)`,
    /// none when there is no such bill. Later bills of that payee follow it.
    @discardableResult func moveBill(_ f: Folder, step entry: Int, to section: String) -> [FolderEntry] {
        guard BillSections.all.contains(where: { $0.key == section }), let g = BillJoin.groups(f.entries.filter { !$0.gone }.compactMap { e in FolderBill.of(e).map { (e, $0) } }).first(where: { $0.all.contains { $0.id == entry } }) else { return [] }
        let own = Set(g.all.map(\.id)), old = f.entries.filter { own.contains($0.id) }
        for at in f.entries.indices where own.contains(f.entries[at].id) {
            guard var info = FolderBill.of(f.entries[at]) else { continue }
            info.section = section; info.how = BillSections.person
            f.entries[at].plan = FolderBill.write(info)
        }
        followed(f); save()
        return old
    }

    /// The person's answer to "Do you pay all of this bill?" (and corrections from Who pays).
    enum ShareChoice: Equatable, Sendable { case all, part(String), nothing }

    /// Persists the person's answer to who pays an insurer-involved bill, preserving any verbatim quote and source mail.
    /// Returns the changed entries as they were for Undo, or empty when invalid (or when the bill is in the refund flow).
    @discardableResult func answerShare(_ f: Folder, step entry: Int, choice: ShareChoice) -> [FolderEntry] {
        guard f.state == .kept,
              let g = BillJoin.groups(f.entries.filter { !$0.gone }.compactMap { e in FolderBill.of(e).map { (e, $0) } }).first(where: { $0.all.contains { $0.id == entry } }) else { return [] }
        let src = g.shareSource ?? g.gateSource ?? g.newest
        let base = src.info
        guard !base.isRefundFlow else { return [] }
        let whole = base.wholeBill
        let totalCents = BillTotals.cents(whole)
        let coin = base.currency.trimmingCharacters(in: .whitespacesAndNewlines).uppercased()
        let shareAmount: String
        switch choice {
        case .all:
            guard !whole.isEmpty else { return [] }
            shareAmount = whole
        case .nothing:
            shareAmount = "0.00"
        case .part(let raw):
            guard let normalized = BillMail.typedAmount(raw), let cents = BillTotals.cents(normalized), cents > 0 else { return [] }
            if let totalCents, cents > totalCents { return [] }
            shareAmount = normalized
        }
        let own = Set(g.all.map(\.id))
        let old = f.entries.filter { own.contains($0.id) }
        for at in f.entries.indices where own.contains(f.entries[at].id) {
            guard var i = FolderBill.of(f.entries[at]), !i.isRefundFlow else { continue }
            i.totalAmount = i.wholeBill.isEmpty ? whole : i.wholeBill
            i.ownerShare = shareAmount
            i.ownerShareCurrency = coin.isEmpty ? i.currency.trimmingCharacters(in: .whitespacesAndNewlines).uppercased() : coin
            i.insurerInvolved = true
            i.shareStated = true
            if i.shareQuote.isEmpty { i.shareQuote = base.shareQuote }
            if i.shareSourceMail == 0 { i.shareSourceMail = base.shareSourceMail }
            if i.insurerName.isEmpty { i.insurerName = base.insurerName }
            if !i.typed.contains(FolderBill.share) { i.typed.append(FolderBill.share) }
            i.looked = true
            f.entries[at].plan = FolderBill.write(i)
            f.entries[at].words = FolderBill.words(i)
        }
        settle(f)
        return old
    }

    /// Marks an expected insurer refund on a paid-full bill as received while keeping full `cashPaid` in spend totals.
    /// Returns the changed entries as they were for Undo.
    @discardableResult func markRefundReceived(_ f: Folder, step entry: Int) -> [FolderEntry] {
        guard f.state == .kept,
              let g = BillJoin.groups(f.entries.filter { !$0.gone }.compactMap { e in FolderBill.of(e).map { (e, $0) } }).first(where: { $0.all.contains { $0.id == entry } }) else { return [] }
        let own = Set(g.all.filter { $0.info.isRefundFlow }.map(\.id))
        guard !own.isEmpty else { return [] }
        let old = f.entries.filter { own.contains($0.id) }
        for at in f.entries.indices where own.contains(f.entries[at].id) {
            guard var i = FolderBill.of(f.entries[at]), i.isRefundFlow else { continue }
            i.refundState = FolderBill.refundReceived
            f.entries[at].plan = FolderBill.write(i)
            f.entries[at].words = FolderBill.words(i)
        }
        settle(f)
        return old
    }

    /// The person says that they paid `amount` of the bill of step `entry`, so the rest stays open. Gives its step as it was, for Undo with
    /// `undo(_:entries:)`, or nil when that is no part of what is left.
    @discardableResult func partBill(_ f: Folder, step entry: Int, amount: String) -> FolderEntry? {
        let at = now(), day = Day(at, zone)
        guard let sum = BillMail.typedAmount(amount), let c = BillCases.of(FolderState(f.mails, f.entries, zone: zone), zone: zone, today: day).first(where: { $0.id == entry }), BillsPage.part(c, sum),
              let n = f.entries.firstIndex(where: { $0.id == entry && !$0.gone }), var info = FolderBill.of(f.entries[n]) else { return nil }
        let old = f.entries[n]
        info.parts.append(.init(amount: sum, day: day.iso, at: Int(at.timeIntervalSince1970 * 1000)))
        f.entries[n].plan = FolderBill.write(info)
        followed(f); save()
        return old
    }
    /// The person takes back what they said they paid of the bill of step `entry`. Gives the steps as they were, for Undo with `undo(_:entries:)`.
    /// With `amount` it is only the last part of that sum.
    @discardableResult func partBack(_ f: Folder, step entry: Int, amount: String = "") -> [FolderEntry] {
        guard let g = BillJoin.groups(f.entries.filter { !$0.gone }.compactMap { e in FolderBill.of(e).map { (e, $0) } }).first(where: { $0.all.contains { $0.id == entry } }) else { return [] }
        let parts = g.all.flatMap { x in x.info.parts.map { (step: x.id, part: $0) } }, sum = BillTotals.cents(amount)
        let last = parts.filter { BillTotals.cents($0.part.amount) == sum }.max { $0.part.at < $1.part.at }
        let own = amount.isEmpty ? Set(parts.map(\.step)) : Set([last?.step].compactMap(\.self)), old = f.entries.filter { own.contains($0.id) }
        for n in f.entries.indices where own.contains(f.entries[n].id) {
            guard var info = FolderBill.of(f.entries[n]) else { continue }
            if amount.isEmpty { info.parts = [] } else if let at = info.parts.lastIndex(where: { $0 == last?.part }) { info.parts.remove(at: at) }
            f.entries[n].plan = FolderBill.write(info)
        }
        followed(f); save()
        return old
    }

    /// The person says that the bill of step `entry`, of which nobody knew whether it is paid, is not paid yet: it is open with its day again.
    /// Gives the step as it was, for Undo with `undo(_:entries:)`, or nil when nothing was kept.
    @discardableResult func notPaidYet(_ f: Folder, step entry: Int) -> FolderEntry? {
        FolderState(f.mails, f.entries, zone: zone).unknownBills.contains(entry) ? owe(f, entry) : nil
    }
    private func owe(_ f: Folder, _ entry: Int) -> FolderEntry? {
        guard f.state == .kept, let at = f.entries.firstIndex(where: { $0.id == entry && !$0.gone }), case let free = BillVendor.free(f.entries[at]), var info = FolderBill.of(free) else { return nil }
        let old = f.entries[at]
        // Whether it is paid is answered by that.
        if info.why == FolderBill.paid || info.noPay == FolderBill.paid { info.check = false; info.why = ""; info.noPay = "" }
        info.owed = true; info = FolderBill.own(info, FolderBill.owed)
        f.entries[at] = free; f.entries[at].plan = FolderBill.write(info)
        followed(f); save()
        return old
    }
    /// "Not paid after all" for the bill `c`, of which `done` says that it is paid. A word about the bill of its mail stays, because it may be
    /// about another one. The bill keeps that it is not paid, so that no later look says otherwise, see `sideBills`. A copy of the bill that has a word of its own loses it too. Gives the entries as they were, for Undo with `undo(_:entries:)`.
    func unpaid(_ f: Folder, _ c: BillCase, _ done: FolderEntry) async -> [FolderEntry] {
        let state = FolderState(f.mails, f.entries, zone: zone), asked = state.asked, word = c.papers.lazy.compactMap({ asked[$0.step] }).first
        let all = (state.bills.first { $0.0.id == c.id }.map { state.paidWords($0.0).map(\.id) } ?? []).filter { $0 != done.id } + [done.id]
        var old: [FolderEntry] = []
        for id in all where id != word?.id { old += await takeOut(f, id) }
        return old + [owe(f, c.id)].compactMap(\.self)
    }

    /// Reads unread health papers and mails once more for medicines and diagnoses, checking every field against the source text. `phone` holds,
    /// by paper, the phone's own reading of a picture whose words the server read, so that the numbers of its medicines are read twice.
    func readHealth(_ id: UUID, onlyIds: Set<Int>? = nil, phone: [Int: String] = [:]) async throws {
        guard let f = open(id), f.isHealth else { return }
        let already = Set(f.told.health)
        let pending = f.mails.filter { $0.place == .inside && !$0.text.isBlank && FolderPapers.terms($0) && !already.contains($0.id) && (onlyIds?.contains($0.id) ?? true) }
        guard !pending.isEmpty else { return }

        let m: FolderModel
        do { m = try await model() } catch { try Task.checkCancellation(); return }
        let system = HealthRead.instructions(language)

        for mail in pending {
            try Task.checkCancellation()
            let input = MailText.wrap(
                id: "\(mail.id)",
                from: mail.isPaper ? "Paper" : mail.sender,
                subject: mail.subject,
                date: Day(mail.at, zone).iso,
                body: String(mail.text.prefix(m.room))
            )
            var got: HealthCheck.Result?
            for _ in 0..<2 where got == nil {
                let raw: String
                do {
                    raw = try await m.ask(system, input)
                } catch is CancellationError {
                    throw CancellationError()
                } catch {
                    try Task.checkCancellation()
                    break
                }
                got = await Self.beside { HealthCheck.checkOrNil(raw, page: mail.text) }
            }
            guard let checked = got else { continue }
            try Task.checkCancellation()

            guard let f = open(id) else { return }
            let letterDay = checked.date ?? Day(mail.at, zone)
            let letterAt = checked.date.map { Moment($0, 720).date(zone) } ?? mail.at
            let dateStr = checked.date?.iso ?? ""

            // The words may have gone to another row of the file, or be new ones by now. Then it is read again, or was.
            guard let home = (f.mails.first { $0.id == mail.id && $0.text == mail.text } ?? f.mails.first { $0.isPaper && $0.file != nil && $0.file == mail.file && $0.text == mail.text })?.id,
                  !f.told.health.contains(home) else { continue }

            let existing = f.entries
            var newEntries: [FolderEntry] = [], renewed: [Int: FolderEntry] = [:], met = Set<Int>()
            var diagIdsByCheckedIndex: [Int: Int] = [:]
            /// The entries that a first reading gave for `news`. Each takes the new values while the person has not touched it.
            func known(_ news: [FolderEntry]) -> [FolderEntry?] {
                let olds = HealthAgain.known(existing, news)
                for case (let new, let old?) in zip(news, olds) where met.insert(old.id).inserted { renewed[old.id] = HealthAgain.renewed(old, new) }
                return olds
            }
            let again = existing.contains { $0.mail == home && !$0.said && !$0.added }
            func unknown(_ news: [FolderEntry]) -> [FolderEntry] {
                let olds = known(news)
                return news.indices.filter { olds[$0] == nil && (!again || HealthAgain.first(news, $0) == $0) }.map { news[$0] }
            }

            let diagnoses = checked.diagnoses.map { d in
                var info = DiagnosisInfo()
                info.code = d.code
                info.certainty = d.certainty
                info.side = d.side
                info.chronic = d.chronic ? "letter" : ""
                info.chronicQuote = d.chronicQuote
                info.date = letterDay.iso
                return FolderEntry(
                    kind: .diagnosis,
                    words: d.translation,
                    value: d.words,
                    quote: d.quote,
                    mail: home,
                    at: letterAt,
                    doubt: .awaits,
                    confirmed: false,
                    plan: HealthRead.encode(info)
                )
            }
            for (i, (new, old)) in zip(diagnoses, known(diagnoses)).enumerated() {
                if let old { diagIdsByCheckedIndex[i] = old.id; continue }
                var entry = new
                entry.id = f.numbered()
                diagIdsByCheckedIndex[i] = entry.id
                newEntries.append(entry)
            }

            let findings = checked.findings.map { fn in
                FolderEntry(
                    kind: .finding,
                    words: fn.translation,
                    value: fn.words,
                    quote: fn.quote,
                    mail: home,
                    at: letterAt,
                    doubt: .awaits,
                    confirmed: false,
                    plan: HealthOrders.encodeFinding(FindingInfo(side: fn.side, area: fn.area, date: dateStr, paperKind: checked.paperKind))
                )
            }
            for new in unknown(findings) {
                var entry = new
                entry.id = f.numbered()
                newEntries.append(entry)
            }

            let care = checked.careSteps.map { cs -> FolderEntry in
                let isSafety = cs.kind == "safety_net"
                let dueStr = isSafety ? "" : (cs.due?.iso ?? "")
                return FolderEntry(
                    kind: isSafety ? .safetyNet : .careStep,
                    label: cs.kind,
                    words: cs.translation,
                    value: cs.words,
                    yours: !isSafety,
                    due: dueStr,
                    quote: cs.quote,
                    mail: home,
                    at: letterAt,
                    doubt: .awaits,
                    confirmed: false,
                    plan: HealthOrders.encodeCareStep(CareStepInfo(kind: cs.kind, due: dueStr, durationQuote: cs.durationQuote, date: dateStr, paperKind: checked.paperKind))
                )
            }
            for new in unknown(care) {
                var entry = new
                entry.id = f.numbered()
                newEntries.append(entry)
            }

            let referrals = checked.referrals.map { ref in
                FolderEntry(
                    kind: .person,
                    label: "referral",
                    words: ref.reason,
                    value: ref.kind,
                    quote: ref.quote,
                    mail: home,
                    at: letterAt,
                    confirmed: true,
                    plan: HealthPeople.encode(PersonInfo(code: ref.code))
                )
            }
            for new in unknown(referrals) {
                var entry = new
                entry.id = f.numbered()
                newEntries.append(entry)
            }

            let medicines = HealthPhoto.medicines(checked, mail: home, at: letterAt, phone: phone[mail.id], next: { f.numbered() }) { med in
                med.links.compactMap { diagIdx in diagIdsByCheckedIndex[diagIdx].map { MedicineLink(diagnosis: $0, by: "letter", day: letterDay.iso) } }
            }
            newEntries += unknown(medicines)

            if !renewed.isEmpty || !newEntries.isEmpty { f.entries = existing.map { renewed[$0.id] ?? $0 } + newEntries }
            var told = f.told
            told.health.append(home)
            f.told = told
            settle(f)
        }
    }

    /// Confirms a waiting health entry. A waiting medicine with the same name as a kept one merges empty fields into the kept medicine.
    @discardableResult func keepWaiting(_ f: Folder, entryId: Int) -> [FolderEntry] {
        var all = f.entries
        guard let idx = all.firstIndex(where: { $0.id == entryId && !$0.gone && $0.doubt == .awaits && !$0.confirmed }) else { return [] }
        let waiting = all[idx]
        if waiting.kind == .medicine,
           let keptIdx = all.firstIndex(where: {
               $0.id != waiting.id && $0.kind == .medicine && !$0.gone && ($0.doubt != .awaits || $0.confirmed)
                   && $0.value.trimmingCharacters(in: .whitespacesAndNewlines).lowercased() == waiting.value.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
           }) {
            let oldKept = all[keptIdx]
            let oldWaiting = all[idx]
            var keptInfo = HealthOrders.parseInfo(oldKept)
            let waitInfo = HealthOrders.parseInfo(oldWaiting)
            if all[keptIdx].words.isBlank, !waiting.words.isBlank { all[keptIdx].words = waiting.words }
            if keptInfo.perDay == nil, let pd = waitInfo.perDay { keptInfo.perDay = pd }
            if keptInfo.pack == nil, let pk = waitInfo.pack { keptInfo.pack = pk }
            if !keptInfo.asNeeded && waitInfo.asNeeded { keptInfo.asNeeded = true }
            let keptCourse = keptInfo.course.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
            let waitCourse = waitInfo.course.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
            // Never demote a legacy blank-course repeating medicine or attach short-term duration fields to it.
            let legacyRepeating = keptCourse.isEmpty && HealthOrders.repeats(keptInfo)
            let copyShortDuration = !legacyRepeating && keptCourse != HealthOrders.courseOngoing && waitCourse != HealthOrders.courseOngoing
            let copyOngoingQuote = (legacyRepeating || keptCourse == HealthOrders.courseOngoing) && waitCourse == HealthOrders.courseOngoing
            if keptCourse.isEmpty {
                if legacyRepeating {
                    if waitCourse == HealthOrders.courseOngoing { keptInfo.course = HealthOrders.courseOngoing }
                } else if !waitInfo.course.isEmpty {
                    keptInfo.course = waitInfo.course
                }
            }
            if copyShortDuration {
                if keptInfo.durationDays == nil, let dd = waitInfo.durationDays { keptInfo.durationDays = dd }
                if keptInfo.endDate.isEmpty, !waitInfo.endDate.isEmpty { keptInfo.endDate = waitInfo.endDate }
                if keptInfo.durationQuote.isEmpty, !waitInfo.durationQuote.isEmpty { keptInfo.durationQuote = waitInfo.durationQuote }
            } else if copyOngoingQuote, keptInfo.durationQuote.isEmpty, !waitInfo.durationQuote.isEmpty {
                keptInfo.durationQuote = waitInfo.durationQuote
            }
            let haveLinks = Set(keptInfo.links.map(\.diagnosis))
            for link in waitInfo.links where !haveLinks.contains(link.diagnosis) {
                keptInfo.links.append(link)
            }
            all[keptIdx].plan = HealthOrders.encode(keptInfo)
            all[idx].fix = .gone
            all[idx].fixed = now()
            all[idx].confirmed = false
            f.entries = all
            settle(f)
            return [oldKept, oldWaiting]
        } else {
            let old = all[idx]
            all[idx].confirmed = true
            f.entries = all
            settle(f)
            return [old]
        }
    }

    /// Toggles person-marked chronic status on a diagnosis row. Never overwrites a letter's chronic mark.
    @discardableResult func toggleChronic(_ f: Folder, entryIds: [Int]) -> [FolderEntry] {
        let idSet = Set(entryIds)
        var all = f.entries
        let matchingIndices = all.indices.filter { idSet.contains(all[$0].id) && all[$0].kind == .diagnosis && !all[$0].gone }
        guard !matchingIndices.isEmpty else { return [] }
        if matchingIndices.contains(where: { HealthRead.parseInfo(all[$0]).chronic == "letter" }) { return [] }
        let old = matchingIndices.map { all[$0] }
        let personIndices = matchingIndices.filter { HealthRead.parseInfo(all[$0]).chronic == "person" }
        if !personIndices.isEmpty {
            for i in personIndices {
                var info = HealthRead.parseInfo(all[i])
                info.chronic = ""
                all[i].plan = HealthRead.encode(info)
            }
        } else if let newestIdx = matchingIndices.max(by: {
            let da = HealthRead.parseInfo(all[$0]).date
            let db = HealthRead.parseInfo(all[$1]).date
            if da != db { return da < db }
            return all[$0].id < all[$1].id
        }) {
            var info = HealthRead.parseInfo(all[newestIdx])
            info.chronic = "person"
            all[newestIdx].plan = HealthRead.encode(info)
        }
        f.entries = all
        settle(f)
        return old
    }

    /// Links a medicine to a kept diagnosis with `by: "person"` and today's date.
    @discardableResult func linkMedicine(_ f: Folder, medicineId: Int, diagnosisId: Int, on: Day) -> [FolderEntry] {
        var all = f.entries
        guard let idx = all.firstIndex(where: { $0.id == medicineId && $0.kind == .medicine && !$0.gone }) else { return [] }
        let old = all[idx]
        var info = HealthOrders.parseInfo(old)
        info.links = [MedicineLink(diagnosis: diagnosisId, by: "person", day: on.iso)]
        all[idx].plan = HealthOrders.encode(info)
        f.entries = all
        settle(f)
        return [old]
    }
    /// Adds a person by hand to the People part.
    @discardableResult func addPerson(_ f: Folder, name: String, what: String, phone: String) -> FolderEntry {
        addTyped(f, FolderEntry(kind: .person, label: "person", words: what.trimmingCharacters(in: .whitespacesAndNewlines), value: name.trimmingCharacters(in: .whitespacesAndNewlines), quote: "Added by you", mail: 0, at: now(), plan: HealthPeople.encode(PersonInfo(phone: phone.trimmingCharacters(in: .whitespacesAndNewlines)))))
    }

    /// Sets Your GP, Preferred doctor or Pharmacy on a person row.
    @discardableResult func setPersonRole(_ f: Folder, entryId: Int, role: String) -> [FolderEntry] {
        var all = f.entries
        guard let i = all.firstIndex(where: { $0.id == entryId && $0.kind == .person && !$0.gone }) else { return [] }
        let old = all[i]
        var info = HealthPeople.parse(old)
        info.role = role
        all[i].plan = HealthPeople.encode(info)
        all[i].fix = .mine
        all[i].fixed = now()
        f.entries = all
        settle(f)
        return [old]
    }

    /// Saves the person's insurance answer in the practice entry, once.
    @discardableResult func savePracticeInsurance(_ f: Folder, insurance: String) -> [FolderEntry] {
        var all = f.entries
        let t = now()
        let visible = FolderPapers.counted(f.mails, f.entries)
        if let p = visible.first(where: { $0.kind == .person && $0.label == "practice" && !$0.gone }), let i = all.firstIndex(where: { $0.id == p.id }) {
            let old = all[i]
            var info = HealthOrders.parsePractice(old)
            info.insurance = insurance.trimmingCharacters(in: .whitespacesAndNewlines)
            all[i].plan = HealthOrders.encodePractice(info)
            all[i].fix = .mine
            all[i].fixed = t
            f.entries = all
            settle(f)
            return [old]
        }
        var info = PracticeInfo()
        info.insurance = insurance.trimmingCharacters(in: .whitespacesAndNewlines)
        let entry = FolderEntry(id: f.numbered(), kind: .person, label: "practice", words: "", value: "", quote: "", mail: 0, at: t, fix: .mine, fixed: t, plan: HealthOrders.encodePractice(info))
        f.entries = all + [entry]
        settle(f)
        return []
    }

    /// Adds a candidate card as a read row that goes after 30 days unless kept.
    @discardableResult func addCandidate(_ f: Folder, _ info: DoctorFind.CandidateInfo, at: Date = .now) -> FolderEntry {
        let entry = FolderEntry(
            id: f.numbered(), kind: .candidate,
            words: [info.kind, info.practice, info.address].filter { !$0.isBlank }.joined(separator: ", "),
            value: info.name.trimmingCharacters(in: .whitespacesAndNewlines),
            quote: "", mail: 0, at: at, confirmed: true,
            plan: DoctorFind.encodeCandidate(info)
        )
        f.entries = f.entries + [entry]
        settle(f)
        return entry
    }

    private func doctorPerson(_ f: Folder, _ info: DoctorFind.CandidateInfo, fallback: String, all: [FolderEntry]) -> FolderEntry? {
        let fallbackName = fallback.trimmingCharacters(in: .whitespacesAndNewlines)
        let name = info.name.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ? fallbackName : info.name.trimmingCharacters(in: .whitespacesAndNewlines)
        if name.isEmpty { return nil }
        let exists = all.contains { $0.kind == .person && $0.label != "practice" && $0.label != "patient" && $0.label != "referral" && !$0.gone && $0.value.trimmingCharacters(in: .whitespacesAndNewlines).caseInsensitiveCompare(name) == .orderedSame }
        if exists { return nil }
        let what = [info.kind, info.practice, info.address].map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }.filter { !$0.isEmpty }.joined(separator: ", ")
        let place = [info.practice, info.address].map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }.filter { !$0.isEmpty }.joined(separator: ", ")
        let t = now()
        return FolderEntry(id: f.numbered(), kind: .person, label: "doctor", words: what, value: name, quote: "Added by you", mail: 0, at: t, confirmed: true, fix: .mine, fixed: t, plan: HealthPeople.encode(PersonInfo(place: place)))
    }

    /// Keeps one candidate card as a person in People, and keeps the card from going after 30 days.
    @discardableResult func keepCandidate(_ f: Folder, entryId: Int) -> [FolderEntry] {
        var all = f.entries
        guard let i = all.firstIndex(where: { $0.id == entryId && $0.kind == .candidate && !$0.gone }) else { return [] }
        let old = all[i]
        let info = DoctorFind.decodeCandidate(old.plan ?? "")
        if let person = doctorPerson(f, info, fallback: old.value, all: all) { all.append(person) }
        let t = now()
        if let j = all.firstIndex(where: { $0.id == old.id }) { all[j].fix = .mine; all[j].fixed = t }
        f.entries = all
        settle(f)
        return [old]
    }

    /// The own doctor My doctor would take the place of: Your practice for a family doctor, else the doctor with that role.
    func ownOfKind(_ f: Folder, _ kind: String) -> FolderEntry? {
        let visible = FolderPapers.counted(f.mails, f.entries)
        if kind == "gp", let p = visible.first(where: { $0.kind == .person && $0.label == "practice" && !$0.gone && !$0.value.isBlank }) { return p }
        return visible.first { HealthPeople.isOwnDoctor($0) && HealthPeople.parse($0).role == kind }
    }

    /// What an undo of an own-doctor change needs: the entries as they were, and the ids it added.
    struct Was { var entries: [FolderEntry] = [], added: [Int] = [] }

    /// Puts back what `w` took: the entries as they were, without what was added.
    func undoWas(_ f: Folder, _ w: Was) {
        let drop = Set(w.added)
        f.entries = f.entries.filter { !drop.contains($0.id) }.map { e in w.entries.first { $0.id == e.id } ?? e }
        settle(f)
    }

    /// My doctor on a found doctor: it leaves the found list and becomes Your practice (a family doctor, when none is set or `replace`),
    /// or one of Your doctors of the searched kind. `replace` takes the place of `ownOfKind`; false keeps both.
    @discardableResult func myDoctor(_ f: Folder, entryId: Int, replace: Bool) -> Was? {
        var all = f.entries
        guard let ci = all.firstIndex(where: { $0.id == entryId && $0.kind == .candidate && !$0.gone }) else { return nil }
        let cand = all[ci]
        let info = DoctorFind.decodeCandidate(cand.plan ?? "")
        let k = info.searched.isBlank ? HealthWords.kindKey(info.kind) : info.searched
        let kind = k.isBlank ? "doctor" : k
        let trimmed = { (s: String) in s.trimmingCharacters(in: .whitespacesAndNewlines) }
        let name = [info.name, info.practice, cand.value].map(trimmed).first { !$0.isEmpty } ?? ""
        let phone = DoctorFind.phone(info), site = DoctorFind.site(info), address = trimmed(info.address)
        let t = now()
        var was = Was(entries: [cand])
        all[ci].fix = .gone; all[ci].fixed = t; all[ci].confirmed = false
        let visible = FolderPapers.counted(f.mails, f.entries)
        let pi = visible.first { $0.kind == .person && $0.label == "practice" && !$0.gone }.flatMap { p in all.firstIndex { $0.id == p.id } }
        if kind == "gp", pi == nil || all[pi!].value.isBlank || replace {
            let pname = trimmed(info.practice).isEmpty ? name : trimmed(info.practice)
            let under = !info.practice.isBlank && !info.name.isBlank ? trimmed(info.name) : ""
            if let pi {
                let old = HealthOrders.parsePractice(all[pi])
                was.entries.append(all[pi])
                var p = PracticeInfo(phone: phone); p.address = address; p.site = site; p.insurance = old.insurance
                all[pi].was = all[pi].value; all[pi].value = pname; all[pi].words = under; all[pi].fix = .mine; all[pi].fixed = t
                all[pi].plan = HealthOrders.encodePractice(p)
            } else {
                var p = PracticeInfo(phone: phone); p.address = address; p.site = site
                let row = FolderEntry(id: f.numbered(), kind: .person, label: "practice", words: under, value: pname, quote: "", mail: 0, at: t, fix: .mine, fixed: t, plan: HealthOrders.encodePractice(p))
                all.append(row); was.added.append(row.id)
            }
            f.entries = all; settle(f)
            return was
        }
        if replace, let oi = all.firstIndex(where: { HealthPeople.isOwnDoctor($0) && HealthPeople.parse($0).role == kind }) {
            was.entries.append(all[oi])
            var i = HealthPeople.parse(all[oi]); i.role = ""
            all[oi].plan = HealthPeople.encode(i); all[oi].fix = .mine; all[oi].fixed = t
        }
        let words = !info.practice.isBlank && trimmed(info.practice).caseInsensitiveCompare(name) != .orderedSame ? trimmed(info.practice) : ""
        if let si = all.firstIndex(where: { HealthPeople.isPersonRow($0) && $0.label != "referral" && trimmed($0.value).caseInsensitiveCompare(name) == .orderedSame }) {
            was.entries.append(all[si])
            var i = HealthPeople.parse(all[si]); i.role = kind; i.phone = phone; i.address = address; i.site = site
            if all[si].words.isBlank { all[si].words = words }
            all[si].plan = HealthPeople.encode(i); all[si].fix = .mine; all[si].fixed = t
        } else {
            let row = FolderEntry(id: f.numbered(), kind: .person, label: "doctor", words: words, value: name, quote: "Added by you", mail: 0, at: t, confirmed: true, fix: .mine, fixed: t,
                                  plan: HealthPeople.encode(PersonInfo(role: kind, phone: phone, address: address, site: site)))
            all.append(row); was.added.append(row.id)
        }
        f.entries = all; settle(f)
        return was
    }

    /// Adds one of Your doctors by hand or by words in a chat, or saves the one `entryId` names. `said` is the chat message it was said in.
    @discardableResult func saveDoctor(_ f: Folder, entryId: Int?, kind: String, name: String, words: String, address: String, phone: String, site: String, said: UUID? = nil) -> Was {
        let t = now()
        let k = HealthWords.kindKey(kind)
        let role = k.isEmpty ? "doctor" : k
        let trimmed = { (s: String) in s.trimmingCharacters(in: .whitespacesAndNewlines) }
        if let entryId, let i = f.entries.firstIndex(where: { $0.id == entryId && !$0.gone }) {
            let old = f.entries[i]
            var info = HealthPeople.parse(old); info.role = role; info.phone = trimmed(phone); info.address = trimmed(address); info.site = trimmed(site)
            var e = old
            if e.was == nil || e.was!.isEmpty { e.was = old.value }
            e.value = trimmed(name); e.words = trimmed(words); e.plan = HealthPeople.encode(info); e.fix = .mine; e.fixed = t
            f.entries[i] = e; settle(f)
            return Was(entries: [old])
        }
        var row = FolderEntry(id: f.numbered(), kind: .person, label: "doctor", words: trimmed(words), value: trimmed(name), quote: said == nil ? "Added by you" : "Said in a chat", mail: 0, at: t, confirmed: true, fix: .mine, fixed: t,
                              plan: HealthPeople.encode(PersonInfo(role: role, phone: trimmed(phone), address: trimmed(address), site: trimmed(site))))
        row.message = said
        f.entries.append(row); settle(f)
        return Was(added: [row.id])
    }

    /// The fields of one doctor read from pasted text. Each value is one the text has, word for word; the kind is the server's reading.
    func pasteDoctor(_ text: String) async throws -> HealthPeople.Pasted {
        let t = String(text.trimmingCharacters(in: .whitespacesAndNewlines).prefix(6_000))
        if t.isEmpty { return HealthPeople.Pasted() }
        return HealthPeople.pasted(t, try await model().ask(HealthPeople.pasteSystem, t))
    }

    /// Keeps a doctor found in a chat in People, once.
    @discardableResult func keepDoctor(_ f: Folder, _ info: DoctorFind.CandidateInfo) -> FolderEntry? {
        let all = f.entries
        guard let person = doctorPerson(f, info, fallback: "", all: all) else { return nil }
        f.entries = all + [person]
        settle(f)
        return person
    }

    private func bookLocked(_ f: Folder, _ info: DoctorFind.CandidateInfo, value: String, candidate: FolderEntry?) -> FolderEntry {
        var all = f.entries
        let t = now()
        let name = info.name.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
            ? (candidate?.value.trimmingCharacters(in: .whitespacesAndNewlines) ?? "")
            : info.name.trimmingCharacters(in: .whitespacesAndNewlines)
        if let person = doctorPerson(f, info, fallback: candidate?.value ?? "", all: all) { all.append(person) }
        if let candidate, let j = all.firstIndex(where: { $0.id == candidate.id }) {
            all[j].fix = .mine; all[j].fixed = t
        }
        let words = HealthWords.appointmentWith(name)
        let appt: FolderEntry
        if let j = all.firstIndex(where: { $0.kind == .appointment && !$0.gone && $0.label == "doctor" && $0.words == words }) {
            all[j].value = value.trimmingCharacters(in: .whitespacesAndNewlines)
            all[j].words = words
            all[j].fix = .mine; all[j].fixed = t
            appt = all[j]
        } else {
            let row = FolderEntry(id: f.numbered(), kind: .appointment, label: "doctor", words: words,
                                  value: value.trimmingCharacters(in: .whitespacesAndNewlines), quote: "Added by you", mail: 0, at: t,
                                  confirmed: true, fix: .mine, fixed: t)
            all.append(row)
            appt = row
        }
        f.entries = all
        settle(f)
        return appt
    }

    /// I booked on a candidate card: adds the appointment and the doctor in People, once each.
    @discardableResult func bookCandidate(_ f: Folder, entryId: Int, value: String) -> FolderEntry? {
        guard let old = f.entries.first(where: { $0.id == entryId && $0.kind == .candidate && !$0.gone }) else { return nil }
        return bookLocked(f, DoctorFind.decodeCandidate(old.plan ?? ""), value: value, candidate: old)
    }

    /// I booked on a card in a chat: adds the appointment and the doctor in People, once each.
    @discardableResult func bookDoctor(_ f: Folder, _ info: DoctorFind.CandidateInfo, value: String) -> FolderEntry {
        bookLocked(f, info, value: value, candidate: nil)
    }

    /// Candidate cards older than 30 days go, unless kept.
    func sweepCandidates(_ f: Folder, now: Date = .now) {
        let all = f.entries
        let drop = all.filter { $0.kind == .candidate && !$0.gone && DoctorFind.expired(at: $0.at, now: now, kept: $0.mine) }.map(\.id)
        if drop.isEmpty { return }
        let gone = Set(drop)
        f.entries = all.filter { !gone.contains($0.id) }
        settle(f)
    }

    static func unread(_ f: Folder) -> [FolderMail] { let all = f.mails; return all.filter { $0.place == .inside && !$0.read && FolderPapers.ready($0, all) }.reversed() }

    /// The search cuts long mails short, so each one is fetched once more. When that fails, the copy of the search stays. Gives the names of the
    /// files that came with each mail, also those of its papers that are there, as after a restore.
    private func copy(_ id: UUID, _ todo: [FolderMail]) async throws -> [Int: [String]] {
        // On one connection for each mailbox, so that a long list is not as many sign-ins.
        final class Names { var all: [Int: [String]] = [:] }
        let names = Names(), bills = open(id)?.isBills == true
        for (box, mails) in Dictionary(grouping: todo.filter { !$0.isPaper }, by: \.box).sorted(by: { $0.key < $1.key }) where mail.reads(box) {
            do {
                try await mail.session(box) { server in
                    for m in mails {
                        try Task.checkCancellation()
                        guard let got = try await server.get(all: true, m.uid), got.id == m.messageId else { continue }
                        try await keep(m, got)
                    }
                }
            } catch { try Task.checkCancellation() }
        }
        func keep(_ m: FolderMail, _ got: Mail) async throws {
            let plain = await Self.beside { MailText.clean(got.parsed.text) }, f = try one(id)
            // A mail that a relay brought, kept by an older version under the relay's alias, is from its original sender.
            let relayed = m.sender == got.from.lowercased() ? mail.boxes().first { $0.id == m.box }.flatMap { got.relayed(to: $0) } : nil
            let text = bills ? BillMail.withLinks(plain, got.parsed.named, relayed?.sender ?? m.sender) : plain
            f.mails = f.mails.map { old in var o = old; if o.id == m.id { o.text = text; o.hosts = Self.hosts(got); o.data = got.parsed.data.isEmpty ? nil : got.parsed.data; o.look = got.parsed.look.isEmpty ? nil : got.parsed.look; if let relayed { o.sender = relayed.sender; o.name = MailText.header(relayed.name) } }; return o }
            names.all[m.id] = FolderPapers.attached(got.parsed.attachments)
        }
        save()
        let all = try one(id).mails
        return Dictionary(uniqueKeysWithValues: todo.filter { !$0.isPaper }.map { m in
            var seen = Set<String>()
            return (m.id, ((names.all[m.id] ?? []) + all.filter { $0.part == m.id }.map(\.subject)).filter { seen.insert($0).inserted })
        })
    }

    private func entries(_ id: UUID, _ todo: [Int], _ files: [Int: [String]], _ progress: (Int, Int) -> Void) async throws -> [BillMail.PaidRead] {
        if store.shopPage(for: id)?.isOrder == true {
            try await orderEntries(id, todo, progress)
            return []
        }
        let m = try await model(), system = FolderRead.entries(language), f = try one(id), name = f.shown, zone = zone
        let isBills = f.isBills
        var pendingPaid: [BillMail.PaidRead] = []
        // Stays the same for all requests of this reading.
        let known = FolderRead.known(FolderPapers.counted(f.mails, f.entries))
        let batches = f.mails.filter { todo.contains($0.id) }.reversed().grouped(by: FolderPapers.writer).flatMap { FolderRead.batches($0.all, room: $0.all[0].own ? m.room - FolderRead.beside(m.room) : m.room) }
        // A long mail is in several requests. It counts as read, with all of its entries, once each of them was answered.
        var open = Dictionary(batches.joined().map { ($0.mail.id, 1) }, uniquingKeysWith: +), found: [Int: [FolderEntry]] = [:], lost = Set<Int>(), titles: [Int: String] = [:]
        for batch in batches {
            let answered = FolderRead.answered(batch, store.folder(id)?.mails ?? [], room: m.room), input = FolderRead.input(name, batch, zone: zone, files: files, known: known, beside: answered), ids = Set(batch.map(\.mail.id))
            // Marked only while the phone works on an answer, so an app that ends while the server thinks marks nothing.
            func mark(_ from: FolderMail.Why?, _ to: FolderMail.Why?) throws {
                guard let f = store.folder(id), f.state != .removed else { return }
                f.mails = f.mails.map { old in var o = old; if ids.contains(o.id), o.why == from { o.why = to }; return o }
                save()
            }
            defer { try? mark(.reading, nil) }
            var got: [FolderEntry]?, raw = ""
            for _ in 0..<2 where got == nil {
                try? mark(.reading, nil)
                do { raw = try await m.ask(system, input) } catch { try? mark(.reading, nil); throw error }
                guard self.open(id) != nil else { try? mark(.reading, nil); throw CancellationError() }
                try mark(nil, .reading)
                let answer = raw
                got = await Self.beside { FolderRead.parsed(answer, batch, zone: zone, answered: answered) }
                if got == nil { try mark(.reading, nil) }
            }
            for (k, v) in FolderRead.titles(raw, batch) where titles[k] == nil { titles[k] = v }
            try Task.checkCancellation()
            for p in batch { open[p.mail.id, default: 1] -= 1 }
            if let got {
                let mailList = batch.map(\.mail)
                let own = await FolderRead.own(await FolderOwed.handed(await FolderRead.turned(got) { line, task in await owner(line, task) }, mailList, { await asks($0) }), batch,
                                               generic: { m in await generic(FolderRead.generic(m)) }, personal: { e in await personal(FolderRead.personal(name, e)) })
                let reviewed = await FolderRead.reviewed(own, mailList) { mail, entry in await mailCheck(mail, entry) }
                let turned = await TripNumbers.asked(reviewed, needed)
                for e in turned { found[e.mail, default: []].append(e) }
            } else { lost.formUnion(batch.map(\.mail.id)) }
            let ready = batch.map(\.mail.id).grouped { $0 }.map(\.key).filter { open[$0] == 0 && !lost.contains($0) }
            if !ready.isEmpty { let had = try one(id); let old = FolderPapers.counted(had.mails, had.entries); for i in ready { found[i] = await again(found[i] ?? [], old) } }
            let at = now(), snap = try one(id)
            let mails = snap.mails, known = FolderPapers.counted(mails, snap.entries)
            // As they were when the model was asked: a paper that was taken out meanwhile gave its words to a copy, and its facts are checked against them.
            let asked = Dictionary(batch.map { ($0.mail.id, $0.mail) }) { a, _ in a }
            // The booking data of a mail wins over what the model read in it. What a paper says is held against its mail.
            var replacedIds = Set<Int>(), oldIds = Set<Int>()
            let rawEntries = ready.flatMap { id -> [FolderEntry] in
                guard let m = asked[id] else { return found[id] ?? [] }
                let raw = (found[id] ?? []).map { e -> FolderEntry in
                    guard m.isPaper, m.added, e.kind == .money, e.label == "paid" else { return e }
                    let pc = FolderExpenses.verifyPhotoAmount(serverValue: e.value, ocrText: m.text)
                    guard !pc.agreed else { return e }
                    var out = e; out.doubt = .compare
                    var info = FolderExpenses.parseInfo(out); info.otherAmount = pc.otherAmount; info.readings = 2
                    out.plan = FolderExpenses.encodeInfo(info)
                    return out
                }
                let checked: [FolderEntry]
                switch m.photoKind {
                case PhotoLook.thing, PhotoLook.unsure: checked = []
                case PhotoLook.label: checked = raw.filter { PhotoLook.keeps(m.photoKind, $0) }
                default: checked = raw
                }
                // A paper is a bill when the model said so: a debit, a paid invoice and a receipt need no account, and code checked its fields.
                let saidPaper = BillPaper.read(checked, paper: m.id, text: m.text, mail: m.part != nil)
                if isBills, let paidRead = BillMail.readPaid(checked, mail: m, zone: zone) { pendingPaid.append(paidRead) }
                let readBill = ((m.isPaper || isBills) && FolderPapers.terms(m)) ? FolderBill.read(m.text, today: Day(at, zone), said: saidPaper, codes: FolderBill.codes(m), alone: isBills) : nil
                // A mail that is read again: what it gave before goes with the new answer, except a bill, what says that one was paid, and what the person put a word on.
                if isBills { for e in snap.entries where e.mail == m.id && e.fix == nil && !e.confirmed && e.label != FolderEntry.done && !e.said && !e.added && FolderBill.of(e) == nil { oldIds.insert(e.id) } }
                // A mail whose attached paper already gave the bill does not make a second one when it is read again.
                let siblingPaperBill = isBills && !m.isPaper && mails.contains { p in p.part == m.id && known.contains { e in e.mail == p.id && !e.gone && (FolderBill.of(e) != nil || BillSide.of(e) != nil) } }
                // The person said that they sent it, so it is not read into a bill once more.
                let sentBefore = known.contains { $0.mail == m.id && $0.confirmed && BillSide.of($0) != nil }
                var localReplaced = Set<Int>(), payLink = ""
                if isBills, m.isPaper, let parentId = m.part, readBill != nil {
                    for e in known where e.mail == parentId && FolderBill.of(e) != nil && !e.gone {
                        localReplaced.insert(e.id)
                        replacedIds.insert(e.id)
                        if payLink.isEmpty { payLink = FolderBill.of(e)?.link ?? "" }
                    }
                }
                let billedRaw = (m.isPaper || isBills) ? FolderBill.merge(m, checked, siblingPaperBill || sentBefore ? nil : readBill, saidPaper, link: payLink, mails: mails) : checked.filter { $0.kind != .bill }
                let pdfDigest: String = (m.isPaper && m.file?.kind == PaperFile.pdf) ? ((try? Data(contentsOf: FolderFiles.url(store, m.file!))).map(HealthBring.sha256) ?? "") : ""
                let method = isBills ? BillMail.readPaymentMethod(m.text) : ""
                let billed = (pdfDigest.isEmpty && method.isEmpty) ? billedRaw : billedRaw.map { e -> FolderEntry in
                    guard var info = FolderBill.of(e) else { return e }
                    var changed = false
                    if info.pdfHash.isEmpty && !pdfDigest.isEmpty { info.pdfHash = pdfDigest; changed = true }
                    if info.paymentMethod.isEmpty && !method.isEmpty { info.paymentMethod = method; changed = true }
                    guard changed else { return e }
                    var out = e; out.plan = FolderBill.write(info); return out
                }
                let knownForFit = localReplaced.isEmpty ? known : known.filter { !localReplaced.contains($0.id) }
                let read = m.isPaper ? FolderPapers.fit(m, BoardingCode.join(m, billed, beside: known, zone), mails, knownForFit, zone: zone, bills: isBills) : Invites.join(m, Bookings.join(m, billed), zone)
                return read.compactMap { e -> FolderEntry? in
                    let fromPicture = e.mail == m.id && !m.photoKind.isEmpty
                    if fromPicture && !PhotoLook.keeps(m.photoKind, e) { return nil }
                    if e.mail == m.id, !e.quote.isEmpty, FolderCheck.find(m.text, e.quote) == nil {
                        if fromPicture && !PhotoLook.compares(m.photoKind) { return nil }
                        var x = e; x.doubt = .compare; return x
                    }
                    if fromPicture && e.doubt == .compare && !PhotoLook.compares(m.photoKind) { return nil }
                    return e
                }
            }
            let tempEntries = rawEntries.enumerated().map { i, e in var x = e; x.id = -(i + 1); return x }
            let res = await askMovedKeys(known.filter { !replacedIds.contains($0.id) } + tempEntries, mails, snap.told.movedSame)
            // The folder may have closed or changed while the model was asked.
            let f = try one(id)
            // A paper may have been taken out, moved or read anew meanwhile. Its facts go to the row that has these words, or nowhere.
            var homes: [Int: Int] = [:]
            for i in ready { if let m = asked[i], let row = FolderPapers.reader(m, f.mails) { homes[i] = row.id } }
            let read = Dictionary(homes.map { ($0.value, $0.key) }) { a, _ in a }
            var finals: [FolderEntry] = [], remap: [Int: Int] = [:]
            for t in tempEntries {
                if ready.contains(t.mail), homes[t.mail] == nil { continue }
                var x = t; x.id = f.numbered(); x.mail = homes[t.mail] ?? t.mail; finals.append(x); remap[t.id] = x.id
            }
            // What a bill of a paper replaces stays when that bill is not kept.
            let gone = homes.count == ready.count || finals.contains { FolderBill.of($0) != nil } ? replacedIds : []
            let part = Dictionary(f.mails.compactMap { m in m.part.map { (m.id, $0) } }) { a, _ in a }, came = Set(finals.filter { FolderBill.of($0) != nil }.map(\.mail)).filter { part[$0] != nil }
            if !gone.isEmpty || !came.isEmpty {
                // What the person said of the bill of a mail holds for the bill of its paper, also when they said it while the paper was read.
                let before = FolderState(f.mails, f.entries.map(BillVendor.free), zone: zone), olds = before.bills.filter { gone.contains($0.0.id) }
                // The bills that other papers of the same mails gave before.
                let mailsOf = Set(came.compactMap { part[$0] }), beside = before.bills.filter { e, _ in !gone.contains(e.id) && !came.contains(e.mail) && part[e.mail].map(mailsOf.contains) == true }
                // Two papers of a mail that are one bill make one: the first of them, with what only the other says.
                var besides = Dictionary(beside.map { ($0.0.id, $0.1) }) { a, _ in a }, news: [(at: Int, info: FolderBill.Info)] = [], twins = Set<Int>()
                for n in finals.indices {
                    guard let i = FolderBill.of(finals[n]), let mail = part[finals[n].mail] else { continue }
                    if let e = beside.first(where: { part[$0.0.mail] == mail && FolderBill.twins(FolderBill.released(besides[$0.0.id]!), i) })?.0 { besides[e.id] = FolderBill.filled(besides[e.id]!, i) }
                    else if let k = news.firstIndex(where: { part[finals[$0.at].mail] == mail && FolderBill.twins($0.info, i) }) { news[k].info = FolderBill.filled(news[k].info, i) }
                    else { news.append((n, i)); continue }
                    twins.insert(finals[n].id)
                }
                // What was said of the bill of a mail, that it is paid too, goes to the one bill of its papers that is the same. When none is, or all of them together are, the person is asked.
                for mail in mailsOf {
                    let old = olds.last { $0.0.mail == mail }, near = beside.map(\.0).filter { part[$0.mail] == mail }.map(\.id), mine = news.indices.filter { part[finals[news[$0].at].mail] == mail }
                    let holder = near.first { besides[$0]!.held != nil }, entry = old.map { before.paidBy($0.0) } ?? before.paidOver(Set(near)), word = entry.map { BillMail.paidOf($0) ?? .init() }
                    guard let of = old.map({ FolderBill.Of($0.1) }) ?? word?.of ?? holder.flatMap({ besides[$0]!.held?.of }) else { continue }
                    let all = near.map { besides[$0]! } + mine.map { news[$0].info }, hit = FolderBill.one(of, all, paid: entry != nil), steps = near + mine.map { finals[news[$0].at].id }
                    if let source = old?.1 ?? holder.map({ FolderBill.heldOf(besides[$0]!) }) {
                        for (k, n) in mine.enumerated() where hit == near.count + k || old != nil { news[n].info = FolderBill.carry(news[n].info, source, alone: hit == near.count + k, of: of) }
                    }
                    for (k, id) in near.enumerated() where hit != k { besides[id] = FolderBill.released(besides[id]!) }
                    if let entry, var word, let at = f.entries.firstIndex(where: { $0.id == entry.id }) {
                        word.step = hit.map { steps[$0] } ?? BillMail.gone; word.of = of
                        word.asks = hit == nil ? all.indices.filter { !BillPaper.settled.contains(all[$0].paper) }.map { steps[$0] } : []
                        f.entries[at].plan = BillMail.writePaid(word)
                    }
                }
                func put(_ i: FolderBill.Info, _ e: inout FolderEntry) { e.plan = FolderBill.write(i); e.words = FolderBill.words(i); e.due = i.due }
                for n in news { put(n.info, &finals[n.at]) }
                for (e, i) in beside where besides[e.id] != i { if let at = f.entries.firstIndex(where: { $0.id == e.id }) { put(besides[e.id]!, &f.entries[at]) } }
                finals.removeAll { twins.contains($0.id) }; remap = remap.filter { !twins.contains($0.value) }
                f.entries.removeAll { gone.contains($0.id) }
            }
            f.entries = f.entries.filter { !oldIds.contains($0.id) || $0.fix != nil || $0.confirmed } + finals
            f.mails = f.mails.map { old in
                var o = old
                if let from = read[o.id] {
                    o.read = true; o.readAt = at; if o.why == .reading { o.why = nil }
                    if let t = titles[from], !t.isBlank { o.title = t }
                }
                return o
            }
            storeMoved(f, res.answers, remap: remap)
            if let payee = FolderBill.name(name: f.name, given: f.given, boxes: f.boxIds, f.mails, f.entries) { f.name = payee }
            f.settle(zone)
            save()
            outsideTrip(id, Set(ready), Day(at, zone))
            // What is not done yet, or that the server did not answer, is no longer being read.
            try mark(.reading, nil)
            progress(open.count { $0.value == 0 }, todo.count)
            if res.cancelled || Task.isCancelled { throw CancellationError() }
        }
        if !lost.isEmpty { throw ToolFault(lost.count == 1 ? "1 mail could not be read." : "\(lost.count) mails could not be read.") }
        return pendingPaid
    }

    /// A step that a later mail asks for again in other words keeps the words that the page showed, when the decision model says it is the same.
    private func again(_ l: [FolderEntry], _ had: [FolderEntry]) async -> [FolderEntry] {
        var out = l
        for (new, old) in FolderState.again(l, had) where await same(old.words, new.words) == true {
            for i in out.indices where out[i] == new { out[i].words = old.words }
        }
        return out
    }

    /// The sentences of every folder go, so that the next reading writes them in the person's language. `Folder.none`, the app's own, is in no language and stays. Entries and names stay: the person has
    /// seen and corrected them, and the steps of later mails are matched by their words.
    func unsay() {
        for f in store.everyFolder where !f.said.isEmpty && f.said != Folder.none { f.said = "" }
        save()
    }

    private func orderEntries(_ id: UUID, _ todo: [Int], _ progress: (Int, Int) -> Void) async throws {
        if store.shopWaiting(for: id) != nil { return }
        let m = try await model()
        let f = try one(id)
        let pending = f.mails.filter { todo.contains($0.id) }.sorted { $0.at < $1.at }
        if f.isReceiptOrder {
            var done = 0
            for mailRow in pending {
                let rawPages: [String] = {
                    guard mailRow.isPaper, let file = mailRow.file, file.kind == PaperFile.pdf,
                          let data = try? Data(contentsOf: FolderFiles.url(store, file)) else { return [] }
                    return RidePdf.pdfPages(data)
                }()
                let bodyText = mailRow.text.isBlank ? rawPages.joined(separator: "\n\n") : mailRow.text
                if !FolderPapers.terms(mailRow) {
                    let cur = try one(id), at = now()
                    cur.mails = cur.mails.map { old in var o = old; if o.id == mailRow.id { o.read = true; o.readAt = at }; return o }
                    save()
                    done += 1
                    progress(done, pending.count)
                    continue
                }
                let input = ReceiptRead.input(bodyText)
                var answer: ReceiptRead.Answer?
                for _ in 0..<2 where answer == nil {
                    let raw = try await m.ask(ReceiptRead.system, input)
                    answer = await Self.beside { ReceiptRead.decode(raw) }
                }
                try Task.checkCancellation()
                let cur = try one(id)
                var acceptedPaid: FolderEntry?
                if let answer {
                    let accepted = ReceiptRead.accept(text: bodyText, answer: answer, at: mailRow.at, zone: zone, mailId: mailRow.id)
                    cur.entries += accepted.entries.map { e in var e = e; e.id = cur.numbered(); return e }
                    acceptedPaid = accepted.entries.last { $0.kind == .money && $0.label == "paid" }
                    if !accepted.shop.isEmpty {
                        let first = cur.entries.first { $0.kind == .item }?.words ?? ""
                        cur.name = first.isEmpty ? accepted.shop : "\(accepted.shop): \(first)"
                    }
                }
                if !rawPages.isEmpty, RidePdf.looksLikeRidePdf(rawPages.joined(separator: "\n")) {
                    let mailCents = acceptedPaid.flatMap { ShopMoney.parseCents($0.value) }
                    let mailCur = acceptedPaid.map { SpendSummary.currency($0.value) } ?? ""
                    let mailMethod = acceptedPaid?.words ?? ""
                    if let linked = RidePdf.analyze(pages: rawPages, mailTotalCents: mailCents, mailCurrency: mailCur, mailMethod: mailMethod) {
                        cur.entries += RidePdf.entries(from: linked, mailId: mailRow.id, at: mailRow.at).map { e in var e = e; e.id = cur.numbered(); return e }
                    }
                }
                let at = now()
                cur.mails = cur.mails.map { old in var o = old; if o.id == mailRow.id { o.read = true; o.readAt = at }; return o }
                settle(cur)
                done += 1
                progress(done, pending.count)
            }
            return
        }
        var doneCount = 0, judged = 0, refused = 0
        for mailRow in pending {
            let rawPages: [String] = {
                guard mailRow.isPaper, let file = mailRow.file, file.kind == PaperFile.pdf,
                      let data = try? Data(contentsOf: FolderFiles.url(store, file)) else { return [] }
                return RidePdf.pdfPages(data)
            }()
            let bodyText = mailRow.text.isBlank ? rawPages.joined(separator: "\n\n") : mailRow.text
            if !FolderPapers.terms(mailRow) {
                let cur = try one(id), at = now()
                cur.mails = cur.mails.map { old in var o = old; if o.id == mailRow.id { o.read = true; o.readAt = at }; return o }
                save()
                doneCount += 1
                progress(doneCount, pending.count)
                continue
            }
            let seen = ShopGate.judged(mailRow)
            let input = MailText.wrap(id: "m", from: seen.name.isBlank ? seen.sender : seen.name, subject: seen.subject, date: Day(mailRow.at, zone).iso, body: String(bodyText.prefix(m.room)))
            var answer: OrderRead.Answer?
            for _ in 0..<2 where answer == nil {
                let raw = try await m.ask(OrderRead.system, input)
                answer = await Self.beside { OrderRead.decode(raw) }
            }
            try Task.checkCancellation()
            let cur = try one(id)
            if let answer {
                let shopDomain = store.shopPage(for: id)?.shop.lowercased() ?? ""
                let parcels = ShopTracking.numbers(FolderPapers.counted(cur.mails, cur.entries)).map(\.value)
                let carrierDomains = Array(Set(cur.mails.filter { !$0.own && !$0.failed }.flatMap { old -> [String] in
                    MailOrderLinks.extract(from: old.text).compactMap { URLComponents(string: $0)?.host?.lowercased() }.filter { h in
                        !shopDomain.isEmpty && !TrackLink.hostMatches(h, domain: shopDomain)
                    }
                }))
                let orders = parcels.map { OrderFit.Order(id: id.uuidString, parcel: $0, carrierDomains: carrierDomains) }
                let checked = OrderFit.carrierChecked(sender: mailRow.sender, text: bodyText, failed: mailRow.failed, orders: orders)
                let accepted = OrderRead.accept(text: bodyText, sender: seen.sender, sentAt: mailRow.at, answer: answer, mailId: mailRow.id, carrierChecked: checked)
                judged += 1; if accepted.rejected { refused += 1 }
                let pdfExtras = rawPages.isEmpty ? [] : ShopDesk.ridePdfEntries(accepted: accepted, answer: answer, fm: mailRow, pageTexts: [rawPages])
                let fresh = (accepted.stored + pdfExtras).map { e in var e = e; e.id = cur.numbered(); return e }
                cur.entries = cur.entries.filter { $0.mail != mailRow.id || $0.fix != nil || $0.confirmed } + fresh
            }
            let at = now()
            cur.mails = cur.mails.map { old in var o = old; if o.id == mailRow.id { o.read = true; o.readAt = at }; return o }
            cur.said = Folder.none
            settle(cur)
            doneCount += 1
            progress(doneCount, pending.count)
        }
        // A page whose every mail is no order (a booking of travel or an event) leaves Your shopping. Its mails stay where they are.
        if judged > 0, refused == judged, let f = open(id), f.state != .removed { f.state = .removed; save() }
        else if judged > 0, let f = open(id) { store.settleSpend(f, zone: zone); save() }
    }

    /// Asks for the sentences, and once more when they hold something that no entry has. After that the app's own words stand.
    private func say(_ id: UUID) async throws {
        let f = try one(id), name = f.shown, today = Day(now(), zone), state = FolderState(f.mails, f.entries, zone: zone, owed: f.told.owed), facts = state.facts(name, today: today)
        // Health folders and trips show no model-written sentences on top.
        // A bill is drawn by the app as well: a model's sentence could promise an answer that no bill brings.
        // An order page says where it stands in the app's own words, see OrderWords.
        if f.isHealth || state.trip != nil && state.journey(f) != nil || FolderBill.drawn(boxes: f.boxIds, state) || store.shopPage(for: f.id)?.isOrder == true { f.said = Folder.none; save(); return }
        guard state.timeline.contains(where: \.current) else { return }
        let m = try await model()
        var said: String?
        for _ in 0..<2 where said == nil {
            let raw = try await m.ask(FolderRead.say(language), facts)
            said = await Self.beside { state.taken(raw) }
        }
        // The person may have corrected something meanwhile. Then it is asked again.
        guard let f = open(id), FolderState(f.mails, f.entries, zone: zone, owed: f.told.owed).facts(name, today: today) == facts else { return }
        f.said = said ?? Folder.none
        save()
    }
}
