package app.caboose.net

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/**
 * Tells [told] when a request to the server has had no byte for [after] ms, and again when one comes. It travels with the coroutine
 * of a turn. The request goes on all the same: a long prompt can be read in silence for minutes, so silence is never a fault.
 */
class Silence(val after: Long = AFTER, val told: (Boolean) -> Unit) : AbstractCoroutineContextElement(Silence) {
    companion object Key : CoroutineContext.Key<Silence> {
        const val AFTER = 90_000L
        /** What the screen says while it is silent. */
        val LINE = "Nothing from the server for ${words(AFTER)}"
        fun words(ms: Long): String {
            val s = ms / 1000; val m = s / 60; val r = s % 60
            return listOfNotNull(if (m > 0) "$m min" else null, if (r > 0 || m == 0L) "$r s" else null).joinToString(" ")
        }
    }

    /** Waits on [heard], which holds the time of the last byte, until the request ends. */
    suspend fun watch(heard: MutableStateFlow<Long>, now: () -> Long = { System.nanoTime() / 1_000_000 }) {
        var silent = false
        try {
            while (true) {
                val at = heard.value
                if (withTimeoutOrNull((after - (now() - at)).coerceAtLeast(1)) { heard.first { it != at } } != null) continue
                silent = true; told(true)
                heard.first { it != at }
                silent = false; told(false)
            }
        } finally { if (silent) told(false) }
    }
}
