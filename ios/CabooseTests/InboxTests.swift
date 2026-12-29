import Foundation
import Testing
@testable import Caboose

@MainActor @Suite struct InboxTests {
    let inbox = Inbox(folder: .temporaryDirectory.appending(path: UUID().uuidString))

    @Test func aParcelIsTakenOnce() throws {
        #expect(inbox.take() == nil)
        try inbox.put("One", pictures: [Data([1])])
        try inbox.put("  Two ")
        try inbox.put("", pictures: [Data([2])])
        let p = try #require(inbox.take())
        #expect(p.text == "One\n\nTwo" && p.pictures == [Data([1]), Data([2])] && p.mode == "chat")
        #expect(inbox.take() == nil)
    }
    @Test func aPageIsItsTitleAndAddressOnce() {
        #expect(Inbox.draft(["How it turns", "https://example.org/a"]) == "How it turns\nhttps://example.org/a")
        #expect(Inbox.draft(["https://example.org/a", " See https://example.org/a ", ""]) == "See https://example.org/a")
        #expect(Inbox.draft(["Same", "Same"]) == "Same" && Inbox.draft([]) == "")
        #expect(Inbox.join(String(repeating: "x", count: 50_000), "y").count == Inbox.most)
    }
    @Test func itBecomesADraftAndIsNotSent() async throws {
        let s = try StandIn(), (a, _) = try saved(s), r = Router(a)
        r.new()
        let first = try #require(r.now)
        first.draft = "Compare:"
        try inbox.put("https://example.org/a")
        r.receive(inbox)
        #expect(r.path == [.chat(first)] && first.draft == "Compare:\n\nhttps://example.org/a" && first.empty && s.chats.isEmpty)
        // A temporary chat and one that has started are left alone.
        r.setTemporary(true)
        try inbox.put("Private to nobody")
        r.receive(inbox)
        #expect(r.path.count == 1 && r.now?.temporary == false && r.now?.draft == "Private to nobody")
        r.receive(inbox)
        #expect(r.granted == 2)
    }
    @Test func aPictureNeedsAModelThatSees() throws {
        let s = try StandIn(), (a, _) = try saved(s), r = Router(a)
        try inbox.put("", pictures: [Data([1])])
        r.receive(inbox)
        #expect(r.now?.photos == [Data([1])] && r.now?.hint == nil)
        let blind = #"{"data":[{"id":"small-9b","modality":"text","architecture":{"input_modalities":["text"]}}]}"#
        try a.connect(url: s.url, key: "", list: ModelList.parse(Data(blind.utf8), url: s.url), chatModel: "small-9b")
        // Unsent drafts persist across new(); clear before checking a blind-model share.
        r.now?.clearDraft()
        r.new()
        try inbox.put("What is this?", pictures: [Data([1])])
        r.receive(inbox)
        #expect(r.now?.photos == [] && r.now?.hint != nil && r.now?.draft == "What is this?")
    }
    @Test func itWaitsUntilTheAppIsSetUp() throws {
        let r = Router(AppModel(store: try .temporary(), defaults: UserDefaults(suiteName: UUID().uuidString)!))
        try inbox.put("Later")
        r.receive(inbox)
        #expect(r.path.isEmpty && inbox.take()?.text == "Later")
    }
    @Test func bothProgramsHaveAFolder() { #expect(Inbox.shared() != nil) }
    @Test func aSharedMessageCanAskForASummaryOrDraft() throws {
        try inbox.put("Sam: 7 at the pub?", mode: "draft")
        let p = try #require(inbox.take())
        #expect(p.mode == "draft" && p.text == "Sam: 7 at the pub?")
    }
}
