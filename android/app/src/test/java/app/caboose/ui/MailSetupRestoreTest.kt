package app.caboose.ui

import android.app.Application
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** Android may close Caboose while the person makes an app password in the browser. Coming back finds the same step and address. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class MailSetupRestoreTest {
    @get:Rule val rule = createComposeRule()

    @Test fun theStepAndAddressSurviveTheActivityBeingRecreated() {
        val restore = StateRestorationTester(rule)
        restore.setContent { CabooseTheme("light") { MailAddScreen("") {} } }
        rule.onNode(hasSetTextAction()).performTextInput("sam@fastmail.com")
        rule.onNodeWithText("Continue with Fastmail").performClick()
        rule.onNodeWithText("Open Fastmail").assertExists()

        restore.emulateSavedInstanceStateRestore()

        rule.onNodeWithText("Open Fastmail").assertExists()
        rule.onNodeWithText("Back").performClick()
        rule.onNodeWithText("sam@fastmail.com").assertExists()
    }
}
