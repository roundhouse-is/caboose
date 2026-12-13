import Foundation
import SwiftData

@Model final class Chat {
    var id = UUID()
    var title = ""
    var created = Date.now
    var updated = Date.now
    var pinned = false
    /// The system prompt, written once. See `Prompt.system`.
    var system = ""
    /// The tools of servers this chat carries, in the order they came, with a comma between two.
    var carries = ""
    @Relationship(deleteRule: .cascade, inverse: \Entry.chat) var entries: [Entry] = []

    init(title: String, system: String) { self.title = title; self.system = system }
    var ordered: [Entry] { entries.sorted { $0.order < $1.order } }
}

/// One item of a thread.
@Model final class Entry {
    /// `fault` says why an answer is missing or cut, `memory` that something was remembered. Neither goes to the model.
    enum Kind: String, Codable { case text, picture, fault, memory }
    var id = UUID()
    var order = 0
    var created = Date.now
    var roleName = Turn.Role.user.rawValue
    var kindName = Kind.text.rawValue
    var text = ""
    var stepData: Data?
    /// The model that gave the answer, as the server named it, and the one that was asked for.
    var model: String?
    var asked: String?
    /// Set on all that **Ask another model** added: the model that was asked for it.
    var another: String?
    /// A file in the media folder of the store.
    var file: String?
    /// On a question: it was asked in Search mode.
    var search = false
    /// On a question: what else went out with it, which every later turn sends again. Nothing on the screen shows either, and they go with it.
    var tail = ""
    var keptData: Data?
    /// On a fault: part of an answer stands above it.
    var cut = false
    /// On a fault of a known service: which `ServiceFault` it was.
    var reason: String?
    /// What the answer cost in dollars, when the service said it.
    var cost: Double?
    var chat: Chat?

    init(order: Int, role: Turn.Role, kind: Kind = .text, text: String, file: String? = nil) {
        self.order = order; roleName = role.rawValue; kindName = kind.rawValue; self.text = text; self.file = file
    }
    var role: Turn.Role { Turn.Role(rawValue: roleName) ?? .system }
    var kind: Kind { Kind(rawValue: kindName) ?? .text }
    var service: ServiceFault? { reason.flatMap(ServiceFault.init) }
    /// What stands under an answer: the model the server named, and the price.
    var foot: String {
        // The name stands above an added answer.
        var parts = [another != nil && same ? nil : model].compactMap(\.self)
        if let cost, cost > 0 { parts.append(Money.cost(cost)) }
        return parts.joined(separator: " · ")
    }
    /// The server named the model that was asked for, in full or without its maker.
    private var same: Bool { model != nil && (asked == model || asked?.hasSuffix("/\(model!)") == true) }
    /// Said on request: how another model than the chosen one came to write this. Nil when the line under the answer says it all.
    var about: String? {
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
    /// Follows `Kept` when it is made, see `KeptRound`.
    var kept: KeptTurn? {
        get { keptData.flatMap { try? JSONDecoder().decode(KeptTurn.self, from: $0) } }
        set { keptData = newValue.flatMap { $0.rounds.isEmpty ? nil : try? JSONEncoder().encode($0) } }
    }
    /// What later turns send of it, or nil.
    var turn: Turn? {
        guard kind == .text || kind == .picture, role != .system else { return nil }
        return role == .user ? Turn(role: .user, text: text, photo: file, tail: tail, kept: kept) : Turn(role: .assistant, text: text, drawn: kind == .picture, another: another)
    }
}

@Model final class Memory {
    var id = UUID()
    var text = ""
    var learned = false
    var created = Date.now
    init(text: String, learned: Bool) { self.text = text; self.learned = learned }
}

/// The chats, memory and pictures of one lifetime. A temporary chat has a store of its own that is never on disk, so nothing in it has
/// a way into the saved one.
final class Store {
    static let schema = Schema([Chat.self, Entry.self, Memory.self])
    let container: ModelContainer
    let media: URL
    /// Where the rest of what the app keeps is, next to the chats.
    var home: URL { temporary ? media : media.deletingLastPathComponent() }
    let temporary: Bool
    var context: ModelContext { container.mainContext }

    private init(_ container: ModelContainer, media: URL, temporary: Bool) {
        self.container = container; self.media = media; self.temporary = temporary
    }

    static func saved(at folder: URL = .applicationSupportDirectory.appending(path: "Caboose")) throws -> Store {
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

    private static let temporaryMedia = URL.temporaryDirectory.appending(path: "temporary-chats")

    static func temporary() throws -> Store {
        let media = temporaryMedia.appending(path: UUID().uuidString)
        try FileManager.default.createDirectory(at: media, withIntermediateDirectories: true)
        // A name of its own, else two stores in memory share what they hold.
        let config = ModelConfiguration(UUID().uuidString, schema: schema, isStoredInMemoryOnly: true, cloudKitDatabase: .none)
        return Store(try ModelContainer(for: schema, configurations: config), media: media, temporary: true)
    }
    /// What a crash left of temporary chats.
    static func sweep() { try? FileManager.default.removeItem(at: temporaryMedia) }
    func discard() { if temporary { try? FileManager.default.removeItem(at: media) } }

    func keep(_ data: Data, as type: String) throws -> String {
        let name = "\(UUID().uuidString).\(type)"
        try data.write(to: media.appending(path: name), options: .atomic)
        return name
    }
    func data(_ file: String) -> Data? { try? Data(contentsOf: media.appending(path: file)) }

    func delete(_ entries: [Entry]) {
        for e in entries { if let f = e.file { try? FileManager.default.removeItem(at: media.appending(path: f)) }; context.delete(e) }
    }
    func delete(_ chat: Chat) {
        delete(chat.entries)
        context.delete(chat)
        try? context.save()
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

    /// The chats whose title or messages hold the words, newest first.
    func search(_ words: String) -> [Chat] {
        let q = words.trimmingCharacters(in: .whitespacesAndNewlines)
        let all = (try? context.fetch(FetchDescriptor<Chat>(sortBy: [SortDescriptor(\.updated, order: .reverse)]))) ?? []
        guard !q.isEmpty else { return all }
        let said = (try? context.fetch(FetchDescriptor<Entry>(predicate: #Predicate { $0.text.localizedStandardContains(q) }))) ?? []
        let hit = Set(said.filter { $0.kind != .fault }.compactMap { $0.chat?.id })
        return all.filter { $0.title.localizedStandardContains(q) || hit.contains($0.id) }
    }
}

/// What Caboose remembers. The user sees and edits all of it.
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
    func forget(_ text: String) {
        all.filter { $0.text.caseInsensitiveCompare(text) == .orderedSame }.forEach(context.delete)
        try? context.save()
    }
    func matching(_ query: String) -> [String] {
        let words = query.lowercased().split(whereSeparator: \.isWhitespace)
        return all.map(\.text).filter { t in words.isEmpty || words.contains { t.localizedCaseInsensitiveContains($0) } }
    }
}

/// The History group of a chat.
func historyGroup(_ updated: Date, pinned: Bool, now: Date = .now, calendar: Calendar = .current) -> String {
    if pinned { return "Pinned" }
    if calendar.isDate(updated, inSameDayAs: now) { return "Today" }
    return now.timeIntervalSince(updated) < 7 * 86_400 ? "This week" : "Earlier"
}
