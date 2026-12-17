package app.caboose.documents

import android.content.Context
import androidx.room.withTransaction
import app.caboose.agent.ResearchJob
import app.caboose.agent.ResearchReport
import app.caboose.agent.ResearchRun
import app.caboose.agent.shorten
import app.caboose.data.AppDb
import app.caboose.data.DocVersion
import app.caboose.data.Document
import app.caboose.data.DocumentDao
import app.caboose.data.Message
import app.caboose.ui.Block
import app.caboose.ui.parseBlocks
import kotlin.math.abs

/** Research reports are documents. The chat has the first paragraph and the card. */
object Reports {
    private val MARK = Regex("\\s?\\[\\d{1,3}]")
    private const val NEAR_MS = 60_000L

    suspend fun store(dao: DocumentDao, chat: String, text: String, now: Long): DocCard {
        val name = ResearchReport.titleOf(text) ?: DocCall.titleOf(text) ?: "Report"
        val rawAbout = if ("\nRESEARCH · " in text) lead(text) else MARK.replace(text, "")
        val about = DocCall.about(rawAbout).ifBlank { shorten(lead(text), 90) }
        val id = dao.insert(Document(conversationId = chat, name = name, about = about, kind = DocKind.MARKDOWN, createdAt = now, updatedAt = now))
        dao.insert(DocVersion(documentId = id, number = 1, text = text.take(DocWrite.MAX_CHARS), createdAt = now))
        return DocCard(id, name, about)
    }

    /** What stands in the chat in the place of a report. The numbers of its sources mean nothing there. */
    fun lead(text: String): String {
        val blocks = parseBlocks(text)
        val verdict = blocks.firstNotNullOfOrNull { b ->
            (b as? Block.Quote)?.text?.lines()?.dropWhile { l -> l.startsWith("**Clear") || l.startsWith("**Partly") || l.startsWith("**Open") }
                ?.joinToString(" ")?.takeIf { !b.text.startsWith("**Light report:") }?.let { shorten(MARK.replace(it, "").trim(), 600) }?.ifBlank { null }
        }
        if (verdict != null) return verdict
        return blocks.firstNotNullOfOrNull { b ->
            (b as? Block.Para)?.text?.takeUnless { it.startsWith("RESEARCH · ") }
                ?.let { shorten(MARK.replace(it, "").trim(), 600) }?.ifBlank { null }
        } ?: "The report is ready."
    }

    /** A whole report in a message, as the app wrote them before they were documents. */
    fun isReport(m: Message) = m.role == "assistant" && m.kind == "text" && m.content.startsWith("# ") && "\n## Sources\n" in m.content

    /** The reports among the [messages] of one chat, which stand behind the card of their research. */
    fun old(messages: List<Message>): List<Message> {
        val runs = messages.filter { it.kind == ResearchJob.KIND }.mapNotNull { m -> ResearchJob.decode(m.content)?.takeIf { it.status == ResearchRun.DONE }?.let { m.id to it } }
        return messages.filter { m -> isReport(m) && runs.any { (id, j) -> id < m.id && abs(j.endedAt - m.createdAt) < NEAR_MS } }
    }
    /** The document of [m], if it is an old report that has one. They have the same time, so the message stays as it was. */
    fun of(m: Message, docs: List<Document>): Document? = if (!isReport(m)) null else docs.firstOrNull { it.createdAt == m.createdAt }

    /** Gives each old report a document. One that has it already is passed over. */
    suspend fun adopt(db: AppDb) {
        for (chat in db.dao().chatsWith(ResearchJob.KIND)) for (m in old(db.dao().messagesOnce(chat))) db.withTransaction {
            if (of(m, db.documents().of(chat)) == null) store(db.documents(), chat, m.content, m.createdAt)
        }
    }
    /** Once after the update: a document that the person deleted later does not come back. */
    suspend fun adoptOnce(ctx: Context) {
        val sp = ctx.getSharedPreferences("tidy", Context.MODE_PRIVATE)
        if (sp.getBoolean("reports", false)) return
        adopt(AppDb.get(ctx)); sp.edit().putBoolean("reports", true).apply()
    }
}
