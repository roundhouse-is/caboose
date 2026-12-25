package app.caboose.computer

import app.caboose.scan.CodeEye
import app.caboose.ui.SettingsInput
import app.caboose.ui.SettingsRows
import app.caboose.ui.greyOf
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.Assert.*
import org.junit.Test
import java.nio.ByteBuffer
import java.time.ZoneOffset

/** Both phones say the same on the pages of a computer, see `computer/pages.json`. */
class ComputerPageWordsTest {
    private val all = Json.parseToJsonElement(javaClass.getResource("/computer/pages.json")!!.readText()).jsonObject
    private val now = all.getValue("now").jsonPrimitive.long; private val last = all.getValue("last").jsonPrimitive.long
    private fun of(key: String) = all.getValue(key).jsonArray.map { it.jsonObject }.also { assertTrue(it.isNotEmpty()) }
    private fun JsonObject.word(key: String) = get(key)?.takeIf { it != JsonNull }?.jsonPrimitive?.content
    private fun JsonObject.num(key: String) = get(key)?.jsonPrimitive?.long
    private fun JsonObject.line() = word("title")?.let { ComputerPageWords.Line(it, word("rest").orEmpty()) }
    private fun JsonObject.standing(): Standing = when (word("standing")) {
        "NoNetwork" -> Standing.NoNetwork; "Away" -> Standing.Away(last); "Closed" -> Standing.Off(false); "Uninstalled" -> Standing.Off(true)
        "Paused" -> Standing.Paused(num("until")); "Waiting" -> Standing.Waiting; "ConnectAgain" -> Standing.ConnectAgain; "KeyShut" -> Standing.KeyShut
        "Removed" -> Standing.Removed(num("until")); "VisitOver" -> Standing.VisitOver; "Ready" -> Standing.Ready
        else -> error("unknown standing")
    }

    @Test fun aCodeIsThatOfAComputerOrNot() = of("codes").forEach { assertEquals(it.toString(), it.word("read"), ConnectCode.read(it.word("text")!!).name) }

    @Test fun everyReasonHasItsWords() {
        val cases = of("not")
        assertEquals(NotConnected.entries.map { it.name }.toSet(), cases.map { it.word("why") }.toSet())
        cases.forEach { assertEquals(it.line(), ComputerPageWords.not(NotConnected.valueOf(it.word("why")!!))) }
    }

    @Test fun anotherCodeIsOfferedOnlyWhereItHelps() =
        assertEquals(all.getValue("newCodeDoesNotHelp").jsonArray.map { it.jsonPrimitive.content }, NotConnected.entries.filter { !it.newCodeHelps }.map { it.name })

    @Test fun bothPhonesSayTheSameAroundConnecting() {
        val old = ComputerPageWords.old("Studio")
        assertEquals(all.getValue("words").jsonObject.mapValues { it.value.jsonPrimitive.content }, mapOf("compareHow" to ComputerPageWords.COMPARE_HOW, "needs" to ComputerPageWords.NEEDS, "needsHow" to ComputerPageWords.NEEDS_HOW,
            "replaces" to ComputerPageWords.replaces("Studio"), "old" to old.title, "oldHow" to old.rest,
            "noFolders" to ComputerPageWords.NO_FOLDERS_HOW, "addThere" to ComputerPageWords.ADD_THERE, "addThereHow" to ComputerPageWords.ADD_THERE_HOW, "allFiles" to ComputerPageWords.ALL_FILES, "allFilesThere" to ComputerPageWords.ALL_FILES_THERE))
    }

    @Test fun noTwoComputersLookTheSame() = of("names").forEach { c ->
        val given = c.getValue("computers").jsonArray.map { it.jsonObject }.map { o -> o.word("name") to o.word("system")?.let { s -> ComputerSystem.entries.first { it.string == s } } }
        assertEquals(c.getValue("shown").jsonArray.map { it.jsonPrimitive.content }, ComputerPageWords.names(given))
    }

    @Test fun howItStandsIsSaidAboveThePage() {
        of("top").forEach { assertEquals(it.toString(), it.line(), ComputerPageWords.top(it.standing(), "Studio", last, now, ZoneOffset.UTC)) }
        of("gone").forEach { assertEquals(it.toString(), it.line(), ComputerPageWords.gone(it.standing(), "Studio", now, ZoneOffset.UTC)) }
        // Its AI is not spoken of on these pages.
        for (s in listOf(Standing.NoAi, Standing.NoRoom, Standing.SwitchedOff,Standing.GettingReady(4), Standing.Busy(1, 2))) assertEquals(Standing.Ready, s.worker)
    }

    @Test fun foldersAndFilesHaveTheirWords() {
        of("folders").forEach { c ->
            val f = SharedFolder("f-1", "Photos", c.num("files")!!.toInt(), if (c["away"] != null) SharedFolder.Gone(c.num("since")) else null)
            assertEquals(c.word("shown"), ComputerPageWords.detail(f, now, ZoneOffset.UTC))
        }
        of("sizes").forEach { assertEquals(it.word("shown"), ComputerPageWords.size(it.num("bytes")!!)) }
        of("own").forEach { assertEquals(it.word("shown"), ComputerPageWords.own(it.getValue("things").jsonPrimitive.int)) }
        of("row").forEach { assertEquals(it.word("shown"), ComputerPageWords.foldersRow(it.getValue("own").jsonPrimitive.boolean, it.getValue("folders").jsonPrimitive.int)) }
        of("also").forEach { c -> assertEquals(c.word("shown"), ComputerPageWords.also(c.getValue("names").jsonArray.map { it.jsonPrimitive.content })) }
    }

    @Test fun aRefusalSaysWhatItMeansForAFolder() = of("said").forEach { c ->
        val fault = ComputerCallResult.Fault(ComputerFault(ComputerWhy.entries.first { it.string == c.word("why") }, c.num("seconds")?.toInt(), c.num("until")))
        val said = ComputerDesk.said(fault, c["inside"] != null, if (c["away"] != null) SharedFolder.Gone(c.num("since")) else null)
        assertEquals(c.toString(), c.line(), ComputerPageWords.said(said, "Studio", now, ZoneOffset.UTC))
    }

    @Test fun whatIsFoundAnywhereHasItsWords() {
        of("anyFile").forEach { c ->
            val said = ComputerDesk.anyFile(ComputerCallResult.Fault(ComputerFault(ComputerWhy.entries.first { it.string == c.word("why") })))
            assertEquals("$c", c.line(), ComputerPageWords.said(said, "Studio", now, ZoneOffset.UTC))
        }
        assertEquals(ComputerNotAll.entries.map { it.string }, of("notAll").map { it.word("why") })
        of("notAll").forEach { c -> assertEquals(c.word("shown"), ComputerPageWords.notAll(ComputerNotAll.entries.first { it.string == c.word("why") })) }
        of("confirm").forEach { c -> fun words(k: String) = c.getValue(k).jsonArray.map { it.jsonPrimitive.content }
            assertEquals(words("shown"), ComputerPageWords.confirm(ComputerFoundFile("l-1-0", c.word("name")!!, words("place"), 6, now), "Studio").let { listOf(it.title, it.rest) }) }
        of("found").forEach { c -> assertEquals(c.word("shown"), ComputerPageWords.detail(ComputerFoundFile("l-1-0", "Plan.txt", c.getValue("place").jsonArray.map { it.jsonPrimitive.content }, c.num("bytes")!!, now))) }
    }

    /** A question is read as it comes, so one of a kind that is not known is among them. */
    @Test fun aQuestionThatWaitsIsNeverSilent() = of("asks").forEach { c ->
        val none = """{"type":"nobody"}"""
        val text = """{"news":1,"computer":{"system":"linux"},"you":{"may":{"type":"onlyAi"},"paused":false},"others":[],"ai":{"state":$none,"room":0,"answers":$none,"photos":$none,"voice":$none,"aloud":$none,"pictures":$none},
            "can":[],"services":[],"folders":[],"works":[],"asks":[{"ask":"a-1","about":${c.getValue("about")},"until":${c.num("until")}}]}"""
        val view = ComputerDesk.View(KnownComputer("c-1", "p-1", "Studio", state = ContractReading.read<ComputerState>(text)!!), KeyIs.There, ComputerDesk.Reach.Here)
        assertEquals("$c", c.line(), view.question(now)?.let { ComputerPageWords.question(it, "Studio") })
        assertNull("it is not reached, and may have its answer by now", view.copy(reach = ComputerDesk.Reach.NotHere).question(now))
    }

    /** From the points of the camera, whose rows are longer in memory than the picture is wide. */
    @Test fun theCameraReadsTheSquare() {
        val code = "https://caboose.example/connect#v=1&host=" + "0123456789abcdef".repeat(8)
        val square = CodeEye.draw(code); val step = 6; val w = 640; val h = 520; val stride = 704
        val bytes = ByteArray(stride * h) { -1 }
        for (y in 0 until square.height * step) for (x in 0 until square.width * step) if (square[x / step, y / step]) bytes[(y + 20) * stride + x + 60] = 20
        assertEquals(listOf(code), CodeEye.find(greyOf(ByteBuffer.wrap(bytes), w, h, stride)))
    }

    @Test fun theRowInSettingsIsOnlyThereForAnAppThatHasIt() {
        assertFalse(SettingsRows.result(SettingsInput()).top.any { it.id == "computer" })
        val rows = SettingsRows.result(SettingsInput(computer = "Connect again", computerAmber = true)).top
        assertEquals(listOf("server", "computer", "connections"), rows.take(3).map { it.id })
        assertEquals("Your computer" to "Connect again", rows[1].title to rows[1].value); assertTrue(rows[1].amber)
    }
}
