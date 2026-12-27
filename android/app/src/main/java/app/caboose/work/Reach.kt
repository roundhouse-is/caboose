package app.caboose.work

import app.caboose.data.Settings
import app.caboose.net.Broke
import app.caboose.net.Rh
import app.caboose.net.RhException
import app.caboose.net.ServiceFault
import kotlinx.coroutines.delay
import java.io.IOException

/**
 * Checks the gateway before background work starts. With the app closed, Android blocks its network until the system's own job for the
 * work starts. WorkManager runs the worker inside the app before that, often by 20 seconds, so every connection until then is refused
 * at once although the phone is online.
 */
object Reach {
    const val PROBES = 60
    const val EVERY_MS = 2_000L
    /** Tries after the first one, a minute further apart each time: about half an hour in all. */
    const val TRIES = 7
    const val BACKOFF_S = 60L

    enum class Start { GO, LATER, GIVE_UP }

    suspend fun gateway(s: Settings): Boolean = until(PROBES, EVERY_MS) { Rh(s).reachable() }

    /** [waited] is true when somebody asked for the run just now and wants an answer, not another try later. */
    fun start(reachable: Boolean, attempt: Int, waited: Boolean): Start =
        when { reachable -> Start.GO; waited || attempt >= TRIES -> Start.GIVE_UP; else -> Start.LATER }

    /** Whether [e] may be over by itself: a lost network, a server that is away or busy. A key that is refused or a model that is gone stays so. */
    fun passes(e: Throwable): Boolean = when (e) {
        is ServiceFault -> e.why == ServiceFault.Why.Busy || e.why == ServiceFault.Why.Later
        is Broke -> true
        is RhException -> e.code == 408 || e.code == 429 || e.code >= 500
        else -> e is IOException
    }

    /** Counts tries, not time: Android can freeze a closed app, and the time spent frozen must not use up the wait. */
    suspend fun until(probes: Int, everyMs: Long, probe: suspend () -> Boolean): Boolean {
        repeat(probes) { if (it > 0) delay(everyMs); if (probe()) return true }
        return false
    }
}
