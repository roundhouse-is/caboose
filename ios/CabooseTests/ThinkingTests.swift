import Foundation
import Observation
import Testing
@testable import Caboose

/// Thinking that a server left in the text. The pieces are cut where Qwen3 0.6B and Qwen3.5 4B on llama.cpp cut them.
private nonisolated enum Recorded {
    /// The opening tag was in the prompt, so only the closing one comes.
    static let closing = ["Okay", ",", " the", " user", " just", " said", " \"", "Say", " hi", ".\"", " Alright", ",", " time", " to", " reply", ".\n", "</think>", "\n\n", "Hello", "!", " How", " can", " I", " help", "?"]
    static let both = ["<think>", "\n"] + closing
    /// The tag as the first piece together with the first word.
    static let joined = ["<think>\nThinking", " Process", ":", "\n\n", "1", ".", " Say", " hi", ".", "\n", "</think>", "\n\n", "Hi", "."]
    static let answer = "Hello! How can I help?"
}

/// The cases of ThinkingTest on Android.
struct ThinkingTests {
    private func read(_ pieces: [String], whole: Bool = true) -> [ChatEvent] { var t = Thinking(); return pieces.flatMap { t.take($0) } + t.end(whole: whole) }
    private func text(_ ev: [ChatEvent]) -> String { ev.reduce(into: "") { $0.collect($1) } }
    private func said(_ ev: [ChatEvent]) -> [String] { ev.compactMap { if case .text(let t) = $0 { t } else { nil } } }
    private func thought(_ ev: [ChatEvent]) -> String { ev.map { if case .reasoning(let t, _) = $0 { t } else { "" } }.joined() }
    private func answer(_ p: String...) -> String { text(read(p)) }
    private func chars(_ s: String) -> [String] { s.unicodeScalars.map { String($0) } }

    @Test func thinkingWithBothTagsIsNeverShown() {
        for (p, words) in [(Recorded.both, Recorded.answer), (Recorded.joined, "Hi.")] {
            for cut in [p, chars(p.joined()), [p.joined()]] {
                let ev = read(cut)
                #expect(text(ev) == words && !ev.contains(.unsaid) && !said(ev).contains { $0.contains("think") })
            }
        }
    }
    @Test func aClosingTagAloneTakesBackWhatWasShown() {
        for cut in [Recorded.closing, chars(Recorded.closing.joined())] {
            let ev = read(cut)
            #expect(text(ev) == Recorded.answer && ev.count { $0 == .unsaid } == 1 && !said(ev).contains { $0.contains("<") })
        }
        #expect(!read([Recorded.closing.joined()]).contains(.unsaid), "in one piece nothing was shown that must go")
    }
    @Test func thinkingIsPassedOnAsReasoning() {
        let words = Recorded.closing.prefix { $0 != "</think>" }.joined()
        #expect(thought(read(Recorded.both)) == "\n" + words && thought(read(Recorded.closing)) == words)
    }
    @Test func anOrdinaryAnswerDoesNotWait() {
        var t = Thinking()
        for p in ["The", " moon", " is", "\n\n", "far", ".", " a < b", "\n"] { #expect(t.take(p) == [.text(p)]) }
        // A sign that may begin a tag waits for the next piece only.
        #expect(t.take("<") == []); #expect(t.take("b>") == [.text("<b>")])
        #expect(answer("a ", "<") == "a <" && answer("<thi") == "<thi")
    }
    @Test(arguments: [
        "Use `</think>` to end it.\n\nThat is all.",
        "The </think> tag ends the thinking.\nThen comes the answer.",
        "A block ends with </think>\n\nThen comes the answer.",
        "It looks like this:\n```\nSome thought.\n</think>\nThe answer\n```\nThat is all.",
        "It looks like this:\n\n<think>\nSome thought.\n</think>\n\nThe answer.",
        "</think> is the closing tag.",
        "The closing tag is:\n\n</think>",
        "<think> is the tag a thought begins with.",
    ]) func anAnswerAboutTheTagsKeepsItsWords(_ s: String) {
        let slow = read(chars(s))
        #expect(text(read([s])) == s && text(slow) == s && !slow.contains(.unsaid))
    }
    @Test func aTagAfterTheAnswerBeganIsText() {
        #expect(text(read(Recorded.both.prefix(6) + [".\n", "</think>", "\n\n", "Hi.\nA\n", "</think>", "\nB"])) == "Hi.\nA\n</think>\nB")
    }
    @Test func aTagRightAfterASentenceEndsItToo() { #expect(answer("Time to", " reply.", "</think>", "Hello", ".") == "Hello.") }
    @Test func aQuotedTagDoesNotEndTheThinking() { #expect(answer("<think>\n", "They ask about `", "</think>", "`.\n", "</think>", "\n\n", "Use it.") == "Use it.") }
    @Test func thinkingThatWasCutOrThatEndsInAToolCallIsNoAnswer() {
        #expect(answer("<think>\nThinking", " Process").isEmpty && answer("</think>", "\n\n").isEmpty)
        #expect(text(read(["I need the clock", ".\n", "</think>", "\n\n"], whole: false)).isEmpty)
    }
    /// A letter whose mark comes in the next piece, and line ends of two characters, which Swift counts as one.
    @Test func lettersThatComeInPartsStayWhole() {
        #expect(answer("Cafe", "\u{301} <", "\u{338} x") == "Cafe\u{301} <\u{338} x")
        #expect(answer("Okay.\r\n", "</think>", "\r\n\r\n", "Hi.") == "Hi.")
        var s = "One e"; s += "\u{301}two"; s.takeBack("\u{301}two".utf8.count)
        #expect(s == "One e")
    }

    private func served(_ r: StandIn.Reply) async throws -> [ChatEvent] {
        let s = try StandIn(r)
        var got: [ChatEvent] = []
        for try await e in Server(url: s.url, key: "k").chat(ChatRequest(model: "m", messages: [], session: "s", maxOut: nil)) { got.append(e) }
        return got
    }
    @Test func theStreamReaderUsesIt() async throws {
        for p in [Recorded.closing, Recorded.both] {
            let got = try await served(.tokens(p))
            #expect(text(got) == Recorded.answer && got.last == .done(finish: "stop", model: "stand-in-9b"))
        }
    }
    @Test func aToolCallAfterThinkingHasNoWords() async throws {
        let got = try await served(.tokens(["I need the clock", ".\n", "</think>", "\n\n"], call: "timer_set"))
        let back = try #require(got.firstIndex(of: .unsaid)), call = try #require(got.firstIndex { if case .calls = $0 { true } else { false } })
        #expect(text(got).isEmpty && back < call)
    }
}

/// The cases of LiveVoiceTest on Android.
@MainActor struct LiveVoiceTests {
    @Observable fileprivate final class Heard { var words: [String] = []; var faults = 0 }
    private func voice(_ h: Heard, play: ((String) async throws -> Void)? = nil) -> LiveVoice<String> {
        LiveVoice(SpeechMaker(voice: "v") { $0 }, play: { w, _ in h.words.append(w); try await play?(w) }, failed: { _ in h.faults += 1 })
    }

    @Test func itSaysTheSentencesInOrder() async {
        let h = Heard(), v = voice(h)
        for p in ["One is", " here. Two", " is here. And", " three."] { v.add(p) }
        await v.end()
        #expect(h.words == ["One is here.", "Two is here.", "And three."])
    }
    /// The voice is still at the first sentence when the tag comes: it stops there and goes on with the answer.
    @Test func thinkingIsCutShortAndTheAnswerIsSaid() async throws {
        let h = Heard(), v = voice(h) { if $0.hasPrefix("Thought") { try await hang() } }
        for i in 0..<50 { v.add("Thought \(i) is long. ") }
        try await until { !h.words.isEmpty }
        v.unsay(); v.add("Hello there. "); await v.end()
        #expect(h.words == ["Thought 0 is long.", "Hello there."] && h.faults == 0)
    }
    @Test func aPatientVoiceWaitsForTheWholeAnswer() async throws {
        let h = Heard(), v = voice(h), seen = Heard(), hasty = voice(seen)
        v.patient = true; v.add("One is here. Two."); hasty.add("One is here. Two.")
        // The one that started first would have said its first sentence by the time the other one has.
        try await until { !seen.words.isEmpty }
        #expect(h.words.isEmpty)
        await v.end()
        #expect(h.words == ["One is here.", "Two."])
    }
    @Test func aFailureIsToldOnce() async {
        let h = Heard(), v = LiveVoice<String>(SpeechMaker(voice: "v") { _ in throw ServerError.unreachable }, play: { _, _ in }, failed: { _ in h.faults += 1 })
        v.add("One is here. Two is here. "); await v.end()
        #expect(h.faults == 1)
    }
}

/// What a chat makes of such an answer.
@MainActor struct ThinkingInAChatTests {

    @Test func itIsNotKeptAndNotSentAgain() async throws {
        for p in [Recorded.closing, Recorded.both] {
            let s = try StandIn(.tokens(p), .words("Fine."))
            let (_, c) = try saved(s)
            c.submit("Say hi"); await c.wait()
            #expect(c.entries.map(\.text) == ["Say hi", Recorded.answer])
            c.submit("And now?"); await c.wait()
            #expect(s.chats[1].body.contains(#"{"role":"assistant","content":"\#(Recorded.answer)"}"#) && !s.chats[1].body.contains("think>") && !s.chats[1].body.contains("time to reply"))
        }
    }
    @Test func theWordsOnTheScreenAreTakenBack() async throws {
        let s = try StandIn(.tokens(Recorded.closing, gap: 0.06))
        let (_, c) = try saved(s)
        c.submit("Say hi")
        try await until { c.streaming.hasPrefix("Okay") }
        try await until { c.streaming.hasPrefix("Hello") }
        await c.wait()
        #expect(c.entries.last?.text == Recorded.answer)
    }
    /// What an earlier round said goes under its step, and thinking goes nowhere.
    @Test func onlyTheWordsOfItsOwnRoundAreTakenBack() async throws {
        let s = try StandIn(.tokens(["I will look.\u{E9}"], call: "memory_search"), .tokens(["I need it again", ".\n", "</think>", "\n\n"], call: "memory_search"), .tokens(Recorded.closing))
        let (_, c) = try saved(s)
        c.submit("Say hi"); await c.wait()
        #expect(c.entries.last?.text.contains("I will look") == false && c.entries.last?.text.hasSuffix(Recorded.answer) == true && c.entries.last?.text.contains("need") == false)
        #expect(c.entries.last?.steps.first?.said == "I will look.\u{E9}")
        #expect(s.chats[2].body.contains(#"{"role":"assistant","content":null,"tool_calls""#))
    }
    /// The last request of a turn says what it knows when only thinking came.
    @Test func theLastRequestDoesNotTakeThinkingForAnAnswer() async throws {
        let s = try StandIn(.tokens([], call: "memory_search"), .tokens([]), .tokens(["No idea", ".\n", "</think>", "\n\n"], finish: "length"))
        let (_, c) = try saved(s)
        c.submit("Tea?"); await c.wait()
        #expect(c.entries.first { $0.role == .assistant }?.text.hasPrefix("I stopped before I had an answer.") == true && s.chats.count == 3)
    }
    @Test func aSearchThatTheModelWritesOutHasNoThinking() async throws {
        let s = try StandIn(.tokens(Recorded.closing), .tokens(Recorded.both))
        for _ in 0..<2 { #expect(await Server(url: s.url, key: "k").ask("m", "", "Say hi", session: "s", seconds: 5) == Recorded.answer) }
    }
    @Test func onlyReasoningContentIsToBeSentBack() throws {
        for (field, echo) in [("reasoning_content", true), ("reasoning", false)] {
            var s = ChatStream()
            let got = try s.read("data: {\"choices\":[{\"delta\":{\"\(field)\":\"Hm\"}}]}")
            #expect(got == [.reasoning("Hm", echo: echo)])
        }
    }
    /// Some servers send every field and put null where there is nothing to say, such as `"tool_calls": null` beside the words.
    @Test func nullInAPartMeansTheSameAsNothing() throws {
        let cases = try #require(try vectors("stream-nulls")["cases"]?.items)
        #expect(cases.count == 5)
        for c in cases {
            let name = Comment(rawValue: c["name"]?.text ?? "")
            var s = ChatStream(), got: [ChatEvent] = []
            for p in c["parts"]?.items ?? [] { got += try s.read("data: \(p.encoded)") }
            _ = try s.read("data: [DONE]")
            got += s.rest(); got += try s.close()
            #expect(got.map { if case .text(let t) = $0 { t } else { "" } }.joined() == c["text"]?.text, name)
            let want = (c["calls"]?.items ?? []).map { ToolCall(id: $0["id"]?.text ?? "", name: $0["name"]?.text ?? "", arguments: $0["arguments"]?.text ?? "") }
            #expect(got.flatMap { if case .calls(let l) = $0 { l } else { [ToolCall]() } } == want, name)
            #expect(got.last == .done(finish: c["finish"]?.text, model: nil), name)
        }
    }
    /// A model with little room may only get to think when its name is tried.
    @Test func thinkingInEitherFieldIsAnAnswerToATest() async throws {
        for field in ["reasoning", "reasoning_content"] {
            let s = try StandIn(.raw("data: {\"choices\":[{\"delta\":{\"\(field)\":\"Okay\"}}]}\n\ndata: {\"choices\":[{\"delta\":{},\"finish_reason\":\"length\"}]}\n\n"))
            #expect(await Server(url: s.url, key: "k").test("m") == nil)
        }
    }
}
