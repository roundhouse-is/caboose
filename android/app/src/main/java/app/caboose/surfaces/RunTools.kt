package app.caboose.surfaces

import android.content.Context
import android.content.SharedPreferences
import app.caboose.agent.Caps
import app.caboose.agent.ToolDef
import app.caboose.agent.ToolNames
import app.caboose.browser.BrowserTools
import app.caboose.mail.MailTools
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * The tools each scheduled run may use: exactly those its draft showed. A run saved before this was kept has none noted,
 * may use any tool, and its details say so.
 */
class RunTools(private val sp: SharedPreferences) {
    /**
     * [prompt] is a hash, so a list never passes to another run that was restored under the same id. [helpers] says that the list was
     * made when it already held for the helpers of `delegate` too.
     */
    @Serializable
    private data class Grant(val prompt: Int, val tools: Set<String>, val helpers: Boolean = false)

    fun of(id: Long, prompt: String): Set<String>? = sp.getString("$id", null)?.let { read(it, prompt) }

    fun set(id: Long, prompt: String, tools: Set<String>?) = sp.edit().apply {
        if (tools == null) remove("$id") else putString("$id", write(prompt, tools))
    }.apply()

    companion object {
        fun write(prompt: String, tools: Set<String>) = Json.encodeToString(Grant(prompt.hashCode(), tools, helpers = true))
        fun read(raw: String, prompt: String): Set<String>? = runCatching { Json.decodeFromString<Grant>(raw) }.getOrNull()?.takeIf { it.prompt == prompt.hashCode() }?.let { if (it.helpers) it.tools else before(it.tools) }

        /** A list from when helpers had the web whatever it said: with the web on it the run goes on as it did, and the person can take it out. */
        fun before(tools: Set<String>): Set<String> = if ("delegate" in tools) tools + web else tools
        private val web = listOf("web_search", "web_fetch")

        /** A run never gets a tool that [only] does not name. */
        fun hold(offered: List<ToolDef>, only: Set<String>?): List<ToolDef> = if (only == null) offered else offered.filter { it.name in only }

        fun get(ctx: Context) = RunTools(ctx.applicationContext.getSharedPreferences("run_tools", Context.MODE_PRIVATE))

        /** What a scheduled run can be offered at all, by the same rules as the agent. */
        fun available(all: List<ToolDef>, caps: Caps, level: (ToolDef) -> String): List<ToolDef> = all.filter {
            level(it) != "off" && caps.offers(it.name) &&
                it.name !in Caps.cardTools && it.name !in app.caboose.place.PlaceTools.needScreen && (it.name != "skill" || caps.skills) && MailTools.mayOffer(it.name, caps.email, attended = false)
        }

        /** The tools a draft starts with: those the model named and the run may have. Search gives titles and snippets only, so it brings the reading of a page along. Helpers have only tools of the list, so they bring the web. */
        fun drafted(named: List<String>, choices: Set<String>): Set<String> =
            (named + web.filter { "delegate" in named || "web_search" in named }).filterTo(LinkedHashSet()) { it in choices }

        /** What a run with [tools] will do without a person and what it asks about, under today's settings. Null: no list was kept. */
        fun access(tools: List<ToolDef>?, level: (ToolDef) -> String, auto: Boolean): String {
            val acts = tools?.filter { it.risk == "phone" || it.risk == "remote" }
            val silent = " Auto mode is on, so nothing asks first."
            if (acts == null) return "Any tool it finds a use for." + if (auto) silent else " Actions ask first in a notification, except for tools you always allow."
            if (acts.isEmpty()) return if (tools.all { it.risk == "read" }) "Read only. No sending." else "Reads, and saves to this phone."
            val start = "May touch the phone or another service."
            if (auto) return start + silent
            // The browser asks by itself before it buys, sends or deletes.
            val free = acts.filter { level(it) == "auto" && it.name !in BrowserTools.names }
            return start + when {
                free.isEmpty() -> " Each action asks first in a notification."
                free.size == acts.size -> " Runs without asking: ${free.joinToString(", ") { ToolNames.full(it.label) }}."
                else -> " Runs without asking: ${free.joinToString(", ") { ToolNames.full(it.label) }}. Everything else asks first in a notification."
            }
        }
    }
}
