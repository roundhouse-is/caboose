package app.caboose.agent

import app.caboose.agent.Fixtures.tool
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.*
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class PlanTest {
    private val all = Fixtures.builtins
    /** A window where the base set is small, so that what a message adds can be seen. */
    private val mid = Budget.forCtx(32_768)
    private val full = Budget.forCtx(131_072)
    private val tiny = Budget.forCtx(8_192)
    private fun names(texts: List<String>, b: Budget = mid, tools: List<ToolDef> = all, extra: Set<String> = emptySet()) =
        Fixtures.byWords(tools, texts, b, extra).map { it.name }

    @Test fun sameChatSamePlan() {
        val t = listOf("set a timer for 5 minutes", "draw a logo")
        assertEquals(names(t), names(t))
    }
    @Test fun noIntentGivesOnlyTheCoreSet() {
        assertEquals(listOf("web_search", "web_fetch", "code_run", "memory_save", "memory_search", "ui_show"), names(listOf("hello there")))
        assertEquals(listOf("web_search", "code_run", "memory_save", "ui_show"), names(listOf("hello there"), tiny))
    }
    @Test fun intentWordsAddTheirTool() {
        assertTrue("timer_set" in names(listOf("set a timer for 5 minutes")))
        assertTrue("alarm_set" in names(listOf("wake me at 7")))
        assertTrue("calendar_add" in names(listOf("add a meeting")))
        assertTrue("image_generate" in names(listOf("draw a logo")))
        assertTrue("device_info" in names(listOf("is the battery low")))
        assertFalse("timer_set" in names(listOf("hello")))
    }
    @Test fun resultFollowsRegistryOrder() {
        val order = all.map { it.name }
        val n = names(listOf("draw a logo and set an alarm and open https://x.example"))
        assertEquals(order.filter { it in n }, n)
    }
    @Test fun aLaterMessageOnlyAdds() {
        val msgs = listOf("hello", "set a timer for 5 minutes", "draw a picture", "open the website", "what is the battery", "text mom", "alarm tomorrow")
        for (b in listOf(full, tiny, Budget.forCtx(32_768))) {
            var prev = emptyList<String>()
            for (i in 1..msgs.size) {
                val cur = names(msgs.take(i), b)
                assertTrue("lost a tool at message $i for cap ${b.maxTools}", cur.containsAll(prev))
                prev = cur
            }
        }
    }
    @Test fun tierCapsTheCount() {
        val all7 = listOf("draw a logo set an alarm a timer a meeting text mom open the website battery")
        assertEquals(tiny.maxTools, names(all7, tiny).size)
        assertEquals(12, names(all7, Budget.forCtx(131_072, toolsUnknown = true)).size)
        val many = all + (1..90).map { tool("srv__$it", "Srv", "Srv/$it", "words") }
        assertEquals("the count is of what comes on top of the base", baseTools(many, full).size + full.maxTools, names(listOf("words"), full, many).size)
    }
    @Test fun coreSurvivesTheCap() {
        val n = names(listOf("draw a logo set an alarm a timer a meeting text mom open the website battery"), tiny)
        assertTrue(n.containsAll(listOf("web_search", "code_run", "memory_save", "ui_show")))
    }
    @Test fun remoteToolsJoinByKeywordOverlapAfterBuiltins() {
        val remote = tool("issue_list", group = "Forge", label = "List issues", description = "List open issues in a repository")
        val n = names(listOf("show my open issues"), tools = all + remote)
        assertEquals("issue_list", n.last())
        assertFalse("issue_list" in names(listOf("hello"), tools = all + remote))
    }
    @Test fun aRemoteToolIsPulledInByItsGroupName() {
        val remote = tool("zzz", group = "Forge", description = "")
        assertTrue("zzz" in names(listOf("check forge for me"), tools = all + remote))
    }
    @Test fun theHigherScoringRemoteToolWinsTheLastSlot() {
        val a = tool("a_one", "Srv", "alpha", "alpha")
        val b = tool("b_two", "Srv", "alpha", "alpha beta gamma")
        val n = names(listOf("alpha beta gamma"), mid.copy(maxTools = 7), tools = all + a + b)
        assertTrue("b_two" in n); assertFalse("a_one" in n)
    }
    @Test fun aLaterRemoteHitNeverDisplacesAnEarlierOne() {
        val a = tool("first_tool", "Srv", "zebra", "zebra")
        val b = tool("second_tool", "Srv", "giraffe", "giraffe giraffe giraffe giraffe")
        val cap = tiny.copy(maxTools = 5)
        val one = names(listOf("zebra"), cap, all + a + b)
        val two = names(listOf("zebra", "giraffe giraffe giraffe giraffe"), cap, all + a + b)
        assertTrue("first_tool" in one); assertTrue(two.containsAll(one))
    }
    @Test fun sensorExtrasAreCarriedAndGrowOnly() {
        assertTrue("device_info" in names(listOf("hello"), extra = setOf("device_info")))
        val before = names(listOf("hello"), extra = setOf("device_info"))
        assertTrue(names(listOf("hello", "set a timer"), extra = setOf("device_info")).containsAll(before))
    }
    @Test fun extrasForMissingToolsAreIgnored() = assertEquals(names(listOf("hello")), names(listOf("hello"), extra = setOf("nope")))

    // ---- tail ----
    private val at = ZonedDateTime.of(2030, 1, 2, 9, 5, 0, 0, ZoneId.of("UTC"))
    @Test fun tailCarriesTheTimeInEveryLanguage() = listOf("remind me tomorrow", "When is the next train to Bern", "Wann geht der nächste Zug nach Bern", "次の電車は").forEach {
        assertTrue(it, buildTail(it, "sys", emptyList(), at).contains("Now: Wed 2 Jan 2030, 09:05 UTC"))
    }
    /** Without the word, a model said "tomorrow, Monday 28 December" on a Saturday in 11 of 12 answers, and set the reminder for it. With only that word, "übermorgen" was a day late. */
    @Test fun theNextDaysHaveTheirWeekdayAndTheFirstTwoTheirNames() = assertTrue(buildTail("hi", "sys", emptyList(), ZonedDateTime.of(2026, 12, 29, 23, 5, 0, 0, ZoneId.of("UTC"))).contains("UTC. Next days: tomorrow Wed 30 Dec, the day after tomorrow Thu 31 Dec, Fri 1 Jan 2027, Sat 2 Jan 2027, Sun 3 Jan 2027, Mon 4 Jan 2027."))
    /** Late in the evening, east of UTC, and over both changes of the clocks, one of them at midnight. The iPhone has the same cases. */
    @Test fun theNextDaysAreThoseOfTheCalendarHere() {
        for ((zone, at, days) in listOf(
            Triple("Pacific/Kiritimati", "2026-12-30T10:30:00Z", "Fri 1 Jan 2027, the day after tomorrow Sat 2 Jan 2027, Sun 3 Jan 2027"),
            Triple("Europe/Vienna", "2027-03-26T22:59:00Z", "Sat 27 Mar, the day after tomorrow Sun 28 Mar, Mon 29 Mar"),
            Triple("Europe/Vienna", "2026-10-24T21:30:00Z", "Sun 25 Oct, the day after tomorrow Mon 26 Oct, Tue 27 Oct"),
            Triple("Africa/Cairo", "2026-04-22T22:10:00Z", "Fri 24 Apr, the day after tomorrow Sat 25 Apr, Sun 26 Apr"),
        )) buildTail("hi", "sys", emptyList(), java.time.Instant.parse(at).atZone(ZoneId.of(zone))).let { assertTrue(it, it.contains("Next days: tomorrow $days, ")) }
    }
    /** The name of a zone has a city in it, which models took for where the person is. The change of the clocks is said, so that a time months ahead is right. */
    @Test fun theTimeSaysHowFarItIsFromOthersAndNamesNoCity() {
        fun said(zone: String, from: ZonedDateTime = at) = buildTail("hi", "sys", emptyList(), from.withZoneSameInstant(ZoneId.of(zone))).substringBefore(". Next days")
        assertTrue(said("Europe/Vienna").endsWith("10:05 GMT+01:00, from 31 Mar GMT+02:00"))
        assertTrue(said("Europe/Vienna", at.plusMonths(6)).endsWith("11:05 GMT+02:00, from 27 Oct GMT+01:00"))
        assertTrue(said("Europe/Lisbon").endsWith("09:05 GMT, from 31 Mar GMT+01:00"))
        assertTrue(said("Asia/Tokyo").endsWith("18:05 GMT+09:00"))
        assertTrue("a voice model gets the offset alone", RtSetup.tail(at.withZoneSameInstant(ZoneId.of("Europe/Vienna"))).contains("10:05 GMT+01:00. Next days"))
    }
    /** What a tool gets is local time, and the zone of the phone makes it right on the other side of the change. */
    @Test fun aTimeAfterTheChangeOfTheClocksIsRight() {
        val june = app.caboose.calendar.CalendarAdd.events(Json.parseToJsonElement("""{"events":[{"title":"Dentist","start":"2030-06-10T15:00"}]}""").jsonObject, ZoneId.of("Europe/Vienna")).single()
        assertEquals(java.time.Instant.parse("2030-06-10T13:00:00Z").toEpochMilli(), june.begin)
    }
    @Test fun tailAddsAtMostThreeMatchingMemoriesNotAlreadyInTheSystemPrompt() {
        val mem = listOf("likes porridge milk", "porridge flour allergy", "porridge bran daily", "porridge cakes on friday", "unrelated fact")
        val t = buildTail("what about porridge things", "known: porridge flour allergy", mem, at)
        assertTrue(t.contains("likes porridge milk") && t.contains("porridge bran daily") && t.contains("porridge cakes on friday"))
        assertFalse(t.contains("allergy")); assertFalse(t.contains("unrelated"))
    }
    @Test fun theLanguageStandsLastRightBehindTheMessage() {
        val t = buildTail("Plot my weight Jan 82.4", "sys", listOf("Möchte 78 kg weight."), at)
        assertTrue(t, t.contains("Also known: Möchte 78 kg weight. Write the reply, cards and documents in the language of the user's words above") && t.endsWith("unless they ask for another.]"))
        for (none in listOf("", "82.4?")) assertFalse("a photo or a number has no language", "language" in buildTail(none, "sys", emptyList(), at))
    }
    @Test fun tailIsDeterministic() = assertEquals(buildTail("remind me today", "s", listOf("x today"), at), buildTail("remind me today", "s", listOf("x today"), at))
    @Test fun aSpokenTailCarriesTheLiveLineAndATypedOneDoesNot() {
        val typed = buildTail("Can you hear me right now?", "sys", emptyList(), at)
        val spoken = buildTail("Can you hear me right now?", "sys", emptyList(), at, spoken = true)
        assertFalse(typed.contains(LiveText.TAIL))
        assertTrue(spoken.endsWith("\n\n" + LiveText.TAIL))
        assertEquals(typed, buildTail("Can you hear me right now?", "sys", emptyList(), at, spoken = false))
    }
    @Test fun theLiveWordsMatchTheSharedCases() {
        val live = Json.parseToJsonElement(javaClass.getResource("/live.json")!!.readText()).jsonObject
        assertEquals(live.getValue("tail").jsonPrimitive.content, LiveText.TAIL)
        assertEquals(live.getValue("instructions").jsonPrimitive.content, LiveText.INSTRUCTIONS)
        assertEquals(live.getValue("tooLong").jsonPrimitive.content, LiveText.TOO_LONG)
        assertEquals(live.getValue("placeholder").jsonPrimitive.content, LiveText.NO_TRANSCRIPT)
        assertEquals(live.getValue("spoken").jsonPrimitive.content, LiveText.SPOKEN_TURN)
        for (c in live.getValue("asked").jsonArray.map { it.jsonObject }) { fun s(k: String) = c.getValue(k).jsonPrimitive.content
            assertEquals(s("text"), LiveText.asked(s("question"), s("heard"), "goes_on" in c, c["did"]?.jsonPrimitive?.content.orEmpty())) }
    }
    /** Only a server that hears no turns, such as llama.cpp, gets fewer words, and never without those about what was done and what is kept. */
    @Test fun theVoiceModelIsNotToldOfToolsItLacksWhereItHearsNoTurns() {
        val words = Json.parseToJsonElement(javaClass.getResource("/live.json")!!.readText()).jsonObject.getValue("untold").jsonObject
        fun all(k: String) = words.getValue(k).jsonArray.map { it.jsonPrimitive.content }
        for (tier in listOf(Tier.Full, Tier.Minimal)) for (temporary in listOf(false, true)) {
            val chat = ContextEngine.head(tier, temporary) + "\n\nUser instructions:\nCall me Müller. 🙂"
            val c = app.caboose.realtime.RtConfig(LiveText.instructions(chat), kotlinx.serialization.json.JsonArray(emptyList()), emptyList(), 24_000, 4, null)
            fun told(own: Boolean) = app.caboose.realtime.RtWire.sessionUpdate(c, own).getValue("session").jsonObject.getValue("instructions").jsonPrimitive.content
            assertEquals("others get the whole prompt", chat + "\n\n" + LiveText.INSTRUCTIONS, told(own = false))
            val own = told(own = true)
            for (w in all("gone")) assertFalse("$tier $temporary: $w", w in own)
            for (w in all("kept") + (if (temporary) all("temporary") else emptyList()) + "Call me Müller. 🙂") assertTrue("$tier $temporary: $w", w in own)
            assertFalse("no gaps", "  " in own || " \n" in own)
        }
    }
    @Test fun withTailAppendsToPlainAndFirstTextPartOnly() {
        val plain = kotlinx.serialization.json.buildJsonObject { put("role", kotlinx.serialization.json.JsonPrimitive("user")); put("content", kotlinx.serialization.json.JsonPrimitive("hi")) }
        assertEquals("hi[t]", (withTail(plain, "[t]")["content"] as kotlinx.serialization.json.JsonPrimitive).content)
        val img = userImageMessage("look", "QUJD")
        val w = withTail(img, "[t]").toString()
        assertTrue(w.contains("look[t]")); assertTrue(w.contains("QUJD")); assertEquals(1, Regex("\\[t]").findAll(w).count())
        assertSame(plain, withTail(plain, ""))
    }

    // ---- capResult ----
    @Test fun shortResultsPassThrough() = assertEquals("abc", capResult("abc", 3))
    @Test fun longResultsKeepHeadAndTailWithAFixedMarker() {
        val r = ("H" + "x".repeat(3_000) + "T")
        val c = capResult(r, 1_500)
        assertTrue(c.startsWith("H")); assertTrue(c.endsWith("T"))
        assertTrue(c.contains("…[${r.length - 1_500} characters left out]…"))
        assertEquals(c, capResult(r, 1_500))
        assertEquals(r.take(1_000), c.take(1_000)); assertEquals(r.takeLast(500), c.takeLast(500))
    }
}

class MemTailTest {
    @org.junit.Test fun rankedMemoriesRideTheTailWithoutWordOverlap() {
        val now = java.time.ZonedDateTime.parse("2026-12-11T10:00:00+01:00")
        val hits = listOf("Decision: tokens stay on the phone")
        assertFalse(buildTail("hello there", "sys", hits, now).contains("tokens"))
        val t = buildTail("hello there", "sys", hits, now, ranked = true)
        assertTrue(t.contains("tokens stay on the phone")); assertTrue(t.startsWith("\n\n[Background"))
    }
}
