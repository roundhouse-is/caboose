package app.caboose.ui

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.caboose.TestKeyStore
import app.caboose.audio.PcmSink
import app.caboose.audio.Speaker
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class LiveOwnSoundTest {
    /** A spoken yes counts only once the app is silent. A gap in its sound has no loudness, and is not its end. */
    @Test fun theCardsOfLiveKnowASoundThatIsNotOver() = runBlocking {
        TestKeyStore.install()
        val given = CompletableDeferred<() -> Unit>()
        val sink = object : PcmSink {
            override val bufferFrames = 1_024
            override val headFrames = 4_000L
            override fun write(buf: ByteArray, offset: Int, size: Int) = size
            override fun drainAt(frames: Long, onDone: () -> Unit) { given.complete(onDone) }
            override fun start() {}
            override fun stop() {}
            override fun release() {}
        }
        val speaker = Speaker { _, _ -> sink }
        val live = LiveVm(ApplicationProvider.getApplicationContext<Application>(), speaker)
        assertFalse(live.cards.loop())
        val job = launch(Dispatchers.IO) { speaker.play(ByteArray(8_000), 8_000) }
        val done = given.await()
        assertEquals("nothing is heard now", null, speaker.loud)
        assertTrue("and the sound is not over", live.cards.loop())
        done(); job.join()
        assertFalse(live.cards.loop())
    }
}
