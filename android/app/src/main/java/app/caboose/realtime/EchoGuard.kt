package app.caboose.realtime

import kotlin.math.log10
import kotlin.math.sqrt

/**
 * Decides, for each part the microphone hears, what the server gets, so that its turn detection never takes the answer's own sound for
 * the person. It does not trust that the phone cancels its echo: while an answer sounds over the loudspeaker it measures how much of
 * what was played comes back, and lets the microphone through only where it is clearly louder than that. The same rule in both apps,
 * held to the `guard` cases of `realtime.json`. Levels are dBFS of one part of [RtWire.PART_MS].
 *
 * - A headset: every part goes as it is heard. Its sound does not reach the microphone.
 * - Nothing sounded for [DELAY] parts: every part goes as it is heard.
 * - While the answer sounds, parts wait [RUN] parts and then go as silence. [RUN] parts in a row that are louder than the echo by
 *   [MARGIN_DB] open the microphone, the waiting ones first, so the server hears the person from their first syllable.
 * - Where the measured echo of an ordinary answer, raised by [MARGIN_DB], is as loud as the person's own measured voice, the two cannot be
 *   told apart: then nothing opens while the answer sounds, and the person talks in turns, or taps to speak over it.
 */
class EchoGuard {
    /** Played levels of the last [DELAY] + 1 parts, newest last. */
    private val played = ArrayDeque<Float>()
    /** Microphone minus reference of parts heard while the answer sounded and the microphone was held. */
    private val echo = ArrayDeque<Float>()
    /** The reference of those parts. */
    private val refs = ArrayDeque<Float>()
    /** Microphone levels while nothing sounded: the floor of the room and the person's voice. */
    private val quiet = ArrayDeque<Float>()
    private val voice = ArrayDeque<Float>()
    private val waiting = ArrayDeque<ByteArray>()
    private var loud = 0
    private var open = false
    private var calm = 0
    /** Parts since the answer last sounded. Read on the session's thread. */
    @Volatile private var since = Int.MAX_VALUE

    /** The answer's sound may still be in the room: it plays, or played less than [SOUNDING] parts ago. */
    val sounding get() = since <= SOUNDING
    /**
     * The microphone opened over the answer: the person spoke over it. The server does not stop the answer by itself over the
     * loudspeaker, see [RtConfig.interrupt], so the session stops it. Read once.
     */
    fun barged(): Boolean = barge.also { barge = false }
    @Volatile private var barge = false

    /** The echo cannot be told from the person: they talk in turns. */
    var turns = false; private set

    /** The parts to send now for [pcm]: heard ones, or silence of the same length in their place. */
    fun hear(pcm: ByteArray, mic: Float, out: Float, headset: Boolean): List<ByteArray> {
        played.addLast(out); while (played.size > DELAY + 1) played.removeFirst()
        val ref = played.max()
        val audible = !headset && ref > SILENT_DB
        since = if (audible) 0 else if (since == Int.MAX_VALUE) since else since + 1
        if (!audible) {
            open = false; loud = 0
            if (!headset) learnRoom(mic)
            return flush(pcm)
        }
        if (open) return flush(pcm).also { if (louder(mic, ref)) calm = 0 else if (++calm >= HANG) { open = false; loud = 0 } }
        val e = echoDb()
        loud = if (e != null && !turns && louder(mic, ref)) loud + 1 else 0
        // Only parts that are not the person's go into the measure of the echo.
        if (loud == 0) { keep(echo, mic - ref, ECHO_PARTS); keep(refs, ref, ECHO_PARTS) }
        turns = judge()
        waiting.addLast(pcm)
        if (loud >= RUN) { open = true; barge = true; calm = 0; loud = 0; return flush(null) }
        return if (waiting.size > RUN) listOf(ByteArray(waiting.removeFirst().size)) else emptyList()
    }

    private fun louder(mic: Float, ref: Float): Boolean {
        val e = echoDb() ?: return false
        return mic > SPEECH_DB && mic - ref > e + MARGIN_DB
    }

    /** The echo as measured: the [ECHO_PCT] percentile of microphone minus reference. Null until [LEARN] parts were measured. */
    private fun echoDb(): Float? = if (echo.size < LEARN) null else pct(echo, ECHO_PCT)

    /** Turns where the echo of an ordinary part of an answer, with the margin, reaches the person's ordinary voice. */
    private fun judge(): Boolean {
        val e = echoDb() ?: return false
        if (voice.size < LEARN) return false
        return pct(refs, 0.5f) + e + MARGIN_DB >= pct(voice, 0.5f)
    }

    private fun learnRoom(mic: Float) {
        keep(quiet, mic, ROOM_PARTS)
        if (quiet.size >= LEARN && mic > pct(quiet, 0.1f) + VOICE_OVER_ROOM_DB) keep(voice, mic, ROOM_PARTS)
    }

    private fun flush(pcm: ByteArray?): List<ByteArray> {
        val all = waiting.toMutableList(); waiting.clear()
        if (pcm != null) all += pcm
        return all
    }

    private fun keep(q: ArrayDeque<Float>, v: Float, n: Int) { q.addLast(v); while (q.size > n) q.removeFirst() }
    private fun pct(q: Collection<Float>, p: Float): Float { val s = q.sorted(); return s[((s.size - 1) * p).toInt()] }

    companion object {
        /**
         * How late the echo of a played part reaches the microphone, in parts: 400 ms. It covers the output's latency (tens of ms on the
         * voice path, more on some phones), the microphone's buffer, and the room. The echo is compared with the loudest part played
         * within it.
         */
        const val DELAY = 10
        /** After the answer sounded, words that start within 2 s may be its echo: the server hears them, decides, and tells the phone. */
        const val SOUNDING = 50
        /** Below this nothing sounds. */
        const val SILENT_DB = -70f
        /** The person's voice is louder than this: room noise never opens the microphone. */
        const val SPEECH_DB = -55f
        /** How much louder than the echo the microphone must be to be the person: 10 dB, about twice as loud to the ear. */
        const val MARGIN_DB = 10f
        /** The echo is high in what it measured, so that a loud word of the answer is not taken for the person. */
        const val ECHO_PCT = 0.9f
        /** Parts measured before anything is judged: 400 ms. */
        const val LEARN = 10
        /** Louder parts in a row that open the microphone: 120 ms, so a click or a loud syllable of the answer does not. */
        const val RUN = 3
        /** Parts at the echo's level that close the microphone again while the answer still sounds: 600 ms. */
        const val HANG = 15
        /** The last 3 s of echo are measured, so a change of volume or room counts soon. */
        const val ECHO_PARTS = 75
        /** The last 10 s of the room and of the voice. */
        const val ROOM_PARTS = 250
        /** A part this much above the room's floor is the person speaking. */
        const val VOICE_OVER_ROOM_DB = 15f

        /** dBFS of 16-bit PCM, -100 for silence. */
        fun db(pcm: ByteArray): Float {
            var sum = 0.0; var i = 0; var n = 0
            while (i + 1 < pcm.size) { val s = ((pcm[i].toInt() and 0xff) or (pcm[i + 1].toInt() shl 8)).toShort().toInt(); sum += s.toDouble() * s; i += 2; n++ }
            if (n == 0 || sum == 0.0) return -100f
            return (20 * log10(sqrt(sum / n) / 32768.0)).toFloat().coerceAtLeast(-100f)
        }
    }
}
