package app.caboose.folders

import android.content.Context
import app.caboose.mail.Full
import app.caboose.mail.MailPick
import app.caboose.shop.ReadMail
import app.caboose.shop.ShopDesk
import app.caboose.shop.ShopLook
import app.caboose.shop.ShopOrders
import app.caboose.shop.ShopPage
import app.caboose.shop.ShopReader
import kotlinx.coroutines.CancellationException

/** What the person picked from the mailbox and where it went, so that Undo takes back exactly that. [mails] are by their folder, [old] those that waited in it before. */
class MailsAdded(val picked: Int, val earlier: Int, val mails: Map<Long, List<Long>>, val old: Map<Long, List<FolderMail>>, val orders: List<Long>, val had: Int, val note: String = "") {
    val line: String get() {
        val orderLine = when (orders.size) { 0 -> ""; 1 -> "Added 1 order"; else -> "Added ${orders.size} orders" }
        val head = if (orderLine.isNotEmpty()) orderLine else if (picked == 0 && had > 0) "Already in this folder" else MailPick.added(picked)
        return head + (if (earlier > 0) " and $earlier earlier in the thread" else "") + if (note.isEmpty()) "" else ". $note"
    }
    val any get() = mails.values.any { it.isNotEmpty() } || old.isNotEmpty() || orders.isNotEmpty()
}

/** Puts mails that the person picked where they belong: into the folder, and in Your shopping into an order when they are one. */
object MailAdd {
    const val NOT_READ = "Your server did not answer, so no order was looked for."

    /** The mails go in one after the other. What is in already when one fails stays, and the error says so by the count that is shown. */
    suspend fun into(ctx: Context, id: Long, picked: List<Pair<String, Full>>, work: FolderWork = FolderDesk.work(ctx)): MailsAdded {
        val kind = FolderDesk.dao(ctx).one(id)?.kind; val shopping = ShopDesk.dao(ctx).page(id)?.role == ShopPage.SHOPPING
        val mails = HashMap<Long, MutableList<Long>>(); val old = HashMap<Long, MutableList<FolderMail>>(); var earlier = 0; var had = 0; var note = ""
        val ordered = HashSet<Full>(); val orders = ArrayList<Long>()
        if (shopping) {
            val before = ShopDesk.dao(ctx).ordersOnce(id).map { it.folderId }.toSet(); val seen = before.associateWith { o -> FolderDesk.dao(ctx).mailsOnce(o).map { it.id }.toSet() }
            val boxes = app.caboose.mail.MailHub.linkedAll(ctx).ifEmpty { work.accounts() }.associateBy { it.id }
            val reads = ArrayList<ReadMail>()
            try { for ((box, m) in picked) { val l = boxes[box] ?: continue; ShopReader.read(work, work.row(l, if (m.header.messageId.isBlank()) "inbox" else "all", m)) { s, u -> work.model().ask(s, u) }?.takeIf { !it.mail.failed && it.kind.isNotEmpty() && it.kind != "none" }?.let { reads += it } } }
            catch (e: CancellationException) { throw e } catch (e: Exception) { note = NOT_READ }
            if (reads.isNotEmpty()) ShopLook.applyReads(ctx, id, reads, System.currentTimeMillis())
            for (o in ShopDesk.dao(ctx).ordersOnce(id)) {
                val now = FolderDesk.dao(ctx).mailsOnce(o.folderId).filter { it.id !in seen[o.folderId].orEmpty() }; if (now.isEmpty()) continue
                val mine = picked.filter { (_, m) -> now.any { same(it, m) } }; if (mine.isEmpty()) continue
                ordered += mine.map { it.second }; if (o.folderId in before) mails.getOrPut(o.folderId) { ArrayList() } += now.map { it.id } else orders += o.folderId
            }
        }
        var put = 0
        for ((box, m) in picked) {
            if (m in ordered) continue
            val r = if (kind == Folder.BILLS) work.addBillMail(id, box, m) else work.addMail(id, box, m)
            when (r.status) {
                FolderWork.PutStatus.ALREADY -> { had++; continue }
                FolderWork.PutStatus.MOVED_FROM_WAITS -> r.oldMail?.let { old.getOrPut(id) { ArrayList() } += it }
                FolderWork.PutStatus.ADDED -> mails.getOrPut(id) { ArrayList() } += r.mail.id
            }
            put++; earlier += r.threadMails.size; mails.getOrPut(id) { ArrayList() } += r.threadMails.map { it.id }
        }
        return MailsAdded(put + ordered.size, earlier, mails, old, orders, had, note)
    }
    private fun same(f: FolderMail, m: Full) = if (m.header.messageId.isNotBlank()) f.messageId == m.header.messageId else f.uid == m.header.uid && f.at == m.header.dateMs

    suspend fun undo(ctx: Context, a: MailsAdded, work: FolderWork = FolderDesk.work(ctx)) {
        ShopOrders.removeForUndo(ctx, a.orders)
        for (f in a.mails.keys + a.old.keys) work.unadd(f, a.mails[f].orEmpty(), a.old[f].orEmpty(), emptyList())
    }
}
