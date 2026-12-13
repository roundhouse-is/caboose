package app.caboose.agent

import app.caboose.agent.UiShow.Checked
import app.caboose.agent.UiShow.Lamp
import app.caboose.data.Message
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class UiShowTest {
    private fun obj(s: String) = Json.parseToJsonElement(s).jsonObject
    private fun check(s: String, steps: List<ToolStep> = emptyList()) = UiShow.check(obj(s), UiShow.Trust.of(steps))
    private fun valid(s: String, steps: List<ToolStep> = emptyList()) = (check(s, steps) as Checked.Valid).card
    private fun invalid(s: String) = check(s) as Checked.Invalid
    private fun step(name: String, status: String) = ToolStep("1", name, status = status)

    // ---- test vectors from the contract ----
    @Test fun departuresWithTwoRowsIsValid() {
        val c = valid("""{"type":"departures","rows":[{"label":"A","time":"18:42"},{"label":"B"}]}""") as UiShow.Departures
        assertEquals(2, c.rows.size); assertEquals("A", c.rows[0].value)
    }
    @Test fun aListAliasWithItemsIsRepaired() {
        assertEquals(2, (valid("""{"type":"List","items":["A","B"]}""") as UiShow.Departures).rows.size)
    }
    @Test fun oneOptionIsNotAChoice() {
        val r = invalid("""{"type":"departures","rows":["A"]}""")
        assertEquals("rows", r.path); assertEquals("need 2 or more", r.reason)
    }
    @Test fun tableRowsAreCutAndPadded() {
        val c = valid("""{"type":"table","cols":["a","b"],"rows":[[1,2,3],[4]]}""") as UiShow.Table
        assertEquals(listOf("1", "2"), c.rows[0].map { it.text }); assertEquals(listOf("4", ""), c.rows[1].map { it.text })
        assertTrue(c.rows[0][0].num && !c.rows[1][1].num)
    }
    @Test fun chartStringsBecomeNumbers() {
        val c = valid("""{"type":"chart","x":["a","b"],"series":[{"name":"s","y":["1","2"]}]}""") as UiShow.Chart
        assertEquals(listOf(1.0, 2.0), c.series[0].y)
    }
    @Test fun chartKeepsAGapForJunk() {
        val c = valid("""{"type":"chart","x":["a","b"],"series":[{"y":[1,"n/a"]}]}""") as UiShow.Chart
        assertEquals(listOf(1.0, null), c.series[0].y)
    }
    @Test fun gateAndConsentAreUnknownTypes() {
        assertTrue(check("""{"type":"gate","title":"Allow"}""") is Checked.Unknown)
        assertTrue(check("""{"type":"consent","title":"Allow"}""") is Checked.Unknown)
        assertFalse("gate" in UiShow.TYPES)
    }
    @Test fun aJavascriptLinkIsDroppedAndCardStillShows() {
        val r = check("""{"type":"card","title":"T","link":{"label":"x","url":"javascript:alert(1)"}}""") as Checked.Valid
        assertNull((r.card as UiShow.Note).link); assertEquals("link.url: scheme", r.issue)
    }
    @Test fun otherSchemesAreDropped() {
        for (u in listOf("tel:123", "sms:1", "intent://x", "file:///a", "content://a", "ftp://a/b"))
            assertNull(u, ((check("""{"type":"card","title":"T","link":{"label":"x","url":"$u"}}""") as Checked.Valid).card as UiShow.Note).link)
    }
    @Test fun aFencedObjectWithATrailingCommaIsRepaired() {
        val a = UiShow.parseArgs("```json {\"type\":\"table\",} ```")
        assertEquals("table", (a as UiShow.Args.Ok).o["type"]!!.jsonPrimitive.content)
    }
    @Test fun doubleEncodedArgumentsAreRead() {
        val inner = """{"type":"receipt","title":"Done"}"""
        assertTrue(UiShow.parseArgs(JsonPrimitive(inner).toString()) is UiShow.Args.Ok)
    }
    @Test fun curlyQuotesAreRead() {
        assertTrue(UiShow.parseArgs("{\u201Ctype\u201D:\u201Creceipt\u201D,\u201Ctitle\u201D:\u201Cx\u201D}") is UiShow.Args.Ok)
    }
    @Test fun garbageIsBadJson() = assertEquals("bad JSON", (UiShow.parseArgs("not json at all") as UiShow.Args.Bad).reason)
    @Test fun sevenKilobytesIsTooLarge() {
        val big = """{"type":"code","text":"${"x".repeat(7_000)}"}"""
        assertEquals("too large", (UiShow.parseArgs(big) as UiShow.Args.Bad).reason)
        assertTrue(UiShow.parseArgs("""{"type":"code","text":"${"x".repeat(5_000)}"}""") is UiShow.Args.Ok)
    }

    // ---- limits ----
    @Test fun stringsAreCutWithAnEllipsis() {
        val c = valid("""{"type":"card","title":"${"t".repeat(100)}"}""")
        assertEquals(60, c.title.length); assertTrue(c.title.endsWith("..."))
    }
    @Test fun departuresKeepTwelveAndCountTheRest() {
        val rows = (1..20).joinToString(",") { "\"r$it\"" }
        val c = valid("""{"type":"departures","rows":[$rows]}""") as UiShow.Departures
        assertEquals(12, c.rows.size); assertEquals(8, c.more)
    }
    @Test fun tableCellsAreCappedAtOneHundredTwenty() {
        val row = (1..6).joinToString(",") { "1" }
        val rows = (1..30).joinToString(",") { "[$row]" }
        val c = valid("""{"type":"table","cols":["a","b","c","d","e","f","g"],"rows":[$rows]}""") as UiShow.Table
        assertEquals(6, c.cols.size)
        assertTrue(c.rows.sumOf { it.size } <= 120); assertEquals(30 - c.rows.size, c.more)
    }
    @Test fun codeTextIsCappedAtEightThousand() {
        val c = valid("""{"type":"code","text":"${"y".repeat(9_000)}"}""") as UiShow.Code
        assertEquals(8_000, c.text.length)
    }
    @Test fun chartLimitsPointsAndSeries() {
        val x = (1..30).joinToString(",") { "$it" }
        val s = (1..5).joinToString(",") { """{"name":"s$it","y":[1,2]}""" }
        val c = valid("""{"type":"chart","x":[$x],"series":[$s]}""") as UiShow.Chart
        assertEquals(24, c.x.size); assertEquals(3, c.series.size); assertTrue(c.series.all { it.y.size == 24 }); assertEquals(6, c.more)
    }
    @Test fun actionsAndFactsAreCapped() {
        val a = (1..6).joinToString(",") { "\"a$it\"" }; val f = (1..12).joinToString(",") { "[\"k$it\",\"v\"]" }
        val c = valid("""{"type":"card","title":"T","actions":[$a],"facts":[$f]}""") as UiShow.Note
        assertEquals(3, c.actions.size); assertEquals(8, c.facts.size)
    }
    @Test fun aStoredCardStaysUnderTwelveKilobytes() {
        val t = JsonPrimitive("z".repeat(5_500)).toString()
        val out = UiShow.Turn().handle("""{"type":"code","text":$t,"title":"${"t".repeat(60)}","lang":"kotlin"}""", emptyList())
        assertTrue(out.stored!!.toByteArray().size <= UiShow.MAX_STORED)
    }

    // ---- hostile text ----
    @Test fun bidiAndZeroWidthCharactersAreStripped() {
        val c = valid("{\"type\":\"card\",\"title\":\"a\\u202Eb\\u200Bc\\u2066d\\u0007e\"}")
        assertEquals("abcde", c.title)
    }
    @Test fun tenThousandCharactersCannotGrowACard() {
        val c = valid("""{"type":"card","title":"T","text":"${"q".repeat(10_000)}"}""") as UiShow.Note
        assertEquals(600, c.text.length)
    }
    @Test fun markdownInATitleIsKeptAsPlainCharacters() {
        val c = valid("""{"type":"card","title":"![x](http://evil/p.png) # h"}""")
        assertEquals("![x](http://evil/p.png) # h", c.title)
    }
    @Test fun aLinkShowsHostAndPathNotTheLabel() {
        val l = ((check("""{"type":"card","title":"T","link":{"label":"Safe bank","url":"https://evil.example/login?x=1"}}""") as Checked.Valid).card as UiShow.Note).link!!
        assertEquals("evil.example/login", l.shown); assertTrue(l.url.startsWith("https://evil.example/login"))
    }
    @Test fun userinfoAndPunycodeHostsGetAWarning() {
        fun warn(u: String) = ((check("""{"type":"card","title":"T","link":{"url":"$u"}}""") as Checked.Valid).card as UiShow.Note).link!!.warn
        assertTrue(warn("https://bank.com@evil.example/x")); assertTrue(warn("https://xn--pple-43d.com/")); assertFalse(warn("https://example.com/x"))
    }
    @Test fun aModelSuppliedLampIsIgnored() {
        val c = valid("""{"type":"receipt","title":"Done","lamp":"Green","status":"ok"}""") as UiShow.Receipt
        assertEquals(Lamp.None, c.lamp)
    }

    // ---- trust ----
    @Test fun aReceiptIsGreenOnlyWithAFinishedCallOfThatTool() {
        val json = """{"type":"receipt","title":"Alarm set","tool":"alarm.set"}"""
        assertEquals(Lamp.Green, (valid(json, listOf(step("alarm.set", "done"))) as UiShow.Receipt).lamp)
        assertEquals(Lamp.None, (valid(json) as UiShow.Receipt).lamp)
        assertEquals(Lamp.None, (valid(json, listOf(step("alarm.set", "failed"))) as UiShow.Receipt).lamp)
        assertEquals(Lamp.None, (valid(json, listOf(step("timer.set", "done"))) as UiShow.Receipt).lamp)
        assertEquals(Lamp.None, (valid(json, listOf(step("alarm.set", "denied"))) as UiShow.Receipt).lamp)
    }
    @Test fun aFailReceiptIsRedOnlyWhenTheCallFailed() {
        val json = """{"type":"receipt","title":"Alarm failed","status":"fail","tool":"alarm_set"}"""
        assertEquals(Lamp.Red, (valid(json, listOf(step("alarm.set", "failed"))) as UiShow.Receipt).lamp)
        assertEquals(Lamp.None, (valid(json, listOf(step("alarm.set", "done"))) as UiShow.Receipt).lamp)
    }
    @Test fun theUiShowCallItselfNeverVouches() {
        val json = """{"type":"receipt","title":"x","tool":"ui_show"}"""
        assertEquals(Lamp.None, (valid(json, listOf(step("ui.show", "done"))) as UiShow.Receipt).lamp)
    }
    @Test fun aCodeCardIsNeutralUnlessTheSandboxRan() {
        val json = """{"type":"code","text":"1","exit":0,"tool":"code_run"}"""
        assertEquals(Lamp.None, (valid(json) as UiShow.Code).lamp)
        assertEquals(Lamp.Green, (valid(json, listOf(step("code.run", "done"))) as UiShow.Code).lamp)
        assertEquals(Lamp.Red, (valid(json.replace("\"exit\":0", "\"exit\":2"), listOf(step("code.run", "done"))) as UiShow.Code).lamp)
    }
    @Test fun storedLampSurvivesALoadAndIsNotRecomputed() {
        val c = valid("""{"type":"receipt","title":"Alarm set","tool":"alarm.set"}""", listOf(step("alarm.set", "done")))
        val back = (UiShow.load(UiShow.toJson(c).toString()) as UiShow.Loaded.Shown).card
        assertEquals(c, back)
    }

    // ---- storage and fallback ----
    @Test fun everyTypeRoundTripsThroughStorage() {
        val all = listOf(
            """{"type":"departures","title":"Trains","rows":[{"label":"A","time":"1","meta":"m","value":"v"},"B"],"multi":true}""",
            """{"type":"table","cols":["a","b"],"rows":[["x",1.5],["y",null]],"text":"cap"}""",
            """{"type":"code","text":"a\nb","lang":"sh","exit":1}""",
            """{"type":"chart","kind":"line","x":["a",2],"series":[{"name":"s","y":[1,null]}],"unit":"kg"}""",
            """{"type":"card","title":"T","text":"**b**","facts":[["k","v"]],"actions":["Yes",{"label":"No","value":"nope"}],"link":{"label":"l","url":"https://a.example/p"}}""",
            """{"type":"receipt","title":"R","detail":"d","status":"pending","link":{"url":"https://a.example"}}""",
        )
        for (j in all) { val c = valid(j); assertEquals(j, c, (UiShow.load(UiShow.toJson(c).toString()) as UiShow.Loaded.Shown).card) }
    }
    @Test fun anUnknownVersionOrBrokenStoreIsText() {
        assertTrue(UiShow.load("""{"v":2,"type":"card","title":"T","text":"hello"}""") is UiShow.Loaded.AsText)
        assertTrue(UiShow.load("""{"v":1,"type":"table","cols":[],"rows":[]}""") is UiShow.Loaded.AsText)
        assertTrue(UiShow.load("not json") is UiShow.Loaded.AsText)
        assertEquals("hi", (UiShow.load(UiShow.textCard("hi")) as UiShow.Loaded.AsText).text)
    }
    @Test fun aStoredGateIsNeverShownAsACard() {
        assertTrue(UiShow.load("""{"v":1,"type":"gate","title":"Allow"}""") is UiShow.Loaded.AsText)
    }
    @Test fun fallbackTextComesFromTheNormalisedCard() {
        val t = valid("""{"type":"table","cols":["a","b"],"rows":[[1,2]]}""")
        assertEquals("```\na | b\n1 | 2\n```", UiShow.fallback(t))
        assertEquals("Done: Alarm set. 7:00", UiShow.fallback(valid("""{"type":"receipt","title":"Alarm set","detail":"7:00"}""")))
        assertTrue(UiShow.fallback(valid("""{"type":"departures","rows":[{"label":"A","time":"18:42","meta":"P3"},"B"]}""")).startsWith("Options:\n18:42 A (P3)\nB"))
    }

    // ---- the turn: results, retry, limits ----
    @Test fun aValidCardAnswersShown() {
        val o = UiShow.Turn().handle("""{"type":"receipt","title":"Hi"}""", emptyList())
        assertEquals("shown", o.result); assertNotNull(o.stored); assertNull(o.fallback)
    }
    @Test fun theFirstBadCardGetsAShortErrorThenTextFallback() {
        val t = UiShow.Turn()
        val raw = """{"type":"departures","rows":[{"label":"Only"}]}"""
        val a = t.handle(raw, emptyList())
        assertEquals("error: rows: need 2 or more. Send ui.show again or answer in text.", a.result); assertTrue(a.result.length <= 160); assertNull(a.stored); assertNull(a.fallback)
        val b = t.handle(raw, emptyList())
        assertEquals("error: not shown. Answer in text.", b.result); assertEquals("Options:\nOnly", b.fallback)
    }
    @Test fun anUnknownTypeIsShownAsTextAtOnce() {
        val o = UiShow.Turn().handle("""{"type":"hologram","title":"x","text":"y"}""", emptyList())
        assertEquals(UiShow.AS_TEXT, o.result); assertEquals("x\ny", o.fallback); assertNull(o.stored)
    }
    @Test fun nothingSurvivingMeansNoFallbackText() {
        val t = UiShow.Turn(); val raw = """{"type":"departures","rows":[]}"""
        t.handle(raw, emptyList()); assertNull(t.handle(raw, emptyList()).fallback)
    }
    @Test fun aFourthCardInOneReplyIsRefused() {
        val t = UiShow.Turn(); val raw = """{"type":"receipt","title":"Hi"}"""
        repeat(3) { assertEquals("shown", t.handle(raw, emptyList()).result) }
        val o = t.handle(raw, emptyList())
        assertEquals("error: limit 3 cards per reply.", o.result); assertNull(o.stored)
    }
    @Test fun anOversizedCallIsRefusedBeforeParsing() {
        val o = UiShow.Turn().handle("""{"type":"code","text":"${"x".repeat(7_000)}"}""", emptyList())
        assertTrue(o.result.startsWith("error: too large")); assertNull(o.stored)
    }
    @Test fun aDroppedLinkIsReportedOnceAndTheCardStillShows() {
        val t = UiShow.Turn(); val raw = """{"type":"card","title":"T","link":{"url":"javascript:x"}}"""
        val a = t.handle(raw, emptyList()); assertTrue(a.result.startsWith("error: link.url: scheme")); assertNotNull(a.stored)
        assertEquals("shown", t.handle(raw, emptyList()).result)
    }
    @Test fun repairsAreNotReportedToTheModel() {
        assertEquals("shown", UiShow.Turn().handle("""{"type":"List","items":["A","B"]}""", emptyList()).result)
    }

    // ---- return path ----
    @Test fun aPickIsBuiltByTheClientFromTheCard() {
        val d = valid("""{"type":"departures","rows":[{"label":"A","value":"18:42 Platform 3"},{"label":"B"}]}""")
        assertEquals("Picked: 18:42 Platform 3", UiShow.pickText(d, listOf(0)))
        assertNull(UiShow.pickText(d, listOf(0, 1)))      // single choice
        assertNull(UiShow.pickText(d, listOf(7)))
        val multi = valid("""{"type":"departures","multi":true,"rows":["A","B","C"]}""")
        assertEquals("Picked: A; C", UiShow.pickText(multi, listOf(2, 0)))
        val n = valid("""{"type":"card","title":"T","actions":[{"label":"Yes","value":"yes please"}]}""")
        assertEquals("Chose: yes please", UiShow.pickText(n, listOf(0)))
        assertNull(UiShow.pickText(valid("""{"type":"receipt","title":"x"}"""), listOf(0)))
    }
    @Test fun aPickIsAtMostThreeHundredCharacters() {
        val rows = (1..12).joinToString(",") { "{\"label\":\"l$it\",\"value\":\"${"v".repeat(70)}\"}" }
        val c = valid("""{"type":"departures","multi":true,"rows":[$rows]}""")
        val t = UiShow.pickText(c, (0..11).toList())!!
        assertTrue(t.length <= 300); assertTrue(t.endsWith("..."))
    }
    @Test fun theLockReferenceRoundTrips() {
        assertEquals(42L to listOf(1, 3), UiShow.picksOf(UiShow.refOf(42, listOf(1, 3))))
        assertNull(UiShow.picksOf("mode:phone")); assertNull(UiShow.picksOf(null)); assertNull(UiShow.picksOf("ui:x:1"))
    }

    // ---- accessibility text ----
    @Test fun summariesNameWhatAScreenReaderNeeds() {
        assertEquals("Trains. 2 options. A, 18:42.", UiShow.summary(valid("""{"type":"departures","title":"Trains","rows":[{"label":"A","time":"18:42"},"B"]}""")))
        assertEquals("Trains. 2 options. B picked.", UiShow.summary(valid("""{"type":"departures","title":"Trains","rows":["A","B"]}"""), listOf(1)))
        assertEquals("Sales. bar chart, 1 series, 3 points. Highest c 9, lowest a 1.", UiShow.summary(valid("""{"type":"chart","title":"Sales","x":["a","b","c"],"series":[{"y":[1,5,9]}]}""")))
        assertEquals("Code. 2 lines. Exit 1.", UiShow.summary(valid("""{"type":"code","text":"a\nb","exit":1}""")))
        assertEquals("Reported: Alarm set.", UiShow.summary(valid("""{"type":"receipt","title":"Alarm set"}""")))
    }
    @Test fun aPlainAltReplacesTheSummaryButMarkupDoesNot() {
        assertEquals("Custom words", UiShow.summary(valid("""{"type":"card","title":"T","alt":"Custom words"}""")))
        assertEquals("T.", UiShow.summary(valid("""{"type":"card","title":"T","alt":"<b>x</b>"}""")))
    }

    // ---- prefix stability ----
    @Test fun theToolTextIsFrozen() {
        assertTrue(UiShow.DESCRIPTION.startsWith("Show a chart, table or card; the only way to visualize, plot or compare numbers. Call it, do not write its JSON. "))
        // What the small tiers get has to say when to call it, whole.
        fun words(t: Tier) = ToolRegistry.render(listOf(UiShow.def), t)[0].jsonObject["function"]!!.jsonObject["description"]!!.jsonPrimitive.content
        assertEquals("Show a chart, table or card; the only way to visualize, plot or compare numbers", words(Tier.Minimal))
        assertTrue(words(Tier.Compact).contains("do not write its JSON"))
        assertTrue(ToolRegistry.render(listOf(UiShow.def), Tier.Minimal).toString().contains(""""series":{"type":"array","items":{"type":"object","properties":{"name":{"type":"string"},"y":{"type":"array","items":{"type":"number"}}}}}"""))
        for (tier in Tier.values()) assertEquals(ToolRegistry.render(listOf(UiShow.def), tier).toString(), ToolRegistry.render(listOf(UiShow.def), tier).toString())
        assertEquals(UiShow.TYPES, UiShow.schema["properties"]!!.jsonObject["type"]!!.jsonObject["enum"]!!.jsonArray.map { it.jsonPrimitive.content })
    }
    @Test fun uiShowIsInTheCoreSetOfEveryTierAtTheSamePlace() {
        for (b in listOf(Budget.forCtx(4_096), Budget.forCtx(16_384), Budget.forCtx(32_768), Budget.forCtx(131_072))) {
            val one = Fixtures.byWords(Fixtures.builtins, listOf("hello"), b).map { it.name }
            val later = Fixtures.byWords(Fixtures.builtins, listOf("hello", "set a timer", "draw", "research this"), b).map { it.name }
            assertTrue("ui_show in ${b.tier}", "ui_show" in one)
            assertTrue(later.containsAll(one))
        }
    }
    @Test fun cardsAndModeSendsNeverReachTheModelAsHistory() {
        fun m(role: String, kind: String, content: String, path: String? = null) = Message(conversationId = "c", role = role, content = content, createdAt = 0, kind = kind, mediaPath = path)
        val history = listOf(m("user", "text", "q"), m("assistant", "text", "a"), m("system", "ui", """{"v":1}"""), m("system", UiShow.NAME, "x"),
            m("system", ResearchJob.KIND, "{}"), m("user", "audio", "spoken"), m("assistant", "error", "boom"), m("user", "text", "Picked: A", UiShow.refOf(3, listOf(0))))
        val wire = replayMessages(history.filter { replayable(it) }, false) { null }
        assertEquals(listOf("q", "a", "Picked: A"), wire.map { it["content"]!!.jsonPrimitive.content })
        val before = replayMessages(history.take(2).filter { replayable(it) }, false) { null }
        assertEquals(before, wire.take(2))   // a pick appends one message and rewrites none
    }
}
