package app.caboose.folders

import app.caboose.mail.*
import app.caboose.ui.FolderWords
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import java.time.OffsetDateTime
import java.time.ZoneId

/**
 * A thread of three mails about a bicycle frame, read one after the other, with the person's corrections in between. The model takes the
 * complaint for the case and the case for the complaint, and names both again in each mail. The iPhone has the same test.
 */
class FolderCorrectionsTest {
    private val zone = ZoneId.of("Europe/Berlin")
    private fun ms(s: String) = OffsetDateTime.parse(s).toInstant().toEpochMilli()
    private val own = "me@post.example"; private val shop = "claims@veloworks.example"

    private class Mail(val uid: Long, val at: String, val subject: String, val text: String, val files: List<String> = emptyList(), val answer: List<JsonObject>)
    private fun e(kind: String, quote: String, words: String, value: String = "", label: String = "", who: String = "", due: String = "") = buildJsonObject {
        put("kind", kind); put("quote", quote); put("words", words)
        if (value.isNotEmpty()) put("value", value); if (label.isNotEmpty()) put("label", label); if (who.isNotEmpty()) put("who", who); if (due.isNotEmpty()) put("last_day", due)
    }

    private val thread = listOf(
        Mail(1, "2026-11-30T10:00:00+01:00", "Complaint C-30117 - case 77810452",
            "We registered your complaint C-30117.\nYour case number is 77810452.\nVelo Works, claims desk\nPlease back up the bike computer before you bring it.",
            answer = listOf(e("number", "We registered your complaint C-30117.", "Case number", "C-30117", "case"), e("number", "Your case number is 77810452.", "Complaint ID", "77810452", "other"),
                e("person", "Velo Works, claims desk", "The bike shop", "Velo Works"), e("todo", "Please back up the bike computer before you bring it.", "Back up the bike computer", who = "owner"))),
        Mail(2, "2026-12-02T09:00:00+01:00", "Re: Complaint C-30117 - case 77810452",
            "Thank you, we have the bike.\nYour case 77810452 is with our workshop.\nPlease back up the bike computer before you bring it.\nWe will call you about the frame.", listOf("frame-0412.jpg"),
            answer = listOf(
                // The subject is not in the text, so this one cannot be held against its sentence.
                e("number", "Re: Complaint C-30117 - case 77810452", "Case number", "C-30117", "case"),
                // A number called an account is new to the folder by the rules, until it is known.
                e("number", "Your case 77810452 is with our workshop.", "Customer account", "77810452", "account"),
                e("todo", "Please back up the bike computer before you bring it.", "Back up the bike computer", who = "owner"),
                e("todo", "Please see the attached picture.", "Send the attachment frame-0412.jpg", who = "owner"))),
        Mail(3, "2026-12-04T15:00:00+01:00", "Re: Complaint C-30117 - case 77810452",
            "Your complaint C-30117 is accepted.\nVelo Works, claims desk\nThe new frame comes on 11 December 2026.",
            answer = listOf(e("number", "Your complaint C-30117 is accepted.", "Case number", "C-30117", "case"), e("person", "Velo Works, claims desk", "Claims desk", "Velo Works"),
                e("promise", "The new frame comes on 11 December 2026.", "New frame", "2026-12-11"))),
    )

    private fun full(m: Mail) = Full(Header(m.uid, shop, "Velo Works", m.subject, ms(m.at), "<m${m.uid}@veloworks.example>", references = if (m.uid > 1) "<m1@veloworks.example>" else ""), own,
        Parsed(emptyMap(), m.text, emptyList(), emptyList()), m.files.mapIndexed { i, n -> MailFile("${i + 2}", n, "image/jpeg", "base64", 400_000) })
    private fun row(folder: Long, m: Mail) = FolderMail(folderId = folder, account = "1", box = "all", uid = m.uid, messageId = "<m${m.uid}@veloworks.example>", sender = shop, senderName = "Velo Works",
        subject = m.subject, at = ms(m.at), text = m.text, fits = "yes", place = FolderMail.IN)

    private inner class Thread(val mails: List<Mail> = thread, same: suspend (String, String) -> Boolean? = { _, _ -> null }, owner: suspend (String, String) -> Boolean? = { _, _ -> null }) {
        val dao = FakeFolders(); var time = ms("2026-11-30T12:00:00+01:00"); val came = ArrayList<Mail>(); val asked = ArrayList<Pair<String, String>>(); val owned = ArrayList<Pair<String, String>>()
        val box = object : MailBackend {
            override val own = this@FolderCorrectionsTest.own
            override fun list(folder: String, criteria: String, limit: Int) = emptyList<Full>()
            override fun get(folder: String, uid: Long) = came.firstOrNull { it.uid == uid }?.let(::full)
            override fun file(folder: String, uid: Long, to: java.io.File, alive: () -> Unit, pick: (List<MailFile>) -> MailFile) = throw UnsupportedOperationException()
            override fun saveDraft(raw: ByteArray) {}
            override fun send(to: List<String>, raw: ByteArray) = fail("nothing is sent")
            override fun replies(messageId: String): List<Header> = emptyList()
        }
        /** Answers for each mail of a request what the thread says, by the date of its fence. */
        fun reply(system: String, user: String): String {
            asked += system to user
            if (!system.startsWith("You read mails")) return ""
            val dates = Regex("<email_data id=\"(\\d+)\"[^\n]*\n[^\n]*\nfrom: [^\n]*\nsubject: [^\n]*\ndate: ([^\n]*)").findAll(user).map { it.groupValues[1] to it.groupValues[2] }.toList()
            return buildJsonObject { put("entries", JsonArray(dates.flatMap { (i, d) -> came.first { m -> OffsetDateTime.parse(m.at).dayOfMonth.toString() == d.split(' ')[1] }.answer.map { JsonObject(it + ("mail" to JsonPrimitive(i))) } })) }.toString()
        }
        val work = FolderWork(dao, { listOf(Linked("1", own, MailStore(MapKv()), null) { box }) }, { FolderModel(8_000, ::reply) }, { time }, zone, "English", owner = { line, task -> owned += line to task; owner(line, task) }, same = same)
        val id = runBlocking { dao.insert(Folder(name = "Frame claim", state = Folder.KEPT, createdAt = time, checkedAt = time)) }
        suspend fun mail(n: Int, at: String) { time = ms(at); val m = mails[n - 1]; came += m; dao.insertMail(row(id, m).copy(foundAt = time)); work.read(id) }
        suspend fun state() = FolderState(dao.mailsOnce(id), dao.entriesOnce(id), zone)
        /** The requests that read mails, with what they were asked. */
        val reads get() = asked.filter { it.first.startsWith("You read mails") }
    }

    private fun thread(test: suspend Thread.() -> Unit) = runBlocking { Thread().test() }
    private fun thread(mails: List<Mail>, same: suspend (String, String) -> Boolean? = { _, _ -> null }, owner: suspend (String, String) -> Boolean? = { _, _ -> null }, test: suspend Thread.() -> Unit) = runBlocking { Thread(mails, same, owner).test() }

    /** The thread, with the step of the second mail in other words. */
    private val reworded = thread.mapIndexed { i, m -> if (i != 1) m else Mail(m.uid, m.at, m.subject, m.text, m.files, m.answer.map { if (it["words"]?.jsonPrimitive?.content == "Back up the bike computer") e("todo", it["quote"]!!.jsonPrimitive.content, "Save the data of your bike computer first", who = "owner") else it }) }
    private fun step(words: String, due: String = "", at: Long = 1) = FolderEntry(kind = "step", who = "person", words = words, due = due, quote = "", sourceId = at, at = at)

    @Test fun whatThePersonPutRightStaysRightAcrossTheThread() = thread {
        mail(1, "2026-11-30T12:00:00+01:00")
        val complaint = dao.entriesOnce(id).single { it.value == "C-30117" }; val case = dao.entriesOnce(id).single { it.value == "77810452" }
        time = ms("2026-12-01T08:00:00+01:00")
        work.correct(id, complaint.copy(label = "other", words = "Complaint ID")); work.correct(id, case.copy(label = "case", words = "Case number"))
        work.takeOut(id, dao.entriesOnce(id).single { it.kind == "person" }.id)
        assertNotNull("the step was the person's", FolderCare(work).done(id))
        val seen = time
        mail(2, "2026-12-02T12:00:00+01:00"); mail(3, "2026-12-04T18:00:00+01:00")

        val s = state()
        assertEquals("each number once, as the person named it", listOf("C-30117" to "Complaint ID", "77810452" to "Case number"), s.numbers.map { it.value to FolderWords.label(it) })
        assertTrue("the person's word stands", s.numbers.all { it.mine && it.sure })
        assertTrue("a name taken out stays out", s.numbers.none { it.kind == "person" })
        assertTrue("no number is news again", s.news(seen).entries.none { it.kind == "number" || it.kind == "person" })
        assertNotEquals("done is done, also when a later mail asks again", true, s.next?.yours)
        assertEquals("2026-12-11", s.promised!!.value)
    }

    @Test fun theModelIsToldTheFilesOfAMailAndWhatTheFolderKnows() = thread {
        mail(1, "2026-11-30T12:00:00+01:00")
        val complaint = dao.entriesOnce(id).single { it.value == "C-30117" }
        time = ms("2026-12-01T08:00:00+01:00"); work.correct(id, complaint.copy(label = "other", words = "Complaint ID")); FolderCare(work).done(id)
        mail(2, "2026-12-02T12:00:00+01:00")
        val (first, second) = reads
        assertEquals("the system prompt never changes", first.first, second.first)
        assertFalse("no file came with the first", "\nfiles: " in first.second)
        val fence = second.second.substringAfter("subject: Re: Complaint C-30117").substringBefore("</email_data>")
        assertTrue(fence, "\nfiles: frame-0412.jpg\n" in fence)
        val known = second.second.substringAfterLast("<email_data id=\"folder\"")
        assertTrue("it comes last", second.second.trimEnd().endsWith("</email_data>") && "id=\"1\"" !in known)
        assertTrue(known, """{"kind":"number","label":"other","words":"Complaint ID","value":"C-30117","owner":"set"}""" in known)
        assertTrue(known, """{"kind":"todo","words":"Back up the bike computer","owner":"done"}""" in known)
        assertTrue("a number that the person did not touch is known too", """"value":"77810452"}""" in known)
        assertTrue("a step without its sentence is not kept", dao.entriesOnce(id).none { "frame-0412" in it.words })
        val l = dao.entriesOnce(id); assertEquals("the same folder tells the same", FolderRead.known(l), FolderRead.known(l.shuffled(kotlin.random.Random(3))))
    }

    @Test fun aFileOfAMailIsToldAsOneThatCame() {
        val m = row(1, thread[1]).copy(id = 5); val paper = FolderPapers.of(m, "frame-0412.jpg", 9, "", 0).copy(id = 6, text = "Frame, left side")
        val input = FolderRead.input("Frame claim", listOf(FolderRead.Piece(paper, paper.text)), zone)
        assertTrue(input, "file=\"attached\"" in input && "from: Velo Works <$shop>" in input && "subject: frame-0412.jpg\n" in input)
        val mine = FolderRead.input("Frame claim", listOf(FolderRead.Piece(paper.copy(own = true), paper.text)), zone)
        assertTrue("one the person sent", "by=\"person\" file=\"attached\"" in mine)
    }

    @Test fun aStepIsHeldBackOnlyWhenItsSentenceIsNotThere() {
        val m = row(1, thread[1]).copy(id = 1)
        fun step(quote: String, last: String = "") = FolderRead.parsed(buildJsonObject { put("entries", buildJsonArray { add(JsonObject(e("todo", quote, "Bring the receipt", who = "owner") + ("mail" to JsonPrimitive("1")) + ("last_day" to JsonPrimitive(last)))) }) }.toString(), listOf(FolderRead.Piece(m, m.text)), zone)!!
        assertEquals("not in the mail", emptyList<FolderEntry>(), step("Please bring the receipt."))
        assertEquals("there, with a day it does not name", listOf(FolderEntry.COMPARE), step("We will call you about the frame.", "2026-12-09").map { it.doubt })
        assertEquals("there", listOf(""), step("We will call you about the frame.").map { it.doubt })
    }

    @Test fun aStepAskedAgainInTheSameWordsStrikesNothing() = thread {
        mail(1, "2026-11-30T12:00:00+01:00"); mail(2, "2026-12-02T12:00:00+01:00")
        val s = state(); val (old, new) = s.timeline.filter { it.kind == "step" }.sortedBy { it.at }
        assertEquals("the second takes the place of the first", old.id, s.before(new)?.id)
        assertNull("no struck line that is its own title", FolderWords.struck(s.before(new), new))
        assertNull("no Now: line that is its own title", FolderWords.now(s.changed(old), old))
    }

    @Test fun aStruckLineSaysOnlyWhatIsNew() {
        val now = step("Back up the bike computer", "2026-12-09", 2)
        assertNull("case, spaces and marks", FolderWords.struck(step("  back up the Bike-Computer. ", "2026-12-09"), now))
        assertEquals("other words", "Bring the receipt", FolderWords.struck(step("Bring the receipt"), now))
        assertEquals("the same words with another last day", "By Monday 7 December 2026", FolderWords.struck(step("Back up the bike computer", "2026-12-07"), now))
        assertNull("the same words, no day before", FolderWords.struck(step("Back up the bike computer"), now))
        assertEquals("Now: the new last day", "By Wednesday 9 December 2026", FolderWords.now(now, step("Back up the bike computer", "2026-12-07")))
        val frame = FolderEntry(kind = "deadline", words = "New frame", value = "2026-12-11", quote = "", sourceId = 2, at = 2)
        assertEquals("a day", "Thursday 10 December 2026", FolderWords.struck(frame.copy(value = "2026-12-10"), frame))
        val paid = FolderEntry(kind = "money", words = "Repair", value = "89.00 EUR", quote = "", sourceId = 2, at = 2)
        assertNull("an amount that reads the same", FolderWords.struck(paid.copy(value = "89,00 EUR"), paid))
        assertNull(FolderWords.struck(null, frame))
    }

    @Test fun theDecisionModelSaysWhenAStepIsTheSameInOtherWords() {
        val asked = ArrayList<Pair<String, String>>()
        thread(reworded, { a, b -> asked += a to b; true }) {
            mail(1, "2026-11-30T12:00:00+01:00"); mail(2, "2026-12-02T12:00:00+01:00")
            assertEquals("asked once, for the two steps", listOf("Back up the bike computer" to "Save the data of your bike computer first"), asked)
            val s = state(); val new = s.timeline.filter { it.kind == "step" }.maxBy { it.at }
            assertEquals("the words the page showed", "Back up the bike computer", new.words)
            assertNull(FolderWords.struck(s.before(new), new))
        }
        for (said in listOf(false, null)) thread(reworded, { _, _ -> said }) {
            mail(1, "2026-11-30T12:00:00+01:00"); mail(2, "2026-12-02T12:00:00+01:00")
            val s = state(); val new = s.timeline.filter { it.kind == "step" }.maxBy { it.at }
            assertEquals("$said: its own words", "Save the data of your bike computer first", new.words)
            assertNull("$said: without a yes both steps stay open", FolderWords.struck(s.before(new), new))
            assertEquals("$said: both steps open", 2, s.openSteps.size)
        }
    }

    @Test fun theDecisionModelTurnsAQuestionToThePerson() {
        val question = "Can you let us know by Saturday 19 December whether you are joining us in Hamburg for the onboarding session or whether we should send your hardware package to your address in Munich? Please tell us so we can send it in time."
        val asking = listOf(Mail(1, "2026-12-18T09:00:00+01:00", "Onboarding in Hamburg or hardware in Munich", question,
            answer = listOf(e("todo", "Can you let us know by Saturday 19 December whether you are joining us in Hamburg for the onboarding session or whether we should send your hardware package to your address in Munich?",
                "Let them know about onboarding or hardware", label = "answer", who = "others", due = "2026-12-19"))))
        for (owner in listOf(true, false)) thread(asking, owner = { _, _ -> owner }) {
            mail(1, "2026-12-18T12:00:00+01:00")
            val step = dao.entriesOnce(id).single { it.kind == "step" }
            assertEquals(if (owner) "person" else "them", step.who)
            assertEquals(owner, state().next!!.yours)
            assertEquals("the decision model gets the sentence and the task", listOf("Can you let us know by Saturday 19 December whether you are joining us in Hamburg for the onboarding session or whether we should send your hardware package to your address in Munich?" to "Let them know about onboarding or hardware"), owned)
        }
    }

    @Test fun onlyTheStepThatANewOneWouldReplaceIsAskedAbout() {
        val old = step("Back up the bike computer").copy(id = 1)
        assertEquals(1, FolderState.again(listOf(step("Save the data first", at = 2)), listOf(old)).size)
        assertEquals("the same words need no model", 0, FolderState.again(listOf(step("back up the bike computer!", at = 2)), listOf(old)).size)
        assertEquals("two steps of one side in a mail", 0, FolderState.again(listOf(step("Save the data first", at = 2), step("Bring the receipt", at = 2)), listOf(old)).size)
        assertEquals("theirs and yours", 0, FolderState.again(listOf(step("Save the data first", at = 2).copy(who = "them")), listOf(old)).size)
        assertEquals("what the person wrote", 0, FolderState.again(listOf(step("Save the data first", at = 2)), listOf(old.copy(fix = FolderEntry.MINE))).size)
        assertEquals("one that is replaced", 0, FolderState.again(listOf(step("Save the data first", at = 2)), listOf(old.copy(replacedBy = 7))).size)
    }
}
