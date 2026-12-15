package app.caboose.audio

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.ByteBuffer
import java.nio.ByteOrder

class GrowingWavTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun le(b: ByteArray, at: Int) = ByteBuffer.wrap(b, at, 4).order(ByteOrder.LITTLE_ENDIAN).int
    private fun tone(samples: Int, level: Short = 1000) = ByteBuffer.allocate(samples * 2).order(ByteOrder.LITTLE_ENDIAN).apply { repeat(samples) { putShort(level) } }.array()

    @Test fun aFileCutAfterAnyPartIsWhole() {
        val f = tmp.newFile("a.wav"); val w = GrowingWav(f)
        listOf(100, 250, 40).forEach { n ->
            w.add(tone(n), 24_000)
            val b = f.readBytes()
            assertEquals("RIFF", String(b, 0, 4)); assertEquals(b.size - 8, le(b, 4))
            assertEquals("data", String(b, 36, 4)); assertEquals(b.size - 44, le(b, 40)); assertEquals(24_000, le(b, 24))
        }
        assertEquals(780L, w.bytes); assertEquals(780L, GrowingWav.sound(f)); assertEquals(24_000, GrowingWav.rate(f))
    }

    @Test fun aPartAtAnotherRateTakesTheRateOfTheFirst() {
        val f = tmp.newFile("b.wav"); val w = GrowingWav(f)
        w.add(tone(1_000), 24_000); w.add(tone(500), 12_000)
        assertEquals(24_000, w.rate); assertEquals(4_000L, w.bytes); assertEquals(24_000, GrowingWav.rate(f))
    }

    @Test fun anOddByteIsLeftOut() {
        val f = tmp.newFile("c.wav"); val w = GrowingWav(f)
        w.add(tone(10) + byteArrayOf(7), 16_000)
        assertEquals(20L, w.bytes)
    }

    @Test fun aFileWithoutSoundHasNoRate() { val f = tmp.newFile("d.wav"); assertEquals(0, GrowingWav.rate(f)); assertEquals(0L, GrowingWav.sound(f)) }

    @Test fun lengthIsInMilliseconds() { assertEquals(1_000L, GrowingWav.ms(48_000, 24_000)); assertEquals(0L, GrowingWav.ms(10, 0)) }

    @Test fun anotherRateKeepsTheLevelAndTheTime() {
        val out = Pcm.resample(tone(2_205, 1234), 22_050, 24_000)
        assertEquals(2_400 * 2, out.size)
        val s = ByteBuffer.wrap(out).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        (0 until s.limit()).forEach { assertEquals(1234.toShort(), s.get(it)) }
        val t = tone(4); assertSame("the same rate is left as it is", t, Pcm.resample(t, 8_000, 8_000))
    }
}
