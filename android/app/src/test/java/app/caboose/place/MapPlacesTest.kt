package app.caboose.place

import app.caboose.agent.WebPages
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

/** What a shared map link says, by the cases that both apps share. */
class MapPlacesTest {
    private val real = MapPlaces.next
    @After fun down() { MapPlaces.next = real }
    private val cases = Json.parseToJsonElement(javaClass.getResource("/map-links.json")!!.readText()).jsonObject["links"]!!.jsonArray.map { it.jsonObject }
    private fun JsonObject.s(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull.orEmpty()

    @Test fun aLinkGivesTheNameTheAddressAndThePoint() = runBlocking {
        for (c in cases) {
            val hops = c["hops"]?.jsonObject; MapPlaces.next = { url -> hops?.s(url)?.ifEmpty { null } }
            val at = c["at"]?.jsonArray?.map { it.jsonPrimitive.double }
            assertEquals(c.s("say"), if ("none" in c) null else MapPlaces.Found(c.s("name"), c.s("address"), at?.let { Spot(it[0], it[1]) }), MapPlaces.find(c.s("url")))
        }
    }

    @Test fun webFetchAnswersWithThePlaceAndReadsNoPage() = runBlocking {
        val c = cases.first(); MapPlaces.next = { c["hops"]!!.jsonObject.s(it) }
        val said = WebPages.read(buildJsonObject { put("url", c.s("url")) }, 4_000)
        assertTrue(said, "Name: Café Müller\nAddress: Straße am Markt 5, 31785 Kornmark\nPoint: 52.10340, 9.35610" in said)
        assertTrue(WebPages.read(buildJsonObject { put("url", "geo:52.51627,13.3777") }, 4_000).contains("Point: 52.51627, 13.37770"))
    }

    @Test fun aLinkAsThePlaceOfAnEventBecomesItsWords() = runBlocking {
        MapPlaces.next = { cases.first()["hops"]!!.jsonObject.s(it).ifEmpty { null } }
        fun call(vararg l: String) = buildJsonObject { putJsonArray("events") { l.forEach { addJsonObject { put("title", "Coffee"); put("location", it) } } } }
        val got = MapPlaces.named(call(cases.first().s("url"), "geo:52.51627,13.3777", "Room 4", "https://meet.example/abc")) { Place("Hafenstraße 3, Kornmark", "Kornmark") }
        assertEquals(call("Café Müller, Straße am Markt 5, 31785 Kornmark", "Hafenstraße 3, Kornmark", "Room 4", "https://meet.example/abc"), got)
        assertEquals("what says no place stays", call("geo:52.51627,13.3777"), MapPlaces.named(call("geo:52.51627,13.3777")) { null })
    }

    @Test fun aBarePointGetsTheNearestAddress() = runBlocking {
        val p = MapPlaces.page("geo:52.51627,13.3777") { Place("Hafenstraße 3, Kornmark", "Kornmark") }!!
        assertEquals("This link is a place on a map.\nNearest address: Hafenstraße 3, Kornmark\nPoint: 52.51627, 13.37770", p.text); assertEquals("Hafenstraße 3, Kornmark", p.title)
    }
}
