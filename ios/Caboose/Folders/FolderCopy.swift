import Foundation

/// The folders in a backup, as Android keeps them in its tables. Dates are milliseconds, 0 for none. The ids count through all folders, because
/// the tables hold the rows of every folder together.
nonisolated struct FolderCopy: Codable {
    struct Row: Codable {
        var id: Int, name: String, state: String, createdAt: Int, checkedAt: Int?, said: String?, seenAt: Int?, told: String?, given: String?, kind: String?, locked: Bool?, trip: String?
        /// Its `Recipe` as text, as the kind is carried.
        var recipe: String? = nil
    }
    struct Mail: Codable {
        var id: Int, folderId: Int, account: String, box: String, uid: Int, messageId: String?, refs: String?, sender: String, senderName: String?, subject: String, at: Int, text: String, hosts: String?
        var own: Bool?, newsletter: Bool?, failed: Bool?, fits: String?, number: String?, place: String?, why: String?, byPerson: Bool?, readAt: Int?, foundAt: Int?
        /// Set for a paper. `part` is its mail, `file` its row in `files`, and `filesAt` when its words were read. Of a mail, when its papers were
        /// kept, which a restore forgets, so they are fetched again.
        var paper: String?, part: Int?, file: Int?, filesAt: Int?
        /// The reservations in it as data for programs.
        var data: String?
        /// The shape of its HTML as JSON of `MailLook`, as on Android.
        var look: String? = nil
        /// A program sent it by itself.
        var auto: Bool?
        /// The title that the reading gave a paper.
        var title: String? = nil
        /// When the terms reader finished on this source, success or failure.
        var termsAt: Int? = nil
        /// Why the terms read failed: timeout, unreadable or server.
        var termsWhy: String? = nil
        /// When the hinted read of a ticket paper was asked for.
        var hintAt: Int? = nil
        var photoKind: String? = nil
        var shows: String? = nil
        var lookedAt: Int? = nil
        var photoBy: String? = nil
    }
    /// A paper that the person put in. Those of mails come from the mailbox again. Its bytes are `folder-<id>.<end>` beside the file.
    struct File: Codable { var id: Int, folderId: Int, mailId: Int, name: String, mime: String, size: Int }
    struct Entry: Codable {
        var id: Int, folderId: Int, kind: String, label: String?, words: String?, value: String?, who: String?, due: String?, quote: String, source: String?, sourceId: Int, at: Int
        var doubt: String?, confirmed: Bool?, replacedBy: Int?, fix: String?, fixedAt: Int?, was: String?
        /// Of a booking, its `Leg`.
        var plan: String?
        /// A step that is answered by writing back, and its choices.
        var reply: Bool?
        var options: String?
        /// The place of an appointment or visit, as JSON like Android keeps it.
        var place: String?
        /// In Your people: the entry of the person that it is about.
        var about: Int?
    }
    var folders: [Row] = [], mails: [Mail] = [], entries: [Entry] = []
    var files: [File]?
    /// The links between bills have the numbers of this file. Nil in a backup of before that, see `FolderBill.mended`.
    var links: Bool?

    private static let said = "said", written = "mail", letter = "letter", added = "added", mine = "person"
    private static func time(_ ms: Int?) -> Date? { ms.flatMap { $0 > 0 ? Date(milliseconds: $0) : nil } }
    private static func split(_ s: String?) -> [String] { (s ?? "").split(separator: " ").map(String.init) }

    init() {}
    /// The name that the bytes of `f` have in a backup, as on Android.
    static func saved(_ f: File) -> String { "folder-\(f.id).\(PaperFile.ends[f.mime] ?? "bin")" }

    /// `messages` are the numbers that the messages of the chats have in the file. Also gives the numbers of the entries, for the cards, and the
    /// papers that go along with their names in the file.
    /// `things` are the numbers of the things of About me, for the packing lists.
    @MainActor static func of(_ all: [Folder], _ messages: [UUID: Int], things: [UUID: Int] = [:]) -> (copy: FolderCopy, entries: [UUID: [Int: Int]], papers: [(saved: String, file: PaperFile)]) {
        var c = FolderCopy(), numbers: [UUID: [Int: Int]] = [:], gone: [UUID: Int] = [:], papers: [(saved: String, file: PaperFile)] = [], files: [File] = []
        // What was said in a chat that is no longer there still comes from one message.
        func message(_ id: UUID) -> Int { if let n = messages[id] { return n }; let n = gone[id] ?? -gone.count - 1; gone[id] = n; return n }
        // What a letter said goes by the message of its card, below 0. A card that is gone gets a number that no message has.
        var cards: [String: Int] = [:]
        func card(_ e: FolderEntry, _ f: Folder) -> Int {
            if let n = e.letter.flatMap({ messages[$0] }) { return -n }
            let key = "\(f.code) \(e.mail)", n = cards[key] ?? -1_000_000_000 - cards.count
            cards[key] = n
            return n
        }
        for f in all {
            c.folders.append(.init(id: f.code, name: f.name, state: f.stateName, createdAt: f.created.milliseconds, checkedAt: f.checked.milliseconds, said: f.said, seenAt: f.seen?.milliseconds ?? 0, told: nil, given: f.given.isEmpty ? nil : f.given, kind: f.kindName.isEmpty ? nil : f.kindName, locked: nil, trip: f.trip.text.isEmpty ? nil : f.trip.text, recipe: f.recipe.isEmpty ? nil : f.recipe))
            var mails: [Int: Int] = [:], ids: [Int: Int] = [:]
            let rows = f.mails
            for (i, m) in rows.enumerated() { mails[m.id] = c.mails.count + i + 1 }
            for m in rows {
                let n = c.mails.count + 1
                var file: Int?
                if m.added, m.place == .inside, let p = m.file {
                    let r = File(id: files.count + 1, folderId: f.code, mailId: n, name: m.subject, mime: p.kind, size: p.size)
                    files.append(r); papers.append((saved(r), p)); file = r.id
                }
                c.mails.append(.init(id: n, folderId: f.code, account: "\(m.box)", box: "all", uid: m.uid, messageId: m.messageId, refs: m.refs.joined(separator: " "), sender: m.sender, senderName: m.name, subject: m.subject, at: max(0, m.at.milliseconds), text: m.text, hosts: m.hosts.joined(separator: " "),
                    own: m.own, newsletter: m.newsletter, failed: m.failed, fits: m.fits?.rawValue ?? "", number: m.number, place: m.place.rawValue, why: m.why?.rawValue ?? "", byPerson: m.byPerson, readAt: m.read ? (m.readAt ?? f.created).milliseconds : 0, foundAt: m.found?.milliseconds ?? 0,
                    paper: m.paper?.rawValue ?? "", part: m.part.flatMap { mails[$0] } ?? 0, file: file ?? 0, filesAt: m.isPaper ? m.filed?.milliseconds ?? 0 : 0, data: m.data ?? "", look: m.look ?? "", auto: m.auto ? true : nil, title: m.title.flatMap { $0.isEmpty ? nil : $0 }, termsAt: m.termsAt.timeIntervalSince1970 > 0 ? m.termsAt.milliseconds : nil, termsWhy: m.termsWhy.isEmpty ? nil : m.termsWhy, hintAt: m.hintAt.timeIntervalSince1970 > 0 ? m.hintAt.milliseconds : nil,
                    photoKind: m.photoKind.isEmpty ? nil : m.photoKind, shows: m.shows.isEmpty ? nil : m.shows, lookedAt: m.lookedAt.map { max(0, $0.milliseconds) }, photoBy: m.photoBy.isEmpty ? nil : m.photoBy))
            }
            let l = f.entries
            for (i, e) in l.enumerated() { ids[e.id] = c.entries.count + i + 1 }
            for e in l.map({ FolderBill.renumbered(BillMail.renumbered(Closing.renumbered($0, ids), ids, mails: mails), ids) }) {
                c.entries.append(.init(id: ids[e.id] ?? 0, folderId: f.code, kind: e.kind.rawValue, label: e.label, words: e.words, value: e.value, who: e.kind == .step ? e.yours ? mine : "them" : (e.who ?? ""), due: e.due, quote: e.quote, source: e.said ? said : e.added ? added : e.posted ? letter : written, sourceId: e.message.map(message) ?? (e.posted ? card(e, f) : mails[e.mail] ?? 0), at: e.at.milliseconds,
                    doubt: e.doubt?.rawValue ?? "", confirmed: e.confirmed, replacedBy: e.replaced.flatMap { ids[$0] }, fix: e.fix?.rawValue ?? "", fixedAt: e.fixed?.milliseconds ?? 0, was: e.was ?? "", plan: e.plan ?? "",
                    reply: e.reply == true ? true : nil, options: e.options?.isEmpty == false ? FolderReply.encode(e.options ?? []) : nil, place: TripPlace.text(e.place).isEmpty ? nil : TripPlace.text(e.place), about: e.about.flatMap { ids[$0] }))
            }
            numbers[f.id] = ids
            c.folders[c.folders.count - 1].told = f.told.renumbered(ids, mails).text
        }
        // What is ticked on a packing list goes by the numbers of this file. The medicines are those of Your health.
        let own = all.first { $0.isHealth && FolderState($0.mails, $0.entries).patient.isEmpty }.flatMap { numbers[$0.id] } ?? [:]
        for (i, f) in all.enumerated() where f.trip.pack != PackData() {
            var t = f.trip
            t.pack = t.pack.renumbered(entry: { numbers[f.id]?[$0] }, medicine: { own[$0] }, thing: { UUID(uuidString: $0).flatMap { things[$0] }.map(String.init) })
            c.folders[i].trip = t.text
        }
        c.files = files; c.links = true
        return (c, numbers, papers)
    }
    /// The folders as this iPhone keeps them. Mails and entries keep the numbers of the file. `messages` are the messages of the chats by theirs.
    /// `file` puts a paper that came with the file in its place.
    /// `things` are those of About me by their numbers in the file.
    @MainActor func all(_ messages: [Int: UUID], things: [Int: UUID] = [:], file: (File) -> PaperFile? = { _ in nil }) -> [Folder] {
        let known = self.mails, ids = Set(known.map(\.id)), files = Dictionary((self.files ?? []).map { ($0.id, $0) }) { a, _ in a }
        let mails = Dictionary(grouping: known, by: \.folderId)
        // What a paper said has nothing here that it could be looked up in.
        let entries = Dictionary(grouping: self.entries.filter { [Self.said, Self.letter, Self.added].contains($0.source) || $0.source ?? Self.written == Self.written && ids.contains($0.sourceId) }, by: \.folderId)
        var gone: [Int: UUID] = [:]
        func message(_ n: Int) -> UUID { if let id = messages[n] ?? gone[n] { return id }; let id = UUID(); gone[n] = id; return id }
        let held = Set(entries.values.joined().map(\.id))
        return folders.filter { [Folder.State.kept, .closed].contains(Folder.State(rawValue: $0.state)) }.map { r in
            let f = Folder(name: r.name, at: Date(milliseconds: r.createdAt))
            f.code = r.id; f.stateName = r.state; f.checked = Self.time(r.checkedAt) ?? f.created; f.given = r.given ?? ""; f.kindName = r.kind ?? ""; f.trip = Self.trip(r.trip ?? "", things, held); f.recipe = r.recipe ?? ""
            if let seen = Self.time(r.seenAt) { f.saw(seen) }
            f.mails = (mails[r.id] ?? []).map { m in var o = Self.mail(m); if let n = m.file, let r = files[n] { o.file = file(r) }; return o }
            f.entries = (entries[r.id] ?? []).compactMap { e in Self.entry(e) { message(e.sourceId) } }
            let there = Set(f.entries.map(\.id))
            f.entries = f.entries.map { e in var e = e; if let r = e.replaced, !there.contains(r) { e.replaced = nil }; return e }
            if links != true { f.entries = FolderBill.mended(f.entries, f.mails) }
            if let l = FolderBill.rechecked(f.entries, f.mails) { f.entries = l }
            f.said = r.said ?? ""; f.told = FolderTold(r.told ?? "")
            f.next = ((mails[r.id] ?? []).map(\.id) + (entries[r.id] ?? []).map(\.id)).max().map { $0 + 1 } ?? 1
            var letters: [Int: Int] = [:]
            f.entries = f.entries.map { e in
                guard e.posted else { return e }
                var e = e
                let place = letters[e.mail] ?? -f.numbered()
                letters[e.mail] = place
                e.letter = messages[-e.mail]; e.mail = place
                return e
            }
            return f
        }
    }
    /// `held` are the entries of the file. A tick of another one goes, for a new thing may get its number.
    private static func trip(_ text: String, _ things: [Int: UUID], _ held: Set<Int>) -> TripData {
        var t = TripData.of(text)
        t.pack = t.pack.renumbered(entry: { held.contains($0) ? $0 : nil }, medicine: { held.contains($0) ? $0 : nil }) { Int($0).flatMap { things[$0]?.uuidString } }
        return t
    }
    private static func mail(_ r: Mail) -> FolderMail {
        var m = FolderMail()
        m.id = r.id; m.box = Int(r.account) ?? 0; m.uid = r.uid; m.messageId = r.messageId ?? ""; m.refs = split(r.refs)
        m.sender = r.sender; m.name = r.senderName ?? ""; m.subject = r.subject; m.at = Date(milliseconds: r.at); m.text = r.text; m.hosts = split(r.hosts)
        m.own = r.own ?? false; m.newsletter = r.newsletter ?? false; m.failed = r.failed ?? false; m.fits = r.fits.flatMap(FolderMail.Fits.init); m.number = r.number ?? ""
        m.auto = r.auto ?? false; m.place = r.place.flatMap(FolderMail.Place.init) ?? .waits; m.why = r.why.flatMap(FolderMail.Why.init); m.byPerson = r.byPerson ?? false
        m.readAt = time(r.readAt); m.read = m.readAt != nil; m.found = r.foundAt == FolderMail.old.milliseconds ? FolderMail.old : time(r.foundAt); m.data = r.data.flatMap { $0.isEmpty ? nil : $0 }; m.look = r.look.flatMap { $0.isEmpty ? nil : $0 }; m.title = r.title.flatMap { $0.isEmpty ? nil : $0 }
        m.termsAt = time(r.termsAt) ?? .distantPast; m.termsWhy = r.termsWhy ?? ""
        m.hintAt = time(r.hintAt) ?? .distantPast
        m.photoKind = r.photoKind ?? ""; m.shows = r.shows ?? ""; m.lookedAt = time(r.lookedAt); m.photoBy = r.photoBy ?? ""
        if let p = r.paper, !p.isEmpty {
            // One of a kind that this app does not know came in some other way.
            m.paper = FolderPaper(rawValue: p) ?? .shared; m.part = r.part.flatMap { $0 > 0 ? $0 : nil }; m.filed = time(r.filesAt)
            if m.paper == .mail, m.part == nil { m.paper = .shared }
        }
        return m
    }
    /// Nil for a kind that this app does not know.
    private static func entry(_ r: Entry, _ message: () -> UUID) -> FolderEntry? {
        guard let kind = FolderEntry.Kind(rawValue: r.kind) else { return nil }
        let told = r.source == said, wasAdded = r.source == added
        var e = FolderEntry(kind: kind, quote: r.quote, mail: (told || wasAdded) ? 0 : r.source == letter ? -abs(r.sourceId) : r.sourceId, at: Date(milliseconds: r.at))
        e.id = r.id; e.label = r.label ?? ""; e.words = r.words ?? ""; e.value = r.value ?? ""; e.yours = r.who == mine; e.who = kind == .step ? nil : r.who.flatMap { $0.isEmpty ? nil : $0 }; e.due = r.due ?? ""
        e.message = told ? message() : nil; e.doubt = r.doubt.flatMap(FolderEntry.Doubt.init); e.confirmed = r.confirmed ?? false; e.replaced = r.replacedBy
        e.fix = r.fix.flatMap(FolderEntry.Fix.init); e.fixed = time(r.fixedAt); e.was = r.was.flatMap { $0.isEmpty ? nil : $0 }
        e.plan = r.plan.flatMap { $0.isEmpty ? nil : $0 }
        e.reply = r.reply == true ? true : false
        e.options = r.options.flatMap { FolderReply.decode($0) }
        e.place = TripPlace.parse(r.place); e.about = r.about.flatMap { $0 > 0 ? $0 : nil }
        return e
    }
}

/// What a card in a chat holds: its folder, and the entries or receipt that Undo on it takes back.
nonisolated struct FolderSlip: Equatable {
    var folder: UUID, noted: [Int] = []
    /// The call that noted them.
    var call = ""
    /// Structured receipt for add, change, remove, or note actions.
    var receipt: FolderReceipt?
    /// For a tidy in a chat: how many changes the list has to look at.
    var tidy: Int? = nil
    /// What a chat found for Your people.
    var people: PeopleCard? = nil
    private static let peoplePrefix = "people:"
    /// The plan of a day, with its buttons.
    var plan: PlanCard?
    private static let receiptPrefix = "r:"
    private static let planPrefix = "plan:"
    private static let tidyPrefix = "tidy:"

    var text: String {
        if let tidy { return Self.tidyPrefix + String(tidy) }
        if let people, let data = try? JSONEncoder().encode(people) { return Self.peoplePrefix + String(decoding: data, as: UTF8.self) }
        if let plan { return Self.planPrefix + folder.uuidString + " " + plan.text }
        if let receipt, let data = try? JSONEncoder().encode(receipt), let json = String(data: data, encoding: .utf8) {
            return Self.receiptPrefix + json
        }
        return folder.uuidString + (noted.isEmpty ? "" : " " + noted.map(String.init).joined(separator: ",") + (call.isEmpty ? "" : " " + call))
    }
    init(_ folder: UUID, _ noted: [Int] = [], call: String = "", receipt: FolderReceipt? = nil) {
        self.folder = folder; self.noted = noted; self.call = call; self.receipt = receipt
    }
    init(_ card: PeopleCard) { folder = card.folder; noted = card.added; people = card }
    init(tidy: Int) {
        folder = UUID(); self.tidy = tidy
    }
    init(_ folder: UUID, _ plan: PlanCard) { self.folder = folder; call = plan.call; self.plan = plan }
    init?(_ text: String) {
        if text.hasPrefix(Self.planPrefix) {
            let p = text.dropFirst(Self.planPrefix.count).split(separator: " ", maxSplits: 1).map(String.init)
            guard p.count == 2, let id = UUID(uuidString: p[0]), let c = PlanCard.of(p[1]) else { return nil }
            folder = id; call = c.call; plan = c
            return
        }
        if text.hasPrefix(Self.tidyPrefix), let n = Int(text.dropFirst(Self.tidyPrefix.count)) {
            folder = UUID(); tidy = n
            return
        }
        if text.hasPrefix(Self.peoplePrefix) {
            guard let c = try? JSONDecoder().decode(PeopleCard.self, from: Data(text.dropFirst(Self.peoplePrefix.count).utf8)) else { return nil }
            folder = c.folder; noted = c.added; people = c
            return
        }
        if text.hasPrefix(Self.receiptPrefix), let data = String(text.dropFirst(Self.receiptPrefix.count)).data(using: .utf8),
           let r = try? JSONDecoder().decode(FolderReceipt.self, from: data) {
            folder = r.folder; noted = r.entries; call = r.call; receipt = r
            return
        }
        let p = text.split(separator: " ", maxSplits: 2)
        guard let id = p.first.flatMap({ UUID(uuidString: String($0)) }) else { return nil }
        folder = id; noted = p.count > 1 ? p[1].split(separator: ",").compactMap { Int($0) } : []; call = p.count > 2 ? String(p[2]) : ""
    }

    /// As Android writes it. The time is in it because a chat can come to a phone where the number is another folder.
    @MainActor func saved(_ f: Folder?, _ entries: [Int: Int]) -> String {
        guard let f else { return "0 0" }
        let l = noted.compactMap { entries[$0] }
        return "\(f.code) \(f.created.milliseconds)" + (l.isEmpty ? "" : " " + l.map(String.init).joined(separator: ","))
    }
    /// Nil when none of `all` is meant. A card of an older iPhone names its folder by the id.
    @MainActor static func of(saved text: String, _ all: [Folder]) -> FolderSlip? {
        let p = text.split(separator: " ")
        guard p.count > 1, let code = Int(p[0]), let at = Int(p[1]) else { return FolderSlip(text) }
        return all.first { $0.code == code && $0.created.milliseconds == at }.map { .init($0.id, p.count > 2 ? p[2].split(separator: ",").compactMap { Int($0) } : []) }
    }
}
