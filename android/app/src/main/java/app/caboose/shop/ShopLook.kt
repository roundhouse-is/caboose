package app.caboose.shop

import android.content.Context
import app.caboose.folders.Folder
import app.caboose.folders.FolderDesk
import app.caboose.folders.FolderEntry
import app.caboose.folders.FolderFit
import app.caboose.folders.FolderMail
import app.caboose.mail.Mime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId

/** Looks at new mails for an open Your shopping: existing orders, carrier mails and new orders by themselves. */
object ShopLook {
    private const val PREF = "shop_look"
    private fun kv(ctx: Context) = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
    suspend fun skipWatch(ctx: Context, id: Long): Boolean {
        val page = ShopDesk.dao(ctx).page(id) ?: return false
        if (page.role == ShopPage.SHOPPING) return true
        if (page.role == ShopPage.ORDER && page.parentId > 0) return app.caboose.data.AppDb.get(ctx).folders().one(page.parentId)?.state != Folder.KEPT
        return false
    }
    fun lastLook(ctx: Context): Long = kv(ctx).getLong("last", 0)
    fun markLook(ctx: Context, at: Long = System.currentTimeMillis()) { kv(ctx).edit().putLong("last", at).apply() }

    private fun key(m: FolderMail) = if (m.messageId.isNotBlank()) "id:${m.messageId}" else "u:${m.account}:${m.uid}:${m.at}"

    suspend fun look(ctx: Context) {
        val app = ctx.applicationContext
        val shopDao = ShopDesk.dao(app)
        val shopping = shopDao.shoppingOnce() ?: return
        if (shopping.state != Folder.KEPT) return
        val folderDao = FolderDesk.dao(app)
        val now = System.currentTimeMillis()
        val prev = lastLook(app).takeIf { it > 0 } ?: shopping.createdAt
        if (now - prev < 60_000L) return
        val work = FolderDesk.work(app)
        val model = try { work.model() } catch (_: Exception) { return }
        val since = Instant.ofEpochMilli(prev).atZone(ZoneId.systemDefault()).toLocalDate().minusDays(1).toString()
        val terms = listOf("order", "Bestellung", "shipping", "Versand", "dispatch", "delivery", "Lieferung", "parcel", "Sendung", "invoice", "receipt", "alert", "alarm", "Preisalarm", "Preiswecker", "price")
        val found = withContext(Dispatchers.IO) { runCatching { work.candidates(terms, since, 200) }.getOrNull() } ?: return
        val mails = found.filter { it.at > prev && !it.own && !it.newsletter }.sortedBy { it.at }
        if (mails.isEmpty()) { markLook(app, now); return }
        val knownKeys = folderDao.allMails().map { key(it) }.toSet()
        val fresh = mails.filter { key(it) !in knownKeys }
        if (fresh.isEmpty()) { markLook(app, now); return }
        val reads = ArrayList<ReadMail>()
        val alertMails = ArrayList<FolderMail>()
        try {
            for (m in fresh) {
                val r = ShopReader.read(work, m) { system, user -> model.ask(system, user) } ?: continue
                if (r.kind == "alert") { alertMails += m; continue }
                if (r.kind.isNotEmpty() && r.kind != "none") reads += r
            }
        } catch (_: Exception) {
            return
        }
        val pages = shopDao.ordersOnce(shopping.id)
        val orders = pages.map { p ->
            val ms = work.dao.mailsOnce(p.folderId)
            val parcel = work.dao.entriesOnce(p.folderId).filter { it.kind == "number" && it.label == "tracking" }.maxByOrNull { it.at }?.value.orEmpty()
            val domains = ms.flatMap { it.hosts.split(' ') }.map { it.lowercase() }.filter { it.isNotBlank() && it != p.shop.lowercase() }.distinct()
            CarrierOrder(p.folderId.toString(), parcel, domains)
        }.toMutableList()
        val pageById = pages.associateBy { it.folderId.toString() }
        val newGroups = LinkedHashMap<String, MutableList<ReadMail>>()
        val added = HashSet<Long>()
        for (r in reads) {
            if (r.mail.failed) { addUnsure(app, shopping.id, r.mail, FolderFit.FAILED, now); continue }
            val domain = Mime.domain(r.mail.sender).lowercase()
            val carrier = r.kind == "carrier" || (r.parcel.isNotBlank() && r.number.isBlank())
            if (carrier) {
                val hit = OrderFit.carrier(r.mail.sender, r.mail.text, orders)
                if (hit.isNotEmpty()) { addToOrder(app, hit.toLongOrNull() ?: 0, r.mail, "parcel", now); added += hit.toLongOrNull() ?: 0; continue }
                val withoutParcel = r.parcel.isBlank()
                addUnsure(app, shopping.id, r.mail, if (withoutParcel) FolderFit.UNSURE else FolderFit.SENDER, now)
                continue
            }
            if (r.number.isNotBlank()) {
                val exact = pages.firstOrNull { it.number == r.number && (it.shop.equals(domain, true) || it.shop.isBlank()) }
                val bought = if (exact == null) pages.firstOrNull { p ->
                    p.number.isBlank() && p.shop.equals(domain, true) && work.dao.entriesOnce(p.folderId).any { it.source == FolderEntry.SAID && it.quote.startsWith("You said you bought it") }
                } else null
                val existing = exact ?: bought
                if (existing != null) {
                    if (bought != null) ShopDesk.dao(app).setOrder(existing.folderId, r.number, domain, shopping.id)
                    addToOrder(app, existing.folderId, r.mail, "", now); added += existing.folderId; continue
                }
                val k = domain + "|" + r.number
                newGroups.getOrPut(k) { ArrayList() } += r
            } else {
                addUnsure(app, shopping.id, r.mail, FolderFit.UNSURE, now)
            }
        }
        for ((key, group) in newGroups) {
            val first = group.first(); val domain = Mime.domain(first.mail.sender).lowercase(); val number = first.number
            val id = ShopOrders.create(app, shopping.id, ShopReader.shopName(first.mail), domain, number, group.map { it.mail }, foundAt = now, itemName = first.item)
            added += id
            for (r in group) {
                if (r.parcel.isNotBlank()) {
                    val idx = orders.indexOfFirst { it.id == id.toString() }
                    if (idx >= 0) orders[idx] = orders[idx].copy(parcel = r.parcel)
                }
            }
            // A carrier mail in the same pass joins this new order by its parcel.
            for (r in reads.filter { (it.kind == "carrier" || (it.parcel.isNotBlank() && it.number.isBlank())) && it.parcel.isNotBlank() }) {
                val hit = OrderFit.carrier(r.mail.sender, r.mail.text, orders)
                if (hit == id.toString()) addToOrder(app, id, r.mail, "parcel", now)
            }
        }
        for (id in added) FolderDesk.rest(app, id).join()
        for (m in alertMails) runCatching { ShopAlerts.look(app, m, now) }
        markLook(app, now)
    }

    private suspend fun addToOrder(ctx: Context, orderId: Long, mail: FolderMail, why: String, now: Long) {
        if (orderId <= 0L) return
        val dao = FolderDesk.dao(ctx)
        val old = dao.mailsOnce(orderId)
        if (old.any { key(it) == key(mail) }) return
        val page = ShopDesk.dao(ctx).page(orderId)
        dao.insertMails(listOf(mail.copy(id = 0, folderId = orderId, place = FolderMail.IN, fits = "yes", byPerson = true, why = why, number = page?.number.orEmpty(), foundAt = now, readAt = 0)))
        FolderDesk.rest(ctx, orderId).join()
    }

    private suspend fun addUnsure(ctx: Context, shoppingId: Long, mail: FolderMail, why: String, now: Long) {
        val dao = FolderDesk.dao(ctx)
        if (dao.mailsOnce(shoppingId).any { key(it) == key(mail) }) return
        dao.insertMails(listOf(mail.copy(id = 0, folderId = shoppingId, place = FolderMail.WAITS, why = why, fits = "unsure", foundAt = now)))
    }
}
