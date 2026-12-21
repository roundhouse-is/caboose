import Foundation
import Testing
@testable import Caboose

/// A question from the box of a folder page: what goes with it to the model. See docs/design/folder-work.md.
@MainActor struct FolderExchangeTests {
    private let zone = TimeZone(identifier: "Europe/Berlin")!

    private func trip(_ code: Int, _ name: String) -> Folder {
        let f = Folder(name: name, at: Date(timeIntervalSince1970: 1_798_000_000))
        f.code = code; f.state = .kept
        return f
    }

    @Test func aQuestionFromThePageSaysSo() {
        let w = FolderWhole(trip(12, "Lisbon trip"), zone: zone)
        let card = FolderTail.card(w, .chat, news: "", window: 32_768, tool: true)
        let asked = FolderTail(cards: [card], active: w.id, exchange: true).of([])
        #expect(asked.hasSuffix("[The user is asking from the page of this folder. This trip, this folder and here mean it.]"))
        let old = FolderTail(cards: [card], active: w.id).of([])
        #expect(old.hasSuffix("[The user is in a chat about this folder. This trip, this folder and here mean it.]"))
    }

    @Test func aQuestionAskedInAFolderNeedsNoNameForIt() {
        let trip = FolderWhole(self.trip(17, "Trip to Ostrelde in January"), zone: zone), car = FolderWhole(self.trip(4, "Car service"), zone: zone), all = [trip, car]
        for name in ["", "Ostrelde Trip", "f99", "this trip", "folder"] { #expect(FolderTool.meant(name, all, active: trip)?.folder.code == 17, "\(name)") }
        #expect(FolderTool.meant("Car service", all, active: trip)?.folder.code == 4)
        #expect(FolderTool.meant("f4", all, active: trip)?.folder.code == 4)
        #expect(FolderTool.meant("", all, active: nil) == nil)
        #expect(FolderTool.meant("Ostrelde Trip", all, active: nil) == nil)
        #expect(FolderTool.tool.schema?.encoded.contains("Leave it out when the user asks from a folder or a chat about one: that folder is used.") == true)
        let card = FolderTail.card(trip, .chat, news: "", window: 32_768, tool: true)
        #expect(card.head.contains("call folder with no name"))
    }

    @Test func theCardCarriesWhatThePersonSaidAndWhatRuns() {
        let f = trip(12, "Lisbon trip")
        f.entries = [
            FolderEntry(id: 1, kind: .act, words: "Keep the hotel receipt", quote: "keep the hotel receipt", mail: 0, message: UUID(), at: Date(timeIntervalSince1970: 1_798_100_000)),
            FolderEntry(id: 2, kind: .act, words: "Pack the adapter", quote: "pack the adapter", mail: 0, message: UUID(), at: Date(timeIntervalSince1970: 1_798_200_000)),
            FolderEntry(id: 3, kind: .act, words: "From a mail", quote: "from a mail", mail: 4, at: Date(timeIntervalSince1970: 1_798_300_000)),
        ]
        let w = FolderWhole(f, zone: zone)
        let notes = FolderTail.notes(w)
        #expect(notes == ["You said: Pack the adapter", "You said: Keep the hotel receipt"])
        let work = "Working: Where do we stay, started 09:41"
        let card = FolderTail.card(w, .chat, news: "", window: 32_768, tool: true, extras: notes + [work])
        let fence = card.body.range(of: "</", options: .backwards).map { card.body[$0.lowerBound...] } ?? ""
        #expect(card.body.hasSuffix("You said: Pack the adapter\nYou said: Keep the hotel receipt\n" + work), "after the fence: \(fence)")
        // Without them the card is as it was.
        #expect(!FolderTail.card(w, .chat, news: "", window: 32_768, tool: true).body.contains("You said"))
    }

    @Test func theQuestionsOfADeletedFolderComeToChats() throws {
        let store = try Store.temporary()
        let gone = trip(12, "Lisbon trip"), stays = trip(17, "Car service")
        let a = Chat(title: "When do we land?", system: ""), b = Chat(title: "When is it ready?", system: "")
        a.folder = gone.id; b.folder = stays.id
        for f in [gone, stays] { store.context.insert(f) }
        for c in [a, b] { store.context.insert(c) }
        gone.state = .removed
        store.freeExchanges()
        #expect(a.folder == gone.id, "it can still be undone")
        store.sweepFolders()
        #expect(a.folder == nil)
        #expect(b.folder == stays.id)
        #expect(store.newest() === a)
    }

    @Test func theFolderToolSaysWhatBackgroundIs() {
        #expect(FolderTool.tool.description.hasSuffix("When the user says a file or a fact is only background for a folder, such as \"that's just for the trip\", keep it in that folder, a file with add and a fact with note, and propose nothing for it."))
    }

    @Test func questionsOfTwoFoldersShareTheFrontOfThePrompt() async throws {
        let store = try Store.temporary()
        let a = AppModel(store: store, defaults: UserDefaults(suiteName: UUID().uuidString)!)
        let one = trip(12, "Lisbon trip"), two = trip(13, "Laptop repair")
        store.context.insert(one); store.context.insert(two); try store.context.save()
        let first = ChatModel(a, store: store), second = ChatModel(a, store: store)
        first.about = one.id; first.exchange = one.id
        second.about = two.id; second.exchange = two.id
        #expect(first.system("Where do we stay?") == second.system("Where do we stay?"))
        let list = #"{"object":"list","data":[{"id":"auto","owned_by":"roundhouse-alias","modality":"text","context_length":131072,"supported_parameters":["tools"]}]}"#
        let caps = Caps.of(ModelList.parse(Data(list.utf8)), chatModel: "auto")
        #expect(caps.tools)
        let t1 = try await first.offered(caps, "a").map { "\($0.name) \($0.description)" }
        let t2 = try await second.offered(caps, "a").map { "\($0.name) \($0.description)" }
        #expect(t1 == t2)
    }

    private func page() throws -> (AppModel, Router, Folder) {
        // A saved store: a chat in a temporary one is temporary, and never a question of a folder.
        let store = try Store.saved(at: .temporaryDirectory.appending(path: UUID().uuidString))
        let a = AppModel(store: store, defaults: UserDefaults(suiteName: UUID().uuidString)!)
        let f = trip(12, "Lisbon trip")
        store.context.insert(f); try store.context.save()
        return (a, Router(a), f)
    }

    @Test func thirtyQuietMinutesStartANewQuestion() throws {
        let (a, router, f) = try page()
        let start = Date(timeIntervalSince1970: 1_798_000_000)
        var clock = start
        let asking = router.asking(f.id)
        asking.now = { clock }
        asking.ask(a, router)
        let first = try #require(router.exchange)
        first.begin("Where do we stay?")
        let said = Entry(order: 0, role: .user, text: "Where do we stay?")
        said.created = start
        first.add(said)
        let old = try #require(first.chat)
        #expect(old.folder == f.id)
        first.draft = "And breakfast?"
        clock = start.addingTimeInterval(29 * 60)
        asking.typed(a, router)
        #expect(router.exchange === first, "within 30 minutes the question goes on")
        #expect(old.closed == nil)
        clock = start.addingTimeInterval(30 * 60)
        asking.typed(a, router)
        let next = try #require(router.exchange)
        #expect(next !== first, "after 30 quiet minutes a message starts a new question")
        #expect(next.draft == "And breakfast?")
        #expect(next.exchange == f.id)
        #expect(old.closed == clock, "the old question is closed")
        #expect(asking.folded == old.id, "and folded above the new one")
    }

    @Test func leavingThePageClosesItsQuestion() throws {
        let (a, router, f) = try page()
        let clock = Date(timeIntervalSince1970: 1_798_000_000)
        let asking = router.asking(f.id)
        asking.now = { clock }
        let c = Chat(title: "Where do we stay", system: "")
        c.folder = f.id
        a.store.context.insert(c); try a.store.context.save()
        asking.disappeared(a, path: [.folder(f.id), .mail(FolderPlace(folder: f.id, mail: 1))])
        #expect(c.closed == nil, "a mail opened over the page is not leaving it")
        asking.disappeared(a, path: [])
        #expect(c.closed == clock, "leaving the page closes the question")
    }

    @Test func aNoticeOfAQuestionOpensItsSheet() {
        let f = UUID(), c = UUID()
        #expect(Router.route(folder: f, live: true, chat: c) == .folder(f, question: c))
        #expect(Router.route(folder: f, live: false, chat: c) == .chat, "a removed folder has no page")
        #expect(Router.route(folder: nil, live: false, chat: c) == .chat)
        #expect(Router.route(folder: nil, live: true, chat: c) == .chat)
    }
}
