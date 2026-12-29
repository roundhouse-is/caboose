package app.caboose.ui

import android.app.Application
import android.net.ConnectivityManager
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.caboose.folders.FolderDesk
import app.caboose.mail.Faults
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** The app knows there is no network at start, before any callback arrives. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class AppVmNetworkTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val store = ViewModelStore()

    @Before fun setUp() {
        GatewayLink.network.value = true
        val cm = app.getSystemService(ConnectivityManager::class.java)
        shadowOf(cm).setActiveNetworkInfo(null)
    }

    @After fun tidy() {
        Faults.detach()
        store.end()
        GatewayLink.network.value = true
    }

    @Test fun anAppOpenedWithoutANetworkKnowsItAtStart() {
        val cm = app.getSystemService(ConnectivityManager::class.java)
        assertNull("the test phone has no default network", cm.activeNetwork)
        val vm = ViewModelProvider(store, object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST") override fun <T : ViewModel> create(c: Class<T>): T = AppVm(app) as T
        }).get(AppVm::class.java)
        assertNotNull(vm)
        assertFalse("no network is known before the callbacks register", GatewayLink.network.value)
    }

    /** Red while a mail fault was told from what the screen last wrote, which says nothing of the network a tool meets when no screen is open. */
    @Test fun aMailServerThatDidNotAnswerIsToldByWhatTheSystemSaysNow() {
        Faults.attach(app)
        fun silent() = Faults.classify(java.net.UnknownHostException("imap.example")).message
        GatewayLink.network.value = true
        assertEquals("the system has no network, whatever the screen wrote", Faults.NO_NETWORK, silent())
        GatewayLink.network.value = false
        assertEquals(Faults.NO_NETWORK, silent())
        assertEquals("a folder says it too", Faults.NO_NETWORK, FolderDesk.why(Faults.classify(java.net.UnknownHostException("imap.example"))))
    }
}
