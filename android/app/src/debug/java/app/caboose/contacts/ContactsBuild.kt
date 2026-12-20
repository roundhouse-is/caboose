package app.caboose.contacts

import android.content.Context
import android.content.Intent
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

/** Debug builds only: seeds invented contacts tool states for screenshots (`seed_contacts=ask|answer|refused`). */
object ContactsBuild {
    private const val ASK = "seed-contacts-ask"
    private const val ANSWER = "seed-contacts-answer"
    private const val REFUSED = "seed-contacts-refused"

    fun prep(ctx: Context, intent: Intent): String? {
        val mode = intent.getStringExtra("seed_contacts")?.trim()?.lowercase()?.takeIf { it in setOf("ask", "answer", "refused") } ?: return null
        val theme = intent.getStringExtra("seed_contacts_theme")?.trim()?.lowercase()?.takeIf { it.isNotBlank() }
        Prefs.get(ctx).update { st ->
            val base = if (st.servers.isEmpty()) st.copy(servers = listOf(ModelServer(ModelServer.FIRST, "", "Roundhouse", key = "k"))) else st
            base.copy(onboarded = true, theme = theme ?: st.theme)
        }
        return mode
    }

    fun read(ctx: Context, intent: Intent, chat: ChatVm): String? {
        val mode = intent.getStringExtra("seed_contacts")?.trim()?.lowercase() ?: return null
        if (mode !in setOf("ask", "answer", "refused")) return null
        val theme = intent.getStringExtra("seed_contacts_theme")?.trim()?.lowercase()
        val id = when (mode) {
            "ask" -> ASK
            "answer" -> ANSWER
            else -> REFUSED
        }
        runBlocking(Dispatchers.IO) {
            val prefs = Prefs.get(ctx)
            prefs.update {
                val base = if (it.servers.isEmpty()) it.copy(servers = listOf(ModelServer(ModelServer.FIRST, "", "Roundhouse", key = "k"))) else it
                base.copy(onboarded = true, theme = theme ?: it.theme)
            }
            val dao = AppDb.get(ctx).dao()
            listOf(ASK, ANSWER, REFUSED).forEach { old -> dao.deleteMessages(old); dao.deleteConversation(old) }
            val now = System.currentTimeMillis()
            when (mode) {
                "ask" -> {
                    dao.upsert(Conversation(ASK, "Mom's birthday", now - 60_000L, now))
                    dao.insert(Message(conversationId = ASK, role = "user", content = "When is mom's birthday?", createdAt = now - 50_000L))
                }
                "answer" -> {
                    dao.upsert(Conversation(ANSWER, "Mom's birthday", now - 60_000L, now))
                    dao.insert(Message(conversationId = ANSWER, role = "user", content = "When is mom's birthday?", createdAt = now - 50_000L))
                    val result = "Found 1 contact for \"mom\":\n- Clara Lind (nickname: Mom)\n  Relations: mother\n  Birthday: 12 April 1962\n  Phone: +49 170 5550101 (mobile)\n${ContactsRead.DATA}"
                    val step = ToolStep(id = "seed-contacts-1", name = ContactsRead.LABEL, args = "{\"query\":\"mom\"}", status = "done", result = result, risk = "read", ms = 42)
                    dao.insert(Message(conversationId = ANSWER, role = "assistant", content = "Your mom's birthday is 12 April 1962.", createdAt = now - 40_000L, toolJson = SavedSteps.encode(listOf(step))))
                }
                "refused" -> {
                    dao.upsert(Conversation(REFUSED, "Mom's birthday", now - 60_000L, now))
                    dao.insert(Message(conversationId = REFUSED, role = "user", content = "Can you check my contacts for mom's birthday?", createdAt = now - 50_000L))
                    val step = ToolStep(id = "seed-contacts-2", name = ContactsRead.LABEL, args = "{\"query\":\"mom\"}", status = "failed", result = ContactsAccess.MISSING, risk = "read", ms = 18)
                    dao.insert(Message(conversationId = REFUSED, role = "assistant", content = "I could not check your contacts because access is off.", createdAt = now - 40_000L, toolJson = SavedSteps.encode(listOf(step))))
                }
            }
        }
        chat.open(id)
        return id
    }

    fun ask(ctx: Context) { ContactsAccess.show(ctx) }
}
