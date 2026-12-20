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
        assertNotNull(TripKind.stopFault("2026-12-23", "2026-12-20"))
        assertNull(TripKind.stopFault("2026-12-23", "2026-12-23"))
        assertNull(TripKind.stopFault("2026-12-23", "2026-12-26"))
        assertNull(TripKind.stopFault("", "2026-12-20"))
        assertNull(TripKind.stopFault("2026-12-23", ""))
    }
}
