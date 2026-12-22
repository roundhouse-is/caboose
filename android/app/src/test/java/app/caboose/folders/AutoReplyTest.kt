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

    private fun JsonObject.s(k: String) = this[k]?.jsonPrimitive?.contentOrNull.orEmpty()
    private fun JsonObject.l(k: String) = this[k]!!.jsonArray.map { it.jsonObject }
    private fun JsonObject.all(k: String) = this[k]!!.jsonArray.map { a -> a.jsonArray.map { it.jsonPrimitive.content } }
    private fun words(o: JsonObject, k: String) = o[k]!!.jsonArray.map { it.jsonPrimitive.content }
    private fun ms(s: String) = OffsetDateTime.parse(s).toInstant().toEpochMilli()
    private fun held(e: FolderEntry) = e.value.ifEmpty { e.words }
    private fun pairs(l: List<FolderEntry>) = l.map { listOf(it.kind, held(it)) }

    private fun row(id: Long, m: JsonObject) = FolderMail(id = id, folderId = 1, account = "1", box = "all", uid = id, messageId = m.s("messageId"), sender = m.s("from"),
        senderName = m.s("name"), subject = m.s("subject"), at = ms(m.s("date")), text = m.s("text"), auto = m["auto"]!!.jsonPrimitive.boolean, place = FolderMail.IN, readAt = 1)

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
        return FolderState(mails, kept, zone)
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
            assertTrue("$about: ${s.own()}", s.own().startsWith("Your turn: "))
            assertTrue("$about: nothing of the page is in doubt", s.timeline.all { it.sure })
        }
    }

    @Test fun aFolderThatAlreadyHoldsSuchAStepIsPutRightWhenSettledAgain() {
        val o = doc.getValue("old").jsonObject
        val mails = listOf(row(1, visit), row(2, replies.first()))
        fun entry(x: JsonObject) = FolderEntry(id = x["id"]!!.jsonPrimitive.long, kind = x.s("kind"), label = x.s("label"), words = x.s("words"), value = x.s("value"), who = x.s("who"),
            due = x.s("due"), quote = x.s("quote"), sourceId = x["sourceId"]!!.jsonPrimitive.long, at = ms(x.s("at")), replacedBy = (x["replacedBy"] as? JsonPrimitive)?.longOrNull)
        val settled = FolderState.settle(o.l("entries").map(::entry), mails, zone)
        assertNull("the visit is no longer replaced by the automatic reply", settled.single { it.id == 1L }.replacedBy)
        val s = FolderState(mails, settled, zone)
        assertEquals(o.s("next"), s.next?.words); assertTrue(s.next?.yours == true)
        assertEquals(words(o, "open"), s.openSteps.map { it.words })
        assertTrue("the step of the automatic reply is no card", s.stepCards.none { it.id == 2L })
        val timeline = s.timeline.map { it.words }
        for (w in words(o, "has")) assertTrue("$w not in $timeline", w in timeline)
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
        val s = FolderState(mails, kept, zone)
        assertEquals(r.s("next"), s.next?.words); assertTrue(s.next?.yours == true)
        assertEquals(words(r, "open"), s.openSteps.map { it.words })
    }

    @Test fun aStepHasAProperWordInTheCard() {
        for (c in doc.l("card")) {
      val entries = c.l("entries").map { e -> FolderEntry(kind = e.s("kind"), label = e.s("label"), words = e.s("words"), value = e.s("value"), quote = e.s("quote")) }
            assertEquals(c.s("about"), c.all("rows"), MailCard.of(entries).rows.map { listOf(it.label, it.value) })        }
    }

    @Test fun theReaderIsToldWhenAMailIsAnAutomaticReply() {
        val auto = row(2, replies.first())
        assertTrue(FolderRead.input("New job", listOf(FolderRead.Piece(auto, auto.text)), zone).contains("auto=\"true\""))
        assertFalse(FolderRead.input("New job", listOf(FolderRead.Piece(row(1, visit), visit.s("text"))), zone).contains("auto="))
        assertTrue(FolderRead.entries("English").contains("automatic reply"))
    }
}
