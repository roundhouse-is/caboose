package app.caboose.folders

import app.caboose.mail.MailToolException
import app.caboose.mail.MsgId
import app.caboose.net.RhException
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZonedDateTime

/** The reminders and the follow-up mail of the claim in folders.json. */
class FolderRemindTest {
    private val base = FolderCasesTest()
    private fun JsonObject.s(k: String) = base.run { s(k) }
    private fun JsonObject.l(k: String) = base.run { l(k) }
    private val cases = base.doc["reminders"]!!.jsonObject; private val more = cases.l("mails"); private val follow = base.doc["followup"]!!.jsonObject
    private val all = base.ten + base.doc.l("later") + base.doc.l("follow") + more
    private fun at(s: String): ZonedDateTime = LocalDateTime.parse(s).atZone(base.zone)
    private fun ms(z: ZonedDateTime) = z.toInstant().toEpochMilli()

    /** The folder as [c] has it. */
    private fun state(c: JsonObject): FolderState {
        fun names(k: String) = c[k]?.jsonArray?.map { it.jsonPrimitive.content }.orEmpty()
        val came = names("came")
        val kept = ms(at("2027-01-01T12:00"))
        val mails = all.mapIndexedNotNull { i, m ->
            val r = base.row(i + 1L, m); val late = r.at + 600_000
            if (m.s("id") in came) r.copy(place = if (m.s("id") in names("waits")) FolderMail.WAITS else FolderMail.IN, foundAt = late, readAt = late)
            else r.copy(place = FolderMail.IN, readAt = kept).takeIf { i < base.ten.size && m.s("place") == "in" }
        }
        var l = listOf<FolderEntry>(); var n = 0L
        for (m in mails.filter { it.place == FolderMail.IN }.sortedBy { it.at }) l = FolderState.settle(l + base.entries(m.id, all[(m.id - 1).toInt()]).map { it.copy(id = ++n) }, mails, base.zone) { a, b -> if ("same" in c) a.words == b.words else null }
        return FolderState(mails, FolderState.settle(base.claimDone(mails, l), mails, base.zone) { a, b -> if ("same" in c) a.words == b.words else null }, base.zone)
    }

    @Test fun eachReminderComesInItsTimeAndWords() {
        for (c in cases.l("cases")) {
            val s = state(c); val now = at(c.s("at")); val seen = ms(at(c.s("seen").ifEmpty { "2027-01-01T12:00" }))
            // The case names what it is about, and the app knows it by the entry or the days.
            val plain = FolderRemind(s, FolderTold(), seen, now).all
            fun about(k: String) = plain.first { it.about.startsWith(k) }.about
            fun days(k: String) = c[k]?.jsonObject?.entries.orEmpty().associate { (a, d) -> a.split(' ').let { w -> about(w[0]) + w.drop(1).joinToString("") { ":$it" } } to d.jsonPrimitive.content }
            val r = FolderRemind(s, FolderTold(off = c["off"]?.jsonPrimitive?.boolean == true, said = days("said"), moved = days("moved")), seen, now)
            assertEquals(c.s("about"), c["lines"]!!.jsonArray.map { it.jsonPrimitive.content }, r.lines(r.notice))
            assertEquals(c.s("about") + ", what waits", c["stands"]?.jsonArray?.map { it.jsonPrimitive.content }.orEmpty(), r.waiting.map(r::words).distinct())
            assertEquals(c.s("about") + ", next", c.s("next"), r.next?.toLocalDateTime()?.toString().orEmpty())
            fun say(k: String, n: Ahead.Say?) { if (k in c) assertEquals(c.s("about") + ", $k", c[k]!!.jsonArray.map { it.jsonPrimitive.content }, listOfNotNull(n?.title) + n?.text.orEmpty().lines().filter { it.isNotEmpty() }) }
            say("evening", Ahead.eveningOf(r.ahead, now.toLocalDate().plusDays(1), base.zone)); say("go", Ahead.go(r.ahead, now))
        }
    }

    /** The iPhone has to plan them, and a plan holds only when nothing else is said here. */
    @Test fun whatIsAheadComesOneAfterTheOther() {
        for (c in cases.l("ahead")) {
            val s = state(c); val seen = ms(at(c.s("seen").ifEmpty { "2027-01-01T12:00" })); var now = at(c.s("at")); var told = FolderTold(); val got = mutableListOf<Pair<String, List<String>>>()
            while (got.size < 9) {
                now = FolderRemind(s, told, seen, now).next ?: break
                val r = FolderRemind(s, told, seen, now); got += "${now.toLocalDateTime()}" to r.lines(r.notice); told = told.say(r.notice.map { it.key }, now.toLocalDate()).copy(day = "${now.toLocalDate()}")
            }
            assertEquals(c.s("about"), c.l("notices").map { it.s("at") to it["lines"]!!.jsonArray.map { l -> l.jsonPrimitive.content } }, got)
        }
    }

    @Test fun aDayOfACardIsNotSaidAgain() {
        val c = cases.l("cases").first { it.s("about") == "The day before the last day" }; val s = state(c); val now = at(c.s("at"))
        fun lines(cards: Set<String>) = FolderRemind(s, FolderTold(), 0, now, cards).let { r -> r.lines(r.notice.filter { it.kind == Nudge.Kind.Turn }) }
        assertEquals(1, lines(emptySet()).size); assertEquals(1, lines(setOf("step:2027-01-06", "appointment:2027-01-05")).size); assertEquals(emptyList<String>(), lines(setOf("step:2027-01-05")))
    }

    private fun FolderCasesTest.Follow.day(s: String) { time = ms(at(s)) }
    private suspend fun FolderCasesTest.Follow.care() = FolderCare(work)
    private suspend fun FolderCasesTest.Follow.lines(out: Boolean = false) = care().notice(id, out)?.lines
    private suspend fun FolderCasesTest.Follow.told() = FolderTold.of(dao.one(id)!!)

    @Test fun thereIsOneNoticeADay() = base.following {
        day("2027-01-04T08:00"); assertNull(lines()); day("2027-01-04T09:00"); assertEquals(1, lines()!!.size); assertNull("said", lines())
        add("moved"); time += FolderWork.LOOK_MS; work.look(id); work.read(id)
        assertNull("the rest waits", lines())
        val n = care().notice(id, out = true)!!; assertTrue("or goes into the notice that is out, without a sound", n.quiet); assertEquals(2, n.lines.size)
        day("2027-01-05T09:00"); assertEquals(listOf("Say yes or no to the repair of the hinge today"), lines())
    }

    @Test fun whatWaitedIsSaidOnTheNextDay() = base.following {
        day("2027-01-04T09:00"); lines(); add("moved"); time += FolderWork.LOOK_MS; work.look(id); work.read(id); assertNull(lines())
        assertEquals("2027-01-05T07:00", care().next(id)!!.toLocalDateTime().toString()); day("2027-01-05T07:00")
        assertEquals(listOf("Say yes or no to the repair of the hinge today", "New date: Thursday 14 January 2027, Repair ready"), lines())
    }

    @Test fun aNoticeIsNotLostAtNightOrWhenTheFolderIsClosed() = base.following {
        day("2027-01-04T23:00"); assertNull(lines()); FolderTold.of(dao.one(id)!!).let { assertTrue(it.day.isEmpty() && it.said.isEmpty() && it.out.isEmpty()) }
        day("2027-01-05T10:00"); dao.setState(id, Folder.CLOSED); assertNull(lines()); assertNull(care().next(id)); dao.setState(id, Folder.KEPT); assertNotNull(lines())
    }

    @Test fun doneTurnsTheStepAndCanBeTakenBack() = base.following {
        day("2027-01-04T09:00"); lines(); time += 60_000; val e = care().done(id)!!
        assertFalse(state().next!!.yours); assertTrue(told().out.isEmpty()); assertNull("there is nothing to be done twice", care().done(id))
        day("2027-01-05T09:00"); assertNull(lines())
        work.untell(id, listOf(e)); assertTrue(state().next!!.yours); assertNotNull(lines())
    }

    /** On its last day the evening is what is left, and in the evening it is tomorrow. */
    @Test fun laterComesBackTomorrowAndOnTheLastDayInTheEvening() = base.following {
        day("2027-01-04T09:00"); val n = care().notice(id, false)!!; assertTrue(n.canMove); care().later(id); assertTrue(told().out.isEmpty())
        assertEquals("2027-01-05T09:00", care().next(id)!!.toLocalDateTime().toString()); day("2027-01-05T09:00"); assertNotNull(lines()); care().later(id)
        assertEquals("2027-01-05T18:00", care().next(id)!!.toLocalDateTime().toString())
        assertEquals("the row is away until then", "2027-01-06", "${told().hidden(n.lead.about, at("2027-01-05T17:59").toLocalDateTime())}")
        day("2027-01-05T17:59"); assertNull(lines())
        day("2027-01-05T18:00"); assertEquals("a second notice that day, as the person asked", listOf("Say yes or no to the repair of the hinge today"), lines()); assertNull("once", lines())
        care().later(id); assertEquals("2027-01-06T09:00", care().next(id)!!.toLocalDateTime().toString())
        day("2027-01-06T09:00"); assertEquals(listOf("Say yes or no to the repair of the hinge, was due yesterday"), lines())
        day("2027-01-07T09:00"); assertNull(lines())
    }

    /** A folder that was told by an earlier version says its last day all the same, and nothing of the day before again. */
    @Test fun whatAnEarlierVersionSaidIsNotSaidAgain() = base.following {
        day("2027-01-04T09:00"); lines(); val before = told(); day("2027-01-04T15:00"); care().tell(id) { it.copy(day = "") }; assertNull("${before.said}", lines())
        day("2027-01-05T09:00"); assertNotNull(lines())
    }

    @Test fun whatThePageShowedNeedsNoNotice() = base.following {
        day("2027-01-04T09:00"); care().seen(id); assertNull(lines()); day("2027-01-05T09:00"); assertNotNull(lines())
    }

    @Test fun aNoticeThatWasOutComesBackAfterARestart() = base.following {
        day("2027-01-04T09:00"); val n = care().notice(id, false)!!; time += 3_600_000
        val l = care().lost(id)!!; assertEquals(n.lines, l.lines); assertTrue(l.quiet)
        day("2027-01-05T08:00"); assertNull("its day is over", care().lost(id)); day("2027-01-04T10:00"); care().tell(id) { it.copy(out = emptyList()) }; assertNull("swiped away", care().lost(id))
    }

    private val good = follow.l("cases")[0].s("text")
    /** The claim with the answer of the person, on the day after the promised one. */
    private fun silent(vararg says: String, test: suspend FolderCasesTest.Follow.() -> Unit) = base.following {
        add("answer"); time += 2 * 86_400_000L; work.look(id); work.read(id); day("2027-01-12T09:00"); model.says.clear(); model.says += says; model.asked.clear(); test()
    }

    @Test fun aWaitCallsNobodyAndItsMailIsWrittenOnce() = silent(good) {
        assertNull(lines()); assertNull(care().next(id)); assertTrue(model.asked.isEmpty())
        care().prepare(id); assertNotNull(told().draft); assertEquals("it is no notice of the day", "", told().day); assertNull(lines())
        val asked = model.asked.size; care().prepare(id); assertEquals(asked, model.asked.size)
    }

    @Test fun noMailIsWrittenWhenTheAnswerCame() = silent(good) {
        add("moved"); work.look(id); care().prepare(id); assertNull("it is not read yet", told().draft)
        assertNull(lines()); work.read(id); assertEquals("only the new date", listOf("New date: Thursday 14 January 2027, Repair ready"), lines())
    }

    @Test fun aServerThatWritesNothingIsNotAskedAllDay() = silent("Pay 17 euros.", "Pay 17 euros.") {
        care().prepare(id); assertNull(told().draft); care().prepare(id); assertEquals(2, model.asked.size)
    }

    @Test fun aFollowUpSaysOnlyWhatTheFolderHas() {
        for (c in follow.l("cases")) silent(c.s("text"), "no") {
            val ok = c["taken"]!!.jsonPrimitive.boolean
            try {
                val d = care().draft(id)!!; assertTrue(c.s("about"), ok); assertTrue(follow.s("number") in d.body); assertEquals(1, Regex(follow.s("number")).findAll(d.body).count())
                assertEquals(follow.s("to"), d.to); assertEquals(follow.s("subject"), d.subject); assertEquals(follow.s("answers"), dao.mailsOnce(id).single { it.id == d.mail }.messageId)
                assertEquals("it is written once", d, care().draft(id)); assertEquals(1, model.asked.size)
            } catch (e: RhException) { assertFalse(c.s("about"), ok); assertEquals("asked once more", 2, model.asked.size) }
        }
    }

    @Test fun theFollowUpNamesTheOtherSideOfTheFolder() = silent(good) {
        val s = FolderState(dao.mailsOnce(id), dao.entriesOnce(id), base.zone)
        assertEquals("Kestrel Laptops", s.other); assertNull(FolderState(emptyList(), emptyList(), base.zone).other)
        assertEquals("Ask Kestrel Laptops for news", FolderRemind.askTitle(s.other)); assertEquals("Ask for news", FolderRemind.askTitle(null))
    }

    @Test fun aMailThatWaitsOrWasForgedIsNeverAnswered() = silent(good) {
        val l = dao.mailsOnce(id); assertNotNull(FolderFollow.answered(l))
        assertNull(FolderFollow.answered(l.map { if (it.own) it else it.copy(failed = true) })); assertNull(FolderFollow.answered(l.map { it.copy(place = FolderMail.WAITS) }))
        val other = l.first { !it.own && it.place == FolderMail.IN }.copy(id = 999, sender = "someone@elsewhere.example", at = Long.MAX_VALUE, byPerson = false, messageId = "<new@mail.example>")
        assertEquals("one that came in by a rule is not written to", follow.s("to"), FolderFollow.answered(l + other)!!.sender)
    }

    @Test fun aSentFollowUpStartsTheWaitAnew() = silent(good) {
        val d = care().draft(id)!!; val call = care().call(id, d)
        assertEquals(follow.s("to"), call.s("to")); assertEquals("${MsgId("1", "inbox", 10)}", call.s("reply_to_id"))
        care().sent(id, d, "<f@mail.example>"); care().sent(id, d, "<f@mail.example>")
        assertEquals(1, dao.mailsOnce(id).count { it.messageId == "<f@mail.example>" && it.own && it.place == FolderMail.IN }); assertNull(told().draft); assertNull(lines())
        assertNull("and calls nobody", care().next(id))
    }

    @Test fun aMailWhoseAccountIsGoneCannotBeAnswered() = silent(good) {
        val d = care().draft(id)!!; dao.mails.replaceAll { _, m -> m.copy(account = "9") }
        try { care().call(id, d); fail("it has to be said") } catch (e: MailToolException) { assertEquals("The mailbox of this folder is no longer on this phone.", e.message) }
    }

    @Test fun aMailboxIsSearchedOnlyWhenSomethingCame() {
        val a = Mark.next(emptyMap(), mapOf("1" to "5:10"), 100); assertTrue(Mark.stale(a, setOf("1"), 50, 100)); assertFalse(Mark.stale(a, setOf("1"), 100, 200))
        val b = Mark.next(a, mapOf("1" to "5:10"), 200); assertEquals(a, b); val c = Mark.next(b, mapOf("1" to "5:11"), 300); assertTrue(Mark.stale(c, setOf("1"), 200, 300))
        assertFalse("one that did not answer says nothing", Mark.stale(c, emptySet(), 200, 300)); assertTrue("a server without marks is searched each time", Mark.stale(Mark.next(c, mapOf("1" to ""), 400), setOf("1"), 350, 400))
        assertTrue("the clock was set back", Mark.stale(a, setOf("1"), 500, 200))
    }

    @Test fun whatWasSaidIsKeptWithTheFolder() {
        val t = FolderTold().say(listOf("a", "b"), java.time.LocalDate.parse("2027-01-04")).move("c", java.time.LocalDate.parse("2027-01-05"))
        assertEquals(t, FolderTold.of(Folder(name = "x", createdAt = 0, told = FolderTold.write(t)))); assertEquals(FolderTold(), FolderTold.of(Folder(name = "x", createdAt = 0, told = "{")))
        var m = t; repeat(100) { m = m.say(listOf("k$it"), java.time.LocalDate.parse("2027-01-04")) }; assertEquals(40, m.said.size); assertTrue("k99" in m.said)
        assertEquals("the first day counts", "2027-01-04", t.say(listOf("a"), java.time.LocalDate.parse("2027-01-09")).said["a"])
    }
}
