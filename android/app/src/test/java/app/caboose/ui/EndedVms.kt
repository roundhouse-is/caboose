package app.caboose.ui

import android.annotation.SuppressLint
import android.os.Looper
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewModelScope
import java.time.Duration
import kotlinx.coroutines.job
import org.robolectric.Shadows.shadowOf

/**
 * Clears the view models and runs the main looper until their work has ended. Robolectric empties the looper after a test, so work that
 * is cancelled but not yet ended never gives back a lock of the whole process, and the next class that needs it waits for ever.
 */
@SuppressLint("RestrictedApi")
internal fun ViewModelStore.end() {
    val jobs = keys().mapNotNull { get(it) }.map { it.viewModelScope.coroutineContext.job }
    clear()
    val end = System.nanoTime() + 10_000_000_000L
    while (jobs.any { !it.isCompleted }) { check(System.nanoTime() < end) { "the view models had not ended in 10 s" }; shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(10)) }
}
