package app.caboose.folders

import app.caboose.mail.*
import app.caboose.net.RhException
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

/** The reply to a step from a mail: its draft, its check, the recipient rules and what sending it does. */
class FolderReplyTest {
    private val zone = ZoneId.of("Europe/Berlin")
    private val own = "me@post.example"; private val sender = "hr@northwind-jobs.example"
    private fun ms(s: String) = Instant.parse(s).toEpochMilli()

    private inner class Setup(var args: String = "") {
        val dao = FakeFolders(); var time = ms("2026-12-18T12:00:00+01:00"); val asked = ArrayList<Pair<String, String>>()
        val box = object : MailBackend {
            override val own = "me@post.example"
            override fun list(folder: String, criteria: String, limit: Int): List<Full> = if ("onboarding@mail.example" in criteria) listOf(Full(Header(7, "hr@northwind-jobs.example", "Northwind", "Onboarding in Hamburg or hardware in Munich", 0, "<onboarding@mail.example>"), "me@post.example", Parsed(emptyMap(), "", emptyList(), emptyList()))) else emptyList()
            override fun get(folder: String, uid: Long): Full? = null
            override fun file(folder: String, uid: Long, to: java.io.File, alive: () -> Unit, pick: (List<MailFile>) -> MailFile) = throw UnsupportedOperationException()
            override fun saveDraft(raw: ByteArray) {}
            override fun send(to: List<String>, raw: ByteArray) = throw UnsupportedOperationException()
            override fun replies(messageId: String): List<Header> = emptyList()
        }
        fun work(linked: List<Linked> = listOf(Linked("1", own, MailStore(MapKv()), null) { box }), answer: (String, String) -> String = { s, _ -> asked += s to ""; args }) =
            FolderWork(dao, { linked }, { FolderModel(8_000, answer) }, { time }, zone, "English")
    }

    private suspend fun seed(dao: FakeFolders, text: String = "Can you let us know by Saturday 19 December whether you are joining us in Hamburg for the onboarding session or whether we should send your hardware package to your address in Munich? Please tell us so we can send it in time.",
                             failed: Boolean = false, byPerson: Boolean = true, withReply: Boolean = true): Pair<Long, Long> {
        val id = dao.insert(Folder(name = "New job", state = Folder.KEPT, createdAt = ms("2026-12-16T08:00:00Z"), checkedAt = 1))
        val m = FolderMail(folderId = id, account = "1", box = "all", uid = 7, messageId = "<onboarding@mail.example>", sender = sender, senderName = "Northwind",
            subject = "Onboarding in Hamburg or hardware in Munich", at = ms("2026-12-18T09:00:00Z"), text = text, place = FolderMail.IN, readAt = 1, failed = failed, byPerson = byPerson)
        val mid = dao.insertMail(m)
        val opts = listOf(ReplyOption("Join in Hamburg", "joining us in Hamburg for the onboarding session"), ReplyOption("Send the hardware to Munich", "send your hardware package to your address in Munich"))
        val e = FolderEntry(folderId = id, kind = "step", label = "answer", words = "Let them know about onboarding or hardware", who = "person", due = "2026-12-19",
            quote = "Can you let us know by Saturday 19 December whether you are joining us in Hamburg for the onboarding session or whether we should send your hardware package to your address in Munich?",
            sourceId = mid, source = FolderEntry.MAIL, at = m.at, reply = withReply, options = FolderReply.encode(opts))
        val eid = dao.insertEntries(listOf(e)).single()
        return id to eid
    }

    @Test fun aDraftIsKeptUntilTheChoiceChangesAndAskedTwiceWhenItDoesNotAgree() = runBlocking {
        val s = Setup("Thank you. I will join the onboarding in Hamburg on Saturday 19 December. Kind regards")
        val (id, eid) = seed(s.dao); val work = s.work(); val care = FolderCare(work)
        val state = FolderState(s.dao.mailsOnce(id), s.dao.entriesOnce(id), zone)
        val opt = FolderReply.options(s.dao.entriesOnce(id).single()).first()
        val d = care.replyDraft(id, eid, opt, "")
        assertEquals("the sender only", sender, d.to); assertEquals("Re: Onboarding in Hamburg or hardware in Munich", d.subject)
        assertEquals("one question, after the mails and the choice", 1, s.asked.size)
        assertTrue(s.asked[0].first == FolderReply.ASK)
        assertEquals("kept until the choice changes", d, care.replyDraft(id, eid, opt, "")); assertEquals(1, s.asked.size)
        s.args = "I will join you in Hamburg. Kind regards"
        val other = care.replyDraft(id, eid, opt, "I come on Sunday"); assertEquals(2, s.asked.size); assertEquals("I will join you in Hamburg. Kind regards", other.body)
        val wrong = Setup("I will bring 99.00 EUR and see you on 5 January at https://elsewhere.example.")
        val (wid, weid) = seed(wrong.dao); val wwork = wrong.work(); val wcare = FolderCare(wwork)
        try { wcare.replyDraft(wid, weid, null, ""); fail("a draft that agrees with nothing is refused") }
        catch (e: RhException) { assertEquals("Your server wrote nothing that agrees with this mail. Write it yourself or try again.", e.message) }
        assertEquals("asked once more", 2, wrong.asked.size)
        val stateAfter = FolderState(s.dao.mailsOnce(id), s.dao.entriesOnce(id), zone)
        assertTrue(FolderReply.canReply(state, stateAfter.timeline.first { it.id == eid }))
    }

    @Test fun onlyASafeMailFromThePersonWithReplyAsksCanBeAnswered() = runBlocking {
        class C(val about: String, val failed: Boolean, val person: Boolean, val reply: Boolean)
        for (c in listOf(C("a forged mail", true, true, true), C("a mail a rule let in", false, false, true), C("a plain step", false, true, false))) {
            val s = Setup(); val (id, eid) = seed(s.dao, failed = c.failed, byPerson = c.person, withReply = c.reply)
            val st = FolderState(s.dao.mailsOnce(id), s.dao.entriesOnce(id), zone)
            assertNull(c.about, FolderReply.source(st, st.timeline.first { it.id == eid }))
            assertNull(c.about, FolderReply.recipient(st, st.timeline.first { it.id == eid }))
        }
        val s = Setup(); val (id, eid) = seed(s.dao, text = "Can you let us know by Saturday 19 December whether you are joining us in Hamburg for the onboarding session or whether we should send your hardware package to your address in Munich? Please tell us so we can send it in time.\nReply-To: other@elsewhere.example\nCc: colleague@elsewhere.example")
        val st = FolderState(s.dao.mailsOnce(id), s.dao.entriesOnce(id), zone)
        assertEquals("the sender, never Reply-To or Cc", sender, FolderReply.recipient(st, st.timeline.first { it.id == eid }))
    }

    @Test fun aSignedOutMailboxAndAnotherAccountAreRefused() = runBlocking {
        val s = Setup("I will join in Hamburg. Kind regards"); val (id, eid) = seed(s.dao)
        val work = s.work(); val d = FolderCare(work).replyDraft(id, eid, null, "I will join in Hamburg.")
        val signedOut = s.work(listOf(Linked("1", own, MailStore(MapKv()), "needs the user to sign in again") { s.box }))
        try { FolderCare(signedOut).replyCall(id, d); fail("a signed out mailbox cannot send") }
        catch (e: MailToolException) { assertTrue(e.message.orEmpty(), "sign in again" in e.message.orEmpty()) }
        val call = FolderCare(work).replyCall(id, d)
        assertEquals(own, call["account"]?.jsonPrimitive?.content)
        assertEquals(sender, call["to"]?.jsonPrimitive?.content)
        val other = JsonObject(call + ("account" to JsonPrimitive("other@post.example")))
        val linked = listOf(Linked("1", own, MailStore(MapKv()), null) { s.box }, Linked("2", "other@post.example", MailStore(MapKv()), null) { s.box })
        try { MailRoute.sender(other, linked, true); fail("another account cannot answer this mail") }
        catch (e: MailToolException) { assertTrue(e.message.orEmpty(), "a reply goes from there" in e.message.orEmpty()) }
    }

    @Test fun sendingTheReplyAnswersOnlyThatStep() = runBlocking {
        val s = Setup("I will join in Hamburg. Kind regards"); val (id, eid) = seed(s.dao)
        val otherId = s.dao.insertMail(FolderMail(folderId = id, account = "1", box = "all", uid = 50, messageId = "<contract@mail.example>", sender = sender, senderName = "Northwind", subject = "Contract", at = ms("2026-12-16T09:00:00Z"), text = "Please sign it.", place = FolderMail.IN, readAt = 1, byPerson = true))
        s.dao.insertEntries(listOf(FolderEntry(folderId = id, kind = "step", words = "E-sign the employment contract", who = "person", due = "2026-12-31", quote = "Please sign it.", sourceId = otherId, source = FolderEntry.MAIL, at = ms("2026-12-16T09:00:00Z"))))
        val work = s.work(); val care = FolderCare(work)
        val d = care.replyDraft(id, eid, null, "I will join in Hamburg.")
        care.replySent(id, d, "<reply@mail.example>")
        val st = FolderState(s.dao.mailsOnce(id), s.dao.entriesOnce(id), zone)
        assertEquals("only the older step stays open", listOf("E-sign the employment contract"), st.openSteps.map { it.words })
        assertTrue("the answered step leaves and the other stays", st.next!!.yours)
        assertEquals("E-sign the employment contract", st.next!!.words)
        assertTrue("the sent mail is in the folder", s.dao.mailsOnce(id).any { it.messageId == "<reply@mail.example>" && it.own && it.place == FolderMail.IN })
        assertTrue("the draft is gone", FolderTold.of(s.dao.one(id)!!).replies.isEmpty())
        assertNull(care.done(id, 9999))
        val done = care.done(id, s.dao.entriesOnce(id).first { it.words == "E-sign the employment contract" }.id)
        assertNotNull("Done works on a chosen step", done)
        assertTrue(FolderState(s.dao.mailsOnce(id), s.dao.entriesOnce(id), zone).openSteps.isEmpty())
    }

    @Test fun replySentWithBlankMessageIdDoesNotMatchHeaderlessPaper() = runBlocking {
        val s = Setup("I will join in Hamburg. Kind regards"); val (id, eid) = seed(s.dao)
        val paperId = s.dao.insertMail(FolderMail(folderId = id, account = "1", box = "all", uid = 0, messageId = "", sender = "", senderName = "", subject = "Terms.pdf", at = ms("2026-12-16T09:00:00Z"), text = "Terms", own = false, place = FolderMail.IN, readAt = 1, byPerson = true, paper = FolderMail.ATTACHED))
        val care = FolderCare(s.work())
        val d = care.replyDraft(id, eid, null, "I will join in Hamburg.")
        care.replySent(id, d, "")
        val mails = s.dao.mailsOnce(id)
        val sent = mails.firstOrNull { it.own && it.id != paperId && it.place == FolderMail.IN }
        assertNotNull("the sent mail is inserted even when messageId is blank", sent)
        val done = s.dao.entriesOnce(id).single { it.label == FolderEntry.DONE && it.quote == FolderEntry.ANSWERED }
        assertEquals(sent!!.id, done.sourceId)
        val st = FolderState(mails, s.dao.entriesOnce(id), zone)
        assertTrue(st.openSteps.isEmpty())
        assertFalse(st.next!!.yours)
    }
}
