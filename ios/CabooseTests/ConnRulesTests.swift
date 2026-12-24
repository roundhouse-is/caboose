import Foundation
import Testing
@testable import Caboose

private struct VectorsDoc: Decodable {
    struct StateCase: Decodable {
        struct Input: Decodable {
            let name: String?
            let link: String?
            let lastLink: String?
            let modelCount: Int?
            let hasList: Bool?
            let needsKey: Bool?
            let oauth: Bool?
            let network: Bool?
            let asks: Bool?
            let checkedAt: String?
            let searchKind: String?
            let hasKey: Bool?
            let status: String?
            let lastStatus: String?
            let hasUrl: Bool?
            let memOn: Bool?
            let space: String?
            let address: String?
            let state: String?
            let lastState: String?
            let fault: String?
            let detail: String?
            let toolCount: Int?
            let granted: Bool?
            let asked: Bool?
            let canAsk: Bool?
            let switchOff: Bool?
            let allowedLine: String?
            let notAskedLine: String?
            let refusedLine: String?
        }
        struct Expect: Decodable {
            let state: String
            let tag: String
            let name: String
            let line: String?
            let lineContains: String?
            let action: String?
            let checking: Bool?
            let monoName: Bool?
        }
        let id: String
        let kind: String
        let input: Input
        let expect: Expect
    }
    struct GroupOrderCase: Decodable {
        struct Expect: Decodable {
            let groups: [String]
            let servicesDisabledNote: Bool
        }
        let id: String
        let platform: String
        let listLoaded: Bool
        let canUseTools: Bool
        let expect: Expect
    }
    struct HeadingCase: Decodable {
        struct Expect: Decodable {
            let needsYou: Int
            let heading: String
        }
        let id: String
        let states: [String]
        let expect: Expect
    }
    struct OfferCase: Decodable {
        struct Expect: Decodable {
            let shown: Bool
            let line: String?
            let button: String?
            let declineButton: String?
        }
        let id: String
        let kind: String
        let nowMs: Int64
        let ledger: SuggestionLedger
        let suggestionsEnabled: Bool
        let isNewest: Bool
        let hasCompletedFirstAnswer: Bool
        let temporary: Bool
        let canUseTools: Bool
        let alreadyConnected: Bool
        let answering: Bool
        let approvalWaiting: Bool
        let researchRunning: Bool
        let runGoing: Bool
        let composerTextNotEmpty: Bool
        let composerFocused: Bool
        let chatId: String
        let currentMessageId: String
        let triggered: Bool
        let expect: Expect
    }
    let stateCases: [StateCase]
    let groupOrderCases: [GroupOrderCase]
    let headingCases: [HeadingCase]
    let offerCases: [OfferCase]
}

private func parseLink(_ raw: String?) -> AppModel.Link {
    switch raw {
    case "checking": .checking
    case "ok": .ok
    case "down": .down
    case "refused": .refused
    default: .unknown
    }
}

private func parseSearchKind(_ raw: String?) -> SearchKind {
    switch raw {
    case "kagi": .kagi
    case "tavily": .tavily
    case "staan": .staan
    case "searxng": .searxng
    default: .builtIn
    }
}

private func parseSearchStatus(_ raw: String?) -> SearchStatusKind {
    switch raw {
    case "checking": .checking
    case "key_refused": .keyRefused
    case "failed": .failed
    default: .ok
    }
}

private func parseMemStatus(_ raw: String?) -> Mem.Status {
    switch raw {
    case "checking": .checking
    case "connected": .connected
    case "unreachable": .unreachable
    case "key_refused": .refused
    default: .unknown
    }
}

private func parseMailState(_ raw: String?) -> ConnMailInputState {
    switch raw {
    case "disabled": .disabled
    case "checking": .checking
    case "needs_signin": .needsSignIn
    case "password_refused": .failed(.passwordRefused)
    case "offline": .offline
    case "slow": .slow
    case "failed": .failed(.other)
    default: .connected
    }
}

private func parseServiceState(_ raw: String?) -> ConnServiceInputState {
    switch raw {
    case "off": .disabled
    case "checking": .discovering
    case "sign_in": .needsSignIn
    case "partial": .degraded
    case "fault": .failed
    case "added": .added
    default: .connected
    }
}

private func parseConnState(_ raw: String) -> ConnState {
    switch raw {
    case "on": .on
    case "off": .off
    case "needs_you": .needsYou
    case "not_working": .notWorking
    default: .setUp
    }
}

private func loadVectors() throws -> VectorsDoc {
    let json = try vectors("connections")
    return try JSONDecoder().decode(VectorsDoc.self, from: Data(json.encoded.utf8))
}

struct ConnRulesTests {
    @Test func stateCasesMatchSharedVectors() throws {
        let doc = try loadVectors()
        #expect(!doc.stateCases.isEmpty)
        for c in doc.stateCases {
            let inp = c.input
            let row: ConnRow
            switch c.kind {
            case "server":
                row = ConnRules.serverRow(
                    id: c.id,
                    name: inp.name ?? "",
                    link: parseLink(inp.link),
                    lastLink: parseLink(inp.lastLink ?? inp.link),
                    modelCount: inp.modelCount ?? 0,
                    hasList: inp.hasList ?? true,
                    needsKey: inp.needsKey ?? false,
                    oauth: inp.oauth ?? false,
                    network: inp.network ?? true,
                    checkedAtText: inp.checkedAt ?? ""
                )
            case "web_search":
                row = ConnRules.searchRow(
                    kind: parseSearchKind(inp.searchKind),
                    hasKey: inp.hasKey ?? false,
                    status: parseSearchStatus(inp.status),
                    lastStatus: parseSearchStatus(inp.lastStatus ?? inp.status),
                    network: inp.network ?? true,
                    checkedAtText: inp.checkedAt ?? ""
                )
            case "memory":
                row = ConnRules.memoryRow(
                    hasUrl: inp.hasUrl ?? false,
                    memOn: inp.memOn ?? false,
                    status: parseMemStatus(inp.status),
                    lastStatus: parseMemStatus(inp.lastStatus ?? inp.status),
                    spaceName: inp.space ?? "",
                    network: inp.network ?? true,
                    checkedAtText: inp.checkedAt ?? ""
                )
            case "mail_empty":
                row = ConnRules.mailEmptyRow()
            case "mail":
                row = ConnRules.mailRow(
                    id: c.id,
                    address: inp.address ?? "",
                    state: parseMailState(inp.state),
                    lastState: parseMailState(inp.lastState),
                    detail: inp.detail ?? "",
                    network: inp.network ?? true,
                    checkedAtText: inp.checkedAt ?? "",
                    asks: inp.asks ?? false
                )
            case "service":
                row = ConnRules.serviceRow(
                    id: c.id,
                    name: inp.name ?? "",
                    state: parseServiceState(inp.state),
                    lastState: parseServiceState(inp.lastState ?? inp.state),
                    detail: inp.detail ?? "",
                    toolCount: inp.toolCount,
                    network: inp.network ?? true,
                    checkedAtText: inp.checkedAt ?? ""
                )
            case "phone":
                row = ConnRules.phonePermissionRow(
                    id: c.id,
                    name: inp.name ?? "",
                    granted: inp.granted ?? false,
                    askedBefore: inp.asked ?? false,
                    canAskAgain: inp.canAsk ?? true,
                    switchOff: inp.switchOff ?? false,
                    allowedLine: inp.allowedLine ?? "",
                    notAskedLine: inp.notAskedLine ?? "",
                    refusedLine: inp.refusedLine ?? ""
                )
            default:
                Issue.record("Unknown kind \(c.kind)")
                continue
            }

            let exp = c.expect
            #expect(row.state.rawValue == exp.state, "[\(c.id)] state")
            #expect(row.tag == exp.tag, "[\(c.id)] tag")
            #expect(row.name == exp.name, "[\(c.id)] name")
            if let line = exp.line { #expect(row.line == line, "[\(c.id)] line") }
            if let sub = exp.lineContains { #expect(row.line.contains(sub), "[\(c.id)] lineContains '\(sub)' in '\(row.line)'") }
            if let act = exp.action { #expect(row.action == act, "[\(c.id)] action") }
            if let chk = exp.checking { #expect(row.checking == chk, "[\(c.id)] checking") }
            if let mono = exp.monoName { #expect(row.monoName == mono, "[\(c.id)] monoName") }
        }
    }

    @Test func groupOrderAndVisibilityMatchSharedVectors() throws {
        let doc = try loadVectors()
        for c in doc.groupOrderCases {
            let actual = ConnRules.visibleGroups(platform: c.platform, listLoaded: c.listLoaded, canUseTools: c.canUseTools).map(\.rawValue)
            #expect(actual == c.expect.groups, "[\(c.id)] groups")
            #expect((ConnRules.servicesDisabledNote(listLoaded: c.listLoaded, canUseTools: c.canUseTools) != nil) == c.expect.servicesDisabledNote, "[\(c.id)] note")
        }
    }

    @Test func headingCountsOnlyNeedsYou() throws {
        let doc = try loadVectors()
        for c in doc.headingCases {
            let rows = c.states.enumerated().map { idx, st in
                ConnRow(id: "r\(idx)", group: .webSearch, name: "Row \(idx)", line: "", state: parseConnState(st))
            }
            let needs = ConnRules.needsYouCount(rows)
            #expect(needs == c.expect.needsYou, "[\(c.id)] needsYou")
            #expect(ConnRules.heading(needsYou: needs) == c.expect.heading, "[\(c.id)] heading")
        }
    }

    @Test func chatOfferRulesMatchSharedVectors() throws {
        let doc = try loadVectors()
        let utc = TimeZone(identifier: "UTC")!
        for c in doc.offerCases {
            let kind: OfferKind = c.kind == "mail" ? .mail : .search
            let offer = ConnOffers.eligible(
                kind: kind,
                ledger: c.ledger,
                context: SuggestionContext(
                    suggestionsEnabled: c.suggestionsEnabled,
                    relevant: c.triggered,
                    alreadySetUp: c.alreadyConnected,
                    canWork: c.canUseTools,
                    isNewestAnswer: c.isNewest,
                    hasCompletedFirstAnswer: c.hasCompletedFirstAnswer,
                    temporary: c.temporary,
                    surface: .chat,
                    answering: c.answering,
                    approvalWaiting: c.approvalWaiting,
                    researchRunning: c.researchRunning,
                    runGoing: c.runGoing,
                    composerTextNotEmpty: c.composerTextNotEmpty,
                    composerFocused: c.composerFocused,
                    chatId: c.chatId,
                    messageId: c.currentMessageId
                ),
                nowMs: c.nowMs,
                timeZone: utc
            )
            #expect((offer != nil) == c.expect.shown, "[\(c.id)] shown")
            if let line = c.expect.line { #expect(offer?.line == line, "[\(c.id)] line") }
            if let btn = c.expect.button { #expect(offer?.button == btn, "[\(c.id)] button") }
            if let dec = c.expect.declineButton { #expect(offer?.declineButton == dec, "[\(c.id)] declineButton") }
        }
    }

    @Test func searchOfferTriggersOnlyOnWikipediaFallbackAndFactLineStays() {
        let wiki = [Step(id: "1", tool: "web_search", arguments: "{}", state: .done, result: "\(Web.refusedNote), so only Wikipedia was searched.")]
        let ok = [Step(id: "2", tool: "web_search", arguments: "{}", state: .done, result: "1. Example — Normal web result")]
        let running = [Step(id: "3", tool: "web_search", arguments: "{}", state: .running, result: Web.refusedNote)]
        #expect(ConnOffers.searchTriggered(wiki))
        #expect(!ConnOffers.searchTriggered(ok))
        #expect(!ConnOffers.searchTriggered(running))
        #expect(ConnOffers.searchFactLine(wiki, offerShown: false) == ConnOffers.copy(.search).line)
        #expect(ConnOffers.searchFactLine(wiki, offerShown: true) == nil)
        #expect(ConnOffers.searchFactLine(ok, offerShown: false) == nil)
    }

    @Test func missingMailQuestionAndNoKeywordFallback() {
        let qsNoMail = Sensor.questions([(name: "web_search", about: "Search")], checkMissingMail: false)
        let qsWithMail = Sensor.questions([(name: "web_search", about: "Search")], checkMissingMail: true)
        #expect(!qsNoMail.contains { $0.name == Sensor.missingMail })
        #expect(qsWithMail.contains { $0.name == Sensor.missingMail })

        // Missing or low decider score never triggers even when prompt text mentions email.
        let low = Scored.of(.obj(("needs_tools", .obj(("noul", .of(0.9)))), (Sensor.missingMail, .obj(("noul", .of(0.79))))))
        #expect(!Sensor.wantsMailOffer(low))
        #expect(!Sensor.wantsMailOffer(.missing))
        #expect(!Sensor.wantsMailOffer(.silent))

        let high = Scored.of(.obj(("needs_tools", .obj(("noul", .of(0.9)))), (Sensor.missingMail, .obj(("noul", .of(0.80))))))
        #expect(Sensor.wantsMailOffer(high))

        let lowNeeds = Scored.of(.obj(("needs_tools", .obj(("noul", .of(0.05)))), (Sensor.missingMail, .obj(("noul", .of(0.95))))))
        #expect(!Sensor.wantsMailOffer(lowNeeds))
    }

    @Test func promptPrefixAndToolBlockStayByteStableForOffers() {
        let prompt1 = Prompt.system(tier: .full, temporary: false, roundhouse: true, language: "", instructions: "", memories: [], now: Date(timeIntervalSince1970: 1_700_000_000))
        let prompt2 = Prompt.system(tier: .full, temporary: false, roundhouse: true, language: "", instructions: "", memories: [], now: Date(timeIntervalSince1970: 1_700_000_000))
        #expect(prompt1 == prompt2)

        // Adding missing:mail to Sensor questions never alters Tools.all or ToolKit selection.
        let kitBefore = ToolKit.of(Tools.all, Budget.of(window: 32_768), extra: [])
        _ = Sensor.questions(kitBefore.missing.map { ($0.name, $0.description) }, checkMissingMail: true)
        let kitAfter = ToolKit.of(Tools.all, Budget.of(window: 32_768), extra: [])
        #expect(kitBefore.tools.map(\.name) == kitAfter.tools.map(\.name))
    }

    @MainActor @Test func missingMailOfferInChatAndNeverInTemporaryChat() async throws {
        let listed = StandIn.models.replacingOccurrences(
            of: #""data":["#,
            with: #""data":[{"id":"decision","owned_by":"roundhouse-alias","modality":"decision","roundhouse":{"caps":{"decision":true}}},"#
        )
        let s = try StandIn(.words("I cannot see your email."), .words("I cannot see your email."), models: listed)
        s.on("/v1/systemone") { _ in
            .json(200, #"{"answers":{"search":{"noul":0},"picture":{"noul":0},"report":{"noul":0},"document":{"noul":0},"missing:mail":{"noul":0.9}}}"#)
        }
        let a = AppModel(
            store: try tempStore(),
            defaults: UserDefaults(suiteName: UUID().uuidString)!
        )
        try a.connect(url: s.url, key: "", list: ModelList.parse(Data(listed.utf8), url: s.url), chatModel: "auto")
        let c = ChatModel(a)
        c.submit("Did I get an email from Alex?")
        await c.wait()
        let reply = try #require(c.entries.last { $0.role == .assistant })
        #expect(c.mailOfferEntries.contains(reply.id))

        let temp = ChatModel(a, store: try .temporary())
        temp.submit("Did I get an email from Alex?")
        await temp.wait()
        #expect(temp.mailOfferEntries.isEmpty)
    }

    @Test func wrapWordsEmailInsertsBreakOpportunitiesOnlyAtAtAndDot() {
        #expect(WrapWords.email("alex@example.com") == "alex@\u{200B}example\u{200B}.com")
        #expect(WrapWords.email("Web search") == "Web search")
        #expect(WrapWords.email("alphaXiv") == "alphaXiv")
    }

    @Test func wrapWordsHostInsertsBreakOpportunitiesAfterDots() {
        #expect(WrapWords.host("bytehaus.example") == "bytehaus.\u{200B}example")
        #expect(WrapWords.host("alex@example.com") == "alex@example.com")
        #expect(WrapWords.host("Harbour Goods") == "Harbour Goods")
    }
}
