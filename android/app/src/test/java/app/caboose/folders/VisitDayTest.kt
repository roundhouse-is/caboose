package app.caboose.folders

import app.caboose.mail.*
import app.caboose.ui.FolderWords
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId

/** The folder of a visit whose mails are those of a calendar: the day of the visit stands in it, and never the day on which a mail came. The iPhone has the same test. */
class VisitDayTest {
    private val zone = ZoneId.of("Europe/Berlin"); private val own = "me@post.example"
    private fun ms(s: String) = OffsetDateTime.parse(s).toInstant().toEpochMilli()
    private val now = ms("2027-01-12T09:00:00+01:00"); private val today = LocalDate.parse("2027-01-12")

    /** What a home model made of them: an event for each, with no day of its own. */
    private val read = """{"entries":[{"mail":"1","kind":"event","words":"Tom is visiting","quote":"Tom Berg has accepted this invitation."},{"mail":"2","kind":"event","words":"Picking up Tom","quote":"You have been invited to an event."}]}"""
    private fun row(uid: Long, at: String, subject: String, text: String) = FolderMail(account = "1", box = "all", uid = uid, messageId = "<m$uid@post.example>", sender = "tom@post.example", senderName = "Tom Berg",
        subject = subject, at = ms(at), text = text, fits = "yes", place = FolderMail.IN)
    private val visit = row(1, "2027-01-11T10:00:00+01:00", "Accepted: Tom visiting @ Tue 9 Feb 2027 - Fri 12 Feb 2027 (Mara Example)", "Tom Berg has accepted this invitation.")
    private val pickUp = row(2, "2027-01-11T10:05:00+01:00", "Invitation: Picking up Tom @ Tue 9 Feb 2027 9pm - 10pm (CET) (me@post.example)", "You have been invited to an event.")

    private inner class Box(vararg val mails: FolderMail, val said: String = "", val answer: String = read) {
        val dao = FakeFolders(); val asked = ArrayList<String>()
        private val box = object : MailBackend {
            override val own = this@VisitDayTest.own
            override fun list(folder: String, criteria: String, limit: Int) = emptyList<Full>()
            override fun get(folder: String, uid: Long): Full? = null
            override fun file(folder: String, uid: Long, to: java.io.File, alive: () -> Unit, pick: (List<MailFile>) -> MailFile) = throw UnsupportedOperationException()
            override fun saveDraft(raw: ByteArray) {}
            override fun send(to: List<String>, raw: ByteArray) = fail("nothing is sent")
            override fun replies(messageId: String): List<Header> = emptyList()
        }
        val work = FolderWork(dao, { listOf(Linked("1", own, MailStore(MapKv()), null) { box }) }, { FolderModel(8_000) { system, user -> asked += user; if (system.startsWith("You read mails")) answer else said } }, { now }, zone, "English")
        val id = runBlocking { dao.insert(Folder(name = "Visit of Tom", state = Folder.KEPT, createdAt = now, checkedAt = now)) }
        suspend fun start(): Box { mails.forEach { dao.insertMail(it.copy(folderId = id)) }; work.read(id); return this }
        suspend fun state() = FolderState(dao.mailsOnce(id), dao.entriesOnce(id), zone, today)
        suspend fun top() = state().let { s -> s.summary(dao.one(id)!!.said.takeIf { it != Folder.NONE }.orEmpty()) }
    }

    @Test fun `the visit stands on its own day and not on that of the mail`() = runBlocking {
        val b = Box(visit, pickUp).start(); val top = b.top()
        assertTrue(top, "9 February 2027" in top); assertFalse(top, "11 January" in top)
        val rows = b.state().timeline.associate { it.words to FolderState.shown(it) }
        assertEquals(mapOf("Tom visiting" to "Tuesday 9 February 2027 to Friday 12 February 2027", "Picking up Tom" to "Tuesday 9 February 2027 at 21:00"), rows)
    }

    @Test fun `a sentence with the day of the mail for the visit is not taken`() = runBlocking {
        for (wrong in listOf("Tom is visiting you on 11 January 2027.", "Tom's visit is on Monday 11 January.")) {
            val b = Box(visit, pickUp, said = wrong).start(); val top = b.top()
            assertFalse("$wrong: $top", "11 January" in top); assertTrue(top, "9 February 2027" in top)
        }
        val right = "Tom is visiting you from 9 February to 12 February 2027."
        assertEquals(right, Box(visit, pickUp, said = right).start().top())
    }

    @Test fun `the sentences get no day of a mail beside the day of the visit`() = runBlocking {
        val facts = Box(visit, pickUp).start().state().facts("Visit of Tom", today)
        assertFalse(facts, "11 January" in facts); assertTrue(facts, "Tom visiting: Tuesday 9 February 2027 to Friday 12 February 2027" in facts)
    }

    @Test fun `a folder that was read before gets the day at the next look`() = runBlocking {
        val b = Box(); b.dao.insertMail(visit.copy(folderId = b.id, readAt = now)); val mail = b.dao.mailsOnce(b.id).single()
        b.dao.insertEntries(listOf(FolderEntry(folderId = b.id, kind = "event", words = "Tom is visiting", quote = "Tom Berg has accepted this invitation.", sourceId = mail.id, at = mail.at)))
        b.work.read(b.id); val once = b.dao.entriesOnce(b.id); b.work.read(b.id)
        assertEquals(listOf("2027-02-09"), once.map { it.value }); assertEquals("only once", once, b.dao.entriesOnce(b.id))
    }

    @Test fun `what else the mail says stays`() = runBlocking {
        val b = Box(visit, answer = """{"entries":[{"mail":"1","kind":"todo","who":"owner","label":"send","words":"Send the address","last_day":"2027-02-01","quote":"Please send me the address by 1 February 2027."},{"mail":"1","kind":"event","words":"The guest room is painted","quote":"The guest room is painted."}]}""")
        b.dao.insertMail(visit.copy(folderId = b.id, text = "Please send me the address by 1 February 2027.\nThe guest room is painted.")); b.work.read(b.id)
        assertEquals(setOf("Send the address", "Tom visiting", "The guest room is painted"), b.state().timeline.map { it.words }.toSet())
        assertTrue(b.top(), b.top().let { "Send the address" in it && "Tom visiting: Tuesday 9 February 2027" in it })
    }

    @Test fun `the page shows both days of a visit`() {
        val e = FolderEntry(kind = "appointment", words = "Tom visiting", value = "2027-02-09", due = "2027-02-12", quote = "")
        assertTrue(FolderWords.value(e), Regex("9 Feb.* to .*12 Feb.*").containsMatchIn(FolderWords.value(e)))
    }

    @Test fun `a day of a mail in the app's own words is called that`() {
        val m = visit.copy(id = 1, subject = "The guest room", readAt = 1); val e = FolderEntry(id = 1, kind = "event", words = "The guest room is painted", quote = "x", sourceId = 1, at = m.at)
        assertEquals("Mail of Monday 11 January 2027: The guest room is painted.", FolderState(listOf(m), listOf(e), zone, today).own())
    }

    @Test fun `an appointment moved past its old last day is not over`() {
        val m = visit.copy(id = 1, readAt = 1)
        val moved = FolderEntry(id = 9, kind = "appointment", label = Invites.LABEL, words = "Tom visiting", value = "2027-02-15", due = "2027-02-12", quote = "", sourceId = 1, at = m.at)
        val mid = LocalDate.parse("2027-02-14"); val st = FolderState(listOf(m), listOf(moved), zone, mid)
        assertFalse(st.facts("Visit of Tom", mid).contains("(over)"))
        assertTrue(st.own(java.time.Instant.ofEpochMilli(ms("2027-02-14T09:00:00+01:00"))).contains("Tom visiting"))
        val m2 = row(2, "2027-02-14T10:00:00+01:00", "Updated invitation: Tom visiting @ Tue 16 Feb 2027", "Tom Berg updated this invitation.").copy(id = 2, readAt = 2)
        val newer = FolderEntry(id = 10, kind = "appointment", label = Invites.LABEL, words = "Tom visiting", value = "2027-02-16", quote = "", sourceId = 2, at = m2.at)
        val settled = FolderState.settle(listOf(moved, newer), listOf(m, m2), zone)
        assertEquals(10L, settled.first { it.id == 9L }.replacedBy)
    }
}
