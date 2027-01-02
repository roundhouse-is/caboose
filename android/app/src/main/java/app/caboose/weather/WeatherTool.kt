package app.caboose.weather

import android.icu.util.LocaleData
import android.icu.util.ULocale
import androidx.core.text.util.LocalePreferences
import app.caboose.agent.ToolDef
import app.caboose.agent.ToolEnv
import app.caboose.agent.ToolStep
import app.caboose.agent.obj
import app.caboose.net.RhException
import app.caboose.place.LocationAccess
import app.caboose.place.PlaceText
import app.caboose.place.Position
import app.caboose.place.Spot
import app.caboose.place.Town
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/** The built-in weather tool. Its text is fixed, so the tool block keeps its bytes: see docs/design/weather.md. */
object WeatherTool {
    const val NAME = "weather"
    const val LABEL = "weather"
    const val DESCRIPTION = "The weather forecast from MET Norway: now, the next hours and the coming days, for a place or, without one, where the user is. The person sees the numbers on a card, so answer in one or two sentences."
    const val PLACE = "The town or area as the person said it, with the country when it helps. Leave out for where the user is"
    const val DAY = "The day the person asked about: today, tomorrow, a weekday such as Friday, or a date as YYYY-MM-DD. Leave out for today"
    const val FAILED = "No weather source answered: MET Norway did not, and no web search was at hand. Say that the forecast cannot be had now."
    const val NO_POSITION = "A scheduled run has no position. Call weather again with place: the town or area."
    /** A position this young is where the person still is, as far as the weather goes. */
    private const val FRESH_MS = 30 * 60_000L
    private val isoDate = Regex("\\d{4}-\\d{2}-\\d{2}")
    private val weekdays = mapOf(
        "monday" to DayOfWeek.MONDAY, "mon" to DayOfWeek.MONDAY,
        "tuesday" to DayOfWeek.TUESDAY, "tue" to DayOfWeek.TUESDAY,
        "wednesday" to DayOfWeek.WEDNESDAY, "wed" to DayOfWeek.WEDNESDAY,
        "thursday" to DayOfWeek.THURSDAY, "thu" to DayOfWeek.THURSDAY,
        "friday" to DayOfWeek.FRIDAY, "fri" to DayOfWeek.FRIDAY,
        "saturday" to DayOfWeek.SATURDAY, "sat" to DayOfWeek.SATURDAY,
        "sunday" to DayOfWeek.SUNDAY, "sun" to DayOfWeek.SUNDAY,
    )

    val def = ToolDef(NAME, LABEL, DESCRIPTION, obj("place" to PLACE, "day" to DAY, required = emptyList()), "read", "auto", "Built in") { a, env ->
        run((a["place"] as? JsonPrimitive)?.contentOrNull.orEmpty().trim(), (a["day"] as? JsonPrimitive)?.contentOrNull.orEmpty(), env)
    }

    /** Resolves an optional asked day against [now] in [zone]. Returns null for today, unknown, unparseable or out of range. */
    fun day(said: String, now: Instant, zone: ZoneId): LocalDate? {
        val s = said.trim().lowercase(Locale.ROOT)
        if (s.isEmpty() || s == "today") return null
        val today = now.atZone(zone).toLocalDate()
        if (s == "tomorrow") return today.plusDays(1)
        weekdays[s]?.let { dow ->
            val diff = (dow.value - today.dayOfWeek.value + 7) % 7
            return if (diff == 0) null else today.plusDays(diff.toLong())
        }
        if (isoDate.matches(s)) {
            val d = runCatching { LocalDate.parse(s) }.getOrNull()?.takeIf { it.toString() == s } ?: return null
            return d.takeIf { it.isAfter(today) && !it.isAfter(today.plusDays(6)) }
        }
        return null
    }

    /** What the tool needs of the phone, so its rules can be checked without one. */
    interface Phone {
        /** Failure: the phone has no lookup or is offline. Null inside: no such place. */
        suspend fun named(words: String): Result<Town?>
        suspend fun here(): Spot
        suspend fun townOf(s: Spot): Town?
        val units: Units
        val zone: ZoneId
    }

    /** What one call asks of a source. [spot] is null when the phone could not find the place: only a source that goes by its name can answer. */
    data class Ask(val words: String, val spot: Spot?, val place: Place, val zone: ZoneId, val units: Units, val now: Instant, val focus: LocalDate? = null)

    /** What a source gives: the words for the model, and the numbers for a card where they could be read reliably. */
    class Found(val text: String, val card: WeatherCard? = null)

    /**
     * One source of the weather. The tool asks them in order and the first answer is the result, so the model makes one call and gets
     * one result. A source that cannot answer throws, and the next one is asked.
     */
    interface WeatherSource {
        val name: String
        suspend fun get(ask: Ask): Found
    }

    /** MET Norway, the first source: numbers, so a card. */
    class MetSource(private val met: MetClient) : WeatherSource {
        override val name = WeatherWords.SOURCE
        override suspend fun get(ask: Ask): Found {
            val s = ask.spot ?: throw MetFault("No position.")
            val card = Met.read(met.forecast(s.lat, s.lon), ask.now, ask.zone, ask.place, ask.units, ask.focus)
            return Found(WeatherWords.text(card), card)
        }
    }

    /**
     * The chat's own web search and one page read, done by the tool itself. A forecast page is drawn for browsers, so its numbers cannot
     * be read reliably: the result is text with its source, and no card.
     */
    class WebSource(private val search: suspend (String) -> String, private val read: suspend (String) -> String) : WeatherSource {
        override val name = "the web"
        override suspend fun get(ask: Ask): Found {
            val where = ask.place.name.ifEmpty { ask.words }.ifEmpty { throw MetFault("No name to search for.") } + ask.place.region.takeIf { it.isNotEmpty() }?.let { ", $it" }.orEmpty()
            val hits = search("weather forecast $where")
            val url = Regex("https?://[^\\s<>\"')\\]]+").find(hits)?.value ?: throw MetFault("The web search found no forecast.")
            val page = runCatching { read(url) }.getOrNull().orEmpty().takeUnless { it.trimStart().startsWith("Error:") }.orEmpty()
            return Found("Weather for $where from a web search, because MET Norway did not answer. No card is shown, so give the main numbers in the answer and name the site.\n\n" +
                "Search results:\n" + hits.take(2_000) + if (page.isNotBlank()) "\n\nThe first page, $url:\n" + page.take(4_000) else "")
        }
    }

    /** The forecast for [place], or where the person is, from the first of [sources] that answers. [show] puts the card on the step. */
    suspend fun answer(place: String, attended: Boolean, phone: Phone, sources: List<WeatherSource>, now: Instant, show: suspend (WeatherCard) -> Unit, progress: suspend (String) -> Unit = {}, day: String = ""): String {
        val base = if (place.isNotEmpty()) {
            val t = phone.named(place).getOrNull()
            if (t != null) Ask(place, t.spot, Place(t.name, t.region), zoneOf(t.spot.lon, phone.zone, now), phone.units, now)
            else Ask(place, null, Place(PlaceText.flat(place, 60)), phone.zone, phone.units, now)
        } else {
            if (!attended) throw RhException(NO_POSITION)
            val s = phone.here()
            progress("Finding the town")
            val t = runCatching { phone.townOf(s) }.getOrNull()
            Ask("", s, Place(t?.name.orEmpty(), t?.region.orEmpty(), near = true), phone.zone, phone.units, now)
        }
        val ask = base.copy(focus = day(day, now, base.zone))
        for (source in sources) {
            progress("Asking ${source.name}")
            val found = try { source.get(ask) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { continue }
            found.card?.let { show(it) }
            return found.text
        }
        throw RhException(if (ask.spot == null && place.isNotEmpty()) "The address lookup of this phone does not know \"${PlaceText.flat(place, 80)}\", and no other source answered. Ask the user for the town and its country." else FAILED)
    }

    /**
     * Android's geocoder gives no time zone. A place within 2 hours of the phone's own by its longitude is taken to keep the phone's
     * clock; one further away gets the offset of its longitude, which the words name.
     */
    fun zoneOf(lon: Double, phone: ZoneId, now: Instant): ZoneId {
        val hours = (lon / 15).roundToInt().coerceIn(-12, 14)
        val mine = phone.rules.getOffset(now).totalSeconds
        return if (abs(hours * 3600 - mine) <= 2 * 3600) phone else ZoneOffset.ofHours(hours)
    }

    /** Units of the phone's region, with the temperature unit a person may have picked in Android's regional settings. */
    fun units(locale: Locale = Locale.getDefault()): Units {
        val system = when (LocaleData.getMeasurementSystem(ULocale.forLocale(locale))) {
            LocaleData.MeasurementSystem.US -> Units.US
            LocaleData.MeasurementSystem.UK -> Units.UK
            else -> Units.METRIC
        }
        return when (runCatching { LocalePreferences.getTemperatureUnit(locale) }.getOrNull()) {
            LocalePreferences.TemperatureUnit.FAHRENHEIT -> Units.US
            LocalePreferences.TemperatureUnit.CELSIUS -> if (system == Units.US) Units.UK else system
            else -> system
        }
    }

    private val clients = HashMap<String, MetClient>()
    private fun client(base: String) = synchronized(clients) { clients.getOrPut(base) { MetClient({ base }) } }

    /** The forecast of MET for a point as it came. */
    internal var raw: suspend (android.content.Context, Double, Double) -> String = { ctx, lat, lon -> client(app.caboose.data.Prefs.get(ctx).value.weatherUrl.trim()).forecast(lat, lon) }

    /** The same with the time until which it holds. */
    internal var held: suspend (android.content.Context, Double, Double) -> MetClient.Answer = { ctx, lat, lon -> client(app.caboose.data.Prefs.get(ctx).value.weatherUrl.trim()).answer(lat, lon) }

    private suspend fun run(place: String, day: String, env: ToolEnv): String {
        val sources = listOfNotNull<WeatherSource>(MetSource(client(env.prefs.value.weatherUrl.trim())),
            // Only offer what the chat has: the web path needs a web search it may use.
            env.tools.firstOrNull { it.name == "web_search" }?.let { search -> WebSource(
                search = { q -> search.run(kotlinx.serialization.json.buildJsonObject { put("query", JsonPrimitive(q)) }, env.within(4_000)) },
                read = { url -> app.caboose.agent.WebPages.read(kotlinx.serialization.json.buildJsonObject { put("url", JsonPrimitive(url)); put("search", JsonPrimitive("weather forecast today")) }, 4_000, env) },
            ) })
        return answer(place, env.attended, AndroidPhone(env), sources, Instant.now(), show = { card -> env.step { it.copy(weather = card) } }, progress = env.progress, day = day)
    }

    private class AndroidPhone(private val env: ToolEnv) : Phone {
        override suspend fun named(words: String): Result<Town?> = Position.towns(env.ctx, words)?.let { Result.success(it.firstOrNull()) } ?: Result.failure(RhException("no lookup"))
        override suspend fun here(): Spot {
            // A call the app made by itself has no place, also when the message names one.
            // Asked also with the position allowed: a town in the message wins over where the phone is.
            if (app.caboose.place.PlaceTools.elsewhere(env, always = true)) throw RhException("Position not read: the message names the place. Call weather again with place: that town or area.")
            LocationAccess.ready(env.ctx, env.attended, env.voice, env.userText)
            Position.last(env.ctx, false)?.takeIf { it.ageMs <= FRESH_MS }?.let { return it.spot }
            env.progress("Finding your position")
            return (Position.now(env.ctx, precise = false) ?: Position.last(env.ctx, false))?.spot
                ?: throw RhException("No position after ${Position.LIMIT_MS / 1000} seconds, and the phone has no earlier one. Ask the user which town the weather is for.")
        }
        override suspend fun townOf(s: Spot) = Position.town(env.ctx, s)
        override val units get() = units()
        override val zone: ZoneId get() = ZoneId.systemDefault()
    }

    /** The step's line: which place, once that is known. */
    fun title(s: ToolStep): String? {
        if (s.name != LABEL && s.name != NAME) return null
        s.weather?.place?.name?.takeIf { it.isNotEmpty() }?.let { return "Weather for $it" }
        val asked = runCatching { (kotlinx.serialization.json.Json.parseToJsonElement(s.args).jsonObject["place"] as? JsonPrimitive)?.contentOrNull }.getOrNull()?.trim().orEmpty()
        return if (asked.isNotEmpty()) "Weather for ${PlaceText.flat(asked, 40)}" else "Weather where you are"
    }

    /** The card of a turn, when its weather step is done. */
    fun cardOf(steps: List<ToolStep>): WeatherCard? = steps.lastOrNull { (it.name == LABEL || it.name == NAME) && it.status == "done" && it.weather != null }?.weather

    /** Only the weather was done: the card names its source, so no step line is needed above the answer. */
    fun alone(steps: List<ToolStep>) = steps.size == 1 && cardOf(steps) != null
}
