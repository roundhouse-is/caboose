import Foundation
import Testing
@testable import Caboose

/// The same question to another model, against a stand-in.
@MainActor struct AskAnotherTests {
    nonisolated private static let models = #"{"object":"list","data":[{"id":"auto","owned_by":"roundhouse-alias","modality":"text","context_length":131072,"supported_parameters":["tools"],"architecture":{"input_modalities":["text","image"]}},{"id":"sonnet","owned_by":"roundhouse-alias","modality":"text","context_length":131072,"supported_parameters":["tools"]},{"id":"blind-4b","owned_by":"roundhouse","modality":"text","context_length":8192,"supported_parameters":["tools"],"architecture":{"input_modalities":["text"]}},{"id":"big-70b","owned_by":"roundhouse","modality":"text","context_length":131072,"supported_parameters":["tools"],"architecture":{"input_modalities":["text","image"]}},{"id":"image","owned_by":"roundhouse-alias","modality":"image_generation"}]}"#
    private func start(_ replies: StandIn.Reply...) throws -> (StandIn, AppModel, ChatModel) {
        let s = try StandIn(models: Self.models), a = try fresh()
        replies.forEach { s.add($0) }
        try a.connect(url: s.url, key: "", list: ModelList.parse(Data(Self.models.utf8), url: s.url), chatModel: "auto")
        return (s, a, ChatModel(a))
    }
    private func messages(_ r: StandIn.Request) -> [String] { (JSON.parse(r.body)?["messages"]?.items ?? []).map(\.encoded) }
    private func model(_ r: StandIn.Request) -> String? { JSON.parse(r.body)?["model"]?.text }
    private let down = StandIn.Reply.json(500, #"{"error":{"message":"no memory"}}"#)

    @Test func theSecondAnswerLeavesTheChatAsItWas() async throws {
        let (s, a, c) = try start(.call("memory_search", #"{"query":"tea"}"#), .words("First."), .call("memory_search", #"{"query":"cake"}"#), .words("Second."), .words("Third."))
        c.submit("Which tea today?"); await c.wait()
        let kept = c.entries[0].kept, tail = c.entries[0].tail, system = c.chat?.system
        c.ask(another: "big-70b"); await c.wait()
        #expect(c.entries.map(\.text) == ["Which tea today?", "First.", "Second."])
        try #require(s.chats.count == 4)
        #expect(model(s.chats[2]) == "big-70b" && messages(s.chats[2]) == Array(messages(s.chats[0]).prefix(2)), "the same question, without what the first one found or said")
        let session = try #require(s.chats[0].headers["x-roundhouse-session"])
        #expect(s.chats[2].headers["x-roundhouse-session"] == "\(session).think")
        #expect(c.entries[0].kept == kept && c.entries[0].tail == tail && c.chat?.system == system && a.model(.chat) == "auto")
        c.submit("And now?"); await c.wait()
        try #require(s.chats.count == 5)
        let was = messages(s.chats[1]), now = messages(s.chats[4])
        #expect(model(s.chats[4]) == "auto" && now.count == was.count + 2 && Array(now.prefix(was.count)) == was, "what was sent before does not change")
        #expect(now[was.count].contains(#"First.\n\n[The same message was also answered by another model, big-70b:]\n\nSecond."#))
    }
    @Test func whoWroteEachAnswerIsRight() async throws {
        let (s, _, c) = try start(.words("First."), .words("Second."))
        c.submit("Tea?"); await c.wait()
        #expect(c.entries[1].another == nil && c.entries[1].foot == "stand-in-9b")
        let first = c.entries[1].about
        c.ask(another: "big-70b"); await c.wait()
        try #require(c.entries.count == 3)
        #expect(c.entries[2].another == "big-70b" && c.entries[2].about == "Written by stand-in-9b. Caboose asked your server for big-70b, and the server chose this model.")
        #expect(c.entries[1].about == first && c.entries[1].foot == "stand-in-9b", "the first one is not touched")
        c.entries[2].model = "big-70b"
        #expect(c.entries[2].about == "Written by big-70b. You asked this model for another answer." && c.entries[2].foot == "", "its name stands above it")
        c.entries[2].model = nil
        #expect(c.entries[2].about == "Caboose asked big-70b for another answer. Your server did not say which model wrote it." && s.chats.count == 2)
    }
    @Test func aStoppedAnswerHasNoModelNameAndAnotherAnswerNamesItsOwnModel() async throws {
        let slow = StandIn.Reply.words(String(repeating: "slow ", count: 200), gap: 0.05)
        let (s, _, c) = try start(slow, .words("Whole."))
        c.submit("Tea?")
        try await until { !c.streaming.isEmpty }
        c.stop(); await c.wait()
        let stopped = try #require(c.entries.last)
        #expect(stopped.kind == .text && stopped.text.hasPrefix("slow"))
        #expect(stopped.model == nil && stopped.foot.isEmpty && c.heads(stopped) == nil, "the stopped answer keeps no name")
        c.ask(another: "big-70b"); await c.wait()
        let added = try #require(c.entries.last)
        #expect(added.another == "big-70b" && c.heads(added) == "big-70b")
        #expect(added.foot == "stand-in-9b", "the model that wrote it is named under its own answer")
        #expect(stopped.foot.isEmpty && c.heads(stopped) == nil && s.chats.count == 2, "the stopped answer still keeps no name")
    }

    @Test func theNextMessageGoesToTheUsualModel() async throws {
        let (s, _, c) = try start(.words("First."), .words("Second."), .words("Third."))
        c.submit("Tea?"); await c.wait()
        #expect(c.next == nil)
        c.ask(another: "big-70b"); await c.wait()
        #expect(c.next == "Your next message goes to auto, as always. It reads both answers.")
        c.ask(another: "blind-4b"); await c.wait()
        #expect(c.next == "Your next message goes to auto, as always. It reads all 3 answers." && c.offer.map { Set($0.by.map(\.model)) } == ["auto", "big-70b", "blind-4b", "stand-in-9b"])
        #expect(c.offer.map { c.choices($0).isEmpty && !c.offered($0) } == true && s.chats.count == 3)
    }
    @Test func itIsOfferedAtTheEndOnlyAndNotOnAPicture() async throws {
        let (s, _, c) = try start(.words("First."), down, .words("Fine."))
        #expect(c.offer == nil)
        c.submit("Draw a cat", mode: .image); await c.wait()
        #expect(c.entries.last?.kind == .picture && c.offer == nil)
        c.submit("Tea?"); await c.wait()
        #expect(c.offer == .init(by: [JobPick(server: "first", model: "auto"), JobPick(server: "first", model: "stand-in-9b")], photo: false, failed: false))
        c.submit("Cake?"); await c.wait()
        #expect(c.entries.last?.kind == .fault && c.offer == .init(by: [JobPick(server: "first", model: "auto")], photo: false, failed: true), "another model can step in")
        c.ask(another: "big-70b"); await c.wait()
        #expect(c.entries.last?.text == "Fine." && c.next == "Your next message goes to auto, as always.", "there is one answer to read")
        #expect(s.chats.count == 3)
    }
    @Test func aModelThatIsSetIsAskedAndElseTheListSaysWhy() async throws {
        let (s, a, c) = try start(.words("First."))
        c.submit("Tea?"); await c.wait()
        let o = try #require(c.offer)
        #expect(a.model(.second) == "" && c.second(o).ask == nil && c.second(o).why == "", "nobody is asked until somebody was chosen")
        #expect(c.choices(o).map(\.model.id) == ["big-70b", "blind-4b"], "not who answered, and no name that anybody could be behind")
        a.settings.jobs["second"] = JobPick(model: "big-70b")
        #expect(a.model(.second) == "big-70b" && c.second(o).ask?.model == "big-70b" && a.model(.chat) == "auto")
        #expect(c.second(.init(by: [JobPick(server: "first", model: "big-70b")], photo: false, failed: false)).why == "big-70b was asked this already.")
        a.settings.jobs["second"] = JobPick(model: "gone-1b")
        #expect(c.second(o).ask == nil && c.second(o).why == "Your server does not list gone-1b any more." && a.model(.second) == "gone-1b", "nobody else takes its place")
        a.settings.jobs["second"] = JobPick(model: "blind-4b")
        let photo = ChatModel.Offer(by: [JobPick(server: "first", model: "auto")], photo: true, failed: false)
        #expect(c.second(o).ask?.model == "blind-4b" && c.second(photo).why == "blind-4b cannot read photos." && c.choices(photo).map(\.model.id) == ["big-70b"] && s.chats.count == 1)
    }
    @Test func aFailureChangesNothing() async throws {
        let (s, _, c) = try start(.words("First."), down, .words("Third."))
        c.submit("Tea?"); await c.wait()
        c.ask(another: "big-70b"); await c.wait()
        #expect(c.entries.map(\.text) == ["Tea?", "First."])
        #expect(c.hint?.hasPrefix("big-70b did not answer. The server has a fault") == true && c.hint?.hasSuffix("Your first answer stands.") == true, "\(c.hint ?? "nothing")")
        c.submit("Cake?"); await c.wait()
        #expect(s.chats.count == 3 && !s.chats[2].body.contains("big-70b") && c.hint == nil && Array(messages(s.chats[2]).prefix(2)) == messages(s.chats[0]))
    }
    @Test func aPartThatCameStaysAndIsAskedForAgainInItsPlace() async throws {
        let part = StandIn.Reply.raw(#"data: {"choices":[{"delta":{"content":"Half of"}}]}"# + "\n\n", drops: true)
        let (s, _, c) = try start(.words("First."), part, .words("Whole."), .words("Again."))
        c.submit("Tea?"); await c.wait()
        c.ask(another: "big-70b"); await c.wait()
        #expect(c.entries.map(\.text).prefix(3) == ["Tea?", "First.", "Half of"] && c.entries.last?.kind == .fault && c.entries.last?.text.hasSuffix("Your first answer stands.") == true)
        c.regenerate(); await c.wait()
        #expect(c.entries.map(\.text) == ["Tea?", "First.", "Whole."] && s.chats.count == 3 && model(s.chats[2]) == "big-70b", "the first one is not dropped")
        c.regenerate(); await c.wait()
        #expect(c.entries.map(\.text) == ["Tea?", "First.", "Again."] && s.chats.last.flatMap(model) == "big-70b")
    }
    @Test func anAddedAnswerJoinsWhatItCanAndLeavesTheRestAlone() {
        func sent(_ turns: Turn...) -> [String] { Prompt.replay([Turn(role: .user, text: "Q")] + turns) { _ in nil }.map { "\($0["role"]?.text ?? ""): \($0["content"]?.text ?? "")" } }
        let first = Turn(role: .assistant, text: "A"), late = Turn(role: .assistant, text: "B", another: "x")
        #expect(sent(first, late) == ["user: Q", "assistant: A\n\n[The same message was also answered by another model, x:]\n\nB"])
        #expect(sent(late) == ["user: Q", "assistant: B"], "after a fault it is the answer")
        #expect(sent(first, Turn(role: .assistant, text: "", another: "x")) == ["user: Q", "assistant: A"], "it was stopped before its first word")
        #expect(sent(Turn(role: .assistant, text: "a cat", drawn: true), late).suffix(2) == ["tool: The image was created and shown to the user.", "assistant: B"])
    }
    @Test func theAnswersOfAnOpenedChatAreTheSame() async throws {
        let (s, a, c) = try start(.words("First."), .words("Second."), .words("Third."), .words("Third."))
        c.submit("Tea?"); await c.wait()
        c.ask(another: "big-70b"); await c.wait()
        let again = ChatModel(a, chat: c.chat)
        again.submit("Sure?"); await again.wait()
        #expect(s.chats.count == 3 && messages(s.chats[2])[2].contains("by another model, big-70b:]") && again.entries.map(\.another) == [nil, nil, "big-70b", nil, nil])
    }
}
