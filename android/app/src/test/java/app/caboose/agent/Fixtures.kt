package app.caboose.agent

import app.caboose.net.RhModel
import app.caboose.net.parseModels
import kotlinx.serialization.json.JsonObject

object Fixtures {
    /** A trimmed, synthetic copy of the gateway's /v1/models shape. */
    fun models(): List<RhModel> = parseModels(Fixtures::class.java.getResource("/models.json")!!.readText())

    fun tool(name: String, group: String = "Built in", label: String = name, description: String = "") =
        ToolDef(name, label, description, JsonObject(emptyMap()), "read", "auto", group) { _, _ -> "" }

    val builtins = listOf("web_search", "web_fetch", "code_run", "memory_save", "memory_search", "image_generate", "calendar_add", "calendar_change",
        "alarm_set", "timer_set", "message_draft", "open_url", "device_info", "ui_show").map { tool(it, if (it in listOf("calendar_add", "calendar_change", "alarm_set", "timer_set", "message_draft", "open_url")) "Phone" else "Built in") }

    /** The tools of a chat whose messages were all judged by the word rules, as when no decision model answers. */
    fun byWords(all: List<ToolDef>, texts: List<String>, b: Budget, extra: Set<String> = emptySet()) =
        planTools(all, b, extra + texts.flatMap { ruleHits(all, it) })
}
