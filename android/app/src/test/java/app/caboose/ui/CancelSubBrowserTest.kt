package app.caboose.ui

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.caboose.browser.Browser
import app.caboose.browser.Errand
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** Write to cancel opens the provider's page in Caboose's browser, with one line about the bill and the way back to it. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class CancelSubBrowserTest {
    private val app: Application = ApplicationProvider.getApplicationContext()

    @Test fun writeToCancelOpensTheBrowserBackToTheBill() {
        try {
            openCancelPage(app, "http://127.0.0.1:1/cancel")
            val task = Browser.shown.value
            assertNotNull("the browser panel opens", task)
            assertEquals(Errand("Do what the page asks, then go back to the bill.", "Back to the bill"), task!!.errand)
        } finally {
            Browser.hide()
        }
    }
}
