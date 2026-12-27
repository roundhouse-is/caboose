package app.caboose.shop

import app.caboose.folders.FolderPapers

import android.content.Context
import app.caboose.folders.Folder
import app.caboose.folders.FolderDesk
import app.caboose.folders.FolderEntry
import app.caboose.mail.ParcelNumber
import app.caboose.mail.Tracking
import java.net.URI

/**
 * The parcel number the person gives an order, by hand on its page or in a chat through the shop tool. Both go through [set] and
 * [remove]. It is a `number` entry labelled `tracking`, the person's own, so no mail read later changes it. Track then follows the
 * rules of [TrackLink]: a carrier link the person pasted counts only on the carrier's own domain and with the number in it.
 */
object OrderParcel {
    /** The parcel numbers an order goes by, of its counted [entries], oldest first: the one the person typed, else those of the mails, each once. */
    fun numbers(entries: List<FolderEntry>): List<FolderEntry> = given(entries)?.let(::listOf)
        ?: entries.filter { it.kind == "number" && it.label == "tracking" && !it.gone }.sortedByDescending { it.at }.distinctBy { ParcelNumber.flat(it.value) }.reversed()

    /** The parcel number the person gave, newest first; it stands in place of those of the mails. */
    fun given(entries: List<FolderEntry>): FolderEntry? =
        entries.filter { it.kind == "number" && it.label == "tracking" && it.added && !it.gone }.maxByOrNull { it.at }

    /** A carrier from the app's table by the name the person or model gave, else by the number's format, else by the link's host. */
    fun carrier(named: String, number: String, link: String = ""): String {
        val n = named.trim().lowercase()
        if (n.isNotEmpty()) Tracking.carriers.firstOrNull { c -> c.name.lowercase() == n || n in c.aliases }?.let { return it.name }
        Tracking.guess(number).takeIf { it.isNotEmpty() }?.let { return it }
        val host = hostOf(link)
        return Tracking.carriers.firstOrNull { c -> c.hosts.any { host == it || host.endsWith(".$it") } }?.name.orEmpty()
    }

    /** A pasted link kept for Track: https, on a carrier's own domain, and holding the number without its spaces. Else blank. */
    fun safeLink(link: String, number: String): String {
        val l = link.trim()
        val scheme = runCatching { URI(l).scheme }.getOrNull()?.lowercase()
        if (scheme != "https" && scheme != "http") return ""
        val host = hostOf(l)
        val own = Tracking.carriers.any { c -> c.hosts.any { host == it || host.endsWith(".$it") } }
        val flat = number.filterNot(Char::isWhitespace)
        return if (own && flat.isNotEmpty() && l.filterNot(Char::isWhitespace).contains(flat, ignoreCase = true)) l else ""
    }

    /** The Track link of one parcel entry: the person's safe link, else the order's own mail link or the carrier table. */
    fun url(e: FolderEntry, links: List<String>, senderDomains: List<String>, order: String): String =
        (if (e.added) safeLink(e.words, e.value) else "").ifEmpty { TrackLink.of(links, senderDomains, e.who, e.value, order).url }

    private fun hostOf(link: String) = runCatching { URI(link.trim()).host }.getOrNull()?.lowercase().orEmpty()

    /** Sets or changes the person's parcel number of order [orderId]. Gives the entry as kept. */
    suspend fun set(ctx: Context, orderId: Long, number: String, carrier: String, link: String = ""): FolderEntry {
        val app = ctx.applicationContext
        val work = FolderDesk.work(app)
        val value = number.trim()
        val keptLink = safeLink(link, value)
        val old = given(FolderPapers.counted(FolderDesk.dao(app).mailsOnce(orderId), FolderDesk.dao(app).entriesOnce(orderId)))
        return if (old != null) {
            val e = old.copy(value = value, who = carrier.trim(), words = keptLink, quote = value)
            work.correct(orderId, e)
            e
        } else work.addTyped(orderId, FolderEntry(kind = "number", label = "tracking", value = value, who = carrier.trim(), words = keptLink, quote = value))
    }

    /** Takes out the parcel number the person gave. False when there was none. */
    suspend fun remove(ctx: Context, orderId: Long): Boolean {
        val app = ctx.applicationContext
        val d = FolderDesk.dao(app)
        val old = given(FolderPapers.counted(d.mailsOnce(orderId), d.entriesOnce(orderId))) ?: return false
        FolderDesk.work(app).dropTyped(orderId, listOf(old.id))
        return true
    }

    /** The kept orders the words of a chat name: by folder id, else by words in the order's name. */
    suspend fun find(ctx: Context, words: String): List<Pair<Long, String>> {
        val dao = ShopDesk.dao(ctx)
        val shopping = dao.shoppingOnce() ?: return emptyList()
        val folders = FolderDesk.dao(ctx)
        val orders = dao.ordersOnce(shopping.id).mapNotNull { p -> folders.one(p.folderId)?.takeIf { it.state == Folder.KEPT }?.let { p to it } }
        val all = orders.map { (p, f) -> p.folderId to f.shown }
        val w = words.trim()
        w.toLongOrNull()?.let { id -> all.firstOrNull { it.first == id }?.let { return listOf(it) } }
        if (w.isEmpty()) return all
        val tokens = w.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).filter { it.length >= 2 }
        if (tokens.isEmpty()) return all
        val scored = all.map { o -> o to tokens.count { it in o.second.lowercase() } }.filter { it.second > 0 }
        val best = scored.maxOfOrNull { it.second } ?: return emptyList()
        return scored.filter { it.second == best }.map { it.first }
    }
}
