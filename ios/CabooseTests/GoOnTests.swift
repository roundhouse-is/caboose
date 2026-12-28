import SwiftData
import Foundation
import Testing
@testable import Caboose

/// Go on under an answer that broke off in a sentence. The same cases as on Android. All data is invented.
@MainActor struct GoOnTests {
    @Test func whatStaysOfACutAnswer() throws {
        for c in try vectors("go-on")["cases"]?.items ?? [] {
            let got = GoOn.whole(c["text"]?.text ?? ""), name = c["name"]?.text ?? ""
            #expect(got.stays == c["stays"]?.text, "\(name)"); #expect(c["whole"] == .bool(got.whole), "\(name)")
        }
        let long = "It began. " + String(repeating: "and on ", count: 80)
        #expect(!GoOn.whole(long).whole, "so much is not taken back")
    }
    /// Red while the broken sentence stayed behind and the model was only told to go on.
    @Test func theBrokenSentenceIsTakenBackAndSaidAnew() async throws {
        let s = try StandIn(.words("Hello."), .words("The last storm came in May.")), (a, first) = try saved(s)
        first.submit("Hi"); await first.wait()
        let chat = try #require(first.chat), e = try #require(first.entries.last { $0.role == .assistant })
        e.text = "The crew sang. The last storm"
        let card = Entry(order: 9, role: .system, kind: .fault, text: "The connection was lost."); card.cut = true; card.chat = chat; a.store.context.insert(card)
        let c = ChatModel(a, chat: chat)
        c.submit(ChatModel.goOn); await c.wait()
        #expect(e.text == "The crew sang."); #expect(c.entries.last?.text == "The last storm came in May.")
        let body = try #require(s.chats.last?.body)
        #expect(body.contains("up to these words") && !body.contains("The last storm")); #expect(body.contains("The crew sang."))
        c.submit(ChatModel.goOn); await c.wait()
        #expect(c.entries.last { $0.role == .user }?.tail.contains("up to these words") == false, "that answer was whole")
    }
    /// Red while the tap itself took the sentence: a server that gave nothing left the person without it.
    @Test func whatWasReadStaysWhenNoAnswerComes() async throws {
        let s = try StandIn(.words("Hello."), StandIn.Reply(code: 500, type: "application/json", pieces: [Data("{}".utf8)])), (a, first) = try saved(s)
        first.submit("Hi"); await first.wait()
        let chat = try #require(first.chat), e = try #require(first.entries.last { $0.role == .assistant })
        e.text = "You need:\n- flour\n- two eg"
        let card = Entry(order: 9, role: .system, kind: .fault, text: "The connection was lost."); card.cut = true; card.chat = chat; a.store.context.insert(card)
        let c = ChatModel(a, chat: chat)
        c.submit(ChatModel.goOn); await c.wait()
        #expect(e.text == "You need:\n- flour\n- two eg")
        let tail = try #require(c.entries.last { $0.role == .user }?.tail)
        #expect(tail.contains("- flour\"")); #expect(s.chats.last?.body.contains("two eg") == false)
    }
}
