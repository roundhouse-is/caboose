package app.caboose.shop

import android.content.Context
import app.caboose.folders.Folder
import app.caboose.folders.FolderDesk
import app.caboose.folders.FolderMail
import app.caboose.folders.FolderTold
import app.caboose.folders.FolderWork
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * An earlier version kept the sender of a mail as the shop of its order, so a payment service became the shop. Such orders are read once
 * more, quietly. The shop changes only when the mail names another one, or when the payment service that it names sent it and it names
 * none. A name that the person gave stays.
 */
object ShopSellers {
    /**
     * An order whose answer could not be read this often is left as it is. A server that fails is no try of the order. It only goes behind
     * the others for the next time, so that orders at which the server always fails hold up none.
     */
    private const val TRIES = 3

    suspend fun again(ctx: Context, shoppingId: Long) {
        val dao = ShopDesk.dao(ctx); val folders = FolderDesk.dao(ctx)
        val todo = dao.ordersOnce(shoppingId).mapNotNull { p -> folders.one(p.folderId)?.takeIf { it.state != Folder.REMOVED && !FolderTold.of(it).sellerRead } }.sortedWith(compareBy({ FolderTold.of(it).sellerFails }, { FolderTold.of(it).sellerTries }))
        if (todo.isEmpty()) return
        val work = FolderDesk.work(ctx); val model = runCatching { work.model() }.getOrNull() ?: return
        var failed = false
        for (f in todo) {
            val first = folders.mailsOnce(f.id).filter { !it.isPaper && !it.own && it.place == FolderMail.IN }.minByOrNull { it.at }
            val shop = f.name.substringBefore(":").trim()
            if (first == null || !ShopGate.stoodIn(shop, ShopGate.view(first.subject, first.sender, first.senderName, first.text))) { note(ctx, f.id); continue }
            val r = try { ShopReader.read(work, first) { s, u -> model.ask(s, u) } } catch (e: CancellationException) { throw e } catch (e: Exception) {
                failedAt(ctx, f.id)
                // One failure can be about this mail, so the next order has its turn. After two in a row the rest waits for the next time.
                if (failed) return
                failed = true; continue
            }
            failed = false
            if (r == null) { missed(ctx, f.id); continue }
            val paid = (r.answer["paid_with"] as? JsonPrimitive)?.contentOrNull.orEmpty()
            // Who was paid with, a card for example, is not who sent the mail.
            val service = paid.isNotBlank() && ShopGate.shopDomain(ShopGate.view(first.subject, first.sender, first.senderName, first.text), paid).isNotEmpty()
            val same = r.accepted.rejected || r.seller.isBlank() && !service || r.seller.equals(shop, ignoreCase = true)
            note(ctx, f.id) {
                if (same) return@note
                folders.setName(f.id, (r.seller.ifBlank { ShopOrders.UNKNOWN } + f.name.substringAfter(":", "").let { if (it.isEmpty()) "" else ":$it" }).take(120))
                dao.page(f.id)?.let { dao.setOrder(f.id, it.number, r.sellerDomain, it.parentId) }
            }
        }
    }
    private suspend fun missed(ctx: Context, id: Long) = FolderWork.writing.withLock {
        val folders = FolderDesk.dao(ctx); val t = FolderTold.of(folders.one(id) ?: return@withLock); val tries = t.sellerTries + 1
        folders.setTold(id, FolderTold.write(t.copy(sellerTries = tries, sellerRead = tries >= TRIES)))
    }
    private suspend fun failedAt(ctx: Context, id: Long) = FolderWork.writing.withLock {
        val folders = FolderDesk.dao(ctx); val t = FolderTold.of(folders.one(id) ?: return@withLock)
        folders.setTold(id, FolderTold.write(t.copy(sellerFails = t.sellerFails + 1)))
    }
    /** Changes the order and notes that it is read, in one go. */
    private suspend fun note(ctx: Context, id: Long, change: suspend () -> Unit = {}) = FolderWork.writing.withLock {
        val folders = FolderDesk.dao(ctx); val f = folders.one(id) ?: return@withLock
        change()
        folders.setTold(id, FolderTold.write(FolderTold.of(f).copy(sellerRead = true)))
    }
}
