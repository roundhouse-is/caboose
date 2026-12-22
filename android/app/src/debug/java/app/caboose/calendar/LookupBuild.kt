package app.caboose.calendar

import android.content.Context
import android.content.Intent
import app.caboose.agent.ToolEnv
import app.caboose.agent.ToolStep
import app.caboose.data.AppDb
import app.caboose.data.Conversation
import app.caboose.data.Message
import app.caboose.data.ModelServer
import app.caboose.data.Prefs
import app.caboose.data.SavedSteps
import app.caboose.folders.Folder
import app.caboose.folders.FolderEntry
import app.caboose.folders.Leg
import app.caboose.folders.Spot
import app.caboose.ui.ChatVm
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.time.LocalDate

/**
 * Debug builds only: an invented trip folder with a train tomorrow, and a chat answer made by the real lookup for the folder
 * (`seed_lookup=train`). Only the model's answer is fixed; the result comes from `calendar_read`.
 */
object LookupBuild {
    const val ID = "seed-lookup"
    private val modes = setOf("train")

    fun read(intent: Intent): String? = intent.getStringExtra("seed_lookup")?.trim()?.lowercase()?.takeIf { it in modes }

    /** Runs the real lookup and stores the chat; returns the chat id and what the lookup answered. */
    fun apply(ctx: Context, mode: String = "train", open: ChatVm? = null): Pair<String, String> = runBlocking(Dispatchers.IO) {
        require(mode in modes)
        val db = AppDb.get(ctx)
        val dao = db.dao(); val folders = db.folders()
        dao.deleteMessages(ID); dao.deleteConversation(ID)
        folders.allOnce().filter { it.name == "Trip to Kornmark" }.forEach { folders.drop(it.id) }
        val now = System.currentTimeMillis()
        val day = LocalDate.now().plusDays(1)
        val folderId = folders.insert(Folder(name = "Trip to Kornmark", kind = Folder.TRIP, state = Folder.KEPT, createdAt = now - 86_400_000L, checkedAt = now, seenAt = now, said = Folder.NONE))
        folders.insertEntries(listOf(FolderEntry(folderId = folderId, kind = Leg.KIND, words = "Train to Kornmark", value = "${day}T10:30",
            quote = "Train R 41 Selvhaven to Kornmark on $day at 10:30.", source = FolderEntry.MAIL, sourceId = 0, at = now,
            plan = Leg(type = Leg.TRAIN, number = "R 41", from = Spot("Selvhaven"), to = Spot("Kornmark"), end = "${day}T12:10").text)))
        val args = buildJsonObject { put("from", JsonPrimitive("tomorrow")); put("words", JsonPrimitive("train")) }
        val result = CalendarRead.run(args, ToolEnv(ctx, db, Prefs.get(ctx), {}, attended = false, chat = ID, userText = "when is my train tomorrow"))
        val step = ToolStep("seed-lookup-1", "calendar.read", args.toString(), "done", result.take(400), 420)
        dao.upsert(Conversation(ID, "When is my train", now - 60_000L, now))
        dao.insert(Message(conversationId = ID, role = "user", content = "when is my train tomorrow", createdAt = now - 50_000L))
        val answer = "Your train R 41 to Kornmark leaves tomorrow at 10:30. It comes from the folder Trip to Kornmark."
        dao.insert(Message(conversationId = ID, role = "assistant", content = answer, createdAt = now - 40_000L, toolJson = SavedSteps.encode(listOf(step))))
        Prefs.get(ctx).update { st ->
            val base = if (st.servers.isEmpty()) st.copy(servers = listOf(ModelServer(ModelServer.FIRST, "http://127.0.0.1:1/", "Roundhouse", key = "k"))) else st
            base.copy(onboarded = true, jobs = emptyMap())
        }
        open?.open(ID)
        ID to result
    }
}
