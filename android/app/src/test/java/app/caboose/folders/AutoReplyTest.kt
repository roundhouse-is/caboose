package app.caboose.folders

import app.caboose.mail.MailCard
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import java.time.OffsetDateTime
import java.time.ZoneId

/** The automatic replies of `auto-reply.json`, which the iPhone app reads too. */
class AutoReplyTest {
    private val doc = Json.parseToJsonElement(javaClass.getResource("/auto-reply.json")!!.readText()).jsonObject
    private val zone = ZoneId.of(doc.s("zone"))
    private val visit = doc.getValue("visit").jsonObject
    private val replies = doc.l("replies")
    /** The day the page is read on: the mails are of December 2026, so the absence until 4 January 2027 still stands. */
    private val today = java.time.LocalDate.of(2026, 12, 21)

    private fun JsonObject.s(k: String) = this[k]?.jsonPrimitive?.contentOrNull.orEmpty()
    private fun JsonObject.l(k: String) = this[k]!!.jsonArray.map { it.jsonObject }
    private fun JsonObject.all(k: String) = this[k]!!.jsonArray.map { a -> a.jsonArray.map { it.jsonPrimitive.content } }
    private fun words(o: JsonObject, k: String) = o[k]!!.jsonArray.map { it.jsonPrimitive.content }
    private fun ms(s: String) = OffsetDateTime.parse(s).toInstant().toEpochMilli()
    private fun held(e: FolderEntry) = e.value.ifEmpty { e.words }
    private fun pairs(l: List<FolderEntry>) = l.map { listOf(it.kind, held(it)) }

    private fun row(id: Long, m: JsonObject) = FolderMail(id = id, folderId = 1, account = "1", box = "all", uid = id, messageId = m.s("messageId"), sender = m.s("from"),
        senderName = m.s("name"), subject = m.s("subject"), refs = m.s("references"), at = ms(m.s("date")), text = m.s("text"), auto = m["auto"]!!.jsonPrimitive.boolean, place = FolderMail.IN, readAt = 1)

    /** What a model that returns the entries of [m] answered for its one mail. */
    private fun answer(m: JsonObject) = buildJsonObject { put("entries", JsonArray(m.l("entries").map { JsonObject(it + ("mail" to JsonPrimitive("1"))) })) }.toString()

    private fun entries(m: JsonObject, id: Long = 1) = FolderRead.parsed(answer(m), listOf(FolderRead.Piece(row(id, m), m.s("text"))), zone)!!

    /** The visit read, then each of [more] mails read in turn and settled as the folder does it. */
    private fun page(vararg more: Pair<JsonObject, Long>): FolderState {
        var mails = listOf(row(1, visit))
        var n = 0L
        var kept = entries(visit).map { it.copy(id = ++n) }
        kept = FolderState.settle(kept, mails, zone)
        for ((m, id) in more) {
            mails = mails + row(id, m)
            kept = FolderState.settle(kept + entries(m, id).map { it.copy(id = ++n) }, mails, zone)
        }
        return FolderState(mails, kept, zone, today)
    }

    @Test fun anAutomaticReplyAddsNoStepAndTheVisitStaysThePersonsTurn() {
        // A visit is known by its appointment, which the reading gives for the same mail.
        for (r in replies) {
            val about = r.s("about")
            // Only the absence and the stand-in are kept of it: no step, no promise.
            assertEquals(about, r.all("kept"), pairs(entries(r, 2)))
            val s = page(r to 2L)
            assertEquals(about, r.s("next"), s.next?.words)
            assertTrue(about, s.next?.yours == true)
            assertEquals(about, words(r, "open"), s.openSteps.map { it.words })
            val timeline = s.timeline.map { it.words }
            for (w in words(r, "has")) assertTrue("$about: $w not in $timeline", w in timeline)
            assertTrue("$about: the stand-in is a person of the folder", s.people.any { it.value == "standby@quillon.example" })
            assertEquals("$about: away as information", r.all("away"), s.away.map { listOf(it.first, it.second?.toString().orEmpty()) })
            // The whole line, not only its start: one date, and the event's own words, in whichever language the reply came.
            assertEquals(about, r.s("own"), s.own())
        }
    }

    @Test fun aNoticeThatAProgramSentKeepsItsStepsAndDays() {
        for (m in doc.l("notices")) {
            val about = m.s("about")
            assertEquals(about, m.all("kept"), pairs(entries(m, 2)))
            val s = page(m to 2L)
            assertEquals(about, words(m, "open"), s.openSteps.map { it.words })
            assertEquals(about, m.s("due"), s.openSteps.firstOrNull { e -> e.sourceId == 2L }?.due.orEmpty())
            assertEquals(about, m.all("kept").filter { it[0] == "deadline" }.map { it[1] }, s.promisedAll.map { it.value })
            assertEquals(about, m.all("away"), s.away.map { listOf(it.first, it.second?.toString().orEmpty()) })
        }
    }

    @Test fun aStepThatThePersonCorrectedOrConfirmedIsShown() {
        val mails = listOf(row(1, visit), row(2, replies.first()))
        val step = FolderEntry(id = 5, kind = "step", words = "Wait for the stand-in", who = "them", quote = "please contact standby@quillon.example", sourceId = 2, at = mails[1].at)
        // The reading said that the reply is about an absence.
        val away = FolderEntry(id = 9, kind = "event", label = FolderEntry.AWAY, words = "HR is away", quote = "I am out of office until 4 January.", sourceId = 2, at = mails[1].at)
        fun cards(e: FolderEntry) = FolderState(mails, FolderState.settle(listOf(e, away), mails, zone), zone, today).stepCards.map { it.id }
        assertEquals("as the reply gave it", emptyList<Long>(), cards(step))
        assertEquals("corrected", listOf(5L), cards(step.copy(fix = FolderEntry.MINE, fixedAt = step.at, was = "Contact the stand-in")))
        assertEquals("confirmed", listOf(5L), cards(step.copy(confirmed = true, doubt = FolderEntry.COMPARE)))
    }

    @Test fun aHiddenStepTakesNoPlaceOnThePageBeforeTheFolderIsSettled() {
        val mails = listOf(row(1, visit), row(2, replies.first()))
        val theirs = FolderEntry(id = 2, kind = "step", words = "Contact the stand-in", who = "them", quote = "please contact standby@quillon.example", sourceId = 2, at = mails[1].at)
        val yours = FolderEntry(id = 1, kind = "step", words = "Come to the office", who = "person", quote = "Come to the office", sourceId = 1, at = mails[0].at, replacedBy = 2)
        // The reading said that the reply is about an absence.
        val away = FolderEntry(id = 9, kind = "event", label = FolderEntry.AWAY, words = "HR is away", quote = "I am out of office until 4 January.", sourceId = 2, at = mails[1].at)
        val s = FolderState(mails, listOf(yours, theirs, away), zone, today)
        assertEquals("the page has its step at once", listOf(1L), s.stepCards.map { it.id })
        assertNull("the hidden step holds in place of nothing", s.changed(yours))
    }

    @Test fun aFolderThatAlreadyHoldsSuchAStepIsPutRightWhenSettledAgain() {
        val o = doc.getValue("old").jsonObject
        val mails = listOf(row(1, visit), row(2, replies.first()))
        fun entry(x: JsonObject) = FolderEntry(id = x["id"]!!.jsonPrimitive.long, kind = x.s("kind"), label = x.s("label"), words = x.s("words"), value = x.s("value"), who = x.s("who"),
            due = x.s("due"), quote = x.s("quote"), sourceId = x["sourceId"]!!.jsonPrimitive.long, at = ms(x.s("at")), replacedBy = (x["replacedBy"] as? JsonPrimitive)?.longOrNull)
        val settled = FolderState.settle(o.l("entries").map(::entry), mails, zone)
        assertNull("the visit is no longer replaced by the automatic reply", settled.single { it.id == 1L }.replacedBy)
        val s = FolderState(mails, settled, zone, today)
        assertEquals(o.s("next"), s.next?.words); assertTrue(s.next?.yours == true)
        assertEquals(words(o, "open"), s.openSteps.map { it.words })
        val timeline = s.timeline.map { it.words }
        for (w in words(o, "has")) assertTrue("$w not in $timeline", w in timeline)
        assertEquals(o.s("own"), s.own())
    }

    @Test fun aRealAnswerFromTheSamePersonStillMovesTheTurn() {
        // The automatic reply first, then the real answer of the same sender: only the real one gives a step.
        val r = doc.getValue("real").jsonObject
        val mails = listOf(row(1, visit), row(2, replies.first()), row(3, r))
        var n = 0L
        var kept = entries(visit).map { it.copy(id = ++n) }
        kept = FolderState.settle(kept, mails.take(1), zone)
        kept = FolderState.settle(kept + entries(replies.first(), 2).map { it.copy(id = ++n) }, mails.take(2), zone)
        kept = FolderState.settle(kept + entries(r, 3).map { it.copy(id = ++n) }, mails, zone)
        val s = FolderState(mails, kept, zone, today)
        assertEquals(r.s("next"), s.next?.words); assertTrue(s.next?.yours == true)
        assertEquals(words(r, "open"), s.openSteps.map { it.words })
    }

    @Test fun aStepHasAProperWordInTheCard() {
        for (c in doc.l("card")) {
      val entries = c.l("entries").map { e -> FolderEntry(kind = e.s("kind"), label = e.s("label"), words = e.s("words"), value = e.s("value"), quote = e.s("quote")) }
            assertEquals(c.s("about"), c.all("rows"), MailCard.of(entries).rows.map { listOf(it.label, it.value) })        }
    }

    /** The mail of [m], kept as the folder has it, with the entries that its reading gave, numbered from [from]. */
    private fun settled(mails: List<FolderMail>, kept: List<FolderEntry>, m: JsonObject, id: Long, from: Long, on: java.time.LocalDate = today): Pair<List<FolderEntry>, FolderState> {
        val all = mails + row(id, m)
        val l = FolderState.settle(kept + entries(m, id).mapIndexed { i, e -> e.copy(id = from + i) }, all, zone)
        return l to FolderState(all, l, zone, on)
    }

    @Test fun theSamePageWhateverTheOrderOfTheEntries() {
        // The both-language reply gives two events of one absence, and the DAO gives the newest first: the page has to be the same either way.
        val r = replies.last()
        val mails = listOf(row(1, visit), row(2, r))
        val kept = entries(visit).map { it.copy(id = 1) } + entries(r, 2).mapIndexed { i, e -> e.copy(id = 2L + i) }
        // As the folder reads it back: settled, then given in the order of the query, newest first.
        val settled = FolderState.settle(kept, mails, zone)
        val first = FolderState(mails, settled, zone, today); val backwards = FolderState(mails, settled.reversed(), zone, today)
        assertEquals(r.s("about"), first.away, backwards.away)
        assertEquals(r.s("about"), first.own(), backwards.own())
        // The older event of the mail is the one shown, whatever the order it comes in.
        assertTrue(r.s("about"), first.away.single().first.startsWith("HR is away"))
    }

    @Test fun eachPersonAndDayIsItsOwnLineAndAnOldOneIsDropped() {
        // Two automatic replies, in English and in German, from two people away until the same day: two lines.
        val en = replies.first()
        val de = JsonObject(replies[1] + ("from" to JsonPrimitive("it@quillon.example")) + ("name" to JsonPrimitive("Quillon IT")))
        var mails = listOf(row(1, visit))
        var kept = FolderState.settle(entries(visit).map { it.copy(id = 1) }, mails, zone)
        for ((m, id) in listOf(en to 2L, de to 3L)) {
            val pair = settled(mails, kept, m, id, (kept.maxOfOrNull { it.id } ?: 0) + 1); mails += row(id, m); kept = pair.first
        }
        val both = FolderState(mails, kept, zone, today)
        assertEquals("two people, two lines", listOf("Die Personalabteilung ist bis 4. Januar abwesend", "HR is away until 4 January"), both.away.map { it.first })

        // On the day after, an absence whose day has passed is no longer shown.
        assertTrue("nothing is away after the day", FolderState(mails, kept, zone, java.time.LocalDate.of(2027, 1, 5)).away.isEmpty())

        // A later real mail from one sender ends that one's absence, and only that one's.
        val later = mails + row(4, doc.getValue("real").jsonObject)
        val now = FolderState(later, kept, zone, today).away.map { it.first }
        assertFalse("a real mail from HR ends its absence", "HR is away until 4 January" in now)
        assertTrue("the other person is still away", "Die Personalabteilung ist bis 4. Januar abwesend" in now)
        // An automatic reply says nothing new about it.
        assertEquals("an automatic reply ends nothing", both.away, FolderState(mails + row(4, JsonObject(replies.first() + ("date" to JsonPrimitive("2026-12-20T10:00:00+01:00")))), kept, zone, today).away)
    }

    @Test fun aStepOfTheOtherSideReplacesOnlyTheSameTaskOrOneThatIsDone() {
        val mails = listOf(row(1, visit), row(2, replies.first()))
        val at = mails[0].at
        fun step(id: Long, who: String, words: String, due: String = "") = FolderEntry(id = id, kind = "step", words = words, who = who, due = due, quote = words, sourceId = 1, at = at + id)
        val older = step(1, "person", "Send the photos")
        val newer = step(2, "them", "We received the photos")
        // Without a word of the decision model a newer step of the other side says nothing about the older one.
        assertEquals(null, FolderState.settle(listOf(older, newer), mails, zone).single { it.id == 1L }.replacedBy)
        assertEquals("only when it is the same task", 2L, FolderState.settle(listOf(older, newer), mails, zone) { a, b -> a.id == 1L && b.id == 2L }.single { it.id == 1L }.replacedBy)
        // The reverse holds too: the person's newer step takes the other side's only when it is the same task.
        assertEquals(null, FolderState.settle(listOf(newer.copy(id = 1), older.copy(id = 2)), mails, zone).single { it.id == 1L }.replacedBy)
        // A newer step of the same side still takes the place of an older one.
        assertEquals(2L, FolderState.settle(listOf(older, older.copy(id = 2, at = older.at + 1)), mails, zone).single { it.id == 1L }.replacedBy)
    }

    @Test fun anAutomaticReplyIsNoAnswerAndNoSourceForAReply() {
        // The person kept the mail themselves, so only its being automatic decides.
        val auto = row(2, replies.first()).copy(byPerson = true)
        val step = FolderEntry(id = 9, kind = "step", label = "answer", words = "Say yes", who = "person", quote = auto.text, sourceId = 2, at = auto.at, reply = true)
        val read = entries(replies.first(), 2).mapIndexed { i, e -> e.copy(id = i + 1L) }
        assertNull("no follow-up to somebody who is away", FolderFollow.answered(listOf(auto), read))
        assertNull("an automatic reply asks no reply", FolderReply.source(FolderState(listOf(auto), read + step, zone, today), step))
        val ticket = row(4, doc.l("notices")[1]).copy(byPerson = true); val asks = entries(doc.l("notices")[1], 4).single { it.kind == "step" }.copy(id = 9, reply = true)
        assertEquals("a question of a ticket system can be answered", 4L, FolderReply.source(FolderState(listOf(ticket), listOf(asks), zone, today), asks)?.id)
        assertEquals("and be asked for news", 4L, FolderFollow.answered(listOf(ticket), listOf(asks))?.id)
        val notice = row(5, doc.l("notices")[0]).copy(byPerson = true)
        assertEquals("a notice that answers nothing can be asked for news", 5L, FolderFollow.answered(listOf(notice))?.id)
        val real = row(3, doc.getValue("real").jsonObject).copy(byPerson = true)
        assertEquals("a real mail still does", real.id, FolderFollow.answered(listOf(real))?.id)
    }

    @Test fun theReaderIsToldWhenAMailIsAnAutomaticReply() {
        val auto = row(2, replies.first())
        assertTrue(FolderRead.input("New job", listOf(FolderRead.Piece(auto, auto.text)), zone).contains("auto=\"true\""))
        assertFalse(FolderRead.input("New job", listOf(FolderRead.Piece(row(1, visit), visit.s("text"))), zone).contains("auto="))
        assertTrue(FolderRead.entries("English").contains("automatic reply"))
    }
}
