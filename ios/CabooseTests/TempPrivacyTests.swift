import Foundation
import SwiftData
import Testing
@testable import Caboose

/// Tests for #479 (temporary chat switches/state/tool gating/Private mode),
/// #483 (provider facts, reader fallbacks, ephemeral headers), and #484 (memory summary/reset).
@MainActor struct TempPrivacyTests {
    private func makeApp(url: String = "http://127.0.0.1:9") throws -> (AppModel, UserDefaults) {
        let defaults = UserDefaults(suiteName: "temp-privacy-\(UUID().uuidString)")!
        let app = AppModel(store: try tempStore(), defaults: defaults, secrets: Secrets(saved: false))
        try app.connect(url: url, key: "", list: ModelList.parse(Data(StandIn.models.utf8), url: url), chatModel: "auto")
        return (app, defaults)
    }

    @Test func defaultsMatchOwnerDecisionsAndDecodeOldSettings() throws {
        let s = Settings()
        #expect(s.tempWebSearch == true)
        #expect(s.privateMode == false)
        #expect(s.defaultRedactNewChats == false)

        let decoded = try JSONDecoder().decode(Settings.self, from: Data(#"{"servers":[]}"#.utf8))
        #expect(decoded.tempWebSearch == true)
        #expect(decoded.privateMode == false)
        #expect(decoded.defaultRedactNewChats == false)

        let t = TempPrivacyState.defaults(webSearch: s.tempWebSearch)
        #expect(t.webSearch == true)
        #expect(t.pageReading == false)
        #expect(t.researchAndTools == false)
        #expect(t.localOnly == false)
        #expect(t.redactText == true)
        #expect(t.readerFallbacks == false)
    }

    @Test func webSearchRemembersLastChoiceAcrossTempChats() throws {
        let (app, _) = try makeApp()
        let first = ChatModel(app, store: try Store.temporary())
        #expect(first.tempPrivacy.webSearch == true)
        first.setTempWebSearch(false)
        #expect(app.settings.tempWebSearch == false)
        #expect(first.tempPrivacy.webSearch == false)

        let second = ChatModel(app, store: try Store.temporary())
        #expect(second.tempPrivacy.webSearch == false)
        second.setTempWebSearch(true)
        #expect(app.settings.tempWebSearch == true)
        first.close()
        second.close()
    }

    @Test func statusLineReflectsSwitchesAndProvider() {
        let on = TempPrivacyState.defaults(webSearch: true)
        #expect(on.statusLine() == "No save · Web on · Readers off · Tools off · Redact on")
        #expect(on.statusLine(searchProviderLabel: "SearXNG") == "No save · Web on (SearXNG) · Readers off · Tools off · Redact on")

        let off = TempPrivacyState(webSearch: false, pageReading: false, researchAndTools: false, localOnly: false, redactText: true, readerFallbacks: false)
        #expect(off.statusLine() == "No save · Web off · Tools off · Redact on")

        let reading = TempPrivacyState(webSearch: true, pageReading: true, researchAndTools: false, localOnly: false, redactText: false, readerFallbacks: false)
        #expect(reading.statusLine(searchProviderLabel: "SearXNG") == "No save · Web on (SearXNG) · Readers off · Pages on · Tools off · Redact off")

        let local = TempPrivacyState(webSearch: true, pageReading: true, researchAndTools: true, localOnly: true, redactText: true, readerFallbacks: true)
        #expect(local.statusLine(localModelAvailable: true) == "No save · Local only · Redact on")
        #expect(local.statusLine(localModelAvailable: false) == "No save · Web on · Pages on · Tools on · Redact on")
    }

    @Test func tailNoteDescribesDisabledSwitchesAndPlaceholderRule() {
        let defaults = TempPrivacyState.defaults(webSearch: true)
        let note = defaults.tailNote(localModelAvailable: false)
        #expect(note.contains("Page reading is off"))
        #expect(note.contains("Research and external tools are off"))
        #expect(!note.contains("Web search is off"))
        #expect(note.contains("[NAME_1]"))

        let local = TempPrivacyState(webSearch: true, pageReading: true, researchAndTools: true, localOnly: true, redactText: false)
        let localNote = local.tailNote(localModelAvailable: true)
        #expect(localNote.contains("Local-only mode is on"))
        #expect(!localNote.contains("[NAME_1]"))

        let open = TempPrivacyState(webSearch: true, pageReading: true, researchAndTools: true, localOnly: false, redactText: false, readerFallbacks: true)
        #expect(open.tailNote(localModelAvailable: false).isEmpty)
    }

    @Test func localOnlyClampsWhenAvailableAndStaysOffWithoutModel() throws {
        let (app, _) = try makeApp()
        let chat = ChatModel(app, store: try Store.temporary())
        defer { chat.close() }

        app.onDeviceModelAvailable = { false }
        chat.setTempLocalOnly(true)
        #expect(chat.effectiveTempPrivacy.localOnly == false)

        app.onDeviceModelAvailable = { true }
        chat.setTempPageReading(true)
        chat.setTempResearchAndTools(true)
        chat.setTempLocalOnly(true)
        let eff = chat.effectiveTempPrivacy
        #expect(eff.localOnly == true)
        #expect(eff.webSearch == false)
        #expect(eff.pageReading == false)
        #expect(eff.researchAndTools == false)
        #expect(eff.readerFallbacks == false)
        #expect(eff.allowTownHint(localModelAvailable: true) == false)
        #expect(!TempPrivacyRules.permitsRemoteRequest(state: chat.tempPrivacy, localModelAvailable: true, isOnDevice: false))
        #expect(TempPrivacyRules.permitsRemoteRequest(state: chat.tempPrivacy, localModelAvailable: true, isOnDevice: true))
    }

    @Test func toolGatingHonorsSwitchesAndAlwaysClosesMemoryAndServices() async throws {
        #expect(TempPrivacyRules.alwaysClosedTools.contains(SkillTool.name))

        let caps = Caps(tools: true)
        let defaults = TempPrivacyState.defaults(webSearch: true)
        let names = Tools.offered(caps, { _ in .auto }, mail: MailTools.names, temporary: true, privacy: defaults, localModelAvailable: false).map(\.name)
        #expect(names.contains("web_search"))
        #expect(!names.contains(WebPages.name))
        #expect(!names.contains(Research.name))
        #expect(!names.contains("memory_save"))
        #expect(!names.contains("memory_search"))
        #expect(!names.contains(PastChats.name))
        #expect(!names.contains(SkillTool.name))
        #expect(!names.contains(MailTools.search))
        #expect(!names.contains(MailTools.folder))
        #expect(!names.contains(NotForMeTool.name))
        #expect(!names.contains(NearTool.name))
        #expect(!names.contains("browser_open"))
        #expect(!names.contains("calendar_read"))
        #expect(!names.contains("location_read"))
        #expect(!names.contains("delegate"))
        #expect(names.contains(DocRead.name))
        #expect(names.contains(Cards.name))

        let webOff = TempPrivacyState(webSearch: false, pageReading: false, researchAndTools: false)
        let webOffNames = Tools.offered(caps, { _ in .auto }, temporary: true, privacy: webOff).map(\.name)
        #expect(!webOffNames.contains("web_search"))
        #expect(!webOffNames.contains(WebPages.name))

        let readingOn = TempPrivacyState(webSearch: true, pageReading: true, researchAndTools: false)
        let readingNames = Tools.offered(caps, { _ in .auto }, temporary: true, privacy: readingOn).map(\.name)
        #expect(readingNames.contains("web_search"))
        #expect(readingNames.contains(WebPages.name))
        #expect(!readingNames.contains("browser_open"))

        let toolsOn = TempPrivacyState(webSearch: true, pageReading: true, researchAndTools: true)
        let toolsOnNames = Tools.offered(caps, { _ in .auto }, mail: MailTools.names, temporary: true, privacy: toolsOn).map(\.name)
        #expect(toolsOnNames.contains("browser_open"))
        #expect(toolsOnNames.contains("calendar_read"))
        #expect(!toolsOnNames.contains("memory_save"))
        #expect(!toolsOnNames.contains(Research.name))
        #expect(!toolsOnNames.contains(SkillTool.name))
        #expect(!toolsOnNames.contains(MailTools.search))

        let localOn = TempPrivacyState(webSearch: true, pageReading: true, researchAndTools: true, localOnly: true)
        let localNames = Tools.offered(caps, { _ in .auto }, temporary: true, privacy: localOn, localModelAvailable: true).map(\.name)
        #expect(!localNames.contains("web_search"))
        #expect(!localNames.contains(WebPages.name))
        #expect(!localNames.contains("browser_open"))
        #expect(localNames.contains(DocRead.name))

        let expectedOrder = Tools.all.map(\.name).filter { names.contains($0) }
        #expect(names == expectedOrder)
    }

    @Test func privateModeSetsOrdinaryDefaultsWithoutTouchingTempChoice() throws {
        let (app, _) = try makeApp()
        let savedChat = Chat(title: "Earlier", system: "sys")
        app.store.context.insert(savedChat)
        try app.store.context.save()
        let ordinary = ChatModel(app)
        #expect(ordinary.isEphemeral == false)
        app.settings.tempWebSearch = true
        app.settings.aboutCount = true
        app.settings.mem.on = true
        app.settings.mem.sync = true
        app.settings.mem.card = true
        app.settings.suggestionsOn = true
        app.settings.resolveMerchantsAutomatically = true
        app.settings.levels[PastChats.name] = .auto
        app.settings.searchFreeFallback = true

        let res = app.applyPrivateMode()
        #expect(res.applied == true)
        #expect(app.settings.privateMode == true)
        #expect(app.settings.privateBrowser == true)
        #expect(app.settings.aboutOff == true)
        #expect(app.settings.aboutCount == false)
        #expect(app.settings.mem.on == false)
        #expect(app.settings.mem.sync == false)
        #expect(app.settings.mem.card == false)
        #expect(app.settings.suggestionsOn == false)
        #expect(app.settings.resolveMerchantsAutomatically == false)
        #expect(app.settings.levels[PastChats.name] == .off)
        #expect(app.settings.searchFreeFallback == false)
        #expect(app.settings.defaultRedactNewChats == true)
        #expect(app.settings.tempWebSearch == true)
        #expect(ordinary.isEphemeral == false)

        let reopened = ChatModel(app, chat: savedChat)
        #expect(reopened.isEphemeral == false)

        let newOrdinary = ChatModel(app)
        #expect(newOrdinary.isEphemeral == true)
        #expect(newOrdinary.tempPrivacy.redactText == true)
        newOrdinary.setTempRedactText(false)
        #expect(newOrdinary.tempPrivacy.redactText == false)
        #expect(app.settings.defaultRedactNewChats == true)
    }

    @Test func networkPrivacyCardAndLocalHostChecks() throws {
        let searx = SearchPrivacyFact.fact(for: .searxng)
        #expect(searx.recommended == true)
        #expect(SearchPrivacyFact.recommendedChoices.first?.kind == .searxng)

        let tavily = SearchPrivacyFact.fact(for: .tavily)
        #expect(tavily.training == .mayTrain)
        #expect(tavily.termsVerified == false)

        #expect(ServerPrivacyFact.isLocalHost("127.0.0.1") == true)
        #expect(ServerPrivacyFact.isLocalHost("192.168.1.20") == true)
        #expect(ServerPrivacyFact.isLocalHost("home.local") == true)
        #expect(ServerPrivacyFact.isLocalHost("api.openai.com") == false)

        let card = NetworkPrivacyCard.build(
            webSearchOn: true,
            searchKind: .searxng,
            server: ModelServer(url: "https://gateway.example", name: "home-gateway"),
            roundhouse: true,
            readerFallbacksOn: false,
            ephemeralHeadersEnabled: true
        )
        #expect(card.readersSummary == "Free page readers: Off.")
        #expect(card.proxy.configured == false)
        #expect(card.proxy.ipNote.contains("visible without a proxy"))
        #expect(card.recommendedSearch.kind == .searxng)

        let (app, _) = try makeApp()
        app.onDeviceModelAvailable = { true }
        let localCard = app.networkPrivacyCard(for: TempPrivacyState(localOnly: true))
        #expect(localCard.ephemeralHeadersEnabled == false)
        let remoteCard = app.networkPrivacyCard(for: TempPrivacyState(localOnly: false))
        #expect(remoteCard.ephemeralHeadersEnabled == true)
    }

    @Test func ephemeralHeadersAppliedOnlyWhenRequested() async throws {
        let plain = try SearchProvider(.searxng, url: "https://search.example").request("Café Müller")
        #expect(plain.value(forHTTPHeaderField: EphemeralHeaders.dnt) == nil)
        #expect(plain.value(forHTTPHeaderField: EphemeralHeaders.cacheControl) == nil)

        let eph = try SearchProvider(.searxng, url: "https://search.example", ephemeral: true).request("Café Müller")
        #expect(eph.value(forHTTPHeaderField: EphemeralHeaders.dnt) == "1")
        #expect(eph.value(forHTTPHeaderField: EphemeralHeaders.gpc) == "1")
        #expect(eph.value(forHTTPHeaderField: EphemeralHeaders.cacheControl) == "no-store")
        #expect(eph.value(forHTTPHeaderField: EphemeralHeaders.pragma) == "no-cache")

        let duckPlain = Web.duckRequest("Straße 東京", where: SearchWhere(country: "DE", language: "de"))
        #expect(duckPlain.value(forHTTPHeaderField: EphemeralHeaders.dnt) == nil)
        let duckEph = Web.duckRequest("Straße 東京", where: SearchWhere(country: "DE", language: "de"), ephemeral: true)
        #expect(duckEph.value(forHTTPHeaderField: EphemeralHeaders.dnt) == "1")

        let s = try StandIn(.words("ok"), .words("ok"), .words("ok"))
        let rhServer = Server(url: s.url, key: "", roundhouse: true)
        for try await _ in rhServer.chat(ChatRequest(model: "auto", messages: [Prompt.message(.user, "hi")], session: "s1", maxOut: 8, ephemeral: false)) {}
        for try await _ in rhServer.chat(ChatRequest(model: "auto", messages: [Prompt.message(.user, "hi")], session: "s2", maxOut: 8, ephemeral: true)) {}
        let plainServer = Server(url: s.url, key: "", roundhouse: false)
        for try await _ in plainServer.chat(ChatRequest(model: "auto", messages: [Prompt.message(.user, "hi")], session: "s3", maxOut: 8, ephemeral: true)) {}
        #expect(s.chats[0].headers["dnt"] == nil)
        #expect(s.chats[0].headers["x-roundhouse-ephemeral"] == nil)
        #expect(s.chats[1].headers["dnt"] == "1")
        #expect(s.chats[1].headers["sec-gpc"] == "1")
        #expect(s.chats[1].headers["cache-control"] == "no-store")
        #expect(s.chats[1].headers["x-roundhouse-ephemeral"] == "1")
        #expect(s.chats[2].headers["dnt"] == "1")
        #expect(s.chats[2].headers["x-roundhouse-ephemeral"] == nil)
    }

    @Test func pageReadingSkipsThirdPartyReadersWhenFallbacksOff() async throws {
        final class FakeHost: PageReadingHost {
            let settings = Settings()
            let kagiOn: Bool
            var kagiCalls = 0
            var freeCalls = 0
            init(kagiOn: Bool = true) { self.kagiOn = kagiOn }
            func look(_ model: String, _ system: String, _ user: String, _ jpeg: Data) async throws -> String { "" }
            func image(_ url: String) async -> Data? { nil }
            func kagiSignedIn() -> Bool { kagiOn }
            func kagiRead(_ url: String) async -> String? { kagiCalls += 1; return "# Kagi\n\nBody text from Kagi reader." }
            func freeRead(_ kind: SearchKind, _ url: String) async throws -> String? { freeCalls += 1; return "# Free\n\nBody text from free reader." }
            func phone(_ url: String) async throws -> Web.Page { throw PageAnswered(status: 403, page: nil) }
            func browser(_ url: String) async throws -> BrowserOutcome { .nothing(why: "") }
            func isPublic(_ url: String) -> Bool { true }
        }

        let blockedHost = FakeHost()
        await #expect(throws: PageUnread.self) {
            _ = try await PageReading.read("https://news.example/article", blockedHost, allowReaderFallbacks: false, ephemeral: true)
        }
        #expect(blockedHost.kagiCalls == 0)
        #expect(blockedHost.freeCalls == 0)

        let allowedHost = FakeHost()
        let page = try await PageReading.read("https://news.example/article", allowedHost, allowReaderFallbacks: true)
        #expect(page.readBy == PageReading.KagiExtract.label)
        #expect(allowedHost.kagiCalls == 1)

        let freeHost = FakeHost(kagiOn: false)
        let freePage = try await PageReading.read("https://news.example/article", freeHost, allowReaderFallbacks: true, ephemeral: true)
        #expect(freePage.readBy == SearchKind.parallel.label)
        #expect(freeHost.freeCalls == 1)
    }

    @Test func memorySummaryAndResetClearOnlyAboutMeAndKeepChats() throws {
        let (app, _) = try makeApp()
        let chat = Chat(title: "Saved chat", system: "sys")
        app.store.context.insert(chat)
        let m1 = Memory(text: "Drinks green tea", learned: false)
        let m2 = Memory(text: "Avoids peanuts", learned: true)
        m2.never = true
        let m3 = Memory(text: "Prefers aisle seats", learned: true)
        m3.chat = chat.id
        app.store.context.insert(m1)
        app.store.context.insert(m2)
        app.store.context.insert(m3)
        app.store.context.insert(Meaning(Subject(kind: .memory, id: m1.id), model: "emb", mark: "h", vector: Data([0, 0, 0, 0])))
        app.settings.aboutOff = false
        app.settings.aboutCount = true
        app.settings.aboutGone = ["k": 123]
        app.settings.mem.on = true
        app.settings.mem.url = "https://mem.example"
        try app.store.context.save()

        let tempStore = try Store.temporary()
        let tempChat = Chat(title: "Temp", system: "sys")
        tempStore.context.insert(tempChat)
        try tempStore.context.save()

        let before = app.memorySummary()
        #expect(before.aboutMeOn == true)
        #expect(before.aboutMeCount == 2)
        #expect(before.totalAboutMeCount == 3)
        #expect(before.nowledgeMemOn == true)
        #expect(before.providerLimitLine.contains("AI provider"))

        let result = app.resetMemory()
        #expect(result.deletedFacts == 3)
        #expect(result.aboutMeNowOff == true)
        #expect(result.chatsUntouched == true)
        #expect(result.nowledgeMemUntouched == true)
        #expect(result.temporaryChatsUntouched == true)
        #expect(result.summary.aboutMeOn == false)
        #expect(result.summary.aboutMeLabel == "Nothing")
        #expect(result.summary.aboutMeCount == 0)
        #expect(result.summary.totalAboutMeCount == 0)
        #expect(app.settings.aboutOff == true)
        #expect(app.settings.aboutCount == false)
        #expect(app.settings.aboutGone.isEmpty)
        #expect(chat.forgot == true)
        #expect(app.settings.mem.active == true)
        #expect(((try? app.store.context.fetchCount(FetchDescriptor<Memory>())) ?? -1) == 0)
        #expect(((try? app.store.context.fetchCount(FetchDescriptor<Chat>())) ?? 0) == 1)
        #expect(((try? tempStore.context.fetchCount(FetchDescriptor<Chat>())) ?? 0) == 1)
        tempStore.discard()
    }
}
