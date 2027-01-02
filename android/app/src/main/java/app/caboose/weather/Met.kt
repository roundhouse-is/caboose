package app.caboose.weather

import app.caboose.net.Http
import app.caboose.net.await
import app.caboose.net.reading
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.abs
import kotlin.math.floor

/** What went wrong with a forecast. The tool then fails, and the model takes the web route. */
class MetFault(message: String) : Exception(message)

/** Where a forecast is for. [near]: the person's own position. A position without a name has an empty [name]. */
@Serializable data class Place(val name: String, val region: String = "", val near: Boolean = false)

/** The units of the phone's region, see docs/design/weather.md. */
enum class Units {
    METRIC, US, UK;

    fun temp(celsius: Double): Int = up(if (this == US) celsius * 9 / 5 + 32 else celsius)
    fun wind(ms: Double): Int = up(if (this == METRIC) ms * 3.6 else ms * 3600 / 1609.344)
    val degrees get() = if (this == US) "°F" else "°C"
    val speed get() = if (this == METRIC) "km/h" else "mph"
    val speedSaid get() = if (this == METRIC) "kilometres per hour" else "miles per hour"

    /** Rain in mm, or inches in the US. Zero is written without decimals. */
    fun rain(mm: Double): String = if (this == US) floor(mm / 25.4 * 100 + 0.5).div(100).let { if (it == 0.0) "0 in" else String.format(Locale.ROOT, "%.2f in", it) }
        else floor(mm * 10 + 0.5).div(10).let { if (it == floor(it)) "${it.toLong()} mm" else String.format(Locale.ROOT, "%.1f mm", it) }
    fun rainSaid(mm: Double): String = rain(mm).replace(" in", " inches").replace(" mm", " millimetres")

    companion object {
        /** Half up, the same on both phones: -0.5 is 0, 2.5 is 3. */
        fun up(x: Double): Int = floor(x + 0.5).toInt()
    }
}

/** The numbers of one forecast, kept with its step so the card can be drawn again in an old chat. Temperatures in °C, speeds in m/s. */
@Serializable data class WeatherCard(
    val place: Place,
    /** The place's time zone or offset, as a [ZoneId] reads it. */
    val zone: String,
    /** When it was asked for, in ms. */
    val at: Long,
    val units: Units,
    val now: Now,
    val today: Day,
    val hours: List<Hour>,
    val days: List<Day>,
    val focus: String? = null,
    val focusHours: List<Hour> = emptyList(),
) {
    @Serializable data class Now(val temp: Double, val feels: Double? = null, val sky: String? = null, val wind: Double, val gust: Double? = null)
    /** One forecast block: [span] is 1 for next_1_hours or 6 for next_6_hours. Temperatures in °C, speeds in m/s. */
    @Serializable data class Step(
        val at: Long,
        val span: Int = 1,
        val temp: Double,
        val high: Double? = null,
        val low: Double? = null,
        val sky: String? = null,
        val chance: Int? = null,
        val mm: Double? = null,
        val wind: Double? = null,
        val gust: Double? = null,
    )
    /** [chance] in percent where MET gives one, else [mm]. [amountMm] keeps true rain total even when [chance] exists. */
    @Serializable data class Day(
        val date: String,
        val high: Double,
        val low: Double,
        val sky: String? = null,
        val chance: Int? = null,
        val mm: Double = 0.0,
        val wind: Double = 0.0,
        val amountMm: Double? = null,
        val gust: Double? = null,
        val steps: List<Step> = emptyList(),
    )
    @Serializable data class Hour(val at: Long, val temp: Double, val sky: String? = null, val chance: Int? = null, val mm: Double = 0.0)
}

/** MET Norway's Locationforecast 2.0, `complete`. See docs/design/weather.md for the rules both phones follow. */
object Met {
    const val BASE = "https://api.met.no"
    const val PATH = "/weatherapi/locationforecast/2.0/complete"

    /** Two decimals, about a kilometre, half up. MET refuses five or more. */
    fun query(lat: Double, lon: Double) = "lat=${two(lat)}&lon=${two(lon)}"
    private fun two(x: Double): String = String.format(Locale.ROOT, "%.2f", floor(x * 100 + 0.5) / 100).let { if (it == "-0.00") "0.00" else it }

    private class Part(val sky: String?, val mm: Double?, val chance: Double?, val max: Double?, val min: Double?)
    private class Entry(val t: Instant, val temp: Double?, val feels: Double?, val wind: Double?, val gust: Double?, val n1: Part?, val n6: Part?, val n12: Part?) {
        val chance get() = n1?.chance ?: if (n1 == null) n6?.chance else null
    }

    fun read(json: String, now: Instant, zone: ZoneId, place: Place, units: Units, focus: LocalDate? = null): WeatherCard {
        val root = runCatching { Json.parseToJsonElement(json) as? JsonObject }.getOrNull() ?: throw MetFault("Not a forecast.")
        val series = ((root["properties"] as? JsonObject)?.get("timeseries") as? JsonArray) ?: throw MetFault("Not a forecast.")
        val all = series.mapNotNull { (it as? JsonObject)?.let(::entry) }
        val es = all.filter { it.t.plus(1, ChronoUnit.HOURS) > now }
        val first = es.firstOrNull { it.temp != null && it.wind != null } ?: throw MetFault("No forecast for now.")
        val byDay = es.groupBy { it.t.atZone(zone).toLocalDate() }
        val today = now.atZone(zone).toLocalDate()
        val days = byDay.keys.filter { it > today }.sorted().take(6).mapNotNull { d -> day(d, byDay.getValue(d), zone) }
        val kept = focus?.takeIf { f -> f > today && days.any { it.date == f.toString() } }
        val focusHours = kept?.let { d ->
            byDay[d].orEmpty().filter { it.n1 != null && it.temp != null }.sortedBy { it.t }.take(24).map { e ->
                WeatherCard.Hour(e.t.toEpochMilli(), e.temp!!, e.n1!!.sky, e.n1.chance?.let(Units::up), e.n1.mm ?: 0.0)
            }
        }.orEmpty()
        return WeatherCard(
            place, zone.id, now.toEpochMilli(), units,
            WeatherCard.Now(first.temp!!, first.feels, (first.n1 ?: first.n6 ?: first.n12)?.sky, first.wind!!, first.gust),
            day(today, byDay[today].orEmpty(), zone) ?: throw MetFault("No forecast for today."),
            es.drop(1).filter { it.n1 != null && it.temp != null }.take(6).map { e ->
                WeatherCard.Hour(e.t.toEpochMilli(), e.temp!!, e.n1!!.sky, e.n1.chance?.let(Units::up), e.n1.mm ?: 0.0)
            },
            days,
            kept?.toString(),
            focusHours,
        )
    }

    /** Every whole day of the answer by its date, and what is left of today. The last one that ends before the afternoon is left out: its highest would be a guess. */
    fun days(json: String, now: Instant, zone: ZoneId): Map<LocalDate, WeatherCard.Day> {
        val series = ((((runCatching { Json.parseToJsonElement(json) as? JsonObject }.getOrNull() ?: throw MetFault("Not a forecast."))["properties"]) as? JsonObject)?.get("timeseries") as? JsonArray) ?: throw MetFault("Not a forecast.")
        val today = now.atZone(zone).toLocalDate(); fun hour(e: Entry) = e.t.atZone(zone).hour
        return series.mapNotNull { (it as? JsonObject)?.let(::entry) }.filter { it.t.plus(1, ChronoUnit.HOURS) > now }.groupBy { it.t.atZone(zone).toLocalDate() }
            .filter { (d, es) -> es.maxOf { hour(it) + if (it.n1 != null) 1 else if (it.n6 != null) 6 else 0 } >= AFTERNOON && (d == today || es.minOf(::hour) <= MORNING) }
            .mapNotNull { (d, es) -> day(d, es, zone)?.let { d to it } }.toMap()
    }
    private const val MORNING = 9; private const val AFTERNOON = 15

    /** The hours of [day] in which it rains, by the forecast for each hour. Beyond those it says nothing. */
    fun wet(json: String, day: LocalDate, zone: ZoneId): Set<Int> {
        val series = ((((runCatching { Json.parseToJsonElement(json) as? JsonObject }.getOrNull() ?: return emptySet())["properties"]) as? JsonObject)?.get("timeseries") as? JsonArray) ?: return emptySet()
        return series.mapNotNull { (it as? JsonObject)?.let(::entry) }.filter { it.t.atZone(zone).toLocalDate() == day && it.n1 != null && (it.n1.chance?.let { c -> c >= WET_CHANCE } ?: ((it.n1.mm ?: 0.0) >= WET_MM)) && (it.n1.mm ?: 1.0) >= WET_LEAST }.map { it.t.atZone(zone).hour }.toSet()
    }
    private const val WET_CHANCE = 50.0; private const val WET_MM = 0.5; private const val WET_LEAST = 0.2

    private fun day(d: LocalDate, es: List<Entry>, zone: ZoneId): WeatherCard.Day? {
        val sorted = es.sortedBy { it.t }
        val temps = sorted.mapNotNull { it.temp } + sorted.flatMap { listOfNotNull(it.n6?.max, it.n6?.min) }
        if (temps.isEmpty()) return null
        val noon = sorted.sortedWith(compareBy<Entry> { abs(it.t.atZone(zone).hour - 12) }.thenBy { it.t })
        val sky = noon.firstNotNullOfOrNull { it.n6?.sky } ?: noon.firstNotNullOfOrNull { it.n1?.sky } ?: noon.firstNotNullOfOrNull { it.n12?.sky }
        val chances = sorted.mapNotNull { it.chance }
        var mm = 0.0
        var hasMm = false
        var until: Instant? = null
        for (e in sorted) {
            if (until != null && e.t < until) continue
            val n1 = e.n1?.mm; val n6 = e.n6?.mm
            if (e.n1 != null && n1 != null) { mm += n1; hasMm = true; until = e.t.plus(1, ChronoUnit.HOURS) }
            else if (e.n6 != null && n6 != null) { mm += n6; hasMm = true; until = e.t.plus(6, ChronoUnit.HOURS) }
        }
        val steps = sorted.mapNotNull { e ->
            val (span, part) = when {
                e.n1 != null -> 1 to e.n1
                e.n6 != null -> 6 to e.n6
                else -> return@mapNotNull null
            }
            val temp = e.temp ?: return@mapNotNull null
            WeatherCard.Step(
                at = e.t.toEpochMilli(),
                span = span,
                temp = temp,
                high = if (span == 6) part.max else null,
                low = if (span == 6) part.min else null,
                sky = part.sky,
                chance = part.chance?.let(Units::up),
                mm = part.mm,
                wind = e.wind,
                gust = e.gust,
            )
        }
        val amountMm = if (hasMm) mm else null
        val gust = sorted.mapNotNull { it.gust }.maxOrNull()
        return WeatherCard.Day(
            date = d.toString(),
            high = temps.max(),
            low = temps.min(),
            sky = sky,
            chance = chances.maxOrNull()?.let(Units::up),
            mm = if (chances.isEmpty()) mm else 0.0,
            wind = sorted.mapNotNull { it.wind }.maxOrNull() ?: 0.0,
            amountMm = amountMm,
            gust = gust,
            steps = steps,
        )
    }

    private fun entry(o: JsonObject): Entry? {
        val t = runCatching { Instant.parse((o["time"] as? JsonPrimitive)?.contentOrNull) }.getOrNull() ?: return null
        val data = o["data"] as? JsonObject ?: return null
        val i = ((data["instant"] as? JsonObject)?.get("details") as? JsonObject) ?: JsonObject(emptyMap())
        fun JsonObject.n(k: String) = (this[k] as? JsonPrimitive)?.doubleOrNull
        fun part(k: String): Part? {
            val p = data[k] as? JsonObject ?: return null
            val d = p["details"] as? JsonObject ?: JsonObject(emptyMap())
            val sky = ((p["summary"] as? JsonObject)?.get("symbol_code") as? JsonPrimitive)?.contentOrNull
            return Part(sky, d.n("precipitation_amount"), d.n("probability_of_precipitation"), d.n("air_temperature_max"), d.n("air_temperature_min"))
        }
        return Entry(t, i.n("air_temperature"), i.n("apparent_air_temperature"), i.n("wind_speed"), i.n("wind_speed_of_gust"), part("next_1_hours"), part("next_6_hours"), part("next_12_hours"))
    }
}

/**
 * Asks MET and keeps each answer by its rounded position until it expires. After that it asks with If-Modified-Since, and a 304 keeps
 * the stored answer. Only in memory: a forecast is old by the next day anyway. [base] is the one setting of the address.
 */
class MetClient(private val base: () -> String, private val http: OkHttpClient = Http.client, private val clock: () -> Long = System::currentTimeMillis) {
    private class Kept(val body: String, val expires: Long, val modified: String?, val at: Long)
    /** An answer of MET, when it was given and until when it holds. */
    class Answer(val body: String, val at: Long, val until: Long)
    private val kept = LinkedHashMap<String, Kept>()

    suspend fun forecast(lat: Double, lon: Double): String = answer(lat, lon).body
    suspend fun answer(lat: Double, lon: Double): Answer = asked(lat, lon).let { Answer(it.body, it.at, it.expires) }
    private suspend fun asked(lat: Double, lon: Double): Kept {
        val url = base().trimEnd('/').ifEmpty { Met.BASE } + Met.PATH + "?" + Met.query(lat, lon)
        val old = synchronized(kept) { kept[url] }
        if (old != null && clock() < old.expires) return old
        val rq = Request.Builder().url(url).header("User-Agent", Http.agent).header("Accept", "application/json")
        old?.modified?.let { rq.header("If-Modified-Since", it) }
        val (code, body, expires, modified) = try {
            http.newCall(rq.build()).await().reading { r -> Quad(r.code, if (r.code == 200 || r.code == 203) r.body.string() else "", r.headers.getDate("Expires")?.time, r.header("Last-Modified")) }
        } catch (e: java.io.IOException) { throw MetFault("MET Norway could not be reached.") }
        val fresh = when {
            code == 304 && old != null -> Kept(old.body, expires ?: (clock() + RETRY_MS), modified ?: old.modified, clock())
            code == 200 || code == 203 -> Kept(body, expires ?: (clock() + RETRY_MS), modified, clock())
            else -> throw MetFault("MET Norway answered $code.")
        }
        synchronized(kept) {
            kept.remove(url); kept[url] = fresh
            while (kept.size > MOST) kept.remove(kept.keys.first())
        }
        return fresh
    }

    private data class Quad(val code: Int, val body: String, val expires: Long?, val modified: String?)

    companion object {
        /** When MET gives no Expires: as long as its answers usually hold. */
        private const val RETRY_MS = 30 * 60_000L
        private const val MOST = 16
    }
}

/** MET's symbol codes in words: its English legend, in lower case. An unknown code has none, never a guess. */
object Sky {
    private val words = mapOf(
        "clearsky" to "clear sky", "fair" to "fair", "partlycloudy" to "partly cloudy", "cloudy" to "cloudy", "fog" to "fog",
        "lightrainshowers" to "light rain showers", "rainshowers" to "rain showers", "heavyrainshowers" to "heavy rain showers",
        "lightrainshowersandthunder" to "light rain showers and thunder", "rainshowersandthunder" to "rain showers and thunder", "heavyrainshowersandthunder" to "heavy rain showers and thunder",
        "lightsleetshowers" to "light sleet showers", "sleetshowers" to "sleet showers", "heavysleetshowers" to "heavy sleet showers",
        "lightssleetshowersandthunder" to "light sleet showers and thunder", "sleetshowersandthunder" to "sleet showers and thunder", "heavysleetshowersandthunder" to "heavy sleet showers and thunder",
        "lightsnowshowers" to "light snow showers", "snowshowers" to "snow showers", "heavysnowshowers" to "heavy snow showers",
        "lightssnowshowersandthunder" to "light snow showers and thunder", "snowshowersandthunder" to "snow showers and thunder", "heavysnowshowersandthunder" to "heavy snow showers and thunder",
        "lightrain" to "light rain", "rain" to "rain", "heavyrain" to "heavy rain",
        "lightrainandthunder" to "light rain and thunder", "rainandthunder" to "rain and thunder", "heavyrainandthunder" to "heavy rain and thunder",
        "lightsleet" to "light sleet", "sleet" to "sleet", "heavysleet" to "heavy sleet",
        "lightsleetandthunder" to "light sleet and thunder", "sleetandthunder" to "sleet and thunder", "heavysleetandthunder" to "heavy sleet and thunder",
        "lightsnow" to "light snow", "snow" to "snow", "heavysnow" to "heavy snow",
        "lightsnowandthunder" to "light snow and thunder", "snowandthunder" to "snow and thunder", "heavysnowandthunder" to "heavy snow and thunder",
    ).let { it + ("lightsleetshowersandthunder" to it.getValue("lightssleetshowersandthunder")) + ("lightsnowshowersandthunder" to it.getValue("lightssnowshowersandthunder")) }

    fun base(code: String?) = code.orEmpty().substringBefore('_')
    fun words(code: String?): String? = words[base(code)]
    /** Rows say Snow for a sky with snow in it, Rain for every other. */
    fun snows(code: String?) = "snow" in base(code)
}
