package app.caboose.agent

import app.caboose.net.ChatEvent
import app.caboose.net.Rh
import app.caboose.net.RhException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * The last request of a turn that has no answer yet: its tool rounds are used up, or the model went quiet after its tools.
 * The tools stay in the request with `tool_choice: none`. They sit at the head of the prompt, so leaving them out would make
 * the gateway read the whole chat again.
 */
object Closing {
    /** A user message, because some chat templates refuse a system message after the first one. It is not stored. */
    const val ASK = "[No more tool calls in this reply. Answer the user now from what you have. Say what was done and what was not done. Do not claim anything a tool result does not confirm. Keep to the language the user writes in.]"

    /** Sends the request and passes on what comes back, except tool calls. When no words come, the app says what it knows itself, and this is false. */
    suspend fun run(
        rh: Rh, model: String, msgs: List<JsonElement>, tools: JsonArray?, session: String, intent: String, maxOut: Int?,
        steps: List<ToolStep>, on: suspend (ChatEvent) -> Unit,
    ): Boolean {
        val all = JsonArray(msgs + buildJsonObject { put("role", "user"); put("content", ASK) })
        var said = false
        suspend fun ask(t: JsonArray?) = rh.chat(model, all, t, session, intent, maxOut, toolChoice = "none") { ev ->
            if (ev is ChatEvent.Delta && ev.text.isNotBlank()) said = true else if (ev is ChatEvent.Unsaid) said = false
            if (ev !is ChatEvent.Calls) on(ev)
        }
        var why = ""
        try { ask(tools) } catch (e: RhException) {
            if (e is app.caboose.net.SameSign) throw e
            if (said) throw e
            // A server that does not know tool_choice, or a chat that no longer fits with the tools.
            try { if (e.code == 400 && tools != null) ask(null) else throw e } catch (e: RhException) { if (e is app.caboose.net.SameSign || said) throw e; why = e.message.orEmpty() }
        }
        if (!said) on(ChatEvent.Delta(fallback(steps, why)))
        return said
    }

    fun fallback(steps: List<ToolStep>, why: String = ""): String {
        fun names(of: List<ToolStep>) = of.map { it.name }.distinct().joinToString(", ")
        val (ok, not) = steps.partition { it.status == "done" }
        return buildString {
            append("I stopped before I had an answer.")
            if (ok.isNotEmpty()) append(" These steps ran: ").append(names(ok)).append('.')
            if (not.isNotEmpty()) append(" These did not: ").append(names(not)).append('.')
            if (why.isNotBlank()) append(" The server said: ").append(why.trim().trimEnd('.')).append('.')
            append(" Ask me to go on.")
        }
    }
}
