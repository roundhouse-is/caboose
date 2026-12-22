package app.caboose.agent

import android.content.Context
import android.content.Intent
import app.caboose.data.AppDb
import app.caboose.data.Conversation
import app.caboose.data.JobPick
import app.caboose.data.Message
import app.caboose.data.ModelJob
import app.caboose.data.ModelServer
import app.caboose.data.Prefs
import app.caboose.net.RhModel
import app.caboose.net.SAME_SIGN_WORDS
import app.caboose.ui.ChatVm
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking

/** Debug builds only: seeds the Did not run row after two same-sign trips for screenshots (`seed_slash`). */
object SlashBuild {
    private const val ID = "seed-slash-row"

    fun read(ctx: Context, intent: Intent, chat: ChatVm) {
        val mode = intent.getStringExtra("seed_slash")?.trim()?.lowercase() ?: return
        if (mode != "row") return
        val theme = intent.getStringExtra("seed_slash_theme")?.trim()?.lowercase()
        runBlocking(Dispatchers.IO) {
            val server = Prefs.get(ctx).value.servers.firstOrNull()?.takeIf { s -> s.url.isNotBlank() } ?: ModelServer(ModelServer.FIRST, "http://127.0.0.1:1/", "Roundhouse", key = "k")
            val url = server.url.trimEnd('/')
            Catalog.put(ModelServer.FIRST, SavedList(listOf(RhModel("auto", "text", "auto", true, ctx = 128_000, pool = true), RhModel("small-9b", "text", "small-9b", false, ctx = 32_000)), url = url, at = System.currentTimeMillis()), keep = false)
            Prefs.get(ctx).update {
                it.copy(
                    servers = listOf(server.copy(id = ModelServer.FIRST, name = server.name.ifBlank { "Roundhouse" })),
                    jobs = mapOf(ModelJob.Chat to JobPick("", "auto")),
                    onboarded = true, restored = false, theme = theme ?: it.theme,
                )
            }
            val dao = AppDb.get(ctx).dao()
            dao.deleteMessages(ID); dao.deleteConversation(ID)
            val now = System.currentTimeMillis()
            dao.upsert(Conversation(ID, "Tea kettle", now - 60_000L, now))
            dao.insert(Message(conversationId = ID, role = "user", content = "Where is the kettle?", createdAt = now - 50_000L))
            dao.insert(Fault.row(ID, SAME_SIGN_WORDS, partial = false).copy(createdAt = now - 40_000L))
        }
        chat.open(ID)
    }
}
