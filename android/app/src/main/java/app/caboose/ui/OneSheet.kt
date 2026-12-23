package app.caboose.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** A button that makes a file and opens the share sheet with it. A second tap does nothing until the sheet lies over the page, told by [covered]. */
internal class OneSheet(private val scope: CoroutineScope, private val covered: suspend () -> Unit) {
    private var job: Job? = null

    /** [work] is true when the sheet was opened. */
    fun open(work: suspend () -> Boolean) {
        if (job?.isActive == true) return
        job = scope.launch { if (work()) covered() }
    }
}

/** The bound of the wait for a sheet that another app shows. */
private const val COVER_MS = 2_000L

@Composable
internal fun rememberOneSheet(): OneSheet {
    val scope = rememberCoroutineScope()
    val life = LocalLifecycleOwner.current.lifecycle
    return remember(scope, life) { OneSheet(scope) { withTimeoutOrNull(COVER_MS) { life.currentStateFlow.first { !it.isAtLeast(Lifecycle.State.RESUMED) } } } }
}
