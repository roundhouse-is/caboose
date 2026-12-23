package app.caboose.ui

import android.app.Activity
import android.app.Application
import android.app.KeyguardManager
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config

/** The code screen of the phone, for when the system's prompt cannot start: only a right code opens the lock. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class CodeScreenTest {
    private val answers = mutableListOf<Boolean>()
    private lateinit var screen: ActivityController<ComponentActivity>

    @Before fun up() {
        val app: Application = ApplicationProvider.getApplicationContext()
        shadowOf(app.getSystemService(KeyguardManager::class.java)).setIsDeviceSecure(true)
        AppLockUi.prompt = { _, _, _ -> throw IllegalStateException("no prompt on this phone") }
        screen = Robolectric.buildActivity(ComponentActivity::class.java).setup()
    }
    @After fun down() { AppLockUi.prompt = AppLockUi::systemPrompt }

    /** Asks, and gives the number under which the code screen was opened. */
    private fun ask(): Int {
        AppLockUi.ask(screen.get()) { answers += it }
        val opened = shadowOf(screen.get()).nextStartedActivityForResult
        assertNotNull("the code screen opens", opened)
        assertEquals("nothing is answered while the code screen is up", emptyList<Boolean>(), answers)
        return opened.requestCode
    }
    private fun result(request: Int, code: Int) { screen.get().activityResultRegistry.dispatchResult(request, code, null); shadowOf(Looper.getMainLooper()).idle() }

    @Test fun aRightCodeOpensTheLock() {
        result(ask(), Activity.RESULT_OK)
        assertEquals(listOf(true), answers)
    }
    @Test fun backLeavesItShut() {
        result(ask(), Activity.RESULT_CANCELED)
        assertEquals(listOf(false), answers)
    }
    @Test fun theAnswerComesOnceWhenTheActivityIsMadeAnew() {
        val request = ask()
        screen.recreate()
        assertEquals(emptyList<Boolean>(), answers)
        result(request, Activity.RESULT_OK); result(request, Activity.RESULT_OK)
        assertEquals(listOf(true), answers)
    }
    @Test fun twoQuickTapsOpenOneCodeScreen() {
        val request = ask(); val second = mutableListOf<Boolean>()
        AppLockUi.ask(screen.get()) { second += it }
        assertNull("another code screen over the first", shadowOf(screen.get()).nextStartedActivityForResult)
        assertEquals(listOf(false), second)
        result(request, Activity.RESULT_OK)
        assertEquals(listOf(true), answers)
        answers.clear(); result(ask(), Activity.RESULT_OK)
        assertEquals("the next question opens it again", listOf(true), answers)
    }
    @Test fun anActivityThatEndsAnswersNo() {
        ask()
        screen.get().finish(); screen.pause().stop().destroy()
        assertEquals(listOf(false), answers)
    }
}
