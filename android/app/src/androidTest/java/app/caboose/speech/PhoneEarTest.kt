package app.caboose.speech

import android.app.ActivityManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.audio.REC_RATE
import app.caboose.audio.pcmToWav
import java.util.Locale
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Needs a device where the app has loaded the model for listening. The phone's own voice says what it has to hear. */
@RunWith(AndroidJUnit4::class)
class PhoneEarTest {
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext
    private val am = ctx.getSystemService(ActivityManager::class.java)

    @Before fun look() { PhoneVoice.attach(ctx); PhoneEar.attach(ctx); runBlocking { PhoneVoice.look().join() }; assumeTrue(PhoneEar.ready) }
    @After fun rest() { PhoneEar.hold(false) }

    private fun process() = am.runningAppProcesses.orEmpty().firstOrNull { it.processName.endsWith(EarService.PROCESS) }
    private suspend fun gone(): Boolean { repeat(50) { if (process() == null) return true; delay(100) }; return false }

    private suspend fun say(text: String, l: Locale): ByteArray {
        assumeTrue(PhoneVoice.voices.value.any { it.language == l.language })
        val (pcm, rate) = PhoneVoice.speech(text, l, emptyMap())
        fun at(i: Int) = ((pcm[2 * i].toInt() and 0xFF) or (pcm[2 * i + 1].toInt() shl 8)).toShort()
        val n = (pcm.size / 2L * REC_RATE / rate).toInt()
        return pcmToWav(ByteArray(2 * n).also { o -> for (i in 0 until n) at((i.toLong() * rate / REC_RATE).toInt()).toInt().let { v -> o[2 * i] = v.toByte(); o[2 * i + 1] = (v shr 8).toByte() } }, REC_RATE)
    }

    @Test fun itHearsGermanAndEnglishWithoutBeingTold() = runBlocking {
        val de = PhoneEar.hear(say("Guten Morgen, wie geht es dir heute?", Locale.GERMAN)); assertTrue(de, "wie geht es dir heute" in de.lowercase())
        val en = PhoneEar.hear(say("Good morning, how are you today?", Locale.ENGLISH)); assertTrue(en, "how are you today" in en.lowercase())
        assertEquals("silence", "", PhoneEar.hear(pcmToWav(ByteArray(REC_RATE * 2), REC_RATE)))
    }
    @Test fun anEndedProcessIsStartedAgainAndTheLastOneGivesItsMemoryBack() = runBlocking {
        val wav = say("Good morning, how are you today?", Locale.ENGLISH); PhoneEar.hear(wav)
        val first = process()!!.pid; android.os.Process.killProcess(first)
        val heard = async { PhoneEar.hear(wav) }; assertTrue("how are you" in heard.await().lowercase()); assertNotEquals(first, process()!!.pid)
        PhoneEar.hold(false); assertTrue("the process is still there", gone())
    }
}
