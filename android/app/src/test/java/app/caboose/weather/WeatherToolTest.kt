package app.caboose.weather

import app.caboose.net.RhException
import app.caboose.place.Spot
import app.caboose.place.Town
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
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
    private val metOk = source("MET Norway") { a -> a.spot ?: throw MetFault("No position."); Met.read(met, a.now, a.zone, a.place, a.units).let { WeatherTool.Found(WeatherWords.text(it), it) } }
    private val metDown = source("MET Norway") { throw MetFault("MET Norway answered 500.") }
    private val web = WeatherTool.WebSource(search = { q -> "1. $q - https://example.org/ostrelde" }, read = { "Ostrelde today: light rain, 4 °C." })

    private fun ask(place: String, vararg sources: WeatherTool.WeatherSource, attended: Boolean = true): Pair<String, WeatherCard?> = runBlocking {
        var card: WeatherCard? = null
        WeatherTool.answer(place, attended, phone, sources.toList(), now, show = { card = it }) to card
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
}
