import SwiftData
import SwiftUI

/// Everything the user chose except the key. Kept in the preferences as one value.
nonisolated struct Settings: Codable, Equatable {
    enum Look: String, Codable, CaseIterable { case system, light, dark }
    /// The model servers, the main one first, and who does each job, by `Job`. See `ModelServers.swift`.
    var servers: [ModelServer] = [], jobs: [String: JobPick] = [:]
    /// Signed out, or restored and not connected yet. Setup offers the server of the chats again.
    var out = false
    /// The green line in the first chat after a server was connected, gone with the first answer.
    var connectedLine = false
    /// Chats came from a backup: the empty-chat starters stay away.
    var fromBackup = false
    var voice = ""
    var instructions = ""
    /// The language Caboose writes in for the person, as a code. Empty for the iPhone's own, see `PersonLanguage`.
    var language = ""
    /// The English name of the language that the sentences of the folders were last written in. Not shown.
    var saidIn = ""
    var autoMode = false
    /// Reads each answer when it is there.
    var readAnswers = false
    /// Starts every browser task with no saved sign-ins and nothing kept after.
    var privateBrowser = false
    var levels: [String: Permission] = [:]
    var look = Look.system
    var calendarsOff: Set<String> = []
    /// The search service in use, by `SearchKind`, and the address of each one that has another than the usual.
    var searchBy = ""
    var searchURLs: [String: String] = [:]
    /// Free services the person chose not to use.
    var searchOff: Set<String> = []
    /// When the person's own service fails, the free ones answer.
    var searchFreeFallback = true
    /// Services that rest after a refusal or fault, kept across restarts.
    var searchRests: [String: SearchRest] = [:]
    /// When each service last answered.
    var searchLast: [String: Date] = [:]
    /// The iPhone reads aloud although the server has a voice too. When only one of them can, nobody is asked.
    var phoneSpeaks = false
    /// How fast an answer is read, see `SpeechSpeed`.
    var speed = 1.0
    /// The voice of the iPhone by language. Another phone has other voices.
    var phoneVoices: [String: String] = [:]
    /// Live has said once that the iPhone speaks.
    var phoneSpeaksTold = false
    /// How Live talks, by the address of the server that chats run on: a `LiveWay`. A server that is not in it has the usual way.
    var liveWays: [String: String] = [:]
    /// The iPhone listens although the server can, so that the voice stays here.
    var phoneHears = false
    var phoneHearsTold = false
    /// The way into a bank app was explained once.
    var bankTold = false
    /// Who may answer while the own computer is away, by address: the model that was agreed on, or blank after a no. See `Spare`.
    var spares: [String: String] = [:]
    /// Nowledge Mem, see `Mem.swift`.
    var mem = MemSettings()
    /// Minutes taken by the last 5 completed research runs per depth/server/model key.
    var researchMinutes: [String: [Int]] = [:]
    /// Whether quiet suggestion cards under answers are enabled. On by default.
    var suggestionsOn = true
    /// About me keeps nothing new and uses nothing. In a backup, so that a restore does not turn it on.
    var aboutOff = false
    /// About me counts what repeats in trips and bills, see `Insights`.
    var aboutCount = true
    /// What was counted and deleted, with the time in milliseconds, so that the same tickets do not bring it back.
    var aboutGone: [String: Int] = [:]
    /// Single ledger of every suggestion kind offered on this iPhone.
    var suggestionLedger = SuggestionLedger()
    /// Asks for the screen lock on health folders. On by default, and kept on this iPhone, not in a backup.
    var lockOn = true
    /// Phone-local Germany E-Rezept redeem choice: "", "app", or "card". Not in backups.
    var rxRedeem = ""
    /// Server name last acknowledged in the Bring in papers notice. Phone-local, not in backups.
    var bringServer = ""
    /// Birthday and end-of-year reminders in Your turn. Off until the person turns them on.
    var shopGifts = false
    /// Calendars picked for birthday and Christmas steps.
    var giftCalendars: Set<String> = []
    /// Where the weather is asked, empty for MET Norway. No screen sets it yet.
    var weatherAddress = ""
    /// The last version whose news was seen, or whose line about it was closed. Empty after an update from a version that did not keep it, see `WhatsNew`. Not in backups.
    var newsSeen = ""
    /// Resolve unknown non-delicate bill merchants once automatically via web search (bare name + country code only). ON by default (Decision 4).
    var resolveMerchantsAutomatically = true
    /// Optional one-time notice acknowledgment for merchant web lookup.
    var merchantLookupNoticeSeen = false
    /// Per-server form translation batch concurrency (0/missing = Auto: 3 gateway, 1 local program; 1-5 explicit).
    var formConcurrency: [String: Int] = [:]
    /// Optional per-model override keyed by `"\(serverId)|\(modelId)"` (0/missing = inherit server setting).
    var formModelConcurrency: [String: Int] = [:]
    /// Explicit per-server mapping for internal `ModelRole` values (outer key = server id, inner key = role rawValue).
    var formRoleModels: [String: [String: String]] = [:]
    /// Default on: use Apple Translation on this iPhone when the language pack is installed.
    var onDeviceFormTranslation = true
    /// Language keys where the user tapped Not now on the one-time language pack prompt.
    var declinedFormPacks: Set<String> = []
    /// Owner decision 1: temporary chat web search starts ON and remembers the last choice.
    var tempWebSearch = true
    /// True after the user applies the "Use Private mode" preset for new ordinary chats (#479, #483).
    var privateMode = false
    /// Automatic redaction default for new ordinary chats (false unless Private mode is applied).
    var defaultRedactNewChats = false

    /// Applies safe Private mode defaults to new ordinary chats without altering existing chats.
    mutating func applyPrivateMode() -> PrivateModeResult {
        privateMode = true
        privateBrowser = true
        aboutOff = true
        aboutCount = false
        mem.on = false
        mem.sync = false
        mem.card = false
        suggestionsOn = false
        resolveMerchantsAutomatically = false
        levels[PastChats.name] = .off
        searchFreeFallback = false
        defaultRedactNewChats = true
        return PrivateModeResult(
            applied: true,
            privateBrowser: privateBrowser,
            aboutOff: aboutOff,
            searchFreeFallback: searchFreeFallback,
            memSyncOff: !mem.sync,
            defaultRedactNewChats: defaultRedactNewChats,
            note: TempPrivacyCopy.privateModeNote
        )
    }

    func formParallelism(server: ModelServer, model: String, program: HomeProgram?) -> Int {
        if let modelLimit = formModelConcurrency["\(server.id)|\(model)"], (1...5).contains(modelLimit) {
            return modelLimit
        }
        return FormTranslate.resolvedConcurrency(setting: formConcurrency[server.id], isLocalProgram: program != nil)
    }

    func roleMappings(for server: ModelServer) -> [String: String] {
        formRoleModels[server.id] ?? [:]
    }

    mutating func recordResearchMinutes(_ depth: ResearchDepth, _ sv: ModelServer, _ model: String, _ mins: Int) {
        let k = ResearchDepth.historyKey(depth, server: sv, model: model)
        var next = researchMinutes[k, default: []]
        next.append(max(1, mins))
        if next.count > 5 { next.removeFirst(next.count - 5) }
        researchMinutes[k] = next
    }

    init() {}
    /// A field that an older version did not write has its usual value. Without this one new field would lose the whole setup.
    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self), usual = Settings()
        func read<T: Decodable>(_ key: CodingKeys, _ other: T) -> T { (try? c.decodeIfPresent(T.self, forKey: key)) ?? other }
        servers = read(.servers, usual.servers); jobs = read(.jobs, usual.jobs); out = read(.out, usual.out); connectedLine = read(.connectedLine, usual.connectedLine); fromBackup = read(.fromBackup, usual.fromBackup); voice = read(.voice, usual.voice); instructions = read(.instructions, usual.instructions)
        language = read(.language, usual.language); saidIn = read(.saidIn, usual.saidIn)
        autoMode = read(.autoMode, usual.autoMode); levels = read(.levels, usual.levels); look = read(.look, usual.look); calendarsOff = read(.calendarsOff, usual.calendarsOff)
        readAnswers = read(.readAnswers, usual.readAnswers)
        privateBrowser = read(.privateBrowser, usual.privateBrowser)
        searchBy = read(.searchBy, usual.searchBy); searchURLs = read(.searchURLs, usual.searchURLs)
        searchOff = read(.searchOff, usual.searchOff); searchFreeFallback = read(.searchFreeFallback, usual.searchFreeFallback)
        searchRests = read(.searchRests, usual.searchRests); searchLast = read(.searchLast, usual.searchLast)
        phoneSpeaks = read(.phoneSpeaks, usual.phoneSpeaks); phoneVoices = read(.phoneVoices, usual.phoneVoices); phoneSpeaksTold = read(.phoneSpeaksTold, usual.phoneSpeaksTold)
        liveWays = read(.liveWays, usual.liveWays)
        phoneHears = read(.phoneHears, usual.phoneHears); phoneHearsTold = read(.phoneHearsTold, usual.phoneHearsTold)
        speed = read(.speed, usual.speed); spares = read(.spares, usual.spares); bankTold = read(.bankTold, usual.bankTold); mem = read(.mem, usual.mem)
        researchMinutes = read(.researchMinutes, usual.researchMinutes)
        suggestionsOn = read(.suggestionsOn, usual.suggestionsOn); aboutOff = read(.aboutOff, usual.aboutOff); aboutCount = read(.aboutCount, usual.aboutCount); aboutGone = read(.aboutGone, usual.aboutGone)
        suggestionLedger = read(.suggestionLedger, usual.suggestionLedger)
        lockOn = read(.lockOn, usual.lockOn)
        rxRedeem = read(.rxRedeem, usual.rxRedeem)
        bringServer = read(.bringServer, usual.bringServer)
        shopGifts = read(.shopGifts, usual.shopGifts)
        giftCalendars = read(.giftCalendars, usual.giftCalendars)
        weatherAddress = read(.weatherAddress, usual.weatherAddress)
        newsSeen = read(.newsSeen, usual.newsSeen)
        resolveMerchantsAutomatically = read(.resolveMerchantsAutomatically, usual.resolveMerchantsAutomatically)
        merchantLookupNoticeSeen = read(.merchantLookupNoticeSeen, usual.merchantLookupNoticeSeen)
        formConcurrency = read(.formConcurrency, usual.formConcurrency)
        formModelConcurrency = read(.formModelConcurrency, usual.formModelConcurrency)
        formRoleModels = read(.formRoleModels, usual.formRoleModels)
        onDeviceFormTranslation = read(.onDeviceFormTranslation, usual.onDeviceFormTranslation)
        declinedFormPacks = read(.declinedFormPacks, usual.declinedFormPacks)
        tempWebSearch = read(.tempWebSearch, usual.tempWebSearch)
        privateMode = read(.privateMode, usual.privateMode)
        defaultRedactNewChats = read(.defaultRedactNewChats, usual.defaultRedactNewChats)
        if servers.isEmpty { try adopt(decoder) }
    }
    private enum Old: CodingKey { case url, models, lastURL }
    /// The one address and the model names of older versions become the first server and its jobs. What is saved stays as it was until
    /// something is changed, and then all of it is written as one value, so a crash leaves all of the old or all of the new.
    private mutating func adopt(_ decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: Old.self)
        let url = (try? c.decodeIfPresent(String.self, forKey: .url)) ?? "", last = (try? c.decodeIfPresent(String.self, forKey: .lastURL)) ?? "", at = url.isEmpty ? last : url
        if at.isEmpty { return }
        out = url.isEmpty
        servers = [ModelServer(url: at, name: Self.name(of: at), needsKey: out)]
        jobs = ((try? c.decodeIfPresent([String: String].self, forKey: .models)) ?? [:]).filter { !$0.value.isEmpty }.mapValues { JobPick(model: $0) }
    }
    /// There is a server to ask.
    var ready: Bool { !servers.isEmpty && !out }

    var search: SearchKind { SearchKind(rawValue: searchBy) ?? .builtIn }
    func level(_ tool: Tool) -> Permission { levels[tool.name] ?? tool.usual }
}

/// What the last answer cost, so that reuse of the prompt can be seen.
struct LastTurn: Equatable { var model: String, usage: Usage, tools: Int }

/// The server, the settings and the stores. One for the whole app.
@Observable final class AppModel {
    nonisolated enum Link { case unknown, checking, ok, down, refused }

    let defaults: UserDefaults
    let store: Store
    /// The links of offers and chats to folders, kept out of the iPhone's backup with the store.
    let links: FolderLinks
    let connections: Connections
    let mail: Mailboxes
    let proton: ProtonCalendars
    let calendars: CalendarDesk
    let phone = PhoneVoice()
    /// The sound that is kept in chats, and its player.
    let audio = AudioDesk()
    let ear = PhoneEar()
    var settings: Settings {
        didSet {
            if settings != oldValue { save(settings, "settings") }
            // A notice about an appointment says less while the lock is on.
            if settings.lockOn != oldValue.lockOn { PlannedNotices.soon() }
        }
    }
    /// The versions that ran on this iPhone, for the rule on What's new. Apart from `newsSeen`, which says whether the line is closed. Not in backups.
    private(set) var ran: WhatsNew.Ran
    func keep(_ r: WhatsNew.Ran) { if r != ran { ran = r; defaults.set(r.last, forKey: WhatsNew.ranKey); defaults.set(r.before, forKey: WhatsNew.beforeKey) } }
    /// Local-only expiry window for the update line on Chats. Not in backups.
    private(set) var newsWindow: WhatsNew.Window
    @ObservationIgnored var newsClock: () -> Date = { .now }
    @ObservationIgnored private let newsVersion: String
    @ObservationIgnored private let newsReleases: [WhatsNew.Release]
    func keep(_ w: WhatsNew.Window) {
        guard w != newsWindow else { return }
        newsWindow = w
        if w.isEmpty {
            defaults.removeObject(forKey: WhatsNew.untilKey)
            defaults.removeObject(forKey: WhatsNew.versionKey)
        } else {
            defaults.set(w.until, forKey: WhatsNew.untilKey)
            defaults.set(w.version, forKey: WhatsNew.versionKey)
        }
    }
    /// Syncs the local expiry window with the base `WhatsNew.line` rule without resetting an existing same-version window.
    @discardableResult func syncNewsWindow(news: [WhatsNew.Release]? = nil, version: String? = nil, now: Date? = nil) -> Bool {
        let shown = news ?? newsReleases
        let currentVersion = version ?? newsVersion
        let currentNow = now ?? newsClock()
        let due = WhatsNew.line(shown, seen: settings.newsSeen)
        let next = WhatsNew.window(newsWindow, due: due, app: currentVersion, now: currentNow)
        keep(next)
        return WhatsNew.showsLine(shown, seen: settings.newsSeen, window: next, app: currentVersion, now: currentNow)
    }
    /// Marks the version's news as seen and clears the local expiry window unless it belongs to a newer version.
    func markNewsSeen(version: String? = nil) {
        let v = version ?? newsVersion
        settings.newsSeen = WhatsNew.seen(settings.newsSeen, app: v)
        if !newsWindow.isEmpty, !WhatsNew.after(newsWindow.version, v) { keep(.empty) }
    }
    /// What is known of each server. What follows here without the name of a job is about the server that chats run on.
    let states: ServerStates
    var list: ModelList? { list(of: .chat) }
    /// The way the server reads a picture, when it has a model that can and somebody is set up. Nil sends nothing anywhere, and then the phone reads.
    /// Every paper that the phone would read goes through it: a paper of a folder, a bill, a letter and a scanned file of a chat.
    func pageEye() -> (@Sendable (Data) async -> String?)? {
        guard let model = PaperServer.model(list, chat: model(.chat), server: settings.of(.chat)) else { return nil }
        let server = self.server
        return { jpeg in await PaperServer.read(jpeg, model: model, via: server) }
    }
    /// The model that looks at a folder picture: the chat model when the list says it reads images, else the model that only reads text.
    func pictureLooker() -> PaperServer.Looker? { PaperServer.looker(list, chat: model(.chat), server: settings.of(.chat)) }
    func pageLook() -> (@Sendable (Data) async -> PhotoLook.Outcome?)? {
        let s = settings.of(.chat)
        guard !s.url.isEmpty, !s.needsKey, let list, link(of: .chat) != .down else { return { _ in .couldNotLook } }
        guard let looker = pictureLooker() else { return nil }
        let server = self.server
        return { jpeg in await PaperServer.look(jpeg, looker: looker, via: server) }
    }
    /// True when the server and a model that can look at a picture are here now.
    var pictureLookReady: Bool {
        let s = settings.of(.chat)
        return !s.url.isEmpty && !s.needsKey && list != nil && link(of: .chat) != .down && pictureLooker() != nil
    }
    func pictureDocument(_ words: String) async -> Bool? {
        let q = Question(name: "picture_document", words: PhotoLook.documentQuestion)
        switch await decide([q], .obj(("words", .string(words))), seconds: 8) {
        case .of(let answers): return (Scored.of(answers).chance(q.name) ?? 0) >= 0.6
        case .silent: return nil
        case .missing, .unread:
            let small = list?.helper ?? model(.chat)
            guard !small.isEmpty else { return nil }
            switch await server.decideWord(small, question: PhotoLook.documentQuestion, data: words, seconds: 8) {
            case .some(.yes): return true
            case .some(.no), .some(.unsure), .some(.unclear): return false
            case nil: return nil
            }
        }
    }
    var readsPictures: Bool { PaperServer.model(list, chat: model(.chat), server: settings.of(.chat)) != nil }
    var key: String { states[settings.url].key }
    var link: Link { link(of: .chat) }
    var last: LastTurn?
    private(set) var searchStatus: SearchStatusKind = .ok
    private(set) var searchLastStatus: SearchStatusKind = .ok
    private(set) var searchCheckedAt: Date?
    /// The line under an answer and the fault card share these with the search tool.
    var lastSearchTrace: SearchTrace?
    var searchProblem: SearchProblem?
    /// Debug-only start for a screenshot seed: opens this service page.
    var searchStartDetail: SearchKind?
    #if DEBUG
    var kagiStartSpike = false
    #endif
    /// The built-in search. A test puts its own here, so it does not reach the web.
    @ObservationIgnored private var customSearch = false
    @ObservationIgnored var search: @MainActor (String) async throws -> String = { try await Web.search($0) } {
        didSet { customSearch = true }
    }
    /// The same search and the pages for research.
    @ObservationIgnored private var customFind = false
    @ObservationIgnored var find: @MainActor (String) async throws -> WebFound = { try await Web.find($0) } {
        didSet { customFind = true }
    }
    @ObservationIgnored private var customPage = false
    @ObservationIgnored var page: @MainActor (String) async throws -> Web.Page = { try await Web.page($0) } {
        didSet { customPage = true }
    }
    /// Reads a page honoring temp chat reader-fallback and ephemeral-header controls, while respecting test mocks.
    func readPage(_ url: String, allowReaderFallbacks: Bool, ephemeral: Bool) async throws -> Web.Page {
        if customPage { return try await page(url) }
        return try await PageReading.read(url, nil, allowReaderFallbacks: allowReaderFallbacks, ephemeral: ephemeral)
    }
    /// A page read as it is for a listing, without the judge of its main content.
    @ObservationIgnored var plainPage: @MainActor (String) async throws -> Web.Page = { try await Web.page($0) }
    @ObservationIgnored private(set) lazy var research = ResearchDesk(self)
    @ObservationIgnored private(set) lazy var folders = FolderDesk(self)
    @ObservationIgnored private(set) lazy var cardBills = CardBills(self)
    @ObservationIgnored private(set) lazy var shop = ShopDesk(self)
    @ObservationIgnored private(set) lazy var watching = WatchDesk(self)
    @ObservationIgnored private(set) lazy var parcels = ParcelDesk(self)
    @ObservationIgnored private(set) lazy var leave = LeaveDesk(self)
    let lock: AppLock

    @ObservationIgnored var away = Away()
    @ObservationIgnored let warm = Warm()
    /// Whether this chat is open on screen right now, set by `Router`.
    @ObservationIgnored var viewing: ((UUID) -> Bool)?
    @ObservationIgnored var position = Position()
    @ObservationIgnored let townNow = TownNow()
    /// The town the phone is in, for the end of a message of the person. Empty for a chat on a health folder, and for whoever set the tool
    /// to ask first or switched it off: that is no yes to this either.
    func townLine(chat: UUID?, about: UUID?) async -> String {
        guard settings.levels[WhereTool.name] ?? .auto == .auto, !lock.covers(chatId: chat, about: about, store: store, links: links) else { return "" }
        return await townNow.line(position)
    }
    @ObservationIgnored var calendarAccess = CalendarAccess()
    @ObservationIgnored var reminders = ReminderBook.phone
    /// The mail desk a test puts here, so it does not reach a mail server.
    @ObservationIgnored var mailDesk: MailDesk?
    let near = NearAlerts()
    @ObservationIgnored private(set) lazy var backups = Backups(self, secrets: secrets)
    @ObservationIgnored private(set) lazy var mem = Mem(self, secrets)
    @ObservationIgnored private let secrets: Secrets
    /// The ChatGPT accounts of this iPhone.
    let chatGpt: ChatGptAccounts
    @ObservationIgnored private(set) lazy var kagi: KagiSignIn = KagiSignIn(app: self, keychain: secrets.drawer)

    init(store: Store, defaults: UserDefaults = .standard, secrets: Secrets = Secrets(), lock customLock: AppLock? = nil, version: String = WhatsNew.version, news: [WhatsNew.Release] = WhatsNew.here, now: @escaping () -> Date = { .now }, calendarClient: CalDavClient = .shared) {
        SelfHelpFaults.use(store.home.appending(path: "selfhelp.json"))
        self.store = store; self.defaults = defaults; links = FolderLinks(store.home, moving: defaults); self.secrets = secrets; connections = Connections(folder: store.home, secrets: secrets)
        newsVersion = version; newsReleases = news; newsClock = now
        lock = customLock ?? AppLock()
        let mail = Mailboxes(folder: store.home, secrets: secrets), proton = ProtonCalendars(folder: store.home, saved: secrets.saved)
        self.mail = mail; self.proton = proton
        calendars = CalendarDesk(mail: mail, proton: proton, client: calendarClient)
        func load<T: Decodable>(_ name: String) -> T? { defaults.data(forKey: name).flatMap { try? JSONDecoder().decode(T.self, from: $0) } }
        var kept = load("settings") ?? Settings()
        // An app that was set up without keeping this was updated. One without a server was just installed, and nothing in it is news.
        let fresh = kept.newsSeen.isEmpty && kept.servers.isEmpty
        if fresh { kept.newsSeen = version }
        settings = kept
        ran = WhatsNew.Ran(last: defaults.string(forKey: WhatsNew.ranKey) ?? "", before: defaults.string(forKey: WhatsNew.beforeKey) ?? "")
        let winVersion = defaults.string(forKey: WhatsNew.versionKey) ?? ""
        let winUntil = defaults.double(forKey: WhatsNew.untilKey)
        let loadedWindow = WhatsNew.Window(version: winVersion, until: winUntil)
        newsWindow = loadedWindow.isEmpty ? .empty : loadedWindow
        if loadedWindow.isEmpty, defaults.object(forKey: WhatsNew.versionKey) != nil || defaults.object(forKey: WhatsNew.untilKey) != nil {
            defaults.removeObject(forKey: WhatsNew.untilKey)
            defaults.removeObject(forKey: WhatsNew.versionKey)
        }
        states = ServerStates(defaults, kept.servers.map(\.url), secrets)
        chatGpt = ChatGptAccounts(secrets)
        blind = load("blind") ?? [:]; takesTools = load("tools") ?? [:]; strictTools = load("strict") ?? [:]; inWords = load("inWords") ?? [:]; nameless = load("nameless") ?? []; learned = load("learned") ?? [:]; edits = load("edits") ?? [:]
        chatGpt.lost = { [weak self] in self?.lostPlan($0) }
        mail.network = { [weak self] in self?.network ?? true }
        connections.signIns.note = { id, e in
            if let e { SelfHelpFaults.record("services", id.uuidString, e.told("it did not answer as expected")) } else { SelfHelpFaults.clear("services", id.uuidString) }
        }
        search = { [weak self] q in
            guard let self else { return "" }
            let out = await self.runSearch(q)
            if let p = out.problem { self.searchProblem = p; self.recordSearch(.failed); return "The web search does not answer right now. \(Web.stillReads)" }
            self.searchProblem = nil
            self.recordSearch(.ok)
            let f = WebFound(hits: out.hits, wikipedia: out.wikipedia)
            return (f.wikipedia ? "\(Web.refusedNote), so only Wikipedia was searched. If these results answer the question, answer from them. If not: \(Web.stillReads)\n" : "") + Web.list(f.hits)
        }
        find = { [weak self] q in
            guard let self else { throw SearchRefused() }
            let out = await self.runSearch(q)
            if let p = out.problem { self.searchProblem = p; throw SearchRefused(problem: p) }
            self.searchProblem = nil
            return WebFound(hits: out.hits, wikipedia: out.wikipedia)
        }
        let pageHost = AppPageHost(self)
        PageReading.host = pageHost
        page = { try await PageReading.read($0, pageHost) }
        plainPage = { try await PageReading.read($0, pageHost, judge: false) }
        lock.isOn = { [weak self] in self?.settings.lockOn ?? true }
        audio.title = { [weak self] in self?.playing($0, $1) ?? $0 }
        audio.hush = { [weak self] in self?.hush($0, $1) }
        keep(WhatsNew.start(ran, app: version, fresh: fresh))
    }

    /// The chat stands behind the shut lock, so no list, search or tool gives anything of it but the title that Chats shows.
    func locked(_ c: Chat?) -> Bool { lock.isLocked(chatId: c?.id, store: store, links: links) }
    /// The chat is on a health folder, whether the lock is shut or open.
    func onHealth(_ c: Chat?) -> Bool { c.map { lock.covers(chatId: $0.id, store: store, links: links) } ?? false }
    func lockedChats() -> Set<UUID> { lock.isShut ? Set(((try? store.context.fetch(FetchDescriptor<Chat>())) ?? []).filter(locked).map(\.id)) : [] }
    /// The document of any chat with this name, or else one that has it in its name. One of a chat on private notes is for that `chat` alone.
    func paper(_ name: String, for chat: UUID? = nil) -> Document? {
        let all = ((try? store.context.fetch(FetchDescriptor<Document>())) ?? []).filter { !locked($0.chat) && ($0.chat?.id == chat || links.person($0.chat?.id) == 0) }
        return all.first { $0.name.caseInsensitiveCompare(name) == .orderedSame } ?? all.first { $0.name.localizedStandardContains(name) }
    }
    /// What the controls on the Lock Screen call something that is read from `chat`.
    func playing(_ title: String, _ chat: UUID?, about: UUID? = nil) -> String { lock.isEnabled && lock.covers(chatId: chat, about: about, store: store, links: links) ? "Caboose" : title }

    /// Calls `stop` when the lock shuts over `chat`, whose words a voice reads: the chat itself is hidden then. Nil for a chat that is not under it.
    func hush(_ chat: UUID?, about: UUID? = nil, _ stop: @escaping () -> Void) -> Task<Void, Never>? {
        guard lock.covers(chatId: chat, about: about, store: store, links: links) else { return nil }
        guard !lock.isShut else { stop(); return nil }
        return Task { [lock] in await lock.shuts(); if !Task.isCancelled { stop() } }
    }

    /// The Settings switch. Turning it off asks for the screen lock first; a refused or cancelled prompt leaves it on.
    func setLockOn(_ on: Bool) async {
        if on {
            guard !settings.lockOn else { return }
            settings.lockOn = true
            lock.reset()
            return
        }
        guard settings.lockOn, lock.canUseDeviceLock else { return }
        guard await lock.authenticate(reason: HealthWords.turnOffReason) else { return }
        settings.lockOn = false
        lock.reset()
    }

    /// True only when an on-device chat model is actually ready on this iPhone.
    /// Hidden from temporary chat switches when false (Invariant 2).
    @ObservationIgnored var onDeviceModelAvailable: () -> Bool = { false }

    func searchWeb(_ q: String, ephemeral: Bool = false) async -> SearchOutcome { await runSearch(q, ephemeral: ephemeral) }

    private func runSearch(_ q: String, ephemeral: Bool = false) async -> SearchOutcome {
        let kagiBearer: (@MainActor @Sendable () -> Bearer?)? = { @MainActor @Sendable [weak self] in self?.kagi.bearerIfSignedIn() }
        let engine = SearchEngine(settings: settings, login: { k in
            let l = self.searchLogin(k)
            return SearchLoginValue(url: l.url, key: l.key, shut: self.keyShut(k))
        }, kagiBearer: kagiBearer, ephemeral: ephemeral)
        let out = await engine.run(q)
        settings.searchRests = out.rests; settings.searchLast = out.last
        lastSearchTrace = out.trace
        return out
    }

    /// Applies the one-tap "Use Private mode" preset for new ordinary chats (#479, #483).
    @discardableResult func applyPrivateMode() -> PrivateModeResult {
        settings.applyPrivateMode()
    }

    /// Builds provider retention, reader fallback, and proxy/IP facts for the Privacy sheet and search card (#483).
    func networkPrivacyCard(for state: TempPrivacyState) -> NetworkPrivacyCard {
        let localReady = onDeviceModelAvailable()
        let effective = state.effective(localModelAvailable: localReady)
        return NetworkPrivacyCard.build(
            webSearchOn: effective.webSearch,
            searchKind: settings.search,
            server: settings.of(.chat),
            roundhouse: (list?.roundhouse ?? true) && settings.of(.chat).service == nil,
            readerFallbacksOn: effective.allowReaderFallbacks(localModelAvailable: localReady),
            ephemeralHeadersEnabled: !effective.localOnly
        )
    }

    /// Safe summary of ordinary-chat memory only; never reads temporary chat stores (#484).
    func memorySummary() -> MemorySummary {
        let rows = (try? store.context.fetch(FetchDescriptor<Memory>())) ?? []
        let liveFacts = rows.count { !$0.never }
        let pastSearchOn = Tools.named(PastChats.name).map { settings.level($0) != .off } ?? false
        return MemorySummary.build(
            aboutOff: settings.aboutOff,
            aboutCount: settings.aboutCount,
            liveFacts: liveFacts,
            totalFacts: rows.count,
            nowledgeMemOn: settings.mem.active,
            nowledgeMemSyncOn: settings.mem.syncs,
            pastChatSearchOn: pastSearchOn
        )
    }

    /// Sets About me to Nothing and deletes all saved facts on this phone together (#484).
    /// Never touches Chats, Nowledge Mem, or temporary chat stores.
    @discardableResult func resetMemory() -> MemoryResetResult {
        settings.aboutOff = true
        settings.aboutCount = false
        settings.aboutGone = [:]
        let rows = (try? store.context.fetch(FetchDescriptor<Memory>())) ?? []
        let memoryKind = Subject.Kind.memory.rawValue
        let meaningRows = (try? store.context.fetch(FetchDescriptor<Meaning>(predicate: #Predicate { $0.kindName == memoryKind }))) ?? []
        for row in meaningRows { store.context.delete(row) }
        if !rows.isEmpty {
            about.delete(rows.map(\.id))
        } else {
            try? store.context.save()
        }
        return MemoryResetResult(
            deletedFacts: rows.count,
            clearedMeaningRows: meaningRows.count,
            aboutMeNowOff: settings.aboutOff,
            chatsUntouched: true,
            nowledgeMemUntouched: true,
            temporaryChatsUntouched: true,
            providerLimitNote: MemorySummary.providerLimitNote,
            summary: memorySummary()
        )
    }
    private func save(_ value: some Encodable, _ name: String) { defaults.set(try? JSONEncoder().encode(value), forKey: name) }
    /// For a part of the app that keeps a value of its own.
    func keep(_ value: some Encodable, _ name: String) { save(value, name) }
    func kept<T: Decodable>(_ name: String) -> T? { defaults.data(forKey: name).flatMap { try? JSONDecoder().decode(T.self, from: $0) } }
    func forget(_ name: String) { defaults.removeObject(forKey: name) }

    /// Whether the calendar tools have something to work with: a phone calendar Caboose may read, a calendar of a mail account, or a Proton link.
    var calendarOffer: (read: Bool, write: Bool) {
        let off = settings.calendarsOff
        let mayAsk = CalendarRead.phoneMayAsk
        let phoneRead = CalendarRead.phoneExists || mayAsk
        let phoneWrite = phoneRead || Phone.mayWriteEvents
        return (phoneRead || calendars.hasReadable(off: off), phoneWrite || calendars.hasWritable(off: off))
    }
    var contactsOffer: Bool { ContactsRead.offered }

    var ready: Bool { settings.ready }
    /// The iPhone has some network. Without one nobody else can be reached either.
    var network = true
    /// Setup has found a server and still shows what works now.
    var greeting = false
    /// An answer was on its way when the app was left, so the notice offer stands on return.
    var noticeOffer = false
    /// The notice offer was declined on this run.
    var noticeOfferDeclined = false
    var service: Service? { Service.at(settings.url) }
    /// The name a person gave a server, when it is more than its default address.
    func ownName(_ s: ModelServer) -> String? {
        let n = s.name.trimmingCharacters(in: .whitespaces)
        return !n.isEmpty && n.caseInsensitiveCompare(Address.host(s.url)) != .orderedSame ? n : nil
    }
    /// What a sentence calls the server of a job: its name, else its host.
    func jobName(_ job: Job) -> String {
        let s = settings.of(job)
        if let n = ownName(s) { return n }
        if let service = s.service { return service.name }
        return s.url.isEmpty ? "Your server" : Address.host(s.url)
    }
    /// What a sentence calls the server.
    var serverName: String {
        let s = settings.of(.chat)
        if service == .chatGpt { return "your ChatGPT plan" }
        if let service = service { return service.name }
        if let n = ownName(s) { return n }
        return list?.program.map { "\($0.label) on \(Address.host(s.url))" } ?? "your server at \(Address.host(s.url))"
    }
    /// What the green line calls the server: its name, or its address when it has no name.
    var serverLineName: String {
        let s = settings.of(.chat)
        if service == .chatGpt { return "your ChatGPT plan" }
        if let service = service { return service.name }
        if let n = ownName(s) { return n }
        return list?.program.map { "\($0.label) on \(Address.host(s.url))" } ?? Address.host(s.url)
    }
    var memories: MemoryStore { MemoryStore(context: store.context) }
    var server: Server { client(settings.of(.chat)) }
    var caps: Caps { caps(of: model(.chat)) }
    /// The same with another model in the place of the chat model, also one of another server. Pictures and speech are those of the servers
    /// with that job.
    func caps(of chat: String, on s: ModelServer? = nil) -> Caps {
        let s = s ?? settings.of(.chat)
        let list = states[s.url].list
        var c = Caps.of(list, chatModel: chat, service: s.service)
        if let check = list?.check(chat) {
            if check.toolsKnown {
                c.native = check.tools == ModelCheck.yes
                c.tools = check.toolsWork
                c.research = check.toolsWork
            }
            if check.photoKnown {
                c.vision = check.vision
                c.visionKnown = true
            }
        }
        if let until = blind[sight(chat, s)], until > .now { c.vision = false }
        if let known = takesTools[sight(chat, s)], known.until > .now { c.native = known.yes; c.tools = known.yes || (inWords[sight(chat, s)].map { $0.until < .now || $0.fails < ToolProtocol.giveUp } ?? true); c.research = c.tools }
        if let known = strictTools[sight(chat, s)], known.until > .now { c.strict = known.yes }
        // Without the interface, tools go in words until that failed too, or a check said no.
        if takesTools[sight(chat, s)]?.until ?? .distantPast <= .now, list?.check(chat)?.toolsKnown != true {
            c.tools = c.native || (inWords[sight(chat, s)].map { $0.until < .now || $0.fails < ToolProtocol.giveUp } ?? true)
        }
        c.images = does(.images); c.hear = does(.hear); c.speak = does(.speak)
        c.voiceKnown = [Job.speak, .hear].allSatisfy { states[settings.of($0).url].list != nil }
        c.phone = phone.ready; c.ear = ear.can; c.system = ear.attached && SystemEar.available
        c.realtime = talker() != nil
        return c
    }
    /// Until when a model counts as one that takes no photos, because it refused one.
    private var blind: [String: Date] = [:] { didSet { save(blind, "blind") } }
    private func sight(_ model: String, _ s: ModelServer? = nil) -> String { "\(s?.url ?? settings.url) \(model)" }
    private func listed(_ model: String, _ s: ModelServer?) -> ServerModel? { states[s?.url ?? settings.url].list?.models.first { $0.id == model } }
    /// The service of the server keeps `model` for its own app, so it is not offered for a day.
    func closed(_ model: String, on s: ModelServer? = nil) {
        let url = s?.url ?? settings.url
        guard var l = states[url].list else { return }
        l.closedUntil = (l.closedUntil ?? [:]).merging([model: .now + 86_400]) { $1 }
        states.set(url, list: l)
    }
    func refusedPhoto(_ model: String, on s: ModelServer? = nil) {
        // One model behind an alias says nothing about the next.
        if listed(model, s)?.alias != true { blind[sight(model, s)] = .now + 86_400 }
    }
    private struct Edits: Codable { var yes: Bool, until: Date }
    /// Which chat models take tools, from what their servers did, over what their lists say. As on Android, a call proves it for a week, and a
    /// request that went through only without tools rules them out for a day.
    private var takesTools: [String: Edits] = [:] { didSet { save(takesTools, "tools") } }
    func learnTools(_ model: String, _ yes: Bool, on s: ModelServer? = nil) { takesTools[sight(model, s)] = Edits(yes: yes, until: .now + (yes ? 7 : 1) * 86_400) }
    /// Keeps what a tap measured about `model` with the list of its server.
    func recordCheck(_ model: String, _ check: ModelCheck, on s: ModelServer) {
        var list = states[s.url].list ?? ModelList(url: s.url)
        list.url = s.url
        list.checks = (list.checks ?? [:]).merging([model: check]) { $1 }
        states.set(s.url, list: list)
    }
    /// Which chat models the server takes tools for in strict mode, for as long as whether they take tools.
    private var strictTools: [String: Edits] = [:] { didSet { save(strictTools, "strict") } }
    func learnStrict(_ model: String, _ yes: Bool, on s: ModelServer? = nil) { strictTools[sight(model, s)] = Edits(yes: yes, until: .now + (yes ? 7 : 1) * 86_400) }
    private struct Fails: Codable { var fails: Int, until: Date }
    /// Turns in which a model without tools wrote a call in words that could not be run, kept for a day. One that ran forgets them.
    private var inWords: [String: Fails] = [:] { didSet { save(inWords, "inWords") } }
    func learnWords(_ model: String, _ worked: Bool, on s: ModelServer? = nil) {
        let at = sight(model, s), before = inWords[at].flatMap { $0.until > .now ? $0.fails : nil } ?? 0
        if worked { if inWords[at] != nil { inWords[at] = nil } } else { inWords[at] = Fails(fails: before + 1, until: .now + 86_400) }
    }
    /// Which models change a picture, from what their servers answered. A yes is kept for a week and a no for a day.
    private var edits: [String: Edits] = [:] { didSet { save(edits, "edits") } }
    /// What was learned of a model before the list said that it takes pictures does not count afterwards.
    private func learnEdits(_ model: String, _ yes: Bool, takes: Bool) { edits[sight(model, settings.of(.images)) + (takes ? " takes" : "")] = Edits(yes: yes, until: .now + (yes ? 7 : 1) * 86_400) }
    private static let gone = [404, 405, 501]
    /// Whether `model` can change a picture. One that lists image input can, until its place turns out to be missing. Roundhouse and OpenRouter
    /// say it for every model. Elsewhere a model is asked once, with a request that holds no picture.
    func edits(with model: String) async -> Bool {
        let s = settings.of(.images), takes = listed(model, s)?.vision == true, at = sight(model, s)
        if !takes, list(of: .images)?.roundhouse == true || s.service == .openRouter { return false }
        if let known = edits[at + (takes ? " takes" : "")], known.until > .now { return known.yes }
        if takes { return true }
        // Only a complaint about the request shows that the place is there. A busy or failing server shows nothing either way.
        let code = await client(s).editProbe(model)
        guard at == sight(model, settings.of(.images)) else { return false }
        if [400, 413, 415, 422].contains(code) { learnEdits(model, true, takes: false); return true }
        if Self.gone.contains(code) { learnEdits(model, false, takes: false) }
        return false
    }
    /// How many pictures `model` takes for one change, the changed one included. Without a number from the server it is one, but for the model
    /// that the server names for changes: others take several without a word and draw a broken picture. A refusal changes nothing here: it can
    /// also be about the words or about one of the pictures.
    func pictures(with model: String) -> Int {
        let m = listed(model, settings.of(.images))
        return m?.pictures.map { max(1, $0) } ?? (model == ImageMaker.editor && m?.vision == true ? Pictures.most + 1 : 1)
    }
    /// Whether `code` after a change with several pictures is a refusal that says nothing of why, from a server that stated no number.
    func refusedSeveral(_ model: String, _ code: Int) -> Bool { [400, 415, 422].contains(code) && listed(model, settings.of(.images))?.pictures == nil }
    /// After an edit failed with `code`: whether this server cannot do it with `model`.
    func refusedEdit(_ model: String, _ code: Int) -> Bool {
        let takes = listed(model, settings.of(.images))?.vision == true
        if Self.gone.contains(code) { learnEdits(model, false, takes: takes); return true }
        // The place is there, but a model that never said it takes pictures may still refuse one.
        return !takes && [400, 415, 422].contains(code)
    }
    /// Servers and models that refused the calls of earlier turns. They get the words only, until the app starts again. A 500 can be a bad
    /// moment of the server, so it takes two of them.
    @ObservationIgnored private var plain: [String: Int] = [:]
    func plain(_ model: String, on s: ModelServer? = nil) -> Bool { plain[sight(model, s), default: 0] >= 2 }
    func refusedCalls(_ model: String, _ code: Int, on s: ModelServer? = nil) { plain[sight(model, s), default: 0] += code == 500 ? 1 : 2 }
    /// Decision models whose server did not have the API, and until when they are not asked. A new list of models ends that sooner.
    @ObservationIgnored private var undecided: [String: Date] = [:]
    @ObservationIgnored var decideClock: () -> Date = { .now }
    static let undecidedFor = 600.0
    /// The server at `url` gave its list of models.
    func newList(_ url: String) {
        undecided = undecided.filter { !$0.key.hasPrefix("\(url) ") }
        Refusals.shared.listed(url)
    }
    /// The skills of this phone.
    var skills: SkillLibrary { SkillLibrary(context: store.context) }
    /// Whether a chat can use skills. A temporary one uses none.
    func skilled(_ temporary: Bool = false) -> Bool { !temporary && caps.tools && Tools.named(SkillTool.name).map { settings.level($0) != .off } == true }
    /// A decision model is there, and its server did not say that it has none.
    var tells: Bool { list?.decider.map { undecided[sight($0), default: .distantPast] <= decideClock() } == true }
    func decide(_ questions: [Question], _ state: JSON, seconds: Double) async -> Scored {
        // Nobody waits for a server that is known to be away.
        guard link != .down else { return .silent }
        guard let model = list?.decider, undecided[sight(model), default: .distantPast] <= decideClock() else { return .missing }
        let place = sight(model), said = await server.decide(questions, state, model: model, seconds: seconds)
        if said == .missing { undecided[place] = decideClock() + Self.undecidedFor }
        return said
    }
    var budget: Budget { budget(of: model(.chat)) }
    func unrestrained(_ chat: String, on s: ModelServer? = nil) -> Bool {
        states[(s ?? settings.of(.chat)).url].list?.check(chat)?.unrestrained == true
    }
    func toolsUnknown(_ chat: String, on s: ModelServer? = nil) -> Bool {
        let s = s ?? settings.of(.chat)
        if unrestrained(chat, on: s) { return true }
        if let known = takesTools[sight(chat, s)], known.until > .now { return false }
        if let check = states[s.url].list?.check(chat), check.toolsKnown { return false }
        guard let listed = listed(chat, s) else { return false }
        return listed.tools == nil && !listed.alias
    }
    func budget(of chat: String, on s: ModelServer? = nil) -> Budget {
        .of(window: window(of: chat, on: s), reads: learned[sight(chat, s)]?.reads() ?? [], toolsUnknown: toolsUnknown(chat, on: s))
    }
    /// How much a model can read at once, 0 when nobody knows.
    func window(of model: String, on s: ModelServer? = nil) -> Int { (learned[sight(model, s)] ?? Learned()).window(listed(model, s)) }
    private var learned: [String: Learned] = [:] { didSet { save(learned, "learned") } }
    /// A chat of about `sent` tokens was too long for `model`.
    /// What the chat template of this model adds to the tools, nil until an answer was counted, see `ToolRoom`.
    func overhead(_ model: String, on s: ModelServer? = nil) -> Int? { learned[sight(model, s)]?.overhead() }
    func counted(_ model: String, real: Int, est: Int, on s: ModelServer? = nil) { learned[sight(model, s), default: Learned()].counted(real: real, est: est) }
    func tooLong(_ model: String, _ e: ServerError, sent: Int) { learned[sight(model), default: Learned()].refused(named: e.window, sent: sent, known: listed(model, nil)?.window ?? 0) }
    /// The window each chat was last sent with, so that a change to a model with less room sums up first. Not kept: a chat that would not fit is found anyway.
    @ObservationIgnored var sentWith: [UUID: Int] = [:]

    /// The server has no list of models, so only a person knows their names. A list that has not come yet is nil.
    var unlisted: Bool { list.map { $0.models.isEmpty && !$0.roundhouse } ?? false }

    /// The model that does a job: the chosen one, else the usual one, else the first that the server lists for it. Empty when nobody has
    /// named one, because a made-up name can only fail. Chats are never moved without a word.
    func model(_ job: Job) -> String {
        let s = settings.of(job), list = states[s.url].list, chosen = settings.pick(job).model
        if job == .chat { return chat(at: s.url, list).model }
        // Nobody stands in for the model that a person wants to hear as well or chose for research.
        if job == .second || job == .research { return chosen }
        if job == .live {
            guard !chosen.isEmpty, let r = realtimeResolved(), r.resolved.gone.isEmpty else { return "" }
            return chosen
        }
        let there = list?.models(for: job).map(\.id) ?? [], offered = list?.offered(for: job).map(\.id) ?? []
        if !chosen.isEmpty, offered.isEmpty || there.isEmpty && list?.kinds == false || offered.contains(chosen) { return chosen }
        if there.contains(job.usual) { return job.usual }
        // Before the list has come, the usual names are those of a Roundhouse.
        if list == nil { return s.service == nil ? job.usual : "" }
        return there.first ?? ""
    }
    /// The model of the chats on a server with this list, and whether a person chose one that is not there any more. The usual name is a
    /// guess and nobody's choice: a server without it has its only chat model used, and with several a person has to say, because no name is
    /// better than another.
    func chat(at url: String, _ list: ModelList?) -> (model: String, gone: Bool) {
        let usual = Self.usualChat(url), there = list?.models(for: .chat).map(\.id) ?? []
        let chosen = settings.pick(.chat).model
        if settings.url == url, !chosen.isEmpty {
            // Only a person who typed it there has made the usual name a choice, see `kept`.
            return (chosen, list?.models.isEmpty == false && chosen != usual && !there.contains(chosen))
        }
        // The order of such a list says which one to begin with. Before it has come, the server is asked for it with the first message.
        if list?.ordered == true, let first = there.first { return (first, false) }
        if list == nil || there.contains(usual) { return (usual, false) }
        return (there.count == 1 ? there[0] : "", false)
    }
    nonisolated static func usualChat(_ url: String) -> String { Service.at(url)?.usualChat ?? Job.chat.usual }
    /// Whether a person has to name the chat model before a server at this address can be used.
    func asksChat(at url: String, _ found: Checked?) -> Bool {
        switch found {
        case .listed(let l): let now = chat(at: url, l); return !l.models.isEmpty && (now.model.isEmpty || now.gone)
        case .noList: return true
        default: return false
        }
    }
    var showsResearchModel: Bool {
        !model(.research).isEmpty || settings.servers.flatMap { s in options(.research, s).map { "\(s.id):\($0.id)" } }.count > 1
    }

    /// Server and model for research: the Research job when chosen and listed, else the chat model.
    func researchModel() -> (server: ModelServer, model: String, searches: Bool) {
        let chosen = settings.pick(.research).model
        if !chosen.isEmpty {
            let s = settings.of(.research), l = states[s.url].list
            let listed = l?.models(for: .research) ?? []
            if l == nil || l?.models.isEmpty == true || listed.contains(where: { $0.id == chosen }) {
                let m = l?.models.first { $0.id == chosen }
                return (s, chosen, m?.searches == true)
            }
        }
        let s = settings.of(.chat), mId = model(.chat), m = states[s.url].list?.models.first { $0.id == mId }
        return (s, mId, m?.searches == true)
    }

    /// Keeps what a person chose.
    func choose(_ job: Job, _ name: String, on s: ModelServer? = nil) {
        let s = s ?? settings.of(job)
        settings = settings.choosing(job, Self.kept(job, name, at: s.url, typed: Self.typed(name, states[s.url].list)) ?? "", on: s.id)
    }
    /// What is kept of a choice. The usual chat model is one only when somebody typed it, for a server that does not list it.
    nonisolated static func kept(_ job: Job, _ name: String, at url: String, typed: Bool) -> String? { name.isEmpty || job == .chat && name == usualChat(url) && !typed ? nil : name }
    static func typed(_ name: String, _ list: ModelList?) -> Bool { list.map { !$0.models(for: .chat).contains { $0.id == name } } ?? false }
    /// Said over a chat that has no model, or one that the server no longer lists.
    var chatModelGone: String? {
        if ready, model(.chat).isEmpty { return "Choose a chat model for \(serverName)." }
        if list?.closed(model(.chat)) == true { return "\(called(settings.of(.chat))) lets only its own app use \(model(.chat)). Choose another chat model." }
        guard chat(at: settings.url, list).gone else { return nil }
        return "\(called(settings.of(.chat))) does not list \(model(.chat))."
    }
    /// The voices to pick from: what the server lists, else what the list of models says about this one.
    var allVoices: [String] {
        let m = listed(model(.speak), settings.of(.speak))
        return voices.isEmpty || m?.speaks == true ? m?.voices ?? [] : voices
    }
    private var voices: [String] { states[settings.of(.speak).url].voices }
    var voice: String {
        let there = allVoices
        if there.contains(settings.voice) { return settings.voice }
        if let first = there.first { return first }
        // Nobody has said which names there are, and a made-up one would be refused. Without a name the server speaks with its own voice. One
        // that was chosen here stays. A service has many makers of voices, so there it may belong to another model.
        return settings.of(.speak).service == nil || wantsVoice ? settings.voice : ""
    }
    /// `voice` for words in `language`, unless the server says that it does not speak that and that another one does.
    func voice(_ now: String, for language: String?) -> String { Speech.speaking(now, allVoices, states[settings.of(.speak).url].tongues, language ?? "") }
    /// The speech models that refused a request without the name of a voice, so a person has to give one.
    private var nameless: Set<String> = [] { didSet { save(nameless, "nameless") } }
    var wantsVoice: Bool { nameless.contains(sight(model(.speak), settings.of(.speak))) }
    /// `voice` as it was when the reading began.
    func speakStream(_ text: String, voice: String) async throws -> SpeechStream {
        let model = model(.speak), s = settings.of(.speak), at = sight(model, s)
        do { return try await client(s).speechStream(text, model: model, voice: voice) } catch let e as ServerError where voice.isEmpty && Speech.lacksVoice(e, text) {
            nameless.insert(at)
            throw Speech.unnamed
        }
    }

    /// `voice` as it was when the reading began.
    func speak(_ text: String, voice: String) async throws -> Sound {
        let model = model(.speak), s = settings.of(.speak), at = sight(model, s)
        do { return try await client(s).speech(text, model: model, voice: voice) } catch let e as ServerError where voice.isEmpty && Speech.lacksVoice(e, text) {
            nameless.insert(at)
            throw Speech.unnamed
        }
    }

    // MARK: Search

    func searchLogin(_ k: SearchKind) -> (url: String, key: String) {
        k == .builtIn ? ("", "") : (settings.searchURLs[k.rawValue] ?? "", keychainKey(k))
    }
    private func keychainKey(_ k: SearchKind) -> String { if case .text(let s) = secrets.drawer(k.rawValue, .search) { s } else { "" } }
    /// The key of this service is there and does not open now.
    func keyShut(_ k: SearchKind) -> Bool { k != .builtIn && secrets.drawer(k.rawValue, .search) == .notNow }
    /// It cannot be used now, because its key or its sign-in does not open.
    func searchShut(_ k: SearchKind) -> Bool { keyShut(k) || k == .kagi && kagi.shut && searchLogin(k).key.isEmpty }
    func useSearch(_ p: SearchProvider) throws {
        // Blank says that nobody typed one, and the one that does not open now is kept.
        if p.key.isEmpty, keyShut(p.kind) { throw KeyShut() }
        try secrets.keep(p.key, for: p.kind.rawValue, in: .search)
        settings.searchURLs[p.kind.rawValue] = p.url.isEmpty ? nil : p.url
        settings.searchBy = p.kind.rawValue
        resetSearchStatus()
    }
    func removeSearch(_ k: SearchKind) {
        secrets.drop(k.rawValue, in: .search)
        settings.searchURLs[k.rawValue] = nil
        if settings.search == k { settings.searchBy = "" }
        resetSearchStatus()
    }
    func recordSearch(_ s: SearchStatusKind) {
        searchStatus = s
        if s == .ok || s == .keyRefused { searchLastStatus = s }
        searchCheckedAt = .now
    }
    func resetSearchStatus() {
        searchStatus = .ok; searchLastStatus = .ok; searchCheckedAt = nil; searchProblem = nil
    }
    /// Try again now clears every rest.
    func clearSearchRests() {
        settings.searchRests = [:]; settings.searchLast = [:]; searchProblem = nil; resetSearchStatus()
    }
    /// The searches of one answer.
    func searching(ephemeral: Bool = false) -> WebSearches {
        let k = settings.search, login = searchLogin(k)
        let trace = { [weak self] in self?.lastSearchTrace }
        let usualSearch: (String) async throws -> String = ephemeral && !customSearch ? { [weak self] q in
            guard let self else { return "" }
            let out = await self.runSearch(q, ephemeral: true)
            if let p = out.problem { self.searchProblem = p; self.recordSearch(.failed); return "The web search does not answer right now. \(Web.stillReads)" }
            self.searchProblem = nil
            self.recordSearch(.ok)
            let f = WebFound(hits: out.hits, wikipedia: out.wikipedia)
            return (f.wikipedia ? "\(Web.refusedNote), so only Wikipedia was searched. If these results answer the question, answer from them. If not: \(Web.stillReads)\n" : "") + Web.list(f.hits)
        } : search
        let usualFind: (String) async throws -> WebFound = ephemeral && !customFind ? { [weak self] q in
            guard let self else { throw SearchRefused() }
            let out = await self.runSearch(q, ephemeral: true)
            if let p = out.problem { self.searchProblem = p; throw SearchRefused(problem: p) }
            self.searchProblem = nil
            return WebFound(hits: out.hits, wikipedia: out.wikipedia)
        } : find
        guard k != .builtIn else { return WebSearches(k.label, chosen: nil, usual: usualSearch, find: usualFind, readTrace: trace) }
        let kagiBearer: (@MainActor @Sendable () -> Bearer?)? = k == .kagi ? { @MainActor @Sendable [weak self] in self?.kagi.bearerIfSignedIn() } : nil
        let service = SearchProvider(k, url: login.url, key: login.key, kagiBearer: kagiBearer, shut: keyShut(k), ephemeral: ephemeral)
        return WebSearches(k.label, chosen: { try await service.hits($0, language: self.settings.language) }, usual: usualSearch, find: usualFind, readTrace: trace, allowFree: { [weak self] in self?.settings.searchFreeFallback ?? true }) { [weak self] s in
            Task { @MainActor in self?.recordSearch(s) }
        }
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
    var notAnswering: String { notAnswering(settings.of(.chat)) }
    func told(_ e: Error, _ unknown: String) -> String { (e as? ServerError) == .unreachable ? notAnswering : e.told(unknown) }

    /// A program on one's own computer loads a model when it is needed, and only then decides how long a chat may be. So the model a message
    /// is about to use is loaded first, and the turn is planned with the window it got. `say` hears what is being waited for. A server of any
    /// other kind is not asked anything.
    func startModel(_ model: String, on s: ModelServer? = nil, _ say: (String?) -> Void) async throws {
        let s = s ?? settings.of(.chat), at = s.url
        guard let p = states[at].list?.program else { return }
        let server = client(s)
        // A computer that sleeps must not look like a slow one, and a request to a model may take minutes. So this short question goes first.
        // When the program does not say, the message itself will find out what is wrong.
        let said: [String: Int]?
        do { said = try await server.running(p, within: patience) } catch { if error is ServerError { states.set(at, link: .down) }; throw error }
        guard var now = said else { return }
        if now[model] == nil {
            say(HomeWords.starting)
            defer { say(nil) }
            try await server.start(p, model)
            guard let then = (try? await server.running(p, within: 10)) ?? nil else { return }
            now = then
        }
        if let new = states[at].list?.running(now) { states.set(at, list: new) }
    }
    /// The program on one's own computer that runs `model` of the chat server, so that the model can be started early. Nil for any other server,
    /// and for a model that a program only passes on to a service.
    func program(of model: String) -> HomeProgram? {
        guard let list = list, let p = list.program, !list.models.contains(where: { $0.id == model && $0.remote == true }) else { return nil }
        return p
    }
    /// What answers a chat: the server, with a question before it where a long chat would be cut in silence.
    func chatBackend(of chat: String, on s: ModelServer? = nil) -> ChatBackend {
        let s = s ?? settings.of(.chat), at = sight(chat, s), list = states[s.url].list, server = client(s)
        func timed(_ b: ChatBackend) -> ChatBackend { ReadSpeed.Timed(backend: b) { [weak self] in self?.learned[at, default: Learned()].read($0) } }
        guard list?.program == .ollama, let m = list?.models.first(where: { $0.id == chat }), m.window > 0, m.vision != true else { return timed(server) }
        return timed(OllamaChat(server: server, window: m.window))
    }
}
