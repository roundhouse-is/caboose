package app.caboose.parcel

import android.content.Context
import app.caboose.folders.FolderDesk
import app.caboose.folders.FolderMail
import app.caboose.folders.FolderWork
import app.caboose.mail.Full
import app.caboose.mail.Linked
import app.caboose.mail.Mime
import app.caboose.mail.Relay
import app.caboose.shop.ShopLook
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

/**
 * Looks for mails that say a parcel waits, in every mailbox that may be read, with or without Your shopping. A mail that no server could read
 * stays on the list: the look is marked as done only when none is left.
 */
object ParcelLook {
    private const val PREF = "parcel_look"
    /** How far the first look goes back. No shop keeps a parcel much longer. */
    private const val FIRST_DAYS = 14L
    private const val KEEP_MS = 21 * 86_400_000L
    private const val STEP = 5
    private val turn = Mutex()
    private fun kv(ctx: Context) = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
    private fun <T> read(ctx: Context, k: String, none: T, of: (String) -> T) = runCatching { of(kv(ctx).getString(k, "")!!) }.getOrDefault(none)

    suspend fun look(ctx: Context, now: Long = System.currentTimeMillis(), services: List<ParcelService> = ParcelServices.all): Unit = turn.withLock {
        val app = ctx.applicationContext; val work = FolderDesk.work(app); val boxes = work.accounts()
        if (boxes.isEmpty()) return
        val last = kv(app).getLong("last", 0)
        val marks = withContext(Dispatchers.IO) { boxes.associate { it.id to runCatching { it.open().mark() }.getOrDefault("") } }
        // Nothing came since the last look that was read to its end.
        if (last > 0 && marks.values.all { it.isNotEmpty() } && marks == read(app, "marks", emptyMap<String, String>()) { Json.decodeFromString(it) }) return
        val model = try { work.model() } catch (e: CancellationException) { throw e } catch (_: Exception) { return }
        val since = if (last > 0) ShopLook.since(last) else ShopLook.since(now - (FIRST_DAYS - 2) * 86_400_000L)
        val found = withContext(Dispatchers.IO) { try { work.candidates(ParcelRead.TERMS, since, 200, readListHeaders = true) } catch (e: CancellationException) { throw e } catch (_: Exception) { null } } ?: return
        val dealt = read(app, "dealt", emptyMap<String, Long>()) { Json.decodeFromString(it) }.filterValues { now - it < KEEP_MS }.toMutableMap()
        val fresh = found.filter { !it.own && !it.failed && key(it) !in dealt }.sortedBy { it.at }
        val orders = if (fresh.isEmpty()) emptyList() else ParcelDesk.orders(app)
        for (some in fresh.chunked(STEP)) {
            val whole = try { work.fulls(some) } catch (e: CancellationException) { throw e } catch (_: Exception) { return }
            for ((m, box, full) in whole) {
                val pictures = full.parsed.linked.take(12)
                val sent = java.time.Instant.ofEpochMilli(m.at).atZone(work.zone).toLocalDateTime().toString().take(16)
                val input = ParcelRead.input(m.sender, m.subject, sent, m.text, pictures.map { it.near })
                // The server is away: what is left is read with the next look.
                val answer = try { parse(model.ask(ParcelRead.ASK, input)) ?: parse(model.ask(ParcelRead.ASK, input)) } catch (e: CancellationException) { throw e } catch (_: Exception) { return }
                if (answer != null) take(app, work, box, full, m, answer, orders, services)
                dealt[key(m)] = now; kv(app).edit().putString("dealt", Json.encodeToString(dealt.toMap())).apply()
            }
        }
        kv(app).edit().putLong("last", now).putString("marks", Json.encodeToString(marks)).apply()
        ParcelDesk.relink(app)
    }
    private fun key(m: FolderMail) = m.messageId.ifBlank { "${m.account}:${m.box}:${m.uid}" }
    private fun parse(s: String?): JsonObject? = s?.let { val a = it.indexOf('{'); val b = it.lastIndexOf('}'); if (a < 0 || b <= a) null else runCatching { Json.parseToJsonElement(it.substring(a, b + 1)) as? JsonObject }.getOrNull() }

    /** Keeps what [answer] says of the mail [m], as far as the mail and its sender bear it out. */
    internal suspend fun take(ctx: Context, work: FolderWork, box: Linked, full: Full, m: FolderMail, answer: JsonObject, orders: List<ParcelDesk.Order>, services: List<ParcelService> = ParcelServices.all) {
        val p = ParcelRead.accept(m.text + "\n" + m.subject, m.sender, m.at, answer, work.zone, services, m.senderName) ?: return
        val order = orders.firstOrNull { p.number.isNotEmpty() && it.parcel == p.number } ?: ParcelRead.order(m.text, answer).takeIf { it.isNotEmpty() }?.let { n -> orders.firstOrNull { it.number == n } }
        val who = sender(box, full, m, p, orders, order?.parcel == p.number && p.number.isNotEmpty(), work.accounts().map { it.address.lowercase() }, services)
        if (who.trust == Parcel.FAILED) return
        val kept = p.copy(order = order?.id.orEmpty(), trust = who.trust, relay = who.relay, poses = who.poses, silent = who.silent, forwarded = who.forwarded,
            mails = listOf(ParcelMail(m.account, m.box, m.uid, m.messageId, m.at, m.sender, m.senderName, m.subject)))
        if (kept.state != Parcel.WAITING || kept.kind == Parcel.NEIGHBOUR) return ParcelDesk.keep(ctx, kept, null)
        val inside = withContext(Dispatchers.Default) { ParcelCode.pick(full.parsed.pictures, p.number) }
        val link = if (inside != null) "" else full.parsed.linked.take(12).getOrNull(ParcelRead.picture(answer) - 1)?.url.orEmpty()
        // Loading a picture tells its site the address of the phone. Through a mask that is what the person hides, so it waits for a tap.
        val got = if (link.isNotEmpty() && who.trust == Parcel.CHECKED && who.relay.isEmpty()) ParcelDesk.fetch(link)?.let { b -> withContext(Dispatchers.Default) { ParcelCode.pick(listOf(b), p.number) } } else inside
        ParcelDesk.keep(ctx, kept.copy(link = if (got == null && who.trust != Parcel.UNSURE) link else ""), got)
    }

    internal class Who(val trust: String, val relay: String = "", val poses: Boolean = false, val silent: Boolean = false, val forwarded: Boolean = false)
    /** Who sent the mail [m], by the headers of [full] and not by its words, see [ParcelTrust]. */
    internal fun sender(box: Linked, full: Full, m: FolderMail, p: Parcel, orders: List<ParcelDesk.Order>, fits: Boolean, own: List<String>, services: List<ParcelService>): Who {
        val host = Mime.domain(m.sender); val relay = Relay.through(full.parsed, box.address, box.provider); val known = ParcelServices.ofHost(host, services)
        // A mail that somebody sent on is judged by the sender it names, which no provider can confirm.
        val forwarded = relay == null && m.sender != full.header.from
        val named = ParcelServices.named(p.carrier, services); val poses = named != null && known?.name != named.name
        val silent = if (forwarded) full.header.from.lowercase() in own else full.parsed.trace.none { it.first == "authentication-results" }
        val trust = ParcelTrust.of(failed = m.failed, proven = !forwarded && relay == null && host.isNotEmpty() && Relay.proven(full.parsed.trace, listOf(host), box.address, box.provider), known = known != null,
            ours = host.isNotEmpty() && orders.any { o -> o.shop.isNotEmpty() && (host == o.shop || host.endsWith(".${o.shop}")) }, relay = relay != null, relayProven = relay?.second == true,
            fits = fits, poses = poses, silent = silent, asks = p.asks)
        return Who(trust, relay?.first.orEmpty(), poses, silent && !forwarded && trust == Parcel.LIKELY, forwarded)
    }
}
