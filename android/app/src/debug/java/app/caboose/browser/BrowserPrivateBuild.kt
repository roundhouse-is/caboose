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
    const val TRAIN_TITLE = "Train to Lower Wenvale"
    const val TRAIN_ASK = "When is the next train from Ashcombe to Lower Wenvale, and will it be dry when I get there?"
    const val TRAIN_ANSWER = "The next train leaves Ashcombe at **14:52** from platform 2 and reaches Lower Wenvale at **15:31**. " +
        "Light showers are likely until about 15:00, then it should stay dry through the afternoon."

    /** A search with Brave and two pages read for the answer. Invented sites. */
    fun trainSteps(): List<ToolStep> {
        val timetable = "https://railnorth.example/line-4/ashcombe-lower-wenvale"
        val forecast = "https://valeweather.example/lower-wenvale/hourly"
        val sources = listOf(
            SearchSource("Line 4 timetable: Ashcombe to Lower Wenvale", timetable, "2026-12-19", "Brave"),
            SearchSource("Lower Wenvale hourly forecast", forecast, "2026-12-21", "Brave"),
            SearchSource("Ashcombe station: platforms and step-free access", "https://railnorth.example/stations/ashcombe", "2026-12-02", "Brave"),
            SearchSource("Wenvale valley weather this week", "https://dalesforecast.example/wenvale", "2026-12-20", "Brave"),
            SearchSource("Line 4 engineering works", "https://railnorth.example/line-4/works", "2026-12-18", "Brave"),
            SearchSource("Lower Wenvale visitor guide", "https://wenvale-guide.example/visit", "2026-11-14", "Brave"),
        )
        fun read(id: String, url: String, title: String, words: Int) = ToolStep(
            id = id,
            name = "web.fetch",
            args = """{"url":"$url"}""",
            status = "done",
            result = title,
            ms = 610L,
            readPage = ReadPageCard(url = url, host = ReadPageCard.hostOf(url), title = title, words = words),
        )
        return listOf(
            ToolStep(id = "seed-search", name = "web.search", args = """{"query":"next train Ashcombe to Lower Wenvale"}""", status = "done", result = "6 results", ms = 420L, sources = sources),
            read("seed-read-timetable", timetable, "Line 4 timetable: Ashcombe to Lower Wenvale", 1240),
            read("seed-read-forecast", forecast, "Lower Wenvale hourly forecast", 860),
        )
    }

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
                dao.upsert(Conversation(id, TRAIN_TITLE, now - 60_000L, now))
                dao.insert(Message(conversationId = id, role = "user", content = TRAIN_ASK, createdAt = now - 50_000L))
                dao.insert(
                    Message(
                        conversationId = id,
                        role = "assistant",
                        content = TRAIN_ANSWER,
                        createdAt = now - 40_000L,
                        toolJson = SavedSteps.encode(trainSteps()),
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
