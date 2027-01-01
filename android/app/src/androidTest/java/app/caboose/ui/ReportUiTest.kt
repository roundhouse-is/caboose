package app.caboose.ui

import android.content.res.Configuration
import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.Density
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.agent.Catalog
import app.caboose.agent.SavedList
import app.caboose.data.Message
import app.caboose.data.ModelJob
import app.caboose.data.ModelServer
import app.caboose.data.Prefs
import app.caboose.net.HomeProgram
import app.caboose.net.RhModel
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.io.File

/** The last row of Settings and the page it opens. With `-e shots` it also takes pictures. */
class ReportUiTest {
    @get:Rule val page = createComposeRule()
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext
    private val app get() = ctx.applicationContext as android.app.Application
    private val shots = InstrumentationRegistry.getArguments().getString("shots") != null
    private val prefs = Prefs.get(ctx)
    private val was = prefs.value
    private val look = mutableStateOf("light")
    private val answer = mutableStateOf<Message?>(null)
    private val temporary = mutableStateOf(false)

    @Before fun seed() {
        ReportDrafts.of(ctx).clearAll()
        Catalog.put(ModelServer.FIRST, SavedList(models = listOf(RhModel("lfm3-8b", "text", "LFM3 8B", alias = false, tools = true)), url = "http://192.0.2.7:11434", program = HomeProgram.Ollama), keep = false)
        prefs.update { it.copy(servers = listOf(ModelServer(ModelServer.FIRST, "http://192.0.2.7:11434", "Orla's cellar"))).choose(ModelJob.Chat, "lfm3-8b") }
        LastPages.at(ReportPlace.CHAT); LastPages.at(ReportPlace.BILLS)
    }
    @After fun tidy() {
        ReportDrafts.of(ctx).clearAll()
        temporary.value = false
        prefs.update { was }
    }

    private fun shot(name: String) {
        if (!shots) return
        for (theme in listOf("light", "dark")) {
            page.runOnIdle { look.value = theme }
            page.waitForIdle()
            val b = page.onRoot().captureToImage().asAndroidBitmap()
            File(ctx.getExternalFilesDir(null), "report-shots").apply { mkdirs() }.resolve("android-$name-$theme.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }

    private fun show(scale: Float) {
        lateinit var vm: AppVm
        page.runOnIdle { vm = AppVm(app).withPage() }
        page.setContent {
            val d = LocalDensity.current; val c = Configuration(LocalConfiguration.current).apply { fontScale = scale }
            CompositionLocalProvider(LocalConfiguration provides c, LocalDensity provides Density(d.density, scale)) {
                CabooseTheme(look.value) {
                    val cfg = LocalConfiguration.current; val m = answer.value
                    if (m == null) SettingsPanes(Win(cfg.screenWidthDp, cfg.screenHeightDp, scale), vm, start = "", onBack = {}, onServer = {})
                    else key(m.id, temporary.value) { Column(Modifier.fillMaxSize().background(C.bg)) { ScreenBar(Report.TITLE, calm = true, leading = { IconBtn(Ic.Back, "Back") {} }); ReportPage(m, temporary = temporary.value) } }
                }
            }
        }
    }

    private fun walk(scale: Float, size: String) {
        show(scale)
        page.onNodeWithText(Report.ROW).performScrollTo()
        shot("settings-$size")
        page.onNodeWithText(Report.ROW).performClick()
        page.onNodeWithText("Your bills").performScrollTo().assertIsDisplayed()
        page.onNodeWithText("Ollama, lfm3-8b").assertExists()
        page.onNodeWithText("Send by mail").assertIsNotEnabled()
        shot("empty-$size")
        page.onNodeWithContentDescription("What is wrong?").performScrollTo().performTextInput("It does not take my key sk-abcdefghijklmnop1234 although I copied it.")
        page.onNodeWithText("A key is taken out").assertExists()
        shot("key-$size")
        page.onNodeWithText("Send by mail").assertIsEnabled()
        page.onNodeWithContentDescription("Change: Page").performScrollTo().performClick()
        shot("change-$size")
        page.onNodeWithText("A chat").performScrollTo().performClick()
        page.onNodeWithText("A chat").assertIsDisplayed()
        page.onNodeWithText("It is not a key, put it back").performScrollTo().performClick()
        page.waitUntil(5_000) { page.onAllNodesWithText("A key is taken out").fetchSemanticsNodes().isEmpty() }
        page.onNodeWithText("Send only my words").performScrollTo().performClick()
        page.onNodeWithText("Only your words are sent.").assertExists()
        shot("only-words-$size")
        page.runOnIdle { answer.value = Message(id = 7, conversationId = "c", role = "assistant", content = "The bill from Voltwerk is paid. It was 84 euros, and the next one comes in March.", createdAt = 0, model = "lfm3-8b") }
        page.onNodeWithContentDescription("Show: Answer").performScrollTo().performClick()
        page.onNodeWithText("The bill from Voltwerk", substring = true).assertExists()
        page.onNodeWithText("Send by mail").assertIsEnabled()
        shot("answer-$size")
    }

    @Test fun aProblemIsSaidSeenAndReady() = walk(1f, "normal")
    @Test fun theSameWithTheLargestText() = walk(2f, "largest")

    @Test fun aDraftStaysAfterBackAndClearsOnDiscard() {
        show(1f)
        page.onNodeWithText(Report.ROW).performScrollTo().performClick()
        page.onNodeWithContentDescription("What is wrong?").performScrollTo().performTextInput("The Save button does nothing.")
        page.onNodeWithText("Send by mail").assertIsEnabled()
        page.onNodeWithContentDescription("Back").performClick()
        page.onNodeWithText(Report.ROW).performScrollTo().performClick()
        page.onNodeWithText("The Save button does nothing.").assertExists()
        page.onNodeWithText("Send by mail").assertIsEnabled()
        page.onNodeWithText("Discard draft").performScrollTo().performClick()
        page.onNodeWithText("Send by mail").assertIsNotEnabled()
        page.onNodeWithContentDescription("Back").performClick()
        page.onNodeWithText(Report.ROW).performScrollTo().performClick()
        page.onNodeWithText("Send by mail").assertIsNotEnabled()

        val msg = Message(id = 7, conversationId = "c", role = "assistant", content = "The bill from Voltwerk is paid.", createdAt = 0, model = "lfm3-8b")
        page.runOnIdle { answer.value = msg }
        page.onNodeWithContentDescription("What is wrong with the answer?").performScrollTo().performTextInput("Wrong amount.")
        page.runOnIdle { answer.value = null }
        page.onNodeWithText(Report.ROW).performScrollTo().performClick()
        page.onNodeWithText("Send by mail").assertIsNotEnabled()
        page.runOnIdle { answer.value = msg }
        page.onNodeWithText("Wrong amount.").assertExists()
    }

    @Test fun aTemporaryAnswerDraftIsNotSaved() {
        show(1f)
        val msg = Message(id = 9, conversationId = "temp", role = "assistant", content = "Temporary answer text.", createdAt = 0, model = "lfm3-8b")
        page.runOnIdle { temporary.value = true; answer.value = msg }
        page.onNodeWithContentDescription("What is wrong with the answer?").performScrollTo().performTextInput("Temp draft.")
        page.onNodeWithText("Temp draft.").assertExists()
        page.runOnIdle {
            assertNull(ReportDrafts.of(ctx).load(ReportDrafts.key(msg)))
            assertFalse(File(ctx.noBackupFilesDir, "report-drafts.json").exists())
        }
        page.runOnIdle { answer.value = null }
        page.onNodeWithContentDescription("What is wrong with the answer?").assertDoesNotExist()
        page.runOnIdle { answer.value = msg }
        page.onNodeWithText("Temp draft.").assertDoesNotExist()
    }
}
