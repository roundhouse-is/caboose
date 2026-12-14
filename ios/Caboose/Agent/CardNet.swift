import Foundation

/// What the app does for one answer when the model did not call `ui_show` for its chart: it draws the card that stands in the answer as JSON,
/// or the numbers of its table. An answer that speaks of a chart that is not there says so.
nonisolated struct CardNet {
    struct End: Equatable {
        /// The cards to show, as they are kept.
        var cards: [String] = []
        /// The answer without them. Nil when it stays as it is.
        var text: String?
        /// The arguments that were in it.
        var calls: [String] = []
        var note = ""
    }

    /// False where no card can be shown.
    let on: Bool
    var turn = Cards.Turn()
    private let question: String, wantsJSON: Bool
    private var tried = false
    /// What the decision model said of the last answer, so it is asked once for each.
    private var judged: (answer: String, claim: Claim)?

    init(on: Bool, question: String) { self.on = on; self.question = question; wantsJSON = Self.wantsJSON(question) }
    /// What a person who asks for JSON gets is JSON.
    static func wantsJSON(_ question: String) -> Bool { question.localizedCaseInsensitiveContains("json") }

    static let note = "No chart was drawn for this answer."
    /// A user message, as `Prompt.closing` is, and not stored either.
    static let again = "[No chart was drawn. Call ui_show now, in this form: \(Cards.example) Then answer the user as if this was the first answer, in the language the user writes in.]"

    typealias Decide = ([Question], JSON, Double) async -> Scored
    /// Whether the user `asked` to compare amounts or to see them, whether a chart or picture was asked for in as many words (`wants`), whether
    /// the answer `said` that there is one, and whether it says that it is `missing`. The questions and the limit are those of Android.
    struct Claim: Equatable {
        var asked = false, wants = false, missing = false, said = false

        static let limit = 0.6, seconds = 2.0
        static let questions = [
            Question(name: "asked", words: "Does the message ask to compare amounts, to see how they changed, or to see them as a chart, plot or other picture?"),
            Question(name: "wants", words: "Does the message ask for a chart, graph, plot or diagram, or to visualize or draw something?"),
            Question(name: "missing", words: "Does the answer say that a chart, graph or plot could not be drawn, shown or made?"),
            Question(name: "said", words: "Does the answer say that it contains or shows a chart, graph, plot or diagram?"),
        ]
    }
    private mutating func judge(_ answer: String, _ decide: Decide) async -> Claim {
        if let judged, judged.answer == answer { return judged.claim }
        let r = await decide(Claim.questions, .obj(("message", .string(String(question.prefix(800)))), ("answer", .string(String(answer.prefix(1_200))))), Claim.seconds)
        func yes(_ name: String) -> Bool { (r.chance(name) ?? 0) >= Claim.limit }
        let claim = Claim(asked: yes("asked"), wants: yes("wants"), missing: yes("missing"), said: yes("said"))
        judged = (answer, claim)
        return claim
    }
    /// An answer without numbers costs no question.
    private static func few(_ answer: String) -> Bool { answer.matches(of: /\d[\d.,]*/).count < 3 }

    static let drawn = "\n[The app has drawn this in the chat. Do not write its data again.]", toDraw = "\n[Code cannot draw here. For a chart, call ui_show with the numbers.]"
    private static let library = Pattern(#"\b(matplotlib|pyplot|plotly|seaborn|altair|bokeh|pygal|turtle|chart\.js|d3)\b"#, .caseInsensitive)
    /// A finished script: the cards it printed, as they are kept, and a line for the model after its result.
    mutating func printed(_ tool: String, _ arguments: String, _ result: String, _ trust: Cards.Trust) -> (cards: [String], line: String) {
        guard on, tool == CodeRun.name else { return ([], "") }
        let draws = Self.library.matches(arguments)
        if draws { tried = true }
        var cards: [String] = []
        if !result.hasPrefix("Error:"), !wantsJSON { for h in CardText.find(result) { if let k = turn.handle(JSON.object(h.card).encoded, trust).kept { cards.append(k) } } }
        return (cards, !cards.isEmpty ? Self.drawn : draws ? Self.toDraw : "")
    }

    /// The chart that was asked for may stand in a document of this answer, unless one was refused.
    private func stands(_ inDocument: Bool) -> Bool { inDocument && !turn.failedChart }

    /// The answer is whole. The decision model is asked about one with numbers, and only then.
    mutating func end(_ answer: String, _ trust: Cards.Trust, inDocument: Bool = false, _ decide: Decide) async -> End {
        guard on, !answer.isBlank, !(wantsJSON && answer.contains("{")) else { return End() }
        var out = End(), taken: [CardText.Hit] = []
        for hit in wantsJSON ? [] : CardText.find(answer) {
            let call = JSON.object(hit.card).encoded, o = turn.handle(call, trust)
            guard o.result == "shown" else { continue }
            taken.append(hit); out.calls.append(call)
            if let k = o.kept { out.cards.append(k) }
        }
        if !taken.isEmpty { out.text = CardText.without(answer, taken) }
        if turn.charts || stands(inDocument) { return out }
        let table = Self.chart(in: answer) ?? turn.table.flatMap(ChartData.of), owed = turn.failedChart
        let says = (owed ? table != nil : table == nil && Self.few(answer)) ? Claim() : await judge(answer, decide)
        if owed || says.asked || says.said, let table, let k = turn.handle(Cards.json(.chart(table)).encoded, trust).kept { out.cards.append(k) } else if owed || says.said, !says.missing { out.note = Self.note }
        return out
    }

    /// One more try in the same turn, once, for an answer without its chart: the chart was refused and the model went on in words, or one was
    /// asked for and it never sent any. Not when it tried again by itself, or when the numbers stand in a table that `end` can draw. Returns what the model is told. `answer` is then taken back, as it speaks of a
    /// fault that may be gone.
    mutating func again(_ answer: String, inDocument: Bool = false, _ decide: Decide) async -> String? {
        guard on, !tried, !wantsJSON, !turn.charts, !stands(inDocument), turn.failures < 2, turn.table == nil, Self.chart(in: answer) == nil, CardText.find(answer).isEmpty else { return nil }
        if !turn.failedChart {
            if Self.few(answer) { return nil }
            let c = await judge(answer, decide)
            guard c.said || c.wants || (c.asked && c.missing) else { return nil }
        }
        tried = true
        return Self.again
    }

    /// The first table of an answer that has names with numbers.
    static func chart(in answer: String) -> Card.Chart? {
        guard answer.contains("|") else { return nil }
        return Markdown.blocks(answer).lazy.compactMap { if case .table(let cols, let rows, _) = $0 { chart(cols, rows) } else { nil } }.first
    }
    static func chart(_ cols: [String], _ rows: [[String]]) -> Card.Chart? {
        func bare(_ s: String) -> String { Markdown.spans(s).map(\.text).joined().replacingOccurrences(of: "\n", with: " ").trimmingCharacters(in: .whitespacesAndNewlines) }
        return ChartData.of(cols: cols.map(bare), rows: rows.map { $0.map(bare) })
    }
}
