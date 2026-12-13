package app.caboose.net

import kotlinx.serialization.json.*
import java.util.concurrent.atomic.DoubleAdder
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/**
 * Adds up what a service says its answers cost, in dollars. It travels with the coroutine, so one turn counts its rounds, its helpers and
 * its pictures without any of them knowing. Nothing is ever estimated: [total] is null when no price came.
 */
class CostMeter : AbstractCoroutineContextElement(CostMeter) {
    companion object Key : CoroutineContext.Key<CostMeter> {
        /** "$0.0021", "$0.04", "$1.20". */
        fun line(v: Double): String = when { v >= 0.01 -> "$" + "%.2f".format(java.util.Locale.ENGLISH, v); v >= 0.0001 -> "$" + "%.4f".format(java.util.Locale.ENGLISH, v); else -> "less than $0.0001" }
    }
    private val sum = DoubleAdder()
    @Volatile private var heard = false
    fun add(usage: JsonObject?) { (usage?.get("cost") as? JsonPrimitive)?.doubleOrNull?.let { sum.add(it); heard = true } }
    val total: Double? get() = if (heard) sum.sum() else null
}

/**
 * Marks for the prompt cache of Claude models, which is off without them. Other models at OpenRouter cache by themselves.
 *
 * One mark goes after the system message and one after the last message that the next turn sends again unchanged. That is the one before the
 * newest message of the user, because that one carries the volatile tail. During tool rounds a third one, which OpenRouter places itself,
 * covers what this turn has added. A mark is no part of what is compared. Texts are always sent as parts here, so that a message looks the
 * same in the turn that marks it and in the next.
 */
object CacheMarks {
    fun wanted(service: Service?, model: String) = service == Service.OpenRouter && model.removePrefix("~").startsWith("anthropic/")
    val EPHEMERAL = buildJsonObject { put("type", "ephemeral") }

    fun mark(messages: JsonArray): JsonArray {
        val parted = messages.map { m -> (m as? JsonObject)?.let(::parts) ?: m }.toMutableList()
        val user = parted.indexOfLast { role(it) == "user" }
        val ends = setOfNotNull(parted.indexOfFirst { role(it) == "system" }.takeIf { it >= 0 }, (user - 1 downTo 0).firstOrNull { role(parted[it]) != "tool" && (parted[it] as? JsonObject)?.get("content") is JsonArray })
        ends.forEach { i -> parted[i] = marked(parted[i].jsonObject) }
        return JsonArray(parted)
    }
    /** True when this turn has added answers and results after the message of the user. */
    fun rounds(messages: JsonArray) = messages.isNotEmpty() && role(messages.last()) != "user"

    private fun role(m: JsonElement) = ((m as? JsonObject)?.get("role") as? JsonPrimitive)?.contentOrNull
    private fun parts(m: JsonObject): JsonObject {
        val t = (m["content"] as? JsonPrimitive)?.contentOrNull
        if (t.isNullOrEmpty() || role(m) == "tool") return m
        return JsonObject(m + ("content" to buildJsonArray { addJsonObject { put("type", "text"); put("text", t) } }))
    }
    private fun marked(m: JsonObject): JsonObject {
        val c = m["content"] as? JsonArray ?: return m
        if (c.isEmpty()) return m
        return JsonObject(m + ("content" to JsonArray(c.dropLast(1) + JsonObject(c.last().jsonObject + ("cache_control" to EPHEMERAL)))))
    }
}
