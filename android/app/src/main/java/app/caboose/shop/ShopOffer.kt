package app.caboose.shop

import android.content.Context
import app.caboose.agent.ContextEngine
import app.caboose.data.AppDb
import app.caboose.data.ModelJob
import app.caboose.data.Prefs
import app.caboose.folders.Folder
import app.caboose.folders.FolderDesk
import app.caboose.folders.FolderFit
import app.caboose.folders.FolderMail
import app.caboose.folders.FolderOffer
import app.caboose.mail.Mime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** The line under a chat answer that read an order mail: keep it in Your shopping, or open the kept order. */
object ShopOffer {
    enum class State { OFFER, KEPT }
    data class Line(
        val answer: Long, val mail: String, val state: State, val orderId: Long = 0, val shop: String = "", val domain: String = "",
        val number: String = "", val item: String = "", val mails: List<FolderMail> = emptyList(), val fresh: Boolean = false,
    )
    val lines = MutableStateFlow<Map<String, Line>>(emptyMap())
    private fun kv(ctx: Context) = ctx.getSharedPreferences("shop_offer", Context.MODE_PRIVATE)

    fun think(ctx: Context, db: AppDb, chat: String) {
        val app = ctx.applicationContext
        ContextEngine.scope.launch(Dispatchers.IO) {
            try { look(app, db, chat) } catch (_: Exception) { }
        }
    }

    private suspend fun look(ctx: Context, db: AppDb, chat: String) {
        if (!Prefs.get(ctx).value.of(ModelJob.Chat).ready) return
        if (kv(ctx).getBoolean("no:$chat", false)) return
        val l = db.dao().messagesOnce(chat); val at = l.indexOfLast { it.role == "user" }; if (at < 0) return
        val turn = l[at].id; val answer = l.drop(at + 1).lastOrNull { it.role == "assistant" && it.kind == "text" } ?: return
        val seen = FolderOffer.seen(db.turns().of(chat)).filter { turn in it.turns && it.opened }
        if (seen.isEmpty()) return
        val work = FolderDesk.work(ctx)
        val rows = work.rows(seen.take(12).map { it.id })
        val newest = rows.mapNotNull { (id, m) -> seen.firstOrNull { it.id == id }?.takeIf { it.opened }?.let { m to it } }.maxByOrNull { it.first.at }?.first ?: return
        val model = work.model()
        val r = runCatching { ShopReader.read(work, newest) { s, u -> model.ask(s, u) } }.getOrNull() ?: return
        if (r.kind.isEmpty() || r.kind == "none" || r.number.isBlank()) return
        val domain = Mime.domain(newest.sender).lowercase()
        val existing = ShopDesk.dao(ctx).allOrderPagesOnce().firstOrNull { it.number == r.number && (it.shop.equals(domain, true) || it.shop.isBlank()) }
        val same = rows.values.distinctBy { FolderFit.same(it) }.filter { Mime.domain(it.sender).equals(domain, true) && (FolderFit.has(it, r.number) || it.id == newest.id) }.sortedBy { it.at }
        val mailKey = rows.entries.firstOrNull { it.value.id == newest.id }?.key.orEmpty()
        val line = if (existing != null) Line(answer.id, mailKey, State.KEPT, orderId = existing.folderId, shop = ShopReader.shopName(newest), domain = domain, number = r.number, item = r.item)
        else Line(answer.id, mailKey, State.OFFER, shop = ShopReader.shopName(newest), domain = domain, number = r.number, item = r.item, mails = same)
        lines.update { it + (chat to line) }
    }

    fun keep(ctx: Context, chat: String, line: Line) {
        val app = ctx.applicationContext
        ContextEngine.scope.launch(Dispatchers.IO) {
            try {
                val shopping = ShopOrders.ensureShopping(app)
                val mails = line.mails
                val id = if (mails.isNotEmpty()) ShopOrders.create(app, shopping, line.shop, line.domain, line.number, mails, itemName = line.item) else 0L
                if (id > 0) lines.update { it + (chat to line.copy(state = State.KEPT, orderId = id, fresh = true)) }
            } catch (_: Exception) { }
        }
    }

    fun undo(ctx: Context, chat: String, line: Line) {
        val app = ctx.applicationContext
        ContextEngine.scope.launch(Dispatchers.IO) {
            runCatching { if (line.orderId > 0) FolderDesk.dao(app).setState(line.orderId, Folder.REMOVED) }
            lines.update { it + (chat to line.copy(state = State.OFFER, orderId = 0, fresh = false)) }
        }
    }

    fun no(ctx: Context, chat: String) {
        kv(ctx).edit().putBoolean("no:$chat", true).apply()
        lines.update { it - chat }
    }
}
