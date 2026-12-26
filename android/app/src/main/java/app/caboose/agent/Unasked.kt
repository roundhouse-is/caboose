package app.caboose.agent

import app.caboose.browser.BrowserTools
import app.caboose.documents.DocWrite
import app.caboose.folders.FolderTool
import app.caboose.net.Decide
import app.caboose.net.Scored
import app.caboose.net.Word
import app.caboose.notforme.NotForMeTool
import app.caboose.shop.ShopTool
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/**
 * Around a turn that the app started by itself, because a voice model owed a look-up, see [app.caboose.realtime.RtOwes]. The question of that
 * turn is the model's, so it is no word of the person: what changes something then needs their own words in [said], or their tap, also with
 * auto mode on and for a tool that is always allowed. [said] is blank where nobody wrote the words down.
 */
class Unasked(val said: String) : AbstractCoroutineContextElement(Unasked) {
    companion object Key : CoroutineContext.Key<Unasked> {
        const val SURE = 0.5
        private val saves = setOf("memory_save", DocWrite.NAME, NotForMeTool.NAME)

        suspend fun now(): Unasked? = currentCoroutineContext()[Unasked]

        /** Whether [def] with [args] changes something here or at a service. The browser asks for each step by itself. */
        fun changes(def: ToolDef, guard: ToolDef?, args: JsonObject): Boolean {
            val action = (args["action"] as? JsonPrimitive)?.contentOrNull.orEmpty().trim().lowercase()
            return when (def.name) {
                BrowserTools.OPEN -> false
                FolderTool.NAME -> action != "read"
                ShopTool.NAME -> action == "track"
                else -> def.name in saves || def.defaultPerm == "ask" && def.reads != true || guard?.defaultPerm == "ask"
            }
        }
    }

    /** Whether the person's own words asked for this action, or agreed to it after the answer [before]. Only a clear yes counts: without one they are asked. */
    suspend fun asked(before: String, tool: String, summary: String, decide: suspend (JsonObject, JsonObject, Long) -> Scored, word: suspend (String, String, Long) -> Word?): Boolean {
        if (said.isBlank()) return false
        val state = AskCheck.state(said, before, tool, summary)
        return when (val got = decide(AskCheck.questions(), state, AskCheck.WAIT_MS)) {
            is Scored.Of -> (got.p(AskCheck.NAME) ?: 0.0) >= SURE
            Scored.Silent -> false
            Scored.Missing, Scored.Unread -> word(AskCheck.QUESTION, state.toString(), AskCheck.WORD_WAIT_MS) == Word.Yes
        }
    }
}
