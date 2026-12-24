package app.caboose.folders

import android.content.Context
import android.net.ConnectivityManager
import app.caboose.calendar.MomentCard
import app.caboose.data.AppLock
import app.caboose.place.LocationAccess
import app.caboose.place.PlaceText
import app.caboose.place.Position
import app.caboose.place.Transitous
import app.caboose.place.TransitousBook
import app.caboose.place.Way
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.random.Random
import app.caboose.place.Spot as Point

/**
 * What [Leave] needs from the phone and from the travel service. The position of the person is only in [here], and goes nowhere but rounded
 * to [Transitous]. The file "leave" has none of it, see [Leave.Kept], and "leave_asked" has the times of the requests. Neither is in a backup.
 */
object LeaveDesk {
    private const val KEPT = "kept"; private const val SPOTS = "spots"; private const val LAST = "last"; private const val ASKED = "asked"; private const val SEED = "seed"; private const val BOOK = "book"
    private val json = Json { ignoreUnknownKeys = true }
    private val AHEAD = Duration.ofHours(3); private val HOUR = Duration.ofHours(1)
    /** So that not every phone asks on the hour. */
    private const val SPREAD_S = 240
    /** Addresses looked up in one look, and how long a notice waits for them. */
    private const val LOOKUPS = 6; private const val LOOKUPS_MS = 4_000L

    @Volatile internal var here: Leave.Here? = null
    /** Null: nobody is asked, and the estimate stands. */
    internal var service: (Context) -> Transitous? = { app.caboose.agent.TripBuild.travel(it).takeIf(String::isNotEmpty)?.let(::Transitous) }
    internal var lookup: suspend (Context, String) -> Point? = Position::coords
    /** Counts the answers, for a page that shows one. */
    val news = MutableStateFlow(0)
    /** One request at a time. */
    private val line = Mutex()
    private val file = Any()

    private fun kv(ctx: Context) = ctx.getSharedPreferences("leave", Context.MODE_PRIVATE)
    private fun books(ctx: Context) = ctx.getSharedPreferences("leave_asked", Context.MODE_PRIVATE)
    /** Where an address is, or that the phone's lookup did not know it at [at]. */
    @Serializable private data class Found(val at: Long, val lat: Double? = null, val lon: Double? = null)
    private inline fun <reified T> read(ctx: Context, k: String): Map<String, T> = kv(ctx).getString(k, null)?.let { runCatching { json.decodeFromString<Map<String, T>>(it) }.getOrNull() }.orEmpty()

    internal fun known(ctx: Context): Leave.Known = Leave.Known(read<Found>(ctx, SPOTS).mapNotNull { (k, f) -> if (f.lat != null && f.lon != null) k to Point(f.lat, f.lon) else null }.toMap(), read(ctx, KEPT), Leave.By.entries.firstOrNull { it.name == kv(ctx).getString(LAST, null) }, here)
    private fun keep(ctx: Context, id: String, now: Instant, until: Instant, change: (Leave.Kept) -> Leave.Kept) = synchronized(file) {
        val all = read<Leave.Kept>(ctx, KEPT).filterValues { it.until > now.toEpochMilli() }
        kv(ctx).edit().putString(KEPT, json.encodeToString(all + (id to change(all[id] ?: Leave.Kept(until.plus(Duration.ofDays(3)).toEpochMilli()))))).commit()
    }

    // ---- what is known ----

    /** The moments of the next day with their plans. Addresses without a place are looked up on the phone once. */
    suspend fun plans(ctx: Context, all: List<Ahead.One>, now: ZonedDateTime): List<Ahead.One> {
        val at = now.toInstant()
        if (all.none { !it.card.closed && it.card.timed && it.card.at > at && it.card.at <= at.plus(Leave.NEAR) && it.card.address.isNotBlank() && Leave.due(it.card, now.zone) != null }) return all
        places(ctx, all, at)
        return Leave.fill(all, known(ctx), at, now.zone)
    }

    private suspend fun places(ctx: Context, all: List<Ahead.One>, now: Instant) {
        val had = read<Found>(ctx, SPOTS).filterValues { it.lat != null || now.toEpochMilli() - it.at in 0..HOUR.toMillis() }
        val near = all.map { it.card }.filter { c -> c.legType == Leg.STAY && c.at < now.plus(Leave.NEAR) && c.at > now.minus(Duration.ofDays(60)) || c.at > now.minus(Duration.ofHours(12)) && c.at <= now.plus(Leave.NEAR) }.sortedByDescending { it.at }
        val new = near.flatMap { c -> listOfNotNull(c.address.takeIf { c.lat == 0.0 && c.lon == 0.0 }, c.arrives?.let { a -> a.address.takeIf { a.lat == 0.0 && a.lon == 0.0 } }) }.filter { it.isNotBlank() && it !in had }.distinct().take(LOOKUPS)
        if (new.isEmpty()) return
        val got = HashMap<String, Found>()
        withTimeoutOrNull(LOOKUPS_MS) { for (a in new) { val p = try { lookup(ctx, a) } catch (e: CancellationException) { throw e } catch (_: Exception) { null }; got[a] = Found(now.toEpochMilli(), p?.lat, p?.lon) } }
        if (got.isEmpty()) return
        synchronized(file) { kv(ctx).edit().putString(SPOTS, json.encodeToString((read<Found>(ctx, SPOTS) + got).entries.sortedByDescending { it.value.at }.take(60).associate { it.toPair() })).commit() }
    }

    /** What the page of a folder says of its [card]: the plan, worked out over all folders. Null where nothing true can be said. */
    suspend fun of(ctx: Context, card: MomentCard.Card, now: ZonedDateTime = ZonedDateTime.now()): Leave.Plan? = one(ctx, card, now)?.second?.plan
    private suspend fun one(ctx: Context, card: MomentCard.Card, now: ZonedDateTime): Pair<List<Ahead.One>, Ahead.One>? {
        val all = AheadWatch.planned(ctx, now, card.folderId); val c = if (card.role == "boarding" || card.role == "gate") "departure" else card.role
        return all.firstOrNull { it.card.folderId == card.folderId && it.card.legType == card.legType && it.card.role == c && it.card.sources.any(card.sources::contains) }?.let { all to it }
    }

    /** The moment that a notice is about. */
    suspend fun card(ctx: Context, folder: Long, entry: Long, key: String, now: ZonedDateTime = ZonedDateTime.now()): MomentCard.Card? = AheadWatch.planned(ctx, now).firstOrNull { it.key == key && it.card.folderId == folder && it.card.entryId == entry }?.card
    /** What the notice of the way calls the place of [card]. Of a health folder under the lock no notice says where it is, also while the lock is open. */
    suspend fun called(ctx: Context, card: MomentCard.Card): String =
        if (AppLock.applies(ctx) && FolderDesk.dao(ctx).one(card.folderId)?.kind == Folder.HEALTH) "your appointment" else card.company.ifBlank { card.place }.ifBlank { card.title }
    /** Where [card] is, as far as it is known already. */
    fun spot(ctx: Context, card: MomentCard.Card): Point? = Leave.to(card, known(ctx))

    // ---- the position ----

    /** True when the first card that needs it may ask for the location. An answer is for good; the Tools tab has the switch. */
    fun mayAsk(ctx: Context) = !kv(ctx).getBoolean(ASKED, false) && !LocationAccess.has(ctx)
    fun answered(ctx: Context) { kv(ctx).edit().putBoolean(ASKED, true).commit() }
    /** The card needs the location: it is timed, its place is known, it is near, and no start is. */
    suspend fun wants(ctx: Context, card: MomentCard.Card, now: ZonedDateTime = ZonedDateTime.now()): Boolean {
        if (!mayAsk(ctx)) return false
        val (_, o) = one(ctx, card, now) ?: return false; val c = o.card
        return o.plan == null && !c.closed && Leave.due(c, now.zone) != null && c.at > now.toInstant() && c.at.atZone(now.zone).toLocalDate().minusDays(1).atTime(Ahead.EVENING).atZone(now.zone) <= now && Leave.to(c, known(ctx)) != null
    }

    /**
     * Reads the position for [card] when it is of today, with the app on the screen and at most once in ten minutes, and keeps of it how far it
     * was. True when there is something new.
     */
    suspend fun look(ctx: Context, card: MomentCard.Card, now: ZonedDateTime = ZonedDateTime.now()): Boolean {
        if (!card.timed || card.address.isBlank() || card.at <= now.toInstant() || card.at.atZone(now.zone).toLocalDate() != now.toLocalDate()) return false
        if (!LocationAccess.has(ctx) || !LocationAccess.shown() || !Position.on(ctx)) return false
        if (here?.let { Duration.between(it.read, now.toInstant()).toMillis() in 0 until TransitousBook.AGAIN } != true) {
            val precise = LocationAccess.precise(ctx)
            val fix = Position.last(ctx, precise)?.takeIf { it.ageMs <= 120_000 } ?: Position.now(ctx, precise) ?: return false
            here = Leave.Here(fix, now.toInstant())
        }
        return started(ctx, card, now)
    }
    internal suspend fun started(ctx: Context, card: MomentCard.Card, now: ZonedDateTime): Boolean {
        val (_, o) = one(ctx, card, now) ?: return false; val k = known(ctx); val p = o.plan ?: return false; val read = p.start.read ?: return true
        if (p.start.spot != null) Leave.to(o.card, k)?.let { to -> keep(ctx, Leave.id(o, to), now.toInstant(), o.card.at) { it.copy(read = read.toEpochMilli(), far = Leave.far(p.start.metres)) } }
        return true
    }

    // ---- the travel service ----

    /** When the service is asked for [o]: three hours before it, or an hour before the estimated time to leave. Null: not by itself. */
    internal fun asks(ctx: Context, o: Ahead.One, now: ZonedDateTime): Instant? {
        val p = o.plan?.takeIf { !it.there && it.about && it.start.spot != null } ?: return null
        if (p.start.kind == Leave.Kind.HERE && (here?.within ?: Double.MAX_VALUE) > Leave.SHARP_M) return null
        val to = Leave.to(o.card, known(ctx)) ?: return null; val id = Leave.id(o, to)
        if (service(ctx) == null || now.toInstant() >= p.leave || !book(ctx, now.toInstant()).may(id, o.key, now.toInstant().toEpochMilli(), tap = false)) return null
        return minOf(o.card.at.minus(AHEAD), p.leave.minus(HOUR)).plusSeconds(Random(seed(ctx) xor id.hashCode().toLong()).nextLong(SPREAD_S.toLong()))
    }
    private fun seed(ctx: Context): Long = synchronized(file) { kv(ctx).run { if (contains(SEED)) getLong(SEED, 0) else Random.nextLong().also { edit().putLong(SEED, it).commit() } } }
    private fun book(ctx: Context, now: Instant) = TransitousBook.of(books(ctx).getString(BOOK, null), now.toEpochMilli())

    /** Asks for the first moment of [all] whose time to ask has come. True when there is an answer. */
    suspend fun due(ctx: Context, all: List<Ahead.One>, now: ZonedDateTime): Boolean {
        val o = all.filter { asks(ctx, it, now)?.let { t -> t <= now.toInstant() } == true }.minByOrNull { it.card.at } ?: return false
        return ask(ctx, o.card, now, tap = false)
    }

    /** One request for the way to [card], when the limits allow it. An error changes nothing: the estimate stands. */
    suspend fun ask(ctx: Context, card: MomentCard.Card, now: ZonedDateTime, tap: Boolean): Boolean = line.withLock {
        val (_, o) = one(ctx, card, now) ?: return@withLock false; val p = o.plan?.takeIf { !it.there } ?: return@withLock false; val at = now.toInstant(); val ms = at.toEpochMilli()
        val from = p.start.spot ?: return@withLock false; val to = Leave.to(o.card, known(ctx)) ?: return@withLock false; val due = Leave.due(o.card, now.zone) ?: return@withLock false
        if (p.start.kind == Leave.Kind.HERE && (here?.within ?: Double.MAX_VALUE) > Leave.SHARP_M) return@withLock false
        val id = Leave.id(o, to); val service = service(ctx) ?: return@withLock false; val book = book(ctx, at)
        // Without a network nothing would be sent, so the one request is not used up.
        if (ctx.getSystemService(ConnectivityManager::class.java).activeNetwork == null || !book.may(id, o.key, ms, tap)) return@withLock false
        val sent = book.began(id, o.key, ms)
        if (!books(ctx).edit().putString(BOOK, sent.text).commit()) return@withLock false
        val r = service.ask(Leave.place(from), Leave.place(to), due, when (p.by) { Leave.By.FOOT -> Way.WALK; Leave.By.CAR -> Way.CAR; Leave.By.TRANSIT -> Way.TRANSIT })
        books(ctx).edit().putString(BOOK, sent.ended(r, ms).text).commit()
        if (r !is Transitous.Reply.Found) return@withLock false
        // Asked for a bus, they say that walking is all there is.
        val by = when (r.way) { Way.WALK -> Leave.By.FOOT; Way.CAR -> Leave.By.CAR; Way.TRANSIT -> Leave.By.TRANSIT }
        keep(ctx, id, at, o.card.at) { k -> k.copy(answer = Leave.Answer(by, r.minutes, r.before, if (p.start.kind == Leave.Kind.HERE) "" else Leave.place(from), ms), by = k.by ?: by.takeIf { it != p.by }).let { if (p.start.kind == Leave.Kind.HERE) it.copy(read = p.start.read!!.toEpochMilli(), far = Leave.far(p.start.metres)) else it } }
        news.update { it + 1 }
        true
    }

    /** The person chose how to go to [card], and the choice holds for the next ones too. */
    suspend fun choose(ctx: Context, card: MomentCard.Card, by: Leave.By, now: ZonedDateTime = ZonedDateTime.now()) {
        val (_, o) = one(ctx, card, now) ?: return; val to = Leave.to(o.card, known(ctx)) ?: return
        keep(ctx, Leave.id(o, to), now.toInstant(), o.card.at) { it.copy(by = by) }; kv(ctx).edit().putString(LAST, by.name).commit(); news.update { it + 1 }
    }
}
