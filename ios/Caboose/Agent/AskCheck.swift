import Foundation

/// Quiet check before showing an approval card for a change-making tool, dropping calls the user's message did not ask for.
/// Shared vectors live in `ask-check.json`. Fails open on any missing, silent or unsure answer so Invariant 4 stays intact.
nonisolated enum AskCheck {
    static let name = "asked"
    static let dropBelow = 0.1
    static let seconds = 3.0
    static let wordSeconds = 5.0
    static let question = Question(
        name: name,
        words: "Did the user ask for or agree to this action? Answer yes if they asked for it, agreed to an offer of it, or gave details to do it. Answer no if their message is a greeting, plain chat, or did not ask for this action."
    )
    static let skipResult = "Skipped: the user's message did not ask for this action. Reply to the user in words without calling tools."

    static func state(message: String, previous: String = "", tool: String, summary: String) -> JSON {
        var fields: [JSON.Field] = [.init("message", .string(String(message.prefix(1_500))))]
        let prev = previous.trimmingCharacters(in: .whitespacesAndNewlines)
        if !prev.isEmpty { fields.append(.init("previous", .string(String(prev.prefix(800))))) }
        fields.append(.init("tool", .string(tool)))
        fields.append(.init("summary", .string(String(summary.prefix(600)))))
        return .object(fields)
    }

    static func drop(_ scored: Scored) -> Bool {
        guard let p = scored.chance(name) else { return false }
        return p < dropBelow
    }

    static func drop(_ word: DecideWord?) -> Bool { word == .no }

    static func allow(
        message: String,
        previous: String = "",
        tool: String,
        summary: String,
        unrestrained: Bool,
        decide: ([Question], JSON, Double) async -> Scored,
        word: (String, String, Double) async -> DecideWord?
    ) async -> Bool {
        guard !message.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else { return true }
        let st = state(message: message, previous: previous, tool: tool, summary: summary)
        let said = await decide([question], st, seconds)
        switch said {
        case .of:
            return !drop(said)
        case .silent:
            return true
        case .missing, .unread:
            guard unrestrained else { return true }
            return !drop(await word(question.words, st.encoded, wordSeconds))
        }
    }
}
