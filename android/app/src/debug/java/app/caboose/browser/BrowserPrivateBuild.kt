package app.caboose.browser

import android.content.Context
import app.caboose.agent.SearchSource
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
            } else if (mode == "recovered") {
                Browser.debugSetTask(null)
                dao.upsert(Conversation(id, "Harbour Noodle menu", now - 60_000L, now))
                dao.insert(Message(conversationId = id, role = "user", content = "Can you get the menu from Harbour Noodle?", createdAt = now - 50_000L))
                val sources = listOf(
                    SearchSource("Harbour Noodle menu", "https://harbour-noodle.example/menu", "2026-11-10", "Kagi"),
                    SearchSource("Pier Eats - Harbour Noodle", "https://pier-eats.example/harbour-noodle", "2026-10-04", "Kagi"),
                    SearchSource("Dock Guide", "https://dock-guide.example/noodles", "2026-09-18", "Kagi"),
                    SearchSource("City Noodles list", "https://city-noodles.example/harbour", "2026-08-22", "Kagi"),
                    SearchSource("Food Notes", "https://food-notes.example/harbour-noodle", "2026-07-03", "Kagi"),
                    SearchSource("Noodle Zone listing", "https://noodle-zone.example/menu", "2024-03-02", "Kagi"),
                )
                val failedCard = ReadPageCard(
                    url = "https://noodle-zone.example/menu",
                    host = "noodle-zone.example",
                    failed = true,
                    reason = "Could not read this page. The address was not found.",
                )
                val steps = listOf(
                    ToolStep(
                        id = "seed-search",
                        name = "web.search",
                        args = """{"query":"Harbour Noodle menu"}""",
                        status = "done",
                        result = "6 results",
                        ms = 420L,
                        sources = sources,
                    ),
                    ToolStep(
                        id = "seed-failed-read",
                        name = "web.fetch",
                        args = """{"url":"https://noodle-zone.example/menu"}""",
                        status = "failed",
                        result = "Error: HTTP 404",
                        ms = 280L,
                        readPage = failedCard,
                    ),
                )
                val menu = """
                    Here is the menu for Harbour Noodle:

                    **Starters**
                    - Sesame cucumber salad: 5.50 EUR
                    - Steamed vegetable dumplings (6): 7.90 EUR

                    **Noodles**
                    - Harbour broth noodles: 12.50 EUR
                    - Spicy peanut dan dan noodles: 13.50 EUR
                    - Mushroom miso ramen: 14.00 EUR

                    **Drinks**
                    - Jasmine iced tea: 3.80 EUR
                    - Ginger lemonade: 4.20 EUR
                """.trimIndent()
                dao.insert(
                    Message(
                        conversationId = id,
                        role = "assistant",
                        content = menu,
                        createdAt = now - 40_000L,
                        toolJson = SavedSteps.encode(steps),
                    ),
                )
            } else if (mode == "noanswer") {
                Browser.debugSetTask(null)
                dao.upsert(Conversation(id, "Harbour Noodle menu", now - 60_000L, now))
                dao.insert(Message(conversationId = id, role = "user", content = "Can you get the menu from Harbour Noodle?", createdAt = now - 50_000L))
                val failedCard = ReadPageCard(
                    url = "https://noodle-zone.example/menu",
                    host = "noodle-zone.example",
                    failed = true,
                    reason = "Could not read this page. The address was not found.",
                )
                val step = ToolStep(
                    id = "seed-noanswer-read",
                    name = "web.fetch",
                    args = """{"url":"https://noodle-zone.example/menu"}""",
                    status = "failed",
                    result = "Error: HTTP 404",
                    ms = 280L,
                    readPage = failedCard,
                )
                dao.insert(
                    Message(
                        conversationId = id,
                        role = "assistant",
                        content = "",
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
