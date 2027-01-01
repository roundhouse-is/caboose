package app.caboose.shop

import app.caboose.folders.FolderPapers

import android.content.Context
import app.caboose.folders.Folder
import app.caboose.folders.FolderDesk
import app.caboose.folders.FolderEntry
import app.caboose.folders.FolderMail
import app.caboose.folders.FolderTold
import app.caboose.mail.Mime
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.*

/** Making and removing the order pages inside Your shopping. */
object ShopOrders {
    fun orders(ctx: Context, shoppingId: Long): Flow<List<ShopPage>> = ShopDesk.dao(ctx).ordersFlow(shoppingId)

    suspend fun ensureShopping(ctx: Context): Long = ShopDesk.start(ctx)

    /** The name part of an order folder whose shop is not known: a row shows no shop then, never an address or a payment service. */
    const val UNKNOWN = "Order"

    /** The shop a folder name part stands for, or blank when it is the placeholder or an address. */
    fun named(shop: String): String = shop.takeUnless { it == UNKNOWN || '@' in it }.orEmpty()

    /** The shop in the app's own name of an order folder, "<shop>: <item>", or blank when that name holds none. Never give it the person's name for the folder. Shared cases: `orderName`. */
    fun shopOf(name: String): String = if (':' in name) named(name.substringBefore(":").trim()) else ""

    /** The Shop row of an order page: the shop a mail named and its site, each once. */
    fun shopLine(named: String, domain: String): String = when {
        named.isEmpty() -> "Not known"
        domain.isBlank() || named.lowercase().removePrefix("www.") == domain.lowercase().removePrefix("www.") -> named
        else -> "$named, $domain"
    }

    /** The words of an order row: its title, its step with the shop, and what comes next. */
    data class RowWords(val title: String, val line: String, val next: String)

    /** Whether the search of All orders finds an order. Shared cases: `orderSearch`. */
    fun matches(f: Folder?, page: ShopPage, words: String): Boolean = words.isBlank() || listOf(f?.shown.orEmpty(), f?.name.orEmpty(), page.number, page.shop).any { it.contains(words.trim(), true) }

    fun row(f: Folder?, page: ShopPage, mails: List<FolderMail>, entries: List<FolderEntry>, waiting: Boolean, region: String, today: String): RowWords {
        val title = rowTitle(f, page, mails, entries, waiting)
        if (waiting) return RowWords(title, "Waits to be read", "")
        val visible = FolderPapers.counted(mails, entries).filter { !it.gone }
        val shop = f?.let { shopOf(it.name) }.orEmpty()
        val stages = visible.filter { it.kind == "stage" }.sortedBy { it.at }.map { OrderStep.Stage(it.value, ShopText.dateMs(it.at), "shop", it.quote) }
        val tracking = OrderParcel.numbers(visible).lastOrNull()
        val step = OrderStep.of(stages, if (page.receivedAt > 0) ShopText.dateMs(page.receivedAt) else null, shop, tracking?.who.orEmpty())
        val expected = visible.filter { it.kind == "expect" }.maxByOrNull { it.at }
        val returnsEntry = visible.filter { it.kind == "returns" }.maxByOrNull { it.at }
        val returns = returnsEntry?.let { ReturnDay.Returns(it.value.toIntOrNull() ?: 0, if (it.label == "order") "order" else "delivery", it.label == "none") }
        val ordered = visible.filter { it.kind == "stage" && it.value == "ordered" }.minByOrNull { it.at }
        val delivered = visible.filter { it.kind == "stage" && it.value == "delivered" }.maxByOrNull { it.at }
        val arrived = if (page.receivedAt > 0) ShopText.dateMs(page.receivedAt) else delivered?.let { ShopText.dateMs(it.at) }
        val ret = ReturnDay.of(returns, ordered?.let { ShopText.dateMs(it.at) } ?: f?.createdAt?.let { ShopText.dateMs(it) }, arrived, region, today, page.keepingAt > 0, shop)
        val next = when {
            expected != null -> {
                val span = ShopText.rangeTo(expected.value, expected.due).ifEmpty { ShopText.day(expected.value) }
                val by = shop.ifBlank { "The mail" }
                if (expected.value != expected.due && expected.value.isNotBlank() && expected.due.isNotBlank()) "$by expects delivery $span" else "$by expects it $span"
            }
            ret.lastDay.isNotEmpty() -> "Return until ${ShopText.day(ret.lastDay)}"
            else -> ret.line
        }
        val stepDay = when (step.step) {
            "received" -> if (page.receivedAt > 0) ShopText.day(ShopText.dateMs(page.receivedAt)) else stages.lastOrNull { it.step == "received" }?.let { ShopText.day(it.at) }.orEmpty()
            "delivered" -> delivered?.let { ShopText.day(ShopText.dateMs(it.at)) }.orEmpty()
            else -> ""
        }
        return RowWords(title, rowLine(shop, listOf(step.label.ifEmpty { "Ordered" }, stepDay).filter { it.isNotEmpty() }.joinToString(" "), title), next)
    }

    /** The second line of an order row: the step, with the shop in front when [title] does not name it. Never how it was paid. Shared cases: `orderRow`. */
    fun rowLine(shop: String, step: String, title: String): String =
        if (shop.isNotEmpty() && !title.contains(shop, ignoreCase = true)) "$shop, $step" else step

    /** True for a receipt the person added whose reading has not written its entries yet. */
    fun waitsToBeRead(mails: List<FolderMail>, entries: List<FolderEntry>): Boolean =
        mails.any { it.isPaper && it.added && it.place == FolderMail.IN } && entries.none { !it.gone && it.kind != Spend.KIND }

    /** The row title of a receipt that waits: today with its clock, otherwise its day and clock. */
    fun receiptTitle(at: Long, now: Long = System.currentTimeMillis(), zone: java.time.ZoneId = java.time.ZoneId.systemDefault()): String {
        val d = java.time.Instant.ofEpochMilli(at).atZone(zone)
        val clock = d.format(java.time.format.DateTimeFormatter.ofPattern("HH:mm", java.util.Locale.ENGLISH))
        return if (d.toLocalDate() == java.time.Instant.ofEpochMilli(now).atZone(zone).toLocalDate()) "Receipt added today, $clock"
        else "Receipt of ${d.format(java.time.format.DateTimeFormatter.ofPattern("EEE d MMM", java.util.Locale.ENGLISH))}, $clock"
    }

    /** The first line of an order row and its page: the items, else Order from the shop, else Order of the day. Never a number. Shared cases: `orderTitle`. */
    fun title(item: String, number: String, shop: String, day: String): String {
        val i = item.trim()
        if (i.isNotEmpty() && i != UNKNOWN && !(number.isNotBlank() && i.equals(number.trim(), ignoreCase = true))) return i
        val s = named(shop.trim())
        if (s.isNotEmpty()) return "Order from $s"
        return ShopText.date(day)?.let { "Order of ${ShopText.day(it)}" } ?: "Order"
    }

    /** The title of an order row and its page, including a waiting receipt whose shop is not known yet. */
    fun rowTitle(f: Folder?, page: ShopPage, mails: List<FolderMail>, entries: List<FolderEntry>, waiting: Boolean): String {
        val name = f?.name ?: page.number
        val shop = f?.let { shopOf(it.name) }.orEmpty()
        val item = name.substringAfter(": ", name).trim()
        if (waiting) return receiptTitle(mails.filter { it.isPaper && it.added }.maxOfOrNull { it.at } ?: f?.createdAt ?: 0L)
        val visible = FolderPapers.counted(mails, entries)
        val ordered = visible.filter { it.kind == "stage" && it.value == "ordered" && !it.gone }.minByOrNull { it.at }
        return f?.given?.ifBlank { null } ?: title(visible.firstOrNull { it.kind == "item" && !it.gone }?.words ?: item, page.number, shop,
            (ordered?.at ?: mails.minOfOrNull { it.at } ?: f?.createdAt)?.let { ShopText.dateMs(it) }.orEmpty())
    }

    /** A sender's display name for a person to read, never an address. */
    fun byName(m: FolderMail?, shop: String): String = m?.senderName?.takeIf { it.isNotBlank() && '@' !in it } ?: shop

    /**
     * Makes an order page and starts the reading of its mails. With [wait] false they are read after it returns. [firstReadings] has what the model
     * answered for each of [mails] when it read it first, in the same order, or none. The order takes it and does not ask again. Never inside a
     * transaction, where the reading would not find the order: see [write].
     */
    suspend fun create(ctx: Context, shoppingId: Long, shop: String, senderDomain: String, number: String, mails: List<FolderMail>, foundAt: Long = 0, itemName: String = "", wait: Boolean = true, firstReadings: List<FirstReading?> = emptyList()): Long {
        val made = write(ctx, shoppingId, shop, senderDomain, number, mails, foundAt, itemName, firstReadings)
        val read = FolderDesk.rest(ctx, made.id, made.first)
        if (wait) read.join()
        return made.id
    }

    /** An order page that is written and not read yet, with the first answers for its mails, by their rows. */
    class Written(val id: Long, val first: Map<Long, FirstReading>)

    /** Only writes an order page, so it may be part of a transaction. Its caller starts the reading once that is over, with what this gives. */
    internal suspend fun write(ctx: Context, shoppingId: Long, shop: String, senderDomain: String, number: String, mails: List<FolderMail>, foundAt: Long, itemName: String, firstReadings: List<FirstReading?>): Written {
        val now = System.currentTimeMillis()
        val item = itemName.takeIf { it.isNotBlank() } ?: mails.firstNotNullOfOrNull { m -> m.text.lines().firstOrNull { it.contains("1 x ") }?.substringAfter("1 x ")?.trim() }?.take(60)
        // The name keeps the shop and the item, or the number, for grouping. A row and the page show [title], never the number.
        val name = listOf(shop.ifBlank { UNKNOWN }, item ?: number.ifBlank { "Order" }).joinToString(": ").take(120)
        val folderDao = FolderDesk.dao(ctx)
        val id = folderDao.insert(Folder(name = name, state = Folder.KEPT, createdAt = now, checkedAt = now, told = FolderTold.write(FolderTold(sellerRead = true))))
        val first = mails.filter { !it.isPaper }.minByOrNull { it.at }
        val sender = first?.let { Mime.domain(ShopGate.view(it.subject, it.sender, it.senderName, it.text).sender).lowercase() }.orEmpty()
        val word = ShopSpend.word(ctx, sender)
        ShopDesk.dao(ctx).putPage(ShopPage(folderId = id, role = ShopPage.ORDER, parentId = shoppingId, number = number, shop = senderDomain,
            foundAt = if (word == ShopPage.FOOD || word == ShopPage.RIDE) 0 else foundAt, sender = sender, kind = word.ifBlank { ShopPage.ORDER }))
        val rows = mails.map { m -> m.copy(id = 0, folderId = id, place = FolderMail.IN, fits = "yes", byPerson = true, why = "", number = number, foundAt = now, readAt = 0) }
        val ids = folderDao.insertMails(rows)
        return Written(id, ids.indices.mapNotNull { i -> firstReadings.getOrNull(i)?.let { ids[i] to it } }.toMap())
    }

    private val merging = kotlinx.coroutines.sync.Mutex()

    /** A kept order as a piece of [OrderGroup], by its folder id: the shop and item of its name, its number, first mail and parcel. */
    suspend fun piece(ctx: Context, page: ShopPage): OrderGroup.Piece {
        val dao = FolderDesk.dao(ctx)
        val f = dao.one(page.folderId)
        val name = f?.name.orEmpty()
        val mails = dao.mailsOnce(page.folderId)
        val at = mails.minOfOrNull { it.at } ?: f?.createdAt ?: 0L
        val parcel = OrderParcel.numbers(FolderPapers.counted(mails, dao.entriesOnce(page.folderId))).lastOrNull()?.value.orEmpty()
        val day = java.time.Instant.ofEpochMilli(at).atZone(java.time.ZoneId.systemDefault()).toLocalDate().toString()
        // The same dish or ride is bought again within days: food and rides join only by their number, never by shop and item.
        val item = if (page.spend) "" else name.substringAfter(": ", "").trim()
        return OrderGroup.Piece(page.folderId.toString(), shopOf(name), page.number, item, day, parcel, received = if (page.receivedAt > 0) ShopText.dateMs(page.receivedAt) else "")
    }

    /** The kept order that [p] is part of, or null. */
    suspend fun match(ctx: Context, shoppingId: Long, p: OrderGroup.Piece): ShopPage? {
        val pages = ShopDesk.dao(ctx).ordersOnce(shoppingId)
        val probe = p.copy(id = "")
        val g = OrderGroup.group(pages.map { piece(ctx, it) } + probe).groups.firstOrNull { "" in it.ids } ?: return null
        val id = g.ids.firstOrNull { it.isNotEmpty() }?.toLongOrNull() ?: return null
        return pages.firstOrNull { it.folderId == id }
    }

    /**
     * Kept orders that are one order become one: the oldest takes the mails of the others, which are removed. An order kept before mails
     * of one order were joined, and its updates kept as orders of their own, merges this way when the folder is next read.
     */
    suspend fun merge(ctx: Context, shoppingId: Long) = merging.withLock {
        val dao = FolderDesk.dao(ctx); val shop = ShopDesk.dao(ctx)
        val pages = shop.ordersOnce(shoppingId).associateBy { it.folderId.toString() }
        val now = System.currentTimeMillis()
        // Oldest first: a group's first piece is its oldest order.
        for (g in OrderGroup.group(pages.values.map { piece(ctx, it) }).groups.filter { it.ids.size > 1 }) {
            val keep = pages.getValue(g.ids.first())
            val have = dao.mailsOnce(keep.folderId).map { key(it) }.toMutableSet()
            for (id in g.ids.drop(1)) {
                val other = pages.getValue(id)
                // What was read in a mail goes with it, so the merged order shows its latest step at once.
                val moved = dao.mailsOnce(other.folderId).filter { have.add(key(it)) }
                    .associate { m -> m.id to dao.insertMail(m.copy(id = 0, folderId = keep.folderId, number = g.number.ifBlank { m.number }, foundAt = now)) }
                val entries = dao.entriesOnce(other.folderId).mapNotNull { e -> moved[e.sourceId]?.let { e.copy(id = 0, folderId = keep.folderId, sourceId = it) } }
                if (entries.isNotEmpty()) dao.insertEntries(entries)
                dao.setState(other.folderId, Folder.REMOVED)
            }
            if (keep.number.isBlank() && g.number.isNotBlank()) shop.setOrder(keep.folderId, g.number, keep.shop, shoppingId)
        }
    }

    private fun key(m: FolderMail) = if (m.messageId.isNotBlank()) "id:${m.messageId}" else "u:${m.account}:${m.uid}:${m.at}:${m.subject}"

    suspend fun removeForUndo(ctx: Context, ids: List<Long>) {
        ids.forEach { FolderDesk.dao(ctx).setState(it, Folder.REMOVED) }
    }

    /** Quiet link shown in Your bills -> One-off for a shipped order whose invoice is not yet paid. Never copied into Bills. */
    data class UnpaidOrderLink(val folderId: Long, val title: String, val amount: String)

    /** Returns quiet links for orders holding an unpaid invoice. Disappears once paid, refunded, or cancelled. */
    fun unpaidOrderLinks(orders: List<ShopPage>, folders: Map<Long, Folder>, entriesByOrder: Map<Long, List<FolderEntry>>): List<UnpaidOrderLink> =
        orders.filter { it.kind == ShopPage.ORDER }.mapNotNull { page ->
            val live = entriesByOrder[page.folderId].orEmpty().filter { !it.gone }
            val hasInvoice = live.any { it.kind == "invoice" || (it.kind == "step" && it.label == app.caboose.folders.FolderBill.PAY) }
            val paid = live.any {
                (it.kind == "money" && it.label == "paid") ||
                    (it.kind == "stage" && it.value in setOf("paid", "refunded", "cancelled"))
            }
            if (!hasInvoice || paid) return@mapNotNull null
            val f = folders[page.folderId]
            val item = live.firstOrNull { it.kind == "item" }?.words.orEmpty()
            val shop = f?.let { shopOf(it.name) }.orEmpty()
            val title = title(item, page.number, shop, "")
            val amount = live.firstOrNull { it.kind == "step" && it.label == app.caboose.folders.FolderBill.PAY }
                ?.let { app.caboose.folders.FolderBill.of(it)?.let(app.caboose.folders.FolderBill::sum) }
                ?: live.firstOrNull { it.kind == "money" && it.label == "due" }?.value.orEmpty()
            UnpaidOrderLink(page.folderId, title, amount)
        }
}

/**
 * What the model answered when a mail was read first, and the question it answered. The order made of the mail takes it instead of asking again, but
 * only for the same question: a mail that the first look saw cut short is read again, whole. It travels with the mail, from the reading to the order,
 * and is gone when the order has read.
 */
class FirstReading(val input: String, val answer: kotlinx.serialization.json.JsonObject)

/** The mail a search found and the order read made of it. [input] is what the model was asked. */
class ReadMail(val mail: FolderMail, val answer: kotlinx.serialization.json.JsonObject, val accepted: OrderRead.Accepted, val input: String = "") {
    /** What the order made of this mail takes, when there is an order to make: none for a mail that is no order, which is asked about again. */
    val first: FirstReading? get() = if (kind.isEmpty() || kind == "none") null else FirstReading(input, answer)
    /** A delivery update reads as carrier, whatever kind the model gave it. */
    val kind get() = if (accepted.rejected) "none" else if (accepted.delivery) "carrier" else (answer["kind"] as? kotlinx.serialization.json.JsonPrimitive)?.contentOrNull.orEmpty().lowercase()
    val isSubscription get() = accepted.subscription
    val asks get() = (answer["asks"] as? kotlinx.serialization.json.JsonPrimitive)?.contentOrNull.orEmpty().isNotBlank()
    val number get() = accepted.entries.firstOrNull { it.kind == "number" && it.label == "order" }?.value.orEmpty()
    val parcel get() = accepted.entries.firstOrNull { it.kind == "number" && it.label == "tracking" }?.value.orEmpty()
    val carrier get() = accepted.entries.firstOrNull { it.kind == "number" && it.label == "tracking" }?.who.orEmpty()
    val item get() = accepted.entries.firstOrNull { it.kind == "item" }?.words.orEmpty()
    private val view by lazy { ShopGate.view(mail.subject, mail.sender, mail.senderName, mail.text) }
    /** The shop that sells, also when a payment service sent the mail. */
    val seller by lazy { ShopGate.seller((answer["shop"] as? kotlinx.serialization.json.JsonPrimitive)?.contentOrNull.orEmpty(), view, mail.text) }
    /** The sender's domain when the mail comes from the [seller] itself, else blank. */
    val sellerDomain by lazy { ShopGate.shopDomain(view, seller) }
}

object ShopReader {
    private fun JsonObject.s(k: String) = (this[k] as? kotlinx.serialization.json.JsonPrimitive)?.contentOrNull.orEmpty()

    /** Reads one mail with OrderRead. Null when the answer cannot be read. */
    suspend fun read(work: app.caboose.folders.FolderWork, mail: FolderMail, ask: suspend (String, String) -> String): ReadMail? {
        val sent = java.time.Instant.ofEpochMilli(mail.at).atZone(work.zone).toLocalDateTime().toString().take(16)
        val v = ShopGate.view(mail.subject, mail.sender, mail.senderName, mail.text)
        val judged = if (v.sender.isNotEmpty() && (v.forwarded || v.sender != mail.sender)) mail.copy(sender = v.sender, senderName = v.senderName, subject = v.subject) else mail
        val input = OrderRead.input(judged.sender, sent, mail.text, v.subject)
        val raw = ask(OrderRead.ASK, input) ?: ask(OrderRead.ASK, input) ?: return null
        val o = runCatching {
            val from = raw.indexOf('{'); val to = raw.lastIndexOf('}')
            if (from < 0 || to < from) null else kotlinx.serialization.json.Json.parseToJsonElement(raw.substring(from, to + 1)).jsonObject
        }.getOrNull() ?: return null
        return ReadMail(judged, o, OrderRead.accept(mail.text, judged.sender, sent, o, 0, mail.id, mail.at), input)
    }

    fun shopName(mail: FolderMail): String = ShopGate.view(mail.subject, mail.sender, mail.senderName, mail.text).seller
}
