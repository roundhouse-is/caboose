package app.caboose.ui

import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.lifecycle.ViewModel
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage

/**
 * Gives a view model that a test makes by hand to the page of the test, which ends it when it goes. One that nobody ends goes on for all
 * tests after it: an [AppVm] asks each new server for its models, and the 404 of a mock server then takes away the list that a later test
 * has put there.
 */
fun <T : ViewModel> T.withPage(): T {
    fun give() {
        val monitor = ActivityLifecycleMonitorRegistry.getInstance()
        val page = Stage.entries.filter { it != Stage.DESTROYED }.flatMap { monitor.getActivitiesInStage(it) }.filterIsInstance<ComponentActivity>().firstOrNull { !it.isDestroyed }
        checkNotNull(page) { "no page is open yet, so nothing would end ${javaClass.simpleName}" }.viewModelStore.put("${javaClass.name} ${System.identityHashCode(this)}", this)
    }
    if (Looper.myLooper() == Looper.getMainLooper()) give() else InstrumentationRegistry.getInstrumentation().runOnMainSync(::give)
    return this
}
