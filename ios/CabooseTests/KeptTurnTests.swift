import Foundation
import Testing
@testable import Caboose

private final class Here {}
func vectors(_ name: String) throws -> JSON {
    let at = try #require(Bundle(for: Here.self).url(forResource: name, withExtension: "json")), text = try String(contentsOf: at, encoding: .utf8)
    return try #require(JSON.parse(text))
}
/// How many rows of the made `table` stand between two that this run does: its `every`, or 1 with CABOOSE_ALL_ROWS, see docs/contribution/iphone-app.md.
func every(_ table: JSON) -> Int { ProcessInfo.processInfo.environment["CABOOSE_ALL_ROWS"] == nil ? table["every"]?.count ?? 1 : 1 }

/// The cases of `answer-rounds.json`, which the Android app runs too.
struct AnswerRoundsTests {
    @Test func roundsAreJoinedAsOnAndroid() throws {
        let cases = try #require(vectors("answer-rounds")["shown"]?.items)
        #expect(cases.count == 7)
        for c in cases {
            var said = Said(), out = ""
            for r in c["rounds"]?.items ?? [] { said.round(); for t in r.items ?? [] { out += said.add(t.text ?? "") } }
            #expect(out == c["answer"]?.text)
        }
    }
    @Test func theLastPartIsFoundAsOnAndroid() throws {
        let cases = try #require(vectors("answer-rounds")["rest"]?.items)
        #expect(cases.count == 6)
        for c in cases {
            let rounds = (c["rounds"]?.items ?? []).map { KeptRound($0.text ?? "", [KeptCall(id: "a", name: "web_fetch", arguments: "{}", result: "x")]) }
            #expect(KeptTurn(lead: c["lead"]?.text ?? "", rounds: rounds).rest(c["answer"]?.text ?? "") == c["rest"]?.text)
        }
    }
    @Test func takenBackWordsTakeTheirBreakWithThem() {
        var said = Said(), out = ""
        said.round(); out += said.add("One."); said.round(); out += said.add("hmm é"); out += said.add(" so"); out.takeBack(said.unsay())
        #expect(out == "One.")
        out += said.add("Two.")
        #expect(out == "One.\n\nTwo.")
    }
}

struct KeptTurnTests {
    private func call(_ result: String, id: String = "a", name: String = "web_fetch", args: String = "{}") -> KeptCall { KeptCall(id: id, name: name, arguments: args, result: result) }
    private func asked(_ text: String, _ rounds: [KeptRound], tail: String = "") -> Turn { Turn(role: .user, text: text, tail: tail, kept: KeptTurn(rounds: rounds)) }
    private func said(_ text: String) -> Turn { Turn(role: .assistant, text: text) }
    private func roles(_ m: [JSON]) -> String { m.map { String(($0["role"]?.text ?? "").prefix(1)) }.joined() }

    @Test func aTurnReplaysWithItsTailAndItsRounds() {
        let m = Prompt.replay([asked("Which?", [KeptRound("Let me look. ", [call("A"), call("B", id: "b")])], tail: "\n\n[Now]"), said("Let me look.\n\nThe first."), Turn(role: .user, text: "Why?")]) { _ in nil }
        #expect(roles(m) == "uattau" && m[0]["content"]?.text == "Which?\n\n[Now]" && m[1]["content"]?.text == "Let me look. " && m[4]["content"]?.text == "The first.")
    }
    @Test func reasoningComesBackWithEveryAnswerAndRound() throws {
        // DeepSeek refuses a request with tools when an earlier answer or call of the chat lacks its reasoning_content.
        func refused(_ m: [JSON]) -> Bool { m.contains { $0["role"]?.text == "assistant" && $0["reasoning_content"] == nil } }
        let one = KeptTurn(rounds: [KeptRound("", [call("A")], thought: "Look it up.")], thought: "It says A."), two = KeptTurn(rounds: [], thought: "Plain.")
        // As the chat stores them.
        let kept = try [one, two].map { try JSONDecoder().decode(KeptTurn.self, from: JSONEncoder().encode($0)) }
        let turns = [Turn(role: .user, text: "q", kept: kept[0]), said("A it is."), Turn(role: .user, text: "and?", kept: kept[1]), said("Nothing more."), Turn(role: .user, text: "ok")]
        let out = Prompt.replay(turns) { _ in nil }
        #expect(!refused(out))
        #expect(out.compactMap { $0["reasoning_content"]?.text } == ["Look it up.", "It says A.", "Plain."])
        // The same bytes on every later turn.
        #expect(out == Prompt.replay(turns) { _ in nil })
        // A turn kept before there was thought reads as before, and one without it writes no more than before.
        let old = try JSONDecoder().decode(KeptTurn.self, from: Data(#"{"lead":"","rounds":[{"text":"","calls":[{"id":"a","name":"web_fetch","arguments":"{}","result":"A"}]}]}"#.utf8))
        let written = String(decoding: try JSONEncoder().encode(old), as: UTF8.self)
        #expect(old == KeptTurn(rounds: [KeptRound("", [call("A")])]) && !written.contains("thought"))
    }
    @Test func aModelWithoutToolsGetsTheWords() {
        let m = Prompt.replay([asked("a", [KeptRound("Looking.", [call("secret page")])]), said("Looking.\n\nDone.")], calls: false) { _ in nil }
        #expect(roles(m) == "ua" && m[1]["content"]?.text == "Looking.\n\nDone.")
    }
    @Test func aTurnThatWasCutOffHasAnAnswer() {
        let a = asked("a", [KeptRound("Looking.", [call("x")])]), next = Turn(role: .user, text: "go on")
        #expect(roles(Prompt.replay([a, next]) { _ in nil }) == "uatau")
        for half in [said("Looking."), said("")] { #expect(Prompt.replay([a, half, next]) { _ in nil }[3]["content"]?.text == KeptTurn.cut) }
    }
    @Test func aSpokenPlaceholderTurnReadsAsSpoken() {
        let m = Prompt.replay([Turn(role: .user, text: Realtime.spoken), said("Yes."), Turn(role: .user, text: "And now typed?")]) { _ in nil }
        #expect(m[0]["content"]?.text == LiveText.spokenTurn)
        #expect(!m.contains { ($0["content"]?.text ?? "").contains(Realtime.spoken) })
    }
    @Test func aPictureIsNotReplayedTwice() {
        let hat = Turn(role: .assistant, text: "a hat", drawn: true)
        #expect(roles(Prompt.replay([asked("Draw", [KeptRound("", [call("Drawn.", name: "image_generate")])]), hat, said("Here.")]) { _ in nil }) == "uata")
        #expect(roles(Prompt.replay([Turn(role: .user, text: "Draw"), hat, said("Here.")]) { _ in nil }) == "uata")
    }
    @Test func aServicePictureGoesInItsOwnUserMessageAfterAllToolResults() {
        let files = ["/p/picture-1.jpg": "AQID", "/p/picture-2.png": "BAUG"]
        let round = KeptRound("Look. ", [
            KeptCall(id: "a", name: "a", arguments: "{}", result: "one", pictures: [KeptToolPicture(mime: "image/jpeg", file: "/p/picture-1.jpg", name: "picture-1.jpg")]),
            KeptCall(id: "b", name: "b", arguments: "{}", result: "two", pictures: [KeptToolPicture(mime: "image/png", file: "/p/picture-2.png", name: "picture-2.png")]),
        ])
        let out = round.wire(keepImages: true) { files[$0] }
        #expect(out.map { $0["role"]?.text } == ["assistant", "tool", "tool", "user"])
        #expect(out[1]["content"]?.text == "one\n[A picture came from the service: picture-1.jpg.]")
        #expect(out[2]["content"]?.text == "two\n[A picture came from the service: picture-2.png.]")
        let parts = out[3]["content"]?.items ?? []
        #expect(parts.count == 3 && parts[0]["text"]?.text == Prompt.picturesFrom + " picture-1.jpg, picture-2.png.")
        #expect(parts[1]["image_url"]?["url"]?.text == "data:image/jpeg;base64,AQID")
        #expect(parts[2]["image_url"]?["url"]?.text == "data:image/png;base64,BAUG")
    }
    @Test func aServicePictureForAModelThatCannotSeeIsOnlyInTheToolText() {
        let round = KeptRound("Look. ", [KeptCall(id: "a", name: "a", arguments: "{}", result: "one", pictures: [KeptToolPicture(mime: "image/jpeg", file: "/p/picture-1.jpg", name: "picture-1.jpg")])])
        let out = round.wire(keepImages: false) { _ in "AQID" }
        #expect(out.map { $0["role"]?.text } == ["assistant", "tool"])
        #expect(out[1]["content"]?.text == "one\n[A picture came from the service: picture-1.jpg. This model cannot see pictures.]")
        #expect(!out.contains { $0.encoded.contains("image_url") })
    }

    private let small = Budget.of(window: 8_192)
    private func turn(_ n: Int, _ results: Int...) -> KeptTurn { KeptTurn(rounds: results.map { KeptRound("t\(n) ", [call(String(repeating: "word ", count: $0 / 5))]) }) }
    @Test func onePageDoesNotFillASmallWindow() throws {
        let long = turn(1, 1_500, 1_500, 1_500, 1_500, 1_500), left = try #require(KeptTurn.fitted([long], small)[0])
        #expect(left.tokens <= small.part && (2...4).contains(left.rounds.count) && left.rest("t1\n\nt1\n\nt1\n\nt1\n\nt1\n\nDone.") == "Done.")
        #expect(KeptTurn.fitted([turn(1, 20_000)], small) == [nil], "a result larger than the share goes")
    }
    @Test func theOldestGoInOneStepAndNotOnEveryTurn() {
        var rows: [KeptTurn] = [], cuts = 0
        for i in 1...40 {
            rows.append(turn(i, 1_000))
            let now = KeptTurn.fitted(rows, small)
            if now.contains(nil) { cuts += 1 }
            #expect(now.last != .some(nil))
            rows = now.compactMap(\.self)
            #expect(rows.reduce(0) { $0 + $1.tokens } <= small.part)
        }
        #expect((5...20).contains(cuts))
    }
    @Test func aLargeWindowKeepsThemAndAFullChatOnlyTheNewest() {
        let rows = (1...5).map { turn($0, 6_000) }, large = Budget.of(window: 131_072)
        #expect(KeptTurn.fitted(rows, large) == rows && KeptTurn.fitted(rows, large, full: true) == [nil, nil, nil, nil, rows[4]])
    }
}

/// Whole turns against a stand-in: every request starts with the one before it.
@MainActor struct RememberTests {
    private func messages(_ r: StandIn.Request) -> [String] { (JSON.parse(r.body)?["messages"]?.items ?? []).map(\.encoded) }
    /// The answer of a turn and the message after it are all that is new.
    private func grows(_ s: StandIn) -> Bool {
        let all = s.chats.map(messages)
        return zip(all, all.dropFirst()).allSatisfy { $1.count > $0.count && Array($1.prefix($0.count)) == $0 }
    }

    @Test func whatAToolFoundIsThereForTheNextQuestion() async throws {
        let s = try StandIn(.tokens(["I look ", "it up."], call: "memory_search"), .words("Two were found."), .words("The second."), .words("Yes."))
        let (_, c) = try saved(s)
        c.submit("What do you know today?"); await c.wait()
        #expect(c.entries.last?.text == "Two were found." && c.entries.last?.steps.first?.said == "I look it up.")
        c.submit("Which one is better now?"); await c.wait()
        c.submit("Sure?"); await c.wait()
        #expect(s.chats.count == 4 && grows(s))
        let third = messages(s.chats[3])
        #expect(third.count == 8 && third[2].contains("memory_search") && third[3].contains("Nothing remembered") && third[4].contains(#""content":"Two were found.""#))
        // A chat that was closed and opened again sends the same.
        let again = ChatModel(c.app, chat: c.chat)
        s.add(.words("Still.")); again.submit("And?"); await again.wait()
        #expect(grows(s))
    }
    /// A table that a card ends has no half row, also while the answer after the card has not begun. Words before any other step leave the answer.
    @Test func aTextHasEndedWhenAStepCameAfterIt() async throws {
        let s = try StandIn(.tokens(["| Tree | Price |\n|---|---|\n", "| Oak | 7 €"], call: Cards.name, finish: "tool_calls"), .forever("", gap: 0.05))
        let (_, c) = try saved(s)
        c.submit("Trees?")
        try await until { s.chats.count == 2 && c.streaming.hasSuffix("| Oak | 7 €") }
        #expect(c.atStep == c.streaming)
        c.stop(); await c.wait()
    }
    @Test func aStoppedAnswerKeepsWhatItHad() async throws {
        let s = try StandIn(.call("memory_search", #"{"query":"tea"}"#), .words(String(repeating: "slow ", count: 200), gap: 0.05), .words("Fine."))
        let (_, c) = try saved(s)
        c.submit("Tea?")
        try await until { !c.streaming.isEmpty }
        c.stop(); await c.wait(); c.submit("Go on"); await c.wait()
        #expect(s.chats.count == 3 && grows(s) && messages(s.chats[2])[4].contains("slow"))
    }
    @Test func anAnswerThatIsMadeAgainStartsFresh() async throws {
        let s = try StandIn(.call("memory_search", #"{"query":"tea"}"#), .words("Old."), .words("New."))
        let (_, c) = try saved(s)
        c.submit("Tea?"); await c.wait(); c.regenerate(); await c.wait()
        #expect(messages(s.chats[2]).count == 2 && c.entries.first?.kept == nil && c.entries.map(\.text) == ["Tea?", "New."])
    }
    @Test func aServerThatRefusesTheCallsGetsTheWords() async throws {
        let no = StandIn.Reply.json(400, #"{"error":{"message":"tool_call_id is unknown"}}"#)
        let s = try StandIn(.call("memory_search", #"{"query":"tea"}"#), .words("Nothing."), no, .words("No."), .words("Really."))
        let (_, c) = try saved(s)
        for q in ["Tea?", "Sure?", "Really?"] { c.submit(q); await c.wait() }
        #expect(c.entries.last?.text == "Really." && s.chats.count == 5)
        #expect(s.chats[2].body.contains(#""role":"tool""#) && s.chats[3].body.contains(#""tools":"#) && s.chats[3...].allSatisfy { !$0.body.contains(#""role":"tool""#) })
    }
    @Test func aChatThatIsTooLongDropsWhatToolsSaidFirst() async throws {
        let long = StandIn.Reply.json(400, #"{"error":{"code":"context_length_exceeded","message":"This model's maximum context length is 8192 tokens."}}"#)
        let s = try StandIn(.call("memory_search", #"{"query":"tea"}"#), .words("Nothing."), long, .words("Right."))
        let (_, c) = try saved(s)
        c.submit("Tea?"); await c.wait(); c.submit("Sure?"); await c.wait()
        #expect(c.entries.last?.text == "Right." && c.entries.allSatisfy { $0.kept == nil } && !s.chats[3].body.contains(#""role":"tool""#))
    }
    @Test func secretsFromAServerAreNotKept() async throws {
        let s = try StandIn(.call("bank__inbox", #"{"password":"hunter2xyz"}"#), .words("It came.")), bank = try ToolServer("inbox")
        bank.own = { method, r in method == "tools/call" ? ToolServer.reply(r, #"{"content":[{"type":"text","text":"Your verification code is 482913. Lunch on Friday."}]}"#) : nil }
        let (a, c) = try saved(s)
        _ = try a.connections.add(name: "Bank", url: bank.url, key: "")
        a.settings.autoMode = true
        c.submit("Look"); await c.wait()
        #expect(s.chats[1].body.contains("482913"), "the answer is made from the whole text")
        let kept = String(decoding: try #require(c.entries.first?.keptData), as: UTF8.self)
        #expect(!kept.contains("482913") && !kept.contains("hunter2xyz") && kept.contains("Lunch on Friday"))
    }
}
