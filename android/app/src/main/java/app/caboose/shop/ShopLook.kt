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
        ShopOrders.merge(app, shopping.id)
        val pages = shopDao.ordersOnce(shopping.id)
        val stored = pages.map { ShopOrders.piece(app, it) }
        val added = HashSet<Long>()
        val sound = reads.filter { r -> !r.mail.failed.also { if (it) addUnsure(app, shopping.id, r.mail, FolderFit.FAILED, now) } }
        fun day(ms: Long) = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).toLocalDate().toString()
        val pieces = sound.mapIndexed { i, r -> OrderGroup.Piece("n$i", r.seller, r.number, r.item, day(r.mail.at), r.parcel, r.kind == "carrier", r.asks) }
        // New mails join the kept order they are part of, by its number, its parcel, or its shop and item on close days.
        for (g in OrderGroup.group(stored + pieces).groups) {
            val news = g.ids.filter { it.startsWith("n") }.map { sound[it.drop(1).toInt()] }
            if (news.isEmpty()) continue
            val kept = g.ids.firstOrNull { !it.startsWith("n") }?.toLongOrNull()
            if (kept != null) {
                val page = pages.first { it.folderId == kept }
                if (page.number.isBlank() && g.number.isNotBlank()) shopDao.setOrder(kept, g.number, page.shop.ifBlank { news.firstOrNull { it.sellerDomain.isNotBlank() }?.sellerDomain.orEmpty() }, shopping.id)
                for (r in news) addToOrder(app, kept, r.mail, if (r.kind == "carrier") "parcel" else "", now)
                added += kept
                continue
            }
            val own = news.filter { it.kind != "carrier" }
            if (own.isEmpty()) continue
            // A meal or a ride often has no order number; the model's mark is enough for it to be kept, and Spend.of checks it after the read.
            val spend = own.all { it.accepted.mark == ShopPage.FOOD || it.accepted.mark == ShopPage.RIDE }
            if (g.number.isBlank() && !spend) { own.forEach { addUnsure(app, shopping.id, it.mail, FolderFit.UNSURE, now) }; continue }
            val first = own.first()
            val id = ShopOrders.create(app, shopping.id, g.shop.ifBlank { first.seller }, own.firstOrNull { it.sellerDomain.isNotBlank() }?.sellerDomain.orEmpty(), g.number,
                news.map { it.mail }, foundAt = now, itemName = g.item)
            added += id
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
