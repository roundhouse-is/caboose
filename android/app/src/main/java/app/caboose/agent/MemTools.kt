package app.caboose.agent

import app.caboose.mem.MemException
import app.caboose.mem.MemHub
import app.caboose.net.RhException
import kotlinx.serialization.json.*

/** Mem tool names carry the same server prefix as MCP tools, so permissions and planning treat Mem as one more connection. */
object MemTools {
    const val GROUP = "Nowledge Mem"
    const val SEARCH = "nowledge_mem__search"
    const val SAVE = "nowledge_mem__save"
    val names = listOf(SEARCH, SAVE)

    private fun schema(prop: String, desc: String) = buildJsonObject {
        put("type", "object")
        put("properties", buildJsonObject { put(prop, buildJsonObject { put("type", "string"); put("description", desc) }) })
        put("required", JsonArray(listOf(JsonPrimitive(prop))))
    }

    private fun fail(e: MemException): Nothing = throw RhException(when (e.kind) {
        MemException.Kind.KeyRefused -> "Mem refused the key."
        MemException.Kind.Unreachable -> "Mem did not answer."
        MemException.Kind.Failed -> e.message.orEmpty()
    })

    /** Offered only while the global switch is on. Defaults: search Auto, save Ask. */
    fun defs(): List<ToolDef> = listOf(
        ToolDef(SEARCH, "Nowledge Mem/search", "Search the user's Nowledge Mem for memories, decisions and notes.",
            schema("query", "What to look for"), "remote", "auto", GROUP) { a, env ->
            val q = a["query"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val hits = try { MemHub.call(env.prefs.value) { it.search(q, 5) } } catch (e: MemException) { fail(e) }
            if (hits.isEmpty()) "No matching memories." else hits.joinToString("\n") { "- " + (if (it.title.isNotBlank()) it.title + ": " else "") + it.content.take(400) }
        },
        ToolDef(SAVE, "Nowledge Mem/save", "Save one lasting fact, preference or decision to the user's Nowledge Mem.",
            schema("content", "The memory, one or two sentences"), "remote", "ask", GROUP) { a, env ->
            val c = a["content"]?.jsonPrimitive?.contentOrNull.orEmpty().trim()
            if (c.isEmpty()) throw RhException("Nothing to save.")
            try { MemHub.call(env.prefs.value) { it.save(c) } } catch (e: MemException) { fail(e) }
            "Saved to Mem."
        },
    )
}
