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
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/**
 * What the person picked from the mailbox and where it went, so that Undo takes back exactly that. [mails] are by their folder, [old] those that waited
 * in it before, and [gone] those that waited in Your shopping until they became an order.
 */
class MailsAdded(val picked: Int, val earlier: Int, val mails: Map<Long, List<Long>>, val old: Map<Long, List<FolderMail>>, val orders: List<Long>, val had: Int, val note: String = "", val gone: List<FolderMail> = emptyList()) {
    val line: String get() {
        val orderLine = when (orders.size) { 0 -> ""; 1 -> "Added 1 order"; else -> "Added ${orders.size} orders" }
        val head = if (orderLine.isNotEmpty()) orderLine else if (picked == 0 && had > 0) "Already in this folder" else MailPick.added(picked)
        return head + (if (earlier > 0) " and $earlier earlier in the thread" else "") + if (note.isEmpty()) "" else ". $note"
    }
    val any get() = mails.values.any { it.isNotEmpty() } || old.isNotEmpty() || orders.isNotEmpty()
    /** The person stopped it before the first one was in. */
    val nothing get() = !any && had == 0
}

/** Puts mails that the person picked where they belong: into the folder, and in Your shopping into an order when they are one. */
object MailAdd {
    const val NOT_READ = "Your server did not answer, so no order was looked for."

    /** The mails that are in the orders of Your shopping, the folder [id]. */
    suspend fun inOrders(ctx: Context, id: Long): List<FolderMail> = ShopDesk.dao(ctx).ordersOnce(id).flatMap { FolderDesk.dao(ctx).mailsOnce(it.folderId) }.filter { !it.isPaper && it.place == FolderMail.IN }

    /**
     * The mails go in one after the other, until [alive] says that the person stopped it. What is in already then, or when one fails, stays, and the
     * result says so.
     */
    suspend fun into(ctx: Context, id: Long, picked: List<Pair<String, Full>>, work: FolderWork = FolderDesk.work(ctx), alive: () -> Boolean = { true }): MailsAdded {
        val dao = FolderDesk.dao(ctx); val kind = dao.one(id)?.kind; val shopping = ShopDesk.dao(ctx).page(id)?.role == ShopPage.SHOPPING
        val mails = HashMap<Long, MutableList<Long>>(); val old = HashMap<Long, MutableList<FolderMail>>(); var earlier = 0; var had = 0; var note = ""
        val ordered = HashSet<Full>(); val orders = ArrayList<Long>(); var gone = emptyList<FolderMail>(); var fresh = emptyList<FolderMail>()
        // One that is in Your shopping or in one of its orders is there, so the server is not asked about it.
        val there = if (shopping) inOrders(ctx, id) + dao.mailsOnce(id).filter { !it.isPaper && it.place == FolderMail.IN } else emptyList()
        val todo = picked.filter { (_, m) -> there.none { same(it, m) } }.also { had = picked.size - it.size }
        if (shopping && todo.isNotEmpty()) {
            val waited = dao.mailsOnce(id)
            val before = ShopDesk.dao(ctx).ordersOnce(id).map { it.folderId }.toSet(); val seen = before.associateWith { o -> dao.mailsOnce(o).map { it.id }.toSet() }
            val boxes = app.caboose.mail.MailHub.linkedAll(ctx).ifEmpty { work.accounts() }.associateBy { it.id }
            val reads = ArrayList<ReadMail>()
            try { for ((box, m) in todo) { if (!alive()) break; val l = boxes[box] ?: continue; ShopReader.read(work, work.row(l, if (m.header.messageId.isBlank()) "inbox" else "all", m)) { s, u -> work.model().ask(s, u) }?.takeIf { !it.mail.failed && it.kind.isNotEmpty() && it.kind != "none" }?.let { reads += it } } }
            catch (e: CancellationException) { throw e } catch (e: Exception) { note = NOT_READ }
            if (!alive()) return MailsAdded(0, 0, emptyMap(), emptyMap(), emptyList(), had)
            if (reads.isNotEmpty()) ShopLook.applyReads(ctx, id, reads, System.currentTimeMillis())
            for (o in ShopDesk.dao(ctx).ordersOnce(id)) {
                val now = dao.mailsOnce(o.folderId).filter { it.id !in seen[o.folderId].orEmpty() }; if (now.isEmpty()) continue
                val mine = todo.filter { (_, m) -> now.any { same(it, m) } }; if (mine.isEmpty()) continue
                ordered += mine.map { it.second }; if (o.folderId in before) mails.getOrPut(o.folderId) { ArrayList() } += now.map { it.id } else orders += o.folderId
            }
            gone = waited.filter { w -> !w.isPaper && w.place == FolderMail.WAITS && ordered.any { same(w, it) } }; if (gone.isNotEmpty()) dao.dropMails(gone.map { it.id })
            // An order without a number is kept to be asked about. The person has said that it belongs here.
            val ids = waited.mapTo(HashSet()) { it.id }; fresh = dao.mailsOnce(id).filter { w -> w.id !in ids && w.place == FolderMail.WAITS && todo.any { same(w, it.second) } }
        }
        var put = 0; val rest = todo.filter { it.second !in ordered }
        for ((i, p) in rest.withIndex()) {
            if (!alive()) break
            val (box, m) = p
            val r = try { if (kind == Folder.BILLS) work.addBillMail(id, box, m) else work.addMail(id, box, m) } catch (e: CancellationException) { throw e } catch (e: Exception) {
                if (put + ordered.size == 0) { drop(ctx, fresh); throw e }; note = listOf(note, MailPick.left(rest.size - i)).filter { it.isNotEmpty() }.joinToString(" "); break
            }
            when (r.status) {
                FolderWork.PutStatus.ALREADY -> { had++; continue }
                FolderWork.PutStatus.MOVED_FROM_WAITS -> r.oldMail?.let { o -> if (fresh.any { it.id == o.id }) mails.getOrPut(id) { ArrayList() } += o.id else old.getOrPut(id) { ArrayList() } += o }
                FolderWork.PutStatus.ADDED -> mails.getOrPut(id) { ArrayList() } += r.mail.id
            }
            put++; earlier += r.threadMails.size; mails.getOrPut(id) { ArrayList() } += r.threadMails.map { it.id }
        }
        drop(ctx, fresh)
        return MailsAdded(put + ordered.size, earlier, mails, old, orders, had, note, gone)
    }
    /** What waited only because of the look for orders, and was not put in after all. */
    private suspend fun drop(ctx: Context, fresh: List<FolderMail>) { if (fresh.isEmpty()) return; val ids = fresh.map { it.id }.toSet(); val dao = FolderDesk.dao(ctx)
        dao.dropMails(dao.mailsOnce(fresh[0].folderId).filter { it.id in ids && it.place == FolderMail.WAITS }.map { it.id }) }
    private fun same(f: FolderMail, m: Full) = if (m.header.messageId.isNotBlank()) f.messageId == m.header.messageId else f.uid == m.header.uid && f.at == m.header.dateMs

    /** The folder [id] reads what is new in it, and Your bills looks for the bill at once and says what came of it. It goes on when the page is left. */
    suspend fun follow(ctx: Context, id: Long, a: MailsAdded) = withContext(NonCancellable) {
        if (FolderDesk.dao(ctx).one(id)?.kind == Folder.BILLS) { val ids = came(id, a); FolderDesk.word(ctx, id) { FolderCare(it).tell(id) { t -> t.copy(added = ids) } }; FolderDesk.look(ctx, id, now = true) } else FolderDesk.word(ctx, id) { }
    }
    /** The mails of [a] in the folder [id] itself. */
    fun came(id: Long, a: MailsAdded): List<Long> = a.mails[id].orEmpty() + a.old[id].orEmpty().map { it.id }

    suspend fun undo(ctx: Context, a: MailsAdded, work: FolderWork = FolderDesk.work(ctx)) {
        ShopOrders.removeForUndo(ctx, a.orders)
        for (f in a.mails.keys + a.old.keys) work.unadd(f, a.mails[f].orEmpty(), a.old[f].orEmpty(), emptyList())
        if (a.gone.isNotEmpty()) FolderDesk.dao(ctx).insertMails(a.gone)
    }
}
