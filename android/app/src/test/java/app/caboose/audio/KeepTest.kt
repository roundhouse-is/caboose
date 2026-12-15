package app.caboose.audio

import app.caboose.net.RhException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException

/** A page of any length read into one file, see [ReadAloud.keep]. */
class KeepTest {
    @get:Rule val tmp = TemporaryFolder()

    private val page = (1..300).joinToString(" ") { "Sentence $it of the article tells of the bridge and the river below it." }
    /** Two bytes of sound for each letter, so what was said can be counted. */
    private fun sound(t: String, rate: Int) = ByteArray(t.length * 2) to rate

    @Test fun aLongPageHasNoCapAndAllOfItIsSaid() = runBlocking {
        assertTrue(page.length > AudioStore.MAX_CHARS * 5)
        val asked = mutableListOf<String>(); val wav = GrowingWav(tmp.newFile("a.wav"))
        assertTrue(ReadAloud.keep(page, SpeechMaker("v") { asked += it; sound(it, 24_000) }, wav))
        assertTrue("the first part is short, to be heard soon", ReadAloud.cost(asked.first()) <= ReadAloud.FIRST * 2)
        assertTrue(asked.all { ReadAloud.cost(it) <= ReadAloud.PART + 40 })
        fun letters(s: String) = s.filter { it.isLetterOrDigit() }
        assertEquals(letters(page), letters(asked.joinToString(" ")))
        assertEquals(asked.sumOf { it.length * 2 }.toLong(), wav.bytes)
    }

    @Test fun eachPartIsToldAsItIsWritten() = runBlocking {
        val told = mutableListOf<Long>(); val wav = GrowingWav(tmp.newFile("b.wav"))
        ReadAloud.keep(page, SpeechMaker("v") { sound(it, 24_000) }, wav) { told += it }
        assertEquals(ReadAloud.parts(page).size, told.size)
        assertEquals(told.sorted().distinct(), told); assertEquals(wav.bytes, told.last())
    }

    @Test fun whenTheServerFailsThePhoneReadsTheRestAtTheSameRate() = runBlocking {
        var n = 0; var fell = false; val wav = GrowingWav(tmp.newFile("c.wav"))
        val maker = SpeechMaker("v", { t -> sound(t, 12_000) }, { fell = true }) { t -> if (++n > 2) throw IOException("gone"); sound(t, 24_000) }
        assertTrue(ReadAloud.keep(page, maker, wav))
        assertTrue(fell); assertEquals(24_000, wav.rate)
        val parts = ReadAloud.parts(page)
        val server = parts.take(2).sumOf { it.length * 2 }; val phone = parts.drop(2).sumOf { it.length * 2 * 2 }
        assertEquals((server + phone).toDouble(), wav.bytes.toDouble(), parts.size * 4.0)
    }

    @Test fun nothingSaidIsAFault() = runBlocking {
        val wav = GrowingWav(tmp.newFile("d.wav"))
        val e = runCatching { ReadAloud.keep(page, SpeechMaker("v") { throw RhException("no", 500) }, wav) }.exceptionOrNull()
        assertTrue(e is RhException); assertEquals(0L, wav.bytes)
    }

    @Test fun emptyWordsAreAFault() = runBlocking {
        assertTrue(runCatching { ReadAloud.keep("  ", SpeechMaker("v") { sound(it, 24_000) }, GrowingWav(tmp.newFile("e.wav"))) }.exceptionOrNull() is IOException)
    }
}
