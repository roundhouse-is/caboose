package app.caboose.ui

import java.lang.Math.hypot
import kotlin.math.abs
import kotlin.math.max
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.double
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The bars of Live. The loudness in `live-wave.json` was measured in spoken sentences and in noise, one number for 40 ms. */
class LiveWaveTest {
    private val file = Json.parseToJsonElement(javaClass.getResource("/live-wave.json")!!.readText()).jsonObject
    private fun levels(group: String) = file.getValue(group).jsonObject.mapValues { (_, l) -> l.jsonArray.map { it.jsonPrimitive.double } }
    private val states = mapOf("you" to WaveState.You, "think" to WaveState.Think, "caboose" to WaveState.Caboose, "off" to WaveState.Off)

    /** The pictures of [loud], one every 40 ms. */
    private fun play(loud: List<Double>, state: WaveState = WaveState.You, small: Boolean = false, still: Boolean = false, wave: LiveWave = LiveWave(), from: Double = 100.0) =
        loud.mapIndexed { i, l -> val t = from + i * 0.04; wave.hear(t, l, state); wave.look(t, small, still) }
    private val quiet = List(300) { 0.0 }
    /** The height of each bar, both halves together. */
    private fun WaveLook.heights(n: Int = LiveWave.BARS) = boxes.chunked(boxes.size / n).map { b -> b.sumOf { it.h } }
    private fun WaveLook.middles(n: Int = LiveWave.BARS) = boxes.chunked(boxes.size / n).map { b -> (b.minOf { it.y } + b.maxOf { it.y + it.h }) / 2 }

    @Test fun bothPhonesShowTheSame() {
        for (c in file.getValue("cases").jsonArray.map { it.jsonObject }) {
            val name = c.getValue("name").jsonPrimitive.content; val wave = LiveWave()
            val small = c.getValue("bars").jsonPrimitive.int == LiveWave.SMALL; val still = c.getValue("still").jsonPrimitive.boolean
            val looks = c.getValue("looks").jsonArray.map { it.jsonObject }.associateBy { it.num("t") }; var seen = 0
            for (h in c.getValue("heard").jsonArray.map { it.jsonArray }) {
                val t = h[0].jsonPrimitive.double
                wave.hear(t, h[1].jsonPrimitive.double, states.getValue(h[2].jsonPrimitive.content))
                val want = looks[t] ?: continue; val got = wave.look(t, small, still); seen++
                assertEquals("$name at $t: ring", want.num("ring"), got.ring, 0.01)
                assertEquals("$name at $t: level", want.num("level"), got.level, 0.01)
                assertEquals("$name at $t: turn", want.num("turn"), got.turn, 0.01)
                val boxes = want.getValue("boxes").jsonArray.map { b -> (b as JsonArray).map { it.jsonPrimitive.double } }
                assertEquals("$name at $t: boxes", boxes.size, got.boxes.size)
                boxes.zip(got.boxes).forEachIndexed { i, (w, g) -> listOf(g.x, g.y, g.w, g.h).zip(w) { a, b -> assertEquals("$name at $t: box $i", b, a, 0.05) } }
            }
            assertEquals(name, looks.size, seen)
        }
    }
    private fun JsonObject.num(k: String) = getValue(k).jsonPrimitive.double

    /** The owner saw a cone: every bar higher than the one before it. */
    @Test fun noStateIsARamp() {
        val voices = levels("speech")
        val all = states.values.map { "$it, quiet" to play(quiet, it) } +
            voices.flatMap { (k, l) -> listOf(WaveState.You, WaveState.Caboose).map { "$it, $k" to play((l + l + l + l).take(300), it) } }
        for ((name, looks) in all) for ((i, l) in looks.withIndex()) {
            val steps = l.heights().zipWithNext { a, b -> b - a }
            val even = steps.zipWithNext { a, b -> abs(a) > 0.5 && abs(a - b) < 0.2 }
            assertTrue("$name, picture $i: a ramp of even steps", longest(even) { it } < 3)
            assertTrue("$name, picture $i: a ramp of more than half the bars", max(longest(steps) { it > 0.2 }, longest(steps) { it < -0.2 }) < 9)
        }
    }
    private fun <T> longest(l: List<T>, ok: (T) -> Boolean): Int { var best = 0; var n = 0; for (v in l) { n = if (ok(v)) n + 1 else 0; best = max(best, n) }; return best }

    @Test fun thinkingIsEqualDotsOnASwellThatNeverJumps() {
        val looks = play(quiet, WaveState.Think)
        for (l in looks) assertTrue(l.heights().all { abs(it - 6) < 1e-9 })
        // 300 pictures are 12 s, so two ends of a swell of 4.5 s are among them.
        for ((a, b) in looks.zipWithNext()) for ((x, y) in a.middles().zip(b.middles())) assertTrue("a dot jumped from $x to $y", abs(x - y) < 1)
        assertTrue(looks.any { it.middles().max() > 9 })
    }

    @Test fun aNewStateComesWithoutAJump() {
        val loud = levels("speech").getValue("english loud").take(50); val wave = LiveWave()
        val before = play(loud, wave = wave).last(); val t = 100.0 + 49 * 0.04 + 0.001
        wave.hear(t, 0.0, WaveState.Think)
        before.heights().zip(wave.look(t).heights()) { a, b -> assertEquals(a, b, 3.0) }
    }

    @Test fun silenceAndTheNoiseOfARoomGiveNoBars() {
        for (l in play(quiet)) { assertTrue(l.heights().all { it <= 8 }); assertEquals(0.0, l.ring, 0.0) }
        // A steady sound is known in 0.8 s at the start, and in a second when a fan goes on later.
        val rooms = levels("room"); val calm = rooms.getValue("-55 dB").take(100)
        for ((k, l) in rooms) for (p in play(l).drop(20) + play(calm + l).drop(125)) assertTrue("$k: ${p.heights()}", p.heights().all { it <= 9 })
    }

    @Test fun aSoftVoiceIsSeenAndALoudOneHasRoom() {
        for ((k, l) in levels("speech")) {
            val looks = play(l); val top = looks.maxOf { it.heights().max() }
            assertTrue("$k: the highest bar is $top", top in 18.0..75.9)
            val spread = looks.drop(25).map { it.heights().max() - it.heights().min() }.average()
            assertTrue("$k: the bars differ by $spread", spread > 8)
        }
    }

    /** Bars that are all as high as each other are a block, not a voice. */
    @Test fun theBarsOfALoudVoiceAreNotABlock() {
        for ((k, l) in levels("speech").filterKeys { "loud" in it }) {
            val all = play(l).drop(45).map { it.heights() }
            val step = all.flatMap { h -> h.zipWithNext { a, b -> abs(a - b) } }.average() / all.flatten().average()
            assertTrue("$k: two bars side by side differ by $step of the mean height", step > 0.57)
        }
    }

    @Test fun theVoicesDifferInShapeAndDirection() {
        val word = List(10) { 0.0 } + List(5) { 0.15 } + List(20) { 0.0 }
        fun middle(l: WaveLook) = l.heights().let { h -> h.indices.sumOf { it * (h[it] - h.min()) } / h.sumOf { it - h.min() } }
        val you = play(word); val caboose = play(word, WaveState.Caboose)
        assertEquals(LiveWave.BARS, you.last().boxes.size); assertEquals(2 * LiveWave.BARS, caboose.last().boxes.size)
        assertTrue(caboose.last().boxes.none { it.y < 4 && it.y + it.h > -4 })
        assertTrue("the person's word goes left", middle(you[34]) < middle(you[18]) - 3)
        assertTrue("Caboose's word goes right", middle(caboose[34]) > middle(caboose[18]) + 3)
    }

    @Test fun withoutMotionThePictureStandsAndTellsTheState() {
        val talk = levels("speech").getValue("english loud")
        val kinds = states.values.map { play(if (it == WaveState.You) quiet else talk, it, still = true) } + listOf(play(talk, still = true).drop(20))
        for (k in kinds) assertEquals("one picture for one state", 1, k.map { it.boxes }.distinct().size)
        assertEquals("every state has its own", 5, kinds.map { it.last().boxes }.distinct().size)
    }

    @Test fun theWaveStaysInsideItsRing() {
        for (small in listOf(false, true)) for (s in states.values) for (l in play(List(80) { 1.0 }, s, small) + play(List(80) { 1.0 }, s, small, still = true))
            for (b in l.boxes) assertTrue("$s: $b", hypot(max(abs(b.x), abs(b.x + b.w)), max(abs(b.y), abs(b.y + b.h))) < 85)
    }

    @Test fun afterAPauseOfThePicturesItStartsAnew() {
        val wave = LiveWave(); play(List(50) { 0.3 }, wave = wave)
        assertTrue(play(listOf(0.0), wave = wave, from = 200.0).single().heights().all { it <= 8 })
    }

    @Test fun cabooseIsShownAlsoWhileTheMicrophoneIsOff() {
        assertEquals(WaveState.Caboose, WaveState.of(LivePhase.Speaking, muted = true))
        assertEquals(WaveState.Off, WaveState.of(LivePhase.Listening, muted = true))
        assertEquals(WaveState.Off, WaveState.of(LivePhase.Error, muted = false))
        assertEquals(WaveState.Think, WaveState.of(LivePhase.Starting, muted = false))
        assertEquals(WaveState.You, WaveState.of(LivePhase.Listening, muted = false))
    }
}
