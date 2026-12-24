package app.caboose.shop

import android.content.Context
import app.caboose.folders.Folder
import app.caboose.folders.FolderDesk
import app.caboose.folders.FolderMail
import app.caboose.folders.FolderTold
import app.caboose.folders.FolderWork
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * An earlier version kept the sender of a mail as the shop of its order, so a payment service became the shop. Such orders are read once
 * more, quietly. The shop changes only when the mail names another one, or when a payment service sent it and names none. A name that the
 * person gave stays.
 */
object ShopSellers {
    suspend fun again(ctx: Context, shoppingId: Long) {
        val dao = ShopDesk.dao(ctx); val folders = FolderDesk.dao(ctx)
        val todo = dao.ordersOnce(shoppingId).mapNotNull { p -> folders.one(p.folderId)?.takeIf { it.state != Folder.REMOVED && !FolderTold.of(it).sellerRead } }
        if (todo.isEmpty()) return
        val work = FolderDesk.work(ctx); val model = runCatching { work.model() }.getOrNull() ?: return
        for (f in todo) {
            val first = folders.mailsOnce(f.id).filter { !it.isPaper && !it.own && it.place == FolderMail.IN }.minByOrNull { it.at }
            val shop = f.name.substringBefore(":").trim()
            if (first == null || !ShopGate.stoodIn(shop, ShopGate.view(first.subject, first.sender, first.senderName, first.text))) { note(ctx, f.id); continue }
            // The server is away or gave nothing that can be read: this order and the rest wait for the next time.
            val r = runCatching { ShopReader.read(work, first) { s, u -> model.ask(s, u) } }.getOrNull() ?: return
            val paid = (r.answer["paid_with"] as? JsonPrimitive)?.contentOrNull.orEmpty()
            val same = r.accepted.rejected || r.seller.isBlank() && paid.isBlank() || r.seller.equals(shop, ignoreCase = true)
            note(ctx, f.id) {
                if (same) return@note
                folders.setName(f.id, (r.seller.ifBlank { ShopOrders.UNKNOWN } + f.name.substringAfter(":", "").let { if (it.isEmpty()) "" else ":$it" }).take(120))
                dao.page(f.id)?.let { dao.setOrder(f.id, it.number, r.sellerDomain, it.parentId) }
            }
        }
    }
    /** Changes the order and notes that it is read, in one go. */
    private suspend fun note(ctx: Context, id: Long, change: suspend () -> Unit = {}) = FolderWork.writing.withLock {
        val folders = FolderDesk.dao(ctx); val f = folders.one(id) ?: return@withLock
        change()
        folders.setTold(id, FolderTold.write(FolderTold.of(f).copy(sellerRead = true)))
    }
}
