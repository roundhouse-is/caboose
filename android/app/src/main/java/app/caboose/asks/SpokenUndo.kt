package app.caboose.asks

import app.caboose.net.Decide
import app.caboose.net.Scored
import app.caboose.net.Word
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Whether words in Live take back the last thing that was done in it. Only asked while there is such a thing. The same words in both apps. */
object SpokenUndo {
    const val QUESTION = "A voice assistant has just done \"did\" for the person, and they now say \"said\". Do they ask to take exactly that back, such as \"undo that\", \"take it out again\" or \"no, that was wrong, remove it\"? Answer no when they want something else, another change, or to undo another thing."
    private const val AT = 0.6
    private const val WAIT_MS = 1_500L
    private const val WORD_WAIT_MS = 4_000L

    /** [did] is the name of the tool in the app's own words, never a text that somebody else wrote. */
    suspend fun ask(did: String, said: String, decide: suspend (JsonObject, JsonObject, Long) -> Scored, word: suspend (String, String, Long) -> Word?): Boolean {
        if (said.isBlank()) return false
        val state = buildJsonObject { put("did", did); put("said", said.take(500)) }
        // The quick one alone says no, so an ordinary request waits only for that.
        val got = decide(buildJsonObject { put("undo", Decide.noul(QUESTION)) }, state, WAIT_MS)
        if (got is Scored.Of && (got.p("undo") ?: 0.0) < AT || got == Scored.Silent) return false
        return word(QUESTION, state.toString(), WORD_WAIT_MS) == Word.Yes
    }
}
