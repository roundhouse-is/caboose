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
        #expect(asked.hasSuffix("[The user is asking from the page of this folder. This trip, this folder and here mean it. Its id is f12.]"))
        let old = FolderTail(cards: [card], active: w.id).of([])
        #expect(old.hasSuffix("[The user is in a chat about this folder. This trip, this folder and here mean it. Its id is f12.]"))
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
}
