package app.caboose.folders

import app.caboose.mail.*
import app.caboose.ui.FolderWords
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZonedDateTime

/** Round 3: read appointments and deadlines once, settle edits at once, and keep answers with their entries. */
class FolderRound3Test {
    private val zone = ZoneId.of("Europe/Berlin")
    private val own = "owner@example.test"
    private fun ms(s: String) = OffsetDateTime.parse(s).toInstant().toEpochMilli()
    private val t0 = ms("2026-12-18T12:00:00+01:00")

    private fun mail(id: Long, at: Long, subject: String, text: String, messageId: String = "<m$id@mail.example>") = FolderMail(
        id = id, folderId = 1, account = "1", box = "all", uid = id, messageId = messageId, refs = "",
        sender = "support@kestrel-laptops.example", senderName = "Kestrel Laptops", subject = subject, at = at, text = text,
        hosts = "", own = false, newsletter = false, failed = false, fits = "yes", number = "KL-4471902",
        place = FolderMail.IN, readAt = 0,
    )

    private fun full(m: FolderMail) = Full(
        Header(m.uid, m.sender, m.senderName, m.subject, m.at, m.messageId),
        own,
        Parsed(emptyMap(), m.text, emptyList(), emptyList()),
    )

    private inner class Box(private val items: List<FolderMail>) : MailBackend {
        override val own = this@FolderRound3Test.own
        override fun list(folder: String, criteria: String, limit: Int): List<Full> = items.map(::full).take(limit)
        override fun get(folder: String, uid: Long): Full? = items.firstOrNull { it.uid == uid }?.let(::full)
        override fun file(folder: String, uid: Long, to: java.io.File, alive: () -> Unit, pick: (List<MailFile>) -> MailFile) = throw UnsupportedOperationException()
        override fun saveDraft(raw: ByteArray) {}
        override fun send(to: List<String>, raw: ByteArray) = fail("nothing is sent")
        override fun replies(messageId: String): List<Header> = emptyList()
    }

    private fun entry(kind: String, words: String, value: String = "", quote: String, label: String = "") = buildJsonObject {
        put("kind", kind); put("words", words); put("value", value); put("quote", quote)
        if (label.isNotEmpty()) put("label", label)
    }

    private inner class Model(private val entries: Map<String, List<JsonObject>>) {
        fun reply(system: String, user: String): String {
            if (system == FolderRead.entries("English")) {
                val subjects = Regex("subject: ([^\\n]+)").findAll(user).map { it.groupValues[1].trim() }.toList()
                return buildJsonObject { put("entries", JsonArray(subjects.flatMapIndexed { i, s -> entries[s].orEmpty().map { JsonObject(it + ("mail" to JsonPrimitive("${i + 1}"))) } })) }.toString()
            }
            if (system == FolderRead.say("English")) return "The fitting goes on."
            return "{\"entries\":[]}"
        }
    }

    private fun work(
        dao: FakeFolders, mails: List<FolderMail>, model: Model, now: () -> Long = { t0 },
        moved: suspend (FolderEntry, FolderEntry) -> Boolean? = { _, _ -> null },
    ) = FolderWork(
        dao, { listOf(Linked("1", own, MailStore(MapKv()), null) { Box(mails) }) },
        { FolderModel(5_000, model::reply) }, now, zone, "English", moved = moved,
    )

    private suspend fun folder(dao: FakeFolders, id: Long = 1) = dao.insert(Folder(id = id, name = "Fitting", state = Folder.KEPT, createdAt = 1))

    private fun FolderState.appointments() = timeline.filter { it.kind == "appointment" && it.current }.map { it.value }.sorted()

    @Test fun aRepeatedMailOfTheSameAppointmentStaysOnce() = runBlocking {
        val a = mail(1, t0, "Repair fitting", "The fitting is on Tuesday 12 January 2027 at 09:00.")
        val b = mail(2, t0 + 1_000, "Repair fitting again", "The fitting is on Tuesday 12 January 2027 at 09:00.")
        val asked = ArrayList<Pair<FolderEntry, FolderEntry>>()
        val text = "The fitting is on Tuesday 12 January 2027 at 09:00."
        val dao = FakeFolders(); val id = folder(dao)
        dao.insertMails(listOf(a.copy(folderId = id), b.copy(folderId = id)))
        val m = Model(mapOf("Repair fitting" to listOf(entry("appointment", "Fitting", "2027-01-12T09:00", text)), "Repair fitting again" to listOf(entry("appointment", "Fitting", "2027-01-12T09:00", text))))
        work(dao, listOf(a, b), m, moved = { x, y -> asked += x to y; null }).read(id)
        assertTrue("equal appointments are settled in code and not asked", asked.isEmpty())
        val s = FolderState(dao.mailsOnce(id), dao.entriesOnce(id), zone)
        assertEquals(listOf("2027-01-12T09:00"), s.appointments())
    }

    @Test fun aMoveOfTimeOnTheSameDayIsAskedAsMovedOrToldAgain() = runBlocking {
        assertTrue(FolderRead.MOVED, "told again" in FolderRead.MOVED && "time" in FolderRead.MOVED)
        val a = mail(1, t0, "Repair fitting", "The fitting is on Tuesday 12 January 2027 at 10:00.")
        val b = mail(2, t0 + 1_000, "Repair fitting moved", "The fitting moved to Tuesday 12 January 2027 at 11:00.")
        val asked = ArrayList<Pair<FolderEntry, FolderEntry>>()
        val dao = FakeFolders(); val id = folder(dao)
        dao.insertMails(listOf(a.copy(folderId = id), b.copy(folderId = id)))
        val m = Model(mapOf(
            "Repair fitting" to listOf(entry("appointment", "Fitting", "2027-01-12T10:00", "The fitting is on Tuesday 12 January 2027 at 10:00.")),
            "Repair fitting moved" to listOf(entry("appointment", "Fitting", "2027-01-12T11:00", "The fitting moved to Tuesday 12 January 2027 at 11:00.")),
        ))
        work(dao, listOf(a, b), m, moved = { x, y -> asked += x to y; true }).read(id)
        assertEquals(1, asked.size)
        assertEquals(listOf("2027-01-12T11:00"), FolderState(dao.mailsOnce(id), dao.entriesOnce(id), zone).appointments())
    }

    @Test fun aCorrectionDropsItsKeptAnswerAndLink() = runBlocking {
        val a = mail(1, t0, "Repair fitting", "The fitting is on Tuesday 12 January 2027.")
        val b = mail(2, t0 + 1_000, "Repair fitting moved", "The fitting moved to Wednesday 20 January 2027.")
        val dao = FakeFolders(); val id = folder(dao)
        dao.insertMails(listOf(a.copy(folderId = id), b.copy(folderId = id)))
        val m = Model(mapOf(
            "Repair fitting" to listOf(entry("appointment", "Fitting", "2027-01-12", "The fitting is on Tuesday 12 January 2027.")),
            "Repair fitting moved" to listOf(entry("appointment", "Fitting", "2027-01-20", "The fitting moved to Wednesday 20 January 2027.")),
        ))
        work(dao, listOf(a, b), m, moved = { _, _ -> true }).read(id)
        assertEquals(listOf("2027-01-20"), FolderState(dao.mailsOnce(id), dao.entriesOnce(id), zone).appointments())
        val newer = dao.entriesOnce(id).single { it.value == "2027-01-20" }
        work(dao, listOf(a, b), m).correct(id, newer.copy(words = "Handover"))
        val s = FolderState(dao.mailsOnce(id), dao.entriesOnce(id), zone)
        assertEquals(listOf("2027-01-12", "2027-01-20"), s.appointments())
        assertTrue("the kept answer of the changed entry is gone", FolderTold.of(dao.one(id)!!).movedSame.isEmpty())
    }

    @Test fun aNewEntryIsHeldAgainstEveryCorrectedEntry() = runBlocking {
        val a = mail(1, t0, "Repair fitting", "The fitting is on Tuesday 12 January 2027.")
        val h = mail(2, t0 + 1_000, "Repair handover", "The handover is on Wednesday 20 January 2027.")
        val c = mail(3, t0 + 2_000, "Repair fitting moved", "The fitting moved to Monday 25 January 2027.")
        var clock = t0
        val dao = FakeFolders(); val id = folder(dao)
        dao.insertMails(listOf(a.copy(folderId = id)))
        val m = Model(mapOf(
            "Repair fitting" to listOf(entry("appointment", "Fitting", "2027-01-12", "The fitting is on Tuesday 12 January 2027.")),
            "Repair handover" to listOf(entry("appointment", "Handover", "2027-01-20", "The handover is on Wednesday 20 January 2027.")),
            "Repair fitting moved" to listOf(entry("appointment", "Fitting", "2027-01-25", "The fitting moved to Monday 25 January 2027.")),
        ))
        val w = work(dao, listOf(a, h, c), m, { clock }, moved = { x, y ->
            val values = setOf(x.value, y.value)
            values == setOf("2027-01-13", "2027-01-25")
        })
        w.read(id)
        val fitting = dao.entriesOnce(id).single { it.kind == "appointment" && it.value == "2027-01-12" }
        clock += 1_000; w.correct(id, fitting.copy(value = "2027-01-13"))
        clock += 1_000; dao.insertMails(listOf(h.copy(folderId = id))); w.read(id)
        val handover = dao.entriesOnce(id).single { it.value == "2027-01-20" }
        clock += 1_000; w.correct(id, handover.copy(value = "2027-01-21"))
        clock += 1_000; dao.insertMails(listOf(c.copy(folderId = id))); w.read(id)
        val s = FolderState(dao.mailsOnce(id), dao.entriesOnce(id), zone)
        assertTrue("the move is held against the corrected fitting", s.asks.any { it.value == "2027-01-25" })
        assertEquals(listOf("2027-01-13", "2027-01-21"), s.appointments())
    }

    @Test fun aChainShowsTheDayThatHoldsOnTheOldRow() = runBlocking {
        val a = mail(1, t0, "Repair fitting", "The fitting is on Tuesday 12 January 2027.")
        val b = mail(2, t0 + 1_000, "Repair fitting moved", "The fitting moved to Wednesday 20 January 2027.")
        val c = mail(3, t0 + 2_000, "Repair fitting moved again", "The fitting moved again to Wednesday 27 January 2027.")
        val dao = FakeFolders(); val id = folder(dao)
        dao.insertMails(listOf(a.copy(folderId = id), b.copy(folderId = id), c.copy(folderId = id)))
        val m = Model(mapOf(
            "Repair fitting" to listOf(entry("appointment", "Fitting", "2027-01-12", "The fitting is on Tuesday 12 January 2027.")),
            "Repair fitting moved" to listOf(entry("appointment", "Fitting", "2027-01-20", "The fitting moved to Wednesday 20 January 2027.")),
            "Repair fitting moved again" to listOf(entry("appointment", "Fitting", "2027-01-27", "The fitting moved again to Wednesday 27 January 2027.")),
        ))
        work(dao, listOf(a, b, c), m, moved = { _, _ -> true }).read(id)
        val s = FolderState(dao.mailsOnce(id), dao.entriesOnce(id), zone)
        val old = dao.entriesOnce(id).single { it.value == "2027-01-12" }
        assertEquals("2027-01-27", s.changed(old)?.value)
        assertEquals("Wed 27 Jan", FolderWords.now(s.changed(old), old))
    }

    @Test fun silenceFollowsEveryPromiseWhenThereIsANextStep() {
        val m1 = mail(1, t0, "Charge", "The contract is settled on 2 January.")
        val m2 = mail(2, t0 + 1_000, "Answer", "I answered about the contract.")
        m2.copy(own = true, sender = own, senderName = "You", place = FolderMail.IN, readAt = t0 + 1_000)
        val other = m1.copy(place = FolderMail.IN, readAt = t0)
        val answer = m2.copy(own = true, sender = own, senderName = "You", place = FolderMail.IN, readAt = t0 + 1_000)
        val entries = listOf(
            FolderEntry(id = 1, folderId = 1, kind = "step", label = "answer", words = "Answer about the contract", quote = "The contract is settled on 2 January.", source = FolderEntry.MAIL, sourceId = 1, at = t0, who = "person", due = "2027-01-05"),
            FolderEntry(id = 2, folderId = 1, kind = "deadline", words = "Parts arrive", value = "2027-01-10", quote = "The parts are promised by 10 January.", source = FolderEntry.MAIL, sourceId = 1, at = t0),
            FolderEntry(id = 3, folderId = 1, kind = "deadline", words = "Invoice arrives", value = "2027-01-20", quote = "The invoice is promised by 20 January.", source = FolderEntry.MAIL, sourceId = 1, at = t0),
        )
        val s = FolderState(listOf(other, answer), entries, zone)
        assertEquals("You answered. Wait for Kestrel Laptops", s.next?.words)
        assertEquals("2027-01-20", s.next?.by?.toString())
        val now = ZonedDateTime.parse("2027-01-11T12:00:00+01:00")
        val remind = FolderRemind(s, FolderTold(), t0, now)
        assertTrue(remind.due.any { it.kind == Nudge.Kind.Silence && it.at.toLocalDate().toString() == "2027-01-11" })
    }

    @Test fun aPersonsEditIsImmediateWhenTheDecisionModelDoesNotAnswer() = runBlocking {
        val dao = FakeFolders(); val id = folder(dao)
        val a = mail(1, t0, "Fitting", "The fitting is on 12 January.")
        val b = mail(2, t0 + 1_000, "Fitting again", "The fitting moved to 20 January.")
        dao.insertMails(listOf(a.copy(folderId = id), b.copy(folderId = id)))
        val e1 = FolderEntry(id = 1, folderId = id, kind = "appointment", words = "Fitting", value = "2027-01-12", quote = "The fitting is on 12 January.", source = FolderEntry.MAIL, sourceId = 1, at = t0)
        val e2 = FolderEntry(id = 2, folderId = id, kind = "appointment", words = "Fitting", value = "2027-01-20", quote = "The fitting moved to 20 January.", source = FolderEntry.MAIL, sourceId = 2, at = t0 + 1_000)
        dao.insertEntries(listOf(e1, e2))
        var asked = 0
        val w = work(dao, listOf(a, b), Model(emptyMap()), moved = { _, _ -> asked++; delay(30_000); null })
        withTimeout(500) {
            assertTrue(w.correct(id, e1.copy(value = "2027-01-13")).isNotEmpty())
            assertTrue(w.takeOut(id, e2.id).isNotEmpty())
            w.undo(id, entries = listOf(e2))
            w.confirm(id, e1.id)
        }
        assertEquals(0, asked)
    }

    @Test fun aFolderClosedDuringTheCallsLeavesTheMailToBeRead() = runBlocking {
        val a = mail(1, t0 + 1_000, "Repair fitting", "The fitting is on Tuesday 12 January 2027.")
        val dao = FakeFolders(); val id = folder(dao)
        dao.insertMails(listOf(a.copy(folderId = id, place = FolderMail.IN, readAt = 0)))
        dao.insertEntries(listOf(FolderEntry(id = 1, folderId = id, kind = "appointment", words = "Fitting", value = "2027-01-05", quote = "The fitting is on 5 January.", source = FolderEntry.ADDED, sourceId = 0, at = t0)))
        var closes = true
        val m = Model(mapOf("Repair fitting" to listOf(entry("appointment", "Fitting", "2027-01-12", "The fitting is on Tuesday 12 January 2027."))))
        val w = FolderWork(dao, { listOf(Linked("1", own, MailStore(MapKv()), null) { Box(listOf(a)) }) }, { FolderModel(5_000, m::reply) }, { t0 }, zone, "English",
            moved = { _, _ -> if (closes) { closes = false; dao.setState(id, Folder.CLOSED) }; null })
        w.read(id)
        assertEquals("no mark stays on the mail", "", dao.mailsOnce(id).single().why)
        assertTrue(dao.entriesOnce(id).none { it.value == "2027-01-12" })
        dao.setState(id, Folder.KEPT)
        w.read(id)
        assertTrue(FolderState(dao.mailsOnce(id), dao.entriesOnce(id), zone).appointments().contains("2027-01-12"))
    }

    @Test fun aJoinLeavesOutAnswersOfDroppedEntries() = runBlocking {
        val dao = FakeFolders()
        dao.insert(Folder(id = 1, name = "Fitting", state = Folder.KEPT, createdAt = 1))
        dao.insert(Folder(id = 2, name = "Handover", state = Folder.KEPT, createdAt = 2))
        dao.insertEntries(listOf(
            FolderEntry(id = 3, folderId = 1, kind = "appointment", words = "Fitting", value = "2027-01-12", quote = "The fitting is on 12 January.", source = FolderEntry.ADDED, sourceId = 0, at = t0),
            FolderEntry(id = 4, folderId = 2, kind = "appointment", words = "Handover", value = "2027-01-20", quote = "The handover is on 20 January.", source = FolderEntry.ADDED, sourceId = 0, at = t0 + 1_000),
        ))
        dao.updateFolder(dao.one(2)!!.copy(told = FolderTold.write(FolderTold(movedSame = mapOf("3:5" to true)))))
        val w = FolderWork(dao, { emptyList() }, { FolderModel(8_000) { _, _ -> "{}" } }, { t0 }, zone, "English")
        assertNotNull(w.join(1, 2))
        val s = FolderState(dao.mailsOnce(1), dao.entriesOnce(1), zone)
        assertEquals(listOf("2027-01-12", "2027-01-20"), s.appointments())
        assertTrue("an answer whose entry is not mapped is left out", FolderTold.of(dao.one(1)!!).movedSame.isEmpty())
    }

    @Test fun aRestoredAppointmentIsFoundByTheChatTools() = runBlocking {
        val dao = FakeFolders(); val id = folder(dao)
        dao.insertEntries(listOf(
            FolderEntry(id = 1, folderId = id, kind = "appointment", words = "Fitting", value = "2027-01-12", quote = "The fitting is on 12 January.", source = FolderEntry.ADDED, sourceId = 0, at = t0, replacedBy = 2),
            FolderEntry(id = 2, folderId = id, kind = "appointment", words = "Fitting", value = "2027-01-20", quote = "The fitting moved to 20 January.", source = FolderEntry.ADDED, sourceId = 0, at = t0 + 1_000),
        ))
        val w = FolderWork(dao, { emptyList() }, { FolderModel(8_000) { _, _ -> "{}" } }, { t0 }, zone, "English")
        val live = w.liveEntries(id).filter { it.replacedBy == null }
        val values = live.filter { it.kind == "appointment" }.map { it.value }.sorted()
        assertEquals(listOf("2027-01-12", "2027-01-20"), values)
        val (picked, reply) = FolderTool.pickEntry("2027-01-12", "", live)
        assertEquals(reply, "2027-01-12", picked?.value)
    }

    @Test fun aCancelledReadLeavesTheMailToBeRead() = runBlocking {
        val a = mail(1, t0, "Repair fitting", "The fitting is on Tuesday 12 January 2027.")
        val dao = FakeFolders(); val id = folder(dao)
        dao.insertMails(listOf(a.copy(folderId = id, place = FolderMail.IN, readAt = 0)))
        val m = Model(mapOf("Repair fitting" to listOf(entry("appointment", "Fitting", "2027-01-12", "The fitting is on Tuesday 12 January 2027."))))
        var cancels = true
        val w = FolderWork(dao, { listOf(Linked("1", own, MailStore(MapKv()), null) { Box(listOf(a)) }) }, { FolderModel(5_000) { system, user ->
            if (cancels) { cancels = false; throw CancellationException("stopped") }
            m.reply(system, user)
        } }, { t0 }, zone, "English")
        try { w.read(id); fail("the read was cancelled") } catch (_: CancellationException) {}
        val after = dao.mailsOnce(id).single()
        assertEquals("", after.why); assertEquals(0L, after.readAt)
        w.read(id)
        val read = dao.mailsOnce(id).single()
        assertEquals("", read.why); assertTrue(read.readAt > 0)
        assertEquals(listOf("2027-01-12"), FolderState(dao.mailsOnce(id), dao.entriesOnce(id), zone).appointments())
    }
}
