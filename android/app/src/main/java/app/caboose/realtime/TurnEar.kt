package app.caboose.realtime

import app.caboose.audio.Ear
import kotlin.math.pow

/**
 * Finds where the person's words begin and end, for a server that states that it hears no turns. It hears with the [Ear] of the loop, and
 * only what [EchoGuard] says is not the answer's own sound. Such a server takes every sound into the conversation at once and cannot
 * give it back, so nothing at all is sent while nobody speaks. The same rule in both apps, held to the `ear` cases of `realtime.json`.
 *
 * - Words begin once [WORD] parts are louder than the room with no pause of [RtWire.SILENCE_MS] between them, so a click does not begin
 *   them. The parts from [LEAD] before the first of those go first.
 * - Over the answer they begin only where the guard confirms the person. What it let through and then took back is dropped; where the
 *   answer ended meanwhile, it goes ahead of words that go on, and begins none by itself.
 * - They end after [RtWire.SILENCE_MS] of quiet, or after [MOST] parts. Where the room itself became louder, as with a fan that starts, the
 *   parts turn out to be no louder than the room: then there was nobody, see [Out.End].
 *
 * [soft]: it hears only for words during a look-up, for a server that hears the turns. That server's ear is finer than the loop's, and a
 * quiet noise asks for no answer there, see [RtMeant], so a quiet voice counts too.
 */
internal class TurnEar(soft: Boolean = false) {
    sealed interface Out {
        data object Start : Out
        data class Sound(val pcm: ByteArray) : Out
        /** [real] is false where nobody spoke, or the person muted: no answer is asked for. */
        data class End(val real: Boolean) : Out
    }
    /** [level] is null for sound that may be the answer's: it counts for nothing. */
    private class Part(val pcm: ByteArray, val level: Float?)

    private val ear = if (soft) Ear(RtWire.PART_MS, SOFT) else Ear(RtWire.PART_MS)
    private val lead = ArrayDeque<Part>()
    private val maybe = mutableListOf<ByteArray>()
    private val levels = mutableListOf<Float>()
    private var on = false
    /** The guard confirmed the person, so the room is not asked. */
    private var sure = false
    /** Something loud was heard that may become words. */
    var stirs = false; private set

    /** One part of the microphone: [go] is what [guard] gave for it, and [db] its level. [sig] is the guard's signal at this part. */
    fun hear(go: List<ByteArray>, db: Float, whose: EchoGuard.Whose, sig: EchoGuard.Sig?): List<Out> {
        when (whose) {
            EchoGuard.Whose.ECHO -> { clear(); return emptyList() }
            EchoGuard.Whose.MAYBE -> { if (on) return go.map { Out.Sound(it) }; maybe += go; return emptyList() }
            EchoGuard.Whose.PERSON -> {}
        }
        val level = 10f.pow(db / 20)
        if (on) return go.map { Out.Sound(it) } + heard(level)
        if (sig == EchoGuard.Sig.CONFIRM) {
            val all = maybe + go; clear(); start(true)
            return listOf(Out.Start) + all.map { Out.Sound(it) }
        }
        (maybe + go.dropLast(1)).forEach { lead += Part(it, null) }; maybe.clear()
        val pcm = go.lastOrNull() ?: return emptyList()
        ear.hear(level); lead += Part(pcm, level)
        while (lead.size > KEPT) lead.removeFirst()
        val from = begun()
        if (from == null) { if (ear.spoke && ear.quietMs >= RtWire.SILENCE_MS) ear.next(); return emptyList() }
        val all = lead.drop((from - LEAD).coerceAtLeast(0)); clear(); start(false)
        levels += all.mapNotNull { it.level }
        return listOf(Out.Start) + all.map { Out.Sound(it.pcm) }
    }

    /** The person muted: what they said up to then is dropped. */
    fun mute(): List<Out> { clear(); return if (on) listOf(end(false)) else emptyList() }

    private fun start(confirmed: Boolean) { on = true; sure = confirmed; levels.clear(); ear.begin() }
    private fun clear() { lead.clear(); maybe.clear(); stirs = false }
    private fun end(real: Boolean): Out { on = false; ear.next(); return Out.End(real) }

    private fun heard(level: Float): List<Out> {
        ear.hear(level); levels += level
        if (ear.quietMs < RtWire.SILENCE_MS && levels.size < MOST) return emptyList()
        return listOf(end(sure || levels.count { it > ear.limit } >= WORD))
    }

    /** Where in [lead] the sound begins that goes on until now, or null while too little of it is loud. */
    private fun begun(): Int? {
        var from = lead.size; var quiet = 0; var loud = 0
        for (i in lead.indices.reversed()) {
            val l = lead[i].level
            if (l == null || l > ear.limit) { from = i; quiet = 0; if (l != null) loud++ }
            else if (++quiet * RtWire.PART_MS >= RtWire.SILENCE_MS) break
        }
        stirs = loud > 0
        return from.takeIf { loud >= WORD }
    }

    companion object {
        /** The least level of a quiet voice, -44 dBFS. The loop's is -34. */
        const val SOFT = 0.006f
        /** Loud parts that make a word: 240 ms. */
        const val WORD = 6
        /** Parts before the first loud one that go too, so that a soft first sound is not lost: 200 ms. */
        const val LEAD = 5
        /** Parts kept while nobody speaks: 2 s. */
        const val KEPT = 50
        /** The longest words: 60 s, as in the loop. */
        const val MOST = 1_500
    }
}

/**
 * Where the server hears the turns, the microphone goes to it as it is heard, but not while the talk holds the person's words, see
 * [RtTalk.holds]. Words go one way from their first loud part to their end, also when a look-up begins or ends in them: a server that got
 * only the first syllable would take it for speech, stop the answer and wait for the rest.
 */
internal class RtHold {
    private var words = false
    /** Something loud goes on that may become words. */
    private var stir = false
    private var held = false

    /** Whether this part of the microphone, for which [TurnEar] gave [heard], stays on the phone. [stirs] is [TurnEar.stirs]. */
    fun keeps(heard: List<TurnEar.Out>, holds: Boolean, stirs: Boolean): Boolean {
        val begins = TurnEar.Out.Start in heard
        if (!words && !stir && (stirs || begins)) held = holds
        if (begins) words = true
        stir = stirs
        val keep = if (words || stir) held else holds
        if (heard.any { it is TurnEar.Out.End }) words = false
        return keep
    }
}

/**
 * Notices a server that stopped without a word: it heard speech begin, got [RtWire.GONE_MS] of quiet since, and said nothing at all. Its
 * socket stays open, so without this Live would listen for ever, and the session would keep its place on the server.
 */
internal class RtGone {
    private var ms = 0
    private var seen = 0
    /** One part of the microphone. [listens]: the server has not found the end of the words. [events]: how many it sent so far. [quiet]: nobody speaks in this part, and it went to the server. */
    fun hear(listens: Boolean, events: Int, quiet: Boolean): Boolean {
        if (!listens || events != seen) { seen = events; ms = 0 }
        if (listens && quiet) ms += RtWire.PART_MS
        return ms > RtWire.GONE_MS
    }
}

/**
 * Sends sound that was kept during a look-up no faster than a server can take it. A minute of a television came at once, and the voice model
 * of the server stopped for everybody. A sentence or two goes at once, so an answer to them does not wait.
 */
internal class RtPace {
    private var ahead = 0L
    private var last = 0L
    /** How long [ms] of kept sound waits when its turn comes at [now]. */
    fun wait(ms: Long, now: Long): Long {
        ahead = maxOf(0, ahead - (now - last) * RtWire.FASTER) + ms; last = now
        return maxOf(0, ahead - RtWire.AT_ONCE_MS) / RtWire.FASTER
    }
}
