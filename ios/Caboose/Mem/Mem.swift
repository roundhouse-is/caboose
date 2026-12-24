import Foundation

/// What the user chose for Nowledge Mem, without the key. An empty `space` is the default one: then no request names one.
nonisolated struct MemSettings: Codable, Equatable {
    var on = false, url = ""
    var space = "", spaceName = ""
    /// The name of a chosen space that Mem no longer has, for one line on the page.
    var gone = ""
    /// Working Memory on an empty chat, and the day on which it was put away.
    var card = true, hidden = ""
    /// Sends chats to Mem when they have gone quiet.
    var sync = false

    static let usual = "Default"
    var active: Bool { on && Address.whole(url) }
    var syncs: Bool { active && sync }
    var place: String { spaceName.isEmpty ? space.isEmpty ? Self.usual : space : spaceName }

    func choosing(_ id: String, _ name: String) -> MemSettings { var s = self; s.space = id; s.spaceName = id.isEmpty ? "" : name; s.gone = ""; return s }
    /// A name that was typed. Mem takes a name where it takes an id.
    func typed(_ name: String) -> MemSettings {
        let n = name.trimmingCharacters(in: .whitespacesAndNewlines)
        return n.caseInsensitiveCompare(Self.usual) == .orderedSame ? choosing("", "") : choosing(n, n)
    }
    /// The spaces of another Mem are not those of this one.
    func moved(_ to: String) -> MemSettings { if to == url { return self }; var s = choosing("", ""); s.url = to; return s }
    /// After Mem listed its spaces: a renamed one gets its new name, and one that is gone is left for the default one.
    func settled(_ list: MemSpaces) -> MemSettings {
        guard !space.isEmpty, case .known(let all) = list else { return self }
        guard let now = all.first(where: { $0.called(space) }) else { var s = choosing("", ""); s.gone = place; return s }
        var s = self; s.spaceName = now.name
        return s
    }

    enum Choice: Equatable { case hidden, names([MemSpace]), type }
    /// The default space comes first and always has the same name. While Mem is silent, a chosen space can still be left.
    func choice(_ list: MemSpaces) -> Choice {
        let first = MemSpace(id: "", name: Self.usual)
        return switch list {
        case .known(let all): all.count < 2 ? .hidden : .names([first] + all.filter { $0.id != "default" })
        case .none: .type
        case .unknown: space.isEmpty ? .hidden : .names([first, MemSpace(id: space, name: place)])
        }
    }
}

/// The one way to Nowledge Mem. Each call first looks whether it is on, so nothing here uses the network while it is off. What a chat reads
/// gives nothing when it fails: Mem never breaks a chat.
@Observable final class Mem {
    nonisolated enum Status { case unknown, checking, connected, unreachable, refused }
    private(set) var status = Status.unknown
    private(set) var lastStatus = Status.unknown
    private(set) var checkedAt: Date?
    /// What Mem answered at the last look, when it did answer and it was no use. Blank for `unreachable` without an answer.
    private(set) var why = ""
    #if DEBUG
    func seedStatus(_ s: Status) { status = s; lastStatus = s; checkedAt = .now; why = "" }
    #endif
    private(set) var spaces = MemSpaces.unknown
    private let app: AppModel, secrets: Secrets
    @ObservationIgnored private(set) lazy var sync = MemSync(app, self)
    /// Nobody waits longer than this for what a message would like to know.
    nonisolated private static let patience = Duration.seconds(3), room = 1_200

    init(_ app: AppModel, _ secrets: Secrets) { self.app = app; self.secrets = secrets; skills = app.kept("memSkills") ?? [] }

    var settings: MemSettings { app.settings.mem }
    var active: Bool { settings.active }
    /// The key is kept with the address that it is for, so that no other one gets it.
    private struct Login: Codable { var url: String, key: String }
    private var login: Login? { try? JSONDecoder().decode(Login.self, from: Data(secrets[.mem].utf8)) }
    func key(for url: String) -> String { login.flatMap { $0.url == url ? $0.key : nil } ?? "" }
    /// The saved key is there and does not open now.
    var shut: Bool { secrets.look(.mem) == .notNow }
    private func client(_ s: MemSettings) -> MemClient { MemClient(url: s.url, key: key(for: s.url), space: s.space, shut: shut) }
    var client: MemClient { client(settings) }
    /// What a chat carries. It follows the switch and the levels and never whether Mem answers.
    var tools: [Tool] { active && app.caps.tools ? MemTools.all.filter { app.settings.level($0) != .off } : [] }

    // MARK: Setting it up

    /// Keeps the address and a new key only when they work, and says why they do not. An empty `key` means the saved one.
    func connect(_ address: String, key typed: String) async -> String? {
        guard let at = Address.clean(address) else { return "That is not an address." }
        let key = ServerKey.clean(typed)
        if let why = ServerKey.problem("", key) { return why }
        if key.isEmpty, shut { return KeyShut.words("key") }
        let was = status, used = key.isEmpty ? self.key(for: at.url) : key
        status = .checking
        do {
            try await MemClient(url: at.url, key: used, space: "").check()
            try secrets.put(used.isEmpty ? "" : String(decoding: JSONEncoder().encode(Login(url: at.url, key: used)), as: UTF8.self), in: .mem)
        } catch {
            status = settings.active ? was : .unknown
            let why = error.told("It did not work. Try again.")
            // The key would go out in the open, so only a person says that there is no https.
            return at.guessed && (error as? MemFault)?.kind == .unreachable ? "\(why) If it has no https, write http:// in front." : why
        }
        var s = settings.moved(at.url)
        let fresh = !s.active
        s.on = true; app.settings.mem = s; status = .connected; lastStatus = .connected; checkedAt = .now
        if fresh { sync.fromNow() }
        await settle(); await refresh()
        sync.plan()
        return nil
    }
    func turn(_ on: Bool) {
        app.settings.mem.on = on
        if on { sync.fromNow(); Task { await look() } } else { status = .unknown }
        sync.plan()
        Task { await refresh() }
    }
    func remove() {
        try? secrets.put("", in: .mem)
        app.settings.mem = MemSettings(); status = .unknown; lastStatus = .unknown; checkedAt = nil; spaces = .unknown
        skills = []; sync.forget(); sync.plan()
    }
    /// Whether it answers now.
    func look() async {
        guard active, status != .checking else { return }
        status = .checking
        do {
            try await call { try await $0.check() }
            status = .connected; lastStatus = .connected; checkedAt = .now; why = ""
            await settle()
        } catch {
            let fault = error as? MemFault, next: Status = fault?.kind == .refused ? .refused : .unreachable
            why = fault?.kind == .failed ? fault?.words ?? "" : ""
            status = next
            if next == .refused { lastStatus = next }
            checkedAt = .now
        }
    }
    /// Asks which spaces there are. If the chosen one is gone, the default one takes its place.
    func settle() async {
        guard active else { return }
        let url = settings.url, list = await client.spaces()
        guard settings.url == url else { return }
        spaces = list
        let now = settings.settled(list)
        if now != settings { app.settings.mem = now }
    }
    func choose(_ s: MemSettings) { app.settings.mem = s }

    // MARK: Skills

    /// The skills that Mem listed last: names and what they are for, and never their steps.
    private(set) var skills: [MemSkill] { didSet { if skills != oldValue { app.keep(skills, "memSkills") } } }
    /// Those that a chat may use. The tool for skills asks nobody, so they follow the tool that reads in Mem. A skill of this iPhone takes the
    /// place of one with the same name.
    var usable: [MemSkill] {
        let level = MemTools.named(MemTools.search).map(app.settings.level)
        guard active, level == .auto || level == .ask && app.settings.autoMode, !skills.isEmpty else { return [] }
        let own = Set(app.skills.all.map(\.name))
        return skills.filter { !own.contains($0.name) }
    }
    func refresh() async {
        guard active else { return skills = [] }
        let url = settings.url, now = (try? await client.skills()) ?? []
        if settings.url == url, active { skills = now }
    }
    /// Its steps, read anew each time. Nil when Mem is away or no longer has it.
    func read(_ s: MemSkill) async -> SkillText? {
        guard active else { return nil }
        return (try? await client.skill(s)) ?? nil
    }
    @ObservationIgnored private var woke = Date.distantPast
    /// Caboose came to the screen.
    func wake() {
        sync.plan()
        guard active, woke < .now - 600 else { return }
        woke = .now
        Task { await refresh(); await settle() }
    }

    // MARK: Calls

    /// Runs `work`. If Mem refuses it because the chosen space is gone, it runs again in the default one. Any other refusal stands.
    func call<R: Sendable>(_ work: @Sendable (MemClient) async throws -> R) async throws -> R {
        guard active else { throw MemFault(kind: .failed, words: "Nowledge Mem is off.") }
        let c = client
        do { return try await work(c) } catch let e as MemFault {
            guard !c.space.isEmpty, e.kind == .failed, (400..<500).contains(e.code) else { throw e }
            await settle()
            guard settings.space != c.space else { throw e }
            return try await work(client)
        }
    }
    private func soon<R: Sendable>(_ work: @escaping @Sendable (MemClient) async throws -> R) async -> R? {
        await first(within: Self.patience) { try? await self.call(work) } ?? nil
    }
    /// The outer nil is no answer, the inner one an answer without words.
    private func working() async -> String?? {
        // A space that is gone may answer with nothing instead of a refusal.
        guard let said = await soon({ try await $0.working() }) else { return nil }
        if said != nil || settings.space.isEmpty { return .some(said) }
        let was = settings.space
        await settle()
        return settings.space == was ? .some(nil) : await soon { try await $0.working() }
    }

    /// Working Memory for the prompt of a chat, read once at its first message. `offline` says that Mem is on and gave no answer.
    func bundle() async -> (text: String?, offline: Bool) {
        guard active else { return (nil, false) }
        guard let said = await working() else { return (nil, !Task.isCancelled) }
        let text = said.map { String(MemText.forModel($0).trimmingCharacters(in: .whitespacesAndNewlines).prefix(Self.room)) } ?? ""
        return (text.isEmpty ? nil : text, false)
    }
    /// Memories that fit one message, for its end.
    func matches(_ text: String) async -> [String] {
        guard active, !text.isBlank else { return [] }
        let words = String(text.prefix(300))
        return (await soon { try await $0.search(words, 3) } ?? []).map { ($0.title.isBlank ? "" : "\($0.title): ") + $0.content.split(whereSeparator: \.isWhitespace).joined(separator: " ") }
    }

    /// What the card on an empty chat shows, and the whole text behind it.
    struct Card: Equatable { var lines: [String], text: String }
    func card() async -> Card? {
        guard active, settings.card, let said = await working(), let text = said else { return nil }
        let lines = MemText.headlines(text)
        return lines.isEmpty ? nil : Card(lines: lines, text: MemParse.untitled(MemText.clean(text)))
    }
}

/// The two tools of Nowledge Mem. They stand with those of the services, so what is true for those is true for them. They are offered while
/// Mem is on, also when it does not answer, so the tool block stays the same.
enum MemTools {
    nonisolated static let name = "Nowledge Mem", search = "nowledge_mem__search", save = "nowledge_mem__save", names: Set = [search, save]

    private static func told(_ e: Error) -> Error {
        guard let e = e as? MemFault else { return e }
        return ToolFault(e.kind == .refused ? "Mem refused the key." : "Mem did not answer.")
    }
    static let all = [
        Tool(name: search, label: "Search Nowledge Mem", icon: "text.magnifyingglass", description: "Search the user's Nowledge Mem for memories, decisions and notes.", usual: .auto, parameters: [("query", "What to look for", true)],
             ask: { "Search your Nowledge Mem for \"\($0.text("query"))\"" }, server: name) { a, c in
            guard let mem = c.mem else { throw ToolFault("Mem did not answer.") }
            let words = a.text("query")
            do {
                let hits = try await mem.call { try await $0.search(words) }
                return hits.isEmpty ? "No matching memories." : hits.map { "- " + ($0.title.isBlank ? "" : "\($0.title): ") + $0.content.prefix(400) }.joined(separator: "\n")
            } catch { throw told(error) }
        },
        Tool(name: save, label: "Save to Nowledge Mem", icon: "square.and.arrow.down", description: "Save one lasting fact, preference or decision to the user's Nowledge Mem.", usual: .ask, parameters: [("content", "The memory, one or two sentences", true)],
             ask: { "Save to your Nowledge Mem\n\"\($0.text("content"))\"" }, server: name) { a, c in
            let words = a.text("content")
            guard !words.isEmpty else { throw ToolFault("Nothing to save.") }
            guard let mem = c.mem else { throw ToolFault("Mem did not answer.") }
            do { try await mem.call { _ = try await $0.save(words) } } catch { throw told(error) }
            return "Saved to Mem."
        },
    ]
    private static let byName = Dictionary(uniqueKeysWithValues: all.map { ($0.name, $0) })
    static func named(_ name: String) -> Tool? { byName[name] }
}
