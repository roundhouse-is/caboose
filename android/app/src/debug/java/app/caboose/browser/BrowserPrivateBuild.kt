package app.caboose.browser

import android.content.Context
import app.caboose.agent.ToolStep
import app.caboose.data.AppDb
import app.caboose.data.Conversation
import app.caboose.data.Message
import app.caboose.data.ModelServer
import app.caboose.data.Prefs
import app.caboose.data.SavedSteps
import app.caboose.ui.ChatVm
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking

/** Debug builds only: seeds read-card and private-browser-task states for screenshots (`seed_browser_private`). */
object BrowserPrivateBuild {
    fun apply(ctx: Context, mode: String, theme: String?, chat: ChatVm) {
        val now = System.currentTimeMillis()
        var seeded = ""
        runBlocking(Dispatchers.IO) {
            Prefs.get(ctx).update {
                it.copy(
                    servers = listOf(ModelServer(ModelServer.FIRST, "", "Roundhouse")),
                    onboarded = true,
                    theme = theme ?: it.theme,
                )
            }
            val dao = AppDb.get(ctx).dao()
            val id = "seed-browser-private-$mode"
            dao.deleteMessages(id)
            dao.deleteConversation(id)
            seeded = id
            if (mode == "read") {
                Browser.debugSetTask(null)
                dao.upsert(Conversation(id, "Line 4 fares", now - 60_000L, now))
                dao.insert(Message(conversationId = id, role = "user", content = "Check the Line 4 fares on example.org", createdAt = now - 50_000L))
                val card = ReadPageCard(
                    url = "https://example.org/line-4/fares",
                    host = "example.org",
                    title = "Departures and fares, Line 4",
                    words = 2310,
                    excerpt = "Day pass is 9.50. Evening pass is 6.00.\nTrains run every 15 minutes from Harbour Gate.",
                    privateTask = false,
                )
                val step = ToolStep(
                    id = "seed-read-card",
                    name = "browser.open",
                    args = """{"url":"https://example.org/line-4/fares"}""",
                    status = "done",
                    result = QuietRead.READ + "Departures and fares, Line 4",
                    ms = 420L,
                    readPage = card,
                )
                dao.insert(
                    Message(
                        conversationId = id,
                        role = "assistant",
                        content = "Day pass is 9.50, and an evening pass is 6.00.",
                        createdAt = now - 40_000L,
                        toolJson = SavedSteps.encode(listOf(step)),
                    ),
                )
            } else {
                dao.upsert(Conversation(id, "Private room search", now - 60_000L, now))
                dao.insert(Message(conversationId = id, role = "user", content = "Search rooms.example privately without my sign-ins", createdAt = now - 50_000L))
                val task = BrowserTask(ctx.applicationContext, id, temporary = false, attended = true, lane = null, privateTask = true)
                task.debugSeed(
                    BrowserUi(
                        mode = Mode.Running,
                        url = "https://rooms.example/search",
                        title = "Rooms",
                        step = 2,
                        trace = listOf(
                            TraceStep("Open", "rooms.example", "done"),
                            TraceStep("Read page", "rooms.example", "running"),
                        ),
                        drawn = true,
                        privateTask = true,
                    ),
                )
                Browser.debugSetTask(task)
            }
        }
        chat.open(seeded)
    }
}
