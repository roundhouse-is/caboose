package app.caboose.realtime

import app.caboose.net.Decide
import app.caboose.net.Scored
import app.caboose.net.Word
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * What words said during a look-up are for it: they only call it [OFF], they name what is wanted [INSTEAD], they ask for [MORE], or they are
 * [NOTHING] to the assistant.
 */
enum class Meant { OFF, INSTEAD, MORE, NOTHING }

/**
 * What the person means who speaks while `ask` still looks something up. The decision model says it, else the chat model. Without a clear
 * answer in time it is one more question: the first is still answered, and the new words after it. The same words in both apps, see
 * `realtime.json`.
 */
object RtMeant {
    const val NAME = "meant"
    const val QUESTION = "A voice assistant is still looking up what the person asked, see \"asked\". Meanwhile the microphone heard the words in \"said\". What are they?"
    val OPTIONS = linkedMapOf(
        "off" to "The person calls the look-up off: it should stop, or is not needed any more",
        "wrong" to "The person says that the request was wrong or misheard, and what they meant",
        "more" to "The person has another question or task for the assistant, about the same or about something else",
        "nothing" to "A remark, a filler, thanks, or words to somebody else, with no request to the assistant",
    )
    /**
     * The chance from which a look-up is off, and from which words are dropped. A look-up that ends by
     * mistake loses its answer, and one that goes on by mistake only says more than was wanted, so the first is higher.
     */
    const val OFF_AT = 0.75
    const val NOTHING_AT = 0.5
    /** The chance from which words that end a look-up say what is wanted instead. */
    const val WRONG_AT = 0.4
    const val IS_OFF = "The assistant is busy with \"asked\". The person now says \"said\". Is \"said\" a wish to stop or drop the first request, such as \"Stop\", \"Never mind\" or \"No, I meant the other one\"? Answer no when it is one more question or task, or a remark."
    const val IS_INSTEAD = "The assistant was busy with \"asked\" and is told to drop it by \"said\". Does \"said\" also name what the person wants instead, such as \"No, I meant the other one\"? Answer no when it only stops, such as \"Stop\" or \"Never mind\"."
    const val IS_NOTHING = "The assistant is busy with \"asked\". The microphone now hears \"said\". Is \"said\" something that needs no answer and no action, such as a remark, a filler, thanks or words to another person? Answer no when it is a question or a task."

    suspend fun ask(asked: String, said: String, decide: suspend (JsonObject, JsonObject, Long) -> Scored, word: suspend (String, String, Long) -> Word?): Meant {
        if (said.isBlank()) return Meant.NOTHING
        val state = buildJsonObject { put("asked", asked.take(1_500)); put("said", said.take(1_500)) }
        return when (val got = decide(buildJsonObject { put(NAME, Decide.choice(QUESTION, OPTIONS)) }, state, RtOwes.WAIT_MS)) {
            is Scored.Of -> got.odds(NAME).orEmpty().let { p ->
                if ((p["off"] ?: 0.0) + (p["wrong"] ?: 0.0) >= OFF_AT) { if ((p["wrong"] ?: 0.0) >= WRONG_AT) Meant.INSTEAD else Meant.OFF } else if ((p["nothing"] ?: 0.0) >= NOTHING_AT) Meant.NOTHING else Meant.MORE
            }
            Scored.Silent -> Meant.MORE
            Scored.Missing, Scored.Unread -> when {
                word(IS_OFF, state.toString(), RtOwes.WORD_WAIT_MS) == Word.Yes ->
                    if (word(IS_INSTEAD, state.toString(), RtOwes.WORD_WAIT_MS) == Word.No) Meant.OFF else Meant.INSTEAD
                word(IS_NOTHING, state.toString(), RtOwes.WORD_WAIT_MS) == Word.Yes -> Meant.NOTHING
                else -> Meant.MORE
            }
        }
    }
}
