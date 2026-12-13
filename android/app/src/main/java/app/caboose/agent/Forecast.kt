package app.caboose.agent

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * A forecast from Open-Meteo in words. It comes as lists of numbers beside a list of dates, with a code for the sky. Models passed the code
 * on to the person and got the weekday of a date wrong, so both are worked out here, one line for each day or hour.
 */
internal object Forecast {
    private val day = DateTimeFormatter.ofPattern("EEEE d MMMM yyyy", Locale.ENGLISH)
    private val hour = DateTimeFormatter.ofPattern("HH:mm", Locale.ENGLISH)

    /** Null when [json] is something else, which is then read as it is. */
    fun read(json: String): String? {
        if ("\"weather_code\"" !in json && "\"weathercode\"" !in json && "\"temperature_2m" !in json) return null
        val o = runCatching { Json.parseToJsonElement(json) as? JsonObject }.getOrNull() ?: return null
        val now = o.part("current") ?: o.part("current_weather")
        val lists = listOf("daily", "hourly").mapNotNull { k -> o.part(k)?.let { it to o.part("${k}_units") } }.filter { it.first["time"] is JsonArray }
        if (now == null && lists.isEmpty()) return null
        // The place has its own date. Without its time now, no day is called today.
        val today = now?.get("time")?.word()?.let(::at)?.first
        val out = mutableListOf("Weather from Open-Meteo. Times are those of ${o["timezone"]?.word()?.replace('_', ' ') ?: "the place"}.")
        if (now != null) out += "Now" + (at(now["time"]?.word().orEmpty())?.let { (d, t) -> ", ${day.format(d)}" + t?.let { ", ${hour.format(it)}" }.orEmpty() }.orEmpty()) + ": " +
            values(now, o.part("current_units") ?: o.part("current_weather_units")) { it }
        for ((l, units) in lists) {
            out += ""
            (l["time"] as JsonArray).forEachIndexed { i, t ->
                val (d, h) = t.word()?.let(::at) ?: return@forEachIndexed
                val near = when (d) { today -> " (today)"; today?.plusDays(1) -> " (tomorrow)"; else -> "" }
                out += day.format(d) + near + h?.let { ", ${hour.format(it)}" }.orEmpty() + ": " + values(l, units) { (it as? JsonArray)?.getOrNull(i) }
            }
        }
        return out.joinToString("\n")
    }

    private fun JsonObject.part(k: String) = this[k] as? JsonObject
    private fun kotlinx.serialization.json.JsonElement.word() = (this as? JsonPrimitive)?.contentOrNull
    private fun at(s: String): Pair<LocalDate, LocalDateTime?>? = runCatching { if ('T' in s) LocalDateTime.parse(s).let { it.toLocalDate() to it } else LocalDate.parse(s) to null }.getOrNull()

    private fun values(o: JsonObject, units: JsonObject?, pick: (kotlinx.serialization.json.JsonElement) -> kotlinx.serialization.json.JsonElement?) = o.entries.filter { it.key !in skipped }.mapNotNull { (k, v) ->
        val x = pick(v) as? JsonPrimitive ?: return@mapNotNull null
        val said = x.contentOrNull ?: return@mapNotNull null
        if (k.startsWith("weather_code") || k.startsWith("weathercode")) x.intOrNull?.let(sky::get)
        else if (k == "sunrise" || k == "sunset") "$k ${said.substringAfter('T')}"
        else k.replace(height, "").replace('_', ' ') + " " + said + units?.get(k)?.word()?.let { if (it == "%") it else " $it" }.orEmpty()
    }.joinToString(", ")
    private val skipped = setOf("time", "interval", "is_day")
    private val height = Regex("_\\d+m")

    /** The codes of the World Meteorological Organization that Open-Meteo uses. Another one is left out. */
    private val sky = mapOf(0 to "clear sky", 1 to "mostly clear", 2 to "partly cloudy", 3 to "overcast", 45 to "fog", 48 to "fog with rime", 51 to "light drizzle", 53 to "drizzle", 55 to "heavy drizzle",
        56 to "light freezing drizzle", 57 to "freezing drizzle", 61 to "light rain", 63 to "rain", 65 to "heavy rain", 66 to "light freezing rain", 67 to "freezing rain", 71 to "light snow", 73 to "snow", 75 to "heavy snow",
        77 to "snow grains", 80 to "light rain showers", 81 to "rain showers", 82 to "violent rain showers", 85 to "light snow showers", 86 to "heavy snow showers", 95 to "thunderstorm", 96 to "thunderstorm with light hail", 99 to "thunderstorm with heavy hail")
}
