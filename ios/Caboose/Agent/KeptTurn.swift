import Foundation

/// A picture a tool gave the model, as its mime, the file it is kept in, and the name the result gave it.
nonisolated struct KeptToolPicture: Codable, Equatable { var mime: String, file: String, name: String }

nonisolated struct KeptCall: Codable, Equatable {
    var id: String, name: String, arguments: String, result: String
    var pictures: [KeptToolPicture] = []
    private enum CodingKeys: String, CodingKey { case id, name, arguments, result, pictures }
    init(id: String, name: String, arguments: String, result: String, pictures: [KeptToolPicture] = []) {
        self.id = id; self.name = name; self.arguments = arguments; self.result = result; self.pictures = pictures
    }
    init(from d: Decoder) throws {
        let c = try d.container(keyedBy: CodingKeys.self)
        id = try c.decode(String.self, forKey: .id); name = try c.decode(String.self, forKey: .name)
        arguments = try c.decode(String.self, forKey: .arguments); result = try c.decode(String.self, forKey: .result)
        pictures = try c.decodeIfPresent([KeptToolPicture].self, forKey: .pictures) ?? []
    }
    func encode(to e: Encoder) throws {
        var c = e.container(keyedBy: CodingKeys.self)
        try c.encode(id, forKey: .id); try c.encode(name, forKey: .name); try c.encode(arguments, forKey: .arguments); try c.encode(result, forKey: .result)
        if !pictures.isEmpty { try c.encode(pictures, forKey: .pictures) }
    }
}

/// One round of a turn: what the model wrote before its calls, the calls, and what it was shown for each.
nonisolated struct KeptRound: Codable, Equatable {
    var text = ""
    var calls: [KeptCall]
    /// The reasoning_content of this round, sent back as it came.
    var thought = ""
    /// Those words went to the step list, so the thread does not have them.
    var aside = false
    private enum CodingKeys: String, CodingKey { case text, calls, thought, aside }
    static let notRun = "[Not run. The answer was stopped before this.]"

    init(_ text: String, _ calls: [KeptCall], thought: String = "") { self.text = text; self.calls = calls; self.thought = thought }
    init(from d: Decoder) throws {
        let c = try d.container(keyedBy: CodingKeys.self)
        text = try c.decodeIfPresent(String.self, forKey: .text) ?? ""; calls = try c.decode([KeptCall].self, forKey: .calls); thought = try c.decodeIfPresent(String.self, forKey: .thought) ?? ""
        aside = try c.decodeIfPresent(Bool.self, forKey: .aside) ?? false
    }
    func encode(to e: Encoder) throws {
        var c = e.container(keyedBy: CodingKeys.self)
        try c.encode(text, forKey: .text); try c.encode(calls, forKey: .calls)
        if !thought.isEmpty { try c.encode(thought, forKey: .thought) }
        if aside { try c.encode(aside, forKey: .aside) }
    }
    /// The results come later. A call that never ran keeps a fixed line, because a call without a result is refused.
    init(_ text: String, asking calls: [ToolCall], thought: String = "", aside: Bool = false) { self.init(text, calls.map { KeptCall(id: $0.id, name: $0.name, arguments: Kept.arguments($0.name, $0.arguments), result: Self.notRun) }, thought: thought); self.aside = aside }

    func wire(keepImages: Bool = false, photo: (String) -> String? = { _ in nil }) -> [JSON] {
        [Prompt.calls(text, calls.map { ToolCall(id: $0.id, name: $0.name, arguments: $0.arguments) }, thought: thought)] + calls.map { Prompt.result($0.id, Prompt.withPictures($0.result, $0.pictures, sees: keepImages)) }
            + (keepImages ? [Prompt.pictureMessage(calls.flatMap(\.pictures), photo: photo)].compactMap(\.self) : [])
    }
    var tokens: Int { Budget.tokens(text) + Budget.tokens(thought) + calls.reduce(0) { $0 + Budget.tokens($1.arguments) + Budget.tokens($1.result) + 20 + $1.pictures.count * Budget.photo } }
}

/// The rounds of one finished turn, so that the next turn sends them again as they were and a follow-up question needs no second look.
/// `lead` is what the model wrote in rounds that are no longer kept. See docs/architecture/context-engine.md.
nonisolated struct KeptTurn: Codable, Equatable {
    var lead = ""
    var rounds: [KeptRound]
    /// The reasoning_content of the answer after the rounds.
    var thought = ""
    private enum CodingKeys: String, CodingKey { case lead, rounds, thought }
    /// Stands for an answer that never came. Some chat templates need words between a tool result and the next message of the user.
    static let cut = "[This answer was cut off.]"

    var drew: Bool { rounds.contains { $0.calls.contains { $0.name == "image_generate" } } }
    var tokens: Int { Budget.tokens(thought) + rounds.reduce(0) { $0 + $1.tokens } }
    /// Nothing to send again.
    var isEmpty: Bool { rounds.isEmpty && thought.isEmpty }

    init(lead: String = "", rounds: [KeptRound], thought: String = "") { self.lead = lead; self.rounds = rounds; self.thought = thought }
    init(from d: Decoder) throws {
        let c = try d.container(keyedBy: CodingKeys.self)
        lead = try c.decodeIfPresent(String.self, forKey: .lead) ?? ""; rounds = try c.decode([KeptRound].self, forKey: .rounds); thought = try c.decodeIfPresent(String.self, forKey: .thought) ?? ""
    }
    func encode(to e: Encoder) throws {
        var c = e.container(keyedBy: CodingKeys.self)
        try c.encode(lead, forKey: .lead); try c.encode(rounds, forKey: .rounds)
        if !thought.isEmpty { try c.encode(thought, forKey: .thought) }
    }

    /// Now it is known what became of the call `id` that was cut. False when no such call is here.
    mutating func settle(_ id: String, _ words: String) -> Bool {
        for r in rounds.indices.reversed() { if let c = rounds[r].calls.firstIndex(where: { $0.id == id && $0.result == CutStep.told }) { rounds[r].calls[c].result = words; return true } }
        return false
    }

    /// `answer` as the thread has it, all words of the turn in one, without those that the rounds carry. The breaks between two rounds are
    /// not in them, so only the signs count.
    func rest(_ answer: String) -> String {
        let all = answer.unicodeScalars
        var i = all.startIndex
        for c in ([lead] + rounds.filter { !$0.aside }.map(\.text)).joined().unicodeScalars where !c.properties.isWhitespace {
            while i < all.endIndex, all[i].properties.isWhitespace { i = all.index(after: i) }
            guard i < all.endIndex, all[i] == c else { return answer }
            i = all.index(after: i)
        }
        return String(String(all[i...]).drop(while: \.isWhitespace))
    }

    /// The last rounds that fit in `room` tokens. A round is kept or left out as a whole.
    func last(_ room: Int) -> KeptTurn? {
        var left = room
        let keep = rounds.reversed().prefix { left -= $0.tokens; return left >= 0 }.count
        return keep == 0 && thought.isEmpty ? nil : KeptTurn(lead: lead + rounds.dropLast(keep).filter { !$0.aside }.map(\.text).joined(), rounds: Array(rounds.suffix(keep)), thought: thought)
    }

    /// How much of what tools said stays in a chat: `Budget.part`, so that one long page does not push out what people said.
    /// Past it the oldest go, in one step down to half, because each step makes the server read the chat again from there. `turns` has the
    /// oldest first. With `full` only the newest stays.
    static func fitted(_ turns: [KeptTurn], _ b: Budget, full: Bool = false) -> [KeptTurn?] {
        let share = b.part
        guard let newest = turns.last, full || turns.reduce(0, { $0 + $1.tokens }) > share else { return turns }
        let trimmed = newest.tokens <= share ? newest : newest.last(share)
        var room = full ? 0 : share / 2 - (trimmed?.tokens ?? 0)
        let older = turns.dropLast(), keep = older.reversed().prefix { room -= $0.tokens; return room >= 0 }.count
        return older.enumerated().map { $0.offset < older.count - keep ? nil : $0.element } + [trimmed]
    }
}
