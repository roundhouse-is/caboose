import Foundation
import SwiftData

@Model final class Chat {
    var id = UUID()
    var title = ""
    var created = Date.now
    /// Not `updated`: every object of the store has a Bool of that name below, and iOS 26 reads that one, which made each date 1 January 2001.
    var changed = Date.now
    var pinned = false
    /// The system prompt, written once. See `Prompt.system`.
    var system = ""
    /// What stands for the older part of a long chat, and the place of the last entry that it covers. See `Summary`.
    var summary = ""
    var summed = -1
    /// The tools of servers this chat carries, in the order they came, with a comma between two.
    var carries = ""
    /// Tools asked for or called in any turn, which making room never drops, with a comma between two.
    var markedTools = ""
    /// Tools refused in a large window last turn, tried once at the start of the next, with a comma between two.
    var pendingTools = ""
    /// The message that the picked tools belong to, and those tools, so a retry keeps them protected.
    var pickedFor = ""
    var pickedTools = ""
    /// What is there of an answer that is being written, and the other model that writes it. It is nil when none is, so one that is found at a
    /// start was cut off by the end of the app. See `Store.keepHalves`.
    var half: String?
    var halfBy: String?
    /// The server that it was asked on, when that is not the one of the chats.
    var halfAt: String?
    /// The steps of that answer so far, as `HalfTurn`.
    var halfTurn: Data?
    /// A scheduled run wrote it.
    var scheduled = false
    /// An answer finished while this chat was not open on screen.
    var unseen = false
    /// The folder whose page this chat was asked from, as a question that folds into Work. Such a chat has no row in Chats.
    var folder: UUID?
    /// It was begun from the private notes about this person of `folder`, see `PrivateNotes`. 0 for any other chat.
    var person = 0
    /// When that question ended: Close, leaving the page, or a new one after 30 minutes of quiet.
    var closed: Date?
    /// Something that came from this chat was deleted from About me. It keeps nothing more by itself, see `AboutMe.verdict`.
    var forgot = false
    @Relationship(deleteRule: .cascade, inverse: \Entry.chat) var entries: [Entry] = []
    @Relationship(deleteRule: .cascade, inverse: \Waiting.chat) var waiting: [Waiting] = []
    @Relationship(deleteRule: .cascade, inverse: \Document.chat) var documents: [Document] = []

    init(title: String, system: String) { self.title = title; self.system = system }
    var ordered: [Entry] { entries.sorted { $0.order < $1.order } }
}

/// One item of a thread.
@Model final class Entry {
    /// `photo` is one of several photos of a question, which follows with the last of them and goes out with all in one message. `fault` says why
    /// an answer is missing or cut, `memory` that something was remembered, `card` is what `ui_show` drew, and `document` the way to a document
    /// that an answer wrote, `research` how research in this chat stands, `bill` a bill to pay, `folder` the card of a folder, by its id, `letter` what a letter wants, and `memoryOffer` a fact that waits for the person, and `audio` a sound that was made, see
    /// `AudioNote`. None of these goes to the model.
    enum Kind: String, Codable { case text, photo, picture, fault, memory, card, document, research, bill, folder, letter, audio, selfHelp, messageDraft, shopDraft, shopListing, doctors, shopIdeas, computerJob, computerSignIn, memoryOffer, form, watchDraft, watchUpdate }
    var id = UUID()
    var order = 0
    var created = Date.now
    var roleName = Turn.Role.user.rawValue
    var kindName = Kind.text.rawValue
    var text = ""
    var stepData: Data?
    /// What the person did to the events of the answer with a tap on their card, see `EventTap`.
    var tapData: Data?
    /// The model that gave the answer, as the server named it, and the one that was asked for.
    var model: String?
    var asked: String?
    /// Set on all that **Ask another model** added: the model that was asked for it.
    var another: String?
    /// The id of the server that was asked or failed, when it is not the one that chats run on.
    var place: String?
    /// A file in the media folder of the store.
    var file: String?
    /// Its photo or picture was deleted, and a line says so in its place.
    var gone = false
    /// On a question: the part of an answer or a document that it is about.
    var part = ""
    /// On a question: it was asked in Search mode.
    var search = false
    /// On a question: the app found by itself that it needs the web, so its answer is checked as in Search mode.
    var found = false
    /// On a question: it was asked with Make a picture, so it is drawn and not answered. `changes` is the picture that it was to change, and
    /// `sure` says that the person picked it.
    var draws = false
    var changes: UUID?
    var sure = false
    /// The place among its photos of the one that was picked to be changed. Nil for the picture in `changes`, or else the first photo.
    var turned: Int?
    /// How many pictures were asked for with Make a picture, so that Draw again draws as many. Nil for one.
    var many: Int?
    /// On a question of **Make a plan**: the day of the trip that it is about.
    var plans: String?
    /// On a picture: how it came to be.
    var madeData: Data?
    /// On a question: what else went out with it, which every later turn sends again. Nothing on the screen shows either, and they go with it.
    var tail = ""
    var keptData: Data?
    /// On a fault: part of an answer stands above it.
    var cut = false
    /// On a fault of a known service: which `ServiceFault` it was.
    var reason: String?
    /// What the answer cost in dollars, when the service said it.
    var cost: Double?
    /// On a card: what was picked on it, as indexes with a comma between two. It can be picked once.
    var picked: String?
    /// On research that is not finished: how far it is, see `ResearchKept`. It goes with the report and is in no backup.
    var notesData: Data?
    var chat: Chat?
    @Relationship(deleteRule: .cascade, inverse: \Meaning.entry) var meanings: [Meaning] = []

    init(order: Int, role: Turn.Role, kind: Kind = .text, text: String, file: String? = nil) {
        self.order = order; roleName = role.rawValue; kindName = kind.rawValue; self.text = text; self.file = file
    }
    var role: Turn.Role { Turn.Role(rawValue: roleName) ?? .system }
    var kind: Kind { Kind(rawValue: kindName) ?? .text }
    var service: ServiceFault? { reason.flatMap(ServiceFault.init) }
    /// On a fault: what a second try can leave out, when the server did not take several pictures.
    var without: String? {
        get { reason.flatMap { $0.hasPrefix(BackupWords.pictures) ? String($0.dropFirst(BackupWords.pictures.count)) : nil } }
        set { reason = newValue.map { BackupWords.pictures + $0 } }
    }
    /// It stands beside an answer and is not one, so the answer above it is still the newest. Words of the system are the receipt of what a
    /// person did on a card.
    var beside: Bool { [.memory, .card, .document, .research, .bill, .folder, .letter, .audio, .selfHelp, .messageDraft, .shopDraft, .shopListing, .doctors, .shopIdeas, .computerJob, .computerSignIn, .memoryOffer, .form, .watchDraft, .watchUpdate].contains(kind) || kind == .text && role == .system }
    var picks: [Int]? {
        get { picked?.split(separator: ",").compactMap { Int($0) } }
        set { picked = newValue?.map(String.init).joined(separator: ",") }
    }
    /// The files that came with a question.
    @Relationship(deleteRule: .cascade, inverse: \Attached.entry) var attached: [Attached] = []
    var files: [Attached] { attached.inOrder }
    /// The message and what came with it, or the steps that an answer did, see `EventDay.sent`. The last photo of a question is on the question.
    var came: [String] {
        if role != .user { return steps.filter { $0.state == .done }.map(\.tool) }
        return (kind == .photo || text == LiveText.noTranscript ? [] : [EventDay.ask]) + (file != nil || gone ? [EventDay.photo] : []) + (files.isEmpty ? [] : [EventDay.file])
    }
    /// What can be read in it. A card is kept as data.
    var words: String {
        if kind == .document { return DocCard.of(text).map { "\($0.name)\n\($0.about)" } ?? "" }
        if kind == .research { return research.map { ([$0.question] + $0.subs).joined(separator: "\n") } ?? "" }
        if kind == .bill { return [bill?.payee.value, bill?.reference.value].compactMap(\.self).joined(separator: "\n") }
        if kind == .form { return form?.searchableWords ?? "" }
        if kind == .letter { return letter.map { n in ([n.letter.sender, n.letter.says] + n.letter.items.flatMap { [$0.words, $0.quote] }).filter { !$0.isEmpty }.joined(separator: "\n") } ?? "" }
        if kind == .folder || kind == .computerJob || kind == .computerSignIn || kind == .memoryOffer { return "" }
        if kind == .audio { return audio?.shown ?? "" }
        if kind == .selfHelp || kind == .messageDraft { return "" }
        if kind == .shopIdeas { return ShopIdeasNote.decode(text)?.ideas.map(\.idea).joined(separator: "\n") ?? "" }
        if kind == .watchDraft { return WatchDraftNote.fallbackText(from: text) }
        if kind == .watchUpdate { return WatchUpdateNote.decode(text)?.plainProse() ?? "" }
        guard kind == .card else { return text }
        return switch Cards.load(text) { case .text(let t): t; case .shown(let c): Cards.words(of: c) }
    }
    /// What stands under an answer: the model the server named, and the price.
    var foot: String {
        // The name stands above an added answer.
        var parts = [another != nil && same || ComputerAsServer.row(model) ? nil : model].compactMap(\.self)
        if let cost, cost > 0 { parts.append(Money.cost(cost)) }
        return parts.joined(separator: " · ")
    }
    /// The server named the model that was asked for, in full or without its maker. A computer has one name for whatever it was asked.
    private var same: Bool { model != nil && (ComputerAsServer.row(asked) || asked == model || asked?.hasSuffix("/\(model!)") == true) }
    /// Said on request: how another model than the chosen one came to write this. Nil when the line under the answer says it all.
    var about: String? {
        if ComputerAsServer.row(model) { return nil }
        let chooses = Service.all.contains { $0.auto == asked }
        if let another, same || chooses || model == nil {
            guard let model else { return "Caboose asked \(another) for another answer. Your server did not say which model wrote it." }
            return "Written by \(model). You asked \(same ? "this model" : another) for another answer."
        }
        guard let model, let asked, !same, !chooses else { return nil }
        return "Written by \(model). Caboose asked your server for \(asked), and the server chose this model."
    }
    /// What is written follows `Kept`, whoever writes it.
    var steps: [Step] {
        get { stepData.flatMap { try? JSONDecoder().decode([Step].self, from: $0) } ?? [] }
        set { stepData = newValue.isEmpty ? nil : try? JSONEncoder().encode(newValue.map(Kept.saved)) }
    }
    var taps: [Step] {
        get { tapData.flatMap { try? JSONDecoder().decode([Step].self, from: $0) } ?? [] }
        set { tapData = newValue.isEmpty ? nil : try? JSONEncoder().encode(newValue) }
    }
    /// Follows `Kept` when it is made, see `KeptRound`.
    var kept: KeptTurn? {
        get { keptData.flatMap { try? JSONDecoder().decode(KeptTurn.self, from: $0) } }
        set { keptData = newValue.flatMap { $0.isEmpty ? nil : try? JSONEncoder().encode($0) } }
    }
    var made: Made? {
        get { madeData.flatMap { try? JSONDecoder().decode(Made.self, from: $0) } }
        set { madeData = newValue.flatMap { try? JSONEncoder().encode($0) } }
    }
    /// What later turns send of it, or nil.
    var turn: Turn? {
        guard [.text, .photo, .picture].contains(kind), role != .system else { return nil }
        let service = kind == .picture && ServicePicture.isService(made)
        return role == .user ? Turn(role: .user, text: Quote.join(part, text), photo: file, pages: files.flatMap(\.shots), leads: kind == .photo, tail: files.map(\.sent).joined() + tail, kept: kept) : Turn(role: .assistant, text: text, drawn: kind == .picture && !service, service: service, another: another)
    }
}

/// A message that waits for the server. It is no part of the thread yet, and the server has seen nothing of it.
@Model final class Waiting {
    var typed = Date.now
    var text = ""
    var part = ""
    var photos: [String] = []
    var search = false
    @Relationship(deleteRule: .cascade, inverse: \Attached.waiting) var attached: [Attached] = []
    var files: [Attached] { attached.inOrder }
    /// It is old and goes out all the same, because somebody said so.
    var agreed = false
    /// On a question of **Make a plan**: the day of the trip that it is about.
    var plans: String?
    var chat: Chat?

    init(text: String, part: String, photos: [String], search: Bool, typed: Date = .now, agreed: Bool = false, plans: String? = nil) { self.text = text; self.part = part; self.photos = photos; self.search = search; self.typed = typed; self.agreed = agreed; self.plans = plans }
    /// What was asked a day ago may not be wanted any more.
    var old: Bool { !agreed && -typed.timeIntervalSinceNow > 86_400 }
}

@Model final class Memory {
    var id = UUID()
    var text = ""
    var learned = false
    var created = Date.now
    /// The answer that it was saved from, or its own id when it came another way. Nil when nobody knows: in a row of version 0.18.1 or
    /// before, and in one of a backup.
    var origin: UUID?
    /// Counts always. The name is the one of the Android app, whose older versions read it in a backup.
    var pinned = false
    /// Turned down: it is kept so that it does not come back, and goes nowhere.
    var never = false
    var neverAt: Date?
    /// One of `AboutMe.topics`. Empty when nobody sorted it yet.
    var topic = ""
    /// The chat that it comes from. Nil when nobody knows, as in every row from before there was About me.
    var chat: UUID?
    /// It goes back to words of the person in that chat, and not to a mail or a page that was read there.
    var said = false
    /// What was counted, see `Insights.Finding`. It stays when the person writes other words, so that it is not found again.
    var key = ""
    /// What it was counted from, as `Insights.Counted` text.
    var counted = ""
    /// It was found and the person has not answered it yet.
    var fresh = false
    /// It was counted from trips or bills.
    var found = false
    @Relationship(deleteRule: .cascade, inverse: \Meaning.memory) var meanings: [Meaning] = []
    init(text: String, learned: Bool, from answer: UUID? = nil) { self.text = text; self.learned = learned; origin = answer ?? id }

    var thing: AboutThing {
        AboutThing(id: id, text: text, learned: learned, pinned: pinned, never: never, neverAt: neverAt, topic: topic, chat: chat, said: said, saved: !learned && (chat != nil || origin.map { $0 != id } == true), created: created, key: key, counted: counted, fresh: fresh, found: found)
    }
    func take(_ t: AboutThing) { text = t.text; learned = t.learned; pinned = t.pinned; never = t.never; neverAt = t.neverAt; topic = t.topic; chat = t.chat; said = t.said; created = t.created; key = t.key; counted = t.counted; fresh = t.fresh; found = t.found }
}

/// The chats, memory and pictures of one lifetime. A temporary chat has a store of its own that is never on disk, so nothing in it has
/// a way into the saved one.
final class Store {
    static let schema = Schema([Chat.self, Entry.self, Waiting.self, Memory.self, Document.self, DocVersion.self, Attached.self, Meaning.self, Skill.self, SkillVersion.self, Automation.self, AutomationRun.self, Folder.self, MailCursor.self, MailBoxSpan.self, MailHead.self, MailSenderSaid.self, ShopPage.self, PriceWatch.self, ShopWatch.self, ShopDeal.self, ShopAlert.self, ShopGift.self, ShopWaitItem.self, NotSuggested.self, PrivatePaper.self, PaperIndex.self, StandingWatch.self, WatchSource.self, WatchEvent.self])
    let container: ModelContainer
    let media: URL
    /// Where the rest of what the app keeps is, next to the chats.
    var home: URL { temporary ? media : media.deletingLastPathComponent() }
    let temporary: Bool
    /// Set once a temporary store is closed so late async work cannot recreate its folder.
    private(set) var discarded = false
    var context: ModelContext { container.mainContext }
    private var _privates: PrivatePapers?
    /// What the person made private. A temporary store has none of it.
    var privates: PrivatePapers {
        if let _privates { return _privates }
        let p = PrivatePapers(self); _privates = p; return p
    }
    func forgetPaperIndex(_ owners: [UUID]) {
        if let _privates { _privates.forgetIndex(owners) } else { PrivatePapers.dropIndex(owners, in: context) }
    }
    /// Unsent drafts for chats on this phone. A temporary store never writes any.
    lazy var drafts = DraftStore(dir: temporary ? nil : home.appending(path: "drafts"))
    /// Set while rows of `Meaning` are saved, which is no change by the user.
    private(set) var savesMeanings = false
    func saveMeanings() { savesMeanings = true; try? context.save(); savesMeanings = false }

    init(_ container: ModelContainer, media: URL, temporary: Bool) {
        self.container = container; self.media = media; self.temporary = temporary
    }

    nonisolated static let place = URL.applicationSupportDirectory.appending(path: "Caboose")
    /// The iPhone was not unlocked since it was turned on: the store is there and iOS does not let anybody read it.
    static var shut: Bool {
        let f = Darwin.open(place.appending(path: "caboose.store").path, O_RDONLY)
        if f >= 0 { close(f); return false }
        return errno == EPERM
    }
    static func saved(at folder: URL = place) throws -> Store {
        var home = folder
        let media = home.appending(path: "media")
        try FileManager.default.createDirectory(at: media, withIntermediateDirectories: true)
        // Chats and memory stay on this phone, as on Android: they are in no device backup.
        var out = URLResourceValues()
        out.isExcludedFromBackup = true
        try home.setResourceValues(out)
        let config = ModelConfiguration(schema: schema, url: home.appending(path: "caboose.store"), cloudKitDatabase: .none)
        return Store(try ModelContainer(for: schema, configurations: config), media: media, temporary: false)
    }

    static let temporaryMedia = URL.temporaryDirectory.appending(path: TempChatResidue.temporaryChatsDirName)

    static func temporary() throws -> Store {
        let media = temporaryMedia.appending(path: UUID().uuidString)
        try FileManager.default.createDirectory(at: media, withIntermediateDirectories: true)
        // A name of its own, else two stores in memory share what they hold.
        let config = ModelConfiguration(UUID().uuidString, schema: schema, isStoredInMemoryOnly: true, cloudKitDatabase: .none)
        return Store(try ModelContainer(for: schema, configurations: config), media: media, temporary: true)
    }
    /// What a crash or abandoned temporary chat left on disk, keeping any still-active store folder names.
    static func sweep(keeping activeIds: Set<String> = []) {
        TempChatResidue.sweepTemporaryChats(in: URL.temporaryDirectory, keeping: activeIds)
    }
    func discard() {
        guard temporary else { return }
        discarded = true
        try? FileManager.default.removeItem(at: media)
    }
    /// Export folder scoped inside a temporary store so closing the chat deletes exports automatically.
    /// Returns nil once a temporary store has been discarded.
    func exportDir(_ name: String) -> URL? {
        guard !discarded else { return nil }
        return (temporary ? media : URL.temporaryDirectory).appending(path: name)
    }

    /// `chat` is given for what no message holds, see `removeLoaded`. `complete` uses the strongest protection for a copy of a health paper.
    func keep(_ data: Data, as type: String, for chat: Chat? = nil, complete: Bool = false) throws -> String {
        guard !discarded else { throw CocoaError(.fileWriteNoPermission) }
        let name = "\(chat.map { $0.id.uuidString + "-" } ?? "")\(UUID().uuidString).\(type)"
        try data.write(to: media.appending(path: name), options: complete ? [.atomic, .completeFileProtection] : .atomic)
        return name
    }
    /// The words of a picture that was read, kept beside it, go with it.
    static func words(of file: String) -> String { file + ".read" }
    func removeMedia(_ files: [String]) { for f in files { try? FileManager.default.removeItem(at: media.appending(path: f)); try? FileManager.default.removeItem(at: media.appending(path: Self.words(of: f))) } }
    func data(_ file: String) -> Data? { try? Data(contentsOf: media.appending(path: file)) }

    func delete(_ entries: [Entry]) {
        let attachedIds = entries.flatMap { $0.files.map(\.id) }
        let candidates = privates.hashes(of: entries)
        forgetPaperIndex(attachedIds)
        for e in entries {
            if e.bill?.reminder != nil { BillBell.drop(e.id) }
            let note = e.letter
            if let note { LetterBell.drop(e.id, note.reminders.map(\.id)) }
            if let n = e.audio, let url = AudioDesk.url(n, self) { try? FileManager.default.removeItem(at: url) }
            forgetTalk(of: e); removeMedia([e.file].compactMap(\.self) + e.files.flatMap { $0.shots + [$0.original].filter { !$0.isEmpty } } + (e.bill?.files ?? []) + (e.form?.files ?? []) + (note?.media ?? [])); e.files.forEach(context.delete); context.delete(e)
        }
        privates.prune(candidates, save: false)
    }
    /// The message stays, so the chat can still be read.
    func deletePicture(_ e: Entry) {
        guard let f = e.file else { return }
        let candidates = privates.hashes(files: [media.appending(path: f)])
        e.file = nil; e.gone = true
        try? context.save()
        removeMedia([f])
        privates.prune(candidates)
    }
    func delete(_ w: Waiting) {
        let attachedIds = w.files.map(\.id)
        let candidates = privates.hashes(of: [w])
        forgetPaperIndex(attachedIds)
        removeMedia(w.photos + w.files.flatMap(\.shots))
        w.files.forEach(context.delete)
        context.delete(w)
        privates.prune(candidates, save: false)
    }
    /// Puts answers that the app did not live to finish into their chats, with the card that says so.
    func keepHalves() {
        for c in (try? context.fetch(FetchDescriptor<Chat>(predicate: #Predicate { $0.half != nil }))) ?? [] {
            let words = (c.half ?? "").trimmingCharacters(in: .whitespacesAndNewlines), why = Entry(order: 0, role: .system, kind: .fault, text: "Caboose was closed before the answer was finished.")
            let turn = HalfTurn.of(c.halfTurn)?.cut(), steps = turn?.steps ?? []
            why.cut = !words.isEmpty || !steps.isEmpty; why.asked = c.halfBy
            if let turn, !turn.rounds.isEmpty { c.ordered.last { $0.role == .user }?.kept = KeptTurn(rounds: turn.rounds, thought: turn.thought) }
            let said = Entry(order: 0, role: .assistant, text: words)
            said.steps = steps
            for e in (words.isEmpty && steps.isEmpty ? [] : [said]) + [why] {
                e.order = (c.ordered.last?.order ?? -1) + 1; e.another = c.halfBy; e.place = c.halfAt
                context.insert(e)
                e.chat = c
            }
            c.half = nil; c.halfBy = nil; c.halfAt = nil; c.halfTurn = nil
        }
        try? context.save()
    }
    /// A run that was on its way when the app was closed. It goes on with the next try, see `Timetable.wake`.
    func keepRuns() {
        let running = RunEnd.running.rawValue
        for r in (try? context.fetch(FetchDescriptor<AutomationRun>(predicate: #Predicate { $0.status == running }))) ?? [] { r.stopped(r.at) }
        try? context.save()
    }
    var chats: Int { (try? context.fetchCount(FetchDescriptor<Chat>())) ?? 0 }
    /// How many messages wait, in all chats.
    var waiting: Int { (try? context.fetchCount(FetchDescriptor<Waiting>())) ?? 0 }
    /// The one that has waited longest.
    func waits() -> Waiting? {
        var first = FetchDescriptor<Waiting>(sortBy: [SortDescriptor(\.typed)])
        first.fetchLimit = 1
        return try? context.fetch(first).first
    }
    func delete(_ chat: Chat) {
        let candidates = privates.hashes(of: chat.entries).union(privates.hashes(of: chat.waiting))
        drafts.remove(chat.id.uuidString.lowercased())
        delete(chat.entries); ComputerTools.forget(chat.id.uuidString.lowercased())
        chat.waiting.forEach(delete)
        removeLoaded(chat.id, still: [])
        context.delete(chat)
        try? context.save()
        privates.prune(candidates)
    }

    func sweepDrafts() {
        let chatIds = Set(((try? context.fetch(FetchDescriptor<Chat>())) ?? []).map { $0.id.uuidString.lowercased() })
        let folderIds = Set(((try? context.fetch(FetchDescriptor<Folder>())) ?? []).filter { $0.state != .removed }.map(\.id))
        drafts.sweep { DraftStore.isKept($0, hasChat: chatIds.contains, hasFolder: folderIds.contains) }
    }

    /// Goes over what earlier versions saved of calls and results, once: the steps under an answer, and what the model is sent again. The
    /// words of a chat are never touched.
    func cleanSteps(_ defaults: UserDefaults = .standard) async {
        guard !temporary || defaults != .standard, !defaults.bool(forKey: Self.cleaned) else { return }
        guard let old = try? context.fetch(FetchDescriptor<Entry>(predicate: #Predicate { $0.stepData != nil || $0.keptData != nil })) else { return }
        for (i, e) in old.enumerated() {
            let was = e.steps
            if was.map(Kept.saved) != was { e.steps = was }
            if let was = e.kept, case let now = Kept.again(was), now != was { e.kept = now }
            // A long history is gone over beside the screen.
            if i % 20 == 19 { await Task.yield() }
        }
        guard (try? context.save()) != nil else { return }
        defaults.set(true, forKey: Self.cleaned)
    }
    /// Counts up when the rules find more than before.
    private static let cleaned = "stepsCleaned2"

    /// The chat that a link from a search in past chats means. The start of its id is enough when only one has it.
    func chat(_ ref: String) -> Chat? {
        let hits = ((try? context.fetch(FetchDescriptor<Chat>())) ?? []).filter { !ref.isEmpty && $0.id.uuidString.lowercased().hasPrefix(ref.lowercased()) }
        return hits.count == 1 ? hits[0] : nil
    }

    /// The chat used last.
    func newest(but gone: Chat? = nil) -> Chat? {
        (try? context.fetch(FetchDescriptor<Chat>(predicate: #Predicate { $0.folder == nil }, sortBy: [SortDescriptor(\.changed, order: .reverse)])))?.first { $0 != gone }
    }

    /// The questions asked from the page of the folder `id`, or from the private notes about a `person` of it, newest first.
    func exchanges(_ id: UUID, person: Int = 0) -> [Chat] {
        let of: UUID? = id
        return (try? context.fetch(FetchDescriptor<Chat>(predicate: #Predicate { $0.folder == of && $0.person == person }, sortBy: [SortDescriptor(\.changed, order: .reverse)]))) ?? []
    }

    /// The chats whose title or messages hold the words, newest first.
    func search(_ words: String) -> [Chat] {
        let q = words.trimmingCharacters(in: .whitespacesAndNewlines)
        let all = (try? context.fetch(FetchDescriptor<Chat>(sortBy: [SortDescriptor(\.changed, order: .reverse)]))) ?? []
        guard !q.isEmpty else { return all }
        let said = SearchTexts(context).lines(q)
        return all.filter { $0.title.localizedStandardContains(q) || said[$0.id] != nil }
    }
}

/// Which answers are in memory, looked up once for all rows of a thread.
struct SavedAnswers {
    /// So much of an answer is saved.
    private static let most = 1_000
    static func cut(_ e: Entry) -> String { String(e.text.prefix(most)).trimmingCharacters(in: .whitespacesAndNewlines) }

    private var known: [UUID: Memory] = [:]
    /// With their dates, because a row that was just deleted must not be asked for one.
    private var unknown: [String: (memory: Memory, created: Date)] = [:]
    /// All that is in memory.
    private(set) var ids: Set<UUID> = []
    init(_ all: [Memory] = []) {
        for m in all where !m.never {
            ids.insert(m.id)
            if let o = m.origin { if o != m.id { known[o] = m } } else if !m.learned { unknown[m.text] = (m, m.created) }
        }
    }
    /// The memory that was saved from `e`. One of unknown origin counts when it has the same words and is not older than the answer.
    subscript(e: Entry) -> Memory? {
        if let m = known[e.id] { return m }
        guard !unknown.isEmpty, let m = unknown[Self.cut(e)], m.created >= e.created else { return nil }
        return m.memory
    }
}

/// What About me holds. The user sees and edits all of it.
struct MemoryStore {
    let context: ModelContext
    var all: [Memory] { (try? context.fetch(FetchDescriptor<Memory>(sortBy: [SortDescriptor(\.created, order: .reverse)]))) ?? [] }

    @discardableResult func save(_ text: String, learned: Bool) -> Bool {
        let t = text.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !t.isEmpty, !all.contains(where: { $0.text.caseInsensitiveCompare(t) == .orderedSame }) else { return false }
        context.insert(Memory(text: t, learned: learned))
        try? context.save()
        return true
    }
    /// Saves the answer `e`, or gives the memory that has its words already. It throws when nothing was kept.
    func add(_ e: Entry) throws -> (memory: Memory, new: Bool) {
        let t = SavedAnswers.cut(e)
        if let m = all.first(where: { $0.text.caseInsensitiveCompare(t) == .orderedSame }) {
            guard m.never else { return (m, false) }
            // The person asks for it, so it is no longer turned down.
            try write { m.never = false; m.neverAt = nil; m.learned = false; m.origin = e.id; m.chat = e.chat?.id }
            return (m, true)
        }
        let m = Memory(text: t, learned: false, from: e.id)
        m.chat = e.chat?.id
        try write { context.insert(m) }
        return (m, true)
    }
    /// It throws when the memory is still there.
    func forget(_ m: Memory) throws { try write { context.delete(m) } }
    /// What others changed is saved first, so that only `change` is undone when it cannot be kept.
    private func write(_ change: () -> Void) throws {
        try context.save()
        change()
        do { try context.save() } catch { context.rollback(); throw error }
    }
    func matching(_ query: String) -> [String] {
        let words = query.lowercased().split(whereSeparator: \.isWhitespace)
        return all.filter { !$0.never }.map { AboutMe.words($0.thing) }.filter { t in words.isEmpty || words.contains { t.localizedCaseInsensitiveContains($0) } }
    }
}

/// The History group of a chat.
func historyGroup(_ updated: Date, pinned: Bool, now: Date = .now, calendar: Calendar = .current) -> String {
    if pinned { return "Pinned" }
    if calendar.isDate(updated, inSameDayAs: now) { return "Today" }
    return now.timeIntervalSince(updated) < 7 * 86_400 ? "This week" : "Earlier"
}
