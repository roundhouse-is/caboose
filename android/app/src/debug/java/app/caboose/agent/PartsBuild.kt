package app.caboose.agent

import android.content.Context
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

/** Debug builds only: invented jobs in parts for screenshots (`seed_parts`). */
object PartsBuild {
    private const val TASKS = """{"tasks":["Trains: from 15 to 17 January, two adults","Stay: four people, near the beach","Calendar: 15 to 17 January"]}"""
    private const val QUESTION = "Weekend at the coast?"

    fun apply(ctx: Context, mode: String, theme: String?, chat: ChatVm) {
        val now = System.currentTimeMillis()
        var seeded = ""
        runBlocking(Dispatchers.IO) {
            val prefs = Prefs.get(ctx)
            prefs.update { it.copy(servers = listOf(ModelServer(ModelServer.FIRST, "", "Roundhouse")), onboarded = true, theme = theme ?: it.theme) }
            val dao = AppDb.get(ctx).dao()
            val id = "seed-parts-$mode"
            dao.deleteMessages(id); dao.deleteConversation(id)
            seeded = id
            dao.upsert(Conversation(id, "Weekend at the sea", now - 60_000L, now))
            dao.insert(Message(conversationId = id, role = "user", content = QUESTION, createdAt = now - 50_000L))
            if (mode != "running") {
                val parts = listOf(
                    Part("Trains", Part.DONE, "Read 3 pages", "Direct trains on Friday 14:10 and back Sunday 16:25, 39 euros each way."),
                    Part("Stay", Part.DONE, "Read 4 pages", "Harbour House has a flat for four at 118 euros a night, 5 minutes from the beach."),
                    Part("Calendar", Part.DONE, "Read 3 days", "You are free from Friday to Sunday."),
                )
                val step = ToolStep(id = "seed-parts", name = "delegate", args = TASKS, status = "done", result = "", ms = 48_000L, parts = parts)
                val answer = "Yes, it works. You are free from Friday to Sunday.\n\n**Train:** Friday 14:10, back Sunday 16:25, 39 euros each way.\n\n**Stay:** Harbour House has a flat for four at 118 euros a night, 5 minutes from the beach."
                dao.insert(Message(conversationId = id, role = "assistant", content = answer, createdAt = now - 40_000L, toolJson = SavedSteps.encode(listOf(step))))
            }
        }
        chat.open(seeded)
        if (mode == "running") {
            val parts = listOf(
                Part("Trains", Part.WORKING, "Reading rail.example", key = "seed-parts-0"),
                Part("Stay", Part.WORKING, "Reading rooms.example", key = "seed-parts-1"),
                Part("Calendar", Part.DONE, "Read 3 days", "You are free from Friday to Sunday.", key = "seed-parts-2"),
            )
            val step = ToolStep(id = "seed-parts", name = "delegate", args = TASKS, status = "running", parts = parts)
            chat.turn.value.live.value = LiveTurn(text = "I will look at three things.", steps = listOf(step))
        }
    }
}
