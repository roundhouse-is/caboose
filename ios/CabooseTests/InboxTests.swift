import Foundation
import Testing
@testable import Caboose

@MainActor @Suite struct InboxTests {
    let inbox = Inbox(folder: .temporaryDirectory.appending(path: UUID().uuidString))

    @Test func aParcelIsTakenOnce() throws {
        #expect(inbox.take() == nil)
        try inbox.put("One", picture: Data([1]))
        try inbox.put("  Two ", picture: nil)
        #expect(inbox.hasPicture)
        try inbox.put("", picture: Data([2]))
        let p = try #require(inbox.take())
        #expect(p.text == "One\n\nTwo" && p.picture == Data([2]))
        #expect(inbox.take() == nil && !inbox.hasPicture)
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
        let first = try #require(r.path.last)
        first.draft = "Compare:"
        try inbox.put("https://example.org/a", picture: nil)
        r.receive(inbox)
        #expect(r.path == [first] && first.draft == "Compare:\n\nhttps://example.org/a" && first.empty && s.chats.isEmpty)
        // A temporary chat and one that has started are left alone.
        r.setTemporary(true)
        try inbox.put("Private to nobody", picture: nil)
        r.receive(inbox)
        #expect(r.path.count == 1 && r.path.last?.temporary == false && r.path.last?.draft == "Private to nobody")
        r.receive(inbox)
        #expect(r.granted == 2)
    }
    @Test func aPictureNeedsAModelThatSees() throws {
        let s = try StandIn(), (a, _) = try saved(s), r = Router(a)
        try inbox.put("", picture: Data([1]))
        r.receive(inbox)
        #expect(r.path.last?.photo == Data([1]) && r.path.last?.hint == nil)
        let blind = #"{"data":[{"id":"small-9b","modality":"text","architecture":{"input_modalities":["text"]}}]}"#
        try a.connect(url: s.url, key: "", list: ModelList.parse(Data(blind.utf8), url: s.url), chatModel: "small-9b")
        r.new()
        try inbox.put("What is this?", picture: Data([1]))
        r.receive(inbox)
        #expect(r.path.last?.photo == nil && r.path.last?.hint != nil && r.path.last?.draft == "What is this?")
    }
    @Test func itWaitsUntilTheAppIsSetUp() throws {
        let r = Router(AppModel(store: try .temporary(), defaults: UserDefaults(suiteName: UUID().uuidString)!))
        try inbox.put("Later", picture: nil)
        r.receive(inbox)
        #expect(r.path.isEmpty && inbox.take()?.text == "Later")
    }
    @Test func bothProgramsHaveAFolder() { #expect(Inbox.shared() != nil) }
}
