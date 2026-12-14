package app.caboose.turns

import android.annotation.SuppressLint
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import app.caboose.agent.ContextEngine
import app.caboose.browser.Browser
import app.caboose.browser.Mode
import app.caboose.skills.UserStop
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Keeps the process, its network and the processor going while answers are written that nobody looks at. It starts when the app
 * leaves the screen and ends when the app is back or the last answer is there. Android 12 and later wait 10 seconds before they
 * show the notice, so a short answer never has one.
 */
// The type is declared in the manifest. Lint cannot see it through the start call.
@SuppressLint("ForegroundServiceType")
class AnswerService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var watch: Job? = null
    private var awake: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent == null) {
            // Android killed the process and has started it again. The answers are gone, and somebody waits for a word about them.
            ContextEngine.scope.launch { runCatching { Away.sayLost() }; stopSelf() }
            return START_NOT_STICKY
        }
        if (intent.action == ACTION_STOP) { Turns.stopAway(::UserStop); if (watch == null) stopSelf(); return START_NOT_STICKY }
        val turns = Turns.running.value
        val n = Away.working(turns, Browser.tasks.value.filter { t -> turns.any { it.chat == t.chat } }.map { it.ui.value.mode }.filter { it.active })
        // Refused once the six hours a day are used up, or when the app was not on the screen a moment ago.
        try { if (Build.VERSION.SDK_INT >= 29) startForeground(Away.ID_WORK, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC) else startForeground(Away.ID_WORK, n) }
        catch (_: IllegalStateException) { stopSelf(); return START_NOT_STICKY }
        Away.held.value = true
        if (watch == null) watch = scope.launch { follow() }
        return START_STICKY
    }

    private data class Now(val turns: List<Turn>, val asking: Int, val parts: String?, val browser: Map<String, List<Mode>>, /** Parts at work, by chat. */ val working: Map<String?, Int>, val front: Boolean)

    @OptIn(ExperimentalCoroutinesApi::class)
    private suspend fun follow() {
        val asking = Turns.running.flatMapLatest { l -> if (l.isEmpty()) flowOf(Triple<Int, String?, Map<String?, Int>>(0, null, emptyMap())) else combine(l.map { it.live }) { a -> Triple(a.count { it?.gate != null }, Notes.parts(a.toList()), l.indices.associate { i -> l[i].chat to Notes.working(a[i]) }) } }
        val browser = Browser.modes.map { l -> l.groupBy({ it.first.chat }) { it.second } }
        combine(Turns.running, asking, browser, Away.front) { r, (a, p, w), b, f -> Now(r, a, p, b, w, f) }.distinctUntilChanged().first { now ->
            if (now.turns.isEmpty() || now.front) return@first true
            // While every answer waits for a person there is nothing to compute.
            val still = now.turns.count { t -> Notes.still(now.browser[t.chat].orEmpty(), now.working[t.chat] ?: 0) }
            stayAwake(now.asking + still < now.turns.size)
            getSystemService(NotificationManager::class.java).notify(Away.ID_WORK, Away.working(now.turns, now.turns.flatMap { now.browser[it.chat].orEmpty() }))
            false
        }
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun stayAwake(on: Boolean) {
        val l = awake ?: (getSystemService(Context.POWER_SERVICE) as PowerManager).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "caboose:answer").apply { setReferenceCounted(false) }.also { awake = it }
        if (on) l.acquire(AWAKE_MS) else if (l.isHeld) l.release()
    }

    /** Six hours in a day, counted from the last time the app was on the screen. The service has a few seconds to go. */
    override fun onTimeout(startId: Int, fgsType: Int) { Turns.stopAway(::SystemStop); stopSelf() }

    override fun onDestroy() { Away.held.value = false; scope.cancel(); awake?.let { if (it.isHeld) it.release() }; super.onDestroy() }

    companion object {
        const val ACTION_STOP = "app.caboose.ANSWER_STOP"
        /** Longer than any answer takes. After it the processor may sleep, and the answer goes on when it wakes. */
        private const val AWAKE_MS = 60L * 60 * 1000
    }
}
