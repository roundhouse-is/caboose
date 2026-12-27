import Foundation
import SwiftData
import Testing
@testable import Caboose

@MainActor @Suite(.serialized) struct ChatNavigationTests {
    /// Work that outlives its chat must not reach back into it: a closure that held the model unowned crashed when it ran after the model was gone.
    @Test func aChatModelDroppedWithItsWorkPendingIsFreedAndQuiet() async throws {
        let s = try StandIn(.words("Never read."))
        let (a, _) = try saved(s)
        var model: ChatModel? = ChatModel(a, store: try .temporary())
        weak var gone = model
        model?.submit("Which lamps?")
        let work = Task { await model?.wait() }
        model?.stop()
        model = nil
        await work.value
        // The work that was stopped lets go of it as it ends.
        let late = ContinuousClock.now + failureBound
        while gone != nil, ContinuousClock.now < late { await Task.yield() }
        #expect(gone == nil)
    }

    @Test func temporaryChatStaysUntilAnotherChatOpens() async throws {
        let s = try StandIn(.words("Kept in memory."))
        let (a, _) = try saved(s), r = Router(a)
        let temp = ChatModel(a, store: try .temporary())
        r.open(temp)
        temp.submit("A secret question")
        await temp.wait()
        #expect(!temp.empty && temp.entries.count == 2)

        r.path = []
        #expect(r.temporary === temp)
        #expect(r.lastLeft == .temporary)
        #expect(a.store.chats == 0, "temporary chat is never written to the saved store")

        r.openTemporary()
        #expect(r.now === temp && r.temporary == nil && temp.entries.count == 2)

        r.path = []
        #expect(r.temporary === temp && r.lastLeft == .temporary)

        r.new()
        #expect(r.temporary == nil)
        #expect(r.now !== temp)
        #expect(r.lastLeft == nil)
    }

    @Test func emptyTemporaryChatDropsImmediately() throws {
        let (a, _) = try saved(try StandIn()), r = Router(a)
        let temp = ChatModel(a, store: try .temporary())
        r.open(temp)
        #expect(temp.empty)

        r.path = []
        #expect(r.temporary == nil)
        #expect(r.lastLeft == nil)
    }

    @Test func folderStaysUnderItsChatAndLabelShowsAndSearches() throws {
        let (a, _) = try saved(try StandIn()), r = Router(a)
        let folder = Folder(name: "Boiler repair", at: .now)
        folder.state = .kept
        let chat = Chat(title: "Yearly service check", system: "")
        let other = Chat(title: "Train times", system: "")
        a.store.context.insert(folder)
        a.store.context.insert(chat)
        a.store.context.insert(other)
        try a.store.context.save()
        FolderChats.mark(chat.id, folder.id, a.links)

        let model = ChatModel(a, chat: chat)
        r.path = [.folder(folder.id), .chat(model)]
        r.path.removeLast()
        #expect(r.path == [.folder(folder.id)])

        #expect(ChatListRules.folderName(for: chat.id, folders: [folder], links: a.links) == "Boiler repair")
        #expect(ChatListRules.folderName(for: other.id, folders: [folder], links: a.links) == nil)

        let hits = ChatListRules.matchingChats([chat, other], textHits: [], query: "boiler", folders: [folder], links: a.links)
        #expect(hits.map(\.id) == [chat.id])

        folder.state = .removed
        #expect(ChatListRules.folderName(for: chat.id, folders: [folder], links: a.links) == nil)
    }

    @Test func markedRowAndUnseenDotLifecycle() async throws {
        let s = try StandIn(.words("First answer."), .words("Second answer."))
        let (a, c) = try saved(s), r = Router(a)
        s.hold("/v1/chat/completions")
        r.open(c)
        c.submit("First question")
        // The first request can take seconds to start on a busy CI Mac; the bound only limits a failing test.
        try await until(within: .seconds(30)) { s.waiting("/v1/chat/completions") == 1 }

        let chat = try #require(c.chat)
        #expect(r.isWriting(chat))

        r.path = []
        #expect(r.lastLeft == .chat(chat.id))
        #expect(r.isWriting(chat))

        s.release("/v1/chat/completions")
        await c.wait()
        #expect(!r.isWriting(chat))
        #expect(chat.unseen == true)

        r.open(chat)
        #expect(chat.unseen == false)

        c.submit("Second question")
        await c.wait()
        #expect(chat.unseen == false, "answering while viewing does not set unseen")
    }

    @Test func liveBackRuleClosesSheetsFirstAndNeverAnswersApproval() async throws {
        #expect(LiveBack.decide(.init(waySheetOpen: true, voiceSheetOpen: true, lookSheetOpen: true, approvalSheetOpen: true)) == .closeWaySheet)
        #expect(LiveBack.decide(.init(voiceSheetOpen: true, lookSheetOpen: true, approvalSheetOpen: true)) == .closeVoiceSheet)
        #expect(LiveBack.decide(.init(lookSheetOpen: true, approvalSheetOpen: true)) == .closeLookSheet)
        #expect(LiveBack.decide(.init(approvalSheetOpen: true)) == .closeApprovalSheet)
        #expect(LiveBack.decide(.init()) == .endTalk)

        #expect(LiveBack.isBackSwipe(startX: 10, dx: 90, dy: 5))
        #expect(!LiveBack.isBackSwipe(startX: 80, dx: 90, dy: 5))
        #expect(!LiveBack.isBackSwipe(startX: 10, dx: 40, dy: 5))
        #expect(!LiveBack.isBackSwipe(startX: 10, dx: 90, dy: 90))

        let s = try StandIn(.call("timer_set", #"{"seconds_n":600}"#), .words("Should not say no."))
        let (a, c) = try saved(s), r = Router(a)
        r.open(c)
        r.startLive(in: c, origin: .chat)
        c.talking = r.live
        c.submit("Set a 10 minute timer", waits: false)
        try await until { c.approval != nil }
        #expect(c.approval?.step.tool == "timer_set")

        r.endLive()
        await c.wait()
        #expect(r.live == nil)
        #expect(c.approval == nil)
        let stepResults = c.entries.flatMap(\.steps).compactMap(\.result)
        #expect(!stepResults.contains { $0.contains("You said no") })
        #expect(s.chats.count == 1, "stopped approval never answers the tool and never continues the turn")
    }

    @Test func liveBackLandsInOriginChatOrChatsWithMarkedRow() async throws {
        let s = try StandIn(.words("From open chat."), .words("From standalone Live."))
        let (a, c) = try saved(s), r = Router(a)
        r.takeWishes()

        // Opened from a chat: back keeps words and lands in that chat.
        r.open(c)
        r.startLive(in: c, origin: .chat)
        let liveFromChat = try #require(r.live)
        c.talking = liveFromChat
        await liveFromChat.turn("Question in chat")
        r.endLive()
        #expect(r.live == nil && r.now === c)
        #expect(c.entries.map(\.text) == ["Question in chat", "From open chat."])

        // Opened from outside a chat: back saves the talk and lands on Chats with its row marked.
        try r.grant(.live)
        let standalone = try #require(r.now)
        #expect(standalone.startsLive && standalone.liveOrigin == .chats)
        r.startLive(in: standalone, origin: standalone.liveOrigin)
        let liveStandalone = try #require(r.live)
        standalone.talking = liveStandalone
        await liveStandalone.turn("Question from tab")
        let savedId = try #require(standalone.chat?.id)

        r.endLive()
        #expect(r.live == nil)
        #expect(r.path.isEmpty)
        #expect(r.lastLeft == .chat(savedId))
    }

    @Test func rowDotScalesWithTitleAndCentresOnFirstLine() {
        let normalCap = Face.capHeight(Voice.strong.size, 700)
        let largeCap = Face.capHeight(53, 700)
        #expect(normalCap > 0 && largeCap > normalCap * 2.5)

        let normal = ChatListRules.rowDotMetrics(fontSize: Voice.strong.size, capHeight: normalCap)
        let large = ChatListRules.rowDotMetrics(fontSize: 53, capHeight: largeCap)
        #expect(normal.size == 9 && normal.spacing == 8)
        #expect(large.size > normal.size * 2.5 && large.size < largeCap)
        #expect(large.spacing == 16)
        #expect(abs(normal.baselineLift - normalCap / 2) < 0.01)
        #expect(abs(large.baselineLift - largeCap / 2) < 0.01)
    }
}
