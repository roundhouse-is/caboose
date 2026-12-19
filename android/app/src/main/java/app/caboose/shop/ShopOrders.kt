package app.caboose.shop

import android.content.Context
import app.caboose.folders.Folder
import app.caboose.folders.FolderDesk
import app.caboose.folders.FolderMail
import app.caboose.mail.Mime
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.json.*

/** Making and removing the order pages inside Your shopping. */
object ShopOrders {
    fun orders(ctx: Context, shoppingId: Long): Flow<List<ShopPage>> = ShopDesk.dao(ctx).ordersFlow(shoppingId)

    suspend fun ensureShopping(ctx: Context): Long = ShopDesk.start(ctx)

    suspend fun create(ctx: Context, shoppingId: Long, shop: String, senderDomain: String, number: String, mails: List<FolderMail>, foundAt: Long = 0, itemName: String = ""): Long {
        val now = System.currentTimeMillis()
        val item = itemName.takeIf { it.isNotBlank() } ?: mails.firstNotNullOfOrNull { m -> m.text.lines().firstOrNull { it.contains("1 x ") }?.substringAfter("1 x ")?.trim() }?.take(60)
        val name = listOf(shop.ifBlank { senderDomain.ifBlank { "Order" } }, item ?: number.ifBlank { "Order" }).joinToString(": ").take(120)
        val folderDao = FolderDesk.dao(ctx)
        val id = folderDao.insert(Folder(name = name, state = Folder.KEPT, createdAt = now, checkedAt = now))
        ShopDesk.dao(ctx).putPage(ShopPage(folderId = id, role = ShopPage.ORDER, parentId = shoppingId, number = number, shop = senderDomain, foundAt = foundAt))
        val rows = mails.map { m -> m.copy(id = 0, folderId = id, place = FolderMail.IN, fits = "yes", byPerson = true, why = "", number = number, foundAt = now, readAt = 0) }
        folderDao.insertMails(rows)
        FolderDesk.rest(ctx, id).join()
        return id
    }

    suspend fun removeForUndo(ctx: Context, ids: List<Long>) {
        ids.forEach { FolderDesk.dao(ctx).setState(it, Folder.REMOVED) }
    }
}

/** The mail a search found and the order read made of it. */
class ReadMail(val mail: FolderMail, val answer: kotlinx.serialization.json.JsonObject, val accepted: OrderRead.Accepted) {
    /** A delivery update reads as carrier, whatever kind the model gave it. */
    val kind get() = if (accepted.rejected) "none" else if (accepted.delivery) "carrier" else (answer["kind"] as? kotlinx.serialization.json.JsonPrimitive)?.contentOrNull.orEmpty().lowercase()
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
        val judged = if (v.sender.isNotEmpty() && v.sender != mail.sender) mail.copy(sender = v.sender, senderName = v.senderName, subject = v.subject) else mail
        val input = OrderRead.input(judged.sender, sent, mail.text)
        val raw = ask(OrderRead.ASK, input) ?: ask(OrderRead.ASK, input) ?: return null
        val o = runCatching {
            val from = raw.indexOf('{'); val to = raw.lastIndexOf('}')
            if (from < 0 || to < from) null else kotlinx.serialization.json.Json.parseToJsonElement(raw.substring(from, to + 1)).jsonObject
        }.getOrNull() ?: return null
        return ReadMail(judged, o, OrderRead.accept(mail.text, judged.sender, sent, o, 0, mail.id, mail.at))
    }

    fun shopName(mail: FolderMail): String = ShopGate.view(mail.subject, mail.sender, mail.senderName, mail.text).seller
}
