package app.caboose.shop

import android.content.Context
import app.caboose.data.AppDb
import app.caboose.folders.Folder
import app.caboose.folders.FolderDesk
import app.caboose.parcel.ParcelDesk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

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
    suspend fun markReceived(ctx: Context, orderId: Long, /** False when one parcel of it was picked up: another may still wait. */ all: Boolean = true): (suspend () -> Unit)? = withContext(Dispatchers.IO) {
        val app = ctx.applicationContext
        val db = AppDb.get(app)
        val dao = db.shop()
        val folderDao = db.folders()
        val oldPage = dao.page(orderId) ?: return@withContext null
        val oldEntries = folderDao.entriesOnce(orderId)
        val notCome = oldEntries.filter(OrderReceived::didNotCome)
        val at = System.currentTimeMillis()
        dao.setReceived(orderId, at)
        val waited = if (all) ParcelDesk.received(app, orderId, at) else null
        if (notCome.isNotEmpty()) {
            folderDao.dropEntries(notCome.map { it.id })
            FolderDesk.work(app).settled(orderId)
        }
        suspend {
            dao.setArrival(orderId, oldPage.receivedAt, oldPage.missingAt, oldPage.lateAt)
            waited?.invoke()
            if (notCome.isNotEmpty()) {
                folderDao.insertEntries(notCome)
                FolderDesk.work(app).settled(orderId)
            }
        }
    }

    /** The person says that a received order is not here: it is back at the step of its mails, and its parcels wait again. The returned step takes that back. */
    suspend fun notHere(ctx: Context, orderId: Long): (suspend () -> Unit)? = withContext(Dispatchers.IO) {
        val app = ctx.applicationContext; val dao = dao(app)
        val old = dao.page(orderId)?.takeIf { it.receivedAt > 0L } ?: return@withContext null
        dao.setReceived(orderId, 0)
        val parcels = ParcelDesk.notHere(app, orderId, old.receivedAt)
        suspend { dao.setArrival(orderId, old.receivedAt, old.missingAt, old.lateAt); parcels() }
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

    /** A drop that a notice or Your turn opened. Its watch opens. */
    val dealOpen = MutableStateFlow<Long?>(null)
    /** The [PriceWatch] whose page is open. */
    val watchOpen = MutableStateFlow<Long?>(null)
    /** A watch that a tap elsewhere has just started: its page offers the Undo. */
    val begun = MutableStateFlow<Long?>(null)
    /** What was done with a watch, for the Undo in Your shopping. */
    val ended = MutableStateFlow<GiftLooks.Did?>(null)
    /** An order whose return should open a new chat with its card and a draft, not sent. */
    val returnOrder = MutableStateFlow<Long?>(null)
    /** The folder whose **Add** asked for a receipt. */
    val addReceipt = MutableStateFlow<Long?>(null)
    val addWatch = MutableStateFlow(false)

    /** Starts a watch from a card or a row, and opens its page. */
    fun beginFrom(ctx: Context, text: String, orderId: Long = 0, unit: String = "") = app.caboose.agent.ContextEngine.scope.launch(Dispatchers.IO) {
        val id = PriceWatches.start(ctx, text, orderId = orderId, unit = unit)
        begun.value = id; watchOpen.value = id
    }
}
