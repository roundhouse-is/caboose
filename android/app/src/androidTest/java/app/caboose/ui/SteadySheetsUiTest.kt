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
import app.caboose.data.AppDb
import app.caboose.data.Conversation
import app.caboose.data.Message
import app.caboose.data.ModelServer
import app.caboose.data.Prefs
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
        page.onNode(hasText(label, ignoreCase = true) and hasClickAction()).fetchSemanticsNode().boundsInRoot

    private fun iconBounds(desc: String): Rect =
        page.onNode(hasContentDescription(desc)).fetchSemanticsNode().boundsInRoot

    private fun assertSameY(what: String, expected: Rect, actual: Rect) {
        assertTrue("$what moved vertically: expected $expected, got $actual", abs(expected.top - actual.top) <= 2f && abs(expected.bottom - actual.bottom) <= 2f)
    }

    private fun seedThreeTurns(): String = runBlocking {
        val id = "steady-details"
        val now = System.currentTimeMillis()
        db.dao().upsert(Conversation(id, "Steps check", now, now))
        val one = listOf(ToolStep("t1-1", "web.search", "{\"item\":\"single-step\"}", "done", "One result"))
        val twelve = (1..12).map { n ->
            val tag = "%02d".format(n)
            ToolStep("t2-$n", "web.search", "{\"item\":\"item-$tag\"}", "done", "Result $tag")
        }
        val twoOneFailed = listOf(
            ToolStep("t3-1", "web.search", "{\"item\":\"ok-step\"}", "done", "Found"),
            ToolStep("t3-2", "web.fetch", "{\"item\":\"bad-step\"}", "failed", "Offline"),
        )
        db.dao().insert(Message(conversationId = id, role = "assistant", content = "First", createdAt = now, toolJson = Json.encodeToString(one)))
        db.dao().insert(Message(conversationId = id, role = "assistant", content = "Second", createdAt = now + 1, toolJson = Json.encodeToString(twelve)))
        db.dao().insert(Message(conversationId = id, role = "assistant", content = "Third", createdAt = now + 2, toolJson = Json.encodeToString(twoOneFailed)))
        id
    }

    @Test fun detailsSheetSteadyNormal() = checkDetailsSheet(1f)
    @Test fun detailsSheetSteadyLargest() = checkDetailsSheet(2f)

    private fun checkDetailsSheet(scale: Float) {
        font(scale)
        val chatId = seedThreeTurns()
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
        waitFor("Answer 3 of 3")
        val stepsTab0 = tabBounds("Steps")
        val aboutTab0 = tabBounds("About me")
        val filesTab0 = tabBounds("Files")
        val back0 = iconBounds("Earlier answer")
        val next0 = iconBounds("Later answer")
        shot("details-turn3")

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
        waitFor("Answer 3 of 3")
        assertSameY("Earlier arrow back on Steps", back0, iconBounds("Earlier answer"))
        assertSameY("Later arrow back on Steps", next0, iconBounds("Later answer"))

        // Step to the 12-step answer, check arrows stay put, scroll to item-12, go to turn 1, then return to turn 2 top.
        page.onNode(hasContentDescription("Earlier answer")).performClick()
        waitFor("Answer 2 of 3")
        assertSameY("Steps tab on 12-step answer", stepsTab0, tabBounds("Steps"))
        assertSameY("Earlier arrow on 12-step answer", back0, iconBounds("Earlier answer"))
        assertSameY("Later arrow on 12-step answer", next0, iconBounds("Later answer"))
        shot("details-turn2-top")

        page.onNode(hasText("item-12", substring = true)).performScrollTo().assertIsDisplayed()
        assertSameY("Steps tab after scrolling 12-step answer", stepsTab0, tabBounds("Steps"))
        assertSameY("Earlier arrow after scrolling 12-step answer", back0, iconBounds("Earlier answer"))
        assertSameY("Later arrow after scrolling 12-step answer", next0, iconBounds("Later answer"))

        page.onNode(hasContentDescription("Earlier answer")).performClick()
        waitFor("Answer 1 of 3")
        assertSameY("Steps tab on 1-step answer", stepsTab0, tabBounds("Steps"))
        assertSameY("Earlier arrow on 1-step answer", back0, iconBounds("Earlier answer"))
        assertSameY("Later arrow on 1-step answer", next0, iconBounds("Later answer"))
        shot("details-turn1")

        page.onNode(hasContentDescription("Later answer")).performClick()
        waitFor("Answer 2 of 3")
        page.onNode(hasText("item-01", substring = true)).assertIsDisplayed()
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
}
