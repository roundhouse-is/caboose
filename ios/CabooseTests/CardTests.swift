import Foundation
import Testing
@testable import Caboose

/// `cards.json` is what both apps make of the same cards. The Android app wrote the `to` of each case.
struct CardTests {
    private func check(_ name: String, _ to: (JSON) async throws -> JSON) async throws {
        let all = try #require(vectors("cards")[name]?.items)
        #expect(!all.isEmpty)
        for c in all { let now = try await to(c); #expect(alike(now) == alike(c["to"]!), "\(c["from"]?.encoded ?? c.encoded)\nnow  \(now.encoded)\nwant \(c["to"]!.encoded)") }
    }
    /// 1 and 1.0 are one number, and the order of the fields does not matter.
    private func alike(_ j: JSON) -> JSON {
        if let d = j.double { return .of(d == 0 ? 0 : d) }
        return j.items.map { .array($0.map(alike)) } ?? j.fields.map { .object($0.map { .init($0.key, alike($0.value)) }.sorted { $0.key < $1.key }) } ?? j
    }
    private func texts(_ j: JSON?) -> [String] { j?.items?.map { $0.text ?? "" } ?? [] }
    private func numbers(_ j: JSON?) -> [Double] { j?.items?.compactMap(\.double) ?? [] }
    private func list(_ l: [String]) -> JSON { .array(l.map(JSON.string)) }
    private let english = Locale(identifier: "en_US")

    private func read(_ c: Card) -> [JSON.Field] {
        var out: [JSON.Field] = [.init("text", .string(Cards.words(of: c))), .init("summary", .string(Cards.summary(c))), .init("picked", list([[0], Array(0..<12)].compactMap { Cards.picked(c, $0) }))]
        if case .chart(let h) = c {
            out += [.init("markdown", .string(h.markdown(english))), .init("values", .array(h.series.indices.map { s in list(h.x.indices.map { h.value($0, s, english) }) })), .init("against", list(h.x.indices.map { h.against($0, 0, english) })),
                    .init("orders", .array([.value(down: true), .value(down: false), .name(down: false)].map { .array(h.order($0).map(JSON.int)) }))]
        }
        if case .table(let t) = c { out.append(.init("chart", ChartData.of(t).map { Cards.json(.chart($0)) } ?? .null)) }
        if case .note(let n) = c, let l = n.link { out += [.init("link", .string(l.shown)), .init("warn", .bool(l.warn))] }
        return out
    }
    @Test func whatAModelSendsBecomesTheSameCard() async throws {
        try await check("calls") { c in
            let trust = Cards.Trust(c["steps"]?.fields?.map { Step(id: "1", tool: $0.key, arguments: "", state: $0.value.text == "done" ? .done : .failed) } ?? []), from = c["from"]!.text!
            var turn = Cards.Turn()
            turn.found = FoundLinks.Known(texts(c["found"]).map { .init(url: $0, from: .page) })
            let out = turn.handle(from, trust)
            guard let kept = out.kept, case .shown(let card) = Cards.load(kept) else {
                let again = turn.handle(from, trust)
                return .obj(("result", .string(out.result)), ("again", .string(again.result)), ("text", again.text.map(JSON.string) ?? .null))
            }
            return .object([.init("result", .string(out.result)), .init("card", Cards.json(card))] + read(card))
        }
    }
    @Test func whatIsKeptIsShownAgain() async throws { try await check("stored") { c in switch Cards.load(c["from"]!.text!) { case .text(let t): .obj(("text", .string(t))); case .shown(let card): Cards.json(card) } } }
    @Test func aTableIsAChart() async throws { try await check("tables") { c in ChartData.of(cols: texts(c["cols"]), rows: c["rows"]!.items!.map(texts)).map { Cards.json(.chart($0)) } ?? .null } }
    @Test func aCardInWordsIsFound() async throws {
        try await check("texts") { c in
            let t = c["from"]!.text!, hits = CardText.find(t)
            return .obj(("cards", .array(hits.map { .object($0.card) })), ("without", .string(CardText.without(t, hits))), ("soFar", .string(CardText.soFar(t))), ("said", said(CardText.sayable(t, done: false))), ("saidAtEnd", said(CardText.sayable(t, done: true))))
        }
    }
    private func said(_ s: (text: String, free: Int)) -> JSON { .array([.string(s.text), .int(s.free)]) }
    @Test func anAnswerGetsTheCardItSpeaksOf() async throws {
        try await check("answers") { c in
            var net = CardNet(on: true, question: c["question"]!.text!)
            for call in texts(c["calls"]) { _ = net.turn.handle(call, Cards.Trust()) }
            let e = await net.end(c["from"]!.text!, Cards.Trust()) { _, _, _ in .missing }
            return .obj(("cards", .array(e.cards.compactMap(JSON.parse))), ("text", e.text.map(JSON.string) ?? .null), ("calls", .array(e.calls.compactMap(JSON.parse))), ("note", .string(e.note)))
        }
    }
    @Test func aColumnTellsWhatItsPointsMean() async throws {
        try await check("columns") { let r = ChartNumbers.column(texts($0["from"])); return .obj(("values", .array(r.values.map { $0.map(JSON.of) ?? .null })), ("unit", .string(r.unit)), ("mixed", .bool(r.mixed))) }
    }
    @Test func anAxisHasRoundSteps() async throws { try await check("scales") { let s = ChartScale(numbers($0["from"]), base: $0["base"]!.flag!); return .array(([s.lo, s.hi] + s.steps).map(JSON.of)) } }
    @Test func timeGoesFromLeftToRight() async throws { try await check("ordered") { .bool(ChartData.ordered(texts($0["from"]))) } }
    @Test func valuesAreWrittenAlike() async throws { try await check("decimals") { .int(ChartNumbers.decimals(numbers($0["from"]))) } }
}
