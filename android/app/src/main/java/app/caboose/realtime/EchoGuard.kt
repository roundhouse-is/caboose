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
 *   [MARGIN_DB], and louder than the loudest echo of the last second, open the microphone, the waiting ones first, so the server hears
 *   the person from their first syllable. That is [Sig.OPEN]: the answer is turned down, not stopped, since a canceller that adapts lets
 *   bursts of echo through that a percentile of the echo does not foresee.
 * - [CONFIRM] parts of the opening that stay louder than the bar it opened at are the person: [Sig.CONFIRM], and the answer stops. An
 *   opening that does not get there within [STRETCH] parts, or falls quiet for [HANG], was echo: [Sig.CLOSE], and for a second the
 *   next opening must beat it, so the same burst does not open it again.
 * - Where the measured echo of an ordinary answer, raised by [MARGIN_DB], is as loud as the person's own measured voice, the two cannot be
 *   told apart: then nothing opens while the answer sounds, and the person talks in turns, or taps to speak over it.
 */
class EchoGuard {
    enum class Sig { OPEN, CONFIRM, CLOSE }
    /** Whose sound a part is: the person's, or the room's while no answer sounds; not known yet, while the guard is open; or the answer's. */
    enum class Whose { PERSON, MAYBE, ECHO }
    /** Whose the parts are that [hear] gave last. */
    val whose get() = if (since > 0 || person) Whose.PERSON else if (open) Whose.MAYBE else Whose.ECHO

    /** Played levels of the last [DELAY] + 1 parts, newest last. */
    private val played = ArrayDeque<Float>()
    /** Microphone minus reference of parts heard while the answer sounded that were not the person: the echo. */
    private val echo = ArrayDeque<Float>()
    /** The reference of those parts. */
    private val refs = ArrayDeque<Float>()
    /**
     * Microphone minus reference of the last [PEAK_PARTS] parts that were not the person, also those of an opening that closed. Those
     * stay out of [echo]: a voice that stopped too soon to be confirmed must not make the echo look as loud as the person.
     */
    private val recent = ArrayDeque<Float>()
    /** Microphone levels while nothing sounded: the floor of the room and the person's voice. */
    private val quiet = ArrayDeque<Float>()
    private val voice = ArrayDeque<Float>()
    private val waiting = ArrayDeque<ByteArray>()
    /** Microphone minus reference and reference of the louder parts in a row that have not opened the microphone yet. */
    private val run = ArrayDeque<Pair<Float, Float>>()
    /** The parts of an opening that is not known to be the person yet, and how many of them were louder than [bar]. */
    private val stretch = ArrayList<Pair<Float, Float>>()
    private var stretchLoud = 0
    /** What a part of the opening must beat: the measure of the echo when it opened. */
    private var bar = 0f
    private var open = false
    /** The opening is the person. */
    private var person = false
    private var calm = 0
    private var sig: Sig? = null
    /** Parts since the answer last sounded. Read on the session's thread. */
    @Volatile private var since = Int.MAX_VALUE

    /** The answer's sound may still be in the room: it plays, or played less than [SOUNDING] parts ago. */
    val sounding get() = since <= SOUNDING
    /**
     * What the guard decided at the last part, read once. The server does not stop the answer by itself over the loudspeaker, see
     * [RtConfig.interrupt], so the session turns it down on [Sig.OPEN], stops it on [Sig.CONFIRM] and turns it up on [Sig.CLOSE].
     */
    fun signal(): Sig? = sig.also { sig = null }

    /** The echo cannot be told from the person: they talk in turns. */
    var turns = false; private set

    /** Numbers of the newest answer for the debug log, never sound. */
    val note = GuardNote()

    /** The parts to send now for [pcm]: heard ones, or silence of the same length in their place. */
    fun hear(pcm: ByteArray, mic: Float, out: Float, headset: Boolean): List<ByteArray> = synchronized(note) {
        played.addLast(out); while (played.size > DELAY + 1) played.removeFirst()
        val ref = played.max()
        val audible = !headset && ref > SILENT_DB
        since = if (audible) 0 else if (since == Int.MAX_VALUE) since else since + 1
        note.parts++
        if (!audible) {
            if (open && !person) close()
            open = false; person = false; run.clear()
            if (!headset) learnRoom(mic)
            return flush(pcm)
        }
        val rel = mic - ref
        if (open) {
            val loud = mic > SPEECH_DB && rel > bar
            if (loud) calm = 0 else calm++
            if (person) { if (calm >= HANG) { open = false; person = false } }
            else {
                stretch += rel to ref; if (loud) stretchLoud++
                if (stretchLoud >= CONFIRM) { person = true; stretch.clear(); sig = Sig.CONFIRM; note.confirm = note.parts }
                else if (stretch.size >= STRETCH || calm >= HANG) close()
            }
            return flush(pcm)
        }
        val b = bar()
        if (b != null && !turns && mic > SPEECH_DB && rel > b) run.addLast(rel to ref)
        // A run too short to open was a loud bit of the answer: it counts as echo, so a burst does not open it next time.
        else { run.forEach(::measure); run.clear(); measure(rel to ref) }
        turns = judge()
        waiting.addLast(pcm)
        if (run.size >= RUN) {
            open = true; person = false; calm = 0; bar = b!!; stretch.clear(); stretch.addAll(run); stretchLoud = run.size; run.clear()
            sig = Sig.OPEN; note.opens += note.parts; note.bars += bar
            return flush(null)
        }
        return if (waiting.size > RUN) listOf(ByteArray(waiting.removeFirst().size)) else emptyList()
    }

    /** An opening that was not the person ends: what it heard is a floor for the next one, see [recent]. */
    private fun close() {
        stretch.forEach { keep(recent, it.first, PEAK_PARTS) }; stretch.clear(); stretchLoud = 0
        open = false; sig = Sig.CLOSE; note.closes += note.parts
    }

    private fun measure(p: Pair<Float, Float>) { keep(echo, p.first, ECHO_PARTS); keep(refs, p.second, ECHO_PARTS); keep(recent, p.first, PEAK_PARTS) }

    /**
     * What a part must beat to be the person: the echo as measured, the [ECHO_PCT] percentile of microphone minus reference, raised by
     * [MARGIN_DB], and the loudest echo of the last [PEAK_PARTS]. Null until [LEARN] parts were measured.
     */
    private fun bar(): Float? {
        val e = echoDb() ?: return null
        return maxOf(e + MARGIN_DB, recent.max())
    }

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

    /** The numbers of the guard since [begin], for a debug log line. */
    fun begin() = synchronized(note) { note.reset(echoDb(), bar()) }
    fun numbers(): String = synchronized(note) { note.line(echoDb(), recent.maxOrNull()) }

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
        /**
         * Louder parts of an opening that make it the person, and stop the answer: 600 ms, three syllables or more of a clear voice. The
         * owner's echoes were written down as one to three short words, under a second of speech, and an echo that leaks in bursts is
         * louder only in parts of it; a voice that speaks over an answer is louder nearly all the time.
         */
        const val CONFIRM = 15
        /** An opening that is not the person within 1 s is echo. */
        const val STRETCH = 25
        /** The loudest echo of the last second is a floor for the bar: bursts the percentile does not see. */
        const val PEAK_PARTS = 25
        /** Parts at the echo's level that close the microphone again while the answer still sounds: 600 ms. */
        const val HANG = 15
        /** The last 3 s of echo are measured, so a change of volume or room counts soon. */
        const val ECHO_PARTS = 75
        /** The last 10 s of the room and of the voice. */
        const val ROOM_PARTS = 250
        /** A part this much above the room's floor is the person speaking. */
        const val VOICE_OVER_ROOM_DB = 15f

        /** How much the answer is turned down while the guard is open and the person is not confirmed: to a third, about 10 dB. */
        const val DUCK = 1f / 3

        /** dBFS of 16-bit PCM, -100 for silence. */
        fun db(pcm: ByteArray): Float {
            var sum = 0.0; var i = 0; var n = 0
            while (i + 1 < pcm.size) { val s = ((pcm[i].toInt() and 0xff) or (pcm[i + 1].toInt() shl 8)).toShort().toInt(); sum += s.toDouble() * s; i += 2; n++ }
            if (n == 0 || sum == 0.0) return -100f
            return (20 * log10(sqrt(sum / n) / 32768.0)).toFloat().coerceAtLeast(-100f)
        }
    }
}

/** What the guard did over one answer, in numbers only: part counts since it began, and levels in dB. */
class GuardNote {
    var parts = 0
    val opens = mutableListOf<Int>(); val bars = mutableListOf<Float>(); val closes = mutableListOf<Int>()
    var confirm = -1
    private var start = 0
    private var echoAt: Float? = null
    private var barAt: Float? = null

    internal fun reset(echo: Float?, bar: Float?) { start = parts; opens.clear(); bars.clear(); closes.clear(); confirm = -1; echoAt = echo; barAt = bar }

    /** Ms since the answer began. */
    fun ms() = (parts - start) * RtWire.PART_MS

    internal fun line(echo: Float?, peak: Float?): String {
        fun at(l: List<Int>) = l.joinToString(",") { ((it - start) * RtWire.PART_MS).toString() }.ifEmpty { "-" }
        fun db(v: Float?) = v?.let { "%.1f".format(java.util.Locale.ROOT, it) } ?: "-"
        return "ms=${ms()} echo=${db(echoAt)}>${db(echo)} peak=${db(peak)} bar=${db(barAt)} opens=${opens.size}@${at(opens)} " +
            "bars=${bars.joinToString(",") { db(it) }.ifEmpty { "-" }} confirm=${if (confirm < 0) "-" else at(listOf(confirm))} closes=${at(closes)}"
    }
}
