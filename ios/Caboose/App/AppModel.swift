import SwiftUI

/// Everything the user chose except the key. Kept in the preferences as one value.
nonisolated struct Settings: Codable, Equatable {
    enum Look: String, Codable, CaseIterable { case system, light, dark }
    var url = ""
    var models: [String: String] = [:]
    var voice = ""
    var instructions = ""
    var autoMode = false
    /// Reads each answer when it is there.
    var readAnswers = false
    var levels: [String: Permission] = [:]
    var look = Look.system
    var calendarsOff: Set<String> = []
    /// The search service in use, by `SearchKind`, and the address of each one that has another than the usual.
    var searchBy = ""
    var searchURLs: [String: String] = [:]
    /// The iPhone reads aloud although the server has a voice too. When only one of them can, nobody is asked.
    var phoneSpeaks = false
    /// How fast an answer is read, see `SpeechSpeed`.
    var speed = 1.0
    /// The voice of the iPhone by language. Another phone has other voices.
    var phoneVoices: [String: String] = [:]
    /// Live has said once that the iPhone speaks.
    var phoneSpeaksTold = false
    /// The iPhone listens although the server can, so that the voice stays here.
    var phoneHears = false
    var phoneHearsTold = false
    /// The server before a sign-out. Coming back to it keeps the chosen models.
    var lastURL = ""

    init() {}
    /// A field that an older version did not write has its usual value. Without this one new field would lose the whole setup.
    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self), usual = Settings()
        func read<T: Decodable>(_ key: CodingKeys, _ other: T) -> T { (try? c.decodeIfPresent(T.self, forKey: key)) ?? other }
        url = read(.url, usual.url); models = read(.models, usual.models); voice = read(.voice, usual.voice); instructions = read(.instructions, usual.instructions)
        autoMode = read(.autoMode, usual.autoMode); levels = read(.levels, usual.levels); look = read(.look, usual.look); calendarsOff = read(.calendarsOff, usual.calendarsOff)
        readAnswers = read(.readAnswers, usual.readAnswers)
        searchBy = read(.searchBy, usual.searchBy); searchURLs = read(.searchURLs, usual.searchURLs)
        phoneSpeaks = read(.phoneSpeaks, usual.phoneSpeaks); phoneVoices = read(.phoneVoices, usual.phoneVoices); phoneSpeaksTold = read(.phoneSpeaksTold, usual.phoneSpeaksTold)
        phoneHears = read(.phoneHears, usual.phoneHears); phoneHearsTold = read(.phoneHearsTold, usual.phoneHearsTold)
        speed = read(.speed, usual.speed); lastURL = read(.lastURL, usual.lastURL)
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
    let mail: Mailboxes
    let phone = PhoneVoice()
    let ear = PhoneEar()
    var settings: Settings { didSet { if settings != oldValue { save(settings, "settings") } } }
    private(set) var list: ModelList?
    private(set) var voices: [String] = []
    private(set) var key = ""
    private(set) var link = Link.unknown
    var last: LastTurn?
    /// The built-in search. A test puts its own here, so it does not reach the web.
    @ObservationIgnored var search: @MainActor (String) async throws -> String = { try await Web.search($0) }
    /// The same search and the pages for research.
    @ObservationIgnored var find: @MainActor (String) async throws -> WebFound = { try await Web.find($0) }
    @ObservationIgnored var page: @MainActor (String) async throws -> Web.Page = { try await Web.page($0) }
    @ObservationIgnored private(set) lazy var research = ResearchDesk(self)

    @ObservationIgnored var away = Away()
    @ObservationIgnored var position = Position()
    let near = NearAlerts()
    @ObservationIgnored private(set) lazy var backups = Backups(self, secrets: secrets)
    @ObservationIgnored private let secrets: Secrets

    init(store: Store, defaults: UserDefaults = .standard, secrets: Secrets = Secrets()) {
        self.store = store; self.defaults = defaults; self.secrets = secrets; connections = Connections(folder: store.home, secrets: secrets); mail = Mailboxes(folder: store.home, secrets: secrets)
        func load<T: Decodable>(_ name: String) -> T? { defaults.data(forKey: name).flatMap { try? JSONDecoder().decode(T.self, from: $0) } }
        settings = load("settings") ?? Settings()
        let saved: ModelList? = load("models")
        list = saved?.url == settings.url ? saved : nil
        blind = load("blind") ?? [:]; nameless = load("nameless") ?? []; learned = load("learned") ?? [:]; edits = load("edits") ?? [:]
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
        c.phone = phone.ready; c.ear = ear.can
        return c
    }
    /// Until when a model counts as one that takes no photos, because it refused one.
    private var blind: [String: Date] = [:] { didSet { save(blind, "blind") } }
    private func sight(_ model: String) -> String { "\(settings.url) \(model)" }
    func refusedPhoto(_ model: String) {
        // One model behind an alias says nothing about the next.
        if list?.models.first(where: { $0.id == model })?.alias != true { blind[sight(model)] = .now + 86_400 }
    }
    private struct Edits: Codable { var yes: Bool, until: Date }
    /// Which models change a picture, from what their servers answered. A yes is kept for a week and a no for a day.
    private var edits: [String: Edits] = [:] { didSet { save(edits, "edits") } }
    /// What was learned of a model before the list said that it takes pictures does not count afterwards.
    private func learnEdits(_ model: String, _ yes: Bool, takes: Bool) { edits[sight(model) + (takes ? " takes" : "")] = Edits(yes: yes, until: .now + (yes ? 7 : 1) * 86_400) }
    private static let gone = [404, 405, 501]
    /// Whether `model` can change a picture. One that lists image input can, until its place turns out to be missing. Roundhouse and OpenRouter
    /// say it for every model. Elsewhere a model is asked once, with a request that holds no picture.
    func edits(with model: String) async -> Bool {
        let takes = list?.models.first { $0.id == model }?.vision == true
        if !takes, list?.roundhouse == true || service == .openRouter { return false }
        if let known = edits[sight(model) + (takes ? " takes" : "")], known.until > .now { return known.yes }
        if takes { return true }
        // Only a complaint about the request shows that the place is there. A busy or failing server shows nothing either way.
        let at = sight(model), code = await server.editProbe(model)
        guard at == sight(model) else { return false }
        if [400, 413, 415, 422].contains(code) { learnEdits(model, true, takes: false); return true }
        if Self.gone.contains(code) { learnEdits(model, false, takes: false) }
        return false
    }
    /// After an edit failed with `code`: whether this server cannot do it with `model`.
    func refusedEdit(_ model: String, _ code: Int) -> Bool {
        let takes = list?.models.first { $0.id == model }?.vision == true
        if Self.gone.contains(code) { learnEdits(model, false, takes: takes); return true }
        // The place is there, but a model that never said it takes pictures may still refuse one.
        return !takes && [400, 415, 422].contains(code)
    }
    /// Servers and models that refused the calls of earlier turns. They get the words only, until the app starts again. A 500 can be a bad
    /// moment of the server, so it takes two of them.
    @ObservationIgnored private var plain: [String: Int] = [:]
    func plain(_ model: String) -> Bool { plain[sight(model), default: 0] >= 2 }
    func refusedCalls(_ model: String, _ code: Int) { plain[sight(model), default: 0] += code == 500 ? 1 : 2 }
    /// Servers that list a decision model and do not have the API, until the app starts again.
    @ObservationIgnored private var undecided: Set<String> = []
    /// The skills of this phone.
    var skills: SkillLibrary { SkillLibrary(context: store.context) }
    /// Whether a chat can use skills. A temporary one uses none.
    func skilled(_ temporary: Bool = false) -> Bool { !temporary && caps.tools && Tools.named(SkillTool.name).map { settings.level($0) != .off } == true }
    func decide(_ questions: [Question], _ state: JSON, seconds: Double) async -> Scored {
        guard let model = list?.decider, !undecided.contains(sight(model)) else { return .missing }
        let place = sight(model), said = await server.decide(questions, state, model: model, seconds: seconds)
        if said == .missing { undecided.insert(place) }
        return said
    }
    var budget: Budget { budget(of: model(.chat)) }
    func budget(of chat: String) -> Budget { .of(window: window(of: chat), reads: learned[sight(chat)]?.reads() ?? []) }
    /// How much a model can read at once, 0 when nobody knows.
    func window(of model: String) -> Int { (learned[sight(model)] ?? Learned()).window(list?.models.first { $0.id == model }) }
    private var learned: [String: Learned] = [:] { didSet { save(learned, "learned") } }
    /// A chat of about `sent` tokens was too long for `model`.
    func tooLong(_ model: String, _ e: ServerError, sent: Int) { learned[sight(model), default: Learned()].refused(named: e.window, sent: sent, known: list?.models.first { $0.id == model }?.window ?? 0) }
    /// The window each chat was last sent with, so that a change to a model with less room sums up first. Not kept: a chat that would not fit is found anyway.
    @ObservationIgnored var sentWith: [UUID: Int] = [:]

    /// The server has no list of models, so only a person knows their names. A list that has not come yet is nil.
    var unlisted: Bool { list.map { $0.models.isEmpty && !$0.roundhouse } ?? false }

    /// The model that does a job: the chosen one, else the usual one, else the first that the server lists for it. Empty when nobody has
    /// named one, because a made-up name can only fail. Chats are never moved without a word.
    func model(_ job: Job) -> String {
        if job == .chat { return chat(at: settings.url, list).model }
        let chosen = settings.models[job.rawValue] ?? ""
        // Nobody stands in for the model that a person wants to hear as well.
        if job == .second { return chosen }
        let there = list?.models(for: job).map(\.id) ?? []
        if !chosen.isEmpty, there.isEmpty || there.contains(chosen) { return chosen }
        if there.contains(job.usual) { return job.usual }
        // Before the list has come, the usual names are those of a Roundhouse.
        if list == nil { return service == nil ? job.usual : "" }
        return there.first ?? ""
    }
    /// The model of the chats on a server with this list, and whether a person chose one that is not there any more. The usual name is a
    /// guess and nobody's choice: a server without it has its only chat model used, and with several a person has to say, because no name is
    /// better than another.
    private func chat(at url: String, _ list: ModelList?) -> (model: String, gone: Bool) {
        let usual = Self.usualChat(url), there = list?.models(for: .chat).map(\.id) ?? []
        if (ready ? settings.url : settings.lastURL) == url, let chosen = settings.models[Job.chat.rawValue], !chosen.isEmpty {
            // Only a person who typed it there has made the usual name a choice, see `kept`.
            return (chosen, list?.models.isEmpty == false && chosen != usual && !there.contains(chosen))
        }
        if list == nil || there.contains(usual) { return (usual, false) }
        return (there.count == 1 ? there[0] : "", false)
    }
    static func usualChat(_ url: String) -> String { Service.at(url)?.usualChat ?? Job.chat.usual }
    /// Whether a person has to name the chat model before a server at this address can be used.
    func asksChat(at url: String, _ found: Checked?) -> Bool {
        switch found {
        case .listed(let l): let now = chat(at: url, l); return !l.models.isEmpty && (now.model.isEmpty || now.gone)
        case .noList: return true
        default: return false
        }
    }
    /// Keeps what a person chose.
    func choose(_ job: Job, _ name: String) { settings.models[job.rawValue] = Self.kept(job, name, at: settings.url, typed: Self.typed(name, list)) }
    /// What is kept of a choice. The usual chat model is one only when somebody typed it, for a server that does not list it.
    static func kept(_ job: Job, _ name: String, at url: String, typed: Bool) -> String? { name.isEmpty || job == .chat && name == usualChat(url) && !typed ? nil : name }
    private static func typed(_ name: String, _ list: ModelList?) -> Bool { list.map { !$0.models(for: .chat).contains { $0.id == name } } ?? false }
    /// Said over a chat that has no model, or one that the server no longer lists.
    var chatModelGone: String? {
        if ready, model(.chat).isEmpty { return "Choose a chat model for \(serverName)." }
        guard chat(at: settings.url, list).gone else { return nil }
        return "\(service?.name ?? "Your server") does not list \(model(.chat))."
    }
    /// The voices to pick from: what the server lists, else what the list of models says about this one.
    var allVoices: [String] { voices.isEmpty ? list?.models.first { $0.id == model(.speak) }?.voices ?? [] : voices }
    var voice: String {
        let there = allVoices
        if there.contains(settings.voice) { return settings.voice }
        if let first = there.first { return first }
        // Nobody has said which names there are, and a made-up one would be refused. Without a name the server speaks with its own voice. One
        // that was chosen here stays. A service has many makers of voices, so there it may belong to another model.
        return service == nil || wantsVoice ? settings.voice : ""
    }
    /// The speech models that refused a request without the name of a voice, so a person has to give one.
    private var nameless: Set<String> = [] { didSet { save(nameless, "nameless") } }
    var wantsVoice: Bool { nameless.contains(sight(model(.speak))) }
    /// `voice` as it was when the reading began.
    func speak(_ text: String, voice: String) async throws -> Sound {
        let model = model(.speak), at = sight(model)
        do { return try await server.speech(text, model: model, voice: voice) } catch let e as ServerError where voice.isEmpty && Speech.lacksVoice(e, text) {
            nameless.insert(at)
            throw Speech.unnamed
        }
    }

    /// `chatModel` is nil when nobody had to be asked for one.
    func connect(url: String, key: String, list: ModelList?, chatModel: String?) throws {
        try Keychain.save(key, for: url)
        if settings.url != url, ready { Keychain.remove(settings.url) }
        self.key = key
        var s = settings
        if (s.url.isEmpty ? s.lastURL : s.url) != url { s.models = [:]; s.voice = "" }
        s.url = url; s.lastURL = ""
        if let chatModel { s.models[Job.chat.rawValue] = Self.kept(.chat, chatModel, at: url, typed: Self.typed(chatModel, list)) }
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
        guard k != .builtIn else { return WebSearches(k.label, chosen: nil, usual: search, find: find) }
        let service = SearchProvider(k, url: login.url, key: login.key)
        return WebSearches(k.label, chosen: { try await service.hits($0) }, usual: search, find: find)
    }

    // MARK: My own computer

    /// The chat model has so little room on the computer that Caboose leaves things out.
    var tight: HomeWords.Tight? { HomeWords.tight(list, model(.chat)) }
    private var tightKey: String { tight.map { "\(settings.url) \($0.model) \($0.window)" } ?? "" }
    private(set) var tightSeen = ""
    /// Said over the chat until it is closed, once for each model and window. Settings keeps saying it.
    var showsTight: Bool { tight != nil && tightKey != tightSeen && tightKey != defaults.string(forKey: "tight") }
    func closeTight() { tightSeen = tightKey; defaults.set(tightKey, forKey: "tight") }

    /// How many seconds the computer has to answer a short question.
    @ObservationIgnored var patience: TimeInterval = 5
    /// What is said while nothing comes from the server.
    var notAnswering: String { list?.program == nil ? ServerError.unreachable.message : HomeWords.away }
    func told(_ e: Error, _ unknown: String) -> String { (e as? ServerError) == .unreachable ? notAnswering : e.told(unknown) }

    /// A program on one's own computer loads a model when it is needed, and only then decides how long a chat may be. So the model a message
    /// is about to use is loaded first, and the turn is planned with the window it got. `say` hears what is being waited for. A server of any
    /// other kind is not asked anything.
    func startModel(_ model: String, _ say: (String?) -> Void) async throws {
        guard let p = list?.program, list?.url == settings.url else { return }
        let at = settings.url, server = server
        // A computer that sleeps must not look like a slow one, and a request to a model may take minutes. So this short question goes first.
        // When the program does not say, the message itself will find out what is wrong.
        let said: [String: Int]?
        do { said = try await server.running(p, within: patience) } catch { if error is ServerError, at == settings.url { link = .down }; throw error }
        guard var now = said else { return }
        if now[model] == nil {
            say(HomeWords.starting)
            defer { say(nil) }
            try await server.start(p, model)
            guard let then = (try? await server.running(p, within: 10)) ?? nil else { return }
            now = then
        }
        guard at == settings.url, let new = list?.running(now), new != list else { return }
        list = new; save(new, "models")
    }
    /// What answers a chat: the server, with a question before it where a long chat would be cut in silence.
    func chatBackend(of chat: String) -> ChatBackend {
        let at = sight(chat)
        func timed(_ b: ChatBackend) -> ChatBackend { ReadSpeed.Timed(backend: b) { [weak self] in self?.learned[at, default: Learned()].read($0) } }
        guard list?.program == .ollama, let m = list?.models.first(where: { $0.id == chat }), m.window > 0, m.vision != true else { return timed(server) }
        return timed(OllamaChat(server: server, window: m.window))
    }

    @ObservationIgnored private var looking: Task<Void, Never>?
    /// Asks the server whether it is there and what it has. `quiet` leaves what is said about one that is away until it answers.
    func refresh(quiet: Bool = false) async {
        guard ready else { return }
        if let looking { return await looking.value }
        if !quiet || link != .down { link = .checking }
        let running = Task { await look() }
        looking = running
        await running.value
        looking = nil
    }
    private func look() async {
        let at = settings.url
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
