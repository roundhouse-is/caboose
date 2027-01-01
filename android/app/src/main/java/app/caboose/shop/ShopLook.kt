package app.caboose.shop

import android.content.Context
import androidx.room.withTransaction
import app.caboose.data.AppDb
import app.caboose.data.Prefs
import app.caboose.folders.Folder
import app.caboose.folders.FolderDesk
import app.caboose.folders.FolderEntry
import app.caboose.folders.FolderFit
import app.caboose.folders.FolderMail
import app.caboose.folders.FolderWork
import app.caboose.mail.Mime
import app.caboose.net.Decide
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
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
    private const val RECHECK_PREF = "rechecked"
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
        runCatching { recheckWaiting(app, shopping.id) }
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

    private fun rechecked(ctx: Context): Set<String> =
        kv(ctx).getStringSet(RECHECK_PREF, emptySet()).orEmpty().toSet()

    private fun markRechecked(ctx: Context, keys: Collection<String>) {
        if (keys.isEmpty()) return
        val next = rechecked(ctx).toMutableSet()
        next.addAll(keys)
        kv(ctx).edit().putStringSet(RECHECK_PREF, next).apply()
    }

    private fun gateKey(model: String, m: FolderMail): String = "${ShopPurchase.GATE_VERSION}:$model:${key(m)}"

    /** Returns the decision model's purchase verdict for [mail], or [ShopPurchase.Verdict.UNKNOWN] when none is configured or reachable. */
    internal suspend fun purchaseVerdict(ctx: Context, mail: FolderMail): ShopPurchase.Verdict {
        val s = Prefs.get(ctx).value
        if (Decide.model(s) == null) return ShopPurchase.Verdict.UNKNOWN
        val got = runCatching {
            Decide.of(s).scores(
                buildJsonObject { put(Decide.ONE, Decide.choice(ShopPurchase.QUESTION, ShopPurchase.options)) },
                ShopPurchase.state(mail),
                FolderDesk.WAIT_MS,
                "background",
            )
        }.getOrElse { e ->
            if (e is kotlinx.coroutines.CancellationException) throw e
            return ShopPurchase.Verdict.UNKNOWN
        }
        return ShopPurchase.judge(got)
    }

    /**
     * Re-evaluates existing waiting mails in Your shopping with [ShopPurchase]. A clear no stays hidden without marking byPerson.
     * When a hidden representative has collapsed siblings, the oldest sibling that is not a clear no is promoted.
     */
    internal suspend fun recheckWaiting(
        ctx: Context,
        shoppingId: Long,
        purchaseGate: (suspend (FolderMail) -> ShopPurchase.Verdict)? = null,
    ): Int {
        val app = ctx.applicationContext
        val model = Decide.model(Prefs.get(app).value)
        if (purchaseGate == null && model == null) return 0
        val folderDao = FolderDesk.dao(app)
        val shopping = folderDao.one(shoppingId) ?: return 0
        if (shopping.state != Folder.KEPT) return 0
        val gate: suspend (FolderMail) -> ShopPurchase.Verdict = purchaseGate ?: { m -> purchaseVerdict(app, m) }
        val checked = if (purchaseGate == null) rechecked(app) else emptySet()
        val snapshot = folderDao.mailsOnce(shoppingId)
        val waiting = snapshot.filter {
            !it.isPaper && !it.byPerson && it.place == FolderMail.WAITS &&
                (it.why == FolderFit.UNSURE || it.why == FolderFit.FAILED) &&
                (purchaseGate != null || gateKey(model.orEmpty(), it) !in checked)
        }
        if (waiting.isEmpty()) return 0
        val keepKeys = ArrayList<String>()
        val verdicts = HashMap<Long, ShopPurchase.Verdict>()
        for (rep in waiting) {
            val v = gate(rep)
            verdicts[rep.id] = v
            if (purchaseGate == null && v == ShopPurchase.Verdict.KEEP) keepKeys += gateKey(model.orEmpty(), rep)
            if (v == ShopPurchase.Verdict.HIDE) {
                val sender = FolderFit.sender(rep.sender)
                if (sender.isNotEmpty()) {
                    val siblings = snapshot.filter {
                        !it.isPaper && !it.byPerson && it.place == FolderMail.OUT &&
                            it.why == "${FolderFit.GROUPED}${rep.why}" &&
                            FolderFit.sender(it.sender) == sender
                    }.sortedWith(compareBy({ it.at }, { it.id }))
                    for (sib in siblings) {
                        val sv = gate(sib)
                        verdicts[sib.id] = sv
                        if (purchaseGate == null && sv == ShopPurchase.Verdict.KEEP) keepKeys += gateKey(model.orEmpty(), sib)
                        if (sv != ShopPurchase.Verdict.HIDE) break
                    }
                }
            }
        }
        val hidingIds = waiting.filter { verdicts[it.id] == ShopPurchase.Verdict.HIDE }.map { it.id }.toSet()
        var hidden = 0
        val handledSibs = HashSet<Long>()
        AppDb.get(app).withTransaction {
            val curAll = folderDao.mailsOnce(shoppingId)
            val curById = curAll.associateBy { it.id }
            val updates = ArrayList<FolderMail>()
            for (rep in waiting) {
                if (rep.id !in hidingIds) continue
                val cur = curById[rep.id] ?: continue
                if (cur.byPerson || cur.place != FolderMail.WAITS || cur.why != rep.why) continue
                updates += cur.copy(place = FolderMail.OUT, why = "")
                hidden++
                val sender = FolderFit.sender(cur.sender)
                if (sender.isEmpty()) continue
                val hasOtherRep = curAll.any {
                    it.id !in hidingIds && !it.isPaper && it.place == FolderMail.WAITS &&
                        it.why == cur.why && FolderFit.sender(it.sender) == sender
                }
                if (hasOtherRep) continue
                val siblings = curAll.filter {
                    !it.isPaper && !it.byPerson && it.place == FolderMail.OUT &&
                        it.why == "${FolderFit.GROUPED}${cur.why}" &&
                        FolderFit.sender(it.sender) == sender && it.id !in handledSibs
                }.sortedWith(compareBy({ it.at }, { it.id }))
                var promoted = false
                for (sib in siblings) {
                    val sv = verdicts[sib.id] ?: continue
                    handledSibs += sib.id
                    if (sv == ShopPurchase.Verdict.HIDE) {
                        updates += sib.copy(place = FolderMail.OUT, why = "")
                        hidden++
                    } else if (!promoted) {
                        updates += sib.copy(place = FolderMail.WAITS, why = cur.why)
                        promoted = true
                    }
                }
            }
            if (updates.isNotEmpty()) folderDao.updateMails(updates.distinctBy { it.id })
        }
        if (purchaseGate == null) markRechecked(app, keepKeys)
        return hidden
    }

    /** Writes the reads into the kept orders: joins by number, parcel or shop and item, or makes new orders. */
    internal suspend fun applyReads(
        ctx: Context,
        shoppingId: Long,
        reads: List<ReadMail>,
        now: Long,
        waitingId: Long? = null,
        purchaseGate: (suspend (FolderMail) -> ShopPurchase.Verdict)? = null,
        commit: suspend () -> Unit = {},
    ) {
        val app = ctx.applicationContext
        val shopDao = ShopDesk.dao(app)
        if (waitingId != null && shopDao.waiting(waitingId) == null) return
        val gate: suspend (FolderMail) -> ShopPurchase.Verdict = purchaseGate ?: { mail -> purchaseVerdict(app, mail) }
        val allowed = ArrayList<ReadMail>()
        val verdicts = ArrayList<ShopPurchase.Verdict>()
        for (r in reads) {
            val v = gate(r.mail)
            if (v == ShopPurchase.Verdict.HIDE) continue
            allowed += r
            verdicts += v
        }
        // Order work stays outside the database transaction: rest asks the model and writes from its own scope.
        ShopOrders.merge(app, shoppingId)
        val pages = shopDao.ordersOnce(shoppingId)
        val stored = pages.map { ShopOrders.piece(app, it) }
        val unsure = ArrayList<ReadMail>()
        val sound = ArrayList<Pair<ReadMail, ShopPurchase.Verdict>>()
        for (i in allowed.indices) {
            if (allowed[i].mail.failed) unsure += allowed[i] else sound += allowed[i] to verdicts[i]
        }
        fun day(ms: Long) = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).toLocalDate().toString()
        val pieces = sound.mapIndexed { i, (r, _) -> OrderGroup.Piece("n$i", r.seller, r.number, r.item, day(r.mail.at), r.parcel, r.kind == "carrier", r.asks) }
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
                    if (page.number.isBlank() && g.number.isNotBlank()) shopDao.setOrder(kept, g.number, page.shop.ifBlank { news.firstOrNull { it.first.sellerDomain.isNotBlank() }?.first?.sellerDomain.orEmpty() }, shoppingId)
                    val firsts = LinkedHashMap<Long, FirstReading>(added[kept].orEmpty())
                    for ((r, _) in news) {
                        val mailId = addToOrder(app, kept, r.mail, if (r.kind == "carrier") "parcel" else "", now)
                        if (mailId != null) r.first?.let { firsts[mailId] = it }
                    }
                    added[kept] = firsts
                    continue
                }
                val own = news.filter { it.first.kind != "carrier" }
                if (own.isEmpty()) continue
                // A meal or a ride often has no order number; the model's mark is enough for it to be kept, and Spend.of checks it after the read.
                val spend = own.all { it.first.accepted.mark == ShopPage.FOOD || it.first.accepted.mark == ShopPage.RIDE }
                if (g.number.isBlank() && !spend) {
                    own.forEach { (r, v) ->
                        if (ShopPurchase.allowsUnsure(r.mail, r.kind, r.number, r.item, v)) {
                            addUnsure(app, shoppingId, r.mail, FolderFit.UNSURE, now)
                        }
                    }
                    continue
                }
                val first = own.first().first
                val made = ShopOrders.write(app, shoppingId, g.shop.ifBlank { first.seller }, own.firstOrNull { it.first.sellerDomain.isNotBlank() }?.first?.sellerDomain.orEmpty(), g.number,
                    news.map { it.first.mail }, foundAt = now, itemName = g.item, firstReadings = news.map { it.first.first })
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
