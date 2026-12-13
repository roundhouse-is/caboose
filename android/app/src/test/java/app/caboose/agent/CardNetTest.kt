package app.caboose.agent

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class CardNetTest {
    private val card = """{"type": "chart", "kind": "bar", "x": ["A", "B"], "series": [{"name": "Price", "y": [1, 2]}]}"""
    private val table = "| Shop | Price (€) |\n|---|---|\n| A | 10 |\n| B | 12 |"
    private fun net(typed: String = "Can you visualize the prices?", on: Boolean = true) = CardNet(on, typed, UiShow.Turn())
    private fun CardNet.done(answer: String, claim: CardNet.Claim = CardNet.Claim()) = runBlocking { end(answer, emptyList()) { _, _ -> claim } }
    private fun said(v: Boolean) = CardNet.Claim(said = v)

    // ---- cards in text ----
    @Test fun aCardInAnAnswerIsTakenOut() {
        for (s in listOf("Here:\n\n```json\n$card\n```\n\nCheap.", "Here:\n\n$card\n\nCheap.", "Here:\n\nui_show($card)\n\nCheap.", "Here:\n\n<tool_call>{\"name\": \"ui_show\", \"arguments\": $card}</tool_call>\n\nCheap.")) {
            val e = net().done(s); assertEquals(s, 1, e.cards.size); assertEquals(s, "Here:\n\nCheap.", e.text); assertEquals("", e.note)
        }
    }
    @Test fun aPythonDictIsReadToo() {
        val hits = CardText.find("=> {'type': 'chart', 'x': ['A', \"B's\"], 'y': [1, None]}")
        assertEquals(1, hits.size); assertEquals(0, hits[0].json.keys.count { it !in setOf("type", "x", "y") })
    }
    @Test fun otherJsonStays() {
        for (s in listOf("""{"type":"list","items":["A","B"]}""", """{"name":"x","type":"chart"}""", """{"type":"bar","data":{"labels":["a","b"],"datasets":[{"data":[1,2]}]},"options":{}}""", """{"type":"chart","x":["a","b"],"y":[1,2],"plugin":"p"}""",
            """{"type":"code","text":"rm"}""", """{"type":"gate","title":"Allow"}""", "fun f() { return 1 }", "{ { {")) { val e = net().done("See\n$s"); assertNull(s, e.text); assertTrue(s, e.cards.isEmpty()) }
    }
    /** Seen with a real model: the JSON came with "No chart was drawn for this answer." */
    @Test fun jsonThatWasAskedForNeedsNoChart() = runBlocking {
        val e = net("What does the JSON of a chart look like?").end("```json\n$card\n```", emptyList()) { _, _ -> CardNet.Claim(asked = true, said = true) }
        assertEquals("", e.note); assertTrue(e.cards.isEmpty())
    }
    @Test fun whoAsksForJsonGetsJson() = net("Give me that as JSON").done(card).let { assertNull(it.text); assertTrue(it.cards.isEmpty()) }
    @Test fun nothingIsDrawnWhereNoCardCanBeShown() = net(on = false).done("$card\n$table", said(true)).let { assertNull(it.text); assertTrue(it.cards.isEmpty()); assertEquals("", it.note) }
    @Test fun aCardThatIsStillBeingWrittenIsNotSeen() {
        val whole = "Here:\n\n```json\n$card\n```"
        assertEquals("Here:", CardText.soFar(whole))
        for (n in whole.indexOf("\"chart\"") + 7..whole.length) assertEquals("Here:", CardText.soFar(whole.take(n)).removeSuffix("```").trim())
        assertEquals("Plain {text", CardText.soFar("Plain {text"))
    }

    // ---- scripts ----
    @Test fun aPrintedCardIsDrawnOnceAndTheModelKnows() {
        val t = UiShow.Turn(); val n = CardNet(true, "plot it", t)
        val (cards, told) = n.printed("code_run", "print(x)", "Data:\n$card", emptyList())
        assertEquals(1, cards.size); assertTrue("drawn" in told)
        assertNull(t.handle(card, emptyList()).stored); assertEquals("shown", t.handle(card, emptyList()).result)
        runBlocking { n.end("Here is the chart.\n$table", emptyList()) { _, _ -> said(true) } }.let { assertTrue(it.cards.isEmpty()); assertEquals("", it.note) }
    }
    @Test fun aScriptThatWantedToDrawIsToldHow() {
        val n = net(); val (cards, told) = n.printed("code_run", "import matplotlib", "Error: the code stopped before its end.", emptyList())
        assertTrue(cards.isEmpty()); assertTrue("ui_show" in told)
        assertEquals(1, n.done(table).cards.size)
        assertEquals("", net().printed("web_fetch", "", card, emptyList()).second)
    }

    /** Seen from a real model: the second chart only put a name right. */
    @Test fun aCardSentAgainTakesThePlaceOfTheFirst() {
        val l = mutableListOf<AgentEvent.Card>()
        fun add(title: String, x: String) = l.put(AgentEvent.Card(UiShow.Turn().handle("""{"type":"chart","title":"$title","x":["$x","b"],"y":[1,2]}""", emptyList()).stored, null))
        add("Week", "Je jeudi"); add("Other", "a"); add("Week", "Jeudi"); add("", "a"); add("", "c")
        assertEquals(4, l.size); assertFalse(l.any { "Je jeudi" in it.stored!! })
    }

    // ---- a chart that is not there ----
    @Test fun anAnswerThatSpeaksOfAChartGetsTheOneOfItsTable() {
        val e = net().done("Here is the bar chart:\n\n$table", said(true))
        assertEquals(1, e.cards.size); assertNull(e.text); assertEquals("", e.note)
        assertEquals(1, net().done(table, CardNet.Claim(asked = true)).cards.size)
        assertTrue(net().done(table).cards.isEmpty())
    }
    @Test fun withoutNumbersToDrawItSaysSo() {
        assertEquals(CardNet.NOTE, net().done("The chart shows 1, 2 and 3.", said(true)).note)
        assertEquals("", net().done("I cannot draw 1, 2 and 3.", CardNet.Claim(asked = true)).note)
    }
    /** Seen on a phone: "The chart couldn't render, so here is the trend in text", and then the line of the app. */
    @Test fun anAnswerThatAlreadySaysItIsNotToldTwice() {
        val t = UiShow.Turn(); t.handle("""{"type":"chart","title":"W"}""", emptyList())
        val words = "The chart could not render, so here is the trend: 82.4, 81.9, 80.7."
        fun note(c: CardNet.Claim) = runBlocking { CardNet(true, "Plot it", t).end(words, emptyList()) { _, _ -> c }.note }
        assertEquals("", note(CardNet.Claim(asked = true, said = true, missing = true))); assertEquals(CardNet.NOTE, note(CardNet.Claim(asked = true)))
    }
    private fun CardNet.more(answer: String, c: CardNet.Claim? = null) = runBlocking { again(answer) { _, _ -> c ?: throw AssertionError("asked") } }
    private fun failed(times: Int) = UiShow.Turn().also { t -> repeat(times) { t.handle("""{"type":"chart","title":"W"}""", emptyList()) } }

    @Test fun aRefusedChartGetsOneMoreTry() {
        val n = CardNet(true, "Plot it", failed(1))
        assertTrue(n.more("The chart could not render.")!!.contains(UiShow.EXAMPLE)); assertNull(n.more("The chart could not render."))
    }
    /** Seen from a real model: "here it is again as a line chart", and no call at all. */
    @Test fun aChartThatIsOnlySpokenOfGetsOneToo() {
        val words = "Same data, here it is again as a line chart: 82.4, 81.9, 80.7."
        assertNotNull(net().more(words, said(true))); assertNotNull(net().more("The chart could not render: 1, 2, 3.", CardNet.Claim(asked = true, missing = true)))
        assertNotNull(net().more("Down from 82.4 to 78.6, by 3.8.", CardNet.Claim(asked = true, wants = true)))
        assertNull(net().more(words, CardNet.Claim(asked = true))); assertNull(net().more("Hello there."))
    }
    @Test fun noMoreTryWhereTheModelTookItOrATableHasTheNumbers() {
        assertNull(CardNet(true, "Plot it", failed(2)).more("Sorry.")); assertNull(CardNet(true, "Plot it", failed(1)).more(table)); assertNull(CardNet(false, "Plot it", failed(1)).more("Sorry."))
        val t = failed(1); t.handle(card, emptyList()); assertNull(CardNet(true, "Plot it", t).more("Here."))
    }
    @Test fun aChartThatStandsInADocumentIsNotMissed() = runBlocking {
        val wrote = listOf(ToolStep("1", app.caboose.documents.DocWrite.LABEL, "{}", "done"))
        assertEquals("", net().end("The report has a chart of 1, 2 and 3.", wrote) { _, _ -> said(true) }.note)
    }
    @Test fun oneAnswerIsJudgedOnce() = runBlocking {
        var n = 0; val c = net(); val ask: suspend (String, String) -> CardNet.Claim = { _, _ -> n++; CardNet.Claim(asked = true) }
        c.again("The rents are 1, 2 and 3.", ask); c.end("The rents are 1, 2 and 3.", emptyList(), ask); assertEquals(1, n)
    }
    @Test fun anAnswerWithoutNumbersCostsNoQuestion() { runBlocking { net().end("Hello there.", emptyList()) { _, _ -> throw AssertionError("asked") } } }

    // ---- errors of a script ----
    @Test fun aTracebackIsAFailure() {
        val r = CodeRun.failed("1\n", "", "Traceback (most recent call last):\nModuleNotFoundError: No module named 'matplotlib'")
        assertTrue(r.startsWith("Error:")); assertTrue("standard library" in r); assertTrue("1\n[stderr]" in r)
        assertFalse("standard library" in CodeRun.failed("", "", "ZeroDivisionError: division by zero"))
    }
}
