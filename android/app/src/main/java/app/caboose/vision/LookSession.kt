package app.caboose.vision

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** The camera's limits are counted in seconds. */
private const val TICK_MS = 1_000L

/** Takes one still from the open camera and returns the encoded frame, or null when the camera failed. */
typealias FrameGrabber = suspend () -> ByteArray?

/**
 * Look for one Live session. The only copy of a frame is [held] and the one handed to a turn: both are memory,
 * never written to disk or the database, and dropped on every path that closes the camera.
 */
class LookSession(private val scope: CoroutineScope, private val now: () -> Long = System::currentTimeMillis) {
    val state = MutableStateFlow(LookState())
    /** Set when something happened the user should be told once. The screen clears it after showing it. */
    val notice = MutableStateFlow<LookNotice?>(null)

    @Volatile var grabber: FrameGrabber? = null
    private val lock = Any()
    private var held: ByteArray? = null
    private var ticker: Job? = null

    fun cameraOn() {
        state.value = Look.cameraOn(now()); notice.value = null
        ticker?.cancel()
        ticker = scope.launch { while (true) { delay(TICK_MS); tick() } }
    }

    fun cameraOff() {
        ticker?.cancel(); ticker = null
        synchronized(lock) { held = null }
        state.update { Look.cameraOff(it) }
    }

    /** A new Live session starts with the camera off, no receipts and no earlier decline. */
    fun reset() { cameraOff(); state.value = LookState(); notice.value = null }

    fun everyTurn(on: Boolean) = state.update { Look.setEveryTurn(it, on) }

    /** The camera failed to open or died. */
    fun failed() { if (state.value.camera) { cameraOff(); notice.value = LookNotice.Unavailable } }

    private fun tick() {
        var n: LookNotice? = null
        state.update { cur -> Look.tick(cur, now()).also { n = it.second }.first }
        if (n == LookNotice.FrameDropped) synchronized(lock) { held = null }
        if (n == LookNotice.AutoOff) { ticker?.cancel(); ticker = null; synchronized(lock) { held = null } }
        n?.let { notice.value = it }
    }

    private suspend fun grab(): ByteArray? = grabber?.let { g -> withTimeoutOrNull(4_000) { runCatching { g() }.getOrNull() } }

    /** The Look tap: take a frame now and hold it for the next turn. A second tap replaces it. */
    fun look() {
        val next = Look.look(state.value, now()) ?: return
        state.value = next
        scope.launch {
            val f = grab()
            if (f == null) { state.update { it.copy(frameAt = null) }; notice.value = LookNotice.Unavailable; return@launch }
            synchronized(lock) { held = f }
        }
    }

    /**
     * Called when speech ends. Returns the one frame this turn carries, or null. With Every turn on the frame is
     * taken now, so it matches what was said; otherwise a waiting Look frame goes if it has not expired.
     */
    suspend fun takeForTurn(): ByteArray? {
        val s = state.value
        if (!s.camera) return null
        val fresh = Look.captureForTurn(s)
        if (!fresh && !Look.heldFrameUsable(s, now())) return null
        state.value = Look.beginSend(s, now())
        val taken = synchronized(lock) { held.also { held = null } }
        val frame = if (fresh) (grab() ?: taken) else taken
        if (frame == null) state.update { Look.endSend(it, false) }
        return frame
    }

    /** The request is out (or failed): the indicator goes back to plain on. */
    fun finishSend(sent: Boolean) = state.update { if (it.sending) Look.endSend(it, sent) else it }
}
