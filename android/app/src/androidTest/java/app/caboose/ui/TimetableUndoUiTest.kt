package app.caboose.ui

import android.app.Application
import android.graphics.Bitmap
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.activity.ComponentActivity
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.data.AppDb
import app.caboose.data.Automation
import app.caboose.data.AutomationRun
import app.caboose.remind.PlainReminder
import app.caboose.remind.Reminders
import app.caboose.surfaces.RunTools
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.io.File
import kotlin.math.abs

/** What is deleted in the Timetable comes back with Undo, a run with its tools and its past. */
class TimetableUndoUiTest {
    @get:Rule val page = createAndroidComposeRule<ComponentActivity>()
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as Application
    private val db = AppDb.get(app)

    private var scale = 1f
    @After fun end() = font(1f)
    private fun font(v: Float) {
        scale = v; ParcelFileDescriptor.AutoCloseInputStream(inst.uiAutomation.executeShellCommand("settings put system font_scale $v")).use { it.readBytes() }
        val end = SystemClock.uptimeMillis() + 10_000
        while (SystemClock.uptimeMillis() < end) { if (abs(app.resources.configuration.fontScale - v) < 0.05f) return; SystemClock.sleep(40) }
        error("font_scale $v did not come")
    }
    /** Light in normal text and dark in the largest are looked at. */
    private fun shot(name: String) {
        page.waitForIdle(); inst.uiAutomation.waitForIdle(300, 5_000)
        File(app.getExternalFilesDir(null), "shots").apply { mkdirs() }.resolve("android-undo-$name-${if (scale == 1f) "light-normal" else "dark-largest"}.png").outputStream().use { inst.uiAutomation.takeScreenshot().compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Before @After fun empty(): Unit = runBlocking {
        db.dao().automationsOnce().forEach { db.dao().deleteAutomation(it.id) }; Reminders.replace(app, emptyList())
    }
    private fun open() {
        lateinit var vm: AppVm
        page.runOnIdle { vm = AppVm(app).withPage() }
        page.setContent { CabooseTheme(if (scale == 1f) "light" else "dark") { Box(Modifier.fillMaxSize().background(C.bg)) { TimetableScreen(vm, Win(411, 900, scale), onSettings = {}, onOpenChat = {}) } } }
    }
    private fun seen(words: String) = page.waitUntil(10_000) { page.onAllNodesWithText(words).fetchSemanticsNodes().isNotEmpty() }

    @Test fun aRun() = run(1f)
    @Test fun aRunInTheLargestText() = run(2f)
    private fun run(v: Float) {
        font(v)
        val was = runBlocking {
            val a = Automation(name = "Morning brief", prompt = "Brief me", kind = "daily", hour = 7, minute = 30); val id = db.dao().insert(a)
            RunTools.get(app).set(id, a.prompt, setOf("web_search")); db.runs().insert(AutomationRun(automationId = id, at = 5, status = "ok", text = "Sunny."))
            db.dao().automationsOnce().single() to db.runs().allOnce()
        }
        open(); seen("Morning brief")
        page.onNodeWithText("Morning brief").performScrollTo().performClick(); seen("Delete"); page.onNodeWithText("Delete").performClick()
        seen("Deleted: Morning brief"); shot("run"); page.onNodeWithText("Undo").assertIsDisplayed().performClick()
        page.waitUntil(10_000) { runBlocking { db.runs().allOnce().isNotEmpty() && RunTools.get(app).of(was.first.id, was.first.prompt) != null } }
        assertEquals(was, runBlocking { db.dao().automationsOnce().single() to db.runs().allOnce() })
    }

    @Test fun aReminder() = reminder(1f)
    @Test fun aReminderInTheLargestText() = reminder(2f)
    private fun reminder(v: Float) {
        font(v)
        val was = runBlocking { Reminders.add(app, PlainReminder(text = "Call the dentist", at = System.currentTimeMillis() + 86_400_000)); db.reminders().allOnce() }
        open(); seen("Call the dentist")
        page.onNodeWithContentDescription("Delete the reminder Call the dentist").performScrollTo().performClick()
        seen("Deleted: Call the dentist"); shot("reminder"); page.onNodeWithText("Undo").assertIsDisplayed().performClick(); seen("Call the dentist")
        assertEquals(was, runBlocking { db.reminders().allOnce() })
    }
}
