package app.caboose.audio

import org.junit.Assert.*
import org.junit.Test

class WavMicTest {
    /** A clock that moves only when it is waited on, and keeps each moment that was waited for. */
    private class Clock : MicClock {
        var t = 5_000L
        val waits = mutableListOf<Long>()
        override fun now() = t
        override fun waitUntil(at: Long) { waits += at; if (at > t) t = at }
    }

    private val rate = 24_000
    private val part = rate * 2 * 40 / 1000
    private fun sound(n: Int, v: Byte = 7) = ByteArray(n) { v }
    private fun parts(mic: WavMic, count: Int) = (1..count).map { ByteArray(part).also { b -> assertEquals(part, mic.read(b, 0, part)) } }

    @Test fun eachPartIsGivenWhenTheClockHasPassedItsLastFrame() {
        val clock = Clock()
        val mic = WavMic(rate, { null }, clock)
        parts(mic, 50)
        assertEquals((1..50).map { 5_000L + it * 40_000_000L }, clock.waits)
    }

    @Test fun thePaceIsCountedFromTheFirstReadNotTheOpening() {
        val clock = Clock()
        val mic = WavMic(rate, { null }, clock)
        clock.t += 300_000_000L
        parts(mic, 2)
        assertEquals(listOf(1L, 2L).map { 5_000L + 300_000_000L + it * 40_000_000L }, clock.waits)
    }

    @Test fun thePaceComesFromTheFramesSoALateReadDoesNotDrift() {
        val clock = Clock()
        val mic = WavMic(rate, { null }, clock)
        parts(mic, 2)
        clock.t += 300_000_000L
        parts(mic, 1)
        assertEquals(5_000L + 3 * 40_000_000L, clock.waits.last())
        assertEquals("odd sizes are cut to whole frames", 2, mic.read(ByteArray(3), 0, 3))
        assertEquals(5_000L + 3 * 40_000_000L + 1_000_000_000L / rate, clock.waits.last())
    }

    @Test fun silenceThenEachSoundWithSilenceBetweenThenSilence() {
        val files = ArrayDeque(listOf(sound(part * 3, 1), sound(part * 2 + 10, 2)))
        val mic = WavMic(rate, { files.removeFirstOrNull() }, Clock())
        val gap = WavMic.GAP_MS / 40
        val heard = parts(mic, gap + 3 + gap + 3 + gap * 3).flatMap { it.toList() }
        val want = List(gap * part) { 0.toByte() } + List(part * 3) { 1.toByte() } + List(gap * part) { 0.toByte() } + List(part * 2 + 10) { 2.toByte() }
        assertEquals(want, heard.take(want.size))
        assertTrue("silence after the last", heard.drop(want.size).all { it == 0.toByte() })
        assertTrue(files.isEmpty())
    }

    @Test fun aSoundThatComesLaterIsHeardAfterTheNextGap() {
        val files = ArrayDeque<ByteArray>()
        val mic = WavMic(rate, { files.removeFirstOrNull() }, Clock())
        val gap = WavMic.GAP_MS / 40
        assertTrue(parts(mic, gap + 1).all { p -> p.all { it == 0.toByte() } })
        files += sound(part, 3)
        assertEquals(part, parts(mic, gap + 1).sumOf { p -> p.count { it == 3.toByte() } })
    }

    @Test fun aClosedMicGivesNoMore() {
        val mic = WavMic(rate, { sound(part) }, Clock())
        mic.close()
        assertEquals(-1, mic.read(ByteArray(part), 0, part))
    }

    /** What only the real clock shows: that its wait holds. A slow machine only makes it longer, so there is no upper bound. */
    @Test fun theSystemClockHoldsEachPartForItsTime() {
        val mic = WavMic(rate, { null })
        val began = System.nanoTime()
        parts(mic, 10)
        assertTrue(System.nanoTime() - began >= 400_000_000L)
    }
}
