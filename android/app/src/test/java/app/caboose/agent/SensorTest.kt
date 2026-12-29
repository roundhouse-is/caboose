package app.caboose.agent

import app.caboose.agent.Fixtures.tool
import app.caboose.data.Settings
import app.caboose.folders.FolderMeant
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class SensorTest {
    private val all = Fixtures.builtins
    private val full = Budget.forCtx(131_072)
    private fun answers(vararg p: Pair<String, Double>) = buildJsonObject {
        p.forEach { (k, v) -> put(k, buildJsonObject { put("type", "noul"); put("noul", v) }) }
    }
    private class MemMemo : Sensor.Memo {
        val x = mutableMapOf<String, Set<String>>(); val s = mutableSetOf<String>()
        override fun extras(conv: String) = x[conv]
        override fun seen(conv: String, hash: String) = "$conv:$hash" in s
        override fun save(conv: String, hash: String, extras: Set<String>) { x[conv] = extras; s += "$conv:$hash" }
    }

    /** Whether a named folder is meant goes along with the other questions, once, and holds for the same words later in the chat. */
    @Test fun aNamedFolderIsAskedAboutAlongWithTheRest() = runTest {
        val asks = listOf(FolderMeant.Ask(7, "\"Lisbon\", with the mails about a trip of theirs", about = true, news = true, file = false))
        assertEquals(setOf("needs_tools", "tool:a_x", "folder:7", "folder_news:7"), Sensor.questions(listOf(tool("a_x")), folders = asks).keys)
        val v = Sensor.verdict(answers("needs_tools" to 0.0, "folder:7" to 0.3, "folder_news:7" to 0.1), emptyList(), folders = asks)
        assertEquals("also when no tool is needed", mapOf(7L to FolderMeant.Said(about = true, news = false)), v.folders)
        assertEquals("no answer says nothing", emptyMap<Long, FolderMeant.Said>(), Sensor.verdict(answers("needs_tools" to 0.9), emptyList(), folders = asks).folders)
        val memo = object : Sensor.Memo by MemMemo() {
            val f = mutableMapOf<String, Map<Long, FolderMeant.Said>>()
            override fun folders(conv: String, hash: String) = f[hash].orEmpty()
            override fun saveFolders(conv: String, hash: String, said: Map<Long, FolderMeant.Said>) { f[hash] = said }
        }
        var asked = 0
        suspend fun plan(text: String) = Sensor.planWithMail(memo, Settings(), Fixtures.models(), "c", emptyList(), listOf(text), false, full, folders = asks) { _, _, _, _ -> asked++; v }
        val first = plan("Is there news on Lisbon?"); plan("And the hotel in Lisbon?"); assertEquals(v.folders, first.folders)
        assertEquals("the same words again", v.folders, plan("Is there news on Lisbon?").folders); assertEquals(2, asked)
    }

    @Test fun theModelIsThePreferredDecisionAlias() = assertEquals("decision", Sensor.model(Fixtures.models()))
    @Test fun withoutADecisionAliasTheFirstDecisionModelByIdIsUsed() =
        assertEquals("small-judge", Sensor.model(Fixtures.models().filter { it.id != "decision" }))
    @Test fun noDecisionModelMeansNoSensor() = assertNull(Sensor.model(Fixtures.models().filter { !it.decision }))

    @Test fun oneQuestionPerCandidateAndEachIsNoul() {
        val q = Sensor.questions(listOf(tool("a_x"), tool("b_y")))
        assertEquals(setOf("needs_tools", "tool:a_x", "tool:b_y"), q.keys)
        assertTrue(q.values.all { it.jsonObject["type"]!!.jsonPrimitive.content == "noul" })
    }
    @Test fun candidatesSkipPlannedToolsAndAreNeverCapped() {
        val many = (1..60).map { tool("t$it") }
        assertEquals(60, Sensor.candidates(many, emptyList()).size)
        assertEquals("t60", Sensor.candidates(many, many.take(5)).last().name)
        assertEquals(listOf("t3"), Sensor.candidates(many.take(3), many.take(2)).map { it.name })
    }
    @Test fun aMailboxLateInTheRegistryIsStillAskedAbout() = runTest {
        // A small window, or a model whose list entry says nothing about tools, starts with a few tools: the rest are more than one
        // request asks about, and the mail tools come last in the registry.
        val withMail = Builtins.all + app.caboose.mail.MailTools.all + app.caboose.folders.FolderTool.def
        val b = Budget.forCtx(131_072, toolsUnknown = true)
        val rest = withMail.size - planTools(withMail, b).size
        assertTrue(rest > 24)
        var asked = emptyList<String>()
        val p = Sensor.plan(MemMemo(), Settings(), Fixtures.models(), "c", withMail, listOf("Go over my emails about the laptop repair and get a folder together"), false, b) { _, _, c ->
            asked = c.map { it.name }; Verdict(0.9, c.map { it.name }.filter { it == "email_search" })
        }
        assertTrue("$asked", "email_search" in asked); assertEquals(rest, asked.size)
        // What a mail search is of no use without comes along, and the folders, which go before any search in the mails.
        val carried = planTools(withMail, b, p.extra).map { it.name }
        assertTrue("$carried", carried.containsAll(listOf("email_search", "email_read", app.caboose.folders.FolderTool.NAME)))
    }
    @Test fun everyOfferedToolIsAskedAboutAtASmallWindow() {
        val b = Budget.forCtx(8_192)
        val offered = Builtins.all + app.caboose.mail.MailTools.all
        val asked = Sensor.candidates(offered, planTools(offered, b)).map { it.name }
        listOf("maps_open", "reminder_add", "research").forEach { assertTrue(it, it in asked) }
        assertEquals(offered.size - planTools(offered, b).size, asked.size)
    }
    /** The question quotes the tool text, and a decision model reads a negation or a list in it badly: say what a tool does, in one plain sentence. */
    @Test fun theTextsTheQuestionQuotesSayWhatATooldoes() {
        val text = (Builtins.all + app.caboose.browser.BrowserTools.all).associate { it.name to it.description }
        listOf("web_fetch", "browser_read", "browser_type").forEach { n ->
            assertFalse(n, Regex("""\b(without|never|not|no|don't|doesn't)\b""", RegexOption.IGNORE_CASE).containsMatchIn(text.getValue(n)))
        }
        assertFalse(text.getValue("device_info").contains(","))
    }
    @Test fun aYesNeedsPointEight() {
        assertEquals(0.8, Sensor.ADD_AT, 0.0)
        val c = listOf(tool("a"))
        assertEquals(emptyList<String>(), Sensor.verdict(answers("needs_tools" to 0.9, "tool:a" to 0.79), c).add)
        assertEquals(listOf("a"), Sensor.verdict(answers("needs_tools" to 0.9, "tool:a" to 0.8), c).add)
    }
    @Test fun aToolIsAddedAtTheThreshold() {
        val c = listOf(tool("a"), tool("b"))
        assertEquals(listOf("a"), Sensor.verdict(answers("needs_tools" to 0.9, "tool:a" to Sensor.ADD_AT, "tool:b" to Sensor.ADD_AT - 0.01), c).add)
    }
    @Test fun aMessageThatNeedsNoToolsAddsNothing() {
        val c = listOf(tool("a"))
        assertEquals(emptyList<String>(), Sensor.verdict(answers("needs_tools" to 0.05, "tool:a" to 0.99), c).add)
    }
    @Test fun missingAnswersCountAsNo() = assertEquals(emptyList<String>(), Sensor.verdict(buildJsonObject {}, listOf(tool("a"))).add)

    private val connected = all + tool("home__lights", "Home", "Home/lights", "Turn the lights of a room on or off.") + tool("home__heating", "Home", "Home/heating", "Set the temperature of a room.") + tool("home__fan", "Home", "Home/fan", "Turn the fan on or off.")
    private suspend fun run(memo: Sensor.Memo, texts: List<String>, models: List<app.caboose.net.RhModel> = Fixtures.models(), started: Boolean = texts.size > 1, b: Budget = full,
        ask: suspend (String, String, List<ToolDef>) -> Verdict?) = Sensor.plan(memo, Settings(), models, "c", connected, texts, started, b, askFn = ask)

    @Test fun planAsksOncePerMessageAndRemembersTheAnswer() = runTest {
        val memo = MemMemo(); var calls = 0
        val first = run(memo, listOf("Mach das Licht aus")) { _, _, _ -> calls++; Verdict(0.9, listOf("home__lights")) }
        val again = run(memo, listOf("Mach das Licht aus")) { _, _, _ -> calls++; Verdict(0.9, listOf("home__heating")) }
        assertEquals(setOf("home__lights"), first.extra); assertEquals(SensorPlan.DECISION, first.by)
        assertEquals(first.extra, again.extra); assertEquals(1, calls)
    }
    @Test fun onlyMissingToolsAreAskedAbout() = runTest {
        var asked = emptyList<String>()
        run(MemMemo(), listOf("Mach das Licht aus")) { _, _, c -> asked = c.map { it.name }; Verdict(0.9, emptyList()) }
        assertEquals(listOf("home__lights", "home__heating", "home__fan"), asked)
        run(MemMemo(), listOf("Stell einen Wecker"), b = Budget.forCtx(16_384)) { _, _, c -> asked = c.map { it.name }; Verdict(0.9, emptyList()) }
        assertTrue("alarm_set" in asked && "web_search" !in asked)
    }
    @Test fun aChatThatCarriesEverythingAsksNothing() = runTest {
        var calls = 0
        Sensor.plan(MemMemo(), Settings(), Fixtures.models(), "c", all, listOf("Set an alarm for 7:40"), false, full) { _, _, _ -> calls++; null }
        assertEquals(0, calls)
    }
    @Test fun theDecisionModelWinsOverWords() = runTest {
        assertEquals(emptySet<String>(), run(MemMemo(), listOf("the lights of Paris are lovely")) { _, _, _ -> Verdict(0.02, emptyList()) }.extra)
    }
    @Test fun wordsAnswerOnlyWhenNoDecisionModelDoes() = runTest {
        val silent = run(MemMemo(), listOf("turn off the lights")) { _, _, _ -> null }
        assertTrue("home__lights" in silent.extra); assertEquals(SensorPlan.WORDS, silent.by)
        var calls = 0
        val none = run(MemMemo(), listOf("turn off the lights"), Fixtures.models().filter { !it.decision }) { _, _, _ -> calls++; null }
        assertTrue("home__lights" in none.extra); assertEquals(0, calls)
    }
    @Test fun whatAChatWasGivenKeepsGrowing() = runTest {
        val memo = MemMemo()
        run(memo, listOf("Mach das Licht aus")) { _, _, _ -> Verdict(0.9, listOf("home__lights")) }
        val p = run(memo, listOf("Mach das Licht aus", "und jetzt wärmer bitte")) { _, _, _ -> Verdict(0.9, listOf("home__heating")) }
        assertEquals(listOf("home__lights", "home__heating"), p.extra.toList())
    }
    @Test fun whatAModeBroughtIsNeverPushedOutByALaterTool() = runTest {
        // Only room for one more than the mode brings: the tool of the second message must come after those, also in later turns.
        val memo = MemMemo(); val b = Budget.forCtx(8_192); val mode = Modes.phoneTools.toSet()
        suspend fun turn(texts: List<String>, add: List<String>) =
            planTools(connected, b, Sensor.plan(memo, Settings(), Fixtures.models(), "c", connected, texts, texts.size > 1, b, mode) { _, _, _ -> Verdict(0.9, add) }.extra).map { it.name }
        val first = turn(listOf("water the plants"), emptyList())
        val later = turn(listOf("water the plants", "Mach das Licht aus"), listOf("home__lights", "home__heating"))
        val last = turn(listOf("water the plants", "Mach das Licht aus", "danke dir"), emptyList())
        assertTrue(first.containsAll(mode)); assertTrue("$later", later.containsAll(first)); assertTrue(last.containsAll(later)); assertEquals(b.maxTools, last.size)
    }
    @Test fun aChatFromBeforeTheNotesKeepsTheToolsItHadByWords() = runTest {
        val p = run(MemMemo(), listOf("turn off the lights", "thanks a lot")) { _, _, _ -> Verdict(0.0, emptyList()) }
        assertTrue("home__lights" in p.extra)
        // A new chat has no such past, and one with notes goes by them.
        assertFalse("home__lights" in run(MemMemo(), listOf("thanks a lot")) { _, _, _ -> Verdict(0.0, emptyList()) }.extra)
        val memo = MemMemo(); run(memo, listOf("turn off the lights")) { _, _, _ -> Verdict(0.0, emptyList()) }
        assertFalse("home__lights" in run(memo, listOf("turn off the lights", "thanks a lot")) { _, _, _ -> Verdict(0.0, emptyList()) }.extra)
    }
    @Test fun oneBrowserToolBringsTheOthers() = runTest {
        val p = Sensor.plan(MemMemo(), Settings(), Fixtures.models(), "c", Builtins.all, listOf("Melde dich auf der Seite an"), false, Budget.forCtx(32_768)) { _, _, _ -> Verdict(0.9, listOf("browser_open")) }
        assertTrue(p.extra.containsAll(app.caboose.browser.BrowserTools.names))
    }
    @Test fun whatTheChatModelAskedForStays() = runTest {
        val memo = MemMemo()
        run(memo, listOf("Mach das Licht aus")) { _, _, _ -> Verdict(0.9, emptyList()) }
        Sensor.keep(memo, "c", listOf("Mach das Licht aus"), listOf("home__lights"))
        assertEquals(setOf("home__lights"), run(memo, listOf("Mach das Licht aus", "danke dir")) { _, _, _ -> Verdict(0.0, emptyList()) }.extra)
    }
}
