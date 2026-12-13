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
    /// The server before a sign-out. Coming back to it keeps the chosen models.
    var lastURL = ""

    init() {}
    /// A field that an older version did not write has its usual value. Without this one new field would lose the whole setup.
    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self), usual = Settings()
        func read<T: Decodable>(_ key: CodingKeys, _ other: T) -> T { (try? c.decodeIfPresent(T.self, forKey: key)) ?? other }
        url = read(.url, usual.url); models = read(.models, usual.models); voice = read(.voice, usual.voice); instructions = read(.instructions, usual.instructions)
        autoMode = read(.autoMode, usual.autoMode); levels = read(.levels, usual.levels); look = read(.look, usual.look); calendarsOff = read(.calendarsOff, usual.calendarsOff)
        searchBy = read(.searchBy, usual.searchBy); searchURLs = read(.searchURLs, usual.searchURLs)
        lastURL = read(.lastURL, usual.lastURL)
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
        blind = load("blind") ?? [:]
        if ready { key = Keychain.read(settings.url) ?? "" }
    }
    private func save(_ value: some Encodable, _ name: String) { defaults.set(try? JSONEncoder().encode(value), forKey: name) }

    var ready: Bool { !settings.url.isEmpty }
    /// Setup has found a server and still shows what works now.
    var greeting = false
    var service: Service? { Service.at(settings.url) }
    /// What a sentence calls the server.
    var serverName: String { service?.name ?? list?.program.map { "\($0.label) on \(Address.host(settings.url))" } ?? "your server at \(Address.host(settings.url))" }
    var memories: MemoryStore { MemoryStore(context: store.context) }
    var server: Server { Server(url: settings.url, key: key, roundhouse: list?.roundhouse ?? true) }
    var caps: Caps { caps(of: model(.chat)) }
    /// The same with another model in the place of the chat model.
    func caps(of chat: String) -> Caps {
        var c = Caps.of(list, chatModel: chat, service: service)
        if let until = blind[sight(chat)], until > .now { c.vision = false }
        if unlisted { c.images = !model(.images).isEmpty; c.hear = !model(.hear).isEmpty; c.speak = !model(.speak).isEmpty }
        return c
    }
    /// Until when a model counts as one that takes no photos, because it refused one.
    private var blind: [String: Date] = [:] { didSet { save(blind, "blind") } }
    private func sight(_ model: String) -> String { "\(settings.url) \(model)" }
    func refusedPhoto(_ model: String) {
        // One model behind an alias says nothing about the next.
        if list?.models.first(where: { $0.id == model })?.alias != true { blind[sight(model)] = .now + 86_400 }
    }
    /// Servers and models that refused the calls of earlier turns. They get the words only, until the app starts again. A 500 can be a bad
    /// moment of the server, so it takes two of them.
    @ObservationIgnored private var plain: [String: Int] = [:]
    func plain(_ model: String) -> Bool { plain[sight(model), default: 0] >= 2 }
    func refusedCalls(_ model: String, _ code: Int) { plain[sight(model), default: 0] += code == 500 ? 1 : 2 }
    var budget: Budget { budget(of: model(.chat)) }
    func budget(of chat: String) -> Budget { .of(window: list?.models.first { $0.id == chat }?.window ?? 0) }

    /// The server has no list of models, so only a person knows their names. A list that has not come yet is nil.
    var unlisted: Bool { list.map { $0.models.isEmpty && !$0.roundhouse } ?? false }

    /// The model that does a job: the chosen one, else the usual one, else the first that the server lists for it. Empty when nobody has
    /// named one, because a made-up name can only fail. Chats are never moved without a word.
    func model(_ job: Job) -> String {
        let chosen = settings.models[job.rawValue] ?? ""
        // Nobody stands in for the model that a person wants to hear as well.
        if job == .second { return chosen }
        let there = list?.models(for: job).map(\.id) ?? [], usual = usual(job)
        if !chosen.isEmpty, job == .chat || there.isEmpty || there.contains(chosen) { return chosen }
        if there.contains(usual) { return usual }
        // Before the list has come, the usual names are those of a Roundhouse, and a known service has its own for the chat.
        if list == nil { return job == .chat || service == nil ? usual : "" }
        return job == .chat ? "" : there.first ?? ""
    }
    /// The chat model a server at this address gets when nobody is asked: the one chosen there before, else the usual one.
    func usualChat(_ url: String) -> String {
        let before = (ready ? settings.url : settings.lastURL) == url ? settings.models[Job.chat.rawValue] : nil
        return before ?? Service.at(url)?.usualChat ?? Job.chat.usual
    }
    private func usual(_ job: Job) -> String { job == .chat ? service?.usualChat ?? job.usual : job.usual }
    /// Said over a chat that has no model, or one that the server no longer lists.
    var chatModelGone: String? {
        if ready, model(.chat).isEmpty { return "Choose a chat model for \(serverName)." }
        guard let list, !list.models.isEmpty, !list.models(for: .chat).contains(where: { $0.id == model(.chat) }) else { return nil }
        return "\(service?.name ?? "Your server") does not list \(model(.chat))."
    }
    /// The voices to pick from: what the server lists, else what the list of models says about this one.
    var allVoices: [String] { voices.isEmpty ? list?.models.first { $0.id == model(.speak) }?.voices ?? [] : voices }
    var voice: String {
        let there = allVoices
        if there.contains(settings.voice) { return settings.voice }
        if let first = there.first { return first }
        // A service with many makers of voices has no name that all of them know.
        if service != nil { return "" }
        return settings.voice.isEmpty ? "alloy" : settings.voice
    }

    /// `chatModel` is nil when the usual one, or the one chosen here before, will do.
    func connect(url: String, key: String, list: ModelList?, chatModel: String?) throws {
        try Keychain.save(key, for: url)
        if settings.url != url, ready { Keychain.remove(settings.url) }
        self.key = key
        var s = settings
        if (s.url.isEmpty ? s.lastURL : s.url) != url { s.models = [:] }
        s.url = url; s.lastURL = ""
        if let chatModel { s.models[Job.chat.rawValue] = chatModel == Service.at(url)?.usualChat ?? Job.chat.usual && list?.models(for: .chat).contains { $0.id == chatModel } != false ? nil : chatModel }
        settings = s
        self.list = list; save(list, "models")
        link = .ok; voices = []
        Task { voices = await server.voices() }
    }

    /// Deletes the key. Chats and memory stay.
    func signOut() {
        Keychain.remove(settings.url)
        key = ""; list = nil; voices = []; link = .unknown
        defaults.removeObject(forKey: "models")
        settings.lastURL = settings.url; settings.url = ""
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

    // MARK: My own computer

    /// The chat model has so little room on the computer that Caboose leaves things out.
    var tight: HomeWords.Tight? { HomeWords.tight(list, model(.chat)) }
    private var tightKey: String { tight.map { "\(settings.url) \($0.model) \($0.window)" } ?? "" }
    private(set) var tightSeen = ""
    /// Said over the chat until it is closed, once for each model and window. Settings keeps saying it.
    var showsTight: Bool { tight != nil && tightKey != tightSeen && tightKey != defaults.string(forKey: "tight") }
    func closeTight() { tightSeen = tightKey; defaults.set(tightKey, forKey: "tight") }

    /// A program on one's own computer loads a model when it is needed, and only then decides how long a chat may be. So the model a message
    /// is about to use is loaded first, and the turn is planned with the window it got. `say` hears what is being waited for. A server of any
    /// other kind is not asked anything.
    func startModel(_ model: String, _ say: (String?) -> Void) async throws {
        guard let p = list?.program, list?.url == settings.url else { return }
        let at = settings.url, server = server
        // It did not say. The message itself will find out what is wrong.
        guard var now = await server.running(p) else { return }
        if now[model] == nil {
            say(HomeWords.starting)
            defer { say(nil) }
            try await server.start(p, model)
            guard let then = await server.running(p) else { return }
            now = then
        }
        guard at == settings.url, let new = list?.running(now), new != list else { return }
        list = new; save(new, "models")
    }
    /// What answers a chat: the server, with a question before it where a long chat would be cut in silence.
    func chatBackend(of chat: String) -> ChatBackend {
        guard list?.program == .ollama, let m = list?.models.first(where: { $0.id == chat }), m.window > 0, m.vision != true else { return server }
        return OllamaChat(server: server, window: m.window)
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
        case .noAnswer, .noName, .shut: link = .down
        }
        if link == .ok, caps.speak { let v = await server.voices(); if !v.isEmpty { voices = v } }
    }
}
