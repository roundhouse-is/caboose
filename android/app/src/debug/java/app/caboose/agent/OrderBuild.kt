package app.caboose.agent

import android.content.Context
import app.caboose.data.AppDb
import app.caboose.data.Conversation
import app.caboose.data.Message
import app.caboose.data.ModelServer
import app.caboose.data.Prefs
import app.caboose.folders.Folder
import app.caboose.folders.FolderDesk
import app.caboose.folders.FolderMail
import app.caboose.mail.OrderMail
import app.caboose.ui.ChatVm
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking

/** Debug builds only: an invented order answer for screenshots (`seed_order`), with no folder attached. */
object OrderBuild {
    const val QUESTION = "What's the latest update on my Fjellbrook order 2048?"

    fun apply(ctx: Context, mode: String, theme: String?, chat: ChatVm) {
        if (mode != "order") return
        val now = System.currentTimeMillis()
        val text = "Hello,\nOrder number: 2048\nStatus: Shipped\nDelivery address:\nA. Example\n12 Harbour Road\nDPD tracking number: 01234567890123\n"
        val facts = OrderMail.block(text).lines().drop(1)
        val answer = facts.joinToString("\n") +
            "\nDPD tracking: [tracking.dpd.de](https://tracking.dpd.de/status/en_US/parcel/01234567890123)\nShop: [shop.example](https://shop.example/orders/2048/track)"
        val id = "seed-order"
        runBlocking(Dispatchers.IO) {
            val prefs = Prefs.get(ctx)
            prefs.update { it.copy(servers = listOf(ModelServer(ModelServer.FIRST, "", "Roundhouse")), onboarded = true, theme = theme ?: it.theme) }
            val dao = AppDb.get(ctx).dao()
            dao.deleteMessages(id); dao.deleteConversation(id)
            val folders = FolderDesk.dao(ctx)
            folders.allOnce().filter { it.name == "Harrowmere trip" }.forEach { folders.drop(it.id) }
            val trip = folders.insert(Folder(name = "Harrowmere trip", state = Folder.KEPT, createdAt = now, checkedAt = now))
            folders.insertMail(FolderMail(folderId = trip, account = "1", box = "all", uid = 1, sender = "hotel@harrowmere.example", senderName = "Hotel", subject = "Harrowmere stay", at = now,
                text = "Your room in Harrowmere is booked.", place = FolderMail.IN))
            dao.upsert(Conversation(id, "Order 2048", now - 60_000L, now))
            dao.insert(Message(conversationId = id, role = "user", content = QUESTION, createdAt = now - 50_000L))
            dao.insert(Message(conversationId = id, role = "assistant", content = answer, createdAt = now - 40_000L))
        }
        chat.open(id)
    }
}
