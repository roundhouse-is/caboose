package app.caboose.shop

import android.content.Context
import app.caboose.data.AppDb
import app.caboose.folders.Folder
import app.caboose.folders.FolderDesk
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

    suspend fun replace(ctx: Context, c: ShopCopy) {
        val ids = FolderDesk.dao(ctx).allOnce().map { it.id }.toSet()
        dao(ctx).replace(c, ids)
    }

    val dealOpen = MutableStateFlow<Long?>(null)
    val watchOpen = MutableStateFlow<Long?>(null)
    /** An order whose return should open a new chat with its card and a draft, not sent. */
    val returnOrder = MutableStateFlow<Long?>(null)
    data class WatchSheet(val folderId: Long, val draft: WatchDraft? = null)
    val watchSheet = MutableStateFlow<WatchSheet?>(null)
}
