package app.caboose.agent

import app.caboose.data.SearchLogin
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.FormBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Locale

/** By search-where.json, which the iPhone runs too. No request leaves the test. */
class SearchWhereTest {
    private val cases = Json.parseToJsonElement(javaClass.getResource("/search-where.json")!!.readText()).jsonObject
    private fun JsonObject.s(k: String) = this[k]?.jsonPrimitive?.contentOrNull.orEmpty()

    @Test fun theTailNamesThePhonesCountryAndLanguage() {
        for (c in cases["lines"]!!.jsonArray.map { it.jsonObject }) {
            val w = SearchWhere(c.s("country"), c.s("language"))
            assertEquals("$c", c.s("line"), SearchWhere.line(w))
            val tail = buildTail("Hausarzt 48213", "", emptyList(), ZonedDateTime.of(2026, 12, 21, 9, 0, 0, 0, ZoneId.of("Europe/Berlin")), phone = w)
            assertEquals("$c", c.s("line").isNotEmpty(), c.s("line").isNotEmpty() && c.s("line") in tail)
        }
    }

    @Test fun thePhoneGivesItsRegionAndThePersonsLanguage() {
        assertEquals(SearchWhere("DE", "de"), SearchWhere.phone("", Locale.GERMANY))
        assertEquals(SearchWhere("DE", "en"), SearchWhere.phone("en", Locale.GERMANY))
        assertEquals("GB", SearchWhere.code("uk")); assertEquals("", SearchWhere.code("Germany"))
    }

    @Test fun eachServiceGetsTheCountryAndLanguageItTakes() {
        for (c in cases["requests"]!!.jsonArray.map { it.jsonObject }) {
            val w = SearchWhere(c.s("country"), c.s("language"))
            val absent = c["absent"]?.jsonArray?.map { it.jsonPrimitive.content }.orEmpty()
            val kind = c.s("kind")
            if (kind == "duckduckgo") {
                val form = WebSearch.webRequest("q", w).body as FormBody
                val got = (0 until form.size).associate { form.name(it) to form.value(it) }
                c["form"]?.jsonObject?.forEach { (k, v) -> assertEquals("$c", v.jsonPrimitive.content, got[k]) }
                absent.forEach { assertFalse("$c", it in got) }
                continue
            }
            val r = SearchProvider(SearchKind.of(kind), SearchLogin(url = if (kind == "searxng") "https://searx.example" else "", key = "k")).request("q", w)
            c["query"]?.jsonObject?.forEach { (k, v) -> assertEquals("$c", v.jsonPrimitive.content, r.url.queryParameter(k)) }
            val body = r.body?.let { b -> Buffer().also { b.writeTo(it) }.readUtf8() }?.let { Json.parseToJsonElement(it).jsonObject }
            c["body"]?.jsonObject?.forEach { (k, v) -> assertEquals("$c", v, body!![k]) }
            absent.forEach { assertTrue("$c", r.url.queryParameter(it) == null && body?.containsKey(it) != true) }
        }
    }

    @Test fun aPlaceIsResolvedOnThePhoneInOneStep() = runBlocking {
        for (c in cases["places"]!!.jsonArray.map { it.jsonObject }) {
            val found = (c["found"] as? JsonArray)?.map { FoundPlace(it.jsonObject.s("town"), it.jsonObject.s("country")) }
            val asked = mutableListOf<String>()
            val r = SearchPlace.resolve(c.s("query"), c.s("place"), c.s("country"), SearchWhere(c.s("phone"), "en")) { asked += it; found }
            assertEquals("$c", c.s("want_query"), r.query)
            assertEquals("$c", c.s("want_country"), r.where.country)
            assertEquals("$c", if (c.s("place").isEmpty()) emptyList() else listOf(c.s("place")), asked)
        }
        assertTrue(cases["places"]!!.jsonArray.any { it.jsonObject["found"] is JsonNull })
    }
}
