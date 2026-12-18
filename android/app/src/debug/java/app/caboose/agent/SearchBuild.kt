package app.caboose.agent

import android.content.Context
import app.caboose.data.AppDb
import app.caboose.data.Conversation
import app.caboose.data.Message
import app.caboose.data.ModelServer
import app.caboose.data.Prefs
import app.caboose.data.SavedSteps
import app.caboose.data.SearchLogin
import app.caboose.data.SearchRest
import app.caboose.net.KagiAuth
import app.caboose.net.KagiController
import app.caboose.net.KagiSession
import app.caboose.net.KagiSignIn
import app.caboose.net.KagiSpike
import app.caboose.net.KagiSpikeReport
import app.caboose.net.KagiSpikeRow
import app.caboose.net.SpikeRowState
import app.caboose.ui.ChatVm
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Debug builds only: invented web search states for screenshots (`seed_search`). */
object SearchBuild {
    const val CHAT = "seed-search-source"

    fun apply(ctx: Context, mode: String, theme: String?, chat: ChatVm) {
        val now = System.currentTimeMillis()
        val prefs = Prefs.get(ctx)
        fun clock(ms: Long) = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(ms))
        runBlocking(Dispatchers.IO) {
            val dao = AppDb.get(ctx).dao()
            when (mode) {
                "free", "key", "none" -> prefs.update { s ->
                    val base = s.copy(servers = listOf(ModelServer(ModelServer.FIRST, "http://127.0.0.1:1/", "Roundhouse", key = "k")), onboarded = true, theme = theme ?: s.theme)
                    val until = (now / 60000 + 20) * 60000
                    when (mode) {
                        "key" -> base.copy(searchBy = SearchKind.Brave.id, searchLogins = mapOf(SearchKind.Brave.id to SearchLogin(key = "invented-brave-key")), searchOff = emptySet(), searchFreeFallback = true,
                            searchRests = mapOf(SearchKind.Tavily.id to SearchRest(until, "too_many")), searchLast = mapOf(SearchKind.Brave.id to now - 120_000L, SearchKind.Parallel.id to now - 120_000L))
                        "none" -> base.copy(searchBy = "", searchLogins = emptyMap(), searchOff = emptySet(), searchLast = emptyMap(),
                            searchRests = SearchTable.freeOrder.associate { it.id to SearchRest(until, "too_many") })
                        else -> base.copy(searchBy = "", searchLogins = emptyMap(), searchOff = emptySet(),
                            searchRests = mapOf(SearchKind.Tavily.id to SearchRest(until, "too_many")), searchLast = mapOf(SearchKind.Parallel.id to now - 120_000L))
                    }
                }.also {
                    if (mode == "none") {
                        val until = (now / 60000 + 20) * 60000
                        SearchHub.fault(SearchProblem("No web search answers right now", "Parallel, Tavily, Firecrawl, Exa and DuckDuckGo took too many searches and rest until ${clock(until)}. Wikipedia had nothing on it. Pages can still be opened by their address.", "Try again now", "all_resting"))
                        SearchHub.record(app.caboose.connections.SearchStatusKind.Failed)
                    } else {
                        SearchHub.reset()
                        SearchHub.record(app.caboose.connections.SearchStatusKind.Ok)
                    }
                }
                "service" -> {
                    prefs.update { s -> s.copy(servers = listOf(ModelServer(ModelServer.FIRST, "http://127.0.0.1:1/", "Roundhouse", key = "k")), onboarded = true, theme = theme ?: s.theme,
                        searchBy = "", searchLogins = emptyMap(), searchOff = emptySet(), searchRests = emptyMap(), searchLast = emptyMap()) }
                    SearchHub.reset()
                }
                "kagi_before" -> {
                    prefs.update { s -> s.copy(servers = listOf(ModelServer(ModelServer.FIRST, "http://127.0.0.1:1/", "Roundhouse", key = "k")), onboarded = true, theme = theme ?: s.theme,
                        searchBy = "", searchLogins = emptyMap(), searchOff = emptySet(), searchRests = emptyMap(), searchLast = emptyMap()) }
                    KagiSignIn.controller(ctx).seedDebug(null, KagiController.Status.Idle)
                    KagiSpike.reset()
                    SearchHub.reset()
                }
                "kagi_signed_in" -> {
                    prefs.update { s -> s.copy(servers = listOf(ModelServer(ModelServer.FIRST, "http://127.0.0.1:1/", "Roundhouse", key = "k")), onboarded = true, theme = theme ?: s.theme,
                        searchBy = SearchKind.Kagi.id, searchLogins = emptyMap(), searchOff = emptySet(), searchFreeFallback = true, searchRests = emptyMap(), searchLast = mapOf(SearchKind.Kagi.id to now - 120_000L)) }
                    KagiSignIn.controller(ctx).seedDebug(
                        KagiSession(
                            mcpUrl = KagiAuth.DEFAULT_MCP_URL,
                            resource = KagiAuth.DEFAULT_MCP_URL,
                            issuer = KagiAuth.DEFAULT_ISSUER,
                            tokenEndpoint = "${KagiAuth.DEFAULT_ISSUER}/oauth/v2/token",
                            accessToken = "seeded-token",
                            refreshToken = "seeded-refresh",
                            expiresAt = now + 3600_000L,
                        ),
                        KagiController.Status.SignedIn,
                    )
                    SearchHub.reset()
                    SearchHub.record(app.caboose.connections.SearchStatusKind.Ok)
                }
                "kagi_family" -> {
                    prefs.update { s -> s.copy(servers = listOf(ModelServer(ModelServer.FIRST, "http://127.0.0.1:1/", "Roundhouse", key = "k")), onboarded = true, theme = theme ?: s.theme,
                        searchBy = "", searchLogins = emptyMap(), searchOff = emptySet(), searchRests = emptyMap(), searchLast = emptyMap()) }
                    KagiSignIn.controller(ctx).seedDebug(null, KagiController.Status.FamilyMember)
                    SearchHub.reset()
                }
                "kagi_spike" -> {
                    prefs.update { s -> s.copy(servers = listOf(ModelServer(ModelServer.FIRST, "http://127.0.0.1:1/", "Roundhouse", key = "k")), onboarded = true, theme = theme ?: s.theme,
                        searchBy = SearchKind.Kagi.id, searchLogins = emptyMap(), searchOff = emptySet(), searchRests = emptyMap(), searchLast = emptyMap()) }
                    KagiSignIn.controller(ctx).seedDebug(
                        KagiSession(
                            mcpUrl = KagiAuth.DEFAULT_MCP_URL,
                            resource = KagiAuth.DEFAULT_MCP_URL,
                            issuer = KagiAuth.DEFAULT_ISSUER,
                            tokenEndpoint = "${KagiAuth.DEFAULT_ISSUER}/oauth/v2/token",
                            accessToken = "seeded-token",
                            refreshToken = "seeded-refresh",
                            expiresAt = now + 3600_000L,
                        ),
                        KagiController.Status.Idle,
                    )
                    KagiSpike.seed(listOf(
                        KagiSpikeRow(KagiSpikeReport.LOOPBACK, "Loopback redirect completes after sign-in", "Fallback: device code at account.kagi.com/device", SpikeRowState.Passed, 200, "loopback_ok"),
                        KagiSpikeRow(KagiSpikeReport.REST_TOKEN, "OAuth token on kagi.com/api/v1/search", "Fallback: search through kagi_search_fetch on MCP", SpikeRowState.Fallback, 401, "mcp_only"),
                        KagiSpikeRow(KagiSpikeReport.MCP_SEARCH, "MCP search answer and billing fields", "Fallback: show about 1.2 cents and plan count", SpikeRowState.Passed, 200, "hits=6"),
                        KagiSpikeRow(KagiSpikeReport.ERROR_SHAPE, "Family/Team or no-card response shape", "Fallback: words covering both cases", SpikeRowState.Pending),
                        KagiSpikeRow(KagiSpikeReport.REFUSED_KEY_INIT, "Refused key at MCP initialize vs tools/list", "Fallback: one billed search check", SpikeRowState.Passed, 401, "refused_at_initialize"),
                    ))
                    SearchHub.reset()
                }
                "source" -> {
                    prefs.update { s -> s.copy(servers = listOf(ModelServer(ModelServer.FIRST, "http://127.0.0.1:1/", "Roundhouse", key = "k")), onboarded = true, theme = theme ?: s.theme, searchBy = "", searchLogins = emptyMap(), searchRests = emptyMap(), searchLast = mapOf(SearchKind.Parallel.id to now - 120_000L)) }
                    SearchHub.reset(); SearchHub.record(app.caboose.connections.SearchStatusKind.Ok)
                    dao.deleteMessages(CHAT); dao.deleteConversation(CHAT)
                    dao.upsert(Conversation(CHAT, "Ferry to Example Island", now - 60_000L, now))
                    dao.insert(Message(conversationId = CHAT, role = "user", content = "When does the ferry leave on Sunday?", createdAt = now - 50_000L))
                    val steps = listOf(ToolStep(
                        id = "seed-search-step", name = "web.search", args = "{\"query\":\"ferry Sunday timetable\"}", status = "done", result = "1. Winter timetable", ms = 420,
                        sources = listOf(
                            SearchSource("Winter timetable", "https://ferry.example.com/times", "2026-12-02", "Parallel"),
                            SearchSource("Getting to the island", "https://visit.example.org/travel", "", "Parallel"),
                            SearchSource("Sunday service changes", "https://news.example.net/sunday", "2026-11-28", "Parallel"),
                        ),
                    ))
                    dao.insert(Message(conversationId = CHAT, role = "assistant", content = "On Sundays the ferry leaves at 9:15 and 16:40 from the north pier. Tickets are sold on board.", createdAt = now - 40_000L, toolJson = SavedSteps.encode(steps)))
                }
            }
        }
        if (mode == "source") chat.open(CHAT)
    }
}
