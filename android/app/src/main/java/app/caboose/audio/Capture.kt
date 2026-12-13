package app.caboose.audio

import java.io.ByteArrayOutputStream

class MicException(message: String) : IllegalStateException(message)

/**
 * The recording rule, apart from the microphone. [read] fills the buffer with the next 50 ms and returns the bytes it read, or a
 * negative number when the microphone has failed. Returns the sound as PCM, or null when nothing was said or the user muted:
 * what was heard up to a mute is dropped, not sent.
 */
internal fun capture(
    read: (ByteArray) -> Int, active: () -> Boolean, muted: () -> Boolean, vad: Boolean, stopped: () -> Boolean, maxSeconds: Int, level: (Float) -> Unit,
): ByteArray? {
    val out = ByteArrayOutputStream()
    val buf = ByteArray(1600) // 50 ms
    var spoke = false
    var quietMs = 0
    var totalMs = 0
    var floor = 0.01f
    var calib = 0
    while (active()) {
        val n = read(buf)
        if (muted()) return null
        if (n < 0) throw MicException("The microphone stopped.")
        if (n == 0) continue
        out.write(buf, 0, n)
        val l = rms(buf, n)
        level((l * 14f).coerceIn(0f, 1f))
        totalMs += 50
        if (vad) {
            if (calib < 6) { floor = maxOf(floor, l); calib++; continue }
            val thr = maxOf(0.02f, floor * 2.2f)
            if (l > thr) { spoke = true; quietMs = 0 } else if (spoke) quietMs += 50
            if (spoke && quietMs >= 1100) break
            if (!spoke && totalMs > 12000) return null
        } else if (stopped()) break
        if (totalMs >= maxSeconds * 1000) break
    }
    return if (vad && !spoke) null else out.toByteArray()
}
