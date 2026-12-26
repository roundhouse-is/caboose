package app.caboose.data

import android.app.KeyguardManager
import android.content.Context
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import app.caboose.folders.HealthWords
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/**
 * One lock for every health folder and every chat on it. The state is for this run of the app: the screen lock opens it
 * once for all of them, and it shuts again after five minutes away or when the app goes to the background and the time
 * is up. Free of Android except the screen lock check and the background observer.
 */
object AppLock {
    const val AWAY_MS = 5 * 60_000L
    private const val OLD_FILE = "folder_lock"

    private val covered = setOf("health_folder", "health_folder_page", "health_folder_sheet", "explain_chat", "folder_chat")

    /** True when the lock has to ask for the screen lock. */
    fun shut(on: Boolean, canLock: Boolean, openedAt: Long, leftAt: Long, now: Long): Boolean =
        on && canLock && (openedAt <= 0L || (leftAt > 0L && now - leftAt >= AWAY_MS))

    /** What the one lock covers. */
    fun covers(kind: String): Boolean = kind in covered

    /** Whether the folder tool may change something in a health folder: with the lock on only in a chat begun on it, while it is open. It reads without the lock. */
    fun toolChanges(on: Boolean, canLock: Boolean, shut: Boolean, begun: Boolean): Boolean = !(on && canLock) || !shut && begun

    /** Whether the app switcher hides its picture of the screen: on Android 13 and later, while a locked screen shows. */
    fun recentsHidden(api: Int, protected: Boolean): Boolean = api >= 33 && protected

    /** The line at the end of the start card of Your health, or null when the switch is off and the phone can lock. */
    fun startLine(hasScreenLock: Boolean, on: Boolean): String? = when {
        !hasScreenLock -> HealthWords.START_NO_LOCK
        on -> HealthWords.START_LOCK_ON
        else -> null
    }

    internal var clock: () -> Long = System::currentTimeMillis
    /** Which unlock is open, 0 for none: what was open under an earlier one does not come back by itself. */
    var openedAt = 0L
        private set
    private var leftAt = 0L
    private var activeScreens = 0
    private var lastCanLock: Boolean? = null

    /** Bumped on every change, so screens reading the lock look again. */
    var revision by mutableIntStateOf(0)
        private set
    /** The same for what is no screen. */
    private val changes = MutableStateFlow(0)
    private fun bump() { revision += 1; changes.value = revision }

    fun hasScreenLock(ctx: Context): Boolean {
        val can = ctx.applicationContext.getSystemService(KeyguardManager::class.java)?.isDeviceSecure == true
        if (lastCanLock == true && !can) {
            openedAt = 0L; leftAt = 0L; activeScreens = 0
        }
        lastCanLock = can
        return can
    }

    /** True when the Settings switch is on and this phone has a screen lock to ask for. */
    fun applies(ctx: Context): Boolean = Prefs.get(ctx).value.lockOn && hasScreenLock(ctx)

    fun shut(ctx: Context): Boolean {
        val s = Prefs.get(ctx).value
        val can = hasScreenLock(ctx)
        if (!s.lockOn || !can) {
            // Off or unable to lock behaves as open; adding a screen lock or turning it on locks at once.
            openedAt = 0L; leftAt = 0L; activeScreens = 0
            return false
        }
        return shut(true, true, openedAt, leftAt, clock())
    }

    /** How long it is still open after the last screen under it closed, null while it is shut or one is on view. */
    fun left(): Long? = if (openedAt > 0L && leftAt > 0L) (AWAY_MS - (clock() - leftAt)).takeIf { it > 0L } else null
    /** Returns once the lock is shut, for what goes on without a screen, such as a voice. Never on a phone where it does not apply. */
    suspend fun awaitShut(ctx: Context) {
        while (true) {
            val seen = changes.value
            if (shut(ctx)) return
            val left = left()
            if (left == null) changes.first { it != seen } else withTimeoutOrNull(left) { changes.first { it != seen } }
        }
    }

    /** Nothing changes when the five minutes end, so what hides on an open page asks to be looked at again. */
    fun look() = bump()

    /** With no locked screen on view, as after a tap on a row, there is none to leave, so the five minutes start now. */
    fun unlock(ctx: Context) {
        openedAt = clock(); leftAt = if (activeScreens == 0) openedAt else 0L; bump()
    }

    /** A locked screen is on view. Showing it again within five minutes clears the leave. */
    fun enterScreen(ctx: Context) {
        activeScreens++
        if (leftAt > 0L) { if (clock() - leftAt < AWAY_MS) leftAt = 0L; bump() }
    }

    /** The last locked screen closed: start counting the five minutes. */
    fun leaveScreen(ctx: Context) {
        activeScreens = (activeScreens - 1).coerceAtLeast(0)
        if (activeScreens == 0) markLeft()
    }

    /** The whole app went to the background. */
    fun background(ctx: Context) {
        markLeft()
    }

    private fun markLeft() {
        if (openedAt > 0L && leftAt == 0L) { leftAt = clock(); bump() }
    }

    /** Turning the switch off or removing the screen lock forgets the open state. */
    fun forgetOpen() { openedAt = 0L; leftAt = 0L; activeScreens = 0 }

    /** At app start: shut, and the old per-folder lock file is gone. */
    fun install(ctx: Context) {
        forgetOpen(); lastCanLock = null
        ctx.applicationContext.deleteSharedPreferences(OLD_FILE)
        bump()
    }

    /** At app start: old per-folder state goes, and going to the background starts the five minutes. */
    fun attach(ctx: Context) {
        install(ctx)
        ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStop(owner: LifecycleOwner) { background(ctx) }
            // Nothing changes when the five minutes end, so what is open looks again before the first picture after the return.
            override fun onStart(owner: LifecycleOwner) { bump() }
        })
    }
}
