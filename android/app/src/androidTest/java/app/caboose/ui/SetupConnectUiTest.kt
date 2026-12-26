package app.caboose.ui

import android.app.Application
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.data.Prefs
import app.caboose.data.Settings
import org.junit.Before
import org.junit.Rule
import org.junit.Test

class SetupConnectUiTest {
    @get:Rule val page = createComposeRule()
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext
    private val app = ctx.applicationContext as Application

    @Before fun clean() {
        Prefs.get(ctx).update { Settings() }
    }

    private fun waitText(text: String) =
        page.waitUntil(10_000) { page.onAllNodes(androidx.compose.ui.test.hasText(text, substring = true, ignoreCase = true)).fetchSemanticsNodes().isNotEmpty() }

    @Test fun theOldCheckResultIsClearedWhenTheScreenChanges() {
        lateinit var vm: AppVm
        page.runOnIdle { vm = AppVm(app).withPage() }
        page.setContent { CabooseTheme("light") { SetupScreen(vm, onDone = {}) } }
        waitText("Get started")
        page.onNodeWithText("Get started").performClick()
        waitText("Yes, Roundhouse")
        page.onNodeWithText("Yes, Roundhouse").performClick()
        waitText("Connect Roundhouse")
        page.onNodeWithContentDescription("Server address").performTextInput("not an address")
        page.onNodeWithText("Connect").performClick()
        waitText("This is not a valid address")
        page.onNodeWithContentDescription("Back").performClick()
        waitText("Other ways")
        page.onNodeWithText("Other ways").performClick()
        waitText("Type an address")
        page.onNodeWithText("Type an address").performClick()
        waitText("Type an address")
        page.waitForIdle()
        page.onNodeWithText("This is not a valid address", substring = true).assertDoesNotExist()
    }
}
