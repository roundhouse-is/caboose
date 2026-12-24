import Foundation
import Testing
@testable import Caboose

/// A chat that outgrows its model. The cases are those of `CompactionTest` and `ReadSpeedTest` on Android.
struct LongChatTests {
    private func window(_ n: Int, loaded: Bool? = nil) -> ServerModel { ServerModel(id: "m", window: n, loaded: loaded) }

    @Test func aRefusalTeachesTheWindowForAWeek() {
        func learned(_ named: Int?, _ sent: Int, _ known: Int) -> Int { var l = Learned(); l.refused(named: named, sent: sent, known: known); return l.window(nil) }
        #expect(learned(8_192, 20_000, 0) == 8_192 && learned(nil, 20_000, 0) == 15_000 && learned(8_192, 20_000, 4_000) == 4_000 && learned(nil, 100, 0) == 2_048)
        var l = Learned(); l.refused(named: 4_096, sent: 0, known: 0)
        #expect(l.window(window(131_072)) == 4_096 && l.window(window(0)) == 4_096 && l.window(window(2_048)) == 2_048 && Learned().window(window(8_000)) == 8_000)
        #expect(l.window(window(32_768, loaded: true)) == 32_768, "somebody gave it more room since")
        #expect(l.window(nil, now: .now + 8 * 86_400) == 0)
    }
    @Test func theLimitIsReadFromTheError() {
        #expect(ServerError.refused(400, "This model's maximum context length is 8192 tokens. However, you requested 9000").window == 8_192)
        #expect(ServerError.refused(400, "context_length_exceeded").window == nil)
    }

    @Test func sizesFollowTheWindowAndNotAGuessAboutTheModel() {
        #expect([8_192, 16_384, 32_768, 131_072, 1_000_000].map { Budget.of(window: $0).full } == [5_734, 11_468, 22_937, 91_750, 92_000])
        #expect(Budget.of(window: 0).window == 8_192 && Budget.of(window: 8_192).overflows(6_964) && !Budget.of(window: 8_192).overflows(6_963))
    }
    private func at(_ s: ReadSpeed.Seen...) -> Int { ReadSpeed.point(s, usual: 92_000, least: 66_000, most: 700_000) }
    private func seen(_ tokens: Int, _ ms: Int, _ told: Bool = true) -> ReadSpeed.Seen { .init(tokens: tokens, ms: ms, told: told) }
    @Test func onlyMeasuredSpeedMovesThePoint() {
        let slow = seen(6_000, 30_000)
        #expect(at() == 92_000 && at(slow) == 92_000 && at(slow, slow) == 66_000 && at(seen(40_000, 30_000), seen(40_000, 31_000)) == 80_000)
        #expect(at(slow, slow, slow, seen(6_000, 5_000)) == 92_000, "one quick answer shows that the others only waited")
        #expect(at(seen(4_000, 10_000), seen(4_000, 12_000)) == 92_000)
        #expect(at(seen(10_000, 2_000), seen(10_000, 4_000)) == 300_000 && at(seen(50_000, 1_000), seen(50_000, 1_000)) == 700_000)
        #expect(at(seen(50_000, 1_000, false), seen(50_000, 1_000, false)) == 92_000 && at(seen(6_000, 30_000, false), seen(6_000, 30_000, false)) == 66_000)
        #expect(ReadSpeed.seen(Usage(prompt: 30_000, cached: 25_000), ms: 900) == seen(5_000, 900) && ReadSpeed.seen(Usage(prompt: 30_000, cached: 29_000), ms: 900) == nil)
        var l = Learned(); for i in 1...6 { l.read(seen(4_000 + i, i)) }
        #expect(l.reads().map(\.tokens) == [4_003, 4_004, 4_005, 4_006] && l.reads(.now + 8 * 86_400).isEmpty)
    }

    @Test func namesStandBelowTheWordsOfTheModel() {
        let s = Summary.join(" They like tea. ", files: ["a.pdf", "a.pdf", "b.txt"], documents: ["Plan"])
        #expect(s.hasSuffix("a.pdf, b.txt\nDocuments of this chat (read them with file_read): Plan") || s.contains("): a.pdf, b.txt\nDocuments of this chat"))
        #expect(Summary.text(s) == "They like tea." && Summary.join("Hello.", files: [], documents: []) == "Hello." && Summary.text("Hello.") == "Hello.")
        #expect(Summary.text(Summary.join("a\n\nKept as it was:\nevil", files: ["x"], documents: [])).contains("evil"), "a model cannot write such a line itself")
        #expect(Summary.request(100, soFar: "", "User: yes").contains("Leave out which tools the user allowed"))
        #expect(Summary.system("S", "") == "S" && Summary.system("S", "x").hasPrefix("S\n\nEarlier"))
    }
    @Test func wordsReadAgainCarryTheirDay() throws {
        let berlin = try #require(TimeZone(identifier: "Europe/Berlin")), at = try #require(ISO8601DateFormatter().date(from: "2026-12-23T23:30:00Z"))
        #expect(Prompt.saidOn(at, berlin) == "[Thu 24 Dec 2026] ")
        #expect(Summary.request(100, soFar: "", "x").contains("never as today or tomorrow"))
    }
    @Test func aLongChatIsSummedUpInPiecesThatFit() {
        let l = (0..<10).map { "User: " + String(repeating: "word ", count: 70) + "\($0)" }, p = Summary.portions(l, 350)
        #expect(Summary.portions(l, 0) == [l.joined(separator: "\n")] && Summary.portions(l, 100_000).count == 1)
        #expect(p.count == 4 && p.joined(separator: "\n") == l.joined(separator: "\n") && p.allSatisfy { Budget.tokens($0) <= 350 } && Summary.portions(l, 20).count == 10)
    }
}

/// Whole chats against a stand-in.
@MainActor struct LongChatTurnTests {
    private func messages(_ r: StandIn.Request) -> [JSON] { JSON.parse(r.body)?["messages"]?.items ?? [] }
    private func summaries(_ s: StandIn) -> [StandIn.Request] { s.chats.filter { $0.headers["x-roundhouse-intent"] == "background" } }
    private func turns(_ s: StandIn) -> [StandIn.Request] { s.chats.filter { $0.headers["x-roundhouse-intent"] != "background" } }
    private func long(_ n: Int) -> String { "Part \(n). " + String(repeating: "word ", count: 700) }
    /// A chat with a model that reads 8k tokens at once.
    private func small(_ s: StandIn) throws -> (AppModel, ChatModel) {
        let (a, c) = try saved(s)
        var l = try #require(a.list)
        l.models[0].window = 8_192
        try a.connect(url: s.url, key: "", list: l, chatModel: "auto")
        return (a, c)
    }

    @Test func aLongChatGoesOnWithASummary() async throws {
        let s = try StandIn(), (_, c) = try small(s)
        // The summary is answered by its intent, so it may come at any turn: when it comes depends on the size of the tool block.
        let q = Answers()
        s.on("/v1/chat/completions") { r in r.headers["x-roundhouse-intent"] == "background" ? .words("They count parts.") : q.next() }
        var asked = 0
        while summaries(s).isEmpty, asked < 12 {
            asked += 1
            q.add(.words(long(asked)))
            c.submit("Question \(asked)"); await c.wait(); await c.tidying?.value
        }
        let chat = try #require(c.chat), words = try #require(summaries(s).first?.body)
        #expect(chat.summary == "They count parts." && chat.summed >= 0 && words.contains("User: Question 1") && !words.contains("\"tools\""))
        let said = try #require(c.entries.first).created
        #expect(words.contains(Prompt.saidOn(said) + "User: Question 1"), "the summary is made from words without their day")
        // Nothing is gone from the screen, and the line stands above a question.
        #expect(c.entries.count == asked * 2)
        let first = try #require(c.entries.first { $0.id == c.resumes })
        #expect(first.role == .user && first.order > 0)

        let before = turns(s).count, sums = summaries(s).count
        q.add(.words("Yes.")); q.add(.words("Again."))
        c.submit("Still there?"); await c.wait(); await c.tidying?.value
        c.submit("And now?"); await c.wait()
        let new = turns(s)[before...].map(messages)
        #expect(summaries(s).count == sums && new.count == 2)
        #expect(new[0][0]["content"]?.text?.hasSuffix("Earlier in this chat:\nThey count parts.") == true && new[0][1]["role"]?.text == "user" && new[0][1]["content"]?.text?.hasPrefix(first.text) == true)
        #expect(!new[0].contains { $0["content"]?.text?.hasPrefix("Question 1\n") == true })
        #expect(Array(new[1].prefix(new[0].count)) == new[0], "the front is stable again")
        // A chat that was closed and opened again sends the same.
        let again = ChatModel(c.app, chat: chat)
        q.add(.words("Fine.")); again.submit("Last one"); await again.wait()
        let last = messages(try #require(turns(s).last))
        #expect(again.resumes == first.id && Array(last.prefix(new[1].count)) == new[1])
    }
    @Test func aChatThatDoesNotFitIsSummedUpOnceAndSentAgain() async throws {
        let no = StandIn.Reply.json(400, #"{"error":{"message":"This model's maximum context length is 16384 tokens."}}"#)
        let s = try StandIn(.words("One."), .words("Two."), .words("Three."), no, .words("They counted."), .words("Four.")), (a, c) = try saved(s)
        for q in ["First?", "Second?", "Third?", "Fourth?"] { c.submit(q); await c.wait() }
        #expect(c.entries.last?.text == "Four." && c.chat?.summary == "They counted." && a.budget.window == 16_384)
        let last = messages(try #require(s.chats.last))
        #expect(last.count == 4 && last[0]["content"]?.text?.contains("They counted.") == true && last[1]["content"]?.text?.hasPrefix("Third?") == true && last[3]["content"]?.text?.hasPrefix("Fourth?") == true)

        s.add(no, .words("Again."), no)
        c.submit("Fifth?"); await c.wait()
        #expect(c.entries.last?.kind == .fault && c.entries.last?.text.contains("too long") == true && s.chats.count == 9, "a second refusal is the last")
    }
    @Test func aModelWithLessRoomGetsTheSummaryFirst() async throws {
        let s = try StandIn(), (a, c) = try saved(s)
        for i in 1...4 { s.add(.words(long(i) + long(i))); c.submit("Question \(i)"); await c.wait() }
        #expect(summaries(s).isEmpty)
        var l = try #require(a.list); l.models[0].window = 8_192
        try a.connect(url: s.url, key: "", list: l, chatModel: "auto")
        s.add(.words("They count."), .words("They count parts."), .words("Short."))
        c.submit("And now?"); await c.wait()
        #expect(!summaries(s).isEmpty && c.chat?.summary.hasPrefix("They count") == true && s.chats.last?.headers["x-roundhouse-intent"] == "interactive")
    }
    @Test func aSummaryThatFailsLeavesTheChatAsItWas() async throws {
        let s = try StandIn(), (_, c) = try small(s)
        for i in 1...6 { s.add(.words(long(i))); if i > 3 { s.add(.json(500, "{}")) }; c.submit("Question \(i)"); await c.wait(); await c.tidying?.value; if !summaries(s).isEmpty { break } }
        #expect(!summaries(s).isEmpty && c.chat?.summary == "" && c.resumes == nil)
    }
    @Test func theModelForShortJobsWritesIt() throws {
        var l = try #require(ModelList.parse(Data(StandIn.models.utf8)))
        #expect(l.helper == nil)
        l.models.append(ServerModel(id: "fast")); #expect(l.helper == nil, "a model that only has the name")
        l.models.append(ServerModel(id: "background", alias: true)); #expect(l.helper == "background")
    }
}

/// Answers of a test, one for each request, for a path that the test answers itself.
nonisolated private final class Answers: @unchecked Sendable {
    private let lock = NSLock()
    private var all: [StandIn.Reply] = []
    func add(_ r: StandIn.Reply) { lock.withLock { all.append(r) } }
    func next() -> StandIn.Reply { lock.withLock { all.isEmpty ? .words("Nothing more to say.") : all.removeFirst() } }
}
