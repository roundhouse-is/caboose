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

    private static let withDecider = StandIn.models.replacingOccurrences(of: #""data":["#, with: #""data":[{"id":"decision","owned_by":"roundhouse-alias","modality":"decision","roundhouse":{"caps":{"decision":true}}},"#)
    private func withDecider(_ s: StandIn) throws -> ChatModel {
        let a = AppModel(store: try tempStore(), defaults: UserDefaults(suiteName: UUID().uuidString)!)
        try a.connect(url: s.url, key: "", list: ModelList.parse(Data(Self.withDecider.utf8), url: s.url), chatModel: "auto")
        return ChatModel(a)
    }
    /// The decision model takes every answer for a claim, or none.
    private func judges(_ s: StandIn, doubts: Bool = true) {
        s.on("/v1/systemone") { r in
            let picked = doubts ? ["tells": "done", "more": "more", "who": "me", "asks": "act"] : [:]
            let all = (JSON.parse(r.body)?["questions"]?.fields ?? []).map { f in
                JSON.Field(f.key, .obj(("noul", .number(picked[f.key] == nil ? "0.02" : "0.95")), ("probabilities", .obj((picked[f.key] ?? "none", .number("0.9"))))))
            }
            return .json(200, JSON.obj(("answers", .object(all))).encoded)
        }
    }
    private func judged(_ s: StandIn, _ name: String) -> [JSON] {
        s.requests.filter { $0.path == "/v1/systemone" }.compactMap { JSON.parse($0.body) }.filter { $0["questions"]?[name] != nil }.compactMap { $0["state"] }
    }
    /// One answer, made into a part that was cut. The chat opened again.
    private func cut(_ s: StandIn, _ question: String, _ part: String, _ steps: [Step] = []) async throws -> ChatModel {
        let first = try withDecider(s); judges(s, doubts: false)
        first.submit("Hi"); await first.wait()
        let chat = try #require(first.chat), q = try #require(first.entries.last { $0.role == .user }), e = try #require(first.entries.last { $0.role == .assistant })
        q.text = question; e.text = part; e.steps = steps
        let card = Entry(order: 9, role: .system, kind: .fault, text: "The connection was lost."); card.cut = true; card.chat = chat; first.app.store.context.insert(card)
        judges(s)
        return ChatModel(first.app, chat: chat)
    }
    /// Red while an answer that reached the length limit was judged, taken back and asked for again.
    @Test func anAnswerThatWasStoppedIsNotJudged() async throws {
        let s = try StandIn(.tokens(["It is saved. ", "And the"], finish: "length"), .words("It is not saved.")), c = try withDecider(s); judges(s)
        c.submit("Remember my shoe size"); await c.wait()
        #expect(c.entries.last { $0.role == .assistant }?.text == "It is saved. And the"); #expect(s.chats.count == 1); #expect(judged(s, "tells").isEmpty)
    }
    /// Red while only the second part was judged, against "Go on" in place of the question. What the person has read stays, so it gets a line.
    @Test func anAnswerThatGoesOnIsJudgedOnceAsAWhole() async throws {
        let s = try StandIn(.words("Hello."), .words("It helps when you buy shoes."), .words("It is not saved."))
        let c = try await cut(s, "Remember my shoe size", "I have saved your shoe size. It helps wh"), was = judged(s, "tells").count
        c.submit(ChatModel.goOn); await c.wait()
        #expect(c.entries.last { $0.role == .assistant }?.text == "It helps when you buy shoes.\n\n" + DoneCheck.undone); #expect(s.chats.count == 2)
        let states = judged(s, "tells").dropFirst(was), state = try #require(states.first)
        #expect(states.count == 1 && state["message"]?.text == "Remember my shoe size" && state["before"] == nil, "\(states)")
        #expect(state["answer"]?.text == "I have saved your shoe size.\nIt helps when you buy shoes.", "\(states)")
        #expect(judged(s, "asks").last?["message"]?.text == "Remember my shoe size")
    }
    /// What the first part did, or may have done, was done.
    @Test func whatTheFirstPartDidIsNotDoubted() async throws {
        for state in [Step.State.done, .unsure] {
            let s = try StandIn(.words("Hello."), .words("The reminder is set."), .words("It is not set."))
            let c = try await cut(s, "Remind me to call Nadia", "I look. It is", [Step(id: "c1", tool: "reminder_add", arguments: "{}", state: state, result: "Reminder set for tomorrow, 17:00: Call Nadia")])
            c.submit(ChatModel.goOn); await c.wait()
            #expect(c.entries.last { $0.role == .assistant }?.text == "The reminder is set." && s.chats.count == 2, "\(state)")
        }
    }
}
