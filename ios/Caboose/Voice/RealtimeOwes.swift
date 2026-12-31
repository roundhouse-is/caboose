import Foundation

/// Whether an answer in Live only promises to look something up. Small voice models say "Let me check your calendar" and call nothing. It is
/// asked about an answer without a call, whoever made the model, while its sound plays, and a no changes nothing. The decision model says it,
/// else the chat model. An answer that asks the person something waits for them, and owes nothing. That is a question of its own: a small chat
/// model that had both in one took nearly every question back for a promise. The third is about an answer that says it did something: nothing
/// ran, so it is not true, and the call it left out is made. Asked with the first one, such an answer was taken for a true one 9 times out of
/// 10. The same words in both apps, see `realtime.json`.
nonisolated enum RealtimeOwes {
    static let at = 0.5, reasoningAt = 0.6, seconds = 3.0, wordSeconds = 5.0
    static let question = Question(
        name: "owes",
        words: "This is what a voice assistant said to a person, and it did nothing else. Does it still owe the person a look-up or an action, such as in their calendar, mail, messages, alarms or on the web? It does also when it says that it cannot do it, or only says the person's request or question back."
    )
    static let waits = Question(
        name: "waits",
        words: "What kind of sentence is this? Answer yes when the assistant asks the person for a choice, a missing detail or permission, such as \"Which one?\", \"At what time?\" or \"Shall I send it?\". Answer no when it repeats a question about facts, such as \"What is on your calendar?\", \"Do you have new mail?\" or \"When does it open?\", and when it says what it does or cannot do."
    )

    static let claims = Question(name: "claims", words: "Does the assistant say that it has just done something for the person, such as set, added, moved, deleted or sent something?")

    static let reasoning = Question(
        name: "reasoning",
        words: "This is what a person asked (when present) and what a voice assistant answered without calling any tool. Is this a substantive request needing reasoning, calculation, planning, general knowledge or current facts that the assistant answered directly? Answer yes for things like math, explanations, plans or factual answers, even when confident. Answer no for greetings, thanks, short social replies, fillers, stopping, or clarifying questions."
    )

    /// `claims`: only the claim question, for a model that has shown that it calls by itself. `person` is blank where nobody wrote the words down. Without a clear answer in time the talk goes on as it is.
    static func ask(_ person: String, _ answer: String, claims only: Bool = false, decide: ([Question], JSON, Double) async -> Scored, word: (String, String, Double) async -> DecideWord?) async -> Bool {
        let state = JSON.object((person.isBlank ? [] : [.init("person", .string(String(person.prefix(1_500))))]) + [.init("assistant", .string(String(answer.prefix(1_500))))])
        let said = await decide(only ? [claims] : [question, waits, claims, reasoning], state, seconds)
        switch said {
        case .of:
            let waitsForPerson = (said.chance(waits.name) ?? 1) >= at
            if (said.chance(question.name) ?? 0) >= at && !waitsForPerson { return true }
            if (said.chance(claims.name) ?? 0) >= at { return true }
            if !only, !waitsForPerson, (said.chance(reasoning.name) ?? 0) >= reasoningAt { return true }
            return false
        case .silent: return false
        case .missing, .unread:
            if only { return await word(claims.words, state.encoded, wordSeconds) == .yes }
            if await word(question.words, state.encoded, wordSeconds) == .yes {
                if await word(waits.words, state.encoded, wordSeconds) == .no { return true }
                return await word(claims.words, state.encoded, wordSeconds) == .yes
            }
            if await word(claims.words, state.encoded, wordSeconds) == .yes { return true }
            guard await word(reasoning.words, state.encoded, wordSeconds) == .yes else { return false }
            return await word(waits.words, state.encoded, wordSeconds) == .no
        }
    }
}
