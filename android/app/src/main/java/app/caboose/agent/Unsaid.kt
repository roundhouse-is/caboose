package app.caboose.agent

import app.caboose.calendar.CalendarAdd
import app.caboose.calendar.CalendarChange
import app.caboose.remind.Reminders
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull

/**
 * A model that fills in every field writes false, null, "none" or 0 where nothing was said. "reminder": false was sent back as one that cannot be
 * read, five times in a row, and the event was never saved. Such a field is taken out before the call is looked at, so it is the same as one that
 * was left out. The iPhone app does the same, and both read `unsaid.json`.
 */
object Unsaid {
    private val fields = setOf("title", "start", "end", "weekday", "location", "notes", "zone", "calendar", "due", CalendarAdd.REMINDER)
    private val words = setOf("null", "none", "false", "n/a")

    fun drop(tool: String, a: JsonObject): JsonObject {
        val list = when (tool) { CalendarAdd.NAME -> "events"; CalendarChange.NAME -> "changes"; Reminders.NAME -> ""; else -> return a }
        val top = one(a); val all = top[list] as? JsonArray ?: return top
        return JsonObject(top + (list to JsonArray(all.map { if (it is JsonObject) one(it) else it })))
    }

    private fun one(e: JsonObject) = JsonObject(e.filter { (k, v) -> k !in fields || v !is JsonPrimitive || !nothing(k, v, e) })
    private fun nothing(k: String, v: JsonPrimitive, e: JsonObject): Boolean {
        val w = v.content.trim().lowercase()
        return when {
            v is JsonNull -> true
            !v.isString && v.booleanOrNull != null -> v.booleanOrNull == false
            // Zero minutes is a reminder at the start. A whole day has no such minute.
            k == CalendarAdd.REMINDER -> w in words && w != "none" || w == "0" && 'T' !in (e["start"] as? JsonPrimitive)?.content.orEmpty().replace(' ', 'T')
            // An event may be called None.
            k == "title" -> w == "null"
            else -> w in words || !v.isString && v.doubleOrNull == 0.0
        }
    }
}
