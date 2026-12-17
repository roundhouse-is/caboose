package app.caboose.audio

import java.util.concurrent.locks.LockSupport

/** Monotonic time in nanoseconds, and a way to wait for a moment of it. */
interface MicClock {
    fun now(): Long
    fun waitUntil(at: Long)

    object System : MicClock {
        override fun now() = java.lang.System.nanoTime()
        override fun waitUntil(at: Long) { while (true) { val left = at - now(); if (left <= 0) return; LockSupport.parkNanos(left) } }
    }
}

/**
 * Recorded sound in place of the microphone, at the pace of one: [GAP_MS] of silence, the sound that [next] gives, and again, until
 * it gives none; then silence. A part is given once the clock has passed its last frame, counted from the first read, so the pace is
 * that of the frames and does not drift. Counted from the opening, a read that came late would get sound before its time.
 */
class WavMic(private val rate: Int, private val next: () -> ByteArray?, private val clock: MicClock = MicClock.System) : MicIn {
    private var start = 0L
    private var frames = 0L
    private var quiet = gap()
    private var sound: ByteArray? = null
    private var at = 0
    private var done = false
    @Volatile private var closed = false

    override fun read(buf: ByteArray, off: Int, len: Int): Int {
        val n = len and 1.inv()
        if (closed) return -1
        if (n == 0) return 0
        if (frames == 0L) start = clock.now()
        clock.waitUntil(start + (frames + n / 2) * 1_000_000_000L / rate)
        if (closed) return -1
        var i = 0
        while (i < n) {
            val s = sound
            when {
                s != null -> { val k = minOf(n - i, s.size - at); System.arraycopy(s, at, buf, off + i, k); i += k; at += k; if (at >= s.size) { sound = null; quiet = gap() } }
                quiet > 0 || done -> { val k = if (done) n - i else minOf(n - i, quiet); buf.fill(0, off + i, off + i + k); i += k; if (!done) quiet -= k }
                else -> { sound = next()?.takeIf { it.size >= 2 }?.let { it.copyOf(it.size and 1.inv()) }; at = 0; if (sound == null) done = true }
            }
        }
        frames += n / 2
        return n
    }

    override fun close() { closed = true }

    private fun gap() = rate * 2 * GAP_MS / 1000

    companion object {
        /** As a person who starts to talk a moment after the microphone opens, and lets the room be heard first. */
        const val GAP_MS = 2000
    }
}
