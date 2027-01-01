package app.caboose.shop

import android.content.Context
import app.caboose.agent.ContextEngine
import app.caboose.folders.FolderDesk
import app.caboose.folders.FolderWork
import app.caboose.folders.ReadCause
import app.caboose.folders.ReadLine
import app.caboose.folders.ReadState
import app.caboose.mail.MailException
import app.caboose.ui.FolderReadStatus
import app.caboose.ui.ReadStatus
import app.caboose.folders.FolderMail
import app.caboose.mail.Mime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId

/** Finding past orders in the mailboxes of the last 60 days. */
object ShopFind {
    data class Candidate(
        val id: String, val shop: String, val shopDomain: String, val number: String, val item: String, val ordered: String,
        val mails: List<FolderMail>, val doubt: Boolean, val why: String = "", val parcel: String = "",
        /** What the model answered for each of [mails], in the same order. The order takes it when the person keeps it. */
        val firstReadings: List<FirstReading?> = emptyList(),
    )
    class Card(val orders: List<Candidate>, val mails: Int)
    /** [keeping] is how many orders are being kept from [card] right now, [kept] the short result once they are. */
    data class Found(val line: String = "", val card: Card? = null, val fault: String = "", val keeping: Int = 0, val kept: String = "", val made: List<Long> = emptyList())
    val state = MutableStateFlow<Map<Long, Found>>(emptyMap())

    fun no(ctx: Context, id: Long) {
        ContextEngine.scope.launch { ShopDesk.dao(ctx).setFindAsked(id, ShopPage.ASK_NO) }
    }

    fun find(ctx: Context, id: Long, days: Int = 60, max: Int = 200) {
        if (days == 60 && state.value[id]?.card != null) return
        val app = ctx.applicationContext
        ContextEngine.scope.launch {
            state.value = state.value + (id to Found(line = "Searching your mail"))
            try {
                val folder = FolderDesk.dao(app).one(id)
                val reach = FolderWork.Reach(boxes = folder?.boxIds().orEmpty())
                val card = withContext(Dispatchers.IO) { scan(app, days, max, reach, id) }
                runCatching { ShopDesk.dao(app).setFindAsked(id, ShopPage.ASK_YES) }
                state.value = state.value + (id to Found(card = card))
            } catch (e: Exception) {
                val cause = (e as? MailException)?.fault?.let { ReadLine.causeOf(it) }
                    ?: ReadCause.OTHER
                val time = java.time.LocalTime.now().format(java.time.format.DateTimeFormatter.ofPattern("HH:mm"))
                FolderReadStatus.set(id, ReadStatus(ReadState.SOME_FAILING, cause, time = time))
                state.value = state.value + (id to Found(fault = ""))
            }
        }
    }

    suspend fun scan(
        ctx: Context,
        days: Int = 60,
        max: Int = 200,
        reach: app.caboose.folders.FolderWork.Reach = FolderWork.Reach(),
        folderId: Long = 0,
        purchaseGate: (suspend (FolderMail) -> ShopPurchase.Verdict)? = null,
    ): Card {
        val work = FolderDesk.work(ctx)
        val model = work.model()
        val gate: suspend (FolderMail) -> ShopPurchase.Verdict = purchaseGate ?: { m -> ShopLook.purchaseVerdict(ctx.applicationContext, m) }
        val since = java.time.LocalDate.now().minusDays(days.toLong()).toString()
        val terms = ShopLook.TERMS
        val mails = work.candidates(terms, since, max, reach, folderId, readListHeaders = true).filter { !it.own }.distinctBy { app.caboose.folders.FolderFit.same(it) }
        val reads = ArrayList<ReadMail>()
        for (mail in mails) {
            val r = runCatching { ShopReader.read(work, mail) { system, user -> model.ask(system, user) } }.getOrNull() ?: continue
            if (r.kind.isEmpty() || r.kind == "none") continue
            val verdict = gate(r.mail)
            if (verdict == ShopPurchase.Verdict.HIDE) continue
            val spend = r.accepted.mark == ShopPage.FOOD || r.accepted.mark == ShopPage.RIDE
            if (r.kind != "carrier" && r.number.isBlank() && !spend && !ShopPurchase.allowsUnsure(r.mail, r.kind, r.number, r.item, verdict)) continue
            reads += r
        }
        // A mail about an order is read once; one that names it again, a payment or a parcel, joins it rather than standing apart.
        val pieces = reads.mapIndexed { i, r -> OrderGroup.Piece(i.toString(), r.seller, r.number, r.item, day(r.mail.at), r.parcel, r.kind == "carrier", r.asks || r.mail.failed) }
        val out = OrderGroup.group(pieces).groups.map { g ->
            val rs = g.ids.map { reads[it.toInt()] }
            val own = rs.filter { it.kind != "carrier" }.ifEmpty { rs }
            val each = rs.distinctBy { app.caboose.folders.FolderFit.same(it.mail) }
            Candidate(
                "g" + rs.first().mail.id, g.shop.ifBlank { own.first().seller }, own.firstOrNull { it.sellerDomain.isNotBlank() }?.sellerDomain.orEmpty(), g.number,
                g.item.ifBlank { if (g.number.isBlank()) own.first().mail.subject else "Order" }, g.day, each.map { it.mail },
                g.doubt, why = if (g.number.isBlank()) "number" else "", parcel = rs.firstOrNull { it.parcel.isNotBlank() }?.parcel.orEmpty(),
                firstReadings = each.map { it.first },
            )
        }
        val allMails = out.flatMap { it.mails }.distinctBy { app.caboose.folders.FolderFit.same(it) }.size
        return Card(out, allMails)
    }

    private fun day(ms: Long): String = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).toLocalDate().toString()

    /** What the card says while the ticked orders are kept, and after. */
    fun keepingLine(n: Int) = if (n == 1) "Keeping 1 order" else "Keeping $n orders"
    fun keptLine(n: Int) = if (n == 1) "1 order kept in Your shopping" else "$n orders kept in Your shopping"

    /**
     * Keeps the ticked orders. The card says at once that it is keeping them, and then how many were kept; the order pages read their
     * mails after that, each on its own page, so the card does not wait for the server.
     */
    /** The orders in [card] that the person left unticked are remembered, so a later look does not add them. */
    suspend fun keep(ctx: Context, shoppingId: Long, card: Card, chosen: Set<String>): List<Long> {
        val picked = card.orders.filter { it.id in chosen }
        ShopLook.decline(ctx, card.orders.filter { it.id !in chosen }.flatMap { it.mails })
        state.value = state.value + (shoppingId to Found(card = card, keeping = picked.size))
        try {
            val shopping = ShopOrders.ensureShopping(ctx)
            val made = picked.map { c -> ShopOrders.create(ctx, shopping, c.shop, c.shopDomain, c.number, c.mails, itemName = c.item, wait = false, firstReadings = c.firstReadings) }
            ShopDesk.dao(ctx).setFindAsked(shoppingId, ShopPage.ASK_YES)
            state.value = state.value + (shoppingId to Found(kept = keptLine(made.size), made = made))
            return made
        } catch (e: Exception) {
            state.value = state.value + (shoppingId to Found(card = card))
            throw e
        }
    }

    /** The result line goes when the person leaves the folder. */
    fun seen(shoppingId: Long) {
        if (state.value[shoppingId]?.kept?.isNotEmpty() == true) state.value = state.value - shoppingId
    }
}
