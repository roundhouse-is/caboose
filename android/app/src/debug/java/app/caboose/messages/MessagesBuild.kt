package app.caboose.messages

import android.content.Context
import app.caboose.data.AppDb
import app.caboose.data.Conversation
import app.caboose.data.Message
import app.caboose.data.Prefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import java.util.UUID

/** Debug builds only: seeds invented kept chats and a requested draft for screenshots (`seed_messages`). */
object MessagesBuild {
    @Volatile var fakeSummary: SummaryResult? = null

    fun seed(ctx: Context, mode: String, theme: String?): String? = runBlocking(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val prefs = Prefs.get(ctx)
        prefs.update { s ->
            val base = if (s.servers.isEmpty()) s.at("http://127.0.0.1:1/", "k") else s
            base.copy(onboarded = true, theme = theme ?: base.theme)
        }
        fakeSummary = null
        val fam = Contact("fam", "Family", convId = "g1", apps = setOf(MsgApp.WhatsApp), group = true, style = "short and warm")
        val sam = Contact("sam", "Sam", convId = "w1", apps = setOf(MsgApp.WhatsApp))
        val ana = Contact("ana", "Ana", convId = "w2", apps = setOf(MsgApp.WhatsApp))
        val school = Contact("school", "School parents", convId = "g2", apps = setOf(MsgApp.WhatsApp), group = true)
        when (mode) {
            "chats" -> {
                var d = ChatData()
                val famLines = listOf(
                    NoteLine("Mum", false, now - 7_200_000, "Who brings the cake on Sunday?"),
                    NoteLine("Leo", false, now - 5_400_000, "Not me, I bring chairs"),
                    NoteLine("Nora", false, now - 3_600_000, "Sunday lunch at Mum's at 13:00."),
                )
                d = ChatKeep.record(d, fam, MsgApp.WhatsApp, "g2" .let { "g1" }, true, famLines, 3, now)
                d = ChatKeep.record(d, sam, MsgApp.WhatsApp, "w1", false, listOf(NoteLine("Sam", false, now - 2_400_000, "7 at the pub?"), NoteLine("Sam", false, now - 2_100_000, "Ok, see you then?")), 2, now)
                d = ChatKeep.record(d, ana, MsgApp.WhatsApp, "w2", false, listOf(NoteLine("Ana", false, now - 2 * 86_400_000, "Thanks!")), 0, now)
                d = d.copy(chats = d.chats.map { if (it.convId == "g1") it.copy(lastReadAt = now - 8_000_000) else if (it.convId == "w1") it.copy(lastReadAt = now - 2_500_000) else if (it.convId == "w2") it.copy(lastReadAt = now - 3_600_000) else it })
                data(ctx, d)
                contacts(ctx, listOf(fam, sam, ana, school))
                null
            }
            "summary" -> {
                var d = ChatData()
                val lines = (1..23).map { i -> NoteLine(if (i % 4 == 0) "Mum" else if (i % 3 == 0) "Leo" else "Nora", false, now - 5_000_000 + i * 120_000L, "Message $i about Sunday lunch and the cake.") }
                d = ChatKeep.record(d, fam, MsgApp.WhatsApp, "g1", true, lines, 26, now)
                d = ChatKeep.addGap(d, fam.id, MsgApp.WhatsApp, "g1", Gap(MsgApp.WhatsApp, "g1", GapKind.Listening, from = now - 6 * 3_600_000L, to = now - 2 * 3_600_000L, at = now - 2 * 3_600_000L), now)
                d = d.copy(chats = d.chats.map { it.copy(lastReadAt = now - 6 * 3_600_000L) })
                data(ctx, d)
                contacts(ctx, listOf(fam))
                fakeSummary = SummaryResult(true, listOf(
                    "Sunday lunch at Mum's at 13:00.",
                    "Leo brings chairs; nobody has the cake yet.",
                    "Nora's train arrives 11:40 and she asks for a lift.",
                ))
                null
            }
            "nothing" -> {
                var d = ChatData()
                d = ChatKeep.record(d, school, MsgApp.WhatsApp, "g2", true, listOf(NoteLine("Teacher", false, now - 3 * 86_400_000, "Trip moved to Friday.")), 0, now)
                d = d.copy(chats = d.chats.map { it.copy(lastReadAt = now - 86_400_000) })
                data(ctx, d); contacts(ctx, listOf(school)); null
            }
            "draft" -> {
                var d = ChatData()
                d = ChatKeep.record(d, sam, MsgApp.WhatsApp, "w1", false, listOf(
                    NoteLine("Sam", false, now - 2_400_000, "Friday still on? 7 at the pub?"),
                    NoteLine("", true, now - 1_800_000, "Yes but maybe later"),
                    NoteLine("Sam", false, now - 600_000, "Ok, see you then?"),
                ), 0, now)
                val draft = "Let's say 8 instead of 7. See you Friday!"
                d = ChatKeep.addDraft(d, RequestedDraft("seed-dr", sam.id, sam.name, MsgApp.WhatsApp, "w1", false, draft, now, "seed-msg-draft-chat"), now)
                data(ctx, d); contacts(ctx, listOf(sam))
                val db = AppDb.get(ctx); val dao = db.dao(); val chatId = "seed-msg-draft-chat"
                dao.deleteMessages(chatId); dao.deleteConversation(chatId)
                dao.upsert(Conversation(chatId, "Reply to Sam", now - 900_000, now))
                dao.insert(Message(conversationId = chatId, role = "user", content = "Draft a reply to Sam saying 8 not 7.", createdAt = now - 800_000))
                val note = MessageDraftNote("seed-dr", sam.id, sam.name, MsgApp.WhatsApp, "w1", false, draft, now)
                dao.insert(Message(conversationId = chatId, role = "system", content = note.encode(), createdAt = now - 700_000, kind = MessageDraftNote.KIND))
                chatId
            }
            else -> null
        }
    }

    private fun data(ctx: Context, d: ChatData) { ChatStore.get(ctx).update({ d }, System.currentTimeMillis()) }
    private fun contacts(ctx: Context, c: List<Contact>) { MsgStore.get(ctx).update { it.copy(on = true, consented = true, contacts = c) } }
}
