package app.caboose.shop

import android.content.Context
import app.caboose.data.AppDb
import app.caboose.folders.Folder
import app.caboose.folders.FolderDesk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow

/** The shopping folder and its rows, kept on the phone. */
object ShopDesk {
    const val NAME = "Your shopping"
    fun dao(ctx: Context) = AppDb.get(ctx).shop()

    suspend fun shopping(ctx: Context): Folder? = dao(ctx).shoppingOnce()

    /** The shopping folder, made on the first tap. */
    suspend fun start(ctx: Context): Long {
        val dao = dao(ctx)
        dao.shoppingOnce()?.let { return it.id }
        val now = System.currentTimeMillis()
        val folderDao = FolderDesk.dao(ctx)
        val id = folderDao.insert(Folder(name = NAME, state = Folder.KEPT, createdAt = now, checkedAt = now))
        dao.putPage(ShopPage(folderId = id, role = ShopPage.SHOPPING))
        return id
    }

    /** Marks an order received and clears did not come, with an Undo that restores the page and its entries. */
    suspend fun markReceived(ctx: Context, orderId: Long): (suspend () -> Unit)? = withContext(Dispatchers.IO) {
        val app = ctx.applicationContext
        val db = AppDb.get(app)
        val dao = db.shop()
        val folderDao = db.folders()
        val oldPage = dao.page(orderId) ?: return@withContext null
        val oldEntries = folderDao.entriesOnce(orderId)
        val notCome = oldEntries.filter(OrderReceived::didNotCome)
        dao.setReceived(orderId, System.currentTimeMillis())
        if (notCome.isNotEmpty()) {
            folderDao.dropEntries(notCome.map { it.id })
            FolderDesk.work(app).settled(orderId)
        }
        suspend {
            dao.putPage(oldPage)
            if (notCome.isNotEmpty()) {
                folderDao.insertEntries(notCome)
                FolderDesk.work(app).settled(orderId)
            }
        }
    }

    /** Marks that the person wrote to the shop, with an Undo that puts the order back in Your turn. */
    suspend fun markAsked(ctx: Context, orderId: Long): (suspend () -> Unit)? = withContext(Dispatchers.IO) {
        val dao = dao(ctx)
        val page = dao.page(orderId) ?: return@withContext null
        if (page.lateAt > 0L) return@withContext null
        dao.setLateAt(orderId, System.currentTimeMillis())
        suspend { dao.setLateAt(orderId, 0L) }
    }

    suspend fun clearAsked(ctx: Context, orderId: Long) = withContext(Dispatchers.IO) {
        dao(ctx).setLateAt(orderId, 0L)
    }

    suspend fun replace(ctx: Context, c: ShopCopy) {
        val ids = FolderDesk.dao(ctx).allOnce().map { it.id }.toSet()
        dao(ctx).replace(c, ids)
    }

    val dealOpen = MutableStateFlow<Long?>(null)
    val watchOpen = MutableStateFlow<Long?>(null)
    /** An order whose return should open a new chat with its card and a draft, not sent. */
    val returnOrder = MutableStateFlow<Long?>(null)
    data class OrderStart(val orderId: Long, val name: String = "", val qty: Int = 1, val totalCents: Long = -1, val unit: String = "")
    data class WatchSheet(val folderId: Long, val draft: WatchDraft? = null, val link: String = "", val groupId: Long = 0, val order: OrderStart? = null)
    /** The folder whose **Add** asked for a receipt. */
    val addReceipt = MutableStateFlow<Long?>(null)
    val watchSheet = MutableStateFlow<WatchSheet?>(null)
}
