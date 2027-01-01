import Foundation
import SwiftData

/// What a restore brought back, and what it could not.
struct BackupReport: Equatable { var counts = "", missing: [String] = [] }

/// Puts a backup in the place of what is on this iPhone.
struct BackupRestore {
    let app: AppModel, doc: BackupDoc
    /// The names of the files that came with it, and the folder that they are in.
    let media: Set<String>, folder: URL
    /// The servers of this iPhone with those of the file.
    let joined: JoinedServers
    private var store: Store { app.store }

    init(app: AppModel, doc: BackupDoc, media: Set<String>, folder: URL) {
        self.app = app; self.doc = doc; self.media = media; self.folder = folder
        joined = JoinedServers(app.settings, doc) { app.states[$0].list }
    }
    /// The server that a tag of the file names, when it is not the one that chats run on.
    private func place(_ ref: String?) -> String? { BackupWords.place(ref).flatMap { joined.ids[$0] }.flatMap { $0 == joined.settings.of(.chat).id ? nil : $0 } }

    /// Opens all of the file before anything on the phone is touched. `ready` is called in between.
    static func run(_ app: AppModel, _ url: URL, pass: String, ready: () throws -> Void = {}) async throws -> BackupReport {
        let folder = url.deletingLastPathComponent().appending(path: "media")
        defer { try? FileManager.default.removeItem(at: folder) }
        let header = try await BackupFile.look(url).header, opened = try await BackupFile.open(url, pass: pass, to: folder)
        guard let doc = try? JSONDecoder().decode(BackupDoc.self, from: opened.doc) else { throw BackupFile.notOurs }
        try await app.store.privates.settled()
        try ready()
        let done = try BackupRestore(app: app, doc: doc, media: Set(opened.media), folder: folder).put(pictures: header?.mediaIncluded ?? !opened.media.isEmpty)
        // It is on the phone by now. What could not be read asks until it is.
        try? await app.store.privates.settled()
        return done
    }

    private func put(pictures: Bool) throws -> BackupReport {
        let context = store.context, files = FileManager.default, held = ChatFolders.held(store, app.links)
        // Before any file, so that none is seen without the lock that it asks for. With those of the phone, as a file without folders leaves its
        // papers here.
        if let rows = doc.privatePapers { try store.privates.merge(rows) }
        var old = Set(try context.fetch(FetchDescriptor<Entry>()).flatMap(named))
        for c in try context.fetch(FetchDescriptor<Chat>()) { old.formUnion(c.waiting.flatMap { $0.photos + $0.files.flatMap(\.shots) }); context.delete(c) }
        let before = app.memories.all.map(\.thing).filter(AboutMe.packs).reduce(into: [UUID: String]()) { $0[$1.id] = AboutMe.flat($1.text) }
        for m in try context.fetch(FetchDescriptor<Memory>()) { context.delete(m) }
        if doc.skillsIncluded == true { try skills() }
        let rows = Dictionary(grouping: doc.messages, by: \.conversationId), papers = Dictionary(grouping: doc.documents ?? [], by: \.conversationId), texts = Dictionary(grouping: doc.documentVersions ?? [], by: \.documentId)
        var chats: [String: UUID] = [:], said: [Int: UUID] = [:]
        for t in doc.conversations { chats[t.id] = chat(t, (rows[t.id] ?? []).sorted { $0.id < $1.id }, papers[t.id] ?? [], texts, &said) }
        let secret = privateChats(&said)
        var things: [Int: UUID] = [:]
        for m in doc.memories {
            let new = Memory(text: m.text, learned: m.source != "you" && m.source != Insights.found)
            new.created = Date(milliseconds: m.createdAt); new.origin = nil
            new.pinned = m.pinned ?? false; new.never = m.never ?? false; new.topic = AboutMe.topic(m.topic ?? ""); new.said = m.said ?? false
            new.key = m.key ?? ""; new.counted = m.counted ?? ""; new.fresh = m.fresh ?? false; new.found = m.source == Insights.found
            new.neverAt = m.neverAt.flatMap { $0 > 0 ? Date(milliseconds: $0) : nil }; new.chat = m.chat.flatMap { chats[$0] }
            context.insert(new); things[m.id] = new.id
        }
        if doc.folders == nil {
            // The trips stay, and what is ticked goes along to the things with the same words.
            let packing = Dictionary(doc.memories.filter { AboutMe.topic($0.topic ?? "") == AboutMe.pack }.compactMap { m in things[m.id].map { (AboutMe.flat(m.text), $0.uuidString) } }) { a, _ in a }
            for f in store.everyFolder where f.trip.pack != PackData() { f.trip.pack = f.trip.pack.renumbered(entry: { $0 }, medicine: { $0 }) { UUID(uuidString: $0).flatMap { before[$0] }.flatMap { packing[$0] } } }
        }
        try folders(said, things, chats)
        let privates = privateNotes(secret)
        // A question of a folder page goes back to its folder. If the folder is not in the file, it is a chat of Chats.
        let codes = Dictionary(store.everyFolder.map { ($0.code, $0.id) }, uniquingKeysWith: { a, _ in a })
        let asked = Dictionary(doc.conversations.compactMap { t in t.folder.flatMap { n in n == 0 ? nil : chats[t.id].map { ($0, n) } } }, uniquingKeysWith: { a, _ in a })
        if !asked.isEmpty { for c in try context.fetch(FetchDescriptor<Chat>()) { if let n = asked[c.id] { c.folder = codes[n] } } }
        for a in try context.fetch(FetchDescriptor<Automation>()) { context.delete(a) }
        timetable(chats)
        let used = Set(try context.fetch(FetchDescriptor<Entry>()).flatMap(named) + ((doc.documentVersions ?? []) + (doc.privateNotes?.versions ?? [])).flatMap { DocPictures.used($0.text) })
        // The pictures come first and the old ones go last, so a chat is never without its own.
        var moved: [String] = []
        do {
            for n in used where media.contains(n) {
                let to = store.media.appending(path: n)
                if files.fileExists(atPath: to.path) { continue }
                try files.moveItem(at: folder.appending(path: n), to: to)
                moved.append(n)
            }
            try context.save()
        } catch {
            context.rollback(); store.privates.reread()
            store.removeMedia(moved)
            throw BackupFile.full(error) ? ToolFault("This iPhone has too little free space to open the backup.") : error
        }
        // Backups never include drafts, and restored chats can reuse pre-restore UUIDs.
        store.drafts.clear()
        if doc.watches != nil { app.watching.recheckSchedule() }
        // At once after the chats, so that none of them stands in a list without its lock.
        let lost = ChatFolders.restore(doc, held: held, chats: chats, store, app.links, privates: privates)
        store.removeMedia(Array(old.subtracting(used)))
        let (services, search, asks) = settings()
        return BackupReport(counts: doc.header.counts, missing: missing(services: services, search: search, asks: asks, pictures: pictures, lost: lost))
    }

    /// The chats begun from private notes, each with the number of its person in the file. One about nobody of the file is left out.
    private func privateChats(_ said: inout [Int: UUID]) -> [(chat: UUID, person: Int)] {
        guard let p = doc.privateNotes, let f = doc.folders else { return [] }
        let there = Set(f.entries.map(\.id)), rows = Dictionary(grouping: p.messages ?? [], by: \.conversationId), papers = Dictionary(grouping: p.documents ?? [], by: \.conversationId), texts = Dictionary(grouping: p.versions ?? [], by: \.documentId)
        var out: [(chat: UUID, person: Int)] = []
        for t in p.chats ?? [] {
            guard let n = t.folder, n < 0, there.contains(-n) else { continue }
            out.append((chat(t, (rows[t.id] ?? []).sorted { $0.id < $1.id }, papers[t.id] ?? [], texts, &said), -n))
        }
        return out
    }
    /// Puts the private notes to their folder, and those chats with it. Gives what `FolderLinks` keeps of them.
    private func privateNotes(_ secret: [(chat: UUID, person: Int)]) -> [UUID: (folder: UUID, person: Int)] {
        guard let p = doc.privateNotes, doc.folders != nil else { return [:] }
        var home: [Int: Folder] = [:]
        for f in store.everyFolder where f.isPeople {
            for e in f.entries { home[e.id] = f }
            f.privates = p.notes.filter { n in n.folderId == f.code && f.entries.contains { $0.id == n.about } }.map { n in
                PrivateNote(id: f.numbered(), about: n.about, words: n.words, at: Date(milliseconds: n.at ?? 0), changed: n.changed.flatMap { $0 > 0 ? Date(milliseconds: $0) : nil })
            }
        }
        var out: [UUID: (folder: UUID, person: Int)] = [:]
        let all = Dictionary(((try? store.context.fetch(FetchDescriptor<Chat>())) ?? []).map { ($0.id, $0) }) { a, _ in a }
        for (id, person) in secret {
            guard let c = all[id] else { continue }
            guard let f = home[person] else { store.context.delete(c); continue }
            c.folder = f.id; c.person = person; out[id] = (f.id, person); app.mem.sync.skip(c, true)
        }
        return out
    }

    private func named(_ e: Entry) -> [String] { [e.file].compactMap(\.self) + e.files.flatMap(\.shots) + (e.bill?.files ?? []) + (e.form?.files ?? []) + (e.letter?.media ?? []) }

    /// Puts the skills of the file in the place of those of the phone. The hash is made anew from the text, so one that does not say what was
    /// read is off.
    private func skills() throws {
        for s in app.skills.all { store.context.delete(s) }
        let texts = Dictionary(grouping: doc.skillVersions ?? [], by: \.skillId), parts = Dictionary(grouping: doc.skillFiles ?? [], by: \.skillId)
        for r in doc.skills ?? [] {
            guard let all = texts[r.id], all.contains(where: { $0.v == r.head }) else { continue }
            let s = Skill(name: r.name, source: Skill.Source(rawValue: r.source) ?? .file, at: Date(milliseconds: r.createdAt))
            s.key = r.id; s.head = r.head; s.on = r.enabled; s.pinned = r.pinned; s.changed = Date(milliseconds: r.updatedAt); s.read = r.trust == "REVIEWED" ? r.reviewedHash : nil
            store.context.insert(s)
            for v in all {
                let t = SkillText(name: r.name, about: v.description, body: v.body, tools: JSON.parse(v.allowedTools)?.items?.compactMap(\.text) ?? [],
                    extra: JSON.parse(v.extra)?.fields?.compactMap { f in f.value.text.map { .init(key: f.key, value: $0) } } ?? [], files: (parts[r.id] ?? []).filter { $0.v == v.v }.map { .init(path: $0.path, text: $0.text) })
                let new = SkillVersion(v.v, t, SkillVersion.Origin(rawValue: v.origin) ?? .edit, why: v.rationale, at: Date(milliseconds: v.createdAt))
                store.context.insert(new)
                new.skill = s
            }
        }
    }

    /// Puts the folders of the file in the place of those of the phone. Without any in it those stay, and the cards lead to them.
    private func folders(_ said: [Int: UUID], _ things: [Int: UUID], _ chats: [String: UUID]) throws {
        if let new = doc.folders {
            app.folders.stop()
            for f in store.everyFolder { store.erase(f) }
            let health = Set(new.folders.filter { $0.kind == Folder.healthKind }.map(\.id))
            new.all(said, things: things) { f in
                let name = FolderCopy.saved(f), from = folder.appending(path: name)
                guard media.contains(name), let d = try? Data(contentsOf: from), let kind = FolderFiles.kind(d) else { return nil }
                return try? FolderFiles.put(store, d, kind, complete: health.contains(f.folderId))
            }.forEach(store.context.insert)
            FolderFiles.raise(store)
        }
        let all = store.everyFolder, kind = Entry.Kind.folder.rawValue
        if let shop = doc.shop {
            shop.restore(into: store, folders: all)
            app.shop.settleGifts(doc.messages.filter { ["shopIdeas", "shop_ideas"].contains($0.kind) }.flatMap { ShopIdeasNote.named($0.content) })
        }
        if let watches = doc.watches { watches.restore(into: store, folders: all, chats: chats) }
        if let parcels = doc.parcels { app.parcels.replace(parcels, all) }
        if let list = doc.notSuggested { NotSuggestedStore(context: store.context).replace(list) }
        for e in try store.context.fetch(FetchDescriptor<Entry>(predicate: #Predicate { $0.kindName == kind })) { e.text = FolderSlip.of(saved: e.text, all)?.text ?? "" }
        // The number on the card of a letter means a folder of the file.
        let letters = Entry.Kind.letter.rawValue
        for e in try store.context.fetch(FetchDescriptor<Entry>(predicate: #Predicate { $0.kindName == letters })) {
            guard var n = e.letter, n.folder != 0 else { continue }
            n.home = doc.folders == nil ? nil : all.first { $0.code == n.folder }?.id; n.folder = 0
            e.letter = n
        }
    }

    /// `chats` are the ids that the chats of the file have here.
    private func timetable(_ chats: [String: UUID]) {
        let runs = Dictionary(grouping: doc.runs ?? [], by: \.automationId)
        for p in doc.automations {
            let a = Automation(number: p.id)
            a.name = p.name; a.prompt = p.prompt; a.kind = (Repeat(p.kind) ?? .daily).kind; a.hour = p.hour; a.minute = p.minute; a.on = p.enabled ?? true
            a.once = p.onceAt.flatMap { $0 > 0 ? Date(milliseconds: $0) : nil }
            a.tools = doc.runTools?["\(p.id)"].map { doc.runToolsForHelpers != true && $0.contains("delegate") ? Set($0 + RunTools.web).sorted() : $0 }
            store.context.insert(a)
            // A backup from before runs were kept has only the last one of each.
            let last = (p.lastRun ?? 0) > 0 ? [BackupDoc.Run(id: 0, automationId: p.id, at: p.lastRun!, status: p.lastStatus ?? "", text: p.lastResult ?? "", conversationId: "auto-\(p.id)-\(p.lastRun!)")] : []
            let all = (doc.runs ?? []).isEmpty ? last : runs[p.id] ?? []
            for r in all.sorted(by: { ($0.at, $0.id) > ($1.at, $1.id) }).prefix(AutomationRun.kept) {
                let new = AutomationRun(at: Date(milliseconds: r.at), r.status == RunEnd.ok.rawValue ? .ok : r.status == RunEnd.unsure.rawValue ? .unsure : .fault, r.text)
                new.chat = r.conversationId.flatMap { chats[$0] }
                store.context.insert(new)
                new.automation = a
            }
        }
    }

    // MARK: Chats

    private func chat(_ t: BackupDoc.Talk, _ rows: [BackupDoc.Message], _ papers: [BackupDoc.Paper], _ texts: [Int: [BackupDoc.Version]], _ said: inout [Int: UUID]) -> UUID {
        // The prompt of a chat names the phone and its tools, so it is written again with the next message.
        let c = Chat(title: t.title, system: "")
        c.id = UUID(uuidString: t.id) ?? c.id
        c.created = Date(milliseconds: t.createdAt); c.pinned = t.pinned ?? false; c.forgot = t.forgot ?? false
        if let n = t.closedAt, n > 0 { c.closed = Date(milliseconds: n) }
        store.context.insert(c)
        var documents: [Int: Document] = [:]
        for p in papers {
            guard let all = texts[p.id], !all.isEmpty else { continue }
            let d = Document(name: p.name, about: p.about ?? "", kind: DocKind.of(p.kind) ?? .markdown)
            d.created = Date(milliseconds: p.createdAt); d.changed = Date(milliseconds: p.updatedAt)
            store.context.insert(d)
            d.chat = c
            for v in all {
                let new = DocVersion(number: v.number, text: v.text, whole: v.whole ?? true, byUser: v.byUser ?? false)
                new.created = Date(milliseconds: v.createdAt)
                store.context.insert(new)
                new.document = d
            }
            documents[p.id] = d
        }
        var cards: [Int: Entry] = [:], order = 0, carded = Set(rows.compactMap { $0.kind == "document" ? card($0.content)?.doc : nil })
        func add(_ e: Entry, at: Int) {
            e.order = order; e.created = Date(milliseconds: at); order += 1
            store.context.insert(e)
            e.chat = c
        }
        /// A report of research on Android is a document without a card.
        func way(to p: BackupDoc.Paper) {
            guard let d = documents[p.id], carded.insert(p.id).inserted else { return }
            add(Entry(order: 0, role: .system, kind: .document, text: DocCard(doc: d.id, name: d.name, about: d.about, version: d.newest?.number ?? 1).kept), at: p.createdAt)
        }
        var pictures: [Int: [Int: Entry]] = [:]
        func source(_ from: Int?, _ take: Int?) -> UUID? { from.flatMap { pictures[$0]?[take ?? 0]?.id } }
        for (i, m) in rows.enumerated() {
            let new = entries(m, next: i + 1 < rows.count ? rows[i + 1] : nil, documents), origin = BackupWords.made(m.made), draws = BackupWords.draws(m.mediaPath)
            let takes = takes(m), each = takes?.map(\.at) ?? [0]
            if m.kind == "image" { pictures[m.id] = Dictionary(uniqueKeysWithValues: zip(each, new)) }
            for (n, e) in new.enumerated() {
                add(e, at: m.createdAt); said[m.id] = e.id
                if e.kind == .card { cards[m.id] = e }
                if e.kind == .picture, let origin {
                    e.made = origin.made
                    e.made?.from = source(origin.from, origin.take)
                    let with = origin.with.compactMap { w in source(w.from, w.take).map { Made.Used(from: $0, photo: w.photo ?? false) } }
                    if !with.isEmpty { e.made?.with = with }
                    if let takes { e.made?.seed = takes[n].take.seed }
                }
                if e.role == .user, e.kind == .text, let draws { e.draws = true; e.changes = source(draws.from, draws.take); e.sure = draws.sure && e.changes != nil; e.turned = draws.turned }
            }
            if let p = m.mediaPath?.split(separator: ":", omittingEmptySubsequences: false), p.count == 3, p[0] == "ui" { Int(p[1]).flatMap { cards[$0] }?.picks = p[2].split(separator: ",").compactMap { Int($0) } }
            papers.filter { $0.createdAt == m.createdAt }.forEach(way)
            if m.id <= t.summaryUpTo ?? 0 { c.summed = order - 1 }
        }
        papers.forEach(way)
        c.summary = c.summed >= 0 ? t.summary ?? "" : ""
        if c.summary.isEmpty { c.summed = -1 }
        c.changed = Date(milliseconds: t.updatedAt)
        return c.id
    }
    private func every(_ m: BackupDoc.Message) -> [BackupDoc.Take] { m.tiles.flatMap { try? JSONDecoder().decode([BackupDoc.Take].self, from: Data($0.utf8)) } ?? [] }
    /// The finished ones of several pictures for one prompt, each with its place among them. Nil for a single picture.
    private func takes(_ m: BackupDoc.Message) -> [(at: Int, take: BackupDoc.Take)]? {
        let all = every(m)
        return all.isEmpty ? nil : all.enumerated().filter { ["ready", BackupWords.deleted].contains($0.element.state) }.map { ($0.offset, $0.element) }
    }
    private func card(_ json: String) -> BackupDoc.Card? { try? JSONDecoder().decode(BackupDoc.Card.self, from: Data(json.utf8)) }

    /// A message of Android can be more than one entry here, such as a prompt with several pictures, and one that nothing here can show is none.
    private func entries(_ m: BackupDoc.Message, next: BackupDoc.Message?, _ documents: [Int: Document]) -> [Entry] {
        guard let role = Turn.Role(rawValue: m.role) else { return [] }
        func picture(_ kind: Entry.Kind, _ path: String?) -> Entry {
            let e = Entry(order: 0, role: role, kind: kind, text: m.content, file: BackupWords.file(path).flatMap { media.contains($0) ? $0 : nil })
            e.gone = e.file == nil; e.model = m.model
            return e
        }
        switch m.kind ?? "text" {
        case "image" where role == .user && m.content.isEmpty && next?.role == m.role: return [picture(.photo, m.mediaPath)]
        case "image" where role == .user:
            let e = question(m), p = picture(.text, m.mediaPath)
            e.file = p.file; e.gone = p.gone
            return [e]
        case "image":
            guard let there = takes(m) else {
                let e = picture(.picture, m.mediaPath)
                e.cost = m.cost
                return [e]
            }
            let all = there.map { picture(.picture, $0.take.path) }
            if all.isEmpty { return [Entry(order: 0, role: .system, kind: .fault, text: every(m).compactMap(\.why).first { !$0.isEmpty } ?? "Could not draw that.")] }
            all[0].cost = m.cost
            return all
        case "error":
            let e = Entry(order: 0, role: .system, kind: .fault, text: m.content), f = BackupWords.fault(m.mediaPath)
            e.cut = f.cut; e.reason = f.reason
            if let a = BackupWords.asked(f.tag) { e.asked = a.asked; e.another = a.asked }
            e.place = place(m.mediaPath)
            return [e]
        case "memory": return [Entry(order: 0, role: .system, kind: .memory, text: m.content)]
        case "memory_offer": return [Entry(order: 0, role: .system, kind: .memoryOffer, text: m.content)]
        case "ui": return [Entry(order: 0, role: .system, kind: .card, text: m.content)]
        case "bill":
            guard var b = Bill(m.content) else { return [] }
            b.keep(media)
            return [Entry(order: 0, role: .system, kind: .bill, text: b.text)]
        case "form":
            guard var f = FormCard(m.content) else { return [] }
            f.keep(media)
            return [Entry(order: 0, role: .system, kind: .form, text: f.text)]
        case "letter":
            guard var n = LetterNote(m.content) else { return [] }
            n.files = n.files.filter(media.contains)
            if !media.contains(n.words) { n.words = "" }
            n.home = nil
            // One that was deleted in the list of Android has no row any more.
            if let rows = doc.reminders, case let live = Set(rows.map(\.id)) { n.reminders = n.reminders.map { var t = $0; if !live.contains(t.id) { t.off = true }; return t } }
            return [Entry(order: 0, role: .system, kind: .letter, text: n.text)]
        case "folder": return [Entry(order: 0, role: .system, kind: .folder, text: m.content)]
        case "computer_job": return [Entry(order: 0, role: .system, kind: .computerJob, text: m.content)]
        case "computer_sign_in": return [Entry(order: 0, role: .system, kind: .computerSignIn, text: m.content)]
        case "doctors": return [Entry(order: 0, role: .system, kind: .doctors, text: m.content)]
        case "research": return ResearchRun(m.content).map { [Entry(order: 0, role: .system, kind: .research, text: $0.halted.text)] } ?? []
        case "watchDraft", "watch_draft": return [Entry(order: 0, role: .system, kind: .watchDraft, text: m.content)]
        case "watchUpdate", "watch_update": return [Entry(order: 0, role: .system, kind: .watchUpdate, text: m.content)]
        case "document":
            guard let k = card(m.content), let d = documents[k.doc] else { return [] }
            return [Entry(order: 0, role: .system, kind: .document, text: DocCard(doc: d.id, name: k.name, about: k.about ?? "", version: k.version ?? 1, whole: k.whole ?? true).kept)]
        // The words of a clip stay, as an answer: no sound comes with a backup.
        case "text", "audio":
            if role == .user { return [question(m)] }
            guard role == .assistant else { return [] }
            // A call that a person made on a card has no words and no model.
            let own = m.content.isEmpty && m.model == nil && m.mediaPath == nil && m.toolJson != nil
            let e = Entry(order: 0, role: own ? .system : role, text: m.content)
            e.model = m.model; e.cost = m.cost; e.steps = BackupWords.steps(m.toolJson)
            if let a = BackupWords.asked(m.mediaPath) { e.asked = a.asked; e.another = a.added ? a.asked : nil; e.place = a.added ? place(m.mediaPath) : nil }
            return [e]
        default: return []
        }
    }
    private func question(_ m: BackupDoc.Message) -> Entry {
        let q = BackupWords.question(m.content), e = Entry(order: 0, role: .user, text: q.words)
        e.part = q.part; e.search = m.mediaPath == "mode:search"; e.found = m.mediaPath == "mode:web"
        var shots = (m.shots ?? []).filter(media.contains)[...]
        for (i, f) in q.files.enumerated() {
            let words = f.file.flatMap { media.contains($0) ? try? Data(contentsOf: folder.appending(path: $0)) : nil }, text = words.flatMap { FileText($0) }
            let a = Attached(order: i, name: f.name, text: text ?? FileText(unit: FileText.part, parts: [], total: 0))
            // As they came, because a private file is known by these bytes.
            if text != nil, let words { a.words = words }
            a.status = f.status; a.sent = f.sent; a.whole = f.whole; a.gone = text == nil; a.created = Date(milliseconds: m.createdAt)
            if let o = f.file?.replacing(".txt", with: ".orig"), media.contains(o), let d = try? Data(contentsOf: folder.appending(path: o)) { a.original = (try? store.keep(d, as: "pdf")) ?? "" }
            a.shots = Array(shots.prefix(text?.shown.count ?? 0)); shots = shots.dropFirst(a.shots.count)
            store.context.insert(a)
            a.entry = e
        }
        return e
    }

    // MARK: Settings

    /// The addresses and keys that are on this iPhone stay. Returns how many services still need a sign-in, the search that needs its key, and whether a tool asks again.
    private func settings() -> (services: Int, search: SearchKind?, asks: Bool) {
        var s = joined.settings
        s.connectedLine = false
        s.fromBackup = true
        s.voice = doc.ttsVoice; s.speed = doc.ttsSpeed ?? s.speed; s.phoneSpeaks = doc.phoneSpeaks ?? s.phoneSpeaks; s.look = Settings.Look(rawValue: doc.theme) ?? s.look; s.instructions = doc.instructions
        s.language = doc.language ?? s.language
        var asks = false
        for t in Tools.all + MemTools.all + ComputerTools.all {
            guard let level = doc.toolOn[t.name] == false ? .off : doc.toolPerm[t.name].flatMap(Permission.init), t.levels.contains(level) else { continue }
            // What runs by itself on Android may only open a draft there, and do the thing itself here. So here it asks until somebody says so.
            let again = level == .auto && t.usual == .ask && doc.app != BackupDoc.iPhone
            asks = asks || again
            s.levels[t.name] = again ? .ask : level
        }
        s.searchURLs.merge((doc.searchUrls ?? [:]).filter { !$0.value.isEmpty }) { $1 }
        s.searchOff = doc.searchOff ?? []; s.searchRests = [:]; s.searchLast = [:]
        let wanted = doc.searchBy.flatMap(SearchKind.init) ?? s.search, ready = wanted == .builtIn || wanted.ready(url: s.searchURLs[wanted.rawValue] ?? "", hasKey: !app.searchLogin(wanted).key.isEmpty || app.keyShut(wanted))
        if ready { s.searchBy = wanted.rawValue }
        s.suggestionsOn = doc.suggestionsOn ?? s.suggestionsOn; s.aboutOff = doc.aboutOff ?? s.aboutOff; s.aboutCount = doc.aboutCount ?? s.aboutCount; s.aboutGone = doc.aboutGone ?? s.aboutGone
        s.suggestionLedger = doc.suggestionLedger ?? s.suggestionLedger
        app.settings = s
        app.mem.sync.skipped.formUnion(doc.memSkip ?? [])
        // One that never had a key can be asked at once.
        Task { [app] in await app.refresh() }

        var open = 0
        for c in doc.servers where Address.whole(c.url) {
            let token = c.token ?? "", on = c.enabled != false && c.permission != "off"
            if app.connections.all.contains(where: { $0.url == c.url }) { continue }
            guard let new = try? app.connections.add(name: c.name, url: c.url, key: token) else { continue }
            if !on { app.connections.turn(new, on: false) }
            if token.isEmpty { open += 1 }
        }
        return (open, ready ? nil : wanted, asks)
    }

    private func missing(services: Int, search: SearchKind?, asks: Bool, pictures: Bool, lost: Int) -> [String] {
        let others = app.settings.servers.filter { $0.needsKey && (app.ready || $0.id != app.settings.of(.chat).id) }.map(\.name)
        return [
            app.ready ? "The key of your model server is never in a backup. It stays as it is on this iPhone." : "The key of your model server is never in a backup. Enter it when you connect.",
            others.isEmpty ? nil : "Keys for model servers: \(ServerWords.join(others)). They are never written to a backup. Enter them in Settings.",
            joined.odd.isEmpty ? nil : joined.odd.map { "\($0.job.title) on \($0.server)" }.joined(separator: ", ") + ". It has a path of its own there, which only Caboose on Android can use.",
            search.map { "The key for \($0.label). Enter it in Settings, Web search. Until then Caboose searches as it did here." },
            services > 0 ? "The sign-in to \(plural(services, "service")). Open Settings, Services to sign in or to enter a key." : nil,
            // A file without a password has no folders, and it does not say which chats were locked.
            lost == 0 ? nil : doc.folders == nil && doc.chatFolders != nil ? "\(plural(lost, "chat")) belonged to a folder that is not on this iPhone. \(lost == 1 ? "It opens" : "They open") like any other chat." : "The lock on \(plural(lost, "chat")) about \(HealthWords.yourHealth). The folder is not in this backup, or the backup does not say which one it was.",
            doc.folders == nil && doc.chatFolders != nil ? "\(BackupPlan.open) A backup without a passphrase leaves them out. What this iPhone has of them stays." : nil,
            asks ? "The Always for some tools of the Android phone. They do more by themselves here, so they ask until you allow it." : nil,
            pictures ? nil : "Pictures and files. This backup was made without them.",
        ].compactMap(\.self)
    }
}
