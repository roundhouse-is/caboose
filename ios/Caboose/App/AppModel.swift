import SwiftUI

/// Everything the user chose except the key. Kept in the preferences as one value.
nonisolated struct Settings: Codable, Equatable {
    enum Look: String, Codable, CaseIterable { case system, light, dark }
    var url = ""
    var models: [String: String] = [:]
    var voice = ""
    var instructions = ""
    var autoMode = false
    var levels: [String: Permission] = [:]
    var look = Look.system
    var calendarsOff: Set<String> = []
    /// The search service in use, by `SearchKind`, and the address of each one that has another than the usual.
    var searchBy = ""
    var searchURLs: [String: String] = [:]

    init() {}
    /// A field that an older version did not write has its usual value. Without this one new field would lose the whole setup.
    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self), usual = Settings()
        func read<T: Decodable>(_ key: CodingKeys, _ other: T) -> T { (try? c.decodeIfPresent(T.self, forKey: key)) ?? other }
        url = read(.url, usual.url); models = read(.models, usual.models); voice = read(.voice, usual.voice); instructions = read(.instructions, usual.instructions)
        autoMode = read(.autoMode, usual.autoMode); levels = read(.levels, usual.levels); look = read(.look, usual.look); calendarsOff = read(.calendarsOff, usual.calendarsOff)
        searchBy = read(.searchBy, usual.searchBy); searchURLs = read(.searchURLs, usual.searchURLs)
    }

    var search: SearchKind { SearchKind(rawValue: searchBy) ?? .builtIn }
    func level(_ tool: Tool) -> Permission { levels[tool.name] ?? tool.usual }
}

/// What the last answer cost, so that reuse of the prompt can be seen.
struct LastTurn: Equatable { var model: String, usage: Usage, tools: Int }

/// The server, the settings and the stores. One for the whole app.
@Observable final class AppModel {
    enum Link { case unknown, checking, ok, down, refused }

    private let defaults: UserDefaults
    let store: Store
    let connections: Connections
    var settings: Settings { didSet { if settings != oldValue { save(settings, "settings") } } }
    private(set) var list: ModelList?
    private(set) var voices: [String] = []
    private(set) var key = ""
    private(set) var link = Link.unknown
    var last: LastTurn?
    /// The built-in search. A test puts its own here, so it does not reach the web.
    @ObservationIgnored var search: @MainActor (String) async throws -> String = { try await Web.search($0) }

    init(store: Store, defaults: UserDefaults = .standard, secrets: Secrets = Secrets()) {
        self.store = store; self.defaults = defaults; connections = Connections(folder: store.home, secrets: secrets)
        func load<T: Decodable>(_ name: String) -> T? { defaults.data(forKey: name).flatMap { try? JSONDecoder().decode(T.self, from: $0) } }
        settings = load("settings") ?? Settings()
        let saved: ModelList? = load("models")
        list = saved?.url == settings.url ? saved : nil
        if ready { key = Keychain.read(settings.url) ?? "" }
    }
    private func save(_ value: some Encodable, _ name: String) { defaults.set(try? JSONEncoder().encode(value), forKey: name) }

    var ready: Bool { !settings.url.isEmpty }
    var memories: MemoryStore { MemoryStore(context: store.context) }
    var server: Server { Server(url: settings.url, key: key, roundhouse: list?.roundhouse ?? true) }
    var caps: Caps { Caps.of(list, chatModel: model(.chat)) }
    var budget: Budget { .of(window: list?.models.first { $0.id == model(.chat) }?.window ?? 0) }

    /// The model that does a job: the chosen one, else the usual one, else the first of its kind. Chats are never moved without a word.
    func model(_ job: Job) -> String {
        let chosen = settings.models[job.rawValue] ?? ""
        let there = list?.models(for: job).map(\.id) ?? []
        if !chosen.isEmpty, job == .chat || there.isEmpty || there.contains(chosen) { return chosen }
        return there.contains(job.usual) || there.isEmpty ? job.usual : there[0]
    }
    /// Said over a chat when the server no longer lists its model.
    var chatModelGone: String? {
        guard let list, !list.models.isEmpty, !list.models(for: .chat).contains(where: { $0.id == model(.chat) }) else { return nil }
        return "Your server does not list \(model(.chat))."
    }
    var voice: String { voices.contains(settings.voice) ? settings.voice : voices.first ?? (settings.voice.isEmpty ? "alloy" : settings.voice) }

    func connect(url: String, key: String, list: ModelList?, chatModel: String) throws {
        try Keychain.save(key, for: url)
        if settings.url != url, ready { Keychain.remove(settings.url) }
        self.key = key
        var s = settings
        if s.url != url { s.models = [:] }
        s.url = url
        s.models[Job.chat.rawValue] = chatModel == Job.chat.usual ? nil : chatModel
        settings = s
        self.list = list; save(list, "models")
        link = .ok
        Task { voices = await server.voices() }
    }

    /// Deletes the key. Chats and memory stay.
    func signOut() {
        Keychain.remove(settings.url)
        key = ""; list = nil; voices = []; link = .unknown
        defaults.removeObject(forKey: "models")
        settings.url = ""; settings.models = [:]
    }

    // MARK: Search

    func searchLogin(_ k: SearchKind) -> (url: String, key: String) {
        k == .builtIn ? ("", "") : (settings.searchURLs[k.rawValue] ?? "", Keychain.read(k.rawValue, in: .search) ?? "")
    }
    func useSearch(_ p: SearchProvider) throws {
        try Keychain.save(p.key, for: p.kind.rawValue, in: .search)
        settings.searchURLs[p.kind.rawValue] = p.url.isEmpty ? nil : p.url
        settings.searchBy = p.kind.rawValue
    }
    func removeSearch(_ k: SearchKind) {
        Keychain.remove(k.rawValue, in: .search)
        settings.searchURLs[k.rawValue] = nil
        if settings.search == k { settings.searchBy = "" }
    }
    /// The searches of one answer.
    func searching() -> WebSearches {
        let k = settings.search, login = searchLogin(k)
        guard k != .builtIn else { return WebSearches(k.label, chosen: nil, usual: search) }
        let service = SearchProvider(k, url: login.url, key: login.key)
        return WebSearches(k.label, chosen: { try await service.hits($0) }, usual: search)
    }

    func refresh() async {
        guard ready, link != .checking else { return }
        let at = settings.url
        link = .checking
        let found = await server.look()
        guard at == settings.url else { return }
        switch found {
        case .listed(let new): link = .ok; if new != list { list = new; save(new, "models") }
        // An empty list never replaces one with models: the server may only be starting.
        case .noList, .empty, .trouble, .notAServer: link = .ok
        case .refused, .needsKey: link = .refused
        case .noAnswer, .noName: link = .down
        }
        if link == .ok, caps.speak { let v = await server.voices(); if !v.isEmpty { voices = v } }
    }
}
