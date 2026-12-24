package app.caboose.place

import app.caboose.net.Http
import app.caboose.net.await
import app.caboose.net.reading
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import okhttp3.ConnectionPool
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.time.Duration
import java.time.Instant
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** How the person goes, as Transitous names it. */
enum class Way { WALK, CAR, TRANSIT }

/**
 * Travel times of [Transitous](https://transitous.org/api/), which volunteers run for open source apps. It gets the two points of the way,
 * rounded to about 100 m, the time and how the person goes, and nothing else. When it may be asked is for [TransitousBook]: a call here is one request.
 */
class Transitous(private val base: String = BASE, http: OkHttpClient = Http.client) {
    /**
     * A request that is sent again by itself or sent on to another address would be one that nobody counted. Another address of the server may
     * be tried while there is no connection, but once there is one, the request goes out one time.
     */
    private val http = http.newBuilder().connectionPool(ConnectionPool(0, 1, TimeUnit.MILLISECONDS)).followRedirects(false).followSslRedirects(false).callTimeout(LIMIT_S, TimeUnit.SECONDS)
        .addNetworkInterceptor { c -> if (c.request().tag(AtomicBoolean::class.java)?.getAndSet(true) == true) throw IOException("Sent already.") else c.proceed(c.request()) }.build()

    sealed interface Reply {
        /** [before]: how long before the time to be there the person has to go. It is longer than the way when the last bus is early. */
        data class Found(val way: Way, val minutes: Int, val before: Int) : Reply
        data object Nothing : Reply
        /** They ask not to be asked, for [seconds] when they say for how long. */
        data class Pause(val seconds: Long?) : Reply
    }

    /** [from] and [to] are "lat,lon" as rounded by the caller. */
    suspend fun ask(from: String, to: String, due: Instant, way: Way): Reply {
        val url = (base.trimEnd('/') + PATH).toHttpUrl().newBuilder().addQueryParameter("fromPlace", from).addQueryParameter("toPlace", to).addQueryParameter("time", due.toString()).addQueryParameter("arriveBy", "true")
            .addQueryParameter("directModes", if (way == Way.CAR) "CAR" else "WALK").addQueryParameter("maxDirectTime", "$DIRECT_S").addQueryParameter("detailedLegs", "false")
            // An empty list means that no timetable is searched.
            .apply { if (way != Way.TRANSIT) addQueryParameter("transitModes", "") }.build()
        return try {
            http.newCall(Request.Builder().url(url).header("User-Agent", Http.agent).header("Accept", "application/json").tag(AtomicBoolean::class.java, AtomicBoolean()).build()).await().reading { r ->
                when {
                    r.code == 200 -> { val src = r.body.source(); if (src.request(MOST_BYTES)) Reply.Nothing else read(src.buffer.readUtf8(), due, way) }
                    r.code == 429 || r.code == 403 || r.code >= 500 -> Reply.Pause(r.header("Retry-After")?.let { h -> h.trim().toLongOrNull() ?: r.headers.getDate("Retry-After")?.let { d -> (d.time - System.currentTimeMillis()) / 1000 } }?.coerceAtLeast(0))
                    else -> Reply.Nothing
                }
            }
        } catch (_: IOException) { Reply.Nothing }
    }

    companion object {
        const val BASE = "https://api.transitous.org"
        const val PATH = "/api/v6/plan"
        /** What has to stand beside a result. */
        const val SOURCES = "https://transitous.org/sources/"
        const val MAP_CREDIT = "https://www.openstreetmap.org/copyright"
        private const val LIMIT_S = 8L
        private const val DIRECT_S = 4 * 3600
        private const val MOST_BYTES = 4L shl 20

        internal fun read(json: String, due: Instant, way: Way): Reply {
            val root = runCatching { Json.parseToJsonElement(json) as? JsonObject }.getOrNull() ?: return Reply.Nothing
            class Trip(val seconds: Long, val start: Instant, val end: Instant)
            fun trips(k: String) = (root[k] as? JsonArray).orEmpty().mapNotNull { e ->
                val o = e as? JsonObject ?: return@mapNotNull null
                fun at(n: String) = runCatching { java.time.OffsetDateTime.parse((o[n] as? JsonPrimitive)?.contentOrNull).toInstant() }.getOrNull()
                Trip((o["duration"] as? JsonPrimitive)?.longOrNull?.takeIf { it > 0 } ?: return@mapNotNull null, at("startTime") ?: return@mapNotNull null, at("endTime") ?: return@mapNotNull null)
            }
            fun up(s: Long) = ((s + 59) / 60).toInt()
            val direct = trips("direct").minByOrNull { it.seconds }?.let { Reply.Found(if (way == Way.CAR) Way.CAR else Way.WALK, up(it.seconds), up(it.seconds)) }
            if (way != Way.TRANSIT) return direct ?: Reply.Nothing
            // The last one that is there on time. Where nothing goes, they send the way on foot alone.
            return trips("itineraries").filter { it.end <= due && it.start < it.end }.maxByOrNull { it.start }?.let { Reply.Found(Way.TRANSIT, up(it.seconds), up(Duration.between(it.start, due).seconds)) } ?: direct ?: Reply.Nothing
        }
    }
}

/**
 * Which requests were sent, so that the limits hold over a restart and an update: one for a booking by itself, never two in ten minutes for
 * one booking, ten a day for the phone, and none while they want a pause. A request is written down before it is sent.
 */
@Serializable
data class TransitousBook(val sent: List<Long> = emptyList(), /** When it was last asked for a way and for a booking. */ val asked: Map<String, Long> = emptyMap(), val pause: Long = 0, val step: Int = 0) {
    /** [id] is the way and [booking] the booking, which can have moved to another place. [tap]: the person asks. */
    fun may(id: String, booking: String, now: Long, tap: Boolean): Boolean {
        // A time further off than any limit was written while the clock was wrong.
        if (now < pause && pause - now <= PAUSE_MOST) return false
        if (sent.count { it > now - DAY && it <= now + DAY } >= A_DAY) return false
        if (!tap && id in asked) return false
        return listOf(id, booking).none { k -> asked[k]?.let { kotlin.math.abs(now - it) < AGAIN } == true }
    }
    fun began(id: String, booking: String, now: Long) = copy(sent = sent.filter { it > now - DAY && it <= now + DAY } + now, asked = asked.filterValues { it > now - KEEP } + (id to now) + (booking to now))
    fun ended(r: Transitous.Reply, now: Long) = when (r) {
        is Transitous.Reply.Pause -> copy(pause = now + (r.seconds?.times(1000)?.coerceIn(AGAIN, PAUSE_MOST) ?: (HOUR shl step.coerceIn(0, 5)).coerceAtMost(DAY)), step = if (r.seconds == null) (step + 1).coerceAtMost(5) else step)
        is Transitous.Reply.Found -> copy(step = 0)
        Transitous.Reply.Nothing -> this
    }
    val text get() = Json.encodeToString(serializer(), this)

    companion object {
        const val A_DAY = 10
        private const val HOUR = 3_600_000L; private const val DAY = 24 * HOUR; const val AGAIN = 600_000L; private const val KEEP = 14 * DAY; private const val PAUSE_MOST = 7 * DAY
        private val json = Json { ignoreUnknownKeys = true }
        /** A book that cannot be read may have been full. */
        fun of(s: String?, now: Long): TransitousBook = if (s == null) TransitousBook() else read(s) ?: TransitousBook(sent = List(A_DAY) { now })
        fun readable(s: String) = read(s) != null
        private fun read(s: String) = runCatching { json.decodeFromString<TransitousBook>(s) }.getOrNull()
    }
}
