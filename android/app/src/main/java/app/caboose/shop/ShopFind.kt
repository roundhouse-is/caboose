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
    )
    class Card(val orders: List<Candidate>, val mails: Int)
    data class Found(val line: String = "", val card: Card? = null, val fault: String = "")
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

    suspend fun scan(ctx: Context, days: Int = 60, max: Int = 200, reach: app.caboose.folders.FolderWork.Reach = FolderWork.Reach(), folderId: Long = 0): Card {
        val work = FolderDesk.work(ctx)
        val model = work.model()
        val since = java.time.LocalDate.now().minusDays(days.toLong()).toString()
        val terms = listOf("order", "Bestellung", "shipping", "Versand", "dispatch", "delivery", "Lieferung", "parcel", "Sendung", "invoice", "receipt")
        val mails = work.candidates(terms, since, max, reach, folderId).filter { !it.own && !it.newsletter }.distinctBy { app.caboose.folders.FolderFit.same(it) }
        val reads = ArrayList<ReadMail>()
        for (mail in mails) {
            val r = runCatching { ShopReader.read(work, mail) { system, user -> model.ask(system, user) } }.getOrNull() ?: continue
            if (r.kind.isNotEmpty() && r.kind != "none") reads += r
        }
        class Group(val shop: String, val domain: String, val number: String, val item: String, val ordered: String, val parcel: String, val mails: MutableList<FolderMail>, var doubt: Boolean, val carrierDomains: MutableSet<String>)
        val groups = LinkedHashMap<String, Group>()
        val unsure = ArrayList<Candidate>()
        for (r in reads.filter { it.kind != "carrier" }) {
            val domain = Mime.domain(r.mail.sender).lowercase()
            if (r.number.isBlank()) {
                if (r.kind != "none") unsure += Candidate("u${r.mail.id}", r.seller, r.sellerDomain, "", r.item.ifBlank { r.mail.subject }, day(r.mail.at), listOf(r.mail), true, why = "number")
                continue
            }
            val key = domain + "|" + r.number.lowercase()
            val g = groups.getOrPut(key) {
                val ordered = r.accepted.entries.firstOrNull { it.kind == "stage" && it.value == "ordered" }?.let { day(it.at) } ?: day(r.mail.at)
                Group(r.seller, r.sellerDomain, r.number, r.item.ifBlank { "Order" }, ordered, r.parcel, ArrayList(), r.mail.failed || r.asks, HashSet())
            }
            g.mails += r.mail
            if (r.asks || r.mail.failed) g.doubt = true
            if (g.item == "Order" && r.item.isNotBlank()) {
                // Keep the first named item of the group.
                val idx = groups.keys.indexOf(key)
                groups[key] = Group(g.shop, g.domain, g.number, r.item, g.ordered, g.parcel.ifBlank { r.parcel }, g.mails, g.doubt, g.carrierDomains)
            }
            r.mail.hosts.split(' ').filter { it.isNotBlank() && it.lowercase() != domain }.forEach { g.carrierDomains += it.lowercase() }
        }
        val orders = groups.map { (key, g) -> CarrierOrder(key, g.parcel, g.carrierDomains.toList()) }
        for (r in reads.filter { it.kind == "carrier" || it.parcel.isNotBlank() }) {
            val hit = OrderFit.carrier(r.mail.sender, r.mail.text, orders)
            if (hit.isNotEmpty()) {
                val g = groups[hit]
                if (g != null) { g.mails += r.mail; if (r.asks || r.mail.failed) g.doubt = true; continue }
            }
            // A delivery update that matches no order is left out.
            if (r.kind == "carrier") continue
            unsure += Candidate("u${r.mail.id}", r.seller, r.sellerDomain, r.number, r.item.ifBlank { if (r.parcel.isNotBlank()) "Parcel ${r.parcel}" else r.mail.subject }, day(r.mail.at), listOf(r.mail), true, why = if (r.parcel.isNotBlank()) "parcel" else "unsure", parcel = r.parcel)
        }
        val out = groups.values.map { g -> Candidate(g.domain + "|" + g.number, g.shop, g.domain, g.number, g.item, g.ordered, g.mails.distinctBy { app.caboose.folders.FolderFit.same(it) }, g.doubt, parcel = g.parcel) } + unsure
        val allMails = out.flatMap { it.mails }.distinctBy { app.caboose.folders.FolderFit.same(it) }.size
        return Card(out, allMails)
    }

    private fun day(ms: Long): String = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).toLocalDate().toString()

    suspend fun keep(ctx: Context, shoppingId: Long, card: Card, chosen: Set<String>): List<Long> {
        val shopping = ShopOrders.ensureShopping(ctx)
        val made = ArrayList<Long>()
        for (c in card.orders.filter { it.id in chosen }) {
            val id = ShopOrders.create(ctx, shopping, c.shop, c.shopDomain, c.number, c.mails, itemName = c.item)
            made += id
        }
        ShopDesk.dao(ctx).setFindAsked(shoppingId, ShopPage.ASK_YES)
        state.value = state.value - shoppingId
        return made
    }
}
