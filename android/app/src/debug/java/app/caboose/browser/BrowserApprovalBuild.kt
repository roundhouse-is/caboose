package app.caboose.browser

import android.content.Context
import app.caboose.data.AppDb
import app.caboose.data.Conversation
import app.caboose.data.Message
import app.caboose.data.ModelServer
import app.caboose.data.Prefs
import app.caboose.ui.ChatVm
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking

/** Debug builds only: seeds browser approval cards (`send` or `buy`) inside the browser panel for screenshots. */
object BrowserApprovalBuild {
    fun apply(ctx: Context, mode: String, theme: String?, chat: ChatVm) {
        val now = System.currentTimeMillis()
        var seeded = ""
        val task = runBlocking(Dispatchers.IO) {
            Prefs.get(ctx).update {
                it.copy(
                    servers = listOf(ModelServer(ModelServer.FIRST, "", "Roundhouse")),
                    onboarded = true,
                    theme = theme ?: it.theme,
                )
            }
            val dao = AppDb.get(ctx).dao()
            val id = "seed-browser-approval-$mode"
            dao.deleteMessages(id)
            dao.deleteConversation(id)
            seeded = id
            val isBuy = mode == "buy"
            dao.upsert(Conversation(id, if (isBuy) "Day pass checkout" else "Booking note", now - 60_000L, now))
            dao.insert(
                Message(
                    conversationId = id,
                    role = "user",
                    content = if (isBuy) "Buy the day pass on tickets.example" else "Send the booking note on rooms.example",
                    createdAt = now - 50_000L,
                ),
            )
            val card = if (isBuy) {
                ApprovalWords.card(
                    act = Act.Buy,
                    host = "tickets.example",
                    buttonLabel = "Place order",
                    form = true,
                    formText = "1 x Day pass, Line 4\nTotal 9.50 EUR\nPlace order",
                )
            } else {
                ApprovalWords.card(
                    act = Act.Send,
                    host = "rooms.example",
                    buttonLabel = "Send message",
                    form = true,
                    fields = listOf(FormField(label = "Note", value = "Table for two at 19:00", type = "text", name = "note")),
                )
            }
            BrowserTask(ctx.applicationContext, id, temporary = false, attended = true).apply {
                debugSeed(
                    BrowserUi(
                        mode = Mode.Waiting,
                        url = if (isBuy) "https://tickets.example/checkout" else "https://rooms.example/note",
                        title = if (isBuy) "Checkout" else "Booking note",
                        step = 2,
                        approval = card,
                    ),
                )
            }
        }
        Browser.debugSetTask(task)
        chat.open(seeded)
        Browser.show(task)
    }
}
