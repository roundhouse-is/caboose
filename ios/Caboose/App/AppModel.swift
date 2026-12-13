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

    func level(_ tool: Tool) -> Permission { levels[tool.name] ?? tool.usual }
}

/// What the last answer cost, so that reuse of the prompt can be seen.
struct LastTurn: Equatable { var model: String, usage: Usage, tools: Int }

/// The server, the settings and the stores. One for the whole app.
@Observable final class AppModel {
    enum Link { case unknown, checking, ok, down, refused }

    private let defaults: UserDefaults
    let store: Store
    var settings: Settings { didSet { if settings != oldValue { save(settings, "settings") } } }
    private(set) var list: ModelList?
    private(set) var voices: [String] = []
    private(set) var key = ""
    private(set) var link = Link.unknown
    var last: LastTurn?
    /// A test puts its own here, so it does not reach the web.
    @ObservationIgnored var search: @MainActor (String) async throws -> String = { try await Web.search($0) }

    init(store: Store, defaults: UserDefaults = .standard) {
        self.store = store; self.defaults = defaults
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
