package app.caboose.automation

import android.content.Context
import app.caboose.agent.ToolStep
import app.caboose.data.AppDb
import app.caboose.data.Conversation
import app.caboose.data.Message
import app.caboose.data.ModelServer
import app.caboose.data.Prefs
import app.caboose.data.SavedSteps
import app.caboose.ui.ChatVm
import app.caboose.ui.LiveTurn
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking

/** Debug full-flavor only: seeds direct-route and fallback trace cards for screenshots (`seed_screen_route`). */
object ScreenRouteBuild {
    fun apply(ctx: Context, mode: String, theme: String?, chat: ChatVm) {
        val now = System.currentTimeMillis()
        var seeded = ""
        val question = "Show Harbour Bakery, 12 Harbour Road in Maps"
        runBlocking(Dispatchers.IO) {
            Prefs.get(ctx).update { it.copy(servers = listOf(ModelServer(ModelServer.FIRST, "", "Roundhouse")), onboarded = true, theme = theme ?: it.theme) }
            val dao = AppDb.get(ctx).dao()
            val id = "seed-screen-route-$mode"
            dao.deleteMessages(id); dao.deleteConversation(id)
            seeded = id
            dao.upsert(Conversation(id, "Harbour Bakery route", now - 60_000L, now))
            dao.insert(Message(conversationId = id, role = "user", content = question, createdAt = now - 50_000L))
            if (mode == "direct") {
                val step = ToolStep(
                    id = "seed-route-direct",
                    name = ScreenTool.NAME,
                    args = """{"action":"open","app":"Maps","route":"maps","target":"12 Harbour Road"}""",
                    status = "done",
                    result = "Opened Maps at 12 Harbour Road (direct route).",
                    ms = 180L,
                )
                dao.insert(
                    Message(
                        conversationId = id,
                        role = "assistant",
                        content = "Opened 12 Harbour Road in Maps.",
                        createdAt = now - 40_000L,
                        toolJson = SavedSteps.encode(listOf(step)),
                    ),
                )
            }
        }
        chat.open(seeded)
        val engine = ScreenHub.engine(ctx)
        if (mode == "direct") {
            engine.debugSeed(
                ScreenUi(
                    mode = ScreenMode.Done,
                    app = "Maps",
                    step = 1,
                    route = ScreenRoute(RouteKind.Direct, "Opened Maps at 12 Harbour Road"),
                    trace = listOf(ScreenStep("Direct route", "Opened Maps at 12 Harbour Road", "done", 180L)),
                    startedAt = now,
                    chat = seeded,
                ),
            )
        } else {
            engine.debugSeed(
                ScreenUi(
                    mode = ScreenMode.Running,
                    app = "Maps",
                    step = 3,
                    route = ScreenRoute(RouteKind.Fallback, "Used the screen. No direct route resolved."),
                    trace = listOf(
                        ScreenStep("No app opens this directly", "", "done", 90L),
                        ScreenStep("Used the screen", "Open Maps", "done", 850L),
                        ScreenStep("Tap", "Search here", "running", 0L),
                    ),
                    startedAt = now,
                    chat = seeded,
                ),
            )
            chat.turn.value.live.value = LiveTurn(
                text = "Opening Maps on screen.",
                steps = listOf(
                    ToolStep(
                        id = "seed-route-fallback",
                        name = ScreenTool.NAME,
                        args = """{"action":"open","app":"Maps","route":"maps","target":"12 Harbour Road"}""",
                        status = "running",
                        result = "No direct route resolved. Used the screen: opened Maps.",
                    ),
                ),
            )
        }
    }
}
