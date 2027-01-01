package app.caboose.agent

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * What each tool does with an address that the model writes into a call, so that none is taken without a decision. A test goes over all
 * tools and fails for one that stands nowhere here. The tools of connected servers are not in it: their address goes to a server that the
 * person added, and what comes back counts as [FoundLinks.From.TOOL].
 */
object LinkFields {
    enum class Rule {
        /** The page is opened and read. The address counts once the page answered, see [FoundLinks]. */
        TRIED,
        /** Taken only when a real source gave it. */
        GIVEN,
        /** Only its site is used, and only one that a source gave. */
        SITE,
        /** Words that stay. An address in them that no source gave is written without its link. */
        PLAIN,
    }

    val all: Map<String, Map<String, Rule>> = mapOf(
        WebPages.NAME to mapOf("url" to Rule.TRIED),
        "browser_open" to mapOf("url" to Rule.TRIED),
        "open_url" to mapOf("url" to Rule.TRIED),
        ReadOut.NAME to mapOf("source" to Rule.TRIED),
        "delegate" to mapOf("tasks" to Rule.TRIED),
        "shop" to mapOf("link" to Rule.GIVEN, "name" to Rule.GIVEN, "ideas.link" to Rule.GIVEN),
        app.caboose.watch.WatchTool.NAME to mapOf("url" to Rule.GIVEN, "query" to Rule.PLAIN, "goal" to Rule.PLAIN, "title" to Rule.PLAIN),
        app.caboose.skills.SetUpLink.NAME to mapOf("url" to Rule.GIVEN, "services" to Rule.GIVEN),
        UiShow.NAME to mapOf("link" to Rule.GIVEN),
        app.caboose.computer.ComputerTools.SITE to mapOf("address" to Rule.TRIED),
        "not_for_me" to mapOf("site" to Rule.SITE),
        "folder" to mapOf("doctor" to Rule.GIVEN, "words" to Rule.PLAIN),
        "document_write" to mapOf("text" to Rule.PLAIN, "change.put" to Rule.PLAIN),
        "research" to mapOf("question" to Rule.PLAIN),
        "memory_save" to mapOf("text" to Rule.PLAIN),
        MemTools.SAVE to mapOf("content" to Rule.PLAIN),
        "calendar_add" to mapOf("title" to Rule.PLAIN, "location" to Rule.PLAIN, "notes" to Rule.PLAIN, "events.title" to Rule.PLAIN, "events.location" to Rule.PLAIN, "events.notes" to Rule.PLAIN),
        "calendar_change" to mapOf("changes.title" to Rule.PLAIN, "changes.location" to Rule.PLAIN, "changes.notes" to Rule.PLAIN),
        "reminder_add" to mapOf("title" to Rule.PLAIN),
        "message_draft" to mapOf("body" to Rule.PLAIN),
        "messages_draft" to mapOf("say" to Rule.PLAIN),
        "email_draft" to mapOf("subject" to Rule.PLAIN, "body" to Rule.PLAIN),
        "email_send" to mapOf("subject" to Rule.PLAIN, "body" to Rule.PLAIN),
        "skill" to mapOf("description" to Rule.PLAIN, "body" to Rule.PLAIN),
    )
    /** Looked at: nothing that they take leads to an address. */
    val none = setOf("web_search", "code_run", "memory_search", "image_generate", "alarm_set", "timer_set", "calendar_read", "location_read", "maps_open", "trip_follow", "document_read",
        "chats_search", "browser_type", "clip_make", "letter_read", "app_change", "messages_read", "contacts_read", "weather", "email_search", "email_read", "email_verification_code", "email_watch",
        MemTools.SEARCH, "doctors", app.caboose.computer.ComputerTools.FILES, app.caboose.computer.ComputerTools.JOB, app.caboose.computer.ComputerTools.SORT, app.caboose.computer.ComputerTools.ACT)

    /** A document judges its text by itself, since what stood in it before stays. */
    private val own = setOf("document_write")

    /** The arguments of a call as they are used and shown to the person. The same object when nothing was changed. */
    suspend fun plain(tool: String, a: JsonObject, known: suspend () -> FoundLinks.Known): JsonObject {
        val fields = all[tool]?.filterValues { it == Rule.PLAIN }?.keys
        if (fields.isNullOrEmpty() || tool in own) return a
        suspend fun at(e: JsonElement, path: String): JsonElement = when (e) {
            is JsonPrimitive -> if (e.isString && path in fields) AnswerLinks.of(e.content, known).let { if (it == e.content) e else JsonPrimitive(it) } else e
            is JsonArray -> e.map { at(it, path) }.let { l -> if (l.indices.all { l[it] === e[it] }) e else JsonArray(l) }
            is JsonObject -> LinkedHashMap<String, JsonElement>().also { m -> for ((k, v) in e) m[k] = at(v, if (path.isEmpty()) k else "$path.$k") }.let { m -> if (m.all { (k, v) -> v === e[k] }) e else JsonObject(m) }
        }
        return at(a, "") as JsonObject
    }

    /** For the model, after a call whose words were changed. */
    const val NOTE = " An address in it that no search, page or message of this chat gave was written as plain text, without a link."
}
