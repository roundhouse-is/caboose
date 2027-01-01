package app.caboose.parcel

import android.content.Context
import app.caboose.folders.FolderDesk
import app.caboose.folders.FolderMail
import app.caboose.folders.FolderWork
import app.caboose.mail.Forwarded
import app.caboose.mail.Full
import app.caboose.mail.Linked
import app.caboose.mail.MailText
import app.caboose.mail.Mime
import app.caboose.mail.Relay
import app.caboose.shop.ShopLook
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

/**
 * Looks for mails that say a parcel waits, in every mailbox that may be read, with or without Your shopping. Each mailbox has its own last look: it counts
 * only when all its mails were read, so what no server could read, and a mailbox that could not be asked, stay on the list.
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

    /** The end of the last look of one mailbox: when it was, and the mark that its server gave. */
    @Serializable private data class Seen(val at: Long, val mark: String)

    suspend fun look(ctx: Context, now: Long = System.currentTimeMillis(), services: List<ParcelService> = ParcelServices.all): Unit = turn.withLock {
        val app = ctx.applicationContext; val work = FolderDesk.work(app); val boxes = work.accounts()
        val seen = read(app, "seen", emptyMap<String, Seen>()) { Json.decodeFromString(it) }.filterKeys { k -> boxes.any { it.id == k } }.toMutableMap()
        // Nothing came into those that were read to their end and have the same mark. One that needs a sign-in or cannot be reached was not looked at.
        val open = boxes.filter { it.trouble == null && it.store.value.read }
        val marks = withContext(Dispatchers.IO) { open.associate { it.id to runCatching { it.open().mark() }.getOrDefault("") } }
        val todo = open.filter { b -> marks.getValue(b.id).let { it.isEmpty() || it != seen[b.id]?.mark } }.ifEmpty { return }
        val model = try { work.model() } catch (e: CancellationException) { throw e } catch (_: Exception) { return }
        var orders: List<ParcelDesk.Order>? = null; val dealt = read(app, "dealt", emptyMap<String, Long>()) { Json.decodeFromString(it) }.filterValues { now - it < KEEP_MS }.toMutableMap()
        for (b in todo) {
            // A mailbox that is new here is looked at as far back as a parcel is kept.
            val since = ShopLook.since(seen[b.id]?.at ?: (now - (FIRST_DAYS - 2) * 86_400_000L))
            val (found, missed) = withContext(Dispatchers.IO) { try { work.looked(ParcelRead.TERMS, since, 200, FolderWork.Reach(setOf(b.id)), readListHeaders = true) } catch (e: CancellationException) { throw e } catch (_: Exception) { null } } ?: continue
            val fresh = found.filter { !it.own && !it.failed && key(it) !in dealt }.sortedBy { it.at }
            for (some in fresh.chunked(STEP)) {
                val whole = try { work.fulls(some) } catch (e: CancellationException) { throw e } catch (_: Exception) { return }
                for ((m, box, full) in whole) {
                    val sent = java.time.Instant.ofEpochMilli(m.at).atZone(work.zone).toLocalDateTime().toString().take(16)
                    val input = ParcelRead.input(m.sender, m.subject, sent, m.text, full.parsed.linked.take(12).map { it.near })
                    // The server is away: what is left is read with the next look.
                    val (answer, twice) = try { answer(m.text + "\n" + m.subject, input) { system, user -> model.ask(system, user) } } catch (e: CancellationException) { throw e } catch (_: Exception) { return }
                    if (answer != null) take(app, work, box, full, m, answer, orders ?: ParcelDesk.orders(app).also { orders = it }, services, twice)
                    dealt[key(m)] = now; kv(app).edit().putString("dealt", Json.encodeToString(dealt.toMap())).apply()
                }
            }
            if (missed.isEmpty()) { seen[b.id] = Seen(now, marks.getValue(b.id)); kv(app).edit().putString("seen", Json.encodeToString(seen.toMap())).apply() }
        }
        ParcelDesk.relink(app)
    }

    /**
     * What the model says of one mail, and whether a second look agrees that its parcel is gone. When that finds the parcel still there, the mail is
     * read once more, since a reminder that was taken for the end of a parcel would lose it.
     */
    internal suspend fun answer(text: String, input: String, ask: suspend (String, String) -> String?): Pair<JsonObject?, Boolean> {
        suspend fun one(system: String) = parse(ask(system, input)) ?: parse(ask(system, input))
        val a = one(ParcelRead.ASK) ?: return null to false
        if (!ParcelRead.closes(a)) return a to false
        val now = ParcelRead.now(text, one(ParcelRead.CHECK))
        if (now == "waits") one(ParcelRead.ASK)?.takeIf(ParcelRead::waits)?.let { return it to false }
        return a to (now.isNotEmpty() && now == ParcelRead.said(a))
    }
    private fun key(m: FolderMail) = m.messageId.ifBlank { "${m.account}:${m.box}:${m.uid}" }
    private fun parse(s: String?): JsonObject? = s?.let { val a = it.indexOf('{'); val b = it.lastIndexOf('}'); if (a < 0 || b <= a) null else runCatching { Json.parseToJsonElement(it.substring(a, b + 1)) as? JsonObject }.getOrNull() }

    /** Keeps what [answer] says of the mail [m], as far as the mail and its sender bear it out. */
    internal suspend fun take(ctx: Context, work: FolderWork, box: Linked, full: Full, m: FolderMail, answer: JsonObject, orders: List<ParcelDesk.Order>, services: List<ParcelService> = ParcelServices.all, twice: Boolean = false) {
        val accepted = ParcelRead.acceptEntries(m.text + "\n" + m.subject, m.sender, m.at, answer, work.zone, services, m.senderName, twice)
        if (accepted.isEmpty()) return
        val mail = listOf(ParcelMail(m.account, m.box, m.uid, m.messageId, m.at, m.sender, m.senderName, m.subject))
        val own = work.accounts().map { it.address.lowercase() }; val many = accepted.size > 1
        val codes = if (many && full.parsed.pictures.isNotEmpty()) withContext(Dispatchers.Default) { ParcelCode.readAll(full.parsed.pictures) } else emptyList()
        val linked = full.parsed.linked.take(12); val fetched = HashMap<String, ByteArray?>()
        for (entry in accepted) {
            val p = entry.parcel
            val byNumber = orders.firstOrNull { p.number.isNotEmpty() && it.parcel == p.number }
            val order = byNumber ?: entry.order.takeIf { it.isNotEmpty() }?.let { n -> orders.firstOrNull { it.number == n } }
            val who = sender(box, full, m, p, orders, byNumber != null, own, services)
            if (who.trust == Parcel.FAILED) continue
            val kept = p.copy(order = order?.id.orEmpty(), trust = who.trust, relay = who.relay, poses = who.poses, silent = who.silent, forwarded = who.forwarded, mails = mail)
            if (kept.state != Parcel.WAITING || kept.kind == Parcel.NEIGHBOUR) { ParcelDesk.keep(ctx, kept, null); continue }
            val inside = if (many) ParcelCode.pickFrom(codes, p.number, onlyNamed = true) else withContext(Dispatchers.Default) { ParcelCode.pick(full.parsed.pictures, p.number) }
            val link = if (inside != null) "" else linked.getOrNull(entry.picture - 1)?.url.orEmpty()
            // Loading a picture tells its site the address of the phone. Through a mask that is what the person hides, so it waits for a tap.
            var shownLink = link
            val got = if (link.isNotEmpty() && who.trust == Parcel.CHECKED && who.relay.isEmpty()) {
                val bytes = if (fetched.containsKey(link)) fetched[link] else ParcelDesk.fetch(link, false).also { fetched[link] = it }
                val read = bytes?.let { b -> withContext(Dispatchers.Default) { ParcelCode.pick(listOf(b), p.number) } }
                val others = if (many) accepted.mapNotNull { it.parcel.number.takeIf { n -> n.isNotEmpty() && n != p.number } } else emptyList()
                val flat = read?.value?.filter(Char::isLetterOrDigit).orEmpty()
                if (read != null && many && p.number.isNotEmpty() && !flat.contains(p.number, true) && others.any { flat.contains(it, true) }) { shownLink = ""; null } else read
            } else inside
            ParcelDesk.keep(ctx, kept.copy(link = if (got == null) shownLink else ""), got)
        }
    }

    internal class Who(val trust: String, val relay: String = "", val poses: Boolean = false, val silent: Boolean = false, val forwarded: Boolean = false)
    /** Who sent the mail [m], by the headers of [full] and not by its words, see [ParcelTrust]. */
    internal fun sender(box: Linked, full: Full, m: FolderMail, p: Parcel, orders: List<ParcelDesk.Order>, fits: Boolean, own: List<String>, services: List<ParcelService>): Who {
        val relay = Relay.through(full.parsed, box.address, box.provider)
        // A mail that somebody sent on is judged by the sender it names, which no provider can confirm.
        val orig = if (relay == null) Forwarded.read(MailText.header(full.header.subject), full.parsed.text).sender else ""
        val forwarded = relay == null && (orig.isNotEmpty() || !m.sender.equals(full.header.from, ignoreCase = true))
        val host = Mime.domain(orig.ifEmpty { m.sender }); val known = ParcelServices.ofHost(host, services)
        val named = ParcelServices.named(p.carrier, services); val poses = named != null && known?.market != true && known?.name != named.name
        val silent = if (forwarded) full.header.from.lowercase() in own else full.parsed.trace.none { it.first == "authentication-results" }
        val trust = ParcelTrust.of(failed = m.failed, proven = !forwarded && relay == null && host.isNotEmpty() && Relay.proven(full.parsed.trace, listOf(host), box.address, box.provider), known = known != null,
            ours = host.isNotEmpty() && orders.any { o -> o.shop.isNotEmpty() && (host == o.shop || host.endsWith(".${o.shop}")) }, relay = relay != null, relayProven = relay?.second == true,
            fits = fits, poses = poses, silent = silent, asks = p.asks)
        return Who(trust, relay?.first.orEmpty(), poses, silent && !forwarded && trust == Parcel.LIKELY, forwarded)
    }
}
