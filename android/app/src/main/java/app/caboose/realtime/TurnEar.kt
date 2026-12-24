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
 */
internal class TurnEar {
    sealed interface Out {
        data object Start : Out
        data class Sound(val pcm: ByteArray) : Out
        /** [real] is false where nobody spoke, or the person muted: no answer is asked for. */
        data class End(val real: Boolean) : Out
    }
    /** [level] is null for sound that may be the answer's: it counts for nothing. */
    private class Part(val pcm: ByteArray, val level: Float?)

    private val ear = Ear(RtWire.PART_MS)
    private val lead = ArrayDeque<Part>()
    private val maybe = mutableListOf<ByteArray>()
    private val levels = mutableListOf<Float>()
    private var on = false
    /** The guard confirmed the person, so the room is not asked. */
    private var sure = false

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
    private fun clear() { lead.clear(); maybe.clear() }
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
        return from.takeIf { loud >= WORD }
    }

    companion object {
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
