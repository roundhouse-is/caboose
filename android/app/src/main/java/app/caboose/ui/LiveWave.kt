package app.caboose.ui

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/** What the turntable shows: the person's turn to speak, the wait for an answer, Caboose's voice, or a microphone that is off. */
enum class WaveState(/** Degrees a second. */ internal val spin: Double) { You(15.0), Think(60.0), Caboose(15.0), Off(0.0);
    companion object {
        /** Caboose is heard also while the microphone is off. */
        fun of(phase: LivePhase, muted: Boolean) = when {
            phase == LivePhase.Speaking -> Caboose
            muted || phase == LivePhase.Error -> Off
            phase == LivePhase.Thinking || phase == LivePhase.Starting -> Think
            else -> You
        }
    }
}

/** One box of a bar, on a turntable of [Adaptive.DIAL_DP] across with its middle at 0, 0. [round] is not set for a piece of one line. */
data class WaveBox(val x: Double, val y: Double, val w: Double, val h: Double, val red: Boolean = false, val round: Boolean = true)

/** One picture. [ring] and [level] go from 0 to 1, [turn] is in degrees. */
data class WaveLook(val boxes: List<WaveBox>, val ring: Double, val level: Double, val turn: Double)

/**
 * The bars of Live: the last two seconds of the loudness that is heard run through them. It knows no clock and no screen, so the same
 * loudness and times give the same picture on both phones: `live-wave.json` holds both to it.
 */
class LiveWave {
    /** [peak] is the loudest part so far, in dBFS. It falls slowly, so it follows the voice and not the syllable. */
    private class Sample(val at: Double, val loud: Double, val peak: Double)
    /** [flat] turns a bar into a piece of one line, [gap] opens it in the middle. */
    private class Bar(val h: Double, val y: Double = 0.0, val flat: Double = 0.0, val gap: Double = 0.0)
    private class Pose(val bars: List<Bar>, val ring: Double)

    private val heard = ArrayDeque<Sample>()
    private var state = WaveState.You
    private var since = 0.0
    /** What was shown when the state changed, for each number of bars. */
    private var before: Map<Int, Pose> = emptyMap()
    private var turn = 0.0
    /** The person's side of the talk, one loudness for each [SLOT]: the quietest of them is the room. */
    private val room = ArrayDeque<Double>()
    private var slot = 0.0
    private var floor = FLOOR

    /** From time [at] on, in seconds, [loud] is heard: the root mean square of the sound, 1 for full scale. */
    fun hear(at: Double, loud: Double, now: WaveState) {
        val last = heard.lastOrNull()?.at
        if (last != null && at <= last) return
        if (last == null || at - last > GAP) {
            heard.clear(); before = emptyMap(); state = now; since = at; slot = at
        } else {
            val dt = at - last
            turn = (turn + dt * state.spin) % 360
            floor = mix(floor, max(FLOOR, quiet()), min(1.0, dt / BLEND))
            if (now != state) { before = listOf(BARS, SMALL).associateWith { pose(at, it) }; state = now; since = at; slot = at }
        }
        val part = if (at > since) db(mean(at - SLOT, at)) else SILENT
        heard += Sample(at, loud, heard.lastOrNull()?.takeIf { at > since }?.let { max(part, it.peak - FALL * (at - it.at)) } ?: part)
        while (heard.size > 1 && heard[1].at < at - KEEP) heard.removeFirst()
        if (now != WaveState.You || loud <= 0) slot = at
        else if (at - slot >= SLOT) { room += mean(slot, at); if (room.size > ROOM) room.removeFirst(); slot = at }
    }

    /**
     * dBFS under which a sound is the room. Sound that stays as loud as it was is the room at once. Between words that go up and down it is
     * the quietest part, but never near the voice: somebody who starts at once and does not stop would be the room, and all bars alike.
     */
    private fun quiet(): Double {
        val n = if (room.size < KNOWN) EVEN else EVEN_LATER; val now = room.takeLast(n)
        if (now.size == n && now.max() < now.min() * STEADY) return db(now.min() * OVER)
        val low = room.minOrNull() ?: return FLOOR; val high = room.max()
        return if (high > low * WIDE) min(db(low * OVER), db(high / UNDER)) else if (room.size >= KNOWN) db(low * OVER) else FLOOR
    }

    /** The picture at time [at], not before the last [hear]. With motion off ([still]) it changes only when somebody starts or stops. */
    fun look(at: Double, small: Boolean = false, still: Boolean = false): WaveLook {
        val n = if (small) SMALL else BARS
        val p = if (still) Pose(stillBars(at, n), 0.0) else pose(at, n)
        return WaveLook(boxes(p.bars), p.ring, if (state == WaveState.You || state == WaveState.Caboose) loud(at) else 0.0, if (still) 0.0 else turn)
    }

    private fun mean(from: Double, to: Double): Double {
        var sum = 0.0
        for (i in heard.indices) {
            val a = max(heard[i].at, max(from, since)); val b = if (i + 1 < heard.size) min(heard[i + 1].at, to) else to
            if (b > a) sum += (b - a) * heard[i].loud
        }
        return sum / (to - from)
    }

    private fun loud(at: Double): Double {
        if (at <= since) return 0.0
        val r = db(mean(at - SLOT, at)); val f = if (state == WaveState.You) floor else FLOOR
        if (r <= f) return 0.0
        val peak = max(r, heard.lastOrNull { it.at <= at }?.peak ?: r)
        return min(1.0, (peak - f) / max(SPAN, TOP - f)) * 10.0.pow((r - peak) / 20 * POWER) * min(1.0, (r - f) / EDGE)
    }

    private fun pose(at: Double, n: Int): Pose {
        val bars = List(n) { i ->
            when (state) {
                WaveState.You -> Bar(max(6.5 - 1.5 * cos(2 * PI * at / BREATH), tall(loud(at - (n - 1 - i) * SLOT))))
                WaveState.Think -> Bar(DOT, y = SWELL * sin(2 * PI * (at / WAVE - i.toDouble() / n)))
                WaveState.Caboose -> Bar(tall(loud(at - i * SLOT)) + OPEN_MORE, gap = OPEN)
                WaveState.Off -> Bar(LINE, flat = 1.0)
            }
        }
        val ring = if (state == WaveState.You || state == WaveState.Caboose) min(1.0, (0 until 5).sumOf { loud(at - it * SLOT) } / 5 * 1.5) else 0.0
        val k = min(1.0, (at - since) / BLEND); val was = before[n]
        if (was == null || k >= 1) return Pose(bars, ring)
        return Pose(bars.zip(was.bars) { b, a -> Bar(mix(a.h, b.h, k), mix(a.y, b.y, k), mix(a.flat, b.flat, k), mix(a.gap, b.gap, k)) }, mix(was.ring, ring, k))
    }

    private fun stillBars(at: Double, n: Int): List<Bar> {
        val talks = (0 until BARS).count { loud(at - it * SLOT) > 0 } >= 3
        return List(n) { i ->
            when (state) {
                WaveState.You -> Bar(if (talks) tall(STILL[n - 1 - i]) else DOT)
                WaveState.Think -> Bar(DOT, y = -SWELL * sin(2 * PI * i / n))
                WaveState.Caboose -> Bar(tall(STILL[i]) + OPEN_MORE, gap = OPEN)
                WaveState.Off -> Bar(LINE, flat = 1.0)
            }
        }
    }

    private fun boxes(bars: List<Bar>): List<WaveBox> {
        val n = bars.size; val small = n < BARS; val step = if (small) 15.0 else 9.0
        return bars.flatMapIndexed { i, b ->
            // Low bars would be too low for their width on a small turntable.
            val h = if (small) b.h + 0.3 * max(0.0, 12 - b.h) * (1 - b.flat) else b.h
            val w = mix(if (small) 9.0 else 5.0, step + 0.4, b.flat); val x = (i - (n - 1) / 2.0) * step - w / 2
            val red = i % 2 == 1 && b.flat <= 0.5
            if (b.gap <= 0.5) return@flatMapIndexed listOf(WaveBox(x, b.y - h / 2, w, h, red, round = b.flat <= 0.5))
            val o = b.gap * (if (small) 1.5 else 1.0) / 2
            listOf(WaveBox(x, b.y - h / 2 - o, w, h / 2, red), WaveBox(x, b.y + o, w, h / 2, red))
        }
    }

    private fun tall(loud: Double) = LOW + HIGH * loud
    private fun db(r: Double) = 20 * log10(max(r, 1e-5))
    private fun mix(a: Double, b: Double, k: Double) = a + (b - a) * k

    companion object {
        const val BARS = 15
        /** For a turntable that is less than [SMALL_UNDER] dp across. */
        const val SMALL = 9
        const val SMALL_UNDER = 170
        /** Seconds from one bar to the next. A bar shows the mean of its own time. */
        const val SLOT = 0.12
        /** Seconds from one state to the next. */
        const val BLEND = 0.3
        /** After so many seconds without a picture, as behind another page, it starts anew. */
        const val GAP = 0.5
        private const val KEEP = 2.2
        /**
         * dBFS of the lowest and the highest bar. How loud somebody speaks is measured in decibels, so a soft voice is seen too; the
         * syllables under the peak are not, so that they differ. With decibels alone a voice was a block of equal bars.
         */
        private const val FLOOR = -48.0
        private const val TOP = -12.0
        private const val SILENT = -100.0
        /** Decibels a second that the peak falls. */
        private const val FALL = 4.0
        /** Decibels over the floor in which a bar grows out of the dots. */
        private const val EDGE = 3.0
        /** The least decibels between the two, in a loud room. */
        private const val SPAN = 12.0
        private const val POWER = 1.8
        /** So many times louder than the quietest part of the last 3 s is a voice, as in [app.caboose.audio.Ear]. What is less is the room. */
        private const val OVER = 2.2
        private const val ROOM = 25
        private const val KNOWN = 8
        /** So many parts in a row, the loudest less than [STEADY] times the quietest, are a steady sound: more once a voice may be among them, for a long vowel is steady too. */
        private const val EVEN = 3
        private const val EVEN_LATER = 5
        private const val STEADY = 1.3
        /** With the loudest part more than [WIDE] times the quietest there is a voice among them. The room is at least [UNDER] times below it. */
        private const val WIDE = 5.0
        private const val UNDER = 10.0
        private const val LOW = 5.0
        private const val HIGH = 71.0
        private const val DOT = 6.0
        private const val LINE = 3.0
        private const val SWELL = 11.0
        private const val OPEN = 9.0
        private const val OPEN_MORE = 5.0
        /** Seconds of one breath in quiet, and of one swell while it thinks. */
        private const val BREATH = 4.0
        private const val WAVE = 4.5
        /** A voice that stands still, the newest part first. */
        private val STILL = doubleArrayOf(.43, .01, .01, .01, .01, .62, .31, .18, .42, .43, .89, .28, .43, .24, .77)
    }
}
