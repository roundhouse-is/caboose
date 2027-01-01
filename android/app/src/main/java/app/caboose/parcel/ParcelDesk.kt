package app.caboose.parcel

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import app.caboose.actions.ActionsStore
import app.caboose.folders.FolderDesk
import app.caboose.folders.TravelCodeFormat
import app.caboose.folders.TravelCodeScanner
import app.caboose.net.Http
import app.caboose.shop.ShopDesk
import app.caboose.shop.ShopOrders
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Base64
import java.util.Locale
import java.util.UUID
import java.util.concurrent.TimeUnit

/** The parcels with their pictures by name, for the locked backup. */
@Serializable
data class ParcelCopy(val parcels: List<Parcel>, val pictures: Map<String, String> = emptyMap())

/** A picture with a code in it, and what the reader of the phone read there. */
class CodePicture(val bytes: ByteArray, val value: String, val format: String, val raw: ByteArray, /** Too small or too blurred to be shown to a scanner as it is. */ val poor: Boolean)

/** Finds the code for the pick-up among the pictures of a mail, on the phone and without a model. */
object ParcelCode {
    private const val SMALL = 240
    private val digits = Regex("\\d{6,}")

    /** The code of the pictures [l]: the one that holds the number, else one that is no address, else an address with a long number in it. A link to an app or a site is none. */
    fun pick(l: List<ByteArray>, number: String): CodePicture? = pickFrom(readAll(l), number)
    internal fun readAll(l: List<ByteArray>): List<CodePicture> = l.mapNotNull(::read)
    internal fun pickFrom(l: List<CodePicture>, number: String, onlyNamed: Boolean = false): CodePicture? = l.filter { !it.value.startsWith("http", true) || digits.containsMatchIn(it.value) }
        .filter { !onlyNamed || number.isNotEmpty() && it.value.filter(Char::isLetterOrDigit).contains(number, true) }
        .minByOrNull { if (number.isNotEmpty() && it.value.filter(Char::isLetterOrDigit).contains(number, true)) 0 else if (!it.value.startsWith("http", true)) 1 else 2 }

    fun read(bytes: ByteArray): CodePicture? {
        val b = bitmap(bytes) ?: return null
        // A small code without a white edge is read when it is larger and has one.
        val by = if (minOf(b.width, b.height) < 400) 3 else 1; val edge = 24
        val on = Bitmap.createBitmap(b.width * by + 2 * edge, b.height * by + 2 * edge, Bitmap.Config.ARGB_8888)
        Canvas(on).apply { drawColor(Color.WHITE); drawBitmap(b, null, android.graphics.Rect(edge, edge, edge + b.width * by, edge + b.height * by), null) }
        val px = IntArray(on.width * on.height); on.getPixels(px, 0, on.width, 0, 0, on.width, on.height)
        val hits = TravelCodeScanner.scanPixels(px, on.width, on.height, all = true)
        // With two codes in one picture nobody can say which is meant, so the picture is shown as it is.
        val hit = hits.firstOrNull() ?: return null
        val square = hit.format == TravelCodeFormat.QR || hit.format == TravelCodeFormat.AZTEC
        return CodePicture(bytes, hits.joinToString(" ") { it.value }, hit.format, if (hits.size == 1) hit.raw else ByteArray(0), square && hits.size == 1 && (hit.blurry || minOf(b.width, b.height) < SMALL))
    }

    /** A picture of a mail, no larger than the phone can hold. */
    fun bitmap(bytes: ByteArray): Bitmap? = runCatching {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }; BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
        if (o.outWidth <= 0 || o.outHeight <= 0) return null
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = generateSequence(1) { it * 2 }.first { maxOf(o.outWidth, o.outHeight) / it <= 2400 } })
    }.getOrNull()
}

/** The one picture that a mail only links to. */
object ParcelLink {
    private val http: OkHttpClient by lazy { Http.client.newBuilder().callTimeout(20, TimeUnit.SECONDS).followRedirects(false).followSslRedirects(false).build() }
    private const val MOST = 2_000_000L
    private const val STEPS = 5

    /** Whether the way from [from] to [to] is followed. Another host would learn of the phone too, so that takes a tap. */
    fun follows(from: String, to: String, tapped: Boolean): Boolean {
        val a = from.toHttpUrlOrNull() ?: return false; val b = to.toHttpUrlOrNull() ?: return false
        return b.isHttps && (tapped || a.host == b.host)
    }

    /** Loads [url]. Only over https, without a cookie or a name of the person. */
    suspend fun load(url: String, tapped: Boolean, client: OkHttpClient = http): ByteArray? = withContext(Dispatchers.IO) {
        try {
            var at = url.toHttpUrlOrNull()?.takeIf { it.isHttps } ?: return@withContext null
            repeat(STEPS) {
                client.newCall(Request.Builder().url(at).header("Accept", "image/*").build()).execute().use { r ->
                    if (!r.isRedirect) return@withContext if (!r.isSuccessful) null else r.body?.source()?.let { s -> s.request(MOST + 1); if (s.buffer.size > MOST) null else s.readByteArray() }
                    at = r.header("Location")?.let(at::resolve)?.takeIf { follows("$at", "$it", tapped) } ?: return@withContext null
                }
            }
            null
        } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
    }
}

/** The parcels of the phone. They lie in the app's own files, with the pictures of their codes, and nothing of them is logged. */
object ParcelDesk {
    private val json = Json { ignoreUnknownKeys = true }
    private val turn = Mutex()
    private val state = MutableStateFlow<List<Parcel>?>(null)
    /** The parcel whose page is open, and whether its code is. A notice, a row and the card open it. */
    val open = MutableStateFlow<Open?>(null)
    data class Open(val id: String, val code: Boolean = false, /** Its newest mail. */ val mail: Boolean = false)

    private fun dir(ctx: Context) = File(ctx.applicationContext.filesDir, "parcels")
    fun picture(ctx: Context, p: Parcel): ByteArray? = p.picture.takeIf { it.isNotEmpty() }?.let { runCatching { File(dir(ctx), it).readBytes() }.getOrNull() }
    val region: String get() = Locale.getDefault().country
    val zone: ZoneId get() = ZoneId.systemDefault()

    private fun load(ctx: Context): List<Parcel> = state.value ?: synchronized(state) {
        state.value ?: runCatching { json.decodeFromString<List<Parcel>>(File(dir(ctx), "parcels.json").readText()) }.getOrDefault(emptyList()).also { state.value = it }
    }
    fun all(ctx: Context): List<Parcel> = load(ctx)
    fun flow(ctx: Context): StateFlow<List<Parcel>?> { load(ctx); return state.asStateFlow() }
    fun one(ctx: Context, id: String): Parcel? = load(ctx).firstOrNull { it.id == id }

    private fun save(ctx: Context, l: List<Parcel>) {
        val d = dir(ctx).apply { mkdirs() }; val f = File(d, "parcels.json"); val new = File(d, "parcels.new")
        new.writeText(json.encodeToString(l)); if (!new.renameTo(f)) { f.delete(); new.renameTo(f) }
        val held = l.map { it.picture }.toSet() + "parcels.json"
        d.listFiles()?.forEach { if (it.name !in held) it.delete() }
        state.value = l
    }

    /** Changes the parcels and brings the lists, the widget and the notices in line. */
    suspend fun change(ctx: Context, now: ZonedDateTime = ParcelWatch.now(), by: (List<Parcel>) -> List<Parcel>) {
        val done = withContext(Dispatchers.IO) { turn.withLock { val was = load(ctx); val l = by(was); if (l != was) save(ctx, l); l != was } }
        if (done) { ActionsStore.bump(); ParcelWatch.run(ctx, now) }
    }

    /** Keeps the parcel of one mail with its code, see [ParcelJoin.add]. */
    suspend fun keep(ctx: Context, p: Parcel, code: CodePicture?) {
        val name = if (code == null) "" else UUID.randomUUID().toString()
        if (code != null) withContext(Dispatchers.IO) { dir(ctx).mkdirs(); File(dir(ctx), name).writeBytes(code.bytes) }
        change(ctx) { ParcelJoin.tidy(ParcelJoin.add(it, with(p, name, code)) { UUID.randomUUID().toString() }, System.currentTimeMillis()) }
        // What nobody took is of no use.
        if (code != null && load(ctx).none { it.picture == name }) withContext(Dispatchers.IO) { File(dir(ctx), name).delete() }
    }
    private fun with(p: Parcel, name: String, c: CodePicture?) = if (c == null) p else p.copy(picture = name, raw = Base64.getEncoder().encodeToString(c.raw), format = c.format, poor = c.poor, link = "")

    /** What the person says of a parcel. The returned step takes it back. */
    suspend fun say(ctx: Context, id: String, now: String): (suspend () -> Unit)? {
        val was = one(ctx, id) ?: return null
        change(ctx) { l -> l.map { if (it.id == id) it.copy(state = now, stateAt = System.currentTimeMillis(), mine = true) else it } }
        val order = was.order.toLongOrNull().takeIf { now == Parcel.PICKED && !more(ctx, was) }?.takeIf { ShopDesk.dao(ctx).page(it)?.receivedAt == 0L }?.let { ShopDesk.markReceived(ctx, it, all = false) }
        val back: suspend () -> Unit = { order?.invoke(); change(ctx) { l -> l.map { if (it.id == id) it.copy(state = was.state, stateAt = was.stateAt, mine = was.mine) else it } } }
        undo = id to back
        return back
    }

    /** Another parcel of the same order still waits, so the order is not there as a whole. */
    private fun more(ctx: Context, p: Parcel) = p.order.isNotEmpty() && load(ctx).any { it.id != p.id && it.order == p.order && it.state == Parcel.WAITING && !it.unsure }

    /** The person says that a parcel of an unknown sender is real. From then on it is one like any other. The returned step takes it back. */
    suspend fun real(ctx: Context, id: String): (suspend () -> Unit)? {
        val was = one(ctx, id)?.takeIf { it.unsure && it.state == Parcel.WAITING } ?: return null
        var changed = false
        change(ctx) { l ->
            changed = false
            l.map { if (it.id == id && it.unsure && it.state == Parcel.WAITING) { changed = true; it.copy(real = true) } else it }
        }
        if (!changed) return null
        undo?.takeIf { it.first == id }?.let { undo = null }
        return { change(ctx) { l -> l.map { if (it.id == id && it.state == Parcel.WAITING && !it.mine && it.trust == Parcel.UNSURE) it.copy(real = was.real) else it } } }
    }

    /** The person has the whole [order], so nothing of it waits any more. The returned step takes that back. */
    suspend fun received(ctx: Context, order: Long, at: Long): suspend () -> Unit {
        val ids = load(ctx).filter { it.order == "$order" && it.state == Parcel.WAITING && !it.unsure }.map { it.id }.toSet()
        change(ctx) { l -> l.map { if (it.id in ids) it.copy(state = Parcel.PICKED, stateAt = at, mine = true) else it } }
        undo?.takeIf { it.first in ids }?.let { undo = null }
        return { change(ctx) { l -> l.map { if (it.id in ids && it.state == Parcel.PICKED && it.stateAt == at) it.copy(state = Parcel.WAITING, stateAt = 0, mine = false) else it } } }
    }

    /** The [order] that was received at [at] is not here: the parcels that this closed wait again. The returned step takes that back. */
    suspend fun notHere(ctx: Context, order: Long, at: Long): suspend () -> Unit {
        // Picked up on a parcel comes a moment before the order is received by it.
        val was = load(ctx).filter { it.order == "$order" && it.state == Parcel.PICKED && it.mine && it.stateAt in at - MOMENT_MS..at }.associateBy { it.id }
        change(ctx) { l -> l.map { if (it.id in was) it.copy(state = Parcel.WAITING, stateAt = 0, mine = false) else it } }
        undo?.takeIf { it.first in was }?.let { undo = null }
        return { change(ctx) { l -> l.map { p -> was[p.id]?.let { p.copy(state = it.state, stateAt = it.stateAt, mine = it.mine) } ?: p } } }
    }
    private const val MOMENT_MS = 10_000L

    /** Takes back what the person said, also after a restart. */
    suspend fun back(ctx: Context, id: String) {
        val was = one(ctx, id) ?: return
        undo?.takeIf { it.first == id }?.let { undo = null; it.second(); return }
        if (was.state == Parcel.WAITING && !was.mine && was.real && was.trust == Parcel.UNSURE) {
            change(ctx) { l -> l.map { if (it.id == id && it.state == Parcel.WAITING && !it.mine && it.real && it.trust == Parcel.UNSURE) it.copy(real = false) else it } }
            return
        }
        change(ctx) { l -> l.map { if (it.id == id && it.mine) it.copy(state = Parcel.WAITING, stateAt = 0, mine = false) else it } }
        // Received is taken back too, when it was this parcel that made it so.
        was.order.toLongOrNull()?.takeIf { was.state == Parcel.PICKED && ShopDesk.dao(ctx).page(it)?.receivedAt?.let { t -> t >= was.stateAt } == true }?.let { ShopDesk.dao(ctx).setReceived(it, 0); ActionsStore.bump() }
    }
    @Volatile private var undo: Pair<String, suspend () -> Unit>? = null

    // ---- a picture that the mail only links to ----

    /** Loads the one picture at an address, see [ParcelLink.load]. The second value says that the person tapped for it. A test puts its own. */
    @Volatile var fetch: suspend (String, Boolean) -> ByteArray? = { url, tapped -> ParcelLink.load(url, tapped) }

    /** Loads the linked code of [id], as the person asked. False when it did not load or holds no code. */
    suspend fun getCode(ctx: Context, id: String): Boolean {
        val p = one(ctx, id) ?: return false; if (p.link.isEmpty()) return p.picture.isNotEmpty()
        val c = fetch(p.link, true)?.let { withContext(Dispatchers.Default) { ParcelCode.pick(listOf(it), p.number) } } ?: return false
        val name = UUID.randomUUID().toString()
        withContext(Dispatchers.IO) { dir(ctx).mkdirs(); File(dir(ctx), name).writeBytes(c.bytes) }
        change(ctx) { l -> l.map { if (it.id == id) with(it, name, c) else it } }
        return true
    }

    // ---- orders ----

    /** The kept orders, each with its order number, its parcel number and the domain of its shop. */
    internal suspend fun orders(ctx: Context): List<Order> {
        val dao = ShopDesk.dao(ctx); val shopping = dao.shoppingOnce() ?: return emptyList()
        return dao.ordersOnce(shopping.id).filter { FolderDesk.dao(ctx).one(it.folderId)?.state == app.caboose.folders.Folder.KEPT }.map { page ->
            val x = ShopOrders.piece(ctx, page); Order(page.folderId.toString(), page.number, flat(x.parcel), page.shop.lowercase())
        }
    }
    internal class Order(val id: String, val number: String, val parcel: String, val shop: String)
    internal fun flat(s: String) = s.filter(Char::isLetterOrDigit)

    /** Joins parcels to orders whose mail brought the number only later. */
    suspend fun relink(ctx: Context) {
        val orders = orders(ctx); if (orders.isEmpty()) return
        change(ctx) { l -> l.map { p ->
            val o = if (p.order.isEmpty() && p.number.isNotEmpty()) orders.firstOrNull { it.parcel == p.number } else null
            if (o == null) p else p.copy(order = o.id, trust = if (p.trust == Parcel.LIKELY && p.relay.isNotEmpty()) Parcel.MASK else p.trust)
        } }
    }
    /** The parcels of the order [id] that still say something. */
    fun ofOrder(l: List<Parcel>, id: Long) = l.filter { it.order == id.toString() }

    // ---- the backup ----

    fun copy(ctx: Context): ParcelCopy { val l = load(ctx); return ParcelCopy(l, l.mapNotNull { p -> picture(ctx, p)?.let { p.picture to Base64.getEncoder().encodeToString(it) } }.toMap()) }
    suspend fun replace(ctx: Context, c: ParcelCopy) {
        val names = Regex("[A-Za-z0-9-]{1,64}")
        withContext(Dispatchers.IO) { dir(ctx).mkdirs(); c.pictures.filterKeys(names::matches).forEach { (n, b) -> runCatching { File(dir(ctx), n).writeBytes(Base64.getDecoder().decode(b)) } } }
        change(ctx) { c.parcels.map { p -> if (p.picture in c.pictures && names.matches(p.picture)) p else p.copy(picture = "") } }
    }

    /** For tests and the debug seed. */
    internal fun forget() { state.value = null }
}
