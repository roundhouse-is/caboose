package app.caboose.ui

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Color
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.lifecycle.SavedStateHandle
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.agent.ToolStep
import app.caboose.data.Automation
import app.caboose.data.AppDb
import app.caboose.data.Conversation
import app.caboose.data.Message
import app.caboose.data.ModelServer
import app.caboose.data.Prefs
import app.caboose.data.SavedSteps
import app.caboose.folders.Folder
import app.caboose.folders.FolderAdd
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.io.File
import kotlin.math.abs

/** Steady heights and fixed controls for Details (#436) and the other sheets (#446). All data is invented. */
class SteadySheetsUiTest {
    @get:Rule val page = createAndroidComposeRule<ComponentActivity>()
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val ctx = inst.targetContext
    private val app get() = ctx.applicationContext as Application
    private val db get() = AppDb.get(ctx)
    private var theme by mutableStateOf("light")
    private var size = "normal"

    @Before fun begin() {
        clear()
        Prefs.get(ctx).update { it.copy(servers = listOf(ModelServer(ModelServer.FIRST, "http://127.0.0.1:1/", "Roundhouse")), onboarded = true) }
    }

    @After fun end() {
        font(1f)
        clear()
        Prefs.get(ctx).update { it.copy(servers = emptyList()) }
    }

    private fun clear() = runBlocking { db.dao().let { it.clearMessages(); it.clearConversations(); it.clearMemories() } }

    private fun font(v: Float) {
        size = if (v > 1.5f) "largest" else "normal"
        ParcelFileDescriptor.AutoCloseInputStream(inst.uiAutomation.executeShellCommand("settings put system font_scale $v")).use { it.readBytes() }
        val end = SystemClock.uptimeMillis() + 10_000
        while (SystemClock.uptimeMillis() < end) {
            if (abs(ctx.resources.configuration.fontScale - v) < 0.05f) return
            SystemClock.sleep(40)
        }
        error("font_scale $v did not come")
    }

    private fun shot(name: String) {
        for (t in listOf("dark", "light")) {
            page.runOnIdle { theme = t }
            page.waitForIdle()
            runCatching { inst.uiAutomation.waitForIdle(400, 5_000) }
            page.waitForIdle()
            var b = inst.uiAutomation.takeScreenshot()
            val end = SystemClock.uptimeMillis() + 5_000
            fun matches() = (Color.luminance(b.getPixel(b.width / 20, b.height * 80 / 100)) > 0.5f) == (t == "light")
            while (!matches() && SystemClock.uptimeMillis() < end) {
                SystemClock.sleep(40)
                b = inst.uiAutomation.takeScreenshot()
            }
            check(matches()) { "$name is not $t" }
            File(ctx.getExternalFilesDir(null), "shots").apply { mkdirs() }
                .resolve("android-steady-$name-$t-$size.png")
                .outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }

    private fun waitFor(text: String) = page.waitUntil(10_000) {
        page.onAllNodesWithText(text, substring = true, ignoreCase = true).fetchSemanticsNodes().isNotEmpty()
    }

    private fun tabBounds(label: String): Rect =
        page.onNode(hasText(label, ignoreCase = true) and hasClickAction()).fetchSemanticsNode().boundsInWindow

    private fun iconBounds(desc: String): Rect =
        page.onNode(hasContentDescription(desc)).fetchSemanticsNode().boundsInWindow

    private fun assertSameY(what: String, expected: Rect, actual: Rect) {
        assertTrue("$what moved vertically: expected $expected, got $actual", abs(expected.top - actual.top) <= 2f && abs(expected.bottom - actual.bottom) <= 2f)
    }

    private fun seedFourTurns(): String = runBlocking {
        val id = "steady-details"
        val now = System.currentTimeMillis()
        db.dao().upsert(Conversation(id, "Steps check", now, now))
        val one = listOf(ToolStep("t1-1", "web.search", "{\"item\":\"single-step\"}", "done", "One result"))
        val twelveA = (1..12).map { n ->
            val tag = "%02d".format(n)
            ToolStep("t2-$n", if (n == 1) "first_step_a" else "web.search", "{\"item\":\"a-$tag\"}", "done", "Result A$tag")
        }
        val twelveB = (1..12).map { n ->
            val tag = "%02d".format(n)
            ToolStep("t3-$n", if (n == 1) "first_step_b" else "web.search", "{\"item\":\"b-$tag\"}", "done", "Result B$tag")
        }
        val twoOneFailed = listOf(
            ToolStep("t4-1", "web.search", "{\"item\":\"ok-step\"}", "done", "Found"),
            ToolStep("t4-2", "web.fetch", "{\"item\":\"bad-step\"}", "failed", "Offline"),
        )
        db.dao().insert(Message(conversationId = id, role = "assistant", content = "First", createdAt = now, toolJson = SavedSteps.encode(one)))
        db.dao().insert(Message(conversationId = id, role = "assistant", content = "Second", createdAt = now + 1, toolJson = SavedSteps.encode(twelveA)))
        db.dao().insert(Message(conversationId = id, role = "assistant", content = "Third", createdAt = now + 2, toolJson = SavedSteps.encode(twelveB)))
        db.dao().insert(Message(conversationId = id, role = "assistant", content = "Fourth", createdAt = now + 3, toolJson = SavedSteps.encode(twoOneFailed)))
        id
    }

    @Test fun detailsSheetSteadyNormal() = checkDetailsSheet(1f)
    @Test fun detailsSheetSteadyLargest() = checkDetailsSheet(2f)

    private fun checkDetailsSheet(scale: Float) {
        font(scale)
        val chatId = seedFourTurns()
        lateinit var chats: ChatVm
        page.runOnUiThread {
            page.activity.enableEdgeToEdge()
            chats = ChatVm(app, SavedStateHandle()).withPage()
            chats.open(chatId)
        }
        page.setContent {
            CabooseTheme(theme) {
                Box(Modifier.fillMaxSize().background(C.bg)) {
                    ThreadWithPanel(Win(400, 800, scale), chats, remember { PanelState(sheet = true, tab = PanelLogic.STEPS) }) {}
                }
            }
        }
        waitFor("Answer 4 of 4")
        val stepsTab0 = tabBounds("Steps")
        val aboutTab0 = tabBounds("About me")
        val filesTab0 = tabBounds("Files")
        val back0 = iconBounds("Earlier answer")
        val next0 = iconBounds("Later answer")
        shot("details-turn4")

        // Switch tabs and check that the tab bar stays pinned.
        page.onNode(hasText("About me", ignoreCase = true) and hasClickAction()).performClick()
        waitFor("Nothing from About me")
        assertSameY("Steps tab on About me", stepsTab0, tabBounds("Steps"))
        assertSameY("About me tab on About me", aboutTab0, tabBounds("About me"))
        assertSameY("Files tab on About me", filesTab0, tabBounds("Files"))
        shot("details-about")

        page.onNode(hasText("Files", ignoreCase = true) and hasClickAction()).performClick()
        waitFor("No files in this chat")
        assertSameY("Steps tab on Files", stepsTab0, tabBounds("Steps"))
        assertSameY("Files tab on Files", filesTab0, tabBounds("Files"))
        shot("details-files")

        page.onNode(hasText("Steps", ignoreCase = true) and hasClickAction()).performClick()
        waitFor("Answer 4 of 4")
        assertSameY("Earlier arrow back on Steps", back0, iconBounds("Earlier answer"))
        assertSameY("Later arrow back on Steps", next0, iconBounds("Later answer"))

        // Step through two adjacent 12-step turns so scroll reset is tested without clamping to a 1-step turn.
        page.onNode(hasContentDescription("Earlier answer")).performClick()
        waitFor("Answer 3 of 4")
        page.waitForIdle()
        assertSameY("Steps tab on turn 3", stepsTab0, tabBounds("Steps"))
        assertSameY("Earlier arrow on turn 3", back0, iconBounds("Earlier answer"))
        assertSameY("Later arrow on turn 3", next0, iconBounds("Later answer"))
        val firstBTop = page.onNode(hasText("first_step_b")).assertIsDisplayed().fetchSemanticsNode().boundsInWindow.top
        shot("details-turn3-top")

        page.onNode(hasText("b-12", substring = true)).performScrollTo().assertIsDisplayed()
        assertSameY("Steps tab after scrolling turn 3", stepsTab0, tabBounds("Steps"))
        assertSameY("Earlier arrow after scrolling turn 3", back0, iconBounds("Earlier answer"))
        assertSameY("Later arrow after scrolling turn 3", next0, iconBounds("Later answer"))

        page.onNode(hasContentDescription("Earlier answer")).performClick()
        waitFor("Answer 2 of 4")
        page.waitForIdle()
        assertSameY("Steps tab on turn 2", stepsTab0, tabBounds("Steps"))
        assertSameY("Earlier arrow on turn 2", back0, iconBounds("Earlier answer"))
        assertSameY("Later arrow on turn 2", next0, iconBounds("Later answer"))
        val firstATop = page.onNode(hasText("first_step_a")).assertIsDisplayed().fetchSemanticsNode().boundsInWindow.top
        assertTrue("First step top moved after switching 12-step answers: $firstBTop vs $firstATop", abs(firstBTop - firstATop) <= 2f)
        shot("details-turn2-top")

        page.onNode(hasContentDescription("Earlier answer")).performClick()
        waitFor("Answer 1 of 4")
        assertSameY("Steps tab on 1-step answer", stepsTab0, tabBounds("Steps"))
        assertSameY("Earlier arrow on 1-step answer", back0, iconBounds("Earlier answer"))
        assertSameY("Later arrow on 1-step answer", next0, iconBounds("Later answer"))
        shot("details-turn1")
    }

    @Test fun partialFailedStepsSummaryShot() {
        font(1f)
        val steps = listOf(
            ToolStep("s1", "web.search", "{\"q\":\"train\"}", "done", "Found"),
            ToolStep("s2", "web.fetch", "{\"url\":\"https://example.org\"}", "failed", "Offline"),
        )
        page.runOnUiThread { page.activity.enableEdgeToEdge() }
        page.setContent {
            CabooseTheme(theme) {
                Box(Modifier.fillMaxSize().background(C.bg).padding(24.dp)) {
                    StepsView(steps, startOpen = true)
                }
            }
        }
        waitFor("2 steps, 1 failed")
        shot("steps-partial-failed")
    }

    @Test fun runSheetSteadyNormal() = checkRunSheet(1f)
    @Test fun runSheetSteadyLargest() = checkRunSheet(2f)

    private fun checkRunSheet(scale: Float) {
        font(scale)
        lateinit var vm: AppVm
        page.runOnUiThread {
            page.activity.enableEdgeToEdge()
            vm = AppVm(app).withPage()
        }
        val run = Automation(id = 1L, name = "Morning brief", prompt = "Summarize weather and calendar", kind = "daily", hour = 7, minute = 30)
        page.setContent {
            CabooseTheme(theme) {
                Box(Modifier.fillMaxSize().background(C.bg)) {
                    RunSheet(vm, run, onClose = {}, onSave = { _, _ -> })
                }
            }
        }
        waitFor("Edit run")
        val save0 = tabBounds("Save")
        val preview0 = tabBounds("Preview")
        page.onNode(hasText("Once", ignoreCase = true) and hasClickAction()).performScrollTo()
        val repeats0 = page.onNode(hasText("Repeats", ignoreCase = true)).fetchSemanticsNode().boundsInWindow
        shot("run-daily")

        page.onNode(hasText("Weekly", ignoreCase = true) and hasClickAction()).performClick()
        waitFor("Mon")
        assertSameY("Repeats on Weekly", repeats0, page.onNode(hasText("Repeats", ignoreCase = true)).fetchSemanticsNode().boundsInWindow)
        assertSameY("Preview on Weekly", preview0, tabBounds("Preview"))
        assertSameY("Save on Weekly", save0, tabBounds("Save"))
        shot("run-weekly")

        page.onNode(hasText("Once", ignoreCase = true) and hasClickAction()).performClick()
        page.waitForIdle()
        assertSameY("Repeats on Once", repeats0, page.onNode(hasText("Repeats", ignoreCase = true)).fetchSemanticsNode().boundsInWindow)
        assertSameY("Preview on Once", preview0, tabBounds("Preview"))
        assertSameY("Save on Once", save0, tabBounds("Save"))
        shot("run-once")
    }

    @Test fun passphraseSheetSteadyNormal() = checkPassphraseSheet(1f)
    @Test fun passphraseSheetSteadyLargest() = checkPassphraseSheet(2f)

    private fun checkPassphraseSheet(scale: Float) {
        font(scale)
        page.runOnUiThread { page.activity.enableEdgeToEdge() }
        page.setContent {
            CabooseTheme(theme) {
                Box(Modifier.fillMaxSize().background(C.bg)) {
                    PassphraseDialog(set = false, onSave = { null }, onClose = {})
                }
            }
        }
        waitFor("Set a passphrase")
        val passTab0 = tabBounds("Passphrase")
        val keyTab0 = tabBounds("Generated key")
        val cancel0 = tabBounds("Cancel")
        shot("passphrase")

        page.onNode(hasText("Generated key", ignoreCase = true) and hasClickAction()).performClick()
        waitFor("Copy key")
        assertSameY("Passphrase tab on Generated key", passTab0, tabBounds("Passphrase"))
        assertSameY("Generated key tab on Generated key", keyTab0, tabBounds("Generated key"))
        assertSameY("Cancel on Generated key", cancel0, tabBounds("Cancel"))
        shot("passphrase-key")

        page.onNode(hasText("Passphrase", ignoreCase = true) and hasClickAction()).performClick()
        waitFor("Save passphrase")
        assertSameY("Passphrase tab back", passTab0, tabBounds("Passphrase"))
        assertSameY("Cancel back on Passphrase", cancel0, tabBounds("Cancel"))
    }

    @Test fun folderAddSheetSteadyNormal() = checkFolderAddSheet(1f)
    @Test fun folderAddSheetSteadyLargest() = checkFolderAddSheet(2f)

    private fun checkFolderAddSheet(scale: Float) {
        font(scale)
        page.runOnUiThread { page.activity.enableEdgeToEdge() }
        val rows = FolderAddRows(FolderAdd.rows("", null, Folder.KEPT, locked = false, mail = false))
        page.setContent {
            CabooseTheme(theme) {
                Box(Modifier.fillMaxSize().background(C.bg)) {
                    FolderAddSheet(folderId = 1L, folderName = "Bike", rows = rows, onClose = {}, onAdded = { _, _ -> }, onLateFault = {})
                }
            }
        }
        waitFor("Add to Bike")
        val titleTop0 = page.onNode(hasText("Add to Bike", ignoreCase = true)).fetchSemanticsNode().boundsInWindow.top
        shot("add-menu")

        page.onNode(hasText("Note") and hasClickAction()).performScrollTo().performClick()
        waitFor("Add a note")
        val noteTop = page.onNode(hasText("Add a note", ignoreCase = true)).fetchSemanticsNode().boundsInWindow.top
        assertTrue("Add a note top moved: $titleTop0 vs $noteTop", abs(titleTop0 - noteTop) <= 2f)
        val back0 = tabBounds("Back")
        shot("add-note")

        page.onNode(hasText("Back", ignoreCase = true) and hasClickAction()).performClick()
        waitFor("Add to Bike")
        page.onNode(hasText("Expense") and hasClickAction()).performScrollTo().performClick()
        waitFor("Add an expense")
        val expTop = page.onNode(hasText("Add an expense", ignoreCase = true)).fetchSemanticsNode().boundsInWindow.top
        assertTrue("Add an expense top moved: $titleTop0 vs $expTop", abs(titleTop0 - expTop) <= 2f)
        assertSameY("Back on Expense", back0, tabBounds("Back"))
        page.onNode(hasText("EUR", ignoreCase = true) and hasClickAction()).performScrollTo()
        val eur0 = tabBounds("EUR")
        page.onNode(hasText("GBP", ignoreCase = true) and hasClickAction()).performClick()
        assertSameY("EUR after picking GBP", eur0, tabBounds("EUR"))
        assertSameY("Back after picking GBP", back0, tabBounds("Back"))
        shot("add-expense")
    }
}
