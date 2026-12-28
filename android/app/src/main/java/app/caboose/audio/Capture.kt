package app.caboose.audio

import java.io.ByteArrayOutputStream

class MicException(message: String) : IllegalStateException(message), app.caboose.net.Told

/**
 * The recording rule, apart from the microphone. [read] fills the buffer with the next 50 ms and returns the bytes it read, or a
 * negative number when the microphone has failed. Returns the sound as PCM, or null when nothing was said or the user muted:
 * what was heard up to a mute is dropped, not sent.
 */
internal fun capture(
    read: (ByteArray) -> Int, active: () -> Boolean, muted: () -> Boolean, vad: Boolean, stopped: () -> Boolean, maxSeconds: Int, /** Speech was told from noise. */ began: () -> Unit = {}, level: (Float) -> Unit,
): ByteArray? {
    val out = ByteArrayOutputStream()
    val buf = ByteArray(1600) // 50 ms
    val ear = Ear()
    var totalMs = 0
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
            val before = ear.spoke; ear.hear(l); if (ear.spoke && !before) began()
            if (ear.spoke && ear.quietMs >= 1100) break
            if (!ear.spoke && totalMs > 12000) return null
        } else if (stopped()) break
        if (totalMs >= maxSeconds * 1000) break
    }
    return if (vad && !ear.spoke) null else out.toByteArray()
}

/**
 * Tells speech from the noise of the room, one level of [frameMs] at a time. The noise is what the quiet moments of the last two seconds
 * sound like, so somebody who talks from the first moment is not taken for noise: the first short pause gives them away. Nothing below
 * [floor] counts, however quiet the room is.
 */
internal class Ear(private val frameMs: Int = 50, private val floor: Float = 0.02f) {
    private val last = ArrayDeque<Float>()
    private var frames = 0
    var spoke = false; private set
    var quietMs = 0; private set
    /** What a level must be above to be louder than the room, as far as the room is known. */
    var limit = floor; private set

    /** Somebody is known to speak now. */
    fun begin() { spoke = true; quietMs = 0 }

    /** Listens for the next words in the same room: what was quiet at the end is kept as its noise. */
    fun next() { val quiet = quietMs / frameMs; while (last.size > quiet) last.removeFirst(); spoke = false; quietMs = 0 }

    fun hear(l: Float) {
        // A microphone may start with empty buffers, which say nothing about the room.
        if (last.isEmpty() && l < 0.0005f && frames < START) { frames++; return }
        frames++
        last.addLast(l); if (last.size > WINDOW) last.removeFirst()
        // Speech has few pauses, so while it lasts the quietest of them is the room.
        val noise = maxOf(floor / 2, if (spoke) last.min() else last.sorted()[last.size / 5])
        limit = maxOf(floor, noise * 2.2f)
        if (l > limit && frames > START) { spoke = true; quietMs = 0; return }
        if (spoke) { quietMs += frameMs; return }
        // What was loud before the room was known. A click or the tail of a sound is shorter than a word.
        if (last.count { it > limit } >= WORD) { spoke = true; quietMs = frameMs * last.reversed().takeWhile { it <= limit }.size }
    }

    private companion object { const val START = 6; const val WINDOW = 40; const val WORD = 5 }
}
