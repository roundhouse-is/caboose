package app.caboose.speech

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.util.Locale
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Needs a device with a speech engine that has a voice without network. */
@RunWith(AndroidJUnit4::class)
class PhoneVoiceTest {
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext

    @Before fun look() { PhoneVoice.attach(ctx); runBlocking { PhoneVoice.look().join() }; assumeTrue(PhoneVoice.ready) }

    private fun seconds(text: String, l: Locale?) = runBlocking { PhoneVoice.speech(text, l, emptyMap()) }.let { (pcm, rate) -> pcm.size / 2f / rate }

    @Test fun aSentenceBecomesSound() {
        val l = Locale(PhoneVoice.voices.value.first().language)
        val short = seconds("One.", l); val long = seconds("One, two, three, four, five, six, seven, eight, nine, ten.", l)
        assertTrue("$short s and $long s", short in 0.1f..5f && long > short)
        assertTrue("the sound is not kept", ctx.cacheDir.resolve("phone_voice").listFiles().orEmpty().isEmpty())
    }
    @Test fun aLanguageWithoutAVoiceIsNotReadInAnother() {
        val missing = Locale.getISOLanguages().first { l -> PhoneVoice.voices.value.none { it.language == l } }
        assertTrue(runCatching { seconds("One.", Locale(missing)) }.exceptionOrNull() is PhoneSilent)
    }
    @Test fun eachLanguageHasOneUsualVoice() = PhoneVoice.voices.value.groupBy { it.language }.forEach { (l, v) -> assertTrue(l, v.count { it.usual } <= 1) }
}
