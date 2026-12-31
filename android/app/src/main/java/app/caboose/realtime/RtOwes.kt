package app.caboose.realtime

import app.caboose.net.Decide
import app.caboose.net.Scored
import app.caboose.net.Word
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Whether an answer in Live only promises to look something up, claims an action that never ran, or answers a substantive reasoning/knowledge
 * question directly without calling `ask`. Small voice models say "Let me check your calendar" or answer calculations/facts themselves and call
 * nothing. It is asked about an answer without a call, whoever made the model, while its sound plays, and a no changes nothing. The decision
 * model says it, else the chat model. An answer that asks the person something waits for them, and owes nothing. That is a question of its
 * own: a small chat model that had both in one took nearly every question back for a promise. The third is about an answer that says it did
 * something: nothing ran, so it is not true, and the call it left out is made. Asked with the first one, such an answer was taken for a true
 * one 9 times out of 10. The fourth checks substantive reasoning/knowledge answers with a higher threshold so small talk, fillers and stops
 * stay local. The same words in both apps, see `realtime.json`.
 */
object RtOwes {
    const val NAME = "owes"
    const val WAITS_NAME = "waits"
    const val CLAIMS_NAME = "claims"
    const val REASONING_NAME = "reasoning"
    const val AT = 0.5
    const val REASONING_AT = 0.6
    const val WAIT_MS = 3_000L
    const val WORD_WAIT_MS = 5_000L
    const val QUESTION = "This is what a voice assistant said to a person, and it did nothing else. Does it still owe the person a look-up or an action, such as in their calendar, mail, messages, alarms or on the web? It does also when it says that it cannot do it, or only says the person's request or question back."
    const val WAITS = "What kind of sentence is this? Answer yes when the assistant asks the person for a choice, a missing detail or permission, such as \"Which one?\", \"At what time?\" or \"Shall I send it?\". Answer no when it repeats a question about facts, such as \"What is on your calendar?\", \"Do you have new mail?\" or \"When does it open?\", and when it says what it does or cannot do."

    const val CLAIMS = "Does the assistant say that it has just done something for the person, such as set, added, moved, deleted or sent something?"
    const val REASONING = "This is what a person asked (when present) and what a voice assistant answered without calling any tool. Is this a substantive request needing reasoning, calculation, planning, general knowledge or current facts that the assistant answered directly? Answer yes for things like math, explanations, plans or factual answers, even when confident. Answer no for greetings, thanks, short social replies, fillers, stopping, or clarifying questions."

    /** [claims]: only the last question, for a model that has shown that it calls by itself. [person] is blank where nobody wrote the words down. Without a clear answer in time the talk goes on as it is. */
    suspend fun ask(person: String, answer: String, claims: Boolean = false, decide: suspend (JsonObject, JsonObject, Long) -> Scored, word: suspend (String, String, Long) -> Word?): Boolean {
        val state = buildJsonObject { if (person.isNotBlank()) put("person", person.take(1_500)); put("assistant", answer.take(1_500)) }
        return when (val said = decide(buildJsonObject { if (!claims) { put(NAME, Decide.noul(QUESTION)); put(WAITS_NAME, Decide.noul(WAITS)); put(REASONING_NAME, Decide.noul(REASONING)) }; put(CLAIMS_NAME, Decide.noul(CLAIMS)) }, state, WAIT_MS)) {
            is Scored.Of -> {
                val notWaiting = (said.p(WAITS_NAME) ?: 1.0) < AT
                !claims && notWaiting && ((said.p(NAME) ?: 0.0) >= AT || (said.p(REASONING_NAME) ?: 0.0) >= REASONING_AT) ||
                    (said.p(CLAIMS_NAME) ?: 0.0) >= AT
            }
            Scored.Silent -> false
            Scored.Missing, Scored.Unread -> when {
                claims -> word(CLAIMS, state.toString(), WORD_WAIT_MS) == Word.Yes
                word(QUESTION, state.toString(), WORD_WAIT_MS) == Word.Yes ->
                    word(WAITS, state.toString(), WORD_WAIT_MS) == Word.No || word(CLAIMS, state.toString(), WORD_WAIT_MS) == Word.Yes
                word(CLAIMS, state.toString(), WORD_WAIT_MS) == Word.Yes -> true
                else -> word(REASONING, state.toString(), WORD_WAIT_MS) == Word.Yes && word(WAITS, state.toString(), WORD_WAIT_MS) == Word.No
            }
        }
    }
}
