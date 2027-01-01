package app.caboose.shop

import android.content.Context
import androidx.room.withTransaction
import app.caboose.data.AppDb
import app.caboose.folders.Folder
import app.caboose.folders.FolderDesk
import app.caboose.folders.FolderEntry
import app.caboose.folders.FolderFit
import app.caboose.folders.FolderMail
import app.caboose.folders.FolderWork
import app.caboose.mail.Mime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId

/** Looks at new mails for an open Your shopping: existing orders, carrier mails and new orders by themselves. */
object ShopLook {
    /** Notice shown in Your shopping when a subscription mail was handed off to Your bills. */
    data class MovedToBills(
        val shoppingId: Long,
        val billsId: Long,
        val mailId: Long,
        val title: String,
        val section: String = "",
        val prevShoppingMailId: Long = 0L,
        val prevPlace: String = "",
    )

    /** Pending handoff banners for subscription mails moved into Your bills, undoable until dismissed. */
    val movedToBills = kotlinx.coroutines.flow.MutableStateFlow<List<MovedToBills>>(emptyList())

    /** Moves a subscription mail into Your bills and records how to restore it in Your shopping on Undo. */
    internal suspend fun handOffToBills(
        dao: app.caboose.folders.FolderDao,
        shoppingId: Long,
        billsId: Long,
        mail: FolderMail,
        label: String,
        now: Long,
    ): MovedToBills? {
        if (dao.mailsOnce(billsId).any { key(it) == key(mail) }) return null
        val prevShop = dao.mailsOnce(shoppingId).firstOrNull { key(it) == key(mail) }
        val mailId = dao.insertMail(mail.copy(id = 0, folderId = billsId, place = FolderMail.IN, fits = "yes", byPerson = false, foundAt = now, readAt = 0))
        if (prevShop != null && prevShop.place != FolderMail.OUT) {
            dao.updateMails(listOf(prevShop.copy(place = FolderMail.OUT, byPerson = true)))
        }
        return MovedToBills(shoppingId, billsId, mailId, label, section = "", prevShoppingMailId = prevShop?.id ?: 0L, prevPlace = prevShop?.place.orEmpty())
    }

    /** Marks the handed-off mail OUT in Your bills and restores it to Your shopping with its prior place. */
    internal suspend fun restoreMoveToShopping(dao: app.caboose.folders.FolderDao, item: MovedToBills) {
        val cur = dao.mailsOnce(item.billsId).firstOrNull { it.id == item.mailId }
        if (cur != null) dao.updateMails(listOf(cur.copy(place = FolderMail.OUT, byPerson = true)))
        val shopMails = dao.mailsOnce(item.shoppingId)
        val existing = shopMails.firstOrNull {
            (item.prevShoppingMailId > 0L && it.id == item.prevShoppingMailId) || (cur != null && key(it) == key(cur))
        }
        val restoredPlace = item.prevPlace.ifBlank { FolderMail.WAITS }
        if (existing != null) {
            dao.updateMails(listOf(existing.copy(place = restoredPlace, byPerson = true)))
        } else if (cur != null) {
            dao.insertMail(
                cur.copy(
                    id = 0,
                    folderId = item.shoppingId,
                    place = restoredPlace,
                    fits = if (restoredPlace == FolderMail.IN) "yes" else "unsure",
                    why = if (restoredPlace == FolderMail.WAITS) FolderFit.UNSURE else "",
                    byPerson = true,
                    readAt = 0,
                ),
            )
        }
    }

    /** Reverses a subscription mail handoff to Your bills and restores it in Your shopping. */
    suspend fun undoMoveToBills(ctx: Context, item: MovedToBills) {
        restoreMoveToShopping(FolderDesk.dao(ctx), item)
        movedToBills.value = movedToBills.value.filterNot { it.billsId == item.billsId && it.mailId == item.mailId }
    }

    /** A test puts its own mailboxes and model here. */
    @Volatile var workFor: ((Context) -> FolderWork)? = null
    private const val PREF = "shop_look"
    private const val OVERLAP_DAYS = 2L
    private const val KEEP_SEEN_MS = 7 * 86_400_000L
    /** One list of search words for both phones, "Paket" included. Shared cases: `lookTerms`. */
    val TERMS = listOf("order", "bestellung", "shipping", "shipped", "dispatch", "versand", "parcel", "paket", "delivery", "lieferung",
        "tracking", "sendung", "invoice", "receipt", "refund", "return", "retoure", "alert", "alarm", "preisalarm", "preiswecker", "price",
        "abholcode", "abholung", "packstation", "package", "pickup", "collect", "post office", "pakket", "colis", "point relais", "paquete", "pacco", "paczka",
        "ride", "taxi", "fahrt", "uber", "bolt", "food", "meal")
    private fun kv(ctx: Context) = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
    /** Start of the mailbox search: two days before the last look, by arrival, not the day in a mail's own header. */
    fun since(lastLook: Long, zone: ZoneId = ZoneId.systemDefault()): String =
        Instant.ofEpochMilli(lastLook).atZone(zone).toLocalDate().minusDays(OVERLAP_DAYS).toString()
    suspend fun skipWatch(ctx: Context, id: Long): Boolean {
        val page = ShopDesk.dao(ctx).page(id) ?: return false
        if (page.role == ShopPage.SHOPPING) return true
        if (page.role == ShopPage.ORDER && page.parentId > 0) return app.caboose.data.AppDb.get(ctx).folders().one(page.parentId)?.state != Folder.KEPT
        return false
    }
    fun lastLook(ctx: Context): Long = kv(ctx).getLong("last", 0)
    fun markLook(ctx: Context, at: Long = System.currentTimeMillis()) { kv(ctx).edit().putLong("last", at).apply() }

    private fun key(m: FolderMail) = if (m.messageId.isNotBlank()) "id:${m.messageId}" else "u:${m.account}:${m.uid}:${m.at}"
    private fun seen(ctx: Context): Map<String, Long> = runCatching {
        kotlinx.serialization.json.Json.decodeFromString<Map<String, Long>>(kv(ctx).getString("dealt", "") ?: "")
    }.getOrDefault(emptyMap())
    private fun remember(ctx: Context, keys: Collection<String>, now: Long) {
        if (keys.isEmpty()) return
        val keep = seen(ctx).filterValues { now - it < KEEP_SEEN_MS }.toMutableMap()
        for (k in keys) keep[k] = now
        kv(ctx).edit().putString("dealt", kotlinx.serialization.json.Json.encodeToString(keep)).apply()
    }

    /** Orders the person left unticked in Find them are not added by a later look. */
    internal fun decline(ctx: Context, mails: Collection<FolderMail>, now: Long = System.currentTimeMillis()) {
        remember(ctx.applicationContext, mails.map { key(it) }, now)
    }

    suspend fun look(ctx: Context) {
        val app = ctx.applicationContext
        val shopDao = ShopDesk.dao(app)
        val shopping = shopDao.shoppingOnce() ?: return
        if (shopping.state != Folder.KEPT) return
        val folderDao = FolderDesk.dao(app)
        val now = System.currentTimeMillis()
        val prev = lastLook(app).takeIf { it > 0 } ?: shopping.createdAt
        if (now - prev < 60_000L) return
        val work = workFor?.invoke(app) ?: FolderDesk.work(app)
        val model = try { work.model() } catch (_: Exception) { return }
        val since = since(prev)
        val terms = TERMS
        val found = withContext(Dispatchers.IO) { runCatching { work.candidates(terms, since, 200, readListHeaders = true) }.getOrNull() } ?: return
        val mails = found.filter { !it.own }.sortedBy { it.at }
        if (mails.isEmpty()) { markLook(app, now); return }
        val knownKeys = folderDao.allMails().map { key(it) }.toSet() + seen(app).keys
        val fresh = mails.filter { key(it) !in knownKeys }
        if (fresh.isEmpty()) { markLook(app, now); return }
        val reads = ArrayList<ReadMail>()
        val alertMails = ArrayList<FolderMail>()
        val dealt = ArrayList<String>()
        var bad = false
        for (m in fresh) {
            // One bad mail never ends or empties the look. A mail that could not be read goes on the small waiting list;
            // the look goes on and is marked done.
            val r = try { ShopReader.read(work, m) { system, user -> model.ask(system, user) } }
                catch (e: kotlinx.coroutines.CancellationException) { throw e }
                catch (_: Exception) { null }
            dealt += key(m)
            if (r == null) {
                if (WaitingDesk.enqueueMail(app, shopping.id, m, now)) bad = true
                continue
            }
            if (r.kind == "alert") { alertMails += m; continue }
            if (r.isSubscription) { handOffSubscription(app, shopping.id, r, now); continue }
            if (r.kind.isNotEmpty() && r.kind != "none") reads += r
        }
        applyReads(app, shopping.id, reads, now)
        for (m in alertMails) runCatching { ShopAlerts.look(app, m, now) }
        // Only once what the model read is written are its mails remembered as dealt with.
        remember(app, dealt, now)
        markLook(app, now)
        if (bad) WaitingJob.kick(app)
    }

    /** Writes the reads into the kept orders: joins by number, parcel or shop and item, or makes new orders. */
    internal suspend fun applyReads(
        ctx: Context,
        shoppingId: Long,
        reads: List<ReadMail>,
        now: Long,
        waitingId: Long? = null,
        commit: suspend () -> Unit = {},
    ) {
        val app = ctx.applicationContext
        val shopDao = ShopDesk.dao(app)
        if (waitingId != null && shopDao.waiting(waitingId) == null) return
        // Order work stays outside the database transaction: rest asks the model and writes from its own scope.
        ShopOrders.merge(app, shoppingId)
        val pages = shopDao.ordersOnce(shoppingId)
        val stored = pages.map { ShopOrders.piece(app, it) }
        val unsure = reads.filter { it.mail.failed }
        val sound = reads.filter { !it.mail.failed }
        fun day(ms: Long) = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).toLocalDate().toString()
        val pieces = sound.mapIndexed { i, r -> OrderGroup.Piece("n$i", r.seller, r.number, r.item, day(r.mail.at), r.parcel, r.kind == "carrier", r.asks) }
        val groups = OrderGroup.group(stored + pieces).groups
        // The orders to read, each with the first answers for its mails.
        val added = LinkedHashMap<Long, Map<Long, FirstReading>>()
        AppDb.get(app).withTransaction {
            if (waitingId != null && shopDao.waiting(waitingId) == null) return@withTransaction
            for (r in unsure) addUnsure(app, shoppingId, r.mail, FolderFit.FAILED, now)
            // New mails join the kept order they are part of, by its number, its parcel, or its shop and item on close days.
            for (g in groups) {
                val news = g.ids.filter { it.startsWith("n") }.map { sound[it.drop(1).toInt()] }
                if (news.isEmpty()) continue
                val kept = g.ids.firstOrNull { !it.startsWith("n") }?.toLongOrNull()
                if (kept != null) {
                    val page = pages.first { it.folderId == kept }
                    if (page.number.isBlank() && g.number.isNotBlank()) shopDao.setOrder(kept, g.number, page.shop.ifBlank { news.firstOrNull { it.sellerDomain.isNotBlank() }?.sellerDomain.orEmpty() }, shoppingId)
                    val firsts = LinkedHashMap<Long, FirstReading>(added[kept].orEmpty())
                    for (r in news) {
                        val mailId = addToOrder(app, kept, r.mail, if (r.kind == "carrier") "parcel" else "", now)
                        if (mailId != null) r.first?.let { firsts[mailId] = it }
                    }
                    added[kept] = firsts
                    continue
                }
                val own = news.filter { it.kind != "carrier" }
                if (own.isEmpty()) continue
                // A meal or a ride often has no order number; the model's mark is enough for it to be kept, and Spend.of checks it after the read.
                val spend = own.all { it.accepted.mark == ShopPage.FOOD || it.accepted.mark == ShopPage.RIDE }
                if (g.number.isBlank() && !spend) { own.forEach { addUnsure(app, shoppingId, it.mail, FolderFit.UNSURE, now) }; continue }
                val first = own.first()
                val made = ShopOrders.write(app, shoppingId, g.shop.ifBlank { first.seller }, own.firstOrNull { it.sellerDomain.isNotBlank() }?.sellerDomain.orEmpty(), g.number,
                    news.map { it.mail }, foundAt = now, itemName = g.item, firstReadings = news.map { it.first })
                added[made.id] = made.first
            }
            if (waitingId != null) commit()
        }
        // Only now can the reading, which has its own scope, see the orders.
        added.map { (id, first) -> FolderDesk.rest(app, id, first) }.forEach { it.join() }
    }

    private suspend fun addToOrder(ctx: Context, orderId: Long, mail: FolderMail, why: String, now: Long): Long? {
        if (orderId <= 0L) return null
        val dao = FolderDesk.dao(ctx)
        val old = dao.mailsOnce(orderId)
        if (old.any { key(it) == key(mail) }) return null
        val page = ShopDesk.dao(ctx).page(orderId)
        return dao.insertMail(mail.copy(id = 0, folderId = orderId, place = FolderMail.IN, fits = "yes", byPerson = true, why = why, number = page?.number.orEmpty(), foundAt = now, readAt = 0))
    }

    private suspend fun handOffSubscription(ctx: Context, shoppingId: Long, r: ReadMail, now: Long) {
        val folderDao = FolderDesk.dao(ctx)
        val bills = folderDao.allOnce().firstOrNull { it.kind == Folder.BILLS && it.state == Folder.KEPT } ?: return
        val label = r.seller.ifBlank { r.item }.ifBlank { r.mail.subject.take(40) }.ifBlank { "Subscription" }
        val moved = handOffToBills(folderDao, shoppingId, bills.id, r.mail, label, now) ?: return
        movedToBills.value = movedToBills.value + moved
        FolderDesk.rest(ctx.applicationContext, bills.id)
    }

    /** True when [existing] already holds a waiting mail from the same sender with the same reason. */
    internal fun sameWaitingGroup(existing: FolderMail, mail: FolderMail, why: String): Boolean {
        if (existing.place != FolderMail.WAITS || existing.why != why) return false
        val sender = FolderFit.sender(mail.sender)
        return sender.isNotEmpty() && FolderFit.sender(existing.sender) == sender
    }

    private suspend fun addUnsure(ctx: Context, shoppingId: Long, mail: FolderMail, why: String, now: Long) {
        val dao = FolderDesk.dao(ctx)
        val existing = dao.mailsOnce(shoppingId)
        if (existing.any { key(it) == key(mail) }) return
        val grouped = existing.any { sameWaitingGroup(it, mail, why) }
        val place = if (grouped) FolderMail.OUT else FolderMail.WAITS
        val rowWhy = if (grouped) "${FolderFit.GROUPED}$why" else why
        dao.insertMails(listOf(mail.copy(id = 0, folderId = shoppingId, place = place, why = rowWhy, fits = "unsure", foundAt = now)))
    }
}
