package app.caboose.agent

import kotlinx.serialization.json.*

/**
 * Checks a call against the parameters of its tool before anybody is asked. A call that cannot run is returned to the model as an
 * error, so no approval card offers nonsense and the person never has to answer a question that only fails.
 */
object ToolArgs {
    private val friendly = mapOf(
        "seconds_n" to "length", "hour_n" to "hour", "minute_n" to "minute", "index_n" to "number",
        "metres_n" to "metres", "count_n" to "pictures", "to" to "recipient", "subject" to "subject", "body" to "text",
    )

    private fun said(key: String) = friendly[key] ?: key

    /** The reason [a] cannot run, or null when every required value is there and fits its type. */
    fun error(def: ToolDef, a: JsonObject): String? {
        val schema = def.schema
        val props = schema["properties"] as? JsonObject ?: JsonObject(emptyMap())
        val required = (schema["required"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty()
        for (key in required) {
            val v = a[key]
            if (v == null || v is JsonNull) return "Missing ${said(key)}."
        }
        for ((key, v) in a) {
            if (v is JsonNull) continue
            val p = props[key] as? JsonObject ?: continue
            val type = (p["type"] as? JsonPrimitive)?.contentOrNull ?: continue
            // A model that fills all fields leaves the ones it does not need empty.
            if (key !in required && type != "string" && v is JsonPrimitive && v.isString && v.content.isEmpty()) continue
            val ok = when (type) {
                "string" -> v is JsonPrimitive
                "number" -> v is JsonPrimitive && v.doubleOrNull != null
                "integer" -> v is JsonPrimitive && (v.content.toLongOrNull() != null || v.doubleOrNull?.let { it % 1.0 == 0.0 } == true)
                "boolean" -> v is JsonPrimitive && v.booleanOrNull != null
                "array" -> v is JsonArray
                "object" -> v is JsonObject
                else -> true
            }
            if (!ok) return "The ${said(key)} must be $type."
        }
        return when (def.name) {
            "timer_set" -> {
                val seconds = a["seconds_n"]?.let { (it as? JsonPrimitive)?.doubleOrNull }
                when {
                    seconds == null -> "Missing length."
                    seconds <= 0.0 -> "The timer length must be more than 0 seconds."
                    else -> null
                }
            }
            "alarm_set" -> {
                val hour = a["hour_n"]?.let { (it as? JsonPrimitive)?.intOrNull }
                val minute = a["minute_n"]?.let { (it as? JsonPrimitive)?.intOrNull }
                when {
                    hour == null -> "Missing hour."
                    hour !in 0..23 -> "The hour must be from 0 to 23."
                    minute == null -> "Missing minute."
                    minute !in 0..59 -> "The minute must be from 0 to 59."
                    else -> null
                }
            }
            else -> null
        }
    }
}
