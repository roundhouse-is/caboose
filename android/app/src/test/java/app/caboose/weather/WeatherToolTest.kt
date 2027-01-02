package app.caboose.weather

import app.caboose.net.RhException
import app.caboose.place.Spot
import app.caboose.place.Town
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** One call, one result: the sources in order, the web path without a card, and a plain line when none answers. */
class WeatherToolTest {
    private val now = Instant.parse("2026-12-21T09:02:00Z")
    private val met = javaClass.getResource("/weather/met-ostrelde.json")!!.readText()
    private val phone = object : WeatherTool.Phone {
        override suspend fun named(words: String) = Result.success(if (words == "Ostrelde") Town(Spot(60.11, 11.47), "Ostrelde", "Nordmark") else null)
        override suspend fun here() = Spot(60.11, 11.47)
        override suspend fun townOf(s: Spot): Town? = null
        override val units = Units.METRIC
        override val zone: ZoneId = ZoneId.of("Europe/Oslo")
    }
    private fun source(name: String, answer: (WeatherTool.Ask) -> WeatherTool.Found) = object : WeatherTool.WeatherSource {
        override val name = name
        override suspend fun get(ask: WeatherTool.Ask) = answer(ask)
    }
    private val metOk = source("MET Norway") { a -> a.spot ?: throw MetFault("No position."); Met.read(met, a.now, a.zone, a.place, a.units, a.focus).let { WeatherTool.Found(WeatherWords.text(it), it) } }
    private val metDown = source("MET Norway") { throw MetFault("MET Norway answered 500.") }
    private val web = WeatherTool.WebSource(search = { q -> "1. $q - https://example.org/ostrelde" }, read = { "Ostrelde today: light rain, 4 °C." })

    private fun ask(place: String, vararg sources: WeatherTool.WeatherSource, attended: Boolean = true, day: String = ""): Pair<String, WeatherCard?> = runBlocking {
        var card: WeatherCard? = null
        WeatherTool.answer(place, attended, phone, sources.toList(), now, show = { card = it }, day = day) to card
    }

    @Test fun metGivesTheCard() {
        val (text, card) = ask("Ostrelde", metOk, web)
        assertTrue(text, text.startsWith("Weather for Ostrelde, Nordmark, from MET Norway."))
        assertEquals("Ostrelde", card?.place?.name)
    }

    @Test fun theWebAnswersWhenMetDoesNotAndHasNoCard() {
        val (text, card) = ask("Ostrelde", metDown, web)
        assertTrue(text, text.startsWith("Weather for Ostrelde, Nordmark from a web search") && "https://example.org/ostrelde" in text && "light rain, 4 °C" in text)
        assertNull(card)
    }

    @Test fun aFailedPageReadIsNotTakenAsPageText() {
        val failed = WeatherTool.WebSource(search = { q -> "1. $q - https://example.org/ostrelde" }, read = { url ->
            "Error: Could not read the page at $url: It needs a sign-in. Search results are not this page and must not be presented as it. Say one short sentence; the card offers Open in browser."
        })
        val (text, card) = ask("Ostrelde", metDown, failed)
        assertTrue(text, text.startsWith("Weather for Ostrelde, Nordmark from a web search"))
        assertFalse("the error must not be appended as the page", "The first page" in text)
        assertFalse("no error text as page words", "Could not read the page at" in text)
        assertNull(card)
    }

    @Test fun aPlaceThePhoneDoesNotKnowCanStillBeSearched() {
        val (text, card) = ask("Kessling Harbour", metOk, web)
        assertTrue(text, text.startsWith("Weather for Kessling Harbour from a web search")); assertNull(card)
    }

    @Test fun noSourceSaysSoInOneLine() {
        val e = assertThrows(RhException::class.java) { ask("Ostrelde", metDown) }
        assertEquals(WeatherTool.FAILED, e.message)
    }

    @Test fun aScheduledRunNeedsAPlace() {
        val e = assertThrows(RhException::class.java) { ask("", metOk, attended = false) }
        assertEquals(WeatherTool.NO_POSITION, e.message)
    }

    @Test fun theToolSchemaOffersAnOptionalDayArgument() {
        val props = WeatherTool.def.schema["properties"]!!.jsonObject
        val day = props["day"]!!.jsonObject
        assertEquals("string", day["type"]!!.jsonPrimitive.content)
        assertEquals(WeatherTool.DAY, day["description"]!!.jsonPrimitive.content)
        assertTrue(WeatherTool.def.schema["required"]!!.jsonArray.isEmpty())
    }

    @Test fun theDayResolvesInThePlacesTimeZone() {
        val west = object : WeatherTool.Phone by phone {
            override suspend fun named(words: String) = Result.success(Town(Spot(41.62, -88.21), "Lakemont", "Illinois"))
        }
        val late = Instant.parse("2026-12-22T05:30:00Z")
        var asked: LocalDate? = null
        val src = source("MET Norway") { a ->
            asked = a.focus
            WeatherTool.Found("ok")
        }
        runBlocking { WeatherTool.answer("Lakemont", true, west, listOf(src), late, show = {}, day = "tomorrow") }
        assertEquals(LocalDate.parse("2026-12-22"), asked)
    }

    @Test fun tomorrowReturnsFocusCardAndTwentyFourHours() {
        val (plainText, _) = ask("Ostrelde", metOk)
        val (text, card) = ask("Ostrelde", metOk, day = "tomorrow")
        assertEquals("2026-12-22", card?.focus)
        assertEquals(24, card?.focusHours?.size)
        assertEquals(24, WeatherWords.focusDay(card!!)?.steps?.size)
        assertEquals(plainText, text)
    }

    @Test fun aDayMissingFromMetFallsBackToTodayWithoutSecondForecast() {
        val oslo = ZoneId.of("Europe/Oslo")
        val missing = LocalDate.parse("2026-12-25")
        val root = Json.parseToJsonElement(met).jsonObject
        val props = root["properties"]!!.jsonObject
        val kept = JsonArray(props["timeseries"]!!.jsonArray.filter {
            Instant.parse(it.jsonObject["time"]!!.jsonPrimitive.content).atZone(oslo).toLocalDate() != missing
        })
        val truncated = JsonObject(root + ("properties" to JsonObject(props + ("timeseries" to kept)))).toString()
        var calls = 0
        var asked: LocalDate? = null
        val src = source("MET Norway") { a ->
            calls++
            asked = a.focus
            val c = Met.read(truncated, a.now, a.zone, a.place, a.units, a.focus)
            WeatherTool.Found(WeatherWords.text(c), c)
        }
        val (plainText, _) = ask("Ostrelde", src)
        calls = 0
        asked = null
        val (text, card) = ask("Ostrelde", src, day = "Friday")
        assertEquals(1, calls)
        assertEquals(missing, asked)
        assertNull(card?.focus)
        assertTrue(card?.focusHours.orEmpty().isEmpty())
        assertEquals(plainText, text)
    }

    @Test fun anOutOfRangeDayFallsBackToTodayWithoutSecondForecast() {
        var calls = 0
        val src = source("MET Norway") { a ->
            calls++
            val c = Met.read(met, a.now, a.zone, a.place, a.units, a.focus)
            WeatherTool.Found(WeatherWords.text(c), c)
        }
        val (plainText, _) = ask("Ostrelde", src)
        calls = 0
        val (text, card) = ask("Ostrelde", src, day = "2026-12-28")
        assertEquals(1, calls)
        assertNull(card?.focus)
        assertTrue(card?.focusHours.orEmpty().isEmpty())
        assertEquals(plainText, text)
    }
}
