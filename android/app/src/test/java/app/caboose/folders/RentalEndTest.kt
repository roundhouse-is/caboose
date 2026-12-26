package app.caboose.folders

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId

/** The end of a rental that a second mail or paper tells, from rental-end.json, which the iPhone reads too. */
class RentalEndTest {
    private val doc = Json.parseToJsonElement(javaClass.getResource("/rental-end.json")!!.readText()).jsonObject
    private val zone = ZoneId.of(doc.s("zone"))
    private fun JsonObject.s(k: String) = this[k]?.jsonPrimitive?.content.orEmpty()
    private fun JsonObject.l(k: String) = this[k]?.jsonArray.orEmpty().map { it.jsonObject }

    private fun mails(c: JsonObject) = c.l("mails").map { m ->
        FolderMail(id = m.s("id").toLong(), folderId = 1, account = "1", box = "all", uid = m.s("id").toLong(), sender = m.s("sender"), senderName = m.s("name"), subject = "Rental car",
            at = Instant.parse(m.s("at")).toEpochMilli(), text = m.s("text"), place = FolderMail.IN, paper = if (m.s("paper") == "true") FolderMail.ATTACHED else "")
    }

    private fun entries(c: JsonObject, mails: List<FolderMail>): List<FolderEntry> {
        val read = if ("stored" in c) VectorEntries.ofRows(c["stored"]!!.jsonArray).map { e -> e.copy(at = mails.first { it.id == e.sourceId }.at) } else c.l("mails").zip(mails).flatMap { (o, m) ->
            FolderRead.parsed(buildJsonObject { put("entries", o["entries"]!!) }.toString(), listOf(FolderRead.Piece(m, m.text)), zone)!!
        }.mapIndexed { i, e -> e.copy(id = i + 1L) }
        val said = c["answer"]?.jsonObject
        return FolderState.settle(read.map { if (said != null && it.id == said.s("entry").toLong()) it.copy(plan = Leg.of(it)!!.copy(part = said.s("part")).text, confirmed = true) else it }, mails, zone)
    }

    @Test fun aRentalToldTwiceIsOne() {
        val cases = doc.l("cases"); assertEquals(25, cases.size); val wrong = ArrayList<String>()
        for (c in cases) {
            val mails = mails(c); val state = FolderState(mails, entries(c, mails), zone); val x = c["expect"]!!.jsonObject
            val t = FolderTrip.of(state, zone, least = 1)!!; val now = LocalDateTime.parse(c.s("now")).atZone(zone).toInstant()
            fun same(what: String, want: Any, got: Any) { if (want != got) wrong += "${c.s("id")}, $what: want $want, got $got" }
            same("rentals", x.l("rentals").map { listOf(it.s("start"), it.s("end"), it.s("doubtful")) }, t.stops.sortedBy { it.start }.map { listOf(it.start, it.leg.end, it.doubtful.toString()) })
            same("next", x["next"]!!.jsonArray.map { it.jsonPrimitive.content }, t.next(now).map { it.words })
            same("asks", x.l("asks").map { listOf(it.s("entry"), it.s("rental"), it.s("line")) }, state.rentalAsks.map { listOf("${it.entry.id}", "${it.rental.id}", it.line) })
            val said = AgreementTerms.of(state.given, mails, zone)
            for (k in c.l("cards")) {
                val card = app.caboose.ui.BookingNow.of(k.s("entry").toLong(), k.s("start"), state, said, LocalDateTime.parse(k.s("now")).atZone(zone).toInstant())
                val asks = card == null && state.rentalAsks.any { "${it.entry.id}" == k.s("entry") }
                same("card ${k.s("entry")} at ${k.s("now")}", listOf(k.s("title"), k.s("day"), k.s("time"), k.s("moved").ifEmpty { "false" }, k.s("compare"), k.s("asks").ifEmpty { "false" }),
                    listOf(card?.card?.title.orEmpty(), card?.card?.day?.toString().orEmpty(), card?.card?.time.orEmpty(), "${card?.moved == true}",
                        state.given.filter { it.id in card?.card?.sources.orEmpty() }.firstNotNullOfOrNull { BookingCompare.of(it, state) }?.lines?.first().orEmpty(), "$asks"))
            }
            val all = Ahead.of(state, zone)
            for (l in c.l("notices")) {
                val at = LocalDateTime.parse(l.s("now")).atZone(zone)
                fun told(k: String, got: Ahead.Say?) = l[k]?.let { w -> same("$k ${l.s("now")}", w.jsonArray.map { it.jsonPrimitive.content }, listOfNotNull(got?.title, got?.text, got?.locked)) }
                told("evening", Ahead.eveningOf(all, at.toLocalDate().plusDays(1), zone)); told("go", Ahead.go(all, at))
            }
        }
        assertTrue(wrong.joinToString("\n"), wrong.isEmpty())
    }

    /** A planned stop at the desk of the rental, at the time of its return: no car, no doubt, no question, nothing to compare. */
    @Test fun aPlannedStopIsNeverARental() {
        val stop = VectorEntries.of(doc["stop"]!!.jsonObject).copy(fix = "mine")
        assertEquals(1, TripStops.of(listOf(stop)).size)
        for (c in doc.l("cases")) {
            val id = c.s("id"); val mails = mails(c); val own = entries(c, mails); val a = FolderState(mails, own, zone); val b = FolderState(mails, FolderState.settle(own + stop, mails, zone), zone)
            assertEquals(id, a.given, b.given); assertEquals(id, a.dayTrip!!.stops.map { listOf(it.start, it.leg.end, it.doubtful) }, b.dayTrip!!.stops.map { listOf(it.start, it.leg.end, it.doubtful) })
            assertEquals(id, a.rentalAsks.map { it.entry.id to it.line }, b.rentalAsks.map { it.entry.id to it.line }); assertEquals(id, a.rentalEnds.map { Triple(it.rental, it.asks, it.times) }, b.rentalEnds.map { Triple(it.rental, it.asks, it.times) })
            assertEquals(id, null, BookingCompare.of(stop, b))
        }
    }

    @Test fun theAnswerIsKeptAndTakenBack() = runBlocking {
        val c = doc.l("cases").first { it.s("id") == "the-same-company-without-a-number" }; val at = Instant.parse("2027-02-08T16:00:00Z").toEpochMilli()
        val dao = FakeFolders(); val fid = dao.insert(Folder(name = "Kornmark", state = Folder.KEPT, kind = Folder.TRIP, createdAt = at, checkedAt = at, said = Folder.NONE))
        val mails = mails(c).map { it.copy(folderId = fid) }; dao.insertMails(mails.map { it.copy(id = 0) })
        dao.insertEntries(entries(c, mails).map { it.copy(id = 0, folderId = fid) })
        val w = FolderWork(dao, { emptyList() }, { FolderModel(8_000) { _, _ -> "{}" } }, { at }, zone, "English")
        suspend fun state() = FolderState(dao.mailsOnce(fid), dao.entriesOnce(fid), zone)
        val ask = state().rentalAsks.single(); val old = w.rental(fid, ask.entry.id, Leg.END)
        assertEquals("one rental until 23:00", listOf("2027-02-09T23:00"), state().dayTrip!!.stops.map { it.leg.end })
        w.undo(fid, entries = old)
        assertEquals("the page asks again", ask.entry.id, state().rentalAsks.single().entry.id)
        w.rental(fid, ask.entry.id, Leg.OWN)
        assertEquals("two rentals", 2, state().dayTrip!!.stops.size)
    }
}
