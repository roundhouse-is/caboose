import Foundation
import Testing
@testable import Caboose

/// The cards of one whole turn.
struct CardNetTests {
    private let chart = #"{"type":"chart","title":"Prices","x":["A","B"],"series":[{"name":"Price","y":[1,2]}]}"#

    private func net(_ question: String = "Plot it", failed: Int = 0) -> CardNet {
        var n = CardNet(on: true, question: question)
        for _ in 0..<failed { _ = n.turn.handle(#"{"type":"chart","title":"W"}"#, Cards.Trust()) }
        return n
    }
    private let table = "| Shop | Price |\n|---|---|\n| A | 10 |\n| B | 12 |"
    /// Counts how often the decision model was asked.
    private final class Judge {
        let yes: [String]
        var asked = 0
        init(_ yes: String...) { self.yes = yes }
        func callAsFunction(_ q: [Question], _ s: JSON, _ t: Double) -> Scored { asked += 1; return .of(.object(q.map { .init($0.name, .obj(("noul", .of(yes.contains($0.name) ? 0.9 : 0.1)))) })) }
    }
    private func again(_ n: inout CardNet, _ answer: String, _ j: Judge = Judge()) async -> String? { await n.again(answer) { j($0, $1, $2) } }
    private func end(_ n: CardNet, _ answer: String, _ j: Judge = Judge()) async -> CardNet.End { var n = n; return await n.end(answer, Cards.Trust()) { j($0, $1, $2) } }

    @Test func aRefusedChartGetsOneMoreTry() async {
        var n = net(failed: 1)
        #expect(await again(&n, "It did not work.") == CardNet.again)
        #expect(await again(&n, "It did not work.") == nil)
        for var other in [net(), net(failed: 2), net("Give me JSON", failed: 1)] { #expect(await again(&other, "It did not work.") == nil) }
        var drawn = net(failed: 1)
        #expect(await again(&drawn, table) == nil)
    }
    @Test func aChartThatIsOnlySpokenOfGetsOneToo() async {
        let words = "Same data, here it is again as a line chart: 82.4, 81.9, 80.7."
        for j in [Judge("said"), Judge("asked", "wants"), Judge("asked", "missing")] { var n = net(); #expect(await again(&n, words, j) == CardNet.again) }
        for j in [Judge("asked"), Judge("missing")] { var n = net(); #expect(await again(&n, words, j) == nil) }
    }
    @Test func anAnswerThatSpeaksOfAChartGetsTheOneOfItsTable() async {
        for j in [Judge("said"), Judge("asked")] { let e = await end(net(), table, j); #expect(e.cards.count == 1 && e.note.isEmpty && e.text == nil) }
        #expect(await end(net(), table) == CardNet.End())
        #expect(await end(net(), "The chart shows 1, 2 and 3.", Judge("said")).note == CardNet.note)
        #expect(await end(net(), "I cannot draw 1, 2 and 3.", Judge("asked")).note.isEmpty)
        #expect(await end(net(failed: 1), "It could not render: 1, 2, 3.", Judge("asked", "said", "missing")).note.isEmpty, "the answer already says it")
    }
    @Test func oneAnswerIsJudgedOnceAndOneWithoutNumbersNever() async {
        let j = Judge("asked")
        var n = net()
        _ = await again(&n, "The rents are 1, 2 and 3.", j); _ = await end(n, "The rents are 1, 2 and 3.", j); _ = await end(net(), "Hello there.", j)
        #expect(j.asked == 1)
    }
    @Test func aCardWithTheSameNameIsTheNewOne() async throws {
        let store = try Store.temporary()
        defer { store.discard() }
        let picked = Entry(order: 0, role: .system, kind: .card, text: Cards.kept("Hello"))
        #expect(picked.beside && picked.turn == nil && picked.words == "Hello" && picked.picks == nil)
        picked.picks = [0, 2]
        #expect(picked.picked == "0,2" && picked.picks == [0, 2])
    }
    @Test func aSearchReadsTheWordsOfACardAndNotItsData() throws {
        let store = try Store.temporary()
        defer { store.discard() }
        let chat = Chat(title: "Shops", system: ""), e = Entry(order: 0, role: .system, kind: .card, text: chart)
        store.context.insert(chat); store.context.insert(e); e.chat = chat
        // The kept form is what a call becomes.
        var t = Cards.Turn()
        e.text = try #require(t.handle(chart, Cards.Trust()).kept)
        try store.context.save()
        #expect(store.search("Prices").count == 1 && store.search("series").isEmpty)
    }
}
