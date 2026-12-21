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
import java.time.Instant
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
    const val FAILED = "MET Norway did not answer. Look the weather up on the web instead."
    const val NO_POSITION = "A scheduled run has no position. Call weather again with place: the town or area."
    /** A position this young is where the person still is, as far as the weather goes. */
    private const val FRESH_MS = 30 * 60_000L

    val def = ToolDef(NAME, LABEL, DESCRIPTION, obj("place" to PLACE, required = emptyList()), "read", "auto", "Built in") { a, env ->
        run((a["place"] as? JsonPrimitive)?.contentOrNull.orEmpty().trim(), env)
    }

    /** What the tool needs of the phone, so its rules can be checked without one. */
    interface Phone {
        /** Null: the phone has no lookup or is offline. Null inside: no such place. */
        suspend fun named(words: String): Result<Town?>
        suspend fun here(): Spot
        suspend fun townOf(s: Spot): Town?
        val units: Units
        val zone: ZoneId
    }

    /** The forecast for [place], or where the person is. [show] puts the card on the running step as soon as it is known. */
    suspend fun answer(place: String, attended: Boolean, phone: Phone, met: MetClient, now: Instant, show: suspend (WeatherCard) -> Unit, progress: suspend (String) -> Unit = {}): String {
        val (spot, where, zone) = if (place.isNotEmpty()) {
            val t = phone.named(place).getOrElse { throw RhException("This phone could not look up \"${PlaceText.flat(place, 80)}\": it is offline or has no address lookup. Look the weather up on the web instead.") }
                ?: throw RhException("The address lookup of this phone does not know \"${PlaceText.flat(place, 80)}\". Call weather again with the town and its country, or look the weather up on the web.")
            Triple(t.spot, Place(t.name, t.region), zoneOf(t.spot.lon, phone.zone, now))
        } else {
            if (!attended) throw RhException(NO_POSITION)
            val s = phone.here()
            progress("Finding the town")
            val t = runCatching { phone.townOf(s) }.getOrNull()
            Triple(s, Place(t?.name.orEmpty(), t?.region.orEmpty(), near = true), phone.zone)
        }
        progress("Asking MET Norway")
        val card = try { Met.read(met.forecast(spot.lat, spot.lon), now, zone, where, phone.units) } catch (e: MetFault) { throw RhException(FAILED) }
        show(card)
        return WeatherWords.text(card)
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

    private suspend fun run(place: String, env: ToolEnv): String = answer(place, env.attended, AndroidPhone(env), client(env.prefs.value.weatherUrl.trim()), Instant.now(),
        show = { card -> env.step { it.copy(weather = card) } }, progress = env.progress)

    private class AndroidPhone(private val env: ToolEnv) : Phone {
        override suspend fun named(words: String): Result<Town?> = Position.towns(env.ctx, words)?.let { Result.success(it.firstOrNull()) } ?: Result.failure(RhException("no lookup"))
        override suspend fun here(): Spot {
            // A call the app made by itself has no place, also when the message names one.
            if (app.caboose.place.PlaceTools.elsewhere(env)) throw RhException("Position not read: the message names the place. Call weather again with place: that town or area.")
            LocationAccess.ready(env.ctx, env.attended)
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
