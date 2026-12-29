package app.caboose.agent

import app.caboose.agent.Fixtures.tool
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class MoreToolsTest {
    private val home = listOf("lights_set", "heating_set", "devices").map { tool("home__$it", "Home", "Home/$it", "Does $it.") }
    private val all = Builtins.all + home
    private val full = Budget.forCtx(131_072)
    private val small = Budget.forCtx(8_192)
    private fun kit(b: Budget, tools: List<ToolDef> = all, start: Collection<String> = emptySet()) = ToolKit(tools, b, start) { ToolRegistry.render(it, b.tier) }.also { it.next() }
    private fun ToolKit.names() = spec.map { it.jsonObject["function"]!!.jsonObject["name"]!!.jsonPrimitive.content }
    private fun ToolKit.text() = spec.last().jsonObject["function"]!!.jsonObject["description"]!!.jsonPrimitive.content
    private fun ask(vararg n: String) = buildJsonObject { put("names", JsonArray(n.map { JsonPrimitive(it) })) }.toString()

    @Test fun aLargeWindowHasEveryBuiltInToolFromTheStart() {
        val have = kit(full).names()
        assertTrue(have.containsAll(Builtins.all.map { it.name }))
        assertFalse("home__lights_set" in have); assertEquals(MoreTools.NAME, have.last())
    }
    @Test fun nothingMissingMeansNoSuchTool() {
        val k = kit(full, Builtins.all)
        assertNull(MoreTools.spec(Builtins.all, full)); assertFalse(MoreTools.NAME in k.names()); assertFalse(k.takes(MoreTools.NAME))
    }
    @Test fun itNamesWhatIsMissingAndNothingElse() {
        assertTrue(kit(full).text().contains("Home: home__lights_set, home__heating_set, home__devices")); assertFalse(kit(full).text().contains("alarm_set"))
        assertTrue(kit(small).text().contains("alarm_set")); assertFalse(kit(small).text().contains("web_search"))
    }
    @Test fun anAddedToolComesWithTheNextRoundAndKeepsTheOrder() {
        val k = kit(small); val before = k.names(); val words = k.text()
        assertTrue(k.takes(MoreTools.NAME)); val told = k.answer(MoreTools.NAME, ask("alarm_set")); assertTrue(told, told.startsWith("${StepText.FOR_MODEL}Ready: alarm_set."))
        // Red while the step on the screen showed the words for the model, with the name of a tool in them.
        assertEquals("", StepText.shown(MoreTools.LABEL, told))
        assertNull("not before the model has seen its parameters", k.find("alarm_set"))
        k.next()
        assertNotNull(k.find("alarm_set")); assertEquals(setOf("alarm_set"), k.added)
        assertEquals(before, k.names().filter { it in before }); assertEquals(words, k.text())
        assertEquals(all.map { it.name }.filter { it in k.names() } + MoreTools.NAME, k.names())
    }
    @Test fun theNextTurnStartsWithTheSameBytes() {
        val k = kit(small, start = listOf("timer_set")); k.answer(MoreTools.NAME, ask("home__lights_set")); k.next()
        assertEquals(k.spec.toString(), kit(small, start = listOf("timer_set") + k.added).spec.toString())
    }
    @Test fun aToolCalledByNameAloneIsAddedFirst() {
        val k = kit(full)
        assertTrue(k.takes("home__devices")); assertTrue(k.answer("home__devices", "{}").contains("Call it again")); k.next()
        assertFalse(k.takes("home__devices")); assertNotNull(k.find("home__devices"))
        assertFalse("not on offer at all", k.takes("email_send"))
    }
    @Test fun namesMayBeSloppy() {
        assertEquals(listOf("a", "b"), MoreTools.asked("""{"names":"a, b"}""")); assertEquals(listOf("a"), MoreTools.asked("""{"name":["a"]}"""))
        assertEquals(emptyList<String>(), MoreTools.asked("not json")); assertEquals(emptyList<String>(), MoreTools.asked(""))
        val k = kit(full); k.answer(MoreTools.NAME, ask("Home/Devices", "lights_set")); assertEquals(setOf("home__devices", "home__lights_set"), k.added)
    }
    @Test fun aSmallGroupIsAddedWholeAndALargeOneIsListed() {
        val k = kit(full); k.answer(MoreTools.NAME, ask("home")); assertEquals(home.map { it.name }.toSet(), k.added)
        val big = (1..60).map { tool("big__tool_with_a_long_name_number_$it", "Big", "Big/$it", "Job $it.") }
        val l = kit(full, Builtins.all + big)
        assertTrue(l.text().contains("Big: 60 tools, ask for \"Big\""))
        val r = l.answer(MoreTools.NAME, ask("Big")); assertTrue(l.added.isEmpty()); assertTrue(r.contains("big__tool_with_a_long_name_number_7: Job 7."))
    }
    @Test fun anUnknownNameSaysSo() {
        val k = kit(full); val r = k.answer(MoreTools.NAME, ask("teleport")); assertTrue(r.contains("There is no tool \"teleport\"")); assertTrue(r.contains("If none fits")); assertTrue(k.added.isEmpty())
    }
    @Test fun aFullChatSaysSoAndStaysWithinItsLimit() {
        val k = kit(small); val first = listOf("alarm_set", "timer_set", "calendar_add", "message_draft", "open_url", "device_info")
        k.answer(MoreTools.NAME, ask(*first.toTypedArray())); val had = k.defs.map { it.name }
        assertTrue(had.size <= small.maxTools); assertTrue(had.containsAll(first.take(2)))
        // One that found no room before has none now either: the chat is full, while a new chat has room for it.
        val left = first.first { it !in had }
        val r = k.answer(MoreTools.NAME, ask(left))
        assertTrue(r, r.contains("No room in this chat for: $left")); assertEquals(had, k.defs.map { it.name }); assertFalse(left in k.added)
        // All of the answer is for the model, "No room" too, and a step shows none of it. Red while only some lines carried the mark.
        assertTrue(r, r.lines().all { it.startsWith(StepText.FOR_MODEL) }); assertEquals("", StepText.shown(MoreTools.LABEL, r))
    }
    @Test fun aStepSavedBeforeTheMarkShowsNoneOfIt() {
        val old = "Ready: alarm_set. Call what you need now.\nNo room in this chat for: timer_set. Tell the user that a new chat has room for it."
        assertEquals("", StepText.shown(MoreTools.LABEL, old))
        // The block of tools that a model without tools of its own reads after the answer is for the model too.
        val more = StepText.forModelAll("Ready: x.\n\nThese tools can also be called now, in the same way:\n- y(a)")
        assertEquals("${StepText.FOR_MODEL}Ready: x.\n\n${StepText.FOR_MODEL}These tools can also be called now, in the same way:\n${StepText.FOR_MODEL}- y(a)", more)
        assertEquals(more, StepText.forModelAll(more))
    }
    @Test fun aStepThatWentBackShowsNoWordsOfTheModel() {
        val back = "Nothing was added yet. For Thu 14 Jan 2027 the source has 09:00 to 16:00. Call the tool again now with what is right."
        assertEquals(back, StepText.shown("calendar.add", back)); assertEquals("", StepText.shown("calendar.add", back, corrected = "The mail says 09:00 to 16:00, not until 18:00."))
    }
    @Test fun aLongServerCannotFillASmallWindow() {
        val heavy = (1..10).map { n -> ToolDef("x__$n", "X/$n", "d", buildJsonObject { put("type", "object"); put("properties", buildJsonObject { repeat(60) { put("field_number_$it", buildJsonObject { put("type", "string") }) } }) }, "remote", "ask", "X") { _, _ -> "" } }
        for (b in listOf(small, Budget.forCtx(16_384), Budget.forCtx(32_768))) {
            val k = kit(b, Builtins.all + heavy); k.answer(MoreTools.NAME, ask(*heavy.map { it.name }.toTypedArray()))
            assertTrue("${b.ctx}", estTokens(ToolRegistry.render(k.defs, b.tier).toString()) <= b.toolTokens)
        }
    }
    @Test fun aToolTheRunMayNotUseIsNeitherNamedNorAdded() {
        // A scheduled run is held to what its draft showed before the kit is made.
        val k = kit(full, Builtins.all.filter { it.name in setOf("web_search", "alarm_set") } + home.take(1))
        assertEquals(listOf("web_search", "alarm_set", "home__lights_set"), k.names())
        assertFalse(k.takes("calendar_add")); k.answer(MoreTools.NAME, ask("calendar_add", "home__devices")); assertTrue(k.added.isEmpty())
    }
    @Test fun noToolsMeansNothingToAsk() { val k = kit(full, emptyList()); assertFalse(k.takes(MoreTools.NAME)); assertTrue(k.spec.isEmpty()) }
}
