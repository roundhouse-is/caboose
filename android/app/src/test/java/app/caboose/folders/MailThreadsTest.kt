package app.caboose.folders

import app.caboose.mail.MailBody
import app.caboose.mail.MailText
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.time.OffsetDateTime

/** The cases of mail-threads.json, which the iPhone reads too. */
class MailThreadsTest {
    private val doc = Json.parseToJsonElement(javaClass.getResource("/mail-threads.json")!!.readText()).jsonObject
    private fun JsonObject.s(k: String) = this[k]?.jsonPrimitive?.contentOrNull.orEmpty()
    private fun JsonObject.b(k: String) = this[k]?.jsonPrimitive?.booleanOrNull ?: false
    private fun JsonObject.n(k: String) = this[k]!!.jsonPrimitive.long
    private fun JsonObject.l(k: String) = this[k]!!.jsonArray.map { it.jsonObject }
    private fun JsonObject.o(k: String) = this[k]!!.jsonObject
    private fun ms(s: String) = OffsetDateTime.parse(s).toInstant().toEpochMilli()

    private fun mail(c: JsonObject) = FolderMail(id = c.n("id"), account = "a", box = "INBOX", uid = c.n("id"), messageId = c.s("messageId"), refs = c.s("refs"), sender = c.s("from"), senderName = c.s("name"),
        subject = c.s("subject"), at = ms(c.s("date")), text = c.s("text"), own = c.b("own"), auto = c.b("auto"), place = FolderMail.IN)

    @Test fun subjectsLoseTheirMarks() = doc.l("subjects").forEach { assertEquals(it.s("in"), it.s("out"), Conversations.subject(it.s("in"))) }

    @Test fun mailsBecomeConversations() {
        val t = doc.o("threads"); val mails = t.l("mails").map(::mail)
        // In any order the same.
        for (order in listOf(mails, mails.reversed(), mails.shuffled(java.util.Random(7)))) {
            val got = Conversations.of(order)
            assertEquals(t.l("expect").map { e -> e["ids"]!!.jsonArray.map { it.jsonPrimitive.long }.sorted() }, got.map { g -> g.mails.map { it.id }.sorted() })
            t.l("expect").zip(got).forEach { (e, g) ->
                assertEquals(e.s("subject"), g.subject); assertEquals(e.n("people").toInt(), g.people.size); assertEquals(e.n("auto").toInt(), g.auto); assertEquals(e.n("latest"), g.latest.id)
            }
        }
    }

    @Test fun anAutomaticReplyIsKnownByItsHeaders() {
        assertTrue(Conversations.auto { if (it == "auto-submitted") "auto-replied" else "" })
        assertTrue(Conversations.auto { if (it == "x-autoreply") "yes" else "" })
        assertFalse(Conversations.auto { if (it == "auto-submitted") "no" else "" })
        assertFalse(Conversations.auto { "" })
    }

    @Test fun quotedHistoryIsSetApart() = doc.l("quotes").forEach { c ->
        val got = MailBody.split(c.s("text"), c["earlier"]!!.jsonArray.map { it.jsonPrimitive.content })
        assertEquals(c.s("about"), c.s("own"), got.own); assertEquals(c.s("about"), c.b("quoted"), got.quoted.isNotEmpty())
    }

    @Test fun wrappedLinesAreJoined() = doc.l("reflow").forEach { assertEquals(it.s("about"), it.s("out"), MailBody.reflow(it.s("in"))) }

    @Test fun flowedTextIsJoined() = doc.l("flowed").forEach { assertEquals(it.s("about"), it.s("out"), MailBody.flowed(it.s("in"), it.b("delsp"))) }

    @Test fun aBlockquoteBecomesQuotedLines() {
        val t = MailText.htmlToText("<div>Thursday works.</div><div>On Monday Sam wrote:</div><blockquote>Could we collect it?<br>Kind regards</blockquote>")
        assertEquals("Thursday works.\n\nOn Monday Sam wrote:\n\n> Could we collect it?\n> Kind regards", t)
        assertEquals("Thursday works.", MailBody.split(t).own)
    }

    @Test fun theSamePaperShowsOnce() {
        val p = doc.o("papers")
        val files = p.l("files").map { FolderFile(id = it.n("id"), folderId = 1, mailId = 0, name = it.s("name"), mime = it.s("mime"), size = it.n("size")) }
        val rows = p.l("papers").map { FolderMail(id = it.n("id"), folderId = 1, account = "", box = FolderPapers.BOX, uid = 0, sender = "", subject = it.s("name"), at = ms(it.s("date")), text = "", place = FolderMail.IN, paper = FolderMail.ATTACHED, part = it.n("part"), file = it.n("file")) }
        val got = FolderPapers.groups(rows, files)
        assertEquals(p.l("expect").map { e -> e["rows"]!!.jsonArray.map { it.jsonPrimitive.long } to e.n("mails").toInt() }, got.map { g -> g.rows.map { it.id } to g.mails })
    }

    @Test fun namesThatSaySomething() = doc.l("names").forEach { assertEquals(it.s("name"), it.b("named"), FolderPapers.named(it.s("name"))) }

    @Test fun howFarBack() = doc.l("spans").forEach { assertEquals(it.s("line"), LocalDate.parse(it.s("since")), FolderSpan.of(it.s("line"), LocalDate.parse(it.s("today")))) }
    /** An own reply that its conversation put inside stays, though it names no case number; one outside the conversation does not. */
    @Test fun ownRepliesInAConversationStay() {
        fun mail(id: String, refs: String) = FolderMail(folderId = 1, account = "a", box = "INBOX", uid = 1, sender = "mara@post.example", senderName = "", subject = "Re: Screen", at = 0, text = "Thank you.", own = true, messageId = id, refs = refs)
        val kept = FolderMail(folderId = 1, account = "a", box = "INBOX", uid = 2, sender = "help@kestrel.example", senderName = "", subject = "Screen", at = 0, text = "", messageId = "<k1@kestrel.example>", fits = "yes", number = "KL-1", place = FolderMail.IN, byPerson = true)
        val key = FolderKey.of(listOf(kept)); val reply = mail("<m1@post.example>", "<k1@kestrel.example>"); val other = mail("<m2@post.example>", "")
        val placed = FolderFit.settle(listOf(kept, reply, other), key)
        assertEquals(listOf(false, true), placed.drop(1).map { FolderFit.stray(it, key) })
    }
}
