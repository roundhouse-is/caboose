package app.caboose.weather

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.double
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** The rules of `weather.json`, which the iPhone runs too. */
class WeatherTest {
    private fun text(n: String) = javaClass.getResource("/$n")!!.readText()
    private val v by lazy { Json.parseToJsonElement(text("weather.json")).jsonObject }
    private fun JsonObject.s(k: String) = this[k]!!.jsonPrimitive.content
    private fun JsonObject.ns(k: String) = (this[k] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull
    private val cases by lazy { v["cases"]!!.jsonArray.map { it.jsonObject } }
    private val focusCases by lazy { v["focusCases"]!!.jsonArray.map { it.jsonObject } }
    private val dayArgs by lazy { v["dayArgs"]!!.jsonArray.map { it.jsonObject } }

    private fun read(c: JsonObject, focus: LocalDate? = c.ns("focus")?.let(LocalDate::parse)) = Met.read(
        text(c.s("file")), Instant.parse(c.s("now")), ZoneId.of(c.s("zone")),
        Place(c.s("place"), c.s("region"), c["near"]!!.jsonPrimitive.content.toBoolean()),
        Units.valueOf(c.s("units").uppercase()), focus,
    )

    private fun assertCard(name: String, want: JsonObject, got: WeatherWords.Lines) {
        assertEquals(name, want.s("dayLabel"), got.dayLabel)
        assertEquals(name, want.s("head"), got.head); assertEquals(name, want.s("asOf"), got.asOf)
        assertEquals(name, want.s("temp"), got.temp); assertEquals(name, want.s("sky"), got.sky); assertEquals(name, want.s("feels"), got.feels)
        assertEquals(name, want.s("today"), got.today); assertEquals(name, want.s("rainLabel"), got.rainLabel); assertEquals(name, want.s("rain"), got.rain)
        assertEquals(name, want.s("wind"), got.wind); assertEquals(name, want.s("hoursLabel"), got.hoursLabel)
        assertEquals(name, want["hours"]!!.jsonArray.map { it.jsonObject.let { h -> listOf(h.s("time"), h.s("temp"), h.s("rain")) } }, got.hours.map { listOf(it.time, it.temp, it.rain) })
        assertEquals(name, want["days"]!!.jsonArray.map { it.jsonObject.let { d -> listOf(d.s("day"), d.s("sky"), d.s("temps"), d.s("more")) } }, got.days.map { listOf(it.day, it.sky, it.temps, it.more) })
        assertEquals(name, want.s("more"), got.more); assertEquals(name, want.s("credit"), got.credit)
    }

    @Test fun everySkyCodeHasItsWords() = v["symbols"]!!.jsonArray.map { it.jsonObject }.forEach { c ->
        assertEquals(c.s("code"), (c["words"] as? kotlinx.serialization.json.JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull, Sky.words(c.s("code")))
    }

    @Test fun theRainOfADayStandsInItsHours() = v["wet"]!!.jsonArray.map { it.jsonObject }.forEach { c ->
        val data = JsonObject(mapOf("properties" to JsonObject(mapOf("timeseries" to c["data"]!!))))
        assertEquals(c.s("name"), c["hours"]!!.jsonArray.map { it.jsonPrimitive.int }.toSet(), Met.wet("$data", java.time.LocalDate.parse(c.s("day")), ZoneId.of(c.s("zone"))))
    }

    @Test fun aPositionIsRoundedToTwoDecimals() = v["rounding"]!!.jsonArray.map { it.jsonObject }.forEach { c ->
        assertEquals(c.toString(), c.s("query"), Met.query(c["lat"]!!.jsonPrimitive.double, c["lon"]!!.jsonPrimitive.double))
    }

    @Test fun degreesRoundHalfUp() = v["numbers"]!!.jsonArray.map { it.jsonObject }.forEach { c ->
        val t = c["c"]!!.jsonPrimitive.double
        assertEquals(c.toString(), c["metric"]!!.jsonPrimitive.int, Units.METRIC.temp(t))
        assertEquals(c.toString(), c["us"]!!.jsonPrimitive.int, Units.US.temp(t))
    }

    @Test fun theModelReadsTheForecastInWords() = cases.forEach { c -> assertEquals(c.s("name"), c.s("text"), WeatherWords.text(read(c))) }

    @Test fun theCardShowsTheSameNumbers() = cases.forEach { c ->
        val seen = Instant.parse(c["seen"]?.jsonPrimitive?.content ?: c.s("now"))
        assertCard(c.s("name"), c["card"]!!.jsonObject, WeatherWords.card(read(c), seen))
    }

    @Test fun aFocusCardShowsTheAskedDay() = focusCases.forEach { c ->
        val seen = Instant.parse(c["seen"]?.jsonPrimitive?.content ?: c.s("now"))
        assertCard(c.s("name"), c["card"]!!.jsonObject, WeatherWords.card(read(c), seen))
    }

    @Test fun aFocusCardHasItsSpokenSentence() = focusCases.forEach { c ->
        val seen = Instant.parse(c["seen"]?.jsonPrimitive?.content ?: c.s("now"))
        assertEquals(c.s("name"), c.s("spoken"), WeatherWords.spoken(read(c), seen))
    }

    @Test fun aFocusCardWithoutSkyOmitsSkyFromSpokenSentence() {
        val c = focusCases.first()
        val seen = Instant.parse(c.s("now"))
        val card = read(c).let { it.copy(days = it.days.map { d -> if (d.date == it.focus) d.copy(sky = null) else d }) }
        assertEquals("Weather for Ostrelde, as of 10:02. Tomorrow, high 6, low -1, 20 percent chance of rain. Wind 14 kilometres per hour.", WeatherWords.spoken(card, seen))
    }

    @Test fun focusCardLinesUseTheDayLabel() {
        val tomorrow = focusCases[0]
        val fri = focusCases[1]
        val ordinary = cases[0]
        assertTrue(WeatherWords.lines(read(tomorrow), Instant.parse(tomorrow.s("now"))).contains("Tomorrow: High 6°, Low -1°"))
        assertTrue(WeatherWords.lines(read(fri), Instant.parse(fri.s("now"))).contains("Fri 25: High 1°, Low -4°"))
        assertTrue(WeatherWords.lines(read(ordinary), Instant.parse(ordinary.s("now"))).contains("Today: High 6°, Low 1°"))
    }

    @Test fun aFocusCardDoesNotChangeWhatTheModelReads() = focusCases.forEach { c ->
        assertEquals(c.s("name"), WeatherWords.text(read(c, focus = null)), WeatherWords.text(read(c)))
    }

    @Test fun aFocusThatIsTodayOrOutOfRangeIsIgnored() {
        val c = cases.first()
        val plain = read(c, focus = null)
        for (bad in listOf("2026-12-21", "2026-12-20", "2026-12-28")) {
            val got = read(c, focus = LocalDate.parse(bad))
            assertNull(bad, got.focus)
            assertTrue(bad, got.focusHours.isEmpty())
            assertEquals(bad, WeatherWords.text(plain), WeatherWords.text(got))
        }
    }

    @Test fun aFocusCardInTwelveHourModeUsesTwelveHourTimes() {
        val c = focusCases.first()
        val seen = Instant.parse(c.s("now"))
        val got = WeatherWords.card(read(c), seen, hour24 = false)
        assertEquals("As of 10:02 AM", got.asOf)
        assertEquals("12 AM", got.hours.first().time)
        assertTrue(WeatherWords.spoken(read(c), seen, hour24 = false).contains("as of 10:02 AM."))
    }

    @Test fun dayArgumentsResolveInThePlacesZone() = dayArgs.forEach { c ->
        val got = WeatherTool.day(c.s("said"), Instant.parse(c.s("now")), ZoneId.of(c.s("zone")))?.toString()
        assertEquals(c.toString(), c.ns("day"), got)
    }

    @Test fun aScreenReaderHearsOneSentence() = cases.forEach { c ->
        val seen = Instant.parse(c["seen"]?.jsonPrimitive?.content ?: c.s("now"))
        assertEquals(c.s("name"), c.s("spoken"), WeatherWords.spoken(read(c), seen))
    }

    @Test fun aTwelveHourPhoneSeesTwelveHourTimes() {
        val c = cases.first(); val seen = Instant.parse(c.s("now"))
        val got = WeatherWords.card(read(c), seen, hour24 = false)
        assertEquals("As of 10:02 AM", got.asOf); assertEquals("MET Norway, 10:02 AM", got.source); assertEquals("11 AM", got.hours.first().time)
        assertTrue(WeatherWords.spoken(read(c), seen, hour24 = false).contains("as of 10:02 AM."))
    }

    @Test fun theCardSurvivesBeingSaved() = cases.forEach { c ->
        val card = read(c)
        assertEquals(c.s("name"), card, Json.decodeFromString<WeatherCard>(Json.encodeToString(WeatherCard.serializer(), card)))
    }

    @Test fun aFocusCardSurvivesBeingSaved() = focusCases.forEach { c ->
        val card = read(c)
        assertEquals(c.s("name"), card, Json.decodeFromString<WeatherCard>(Json.encodeToString(WeatherCard.serializer(), card)))
    }

    @Test fun anOldSavedCardWithoutFocusFieldsStillLoads() {
        val card = read(cases.first())
        val saved = JsonObject(Json.encodeToJsonElement(WeatherCard.serializer(), card).jsonObject - setOf("focus", "focusHours"))
        val loaded = Json.decodeFromString<WeatherCard>(saved.toString())
        assertNull(loaded.focus)
        assertTrue(loaded.focusHours.isEmpty())
        assertEquals(card, loaded)
    }

    @Test fun anAnswerWithoutHoursIsNoForecast() {
        assertThrows(MetFault::class.java) { Met.read("""{"properties":{"timeseries":[]}}""", Instant.parse("2026-12-21T09:02:00Z"), ZoneId.of("UTC"), Place("Ostrelde"), Units.METRIC) }
        assertThrows(MetFault::class.java) { Met.read("<html>busy</html>", Instant.parse("2026-12-21T09:02:00Z"), ZoneId.of("UTC"), Place("Ostrelde"), Units.METRIC) }
    }

    @Test fun anUnknownSkyHasNoWords() = assertNull(Sky.words("thundersnowstorm_day"))
}
