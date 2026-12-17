package app.caboose.agent

import android.content.Context
import android.content.Intent
import app.caboose.data.AppDb
import app.caboose.data.Conversation
import app.caboose.data.Message
import app.caboose.data.ModelServer
import app.caboose.data.Prefs
import app.caboose.data.SavedSteps
import app.caboose.ui.ChatVm
import app.caboose.ui.GateReq
import app.caboose.ui.LiveTurn
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking

/** Debug builds only: seeds the self-help card and an app_change gate for screenshots (`seed_selfhelp`). */
object SelfHelpBuild {
    private const val FAULT = "seed-selfhelp-fault"
    private const val WELL = "seed-selfhelp-well"
    private const val CHANGE = "seed-selfhelp-change"
    private const val UNDO = "seed-selfhelp-undo"

    fun read(ctx: Context, intent: Intent, chat: ChatVm) {
        val mode = intent.getStringExtra("seed_selfhelp")?.trim()?.lowercase() ?: return
        if (mode !in setOf("fault", "well", "change", "undo")) return
        val theme = intent.getStringExtra("selfhelp_theme")?.trim()?.lowercase()
        var seeded = ""
        runBlocking(Dispatchers.IO) {
            val prefs = Prefs.get(ctx)
            prefs.update { it.copy(servers = listOf(ModelServer(ModelServer.FIRST, "", "Roundhouse", key = "k")), onboarded = true, theme = theme ?: it.theme) }
            val dao = AppDb.get(ctx).dao()
            listOf(FAULT, WELL, CHANGE, UNDO).forEach { id -> dao.deleteMessages(id); dao.deleteConversation(id) }
            val now = System.currentTimeMillis()
            val id = when (mode) { "fault" -> FAULT; "well" -> WELL; "change" -> CHANGE; else -> UNDO }
            seeded = id
            val title = when (mode) { "fault", "well" -> "Web search"; else -> "Use built-in search" }
            dao.upsert(Conversation(id, title, now - 60_000L, now))
            when (mode) {
                "fault" -> {
                    dao.insert(Message(conversationId = id, role = "user", content = "Why does search not work?", createdAt = now - 50_000L))
                    dao.insert(Message(conversationId = id, role = "assistant", content = "Kagi says your account has no credit left, so since 09:12 the built-in search has answered instead. Add credit on the Kagi website, or use the built-in search for now.", createdAt = now - 40_000L))
                    dao.insert(Message(conversationId = id, role = "system", content = SelfHelp.encodeState(faultState()), createdAt = now - 30_000L, kind = SelfHelp.KIND))
                }
                "well" -> {
                    dao.insert(Message(conversationId = id, role = "user", content = "Which search does Caboose use?", createdAt = now - 50_000L))
                    dao.insert(Message(conversationId = id, role = "assistant", content = "Kagi answers your web searches. The last search answered at 09:40.", createdAt = now - 40_000L))
                    dao.insert(Message(conversationId = id, role = "system", content = SelfHelp.encodeState(wellState()), createdAt = now - 30_000L, kind = SelfHelp.KIND))
                }
                "change" -> dao.insert(Message(conversationId = id, role = "user", content = "Yes, switch it back for now", createdAt = now - 50_000L))
                else -> {
                    dao.insert(Message(conversationId = id, role = "user", content = "Yes, switch it back for now", createdAt = now - 50_000L))
                    val step = ToolStep(id = "seed-change-done", name = "app.change", args = "{\"action\":\"use_builtin_search\"}", status = "done", result = "Built-in search in use. Kagi and its key stay saved.", decision = "once", risk = "local", ms = 120, undo = SelfHelp.encodeUndo(SelfHelpUndo("use_builtin_search", old = "kagi")))
                    dao.insert(Message(conversationId = id, role = "assistant", content = "The built-in search answers now.", createdAt = now - 40_000L, toolJson = SavedSteps.encode(listOf(step))))
                }
            }
        }
        chat.open(seeded)
        if (mode == "change") {
            val step = ToolStep(id = "seed-change", name = "app.change", args = "{\"action\":\"use_builtin_search\"}", status = "waiting", risk = "local")
            chat.turn.value.live.value = LiveTurn(
                steps = listOf(step),
                gate = GateReq(step, "Use the built-in search instead of Kagi?\nEvery web search, in chats, runs and research. Kagi and its key stay saved.", CompletableDeferred(), tool = SelfHelp.CHANGE_NAME),
            )
        }
    }

    private fun faultState() = SelfHelpState(
        part = "search", title = "Web search", subject = "Kagi", status = "Not working", tone = "red",
        why = "No credit left on your Kagi account since 09:12. The built-in search answered instead, 4 times.",
        rows = listOf("Chosen: Kagi. Key: saved on this phone."),
        lastFault = "today 09:12, Kagi could not be used: there is no credit left. The built-in search answered instead, 4 times since.",
        fixes = listOf(FixOpt("use_builtin_search", "", "Use the built-in search", asks = true)),
        screen = "search", screenTitle = "Web search", extraScreen = "Credit is added on the Kagi website.",
    )

    private fun wellState() = SelfHelpState(
        part = "search", title = "Web search", subject = "Kagi", status = "Working", tone = "green",
        why = "Last search 09:40.",
        rows = listOf("Chosen: Kagi. Key: saved on this phone.", "Last search: today 09:40, it answered."),
        fixes = emptyList(), screen = "search", screenTitle = "Web search",
    )
}
