package app.caboose.surfaces

import android.app.Application
import app.caboose.LiveService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Android ends an app that stops a service before it came to the front. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class LiveBusTest {
    private val app = RuntimeEnvironment.getApplication()
    private fun service() = Robolectric.buildService(LiveService::class.java).create()

    @Test fun liveThatIsClosedAtOnceComesToTheFrontBeforeItStops() {
        LiveBus.start(app); LiveBus.stop(app)
        assertNull("stopped before it came to the front", shadowOf(app).nextStoppedService)
        val s = shadowOf(service().startCommand(0, 1).get())
        assertNotNull(s.lastForegroundNotification); assertTrue(s.isStoppedBySelf)
    }

    @Test fun liveThatIsClosedAndOpenedAgainGoesOn() {
        LiveBus.start(app); LiveBus.stop(app); LiveBus.start(app)
        val c = service().startCommand(0, 1).startCommand(0, 2)
        assertFalse(shadowOf(c.get()).isStoppedBySelf)
        LiveBus.stop(app)
        assertEquals(LiveService::class.java.name, shadowOf(app).nextStoppedService?.component?.className)
    }
}
