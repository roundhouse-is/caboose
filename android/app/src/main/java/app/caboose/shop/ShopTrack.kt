package app.caboose.shop

import android.content.Context
import app.caboose.data.AppDb
import app.caboose.folders.Folder
import app.caboose.folders.FolderDesk
import app.caboose.folders.FolderFiles
import app.caboose.folders.FolderMail
import app.caboose.mail.MailHub

/** Keeps an order as a folder of its own in Library, with its mails and papers. */
object ShopTrack {
    suspend fun keep(ctx: Context, orderId: Long): Long {
        val app = ctx.applicationContext
        val db = AppDb.get(app)
        val folderDao = db.folders()
        val orderFolder = folderDao.one(orderId) ?: error("The order is no longer here.")
        val work = FolderDesk.work(app)
        val orderMails = folderDao.mailsOnce(orderId).filter { it.place == FolderMail.IN }
        val accounts = MailHub.linkedAll(app).filter { it.trouble == null }.associateBy { it.id }
        var trackId = 0L
        for (m in orderMails.filter { !it.isPaper && !it.own }.sortedByDescending { it.at }) {
            val core = accounts[m.account] ?: continue
            val full = runCatching { if (m.uid > 0L) core.open().get(m.box, m.uid) else null }.getOrNull() ?: continue
            if (m.messageId.isNotBlank() && full.header.messageId != m.messageId) continue
            val id = runCatching { work.from(core.id, full) }.getOrNull() ?: continue
            val made = folderDao.one(id) ?: continue
            if (made.state == Folder.OFFER) {
                val inside = folderDao.mailsOnce(id).filter { it.place == FolderMail.IN }.map { it.id }.toSet()
                if (inside.isNotEmpty()) work.keep(id, inside) else folderDao.setState(id, Folder.KEPT)
            }
            work.rename(id, orderFolder.shown)
            trackId = id
            break
        }
        if (trackId == 0L) {
            val now = System.currentTimeMillis()
            trackId = folderDao.insert(Folder(name = orderFolder.shown, state = Folder.KEPT, createdAt = now, checkedAt = now))
        }
        work.rename(trackId, orderFolder.shown)
        // The papers of the order go in once, copied with their files.
        val oldFiles = folderDao.allFiles().associateBy { it.id }
        for (p in folderDao.mailsOnce(orderId).filter { it.isPaper && it.place == FolderMail.IN }) {
            val same = folderDao.mailsOnce(trackId).any { it.isPaper && it.subject == p.subject && it.at == p.at }
            if (same) continue
            val newMail = p.copy(id = 0, folderId = trackId, place = FolderMail.IN, byPerson = true, foundAt = System.currentTimeMillis(), readAt = 0)
            val newMailId = folderDao.insertMail(newMail)
            val old = oldFiles[p.file]
            if (old != null) {
                val newFile = FolderFiles.duplicate(app, old, trackId, newMailId)
                if (newFile > 0L) folderDao.setPaper(newMailId, newFile)
            }
        }
        for (m in orderMails.filter { !it.isPaper }) {
            val present = folderDao.mailsOnce(trackId).any { it -> (m.messageId.isNotBlank() && it.messageId == m.messageId) || (m.account.isNotBlank() && m.uid != 0L && it.account == m.account && it.uid == m.uid) }
            if (present) continue
            folderDao.insertMail(m.copy(id = 0, folderId = trackId, place = FolderMail.IN, byPerson = true, fits = "yes", why = "", readAt = 0, foundAt = System.currentTimeMillis()))
        }
        FolderDesk.rest(app, trackId).join()
        ShopDesk.dao(app).setTrackId(orderId, trackId)
        return trackId
    }
}
