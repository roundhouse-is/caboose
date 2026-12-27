package app.caboose.folders

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

/** What of a booking does not agree with its paper, from booking-compare.json, which the iPhone reads too. */
class BookingCompareTest {
    private val doc = Json.parseToJsonElement(javaClass.getResource("/booking-compare.json")!!.readText()).jsonObject
    private val zone = ZoneId.of(doc.s("zone"))
    private fun JsonObject.s(k: String) = this[k]?.jsonPrimitive?.content.orEmpty()
    private fun JsonObject.l(k: String) = this[k]?.jsonArray.orEmpty().map { it.jsonObject }

    private fun state(c: JsonObject): FolderState {
        val mails = c.l("mails").map { m ->
            FolderMail(id = m.s("id").toLong(), folderId = 1, account = "1", box = "all", uid = m.s("id").toLong(), sender = "post@nordbahn.example", senderName = m.s("name"), subject = m.s("subject"),
                at = Instant.parse(m.s("at")).toEpochMilli(), text = m.s("text"), place = FolderMail.IN, paper = if (m.s("paper") == "true") FolderMail.ATTACHED else "")
        }
        return FolderState(mails, VectorEntries.ofRows(JsonArray(listOf(c["entry"]!!))).map { it.copy(at = mails[0].at) }, zone)
    }

    @Test fun bothValuesStandThereWithTheirSourceAndAChoice() {
        val cases = doc.l("cases"); assertEquals(11, cases.size); val wrong = ArrayList<String>()
        for (c in cases) {
            val s = state(c); val n = s.planEntries.single().let { BookingCompare.of(it, s) }; val x = c["expect"] as? JsonObject
            fun same(what: String, want: Any?, got: Any?) { if (want != got) wrong += "${c.s("id")}, $what: want $want, got $got" }
            same("lines", x?.get("lines")?.jsonArray?.map { it.jsonPrimitive.content }, n?.lines); same("line", x?.s("line"), n?.line)
            same("choices", x?.l("choices")?.map { listOf(it.s("label"), it.s("value"), it["plan"]?.let { p -> Leg.of(FolderEntry(folderId = 1, kind = Leg.KIND, plan = p.toString(), quote = "", at = 0)) }) },
                n?.choices?.map { o -> listOf(o.label, o.entry?.value.orEmpty(), o.entry?.let { Leg.of(it) }) })
        }
        assertTrue(wrong.joinToString("\n"), wrong.isEmpty())
    }

    /** The times of the paper stand there to pick from, so nobody is asked to write one beside them. */
    @Test fun noTimeIsAskedForBesideTheTimesOfThePaper() {
        val given = state(doc.l("cases").first { it.s("id") == "another-time" })
        for ((doubt, asked) in listOf(FolderEntry.COMPARE to false, "" to true)) {
            val s = FolderState(given.mails, given.given.map { it.copy(value = it.value.take(10), doubt = doubt) }, zone); val stop = FolderTrip.of(s, zone, 1)!!.stops.single()
            assertEquals(doubt, !asked, BookingCompare.of(stop.entry, s) != null)
            assertTrue(MissingTime.of(stop) != null); assertEquals(doubt, asked, MissingTime.of(stop, s) != null)
        }
    }

    @Test fun aTapKeepsOneAndUndoAsksAgain() = runBlocking {
        val c = doc.l("cases").first { it.s("id") == "one-time-in-english" }; val given = state(c); val at = Instant.parse("2027-02-05T09:00:00Z").toEpochMilli()
        val dao = FakeFolders(); val fid = dao.insert(Folder(name = "Kornmark", state = Folder.KEPT, kind = Folder.TRIP, createdAt = at, checkedAt = at, said = Folder.NONE))
        dao.insertMails(given.mails.map { it.copy(id = 0, folderId = fid) }); dao.insertEntries(given.given.map { it.copy(id = 0, folderId = fid) })
        val w = FolderWork(dao, { emptyList() }, { FolderModel(8_000) { _, _ -> "{}" } }, { at }, zone, "English")
        suspend fun now() = FolderState(dao.mailsOnce(fid), dao.entriesOnce(fid), zone).let { s -> s to s.planEntries.single() }
        val (s, e) = now(); val note = BookingCompare.of(e, s)!!
        val old = w.correct(fid, note.choices[1].entry!!)
        now().let { (t, b) -> assertEquals("2027-02-09T13:40", b.value); assertEquals(null, BookingCompare.of(b, t)) }
        w.undo(fid, entries = old)
        now().let { (t, b) -> assertEquals("2027-02-09T13:14", b.value); assertEquals(note.lines, BookingCompare.of(b, t)!!.lines) }
        val kept = w.confirm(fid, e.id)
        now().let { (t, b) -> assertEquals("2027-02-09T13:14", b.value); assertEquals(null, BookingCompare.of(b, t)) }
        w.undoWas(fid, kept)
        now().let { (t, b) -> assertEquals(note.lines, BookingCompare.of(b, t)!!.lines) }
    }
}
