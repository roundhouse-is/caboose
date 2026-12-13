package app.caboose.agent

import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import java.util.Locale

class ChartDataTest {
    private fun chart(s: String) = (UiShow.check(Json.parseToJsonElement(s).jsonObject, UiShow.Trust.None) as UiShow.Checked.Valid).card as UiShow.Chart
    private fun y(c: UiShow.Chart, s: Int = 0) = c.series[s].y

    // ---- shapes that models write ----
    /** The chart of the report: the prices in x and the shops in labels. */
    private val report = """{"type": "chart", "kind": "bar", "x": [1173.2, 1176.01, 1201.67, 1278.06], "unit": "EUR", "title": "Preisvergleich", "labels": ["BA-Computer (AT)", "Proshop (DK)", "Mindfactory (DE)", "Bechtle"]}"""
    @Test fun numbersInXWithLabelsAreReadTheOtherWayRound() {
        val c = chart(report)
        assertEquals(listOf("BA-Computer (AT)", "Proshop (DK)", "Mindfactory (DE)", "Bechtle"), c.x)
        assertEquals(listOf(1173.2, 1176.01, 1201.67, 1278.06), y(c)); assertEquals("bar", c.kind)
    }
    @Test fun nearMissesGiveTheSameChart() {
        for (s in listOf(
            """{"type":"chart","x":["a","b"],"y":[1,2]}""", """{"type":"chart","labels":["a","b"],"values":[1,2]}""", """{"type":"bar","labels":["a","b"],"data":[1,2]}""",
            """{"type":"chart","x":["a","b"],"series":[1,2]}""", """{"type":"chart","x":["a","b"],"series":{"y":[1,2]}}""", """{"type":"chart","labels":["a","b"],"series":[{"values":[1,2]}]}""",
            """{"type":"chart","rows":[["a",1],["b",2]]}""", """{"type":"chart","data":[{"label":"a","value":1},{"label":"b","value":2}]}""",
            """{"type":"chart","data":{"labels":["a","b"],"datasets":[{"data":[1,2]}]}}""", """{"type":"chart","series":[{"y":[["a",1],["b",2]]}]}""",
        )) { val c = chart(s); assertEquals(s, listOf("a", "b"), c.x); assertEquals(s, listOf(1.0, 2.0), y(c)) }
    }
    /** Seen from a real model. The highs stood in y and were left out without a word. */
    @Test fun aRangeWithOneEndBesideTheSeriesKeepsBoth() {
        val c = chart("""{"type":"chart","kind":"range","low":[3,5,-2],"series":[{"name":"T","y":[3,5,-2]}],"x":["Lundi","Mardi","Mercredi"],"y":[9,12,4]}""")
        assertEquals("range", c.kind); assertEquals(listOf(listOf(3.0, 5.0, -2.0), listOf(9.0, 12.0, 4.0)), c.series.map { it.y })
    }
    @Test fun aNumberWithTheSameInAnotherUnitIsANumber() {
        val c = ChartData.ofTable(listOf("Rank", "Mountain", "Height"), listOf(listOf("1", "Mount Everest", "8,849 m (29,032 ft)"), listOf("2", "K2", "8,611 m (28,251 ft)")))!!
        assertEquals(listOf("Mount Everest", "K2"), c.x); assertEquals(listOf(8849.0, 8611.0), c.series[0].y); assertEquals("m", c.unit)
    }
    /** Seen on the screen as "1.86 milli...". */
    @Test fun aUnitOfTwoWordsIsWhole() = assertEquals("million people", chart("""{"type":"chart","x":["a","b"],"y":[1,2],"unit":"million people"}""").unit)

    /** Seen from a real model: it was told "shown", and said that the chart is there. */
    @Test fun aChartWithoutItsTypeIsAChart() {
        assertEquals("bar", chart("""{"kind":"bar","unit":"Euro","x":["a","b"],"y":[1,2],"title":"Prices"}""").kind)
        assertEquals(2, chart("""{"labels":["a","b"],"values":[1,2]}""").x.size)
        assertEquals("error: type: required. Send ui_show again or answer in text.", UiShow.Turn().handle("""{"title":"Prices"}""", emptyList()).result)
    }
    /** A model that fills a form of strings sends lists as text, and others put names, points or a frame around the same data. */
    @Test fun otherWaysToWriteTheSameAreRead() {
        for (s in listOf(
            """{"type":"chart","x":"[\"a\",\"b\"]","y":"[1,2]"}""", """{"type":"chart","x":["a","b"],"series":"[{\"name\":\"\",\"y\":[1,2]}]"}""", """{"type":"chart","x":"a, b","y":"1, 2"}""", """{"type":"chart","x":"a,b","y":"1,2"}""",
            """{"type":"chart","series":[{"name":"W","x":["a","b"],"y":[1,2]}]}""", """{"type":"chart","series":[{"name":"a","y":1},{"name":"b","y":2}]}""", """{"type":"chart","series":[{"x":"a","y":1},{"x":"b","y":2}]}""",
            """{"type":"chart","series":[{"name":"a","y":[1]},{"name":"b","y":[2]}]}""", """{"type":"chart","x":["W"],"series":[{"name":"a","y":[1]},{"name":"b","y":[2]}]}""",
            """{"type":"chart","data":{"a":1,"b":2}}""", """{"type":"chart","series":{"a":1,"b":2}}""", """{"type":"chart","values":{"a":1,"b":2}}""", """{"type":"chart","series":[{"name":"W","data":{"a":1,"b":2}}]}""",
            """{"type":"chart","points":[{"x":"a","y":1},{"x":"b","y":2}]}""", """{"type":"chart","series":[{"name":"W","points":[["a",1],["b",2]]}]}""",
            """{"type":"chart","x":["a","b"],"y":[1,2],"series":[]}""", """{"type":"chart","x":["a","b"],"y":[1,2],"series":["W"]}""", """{"type":"chart","x":["a","b"],"y":[[1,2]],"series":["W"]}""", """{"type":"chart","x":[],"labels":["a","b"],"series":[{"y":[1,2]}]}""",
            """{"type":"line_chart","x":["a","b"],"y":[1,2]}""", """{"type":"Bar Chart","x":["a","b"],"y":[1,2]}""", """{"type":"ui_show","x":["a","b"],"y":[1,2]}""",
            """{"type":"chart","chart":{"x":["a","b"],"y":[1,2]}}""", """{"chart":{"kind":"bar","x":["a","b"],"y":[1,2]}}""", """{"name":"ui_show","arguments":{"type":"chart","x":["a","b"],"y":[1,2]}}""",
        )) { val c = runCatching { chart(s) }.getOrElse { throw AssertionError(s, it) }; assertEquals(s, listOf("a", "b"), c.x); assertEquals(s, listOf(1.0, 2.0), y(c)) }
    }
    @Test fun linesThatBringTheirOwnNamesShareThem() {
        val c = chart("""{"type":"chart","series":[{"name":"A","x":["1","2","3"],"y":[1,2,3]},{"name":"B","x":["2","4"],"y":[5,6]}]}""")
        assertEquals(listOf("1", "2", "3", "4"), c.x); assertEquals(listOf(listOf(1.0, 2.0, 3.0, null), listOf(null, 5.0, null, 6.0)), c.series.map { it.y })
    }
    /** Cut off at its end or written as Python, the numbers are all there. */
    @Test fun argumentsWithSmallFaultsAreRead() {
        for (s in listOf("""{"type":"chart","x":["a","b"],"y":[1,2]""", """{"type":"chart","x":["a","b"],"series":[{"y":[1,2]}""", "{'type': 'chart', 'x': ['a', 'b'], 'y': [1, 2], 'title': None}", """{"type":"chart","x":["a","b"],"y":[1,2]}}""", """Here: {"type":"chart","x":["a","b"],"y":[1,2]}""",
            """{"type":"chart",,"x":["a","b"],"y":[1,2],}"""))
            assertEquals(s, "shown", UiShow.Turn().handle(s, emptyList()).result)
        // Half a number or half a name is not a small fault.
        for (s in listOf("""{"type":"chart","x":["a","b"],"y":[1,2""", """{"type":"chart","x":["a","b""")) assertTrue(s, UiShow.Turn().handle(s, emptyList()).result.startsWith("error"))
    }
    @Test fun aRefusedChartSaysWhatToSend() {
        val t = UiShow.Turn(); val r = t.handle("""{"type":"chart","title":"Weight","y":[82.4,81.9]}""", emptyList()).result
        assertEquals("error: x and series: need 2 or more names in x and a number for each in y. Send ui_show again, like " + UiShow.EXAMPLE, r); assertTrue(t.failedChart)
        assertEquals("shown", UiShow.Turn().handle(UiShow.EXAMPLE, emptyList()).result)
    }
    @Test fun aChartThatIsNoJsonCountsAsOne() { val t = UiShow.Turn(); t.handle("""{"type":"chart","x":["a" "b"]""", emptyList()); assertTrue(t.failedChart) }
    @Test fun aTableInAChartGivesOneSeriesForEachColumn() {
        val c = chart("""{"type":"chart","cols":["Shop","Net","Gross"],"rows":[["a",1,2],["b",3,4]]}""")
        assertEquals(listOf("Net", "Gross"), c.series.map { it.name }); assertEquals(listOf(2.0, 4.0), y(c, 1))
    }
    @Test fun pairsAreARange() {
        for (s in listOf("""{"type":"chart","kind":"range","x":["a","b"],"series":[{"y":[[1,3],[2,5]]}]}""", """{"type":"chart","x":["a","b"],"low":[1,2],"high":[3,5]}""",
            """{"type":"chart","kind":"range","x":["a","b"],"series":[{"name":"low","y":[1,2]},{"name":"high","y":[3,5]}]}""")) {
            val c = chart(s); assertEquals(s, "range", c.kind); assertEquals(listOf(1.0, 2.0), y(c, 0)); assertEquals(listOf(3.0, 5.0), y(c, 1))
        }
    }
    @Test fun aChartWithoutNumbersIsRefused() {
        for (s in listOf("""{"type":"chart","x":["a","b"]}""", """{"type":"chart","x":["a","b"],"series":[{"y":["x","y"]}]}""", """{"type":"chart","x":["a"],"series":[{"y":[1]}]}"""))
            assertTrue(s, UiShow.check(Json.parseToJsonElement(s).jsonObject, UiShow.Trust.None) is UiShow.Checked.Invalid)
    }

    // ---- numbers ----
    @Test fun numbersAreReadAsPeopleWriteThem() {
        mapOf("1,200" to 1200.0, "12%" to 12.0, "€1.173,20" to 1173.2, "1.173,20 €" to 1173.2, "$1,173.20" to 1173.2, "3,5" to 3.5, "1.5" to 1.5, "CHF 1'200" to 1200.0, "-4" to -4.0,
            "~ 12 km" to 12.0, "1 234,5" to 1234.5, "1.234.567" to 1234567.0).forEach { (s, v) -> assertEquals(s, v, ChartNumbers.one(s)!!, 1e-9) }
        for (s in listOf("", "n/a", "10 - 20", "2024-01-02", "Platz 1", "12:30")) assertNull(s, ChartNumbers.one(s))
    }
    @Test fun aColumnTellsWhatThePointMeans() {
        assertEquals(listOf(1173.2, 1200.0), ChartNumbers.column(listOf("1.173,20 €", "1.200 €")).values)
        assertEquals(listOf(1173.0, 1200.0), ChartNumbers.column(listOf("1.173 €", "1.200 €")).values)
        assertEquals(listOf(1.173, 1.2), ChartNumbers.column(listOf("1.173", "1.2")).values)
        assertEquals("€", ChartNumbers.column(listOf("1 €", "2 €")).unit)
    }
    @Test fun valuesAreWrittenAlike() {
        assertEquals(2, ChartNumbers.decimals(listOf(1173.2, 5.0))); assertEquals(0, ChartNumbers.decimals(listOf(3.0, 5.0)))
        assertEquals("1.173,20", ChartNumbers.text(1173.2, 2, Locale.GERMANY)); assertEquals("12%", ChartNumbers.with("12", "%"))
    }

    // ---- kinds ----
    @Test fun theDataDecidesWhenTheKindDoesNotFit() {
        fun kind(asked: String, x: String, y: String) = chart("""{"type":"chart","kind":"$asked","x":[$x],"series":[{"y":[$y]}]}""").kind
        assertEquals("bar", kind("line", "\"Proshop\",\"Bechtle\"", "1,2")); assertEquals("line", kind("line", "\"Jan\",\"Feb\"", "1,2")); assertEquals("line", kind("line", "\"März\",\"Mai\"", "1,2"))
        assertEquals("bar", kind("pie", "\"a\",\"b\"", "-1,2")); assertEquals("pie", kind("pie", "\"a\",\"b\"", "1,2")); assertEquals("pie", kind("donut", "\"a\",\"b\"", "1,2"))
        assertEquals("point", kind("scatter", "1,2", "1,2")); assertEquals("bar", kind("point", "\"a\",\"b\"", "1,2"))
    }
    @Test fun withoutAKindTimeIsALineAndNamesAreBars() {
        assertEquals("line", chart("""{"type":"chart","x":[2020,2021,2022,2023],"y":[1,2,3,4]}""").kind)
        assertEquals("bar", chart("""{"type":"chart","x":["a","b","c","d"],"y":[1,2,3,4]}""").kind)
        assertTrue(ChartData.ordered(listOf("Jan", "Feb 2024"))); assertTrue(ChartData.ordered(listOf("5 hours", "6 hours"))); assertFalse(ChartData.ordered(listOf("Shop 1", "Shop 2"))); assertFalse(ChartData.ordered(listOf("20", "10")))
    }
    @Test fun aLongLineKeepsItsCourse() {
        val c = chart("""{"type":"chart","kind":"line","x":[${(1..70).joinToString(",")}],"y":[${(1..70).joinToString(",")}]}""")
        assertEquals(60, c.x.size); assertEquals(10, c.more)
        assertEquals(c, (UiShow.load(UiShow.toJson(c).toString()) as UiShow.Loaded.Shown).card)
    }

    // ---- the axis ----
    @Test fun barsStartAtZeroAndALineSaysWhereItStarts() {
        val v = listOf(1173.2, 1373.59)
        assertEquals(0.0, ChartScale.of(v, base = true).lo, 0.0)
        ChartScale.of(v, base = false).let { assertFalse(it.zero); assertTrue(it.lo in 1000.0..1173.2 && it.hi >= 1373.59) }
        assertTrue(ChartScale.of(listOf(1.0, 10.0), base = false).zero)
        for (l in listOf(listOf(0.0, 0.0), listOf(5.0, 5.0), listOf(-3.0, -3.0), listOf(-5.0, 10.0), listOf(1e-7, 3e-7), listOf(1e12, 2e12))) for (b in listOf(true, false))
            ChartScale.of(l, b).let { s -> assertTrue("$l", s.hi > s.lo && s.steps.size in 2..12 && l.all { s.at(it) in -0.001f..1.001f }) }
    }

    // ---- a table ----
    @Test fun theTableOfTheReportIsAChart() {
        val t = """
            | Platz | Händler | Brutto (€) | Typ |
            |---|---|---|---|
            | 1 | **BA-Computer (AT)** | **€1.173,20** | Consumer |
            | 2 | **Proshop (DK)** | **€1.176,01** | Consumer |
            | 3 | **Mindfactory (DE)** | **€1.201,67** | Consumer |
        """.trimIndent()
        val c = CardNet.chartIn("Hier:\n\n$t\n\nGut.")!!
        assertEquals(listOf("BA-Computer (AT)", "Proshop (DK)", "Mindfactory (DE)"), c.x); assertEquals(listOf(1173.2, 1176.01, 1201.67), y(c)); assertEquals("€", c.unit); assertEquals("Brutto (€)", c.title)
    }
    @Test fun aTableWithoutNamesOrNumbersIsNone() {
        assertNull(ChartData.ofTable(listOf("a", "b"), listOf(listOf("x", "good"), listOf("y", "bad"))))
        assertNull(ChartData.ofTable(listOf("a", "b"), listOf(listOf("x", "1"), listOf("x", "2"))))
        assertNull(ChartData.ofTable(listOf("a", "b"), listOf(listOf("x", "1"))))
        assertNull(ChartData.ofTable(listOf("Rank", "Name"), listOf(listOf("1", "a"), listOf("2", "b"))))
    }
    @Test fun yearsAreNamesAndColumnsOfOneKindGoTogether() {
        val c = ChartData.ofTable(listOf("Year", "Rent (EUR)", "Food (EUR)", "Rooms"), listOf(listOf("2021", "900", "300", "3"), listOf("2022", "950", "320", "3")))!!
        assertEquals(listOf("2021", "2022"), c.x); assertEquals(listOf("Rent (EUR)", "Food (EUR)"), c.series.map { it.name })
    }

    // ---- reading it ----
    @Test fun rowsAreSortedByValueOrName() {
        val c = chart("""{"type":"chart","x":["b","a","c"],"y":[1,3,null]}""")
        assertEquals(listOf(1, 0, 2), ChartData.order(c, "value", true)); assertEquals(listOf(0, 1, 2), ChartData.order(c, "value", false))
        assertEquals(listOf(1, 0, 2), ChartData.order(c, "name", false)); assertEquals(listOf(0, 1, 2), ChartData.order(c, "", false))
    }
    @Test fun aValueSaysHowFarItIsFromTheLowest() {
        val c = chart(report)
        assertEquals("28.47 EUR more than BA-Computer (AT)", ChartData.against(c, 2, 0, Locale.US)); assertEquals("The lowest", ChartData.against(c, 0, 0, Locale.US))
        assertEquals("1,201.67 EUR", ChartData.value(c, 2, 0, Locale.US))
    }
    @Test fun sharesAreOfTheWhole() {
        val c = chart("""{"type":"pie","labels":["a","b"],"values":[1,3]}""")
        assertEquals("25% (1)", ChartData.value(c, 0, 0, Locale.US)); assertEquals(75.0, ChartData.percent(c, 1), 1e-9)
    }
}
