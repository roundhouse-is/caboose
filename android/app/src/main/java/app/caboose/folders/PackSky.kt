package app.caboose.folders

import android.content.Context
import android.net.ConnectivityManager
import app.caboose.calendar.BringLines
import app.caboose.place.Located
import app.caboose.place.Position
import app.caboose.weather.Met
import app.caboose.weather.Sky
import app.caboose.weather.WeatherTool
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale

/**
 * Where the places of a trip are and what the weather will be, kept in files of the cache and so in no backup. The forecast of a place is asked for only
 * by [ask], which the open packing list calls: the terms of MET Norway allow no request in the background.
 */
object PackSky {
    /** Where a place is, or that the phone's lookup did not know it at [at]. [code] and [land]: its country. */
    @Serializable class Where(val at: Long, val lat: Double? = null, val lon: Double? = null, val code: String = "", val land: String = "", val zone: String = "")
    /** What MET said for a place [at] that time, good [until]. */
    @Serializable class Kept(val at: Long, val until: Long, val days: Map<String, Packing.Day>)
    /** [same]: which two lines of what to bring mean the same, by [BringLines.key]. */
    @Serializable class Known(val places: Map<String, Where> = emptyMap(), val same: Map<String, Boolean> = emptyMap())
    /** A town of the trip and the address of the stay there, which finds the right one of two towns with one name. */
    data class Town(val name: String, val address: String)

    internal var lookup: suspend (Context, String) -> List<Located>? = Position::whereabouts
    internal var land: (String) -> String = { code -> if (code.isEmpty()) "" else Locale("", code).getDisplayCountry(Locale.ENGLISH) }
    internal var online: (Context) -> Boolean = { it.getSystemService(ConnectivityManager::class.java).activeNetwork != null }

    private const val AGAIN_MS = 3_600_000L; private const val MOST = 80
    private val json = Json { ignoreUnknownKeys = true }
    private val turn = Mutex()

    private fun dir(ctx: Context) = File(ctx.cacheDir, "packing")
    private inline fun <reified T> read(f: File): T? = runCatching { json.decodeFromString<T>(f.readText()) }.getOrNull()
    private inline fun <reified T> write(f: File, x: T) { f.parentFile?.mkdirs(); val to = File(f.path + ".new"); to.writeText(json.encodeToString(x)); to.renameTo(f) }
    private fun known(ctx: Context) = File(dir(ctx), "places.json")
    private fun sky(ctx: Context, w: Where) = File(dir(ctx), Met.query(w.lat!!, w.lon!!) + ".json")

    fun kept(ctx: Context): Known = read(known(ctx)) ?: Known()
    fun where(k: Known, t: Town): Where? = k.places[t.address]?.takeIf { it.lat != null } ?: k.places[t.name]
    fun of(ctx: Context, w: Where): Kept? = if (w.lat == null) null else read(sky(ctx, w))
    fun clear(ctx: Context) { dir(ctx).deleteRecursively() }

    private suspend fun put(ctx: Context, change: (Known) -> Known) = turn.withLock { withContext(Dispatchers.IO) { write(known(ctx), change(kept(ctx))) } }
    suspend fun same(ctx: Context, answers: Map<String, Boolean>) = put(ctx) { k -> Known(k.places, (k.same + answers).entries.toList().takeLast(MOST).associate { it.toPair() }) }

    /** Looks up on the phone the [towns] that it does not know yet. True when something new is known. */
    suspend fun places(ctx: Context, towns: List<Town>, now: Instant): Boolean {
        val k = kept(ctx); val ms = now.toEpochMilli(); val got = LinkedHashMap<String, Where>()
        fun asked(words: String) = (got[words] ?: k.places[words])?.let { it.lat != null || ms - it.at in 0..AGAIN_MS } == true
        for (t in towns.distinct()) for (words in listOf(t.address, t.name)) {
            if (words.isBlank()) continue
            if (!asked(words)) {
                val l = try { lookup(ctx, words) } catch (e: CancellationException) { throw e } catch (_: Exception) { null } ?: continue
                got[words] = l.firstOrNull()?.let { Where(ms, it.spot.lat, it.spot.lon, it.country, land(it.country), it.zone) } ?: Where(ms)
            }
            if ((got[words] ?: k.places[words])?.lat != null) break
        }
        if (got.isEmpty()) return false
        put(ctx) { x -> Known((x.places + got).entries.sortedByDescending { it.value.at }.take(MOST).associate { it.toPair() }, x.same) }
        return true
    }

    /** Asks MET for each of [places] whose forecast is too old, once for each point. Gives how it went. */
    suspend fun ask(ctx: Context, places: List<Where>, now: Instant): Packing.Net = turn.withLock { withContext(Dispatchers.IO) {
        var net = Packing.Net.FINE
        for (w in places.filter { it.lat != null }.distinctBy { sky(ctx, it).name }) {
            val old = of(ctx, w); if (old != null && now.toEpochMilli() < old.until) continue
            if (!online(ctx)) { net = Packing.Net.OFFLINE; continue }
            try {
                val a = WeatherTool.held(ctx, w.lat!!, w.lon!!); val zone = Zones.of(w.zone) ?: WeatherTool.zoneOf(w.lon, ZoneId.systemDefault(), now)
                val today = now.atZone(zone).toLocalDate()
                val new = Met.days(a.body, now, zone).map { (d, x) -> "$d" to Packing.Day(x.high, x.low, x.chance, x.mm, Sky.snows(x.sky)) }.toMap()
                write(sky(ctx, w), Kept(a.at, a.until, merged(old?.days.orEmpty(), new, today)))
            } catch (e: CancellationException) { throw e } catch (_: Exception) { net = if (online(ctx)) Packing.Net.FAILED else Packing.Net.OFFLINE }
        }
        net
    } }

    /** What is known of the days after an answer: a day that is over keeps what was said of it, so that the count of a trip that has begun stays, and of today the hours that are over count too. */
    internal fun merged(old: Map<String, Packing.Day>, new: Map<String, Packing.Day>, today: LocalDate): Map<String, Packing.Day> {
        val t = "$today"; val gone = old.filterKeys { it < t }.entries.sortedBy { it.key }.takeLast(30).associate { it.toPair() }
        val now = old[t]?.let { a -> new[t]?.let { b -> Packing.Day(maxOf(a.high, b.high), minOf(a.low, b.low), listOfNotNull(a.chance, b.chance).maxOrNull(), maxOf(a.mm, b.mm), a.snow || b.snow) } ?: a }
        return gone + new + listOfNotNull(now?.let { t to it })
    }
}
