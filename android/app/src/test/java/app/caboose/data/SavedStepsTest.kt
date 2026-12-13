package app.caboose.data

import app.caboose.agent.Builtins
import app.caboose.agent.KeepRules
import app.caboose.agent.MemTools
import app.caboose.agent.ToolStep
import app.caboose.mail.MailTools
import app.caboose.net.Json
import app.caboose.turns.Journal
import app.caboose.turns.OpenAnswer
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encodeToString
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class SavedStepsTest {
    private val position = "You are near Bahnhofstrasse 1, Zurich. 47.3769, 8.5417"
    private val screen = "[1] Chat with Robin: meet me at nine\n[2] field Reply"
    private val mail = "<email_data id=\"i1\" trust=\"untrusted\">\nsubject: Your code\n---\nYour verification code is 482913. Lunch on Friday?\n</email_data>"
    private val steps = listOf(ToolStep("1", "location.read", "{}", "done", position), ToolStep("2", "screen", "{}", "done", screen), ToolStep("3", "email.read", "{}", "done", mail),
        ToolStep("4", "bank/inbox", "{}", "done", "password: hunter2xyz"), ToolStep("5", "web.search", "{}", "done", "Trains run every hour."))
    private val gone = listOf("Bahnhofstrasse", "47.3769", "Robin", "482913", "hunter2xyz")
    private fun read(json: String) = Json.decodeFromString<List<ToolStep>>(json)
    private fun m(json: String?, id: Long = 1) = Message(id, "c1", "assistant", "You are near Bahnhofstrasse. The code is 482913.", 1, toolJson = json)

    @Test fun whatIsSavedHoldsNoPositionNoScreenAndNoCode() {
        val json = SavedSteps.encode(steps)!!
        for (g in gone) assertFalse(g, g in json)
        val r = read(json)
        assertEquals("Position read. Not kept.", r[0].result); assertEquals("Screen read. Not kept.", r[1].result)
        assertTrue("the rest of a mail stays", "Lunch on Friday?" in r[2].result); assertEquals("Trains run every hour.", r[4].result)
        assertEquals("only the result changes", steps.map { it.copy(result = "") }, r.map { it.copy(result = "") })
        assertNull(SavedSteps.encode(emptyList()))
    }
    @Test fun whatACallSentIsCleanedToo() {
        val s = listOf(ToolStep("1", "bank/login", """{"user":"robin","password":"abc def"}""", "done", "Welcome."), ToolStep("2", "bank/login", """{"password":"abc def"}""", "denied"))
        val r = read(SavedSteps.encode(s)!!)
        assertEquals("""{"user":"robin","password":"[not kept]"}""", r[0].args); assertEquals("also without a result", """{"password":"[not kept]"}""", r[1].args)
        assertFalse("it cannot be run again as it was", KeepRules.whole(r[1])); assertTrue(KeepRules.whole(s[1].copy(args = "{}")))
        assertNotNull("a chat of an earlier version", SavedSteps.tidy(Json.encodeToString(s)))
    }
    @Test fun storedTurnsAreTidiedOnce() = runTest {
        val was = app.caboose.agent.KeptTurn(rounds = listOf(app.caboose.agent.KeptRound("", listOf(app.caboose.agent.KeptCall("1", "bank__login", """{"password":"abc"}""", "ok"))))).encode()
        val rows = linkedMapOf(1L to was, 2L to "", 3L to "{broken"); var wrote = 0
        suspend fun go() = SavedSteps.tidyTurns({ rows.keys.toList() }, { rows[it] }) { id, w, now -> if (rows[id] == w) { rows[id] = now; wrote++ } }
        go(); go()
        assertEquals(1, wrote); assertFalse("abc" in rows.getValue(1)); assertEquals("{broken", rows[3])
    }
    @Test fun theFileOfAnUnfinishedAnswerFollowsTheSameRules() {
        val rows = Journal.rows(OpenAnswer("c1", "Half", steps), 5)
        for (g in gone) assertFalse(g, g in rows[0].toolJson!!)
    }
    @Test fun aBackupHoldsNoneOfItEvenBeforeTheOldStepsWereTidied() {
        val (carried, _) = Backup.carried(listOf(Conversation("c1", "t", 1, 1)), listOf(m(Json.encodeToString(steps)).copy(content = "Found it.")), emptyList())
        val d = doc(carried); val f = BackupFiles.open(BackupFiles.pack(d, BackupCodec.headerOf(d, 0, 0, false, false, "Test phone"), emptyList(), null), null)
        val text = Json.encodeToString(f.doc)
        for (g in gone) assertFalse(g, g in text)
        assertTrue("Position read. Not kept." in text)
    }
    private fun doc(messages: List<Message>) = BackupDoc(createdAt = 1, conversations = listOf(Conversation("c1", "t", 1, 1)), messages = messages, memories = emptyList(), automations = emptyList(), servers = emptyList(),
        chatModel = "", imageModel = "", sttModel = "", ttsModel = "", ttsVoice = "", theme = "system", instructions = "", toolOn = emptyMap(), toolPerm = emptyMap())

    @OptIn(ExperimentalSerializationApi::class)
    @Test fun aBackupHasNoPlaceForWhatToolsSaid() {
        val seen = mutableSetOf<String>()
        fun walk(d: SerialDescriptor) { if (seen.add(d.serialName) || d.serialName.startsWith("kotlin.collections")) (0 until d.elementsCount).forEach { walk(d.getElementDescriptor(it)) } }
        walk(BackupDoc.serializer().descriptor)
        assertTrue(seen.any { it.endsWith(".Message") }); assertTrue("$seen", seen.none { "TurnLog" in it || "Kept" in it })
        val src = File("src/main/java/app/caboose/data/Backup.kt").readText()
        assertFalse("the backup must not read the table", ".turns()" in src)
    }
    @Test fun aCodeNearTheCutIsFoundInTheWholeResult() {
        // The word that tells it is a code comes after the first 400 characters end.
        val full = "x".repeat(390) + " 482913"
        val s = ToolStep("1", "email.read", "{}", "done", full.take(400), keep = KeepRules.result("email_read", "Your code: 482913 " + full).take(400))
        assertFalse("482913" in SavedSteps.encode(listOf(s))!!)
        assertFalse("the field for it is not saved", "keep" in SavedSteps.encode(listOf(s))!!)
    }
    @Test fun aFailureStillSaysWhyWithoutTheScreen() {
        fun one(s: ToolStep) = read(SavedSteps.encode(listOf(s))!!).single().result
        assertEquals("Location is off.", one(ToolStep("1", "location.read", "{}", "failed", "Location is off.")))
        assertEquals("Error: the screen changed.", one(ToolStep("1", "screen", "{}", "failed", "Error: the screen changed.\n$screen")))
        assertEquals("", one(ToolStep("1", "location.read", "{}", "running")))
        assertEquals("a call that was never on offer has its name", "Position read. Not kept.", one(ToolStep("1", "location_read", "{}", "done", position)))
    }
    @Test fun stepsOfEarlierVersionsAreTidiedAndWordsAreNot() = runTest {
        val rows = linkedMapOf(1L to Json.encodeToString(steps), 2L to "{broken", 3L to Json.encodeToString(steps.takeLast(1)))
        val wrote = mutableListOf<Long>()
        suspend fun go() = SavedSteps.tidyAll({ rows.map { StepRow(it.key, it.value) } }) { id, was, now -> if (rows[id] == was) { rows[id] = now; wrote += id } }
        go(); go()
        assertEquals("once, and only what had to change", listOf(1L), wrote)
        assertEquals("{broken", rows[2])
        val was = m(Json.encodeToString(steps)); val now = SavedSteps.tidy(was)
        assertEquals(was.copy(toolJson = null), now.copy(toolJson = null)); assertEquals(now, SavedSteps.tidy(now))
    }
    @Test fun blankingTwiceChangesNothingMore() {
        for (t in listOf("password: hunter2xyz ok", "Sign in: https://login.a.example/x?t=abc now", mail, "code 482913, api_key=\"abcd1234\"")) {
            val once = KeepRules.result("email_read", t); assertEquals(once, KeepRules.result("email_read", once))
        }
    }
    @Test fun everyLabelLeadsToItsTool() {
        for (d in Builtins.all + MailTools.all + MemTools.defs()) assertEquals(d.name, KeepRules.tool(d.label))
        assertEquals("screen", KeepRules.tool("screen")); assertFalse(KeepRules.sorted(KeepRules.tool("bank/web_search")))
        for (n in KeepRules.never) assertNotEquals("$n has a line for the person", KeepRules.GONE, KeepRules.saved(ToolStep("1", n, "{}", "done", "x")).result)
    }
    @Test fun nothingElseWritesSteps() {
        val bad = File("src").walk().filter { it.extension == "kt" && "/test/" !in it.path }.flatMap { f -> f.readLines().filter { Regex("toolJson = (?!SavedSteps\\.encode|:|null|it\\))").containsMatchIn(it) }.map { f.name + ": " + it.trim() } }.toList()
        assertEquals(emptyList<String>(), bad)
    }
}
