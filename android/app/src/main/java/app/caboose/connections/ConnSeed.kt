package app.caboose.connections

import android.content.Context
import app.caboose.agent.Catalog
import app.caboose.agent.ListState
import app.caboose.agent.SavedList
import app.caboose.agent.SearchHub
import app.caboose.agent.SearchKind
import app.caboose.agent.ToolStep
import app.caboose.agent.WebSearch
import app.caboose.data.AppDb
import app.caboose.data.Conversation
import app.caboose.data.McpServer
import app.caboose.data.Message
import app.caboose.data.ModelServer
import app.caboose.data.Prefs
import app.caboose.data.SavedSteps
import app.caboose.data.SearchLogin
import app.caboose.mail.AccountKind
import app.caboose.mail.MailAccount
import app.caboose.mail.MailHub
import app.caboose.mail.MailState
import app.caboose.mem.MemHub
import app.caboose.mem.MemStatus
import app.caboose.net.McpAuth
import app.caboose.net.McpState
import app.caboose.net.NeedsSignInException
import app.caboose.net.RhModel
import app.caboose.suggestions.SuggestionLedger
import app.caboose.ui.ChatVm
import app.caboose.ui.GatewayLink
import app.caboose.ui.Link
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** Debug-only fixtures for visual inspection and screenshots of Connections states. */
object ConnSeed {
    suspend fun apply(ctx: Context, kind: String, chat: ChatVm) {
        val prefs = Prefs.get(ctx)
        val db = AppDb.get(ctx)
        val dao = db.dao()
        val mails = MailHub.accounts(ctx)
        val auth = McpAuth.get(ctx)

        withContext(Dispatchers.IO) {
            if (kind == "empty" || kind == "fresh") {
                prefs.update {
                    it.copy(
                        servers = listOf(ModelServer(ModelServer.FIRST, "http://127.0.0.1:1/", "Roundhouse", key = "k")),
                        onboarded = true,
                        memOn = false,
                        memUrl = "",
                        memKey = "",
                        memSpaceName = "",
                        searchBy = "",
                        searchLogins = emptyMap(),
                        suggestionsOn = true,
                        suggestionLedger = SuggestionLedger(),
                    )
                }
                Catalog.put(
                    ModelServer.FIRST,
                    SavedList((1..42).map { i -> RhModel("model-$i", "text", "model-$i", alias = false, tools = true) }, state = ListState.Full),
                    keep = false,
                )
                GatewayLink.set(ModelServer.FIRST, Link.Ok, "42 models")
                SearchHub.reset()
                mails.all.toList().forEach { mails.remove(it.id) }
                dao.servers().first().forEach { dao.deleteServer(it.id) }
                return@withContext
            }

            if (kind == "demo" || kind == "settings") {
                prefs.update {
                    it.copy(
                        servers = listOf(ModelServer(ModelServer.FIRST, "http://127.0.0.1:1/", "Roundhouse", key = "k")),
                        onboarded = true,
                        memOn = true,
                        memUrl = "https://mem.example.com",
                        memKey = "bad-key",
                        memSpaceName = "Work",
                        searchBy = SearchKind.Kagi.id,
                        searchLogins = mapOf(SearchKind.Kagi.id to SearchLogin(key = "kagi-key")),
                    )
                }
                Catalog.put(
                    ModelServer.FIRST,
                    SavedList((1..42).map { i -> RhModel("model-$i", "text", "model-$i", alias = false, tools = true) }, state = ListState.Full),
                    keep = false,
                )
                GatewayLink.set(ModelServer.FIRST, Link.Ok, "42 models")
                SearchHub.record(SearchStatusKind.Ok)
                MemHub.seedStatus(MemStatus.KeyRefused)

                mails.all.toList().forEach { mails.remove(it.id) }
                val mail1 = mails.save(
                    MailAccount(
                        kind = AccountKind.imap_password,
                        address = "alex@example.com",
                        imapHost = "imap.example.com",
                        smtpHost = "smtp.example.com",
                        secret = "pass",
                        provider = "Fastmail",
                    ),
                    target = "",
                    now = System.currentTimeMillis(),
                )
                mail1.setState(MailState.Connected, System.currentTimeMillis())

                dao.servers().first().forEach { dao.deleteServer(it.id) }
                val s1 = McpServer(name = "alphaXiv", url = "https://api.alphaxiv.org/mcp/v1", enabled = true)
                val s2 = McpServer(name = "Readwise", url = "https://mcp2.readwise.io/mcp", enabled = true)
                val s3 = McpServer(name = "My notes", url = "https://notes.example.org/mcp", enabled = false)
                dao.insert(s1); dao.insert(s2); dao.insert(s3)
                auth.report(s1.url, null)
                auth.report(s2.url, NeedsSignInException())
                return@withContext
            }
        }

        if (kind == "offer") {
            val chatId = "seed-conn-offer"
            withContext(Dispatchers.IO) {
                prefs.update {
                    it.copy(
                        servers = listOf(ModelServer(ModelServer.FIRST, "http://127.0.0.1:1/", "Roundhouse", key = "k")),
                        onboarded = true,
                        searchBy = "",
                        suggestionsOn = true,
                        suggestionLedger = SuggestionLedger(),
                    )
                }
                Catalog.put(
                    ModelServer.FIRST,
                    SavedList(listOf(RhModel("auto", "text", "auto", alias = true, tools = true)), state = ListState.Full),
                    keep = false,
                )
                GatewayLink.set(ModelServer.FIRST, Link.Ok, "1 model")
                dao.deleteMessages(chatId)
                dao.deleteConversation(chatId)
                val now = System.currentTimeMillis()
                dao.upsert(Conversation(id = chatId, title = "Leeds timetable", createdAt = now - 60_000L, updatedAt = now))
                dao.insert(Message(conversationId = chatId, role = "user", content = "What changed in the Leeds timetable this week?", createdAt = now - 50_000L))
                val steps = listOf(
                    ToolStep(
                        id = "s1",
                        name = "web.search",
                        args = "{\"query\":\"Leeds timetable changes this week\"}",
                        status = "done",
                        result = WebSearch.WIKIPEDIA_ONLY + " No exact matches.",
                    ),
                )
                dao.insert(
                    Message(
                        conversationId = chatId,
                        role = "assistant",
                        content = "Wikipedia has a page on the line, but nothing on this week's change. The operator's own page would say it.",
                        createdAt = now - 40_000L,
                        toolJson = SavedSteps.encode(steps),
                    ),
                )
            }
            chat.open(chatId)
        }
    }
}
