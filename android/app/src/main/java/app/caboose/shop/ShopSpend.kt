package app.caboose.shop

import app.caboose.folders.BillMail
import app.caboose.folders.FolderPapers

import android.content.Context
import app.caboose.folders.Folder
import app.caboose.folders.FolderDesk
import app.caboose.folders.FolderEntry
import app.caboose.folders.FolderExpenses
import app.caboose.folders.FolderMail
import app.caboose.mail.Mime
import kotlinx.coroutines.flow.MutableStateFlow
import java.time.Instant
import java.time.ZoneId

/** Food and rides in the store: settling a purchase's kind, the person's corrections, the once re-sort and the items of the months. */
object ShopSpend {
    private fun iso(ms: Long) = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).toLocalDateTime().toString().take(16)

    suspend fun word(ctx: Context, sender: String): String {
        if (sender.isBlank()) return ""
        return Spend.word(ShopDesk.dao(ctx).wordsOnce(sender).map { Spend.Word(it.sender, it.kind, it.kindBy, it.kindAt) }, sender)
    }

    /** What the marks of the page's mails, its facts and the person's word make of it now. */
    suspend fun of(ctx: Context, page: ShopPage): Spend.Result {
        val entryDao = FolderDesk.dao(ctx)
        val mails = entryDao.mailsOnce(page.folderId)
        val entries = FolderPapers.counted(mails, entryDao.entriesOnce(page.folderId)).filter { !it.gone }
        val mailRows = mails.filter { !it.isPaper && !it.own && it.place == FolderMail.IN }
        val marks = entries.filter { it.kind == Spend.KIND }.map { it.value }
        val expected = entries.filter { it.kind == "expect" }.map { it.due.ifBlank { it.value } }.maxOrNull().orEmpty()
        val returnDays = entries.filter { it.kind == "returns" && it.label != "none" }.maxOfOrNull { it.value.toIntOrNull() ?: 0 } ?: 0
        val word = if (page.kindBy == ShopPage.BY_PERSON) page.kind else word(ctx, page.sender)
        return Spend.of(marks, mailRows.map { iso(it.at) }, expected, returnDays, word)
    }

    /** Sets the kind of an order page after its mails were read. The person's own word and an Undo of the re-sort are never changed by code. */
    suspend fun settle(ctx: Context, folderId: Long) {
        val dao = ShopDesk.dao(ctx)
        val p = dao.page(folderId)?.takeIf { it.role == ShopPage.ORDER } ?: return
        if (p.kindBy == ShopPage.BY_PERSON || p.kindBy == ShopPage.BY_KEPT) return
        val r = of(ctx, p)
        val by = if (r.kind == ShopPage.ORDER && r.why == Spend.PARCEL && (p.spend || p.kindBy == ShopPage.BY_PARCEL)) ShopPage.BY_PARCEL else ""
        if (r.kind == p.kind && by == p.kindBy) return
        dao.setKind(folderId, r.kind, by, p.kindAt)
        if (r.kind != ShopPage.ORDER) dao.setFoundAt(folderId, 0)
        app.caboose.actions.ActionsStore.bump()
    }

    /** The person's word: this purchase is [kind]. Returns the Undo. */
    suspend fun say(ctx: Context, folderId: Long, kind: String): (suspend () -> Unit)? {
        val dao = ShopDesk.dao(ctx)
        val p = dao.page(folderId) ?: return null
        dao.setKind(folderId, kind, ShopPage.BY_PERSON, System.currentTimeMillis())
        if (kind != ShopPage.ORDER) dao.setFoundAt(folderId, 0)
        app.caboose.actions.ActionsStore.bump()
        return { dao.setKind(folderId, p.kind, p.kindBy, p.kindAt); dao.setFoundAt(folderId, p.foundAt); app.caboose.actions.ActionsStore.bump() }
    }

    /** Food or a ride, for an order the person moves: a ride when its mails say ride more often than food. */
    suspend fun guess(ctx: Context, folderId: Long): String {
        val dao = FolderDesk.dao(ctx)
        val marks = FolderPapers.counted(dao.mailsOnce(folderId), dao.entriesOnce(folderId)).filter { it.kind == Spend.KIND && !it.gone }.map { it.value }
        return if (marks.count { it == ShopPage.RIDE } > marks.count { it == ShopPage.FOOD }) ShopPage.RIDE else ShopPage.FOOD
    }

    /** The Food and rides screen of Your shopping is open. */
    val listOpen = MutableStateFlow(false)

    /** The receipt of the once re-sort on Your shopping: the folder ids that moved. Empty when nothing moved or it was answered. */
    val moved = MutableStateFlow<Map<Long, List<Long>>>(emptyMap())

    /**
     * Orders kept before food and rides existed are read once more, by themselves, the first time Your shopping opens with a decision model.
     * Only the first mail of each is asked, and only for orders whose mails were never marked.
     */
    suspend fun sortOnce(ctx: Context, shoppingId: Long) {
        val dao = ShopDesk.dao(ctx)
        val shopping = dao.page(shoppingId) ?: return
        if (shopping.sortedAt > 0L) return
        val work = FolderDesk.work(ctx)
        val model = runCatching { work.model() }.getOrNull() ?: return
        val fd = FolderDesk.dao(ctx)
        val out = ArrayList<Long>()
        var asked = 0; var failed = 0
        for (p in dao.ordersOnce(shoppingId)) {
            if (p.kind != ShopPage.ORDER || p.kindBy.isNotEmpty()) continue
            val mailsFor = fd.mailsOnce(p.folderId)
            val entries = FolderPapers.counted(mailsFor, fd.entriesOnce(p.folderId))
            if (entries.any { it.kind == Spend.KIND }) continue
            val mails = mailsFor.filter { !it.isPaper && !it.own && it.place == FolderMail.IN }.sortedBy { it.at }
            val first = mails.firstOrNull() ?: continue
            asked++
            val r = runCatching { ShopReader.read(work, first) { s, u -> model.ask(s, u) } }.getOrNull()
            if (r == null) { failed++; continue }
            val mark = r.accepted.mark
            val add = buildList {
                if (mark.isNotEmpty()) add(FolderEntry(folderId = p.folderId, kind = Spend.KIND, value = mark, quote = mark, source = FolderEntry.MAIL, sourceId = first.id, at = first.at))
                r.accepted.entries.filter { it.kind == "route" }.forEach { add(it.copy(folderId = p.folderId, sourceId = first.id, at = first.at)) }
            }
            if (add.isNotEmpty()) fd.insertEntries(add)
            if (p.sender.isBlank()) dao.setSender(p.folderId, Mime.domain(ShopGate.view(first.subject, first.sender, first.senderName, first.text).sender).lowercase())
            settle(ctx, p.folderId)
            if (dao.page(p.folderId)?.spend == true) out += p.folderId
        }
        // Nothing answered: the server is away, and the next opening tries again.
        if (asked > 0 && failed == asked) return
        dao.setSortedAt(shoppingId, System.currentTimeMillis())
        if (out.isNotEmpty()) moved.value = moved.value + (shoppingId to out)
    }

    /** Undo of the re-sort: back to Orders, and code leaves them there. */
    suspend fun keepAsOrders(ctx: Context, ids: List<Long>) {
        val dao = ShopDesk.dao(ctx)
        ids.forEach { dao.setKind(it, ShopPage.ORDER, ShopPage.BY_KEPT, 0) }
        app.caboose.actions.ActionsStore.bump()
    }

    /** One purchase of the Food and rides list, read from its entries. */
    data class Shown(val item: FoodRides.Item, val title: String, val shop: String, val app: String, val at: Long, val endAt: Long)

    fun shown(page: ShopPage, f: Folder, entries: List<FolderEntry>, mails: List<FolderMail>): Shown {
        val live = FolderPapers.counted(mails, entries).filter { !it.gone }
        val own = mails.filter { !it.isPaper && !it.own && it.place == FolderMail.IN }.sortedBy { it.at }
        val at = own.firstOrNull()?.at ?: f.createdAt
        val endAt = own.lastOrNull()?.at ?: at
        val shop = ShopOrders.named(f.name.substringBefore(":").trim())
        val app = own.firstOrNull()?.let { ShopOrders.byName(it, "") }.orEmpty().takeIf { it.isNotBlank() && !it.equals(shop, true) && shop.isNotBlank() }.orEmpty()
        val paid = live.filter { it.kind == "money" && it.label == "paid" }.maxByOrNull { it.at }
        val items = live.filter { it.kind == "item" }.sortedBy { it.id }
        val amount = paid?.value ?: items.firstOrNull()?.value
        // Only a total the mail states counts; a sum of the items would leave out fees and tips.
        val cents = paid?.value?.let { ShopText.cents(it) } ?: -1L
        val currency = amount?.let { BillMail.splitMoney(it).second }.orEmpty()
        val to = live.firstOrNull { it.kind == "route" && it.label == "to" }?.value.orEmpty()
        val title = FoodRides.title(page.kind, items.map { FoodRides.Line(it.words, it.label.toIntOrNull() ?: 1) }, to, shop.ifBlank { app })
        val day = ShopText.dateMs(at)
        return Shown(FoodRides.Item(page.kind, day, cents, currency, page.folderId), f.given.ifBlank { title }, shop.ifBlank { app }, app, at, endAt)
    }

    /** The delivery cost, which the read keeps apart from the items. */
    fun delivery(live: List<FolderEntry>) = live.filter { it.kind == "money" && it.label == "delivery" }.maxByOrNull { it.at }

    /** The title of an order or food or ride page: never the order number. */
    fun title(page: ShopPage, f: Folder, entries: List<FolderEntry>, mails: List<FolderMail>): String {
        if (page.spend) return shown(page, f, entries, mails).title
        val shop = ShopOrders.shopOf(f.name)
        val visible = FolderPapers.counted(mails, entries)
        val item = visible.filter { it.kind == "item" && !it.gone }.minByOrNull { it.id }?.words ?: f.name.substringAfter(": ", "").trim()
        val ordered = visible.filter { it.kind == "stage" && it.value == "ordered" && !it.gone }.minOfOrNull { it.at } ?: mails.minOfOrNull { it.at } ?: f.createdAt
        return ShopOrders.title(item, page.number, shop, ShopText.dateMs(ordered))
    }

    /** Every food and ride kept, newest first. */
    suspend fun all(ctx: Context): List<Shown> {
        val fd = FolderDesk.dao(ctx)
        return ShopDesk.dao(ctx).keptPagesOnce().filter { it.spend }.mapNotNull { p ->
            val f = fd.one(p.folderId)?.takeIf { it.state != Folder.REMOVED } ?: return@mapNotNull null
            shown(p, f, fd.entriesOnce(p.folderId), fd.mailsOnce(p.folderId))
        }.sortedByDescending { it.at }
    }

}
