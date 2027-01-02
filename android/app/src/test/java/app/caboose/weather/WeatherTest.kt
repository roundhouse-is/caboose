package app.caboose.weather

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.double
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.intOrNull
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
    private val rainStates by lazy { v["rainStates"]!!.jsonArray.map { it.jsonObject } }
    private val timelineCases by lazy { v["timelineCases"]!!.jsonArray.map { it.jsonObject } }
    private val legacyCards by lazy { v["legacyCards"]!!.jsonArray.map { it.jsonObject } }
    private fun JsonObject.nd(k: String) = (this[k] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.doubleOrNull
    private fun JsonObject.ni(k: String) = (this[k] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.intOrNull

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
        assertEquals("Weather for Ostrelde, as of 10:02. Tomorrow, high 6, low -1, 20 percent chance, 0 millimetres of rain. Wind 14 kilometres per hour.", WeatherWords.spoken(card, seen))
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

    @Test fun rainStatesMatchSharedVectors() = rainStates.forEach { c ->
        val name = c.s("name")
        val units = Units.valueOf(c.s("units").uppercase())
        val legacy = c["legacyNoSteps"]!!.jsonPrimitive.boolean
        val stepList = if (legacy) emptyList() else listOf(WeatherCard.Step(at = 0L, span = 1, temp = 4.0, sky = c.s("sky"), chance = c.ni("chance"), mm = c.nd("amountMm")))
        val day = WeatherCard.Day(
            date = "2026-12-21",
            high = 6.0,
            low = 1.0,
            sky = c.s("sky"),
            chance = c.ni("chance"),
            mm = c["mm"]!!.jsonPrimitive.double,
            amountMm = c.nd("amountMm"),
            steps = stepList,
        )
        val mm = WeatherWords.effectiveMm(day)
        assertEquals(name, c.s("summary"), WeatherWords.rainSummary(day.chance, mm, units))
        assertEquals(name, c.s("compact"), WeatherWords.rainCompact(day.chance, mm, units))
        assertEquals(name, c.s("spoken"), WeatherWords.rainSpoken(day.chance, mm, units, WeatherWords.rainKind(day.sky).lowercase()))
    }

    @Test fun timelineCasesMatchSharedVectors() = timelineCases.forEach { c ->
        val name = c.s("name")
        val zone = ZoneId.of(c.s("zone"))
        val json = c.ns("file")?.let(::text) ?: JsonObject(mapOf("properties" to JsonObject(mapOf("timeseries" to c["data"]!!)))).toString()
        val card = Met.read(
            json,
            Instant.parse(c.s("now")),
            zone,
            Place(c.s("place"), c.s("region"), c["near"]!!.jsonPrimitive.boolean),
            Units.valueOf(c.s("units").uppercase()),
        )
        c.ns("todayRainSummary")?.let { want ->
            assertEquals(name, want, WeatherWords.rainSummary(card.today.chance, WeatherWords.effectiveMm(card.today), card.units))
        }
        if (c.containsKey("todayChance")) assertEquals(name, c.ni("todayChance"), card.today.chance)
        if (c.containsKey("todayAmountMm")) assertEquals(name, c.nd("todayAmountMm"), card.today.amountMm)
        val targetDate = c.s("day")
        val day = if (card.today.date == targetDate) card.today else card.days.first { it.date == targetDate }
        val expectedCadence = WeatherWords.Cadence.valueOf(c.s("cadence").uppercase())
        assertEquals(name, expectedCadence, WeatherWords.cadence(day.steps))
        assertEquals(name, c.s("header"), WeatherWords.timelineHeader(day))
        assertEquals(name, c.s("headerSpoken"), WeatherWords.timelineHeaderSpoken(day))
        assertEquals(name, c["stepCount"]!!.jsonPrimitive.int, day.steps.size)
        assertEquals(name, c["hourlyCount"]!!.jsonPrimitive.int, day.steps.count { it.span == 1 })
        assertEquals(name, c["sixHourCount"]!!.jsonPrimitive.int, day.steps.count { it.span == 6 })
        val win = WeatherWords.dayWindow(day.steps, zone, showAll = false)
        assertEquals(name, c["windowCount"]!!.jsonPrimitive.int, win.hourly.size + win.sixHour.size)
        assertEquals(name, c["truncated"]!!.jsonPrimitive.boolean, win.truncated)
        assertEquals(name, c["showCollapseFooter"]!!.jsonPrimitive.boolean, win.showCollapseFooter)
        c.ns("windowFirst24")?.let { assertEquals(name, it, WeatherWords.stepTime(win.hourly.first(), zone, true)) }
        c.ns("windowLast24")?.let { assertEquals(name, it, WeatherWords.stepTime(win.hourly.last(), zone, true)) }
        if (win.truncated) assertEquals(name, c.s("showAllLabel"), "Show all ${win.totalHourly} hours")
        else assertNull(name, c.ns("showAllLabel"))
        assertEquals(name, c.ns("divider24"), WeatherWords.sixHourDivider(day.steps, zone, true))
        assertEquals(name, c.ns("divider12"), WeatherWords.sixHourDivider(day.steps, zone, false))
        val first6 = day.steps.firstOrNull { it.span == 6 }
        val last6 = day.steps.lastOrNull { it.span == 6 }
        assertEquals(name, c.ns("first6hRange24"), first6?.let { WeatherWords.stepTime(it, zone, true) })
        assertEquals(name, c.ns("first6hRange12"), first6?.let { WeatherWords.stepTime(it, zone, false) })
        assertEquals(name, c.ns("last6hRange24"), last6?.let { WeatherWords.stepTime(it, zone, true) })
        assertEquals(name, c.ns("last6hRange12"), last6?.let { WeatherWords.stepTime(it, zone, false) })
        if (c.containsKey("first6hHigh")) assertEquals(name, c.nd("first6hHigh")!!, first6!!.high!!, 0.001)
        if (c.containsKey("first6hLow")) assertEquals(name, c.nd("first6hLow")!!, first6!!.low!!, 0.001)
        assertEquals(name, c.ni("chance"), day.chance)
        val wantAmt = c.nd("amountMm")
        if (wantAmt == null) assertNull(name, day.amountMm) else assertEquals(name, wantAmt, day.amountMm!!, 0.001)
        val wantGust = c.nd("gust")
        if (wantGust == null) assertNull(name, day.gust) else assertEquals(name, wantGust, day.gust!!, 0.001)
        c.ns("dayRainSummary")?.let { want ->
            assertEquals(name, want, WeatherWords.rainSummary(day.chance, WeatherWords.effectiveMm(day), card.units))
        }
    }

    @Test fun legacySavedCardsDecodeAndGuardAmount() = legacyCards.forEach { c ->
        val name = c.s("name")
        val seen = Instant.parse(c.s("seen"))
        val loaded = Json.decodeFromString<WeatherCard>(c["cardJson"]!!.jsonObject.toString())
        val want = c["expected"]!!.jsonObject
        assertNull(name, loaded.today.amountMm)
        assertNull(name, loaded.today.gust)
        assertEquals(name, want["hasSteps"]!!.jsonPrimitive.boolean, loaded.days.any { it.steps.isNotEmpty() })
        val lines = WeatherWords.card(loaded, seen)
        assertEquals(name, "Hours and 6 days", lines.more)
        assertEquals(name, want.s("rain"), lines.rain)
        assertEquals(name, want.s("more"), lines.more)
        assertEquals(name, want.s("dayMore"), lines.days.first().more)
        assertEquals(name, want.s("spoken"), WeatherWords.spoken(loaded, seen))
        val iosJson = c["iosCardJson"]!!.jsonObject
        assertEquals(name, "metric", iosJson.s("units"))
        assertEquals(name, 819536520, iosJson["at"]!!.jsonPrimitive.int)
        assertTrue(name, "todaySteps" !in iosJson && "amountMm" !in iosJson["rain"]!!.jsonObject)
    }

    @Test fun nextTodayStepsSpillsIntoTomorrowAndSkipsStartedHour() {
        val lakemont = read(cases[1])
        val lakeNext = WeatherWords.nextTodaySteps(lakemont)
        assertEquals(6, lakeNext.size)
        val chicago = ZoneId.of("America/Chicago")
        assertEquals("00:00", WeatherWords.stepTime(lakeNext.first(), chicago, true))
        assertEquals("05:00", WeatherWords.stepTime(lakeNext.last(), chicago, true))
        val ostrelde = read(cases[0])
        val ostreldeNext = WeatherWords.nextTodaySteps(ostrelde)
        assertEquals(6, ostreldeNext.size)
        val oslo = ZoneId.of("Europe/Oslo")
        assertEquals("11:00", WeatherWords.stepTime(ostreldeNext.first(), oslo, true))
        assertEquals("16:00", WeatherWords.stepTime(ostreldeNext.last(), oslo, true))
        val legacy = ostrelde.copy(today = ostrelde.today.copy(steps = emptyList()), days = ostrelde.days.map { it.copy(steps = emptyList()) })
        assertTrue(WeatherWords.nextTodaySteps(legacy).isEmpty())
    }

    @Test fun barScalingRespectsFloorsAndDryWeeks() {
        assertEquals(0f, WeatherWords.rainFill(0, 0.0, useChance = true, maxMm = 0.0, floorMm = 5.0), 0.001f)
        assertEquals(0f, WeatherWords.rainFill(null, 0.0, useChance = false, maxMm = 0.0, floorMm = 5.0), 0.001f)
        assertEquals(0.4f, WeatherWords.rainFill(null, 2.0, useChance = false, maxMm = 2.0, floorMm = 5.0), 0.001f)
        assertEquals(0.5f, WeatherWords.rainFill(null, 0.5, useChance = false, maxMm = 0.5, floorMm = 1.0), 0.001f)
        assertEquals(0.5f, WeatherWords.rainFill(null, 1.5, useChance = false, maxMm = 1.5, floorMm = 3.0), 0.001f)
        assertEquals(20.0, WeatherWords.windScale(listOf(1.5, 2.0), Units.METRIC), 0.001)
        assertEquals(12.0, WeatherWords.windScale(listOf(1.5, 2.0), Units.US), 0.001)
        assertEquals(30.0, WeatherWords.windScale(listOf(3.9, 8.3), Units.METRIC), 0.001)
        assertEquals(0.44f to 0.56f, WeatherWords.barRange(2.0, 2.0, 2.0, 2.0))
    }

    @Test fun stepAndDaySpokenLinesNameActiveMetricOnly() {
        val zone = ZoneId.of("Europe/Oslo")
        val t = Instant.parse("2026-12-23T06:00:00Z").toEpochMilli()
        val six = WeatherCard.Step(at = t, span = 6, temp = 1.8, high = 2.6, low = 0.1, sky = "lightrain", chance = 40, mm = 0.5, wind = 3.9, gust = 7.0)
        assertEquals("07:00 to 13:00, light rain, 2 degrees, range 0 to 3.", WeatherWords.stepSpoken(six, zone, true, WeatherWords.Metric.TEMP, Units.METRIC))
        assertEquals("07:00 to 13:00, light rain, 40 percent chance, 0.5 millimetres.", WeatherWords.stepSpoken(six, zone, true, WeatherWords.Metric.RAIN, Units.METRIC))
        assertEquals("07:00 to 13:00, light rain, wind 14 kilometres per hour, gusts 25.", WeatherWords.stepSpoken(six, zone, true, WeatherWords.Metric.WIND, Units.METRIC))
        assertEquals("7 AM to 1 PM, light rain, 2 degrees, range 0 to 3.", WeatherWords.stepSpoken(six, zone, false, WeatherWords.Metric.TEMP, Units.METRIC))
        val day = WeatherCard.Day("2026-12-23", 6.0, -1.0, "partlycloudy", chance = 20, mm = 0.0, wind = 3.9, amountMm = 0.2, gust = 6.1, steps = listOf(six))
        assertEquals("Wednesday 23 December, partly cloudy, high 6, low -1, every 6 hours.", WeatherWords.dayRowSpoken(day, WeatherWords.Metric.TEMP, Units.METRIC, hasSteps = true))
        assertEquals("Wednesday 23 December, rain 20 percent chance, 0.2 millimetres, every 6 hours.", WeatherWords.dayRowSpoken(day, WeatherWords.Metric.RAIN, Units.METRIC, hasSteps = true))
        assertEquals("Wednesday 23 December, wind 14 kilometres per hour, gusts 22, every 6 hours.", WeatherWords.dayRowSpoken(day, WeatherWords.Metric.WIND, Units.METRIC, hasSteps = true))
        assertEquals("Wednesday 23 December, partly cloudy, high 6, low -1.", WeatherWords.dayRowSpoken(day.copy(steps = emptyList()), WeatherWords.Metric.TEMP, Units.METRIC, hasSteps = false))
    }

    @Test fun dayWindowFallsBackToFirstEightWhenNoStepAtOrAfterSix() {
        val zone = ZoneId.of("UTC")
        val early = (0..9).map { h -> WeatherCard.Step(Instant.parse("2026-12-22T${"%02d".format(h)}:00:00Z").toEpochMilli(), 1, h.toDouble()) }
        val w = WeatherWords.dayWindow(early, zone, showAll = false)
        assertEquals(8, w.hourly.size)
        assertTrue(w.truncated)
        val nightOnly = (0..8).map { h -> WeatherCard.Step(Instant.parse("2026-12-22T0${h % 6}:0${h / 6}:00Z").toEpochMilli(), 1, h.toDouble()) }
        val nw = WeatherWords.dayWindow(nightOnly, zone, showAll = false)
        assertEquals("00:00", WeatherWords.stepTime(nw.hourly.first(), zone, true))
        assertEquals(8, nw.hourly.size)
        assertTrue(nw.truncated)
        val shortDay = early.take(8)
        val sw = WeatherWords.dayWindow(shortDay, zone, showAll = false)
        assertEquals(8, sw.hourly.size)
        assertTrue(!sw.truncated)
        assertTrue(!sw.showCollapseFooter)
    }

    @Test fun anOldSavedCardWithoutNewStepFieldsStillLoads() {
        val card = read(cases.first())
        val raw = Json.encodeToJsonElement(WeatherCard.serializer(), card).jsonObject
        val strippedDays = JsonArray(raw["days"]!!.jsonArray.map { el -> JsonObject(el.jsonObject - setOf("amountMm", "gust", "steps")) })
        val saved = JsonObject(raw + ("today" to JsonObject(raw["today"]!!.jsonObject - setOf("amountMm", "gust", "steps"))) + ("days" to strippedDays))
        val loaded = Json.decodeFromString<WeatherCard>(saved.toString())
        assertNull(loaded.today.amountMm)
        assertNull(loaded.today.gust)
        assertTrue(loaded.today.steps.isEmpty())
        assertTrue(loaded.days.all { it.amountMm == null && it.gust == null && it.steps.isEmpty() })
        assertEquals("70% chance", WeatherWords.card(loaded, Instant.parse(cases.first().s("now"))).rain)
    }
}
