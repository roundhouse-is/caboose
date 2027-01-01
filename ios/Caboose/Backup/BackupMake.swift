import Foundation
import SwiftData

/// What a backup holds of this iPhone.
struct BackupMake {
    let app: AppModel
    private var store: Store { app.store }
    private(set) var media: [BackupFile.Media] = []
    private var named: Set<String> = []
    private var reminders: [BackupDoc.Reminder] = [], notices = 0

    init(_ app: AppModel) { self.app = app }

    /// Writes the phone as it is now to `url`. An empty `pass` leaves the file open.
    static func write(_ app: AppModel, pass: String, pictures: Bool, to url: URL, progress: @escaping @Sendable (Double) -> Void = { _ in }) async throws -> BackupHeader {
        // A backup that leaves out a key looks whole, and nobody would know.
        if !pass.isEmpty, app.connections.all.contains(where: app.connections.shut) { throw BackupFault(KeyShut.words("key of a service"), passes: true) }
        // A file may stay behind. Then the word on it goes with what is left of its paper.
        try await app.store.privates.settled()
        var make = BackupMake(app)
        let doc = make.doc(keys: !pass.isEmpty), media = pictures ? make.media : []
        var h = doc.header
        h.encrypted = !pass.isEmpty; h.device = "iPhone"; h.files = 0
        h.mediaFiles = media.count; h.mediaBytes = media.reduce(0) { $0 + $1.size }; h.mediaIncluded = pictures
        try await BackupFile.write(JSONEncoder().encode(doc), h, media, pass: pass, to: url, progress: progress)
        return h
    }
    /// Bytes of the pictures and files that can be left out.
    static func size(_ app: AppModel) -> Int {
        var make = BackupMake(app)
        _ = make.doc(keys: false)
        return make.media.reduce(0) { $0 + $1.size }
    }

    private mutating func add(_ file: String) {
        let url = store.media.appending(path: file)
        if FileManager.default.fileExists(atPath: url.path), named.insert(file).inserted { media.append(.init(name: file, source: .file(url))) }
    }
    private mutating func add(_ f: Attached) -> BackupWords.File {
        let name = "doc-\(f.id.uuidString.lowercased().replacing("-", with: "")).txt"
        if !f.gone { media.append(.init(name: name, source: .data(f.words))) }
        f.shots.forEach { add($0) }
        // The PDF that can be read again goes the way its words go, under the name of its words with another ending.
        if !f.gone, !f.original.isEmpty { let o = store.media.appending(path: f.original); if FileManager.default.fileExists(atPath: o.path) { media.append(.init(name: name.replacing(".txt", with: ".orig"), source: .file(o))) } }
        // One that never went out has only its name.
        let sent = f.sent.isEmpty ? FileMessage.head(f.name, f.status) + (f.text.map { FileMessage.wrap(f.name, $0.unit, $0.total, "", pasted: $0.pasted) } ?? "") : f.sent
        return .init(name: f.name, status: f.gone ? "File deleted" : f.status, file: f.gone ? nil : name, whole: f.whole, sent: sent)
    }

    /// A card of a letter. Its notices get numbers that no other card has, because Android keeps those of all cards together.
    private mutating func add(_ note: LetterNote, folders: Bool) -> LetterNote {
        var n = note
        n.media.forEach { add($0) }
        // The folder goes by its number, and only where the folders go along.
        n.folder = folders ? n.home.flatMap(store.folder)?.code ?? 0 : 0; n.home = nil
        let now = Date.now
        n.reminders = n.reminders.map { t in
            var t = t
            notices += 1; t.id = notices
            // One without a row is one that was deleted.
            if t.off != true, let time = t.time, case let at = time.date(.current) {
                reminders.append(.init(id: t.id, text: LetterSteps.notice(t.items.map { n.letter.items[$0] }, time), at: at.milliseconds, shownAt: at <= now ? at.milliseconds : 0))
            }
            return t
        }
        return n
    }

    /// `keys` says whether the fixed keys of connected services and the folders with their mails go along. Those of model servers and searches and every sign-in never do.
    mutating func doc(keys: Bool) -> BackupDoc {
        let s = app.settings.withoutComputers, every = (try? store.context.fetch(FetchDescriptor<Chat>(sortBy: [SortDescriptor(\.created)]))) ?? []
        // Without a password the file has nothing of the private notes, and does not say that there are any. With one their chats go last, and then out
        // of all other parts.
        let chats = every.filter { $0.person == 0 } + (keys ? every.filter { $0.person != 0 } : [])
        var talks: [BackupDoc.Talk] = [], messages: [BackupDoc.Message] = [], papers: [BackupDoc.Paper] = [], versions: [BackupDoc.Version] = []
        var said: [UUID: Int] = [:], slips: [(at: Int, card: FolderSlip)] = []
        for c in chats {
            let id = c.id.uuidString.lowercased()
            var numbers: [UUID: Int] = [:], summed = 0
            for d in c.papers {
                let n = papers.count + 1
                numbers[d.id] = n
                papers.append(.init(id: n, conversationId: id, name: d.name, about: d.about, kind: d.kindName, createdAt: d.created.milliseconds, updatedAt: d.changed.milliseconds))
                for v in d.ordered.reversed() {
                    DocPictures.used(v.text).forEach { add($0) }
                    versions.append(.init(id: versions.count + 1, documentId: n, number: v.number, text: v.text, whole: v.whole, byUser: v.byUser, createdAt: v.created.milliseconds))
                }
            }
            // A pick is kept with the question that it sent.
            var picked: String?, sent: [UUID: Int] = [:]
            for e in c.ordered {
                var m = BackupDoc.Message(id: messages.count + 1, conversationId: id, role: e.roleName, content: e.text, createdAt: e.created.milliseconds, model: e.model, cost: e.cost)
                if let f = e.file { add(f) }
                sent[e.id] = m.id; said[e.id] = m.id
                // Android keeps the photo in front of words that say what to draw from it.
                let apart = e.draws && e.file != nil
                if apart {
                    messages.append(.init(id: m.id, conversationId: id, role: e.roleName, content: "", createdAt: m.createdAt, kind: "image", mediaPath: e.file.map(BackupWords.path)))
                    m.id += 1
                }
                switch e.kind {
                case .text where e.role == .user:
                    m.content = Quote.join(e.part, e.text) + e.files.map { BackupWords.sent(add($0)) }.joined()
                    let shots = e.files.flatMap(\.shots)
                    if !shots.isEmpty { m.shots = shots }
                    if !apart, e.file != nil || e.gone { m.kind = "image"; m.mediaPath = e.file.map(BackupWords.path) ?? BackupWords.deleted } else { m.mediaPath = picked ?? (e.draws ? BackupWords.draws(e.changes.flatMap { sent[$0] }, sure: e.sure, turned: e.turned) : e.search ? "mode:search" : e.found ? "mode:web" : nil); picked = nil }
                // The receipt of what a person did on a card, which Android keeps as an answer without words.
                case .text where e.role == .system: m.role = Turn.Role.assistant.rawValue; m.toolJson = BackupWords.json(e.steps)
                case .text:
                    m.mediaPath = BackupWords.tag(asked: e.asked, another: e.another, place: e.place); m.toolJson = BackupWords.json(e.steps)
                case .photo, .picture:
                    m.kind = "image"; m.mediaPath = e.file.map(BackupWords.path) ?? BackupWords.deleted
                    m.made = e.made.map { made in BackupWords.origin(made, made.from.flatMap { sent[$0] }, with: (made.with ?? []).compactMap { w in sent[w.from].map { .init(from: $0, take: nil, photo: w.photo) } }) }
                case .fault:
                    m.role = Turn.Role.assistant.rawValue; m.kind = "error"; m.mediaPath = BackupWords.ref(cut: e.cut, reason: e.reason, another: e.another, server: e.place ?? app.settings.of(.chat).id, place: e.place)
                case .memory: m.kind = "memory"
                case .memoryOffer: m.kind = "memory_offer"
                case .research:
                    guard let r = e.research else { continue }
                    m.kind = "research"; m.content = r.halted.text; m.cost = nil
                case .bill:
                    guard let b = e.bill else { continue }
                    m.kind = "bill"; m.content = b.text
                    b.files.forEach { add($0) }
                case .form:
                    guard let f = e.form else { continue }
                    m.kind = "form"; m.content = f.text
                    f.files.forEach { add($0) }
                case .letter:
                    guard let n = e.letter.map({ add($0, folders: keys) }) else { continue }
                    m.kind = "letter"; m.content = n.text; m.mediaPath = n.media.first.map(BackupWords.path)
                // As the clips of Android: their words, without the sound, which is in the caches and can be made again.
                case .audio:
                    guard let n = e.audio else { continue }
                    m.role = Turn.Role.assistant.rawValue; m.kind = "audio"; m.content = n.shown
                case .folder:
                    // The card of a person holds numbers of this iPhone. What it noted is in the folder.
                    guard let card = FolderSlip(e.text), card.people == nil else { continue }
                    m.kind = "folder"; slips.append((messages.count, card))
                case .shopDraft: m.kind = "shopDraft"
                case .shopListing: m.kind = "shopListing"
                case .computerJob: m.kind = "computer_job"
                case .computerSignIn: m.kind = "computer_sign_in"
                case .doctors: m.kind = "doctors"
                case .shopIdeas: m.kind = "shopIdeas"
                case .watchDraft: m.kind = "watchDraft"
                case .watchUpdate: m.kind = "watchUpdate"
                case .selfHelp, .messageDraft:
                    continue
                case .card:
                    m.kind = "ui"
                    if let p = e.picked { picked = "ui:\(m.id):\(p)" }
                case .document:
                    guard let card = DocCard.of(e), let n = numbers[card.doc] else { continue }
                    m.kind = "document"
                    m.content = BackupWords.text(BackupDoc.Card(doc: n, name: card.name, about: card.about, version: card.version, whole: card.whole, kind: c.paper(card.doc)?.kindName))
                }
                messages.append(m)
                if e.order <= c.summed { summed = m.id }
            }
            talks.append(.init(id: id, title: c.title, createdAt: c.created.milliseconds, updatedAt: c.changed.milliseconds, pinned: c.pinned, summary: c.summary, summaryUpTo: summed,
                               folder: keys ? c.folder.flatMap(store.folder)?.code : nil, closedAt: c.closed?.milliseconds, forgot: c.forgot))
        }
        let secret = chats.filter { $0.person != 0 }, hidden = Set(secret.map { $0.id.uuidString.lowercased() })
        let kept = Array(Insights.carried(app.memories.all.map(\.thing), locked: keys).reversed()), numbered = kept.enumerated().reduce(into: [UUID: Int]()) { $0[$1.element.id] = $1.offset + 1 }
        let folders = FolderCopy.of(store.shelf, said, things: numbered), papered = Dictionary(grouping: folders.copy.mails, by: \.folderId), saved = Set(talks.map(\.id)).subtracting(hidden), shelf = Set(folders.copy.folders.map(\.id))
        // A paper has its number in the file only where the folders go along. The rows of a folder stand there in its own order.
        let links = ChatFolders.held(store, app.links) { f, n in keys ? f.mails.firstIndex { $0.id == n }.flatMap { i in papered[f.code].flatMap { i < $0.count ? $0[i].id : nil } } ?? 0 : 0 }
            .filter { saved.contains($0.chat) && shelf.contains($0.folder) }, about = keys ? links : ChatFolders.bare(links)
        for (at, card) in slips { messages[at].content = card.saved(store.folder(card.folder), folders.entries[card.folder] ?? [:]) }
        let privates = keys ? takeOut(secret, folders, &talks, &messages, &papers, &versions) : nil
        // The papers that the person put into folders are nowhere else. They go where the folders go.
        if keys { for p in folders.papers { media.append(.init(name: p.saved, source: .file(FolderFiles.url(store, p.file)))) } }
        func fact(_ n: Int, _ m: AboutThing) -> BackupDoc.Fact {
            .init(id: n, text: m.text, source: m.found ? Insights.found : m.learned ? "learned" : "you", createdAt: m.created.milliseconds, pinned: m.pinned, never: m.never, neverAt: m.neverAt?.milliseconds ?? 0, topic: m.topic, chat: m.chat?.uuidString.lowercased() ?? "", said: m.said, key: m.key, counted: m.counted, fresh: m.fresh)
        }
        let facts = kept.enumerated().map { fact($0.offset + 1, $0.element) }
        let services = app.connections.all.enumerated().map { BackupDoc.Service(id: $0.offset + 1, name: $0.element.name, url: $0.element.url, token: keys ? app.connections.key($0.element) : "", enabled: $0.element.on, permission: "ask") }
        let plans = (try? store.context.fetch(FetchDescriptor<Automation>(sortBy: [SortDescriptor(\.number)]))) ?? [], there = Set(chats.map(\.id))
        func ended(_ r: AutomationRun) -> (status: String, text: String) {
            switch r.end {
            case .ok, .unsure: (r.status, r.text)
            case .missed: (RunEnd.fault.rawValue, "It did not run.")
            default: (RunEnd.fault.rawValue, r.text)
            }
        }
        let runs = plans.flatMap { a in a.history.reversed().map { r in (a.number, r, ended(r)) } }.enumerated().map { i, r in
            BackupDoc.Run(id: i + 1, automationId: r.0, at: r.1.at.milliseconds, status: r.2.status, text: r.2.text, conversationId: r.1.chat.flatMap { there.contains($0) ? $0.uuidString.lowercased() : nil })
        }
        let skills = app.skills.all, texts = skills.flatMap { k in k.ordered.reversed().map { (k, $0, $0.text(k.name)) } }
        // The other phone has to know which names a person said that no list has. The usual chat model is kept only where somebody typed it.
        func typed(_ m: ModelServer) -> [BackupDoc.Typed]? {
            let all = Job.allCases.compactMap { j -> BackupDoc.Typed? in
                let p = s.pick(j), known = app.states[m.url].list
                guard p.server == m.id, !p.model.isEmpty, j == .chat && p.model == AppModel.usualChat(m.url) || known.map({ l in !l.models.contains { $0.id == p.model } && (l.models.isEmpty || !l.kinds) }) == true else { return nil }
                return .init(model: p.model, job: j.saved)
            }
            return all.isEmpty ? nil : all
        }
        return BackupDoc(
            createdAt: Date.now.milliseconds, conversations: talks, messages: messages, memories: facts, automations: plans.map { a in
                let last = a.last, end = last.map(ended)
                return .init(id: a.number, name: a.name, prompt: a.prompt, kind: a.kind, hour: a.hour, minute: a.minute, onceAt: a.once?.milliseconds ?? 0, enabled: a.on, lastRun: last?.at.milliseconds ?? 0, lastStatus: end?.status ?? "", lastResult: end?.text ?? "")
            }, servers: services,
            chatModel: s.jobs[Job.chat.rawValue].flatMap { $0.model.isEmpty ? nil : $0.model } ?? Job.chat.usual, imageModel: app.model(.images), sttModel: app.model(.hear), ttsModel: app.model(.speak), ttsVoice: s.voice, ttsSpeed: s.speed, theme: s.look.rawValue, instructions: s.instructions,
            toolOn: s.levels.mapValues { $0 != .off }, toolPerm: s.levels.filter { $0.value != .off }.mapValues(\.rawValue),
            modelServers: s.servers.map { m in
                let plan = ChatGpt.owns(m.url)
                return .init(id: m.id, name: m.name, url: plan ? Service.chatGpt.real : m.url, keyed: plan || m.needsKey || !app.states[m.url].key.isEmpty || app.states[m.url].shut, typed: typed(m), login: plan ? ChatGpt.login : nil)
            },
            jobs: Dictionary(uniqueKeysWithValues: Job.allCases.compactMap { j in s.jobs[j.rawValue].map { (j.saved, .init(server: $0.server, model: $0.model)) } }),
            searchBy: s.searchBy, searchUrls: s.searchURLs, searchOff: s.searchOff, phoneSpeaks: s.phoneSpeaks, language: s.language, documents: papers, documentVersions: versions,
            skillsIncluded: true, skills: skills.map { .init(id: $0.key, name: $0.name, head: $0.head, enabled: $0.ready, pinned: $0.pinned, source: $0.sourceName, trust: $0.source == .mine ? "MINE" : $0.reviewed ? "REVIEWED" : "UNREVIEWED", reviewedHash: $0.read, createdAt: $0.created.milliseconds, updatedAt: $0.changed.milliseconds) },
            skillVersions: texts.map { k, v, t in
                .init(skillId: k.key, v: v.number, description: t.about, body: t.body, allowedTools: JSON.array(t.tools.map { .string($0) }).encoded, extra: JSON.object(t.extra.map { .init($0.key, .string($0.value)) }).encoded, contentHash: v.mark, origin: v.originName, rationale: v.why, createdAt: v.created.milliseconds)
            },
            skillFiles: texts.flatMap { k, v, t in t.files.map { .init(skillId: k.key, v: v.number, path: $0.path, kind: $0.kind, text: $0.text, bytes: $0.bytes) } },
            memSkip: app.mem.sync.skipped.subtracting(every.filter { $0.person != 0 }.map { $0.id.uuidString.lowercased() }).sorted(), runs: runs, runTools: Dictionary(uniqueKeysWithValues: plans.compactMap { a in a.tools.map { ("\(a.number)", $0) } }), runToolsForHelpers: true, reminders: reminders, folders: keys ? folders.copy : nil, shop: keys ? ShopCopy.of(store) : nil, watches: keys ? WatchCopy.of(store) : nil, parcels: keys ? app.parcels.copy() : nil, suggestionsOn: s.suggestionsOn, aboutOff: s.aboutOff, aboutCount: s.aboutCount, aboutGone: s.aboutGone, suggestionLedger: s.suggestionLedger, notSuggested: keys ? NotSuggestedStore(context: store.context).copy : nil, chatFolders: about, privatePapers: store.privates.all, privateNotes: privates, app: BackupDoc.iPhone)
    }
    /// The private notes with the chats `secret` begun from them, which leave the other parts.
    private func takeOut(_ secret: [Chat], _ folders: (copy: FolderCopy, entries: [UUID: [Int: Int]], papers: [(saved: String, file: PaperFile)]), _ talks: inout [BackupDoc.Talk], _ messages: inout [BackupDoc.Message],
                         _ papers: inout [BackupDoc.Paper], _ versions: inout [BackupDoc.Version]) -> PrivateCopy {
        let notes = store.shelf.flatMap { f in f.privates.compactMap { n in (folders.entries[f.id]?[n.about]).map { (f.code, $0, n) } } }.enumerated().map { i, r in
            PrivateCopy.Note(about: r.1, words: r.2.words, id: i + 1, folderId: r.0, at: r.2.at.milliseconds, changed: r.2.changed?.milliseconds ?? 0)
        }
        let whom = Dictionary(secret.compactMap { c in c.folder.flatMap { folders.entries[$0]?[c.person] }.map { (c.id.uuidString.lowercased(), $0) } }) { a, _ in a }, ids = Set(secret.map { $0.id.uuidString.lowercased() })
        let mine = papers.filter { ids.contains($0.conversationId) }, numbers = Set(mine.map(\.id))
        defer {
            talks.removeAll { ids.contains($0.id) }; messages.removeAll { ids.contains($0.conversationId) }
            papers.removeAll { ids.contains($0.conversationId) }; versions.removeAll { numbers.contains($0.documentId) }
        }
        return PrivateCopy(notes: notes, chats: talks.compactMap { t in whom[t.id].map { n in var t = t; t.folder = -n; return t } }, messages: messages.filter { whom[$0.conversationId] != nil },
                           documents: mine.filter { whom[$0.conversationId] != nil }, versions: versions.filter { numbers.contains($0.documentId) })
    }
}

extension Job {
    /// Its name in a backup.
    nonisolated var saved: String { switch self { case .chat: "chat"; case .second: "second"; case .research: "research"; case .images: "images"; case .hear: "stt"; case .speak: "tts"; case .live: "live" } }
}
