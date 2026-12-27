package app.caboose.folders

import app.caboose.calendar.MomentCard
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

/** A booking without its time, from missing-time.json, which the iPhone app reads too. */
class MissingTimeTest {
    private val doc = Json.parseToJsonElement(javaClass.getResource("/missing-time.json")!!.readText()).jsonObject
    private val zone = ZoneId.of(doc.s("zone"))
    private fun JsonObject.s(k: String) = this[k]?.jsonPrimitive?.content.orEmpty()
    private fun JsonObject.o(k: String) = this[k]!!.jsonObject
    private fun JsonObject.l(k: String) = this[k]!!.jsonArray.map { it.jsonObject }
    private fun entry(e: JsonObject, id: Long, at: Long, leg: JsonObject) = FolderEntry(id = id, folderId = 1, kind = Leg.KIND, value = e.s("value"), quote = e.s("quote"), sourceId = id, at = at, plan = leg.toString())
    private fun mail(o: JsonObject, id: Long, at: Long) = FolderMail(id = id, folderId = 1, account = "1", box = "all", uid = id, sender = "tickets@nordvind.example", subject = "Your booking", at = at, text = o.s("text"), place = FolderMail.IN, readAt = at)

    @Test fun whatIsMissingAndWhatIsAsked() {
        for (c in doc.l("cases")) {
            val l = Leg.of(FolderEntry(kind = Leg.KIND, quote = "", plan = c.o("leg").toString()))!!; val ask = MissingTime.of(l, c.s("start"), c.s("words")); val id = c.s("id")
            assertEquals("$id says", c.s("says"), ask?.says.orEmpty()); assertEquals("$id add", c.s("add"), ask?.spoken.orEmpty())
            assertEquals("$id question", c.s("question"), ask?.question.orEmpty()); assertEquals("$id whose", c.s("whose"), ask?.whose.orEmpty())
            assertEquals("$id edit", c.s("edit"), MissingTime.edit(l, c.s("words")))
            if (ask != null) assertEquals("$id saved", c.s("saved"), MissingTime.saved(l.type, LocalTime.of(9, 50)))
        }
    }

    @Test fun theWrittenTimeCountsEverywhere() = runBlocking {
        for (c in doc.l("written")) {
            val id = c.s("id"); val now = LocalDateTime.parse(c.s("now")).atZone(zone); val at = now.minusDays(9).toInstant().toEpochMilli(); val m = c.o("mail")
            val dao = FakeFolders(); val fid = dao.insert(Folder(name = "Lisbon", state = Folder.KEPT, kind = Folder.TRIP, createdAt = at, checkedAt = at, said = Folder.NONE))
            dao.insertMails(listOf(mail(m, 0, at).copy(folderId = fid))); val mid = dao.mailsOnce(fid).single().id
            dao.insertEntries(listOf(entry(m, 0, at, m.o("leg")).copy(folderId = fid, sourceId = mid)))
            val w = FolderWork(dao, { emptyList() }, { FolderModel(8_000) { _, _ -> "{}" } }, { now.toInstant().toEpochMilli() }, zone, "English")
            suspend fun state() = FolderState(dao.mailsOnce(fid), dao.entriesOnce(fid), zone)
            suspend fun card() = state().let { s -> MomentCard.of(FolderTrip.of(s, zone, 1)!!, AgreementTerms.of(s.given, s.mails, zone), now.toInstant(), now.toLocalDate())!! }
            val before = c.o("before"); val after = c.o("after"); val first = card()
            assertEquals("$id before", before.s("clock"), first.clock); assertEquals("$id says", before.s("says"), first.ask!!.says)
            if ("due" in before) assertNull("$id leaves by a time that nobody knows", Leave.due(first, zone))
            val old = w.writeTime(fid, first.entryId, LocalTime.parse(c.s("time")))

            suspend fun holds(step: String) {
                val s = state(); val e = s.given.single { it.sourceId == mid && it.kind == Leg.KIND }; val stop = FolderTrip.of(s, zone, 1)!!.stops.single(); val l = stop.leg
                assertTrue("$id $step: not the word of the person", MissingTime.wrote(e)); assertEquals("$id $step", LocalTime.parse(c.s("time")), stop.time); assertNull("$id $step", MissingTime.of(stop)); assertEquals("$id $step: nothing was changed", "", stop.before); assertEquals("$id $step", "Munich time", card().zone)
                assertEquals("$id $step seat", after.s("seat"), l.people.single().seat); assertEquals("$id $step boards", after.s("boards"), l.boards); assertEquals("$id $step closes", after.s("closes"), l.closes); assertEquals("$id $step end", after.s("end"), l.end)
                val ahead = Ahead.of(s, zone).single { it.card.role == "departure" }.card
                assertEquals("$id $step notice", after.s("clock"), ahead.clock); if ("due" in after) assertEquals("$id $step leave by", after.s("due"), "${Leave.due(ahead, zone)!!.atZone(zone).toLocalDateTime()}")
            }
            holds("written"); assertTrue(id, FolderTrip.of(state(), zone, 1)!!.let { it.from(it.stops.single()) }.startsWith("From "))
            w.undo(fid, entries = old)
            card().let { assertEquals("$id undo", before.s("clock"), it.clock); assertEquals("$id undo", before.s("says"), it.ask!!.says) }
            w.writeTime(fid, first.entryId, LocalTime.parse(c.s("time")))
            // The same from the kept rows, as after a restart, and with a mail that has another time.
            val later = c.o("later"); val then = now.plusHours(1).toInstant().toEpochMilli()
            dao.insertMails(listOf(mail(later, 0, then).copy(folderId = fid, uid = 9))); val lid = dao.mailsOnce(fid).single { it.id != mid }.id
            dao.insertEntries(listOf(entry(later, 0, then, JsonObject(m.o("leg") - "boards" - "closes" - "end")).copy(folderId = fid, sourceId = lid)))
            dao.updateEntries(FolderState.settle(dao.entriesOnce(fid), dao.mailsOnce(fid), zone))
            holds("another mail"); assertEquals("$id: nobody is asked", listOf(later.s("value")), state().asks.map { it.value })
        }
    }

    private suspend fun flight(dao: FakeFolders, now: java.time.ZonedDateTime): Pair<Long, FolderWork> {
        val fid = dao.insert(Folder(name = "Lisbon", createdAt = 0, state = Folder.KEPT, kind = Folder.TRIP, said = Folder.NONE)); add(dao, fid, doc.l("written")[0].o("mail"), now.minusDays(9))
        return fid to FolderWork(dao, { emptyList() }, { FolderModel(8_000) { _, _ -> "{}" } }, { now.toInstant().toEpochMilli() }, zone, "English")
    }
    /** A mail with the booking [o], read and settled. */
    private suspend fun add(dao: FakeFolders, fid: Long, o: JsonObject, at: java.time.ZonedDateTime) {
        val t = at.toInstant().toEpochMilli(); val old = dao.mailsOnce(fid).map { it.id }
        dao.insertMails(listOf(mail(o, 0, t).copy(folderId = fid, uid = t)))
        dao.insertEntries(listOf(entry(o, 0, t, o.o("leg")).copy(folderId = fid, sourceId = dao.mailsOnce(fid).single { it.id !in old }.id)))
        dao.updateEntries(FolderState.settle(dao.entriesOnce(fid), dao.mailsOnce(fid), zone))
    }
    private suspend fun state(dao: FakeFolders, fid: Long) = FolderState(dao.mailsOnce(fid), dao.entriesOnce(fid), zone)
    private val first = doc.l("written")[0].let { c -> c to LocalDateTime.parse(c.s("now")).atZone(zone) }
    private fun leg(vararg more: Pair<String, JsonElement>) = JsonObject(first.first.o("mail").o("leg") + more)
    private fun mailWith(value: String, leg: JsonObject) = JsonObject(first.first.o("mail") + mapOf("value" to JsonPrimitive(value), "leg" to leg))

    /** Who filled in a time did not say that the flight goes. */
    @Test fun aCancellationNeedsNoAnswer() = runBlocking {
        for (c in doc.l("cancelled")) {
            val dao = FakeFolders(); val now = first.second; val (fid, w) = flight(dao, now); val id = c.s("id")
            assertEquals(id, 1, w.writeTime(fid, dao.entriesOnce(fid).single().id, LocalTime.of(9, 50)).size)
            add(dao, fid, mailWith(c.s("value"), leg("cancelled" to JsonPrimitive(true))), now.plusHours(1))
            val s = state(dao, fid); val stop = FolderTrip.of(s, zone, 1)!!.stops.single()
            assertTrue("$id is not cancelled", stop.leg.cancelled); assertEquals(id, c.s("start"), stop.start); assertEquals(id, emptyList<String>(), s.asks.map { it.value })
        }
    }

    @Test fun whatHasToBeDecided() {
        for (c in doc.l("differs")) {
            fun e(v: String, off: Boolean) = FolderEntry(kind = Leg.KIND, value = v, quote = "", plan = leg("cancelled" to JsonPrimitive(off)).toString())
            assertEquals(c.s("id"), c.s("says"), MissingTime.differs(e(c.s("theirs"), "cancelled" in c), e(c.s("mine"), false)))
        }
    }
}
