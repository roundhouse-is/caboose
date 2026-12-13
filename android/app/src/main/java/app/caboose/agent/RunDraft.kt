package app.caboose.agent

import app.caboose.net.Json
import app.caboose.surfaces.Repeat
import app.caboose.surfaces.RunTools
import kotlinx.serialization.json.*
import java.time.DayOfWeek
import java.time.LocalDate

/** A scheduled run as the model understood it from what the user said. [placeless]: it depends on where the user is, which a run cannot know. */
data class RunDraft(
    val name: String, val prompt: String, val kind: String, val day: DayOfWeek?, val hour: Int, val minute: Int,
    val date: LocalDate?, val tools: Set<String>, val placeless: Boolean,
) {
    companion object {
        const val LOST = "Caboose did not understand that as a plan. Fill in the rest yourself."
        private const val AGAIN = "That was not the JSON object that was asked for. Reply with that object only, and with no other word."

        /** Null when [raw] holds no plan. What a plan leaves out gets a plain default, because the user sees it before it counts. */
        fun parse(raw: String, words: String, known: Set<String>): RunDraft? {
            val from = raw.indexOf('{'); val to = raw.lastIndexOf('}')
            if (from < 0 || to < from) return null
            val j = runCatching { Json.parseToJsonElement(raw.substring(from, to + 1)) }.getOrNull() as? JsonObject ?: return null
            fun text(k: String) = (j[k] as? JsonPrimitive)?.contentOrNull?.trim()?.ifBlank { null }
            // Without a time or a repeat it is an object, but no plan.
            val kind = text("kind")?.lowercase()?.takeIf { it in setOf(Repeat.DAILY, "weekdays", "weekly", Repeat.ONCE) }
            val hour = text("hour")?.toIntOrNull()
            if (kind == null && hour == null) return null
            return RunDraft(
                text("name") ?: shorten(words, 30), text("prompt") ?: words, kind ?: Repeat.DAILY,
                text("weekday")?.toIntOrNull()?.takeIf { it in 1..7 }?.let(DayOfWeek::of),
                hour?.coerceIn(0, 23) ?: 7, text("minute")?.toIntOrNull()?.coerceIn(0, 59) ?: 0,
                text("date")?.let { runCatching { LocalDate.parse(it) }.getOrNull() },
                RunTools.drafted((j["tools"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty(), known), text("needs_place") == "true",
            )
        }

        /** Asks with [ask], which gets the messages. An answer that is no plan is sent back once. Null when the second one is none either. */
        suspend fun of(system: String, words: String, known: Set<String>, ask: suspend (JsonArray) -> String): RunDraft? {
            fun said(role: String, text: String) = buildJsonObject { put("role", role); put("content", text) }
            val first = listOf(said("system", system), said("user", words))
            val raw = ask(JsonArray(first))
            parse(raw, words, known)?.let { return it }
            // Some servers refuse a message without words.
            val again = if (raw.isBlank()) first else first + said("assistant", raw.take(2_000)) + said("user", AGAIN)
            return parse(ask(JsonArray(again)), words, known)
        }
    }
}
