package app.caboose.folders

import kotlinx.serialization.json.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

/** The kinds in trips.json, which the iPhone app reads too. */
class TripKindTest {
    private val doc = Json.parseToJsonElement(javaClass.getResource("/trips.json")!!.readText()).jsonObject
    private fun JsonObject.s(k: String) = this[k]?.jsonPrimitive?.contentOrNull.orEmpty()
    private fun JsonObject.b(k: String) = this[k]?.jsonPrimitive?.booleanOrNull ?: false
    private val today = LocalDate.of(2026, 12, 20)

    @Test fun eachKindIsWhatTheCaseSays() = runBlocking {
        val cases = doc["kinds"]!!.jsonArray.map { it.jsonObject }
        assertTrue(cases.size >= 5)
        for (c in cases) {
            val places = c["places"]!!.jsonArray.map { it.jsonPrimitive.content }.toSet()
            val travel = c["travel"]?.jsonPrimitive?.doubleOrNull
            val place = TripKind.place(c.s("line"), c.s("said")) { it in places }
            val kind = TripKind.of(c.s("kind"), c.b("tapped"), c.b("not"), c.s("line"), place, travel, c["held"]!!.jsonPrimitive.int, today)
            val w = c["expect"]!!.jsonObject
            assertEquals(c.s("id"), w.s("kind"), kind)
            assertEquals(c.s("id"), w.s("place"), place.orEmpty())
        }
    }

    private fun day(id: Long, type: String, source: String) = FolderEntry(id = id, folderId = 1, kind = Leg.KIND, words = "Pick up Harold", value = "2027-01-1${id}T14:00", quote = "Pick up Harold",
        source = source, sourceId = if (source == FolderEntry.LETTER) -1 else 0, at = id, plan = Leg(type = type, name = "Pick up Harold", from = Spot("Berlin Hauptbahnhof")).text)
    private fun trip(vararg l: FolderEntry, kind: String = "", not: Boolean = false) =
        FolderState(emptyList(), l.toList(), ZoneId.of("UTC")).journey(Folder(name = "Harold", createdAt = 1, kind = kind, trip = TripData(not = not).text))

    /** Red while an appointment typed by hand and the day of a letter made a trip page. */
    @Test fun appointmentsOfThePersonMakeNoTrip() {
        val hand = day(1, Leg.OTHER, FolderEntry.ADDED); val letter = day(2, Leg.OTHER, FolderEntry.LETTER)
        assertNull("one by hand and one of a letter", trip(hand, letter)); assertNull(trip(hand, day(2, Leg.EVENT, FolderEntry.SAID)))
        assertNotNull("two that were booked", trip(letter, day(3, Leg.TABLE, FolderEntry.LETTER)))
        for (way in listOf(Leg.TRAIN, Leg.STAY, Leg.CAR)) assertNotNull(way, trip(hand, day(2, way, FolderEntry.ADDED)))
    }

    /** A trip that the person made, and a folder that they said is none, look as before. Its days also go on to bound what it cost. */
    @Test fun aFolderThatIsATripStaysOne() {
        val two = arrayOf(day(1, Leg.TABLE, FolderEntry.ADDED), day(2, Leg.EVENT, FolderEntry.ADDED))
        assertEquals(2, trip(*two, kind = Folder.TRIP)?.stops?.size); assertEquals(1, trip(two[0], kind = Folder.TRIP)?.stops?.size)
        assertNotNull("Not a trip keeps its day view", trip(*two, not = true))
        assertNotNull("the days of what was paid", FolderState(emptyList(), two.toList(), ZoneId.of("UTC")).trip)
    }

    @Test fun aPlaceMustStandInTheLineSignBySign() {
        assertTrue(TripKind.stands("Selvhaven Trip December 2026", "selvhaven"))
        assertFalse(TripKind.stands("Selvhavens Trip", "Selvhaven"))
        assertFalse(TripKind.stands("My holiday", "Selvhaven"))
    }

    @Test fun theCandidatesLeaveOutDatesAndNumbers() {
        assertEquals(listOf("Selvhaven Trip", "Selvhaven", "Trip"), TripKind.candidates("Selvhaven Trip December 2026"))
    }

    private fun work(dao: FakeFolders, said: String, travel: Double?) = FolderWork(dao, { emptyList() },
        { FolderModel(4_000) { _, _ -> "{\"name\":\"Selvhaven trip\",\"search\":[\"Selvhaven\"],\"place\":\"$said\"}" } }, { 1_797_724_800_000L }, ZoneId.of("UTC"),
        where = { it == "Selvhaven" }, travel = { travel })

    @Test fun theOwnersLineStartsATripWithItsPlaceAsAStop() = runBlocking {
        val dao = FakeFolders()
        val id = work(dao, "Selvhaven", 0.9).begin("Selvhaven Trip December 2026", FolderWork.Reach(emptySet()))
        val f = dao.one(id)!!
        assertEquals(Folder.TRIP, f.kind)
        assertEquals(listOf(TripStated("Selvhaven", source = TripStated.LINE)), TripData.of(f.trip).stops)
    }

    @Test fun aLineThatIsNotTravelStaysAFolder() = runBlocking {
        val dao = FakeFolders()
        val id = work(dao, "", 0.1).begin("Selvhaven market 23 Dec", FolderWork.Reach(emptySet()))
        assertEquals("", dao.one(id)!!.kind)
    }

    @Test fun notATripHoldsAndThisIsATripUndoesIt() = runBlocking {
        val dao = FakeFolders(); val w = work(dao, "Selvhaven", 0.9)
        val id = w.begin("Selvhaven Trip December 2026", FolderWork.Reach(emptySet()))
        assertEquals(Folder.TRIP to dao.one(id)!!.trip, w.setTrip(id, false)!!.let { it.first to it.second })
        assertEquals("", dao.one(id)!!.kind); assertTrue(TripData.of(dao.one(id)!!.trip).not)
        w.kind(id, "Selvhaven Trip December 2026", "Selvhaven", false)
        w.trips(dao.keptOnce())
        assertEquals("", dao.one(id)!!.kind)
        w.setTrip(id, true)
        assertEquals(Folder.TRIP, dao.one(id)!!.kind); assertFalse(TripData.of(dao.one(id)!!.trip).not)
    }

    @Test fun aStopThatLeavesBeforeItArrivesIsRefused() {
        val stops = doc["stops"]!!.jsonArray.map { it.jsonObject }
        assertTrue(stops.size >= 8)
        for (c in stops) assertEquals(c.s("id"), c.s("expect"), TripKind.stopFault(c.s("from"), c.s("to")).orEmpty())
    }

    /** Red while a last day before the first was taken, and the frame made a range from the two. */
    @Test fun aLastDayBeforeTheFirstIsRefused() {
        val days = doc["days_fault"]!!.jsonArray.map { it.jsonObject }
        assertTrue(days.size >= 5)
        for (c in days) assertEquals(c.s("id"), c.s("expect"), TripKind.daysFault(c.s("first"), c.s("last")).orEmpty())
    }

    /** Red while an existing stop's Leave picker accepted a day before Arrive without refusal. */
    @Test fun anExistingStopRefusesALeaveBeforeItsArrive() {
        val expected = TripKind.stopFault("2027-05-14", "2027-05-10")!!
        assertEquals("2027-05-18" to expected, app.caboose.ui.stopLeave("2027-05-14", "2027-05-10", "2027-05-18"))
        assertEquals("" to expected, app.caboose.ui.stopLeave("2027-05-14", "2027-05-10", ""))
        assertEquals("2027-05-14" to "", app.caboose.ui.stopLeave("2027-05-14", "2027-05-14", "2027-05-18"))
        assertEquals("2027-05-19" to "", app.caboose.ui.stopLeave("2027-05-14", "2027-05-19", "2027-05-18"))
        assertEquals("2027-05-10" to "", app.caboose.ui.stopLeave("", "2027-05-10", ""))
    }
}
