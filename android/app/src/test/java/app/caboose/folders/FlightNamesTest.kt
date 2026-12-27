package app.caboose.folders

import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

/** The codes of boarding passes, names, towns and places for the map in flight-card.json, which the iPhone app reads too. */
class FlightNamesTest {
    private val doc = Json.parseToJsonElement(javaClass.getResource("/flight-card.json")!!.readText()).jsonObject
    private fun JsonObject.s(k: String) = this[k]?.jsonPrimitive?.contentOrNull.orEmpty()
    private fun JsonObject.l(k: String) = this[k]!!.jsonArray.map { it.jsonObject }
    private fun JsonObject.all(k: String) = this[k]?.jsonArray.orEmpty().map { it.jsonPrimitive.content }
    private fun pairs(k: String) = doc[k]!!.jsonArray.map { p -> p.jsonArray.map { it.jsonPrimitive.content } }

    @Test fun theCodeOfAPass() {
        for (c in doc.l("codes")) {
            val near = LocalDate.parse(c.s("near"))
            assertEquals(c.s("why") + c.s("value"), c.l("flights").map { f -> CodedFlight(f.s("name"), f["cut"]!!.jsonPrimitive.boolean, f.s("booking"), f.s("from"), f.s("to"), f.s("number"), LocalDate.parse(f.s("day")), f.s("seat")) }, BoardingCode.of(c.s("value"), near, FolderDates.find(c.s("text")).filter { it.year != null }.map { LocalDate.of(it.year!!, it.month, it.day) }))
        }
    }

    @Test fun onlyTheCodesOfPassesAreKeptAndEachOnce() {
        val codes = doc.l("codes").map { it.s("value") }; val kept = BoardingCode.keep("", codes)!!
        assertEquals(14, Json.parseToJsonElement(kept).jsonArray.size)
        assertNull(BoardingCode.keep(kept, codes)); assertNull(BoardingCode.keep("", listOf("https://tickets.example/M1")))
    }

    @Test fun namesAndTownsAsPeopleWriteThem() {
        for ((a, b) in pairs("names")) assertEquals(b, Riders.shown(a))
        for ((a, b) in pairs("towns")) assertEquals(b, Riders.town(a))
        for (c in doc.l("once")) assertEquals(c.all("one"), Riders.names(c.all("names")))
    }

    @Test fun theMapLooksForTheAirport() {
        for (c in doc.l("stops")) assertEquals(c.s("map"), TripFrame.stop(c.s("type"), Spot(c.s("name"), c.s("code"), c.s("terminal"))))
    }

    @Test fun aTripIsNamedAfterWhereThePersonStays() {
        for (c in doc.l("frames")) {
            val books = c.l("bookings").map { b -> TripBooking(b.s("id").toLong(), Leg(b.s("type"), from = Spot(b.s("from")), to = Spot(b.s("to")), end = b.s("end")), b.s("start"), LocalDate.parse("2026-12-01")) }
            assertEquals(c.s("id"), c.all("towns"), TripFrame.of(TripData(), books, "", emptyList(), LocalDate.parse(c.s("today"))).towns)
        }
    }
}
