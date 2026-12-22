package app.caboose.audio

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAudioTrack
import java.io.File
import java.util.concurrent.atomic.AtomicReference

@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class ListenTest {
    /** A failing AudioTrack in the real player must end playback without escaping its coroutine. */
    @Test fun aFailedAudioTrackEndsPlaybackAndRaisesNothing() = runBlocking {
        val ctx: Application = ApplicationProvider.getApplicationContext()
        val file = File(ctx.cacheDir, "listen_failed_track.wav").apply { writeBytes(AudioStore.wav(ByteArray(4_800), 24_000)) }
        val uncaught = AtomicReference<Throwable?>()
        val old = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { _, e -> uncaught.compareAndSet(null, e) }
        ShadowAudioTrack.enableIllegalStateOnPlay(true)
        try {
            Listen.stop(ctx)
            Listen.play(ctx, file.path, "Title", null)
            withTimeout(5_000) { Listen.join() }
            assertNull("a failed AudioTrack escaped the player: ${uncaught.get()}", uncaught.get())
            assertNull("playback state is cleared", Listen.now.value)
        } finally {
            ShadowAudioTrack.enableIllegalStateOnPlay(false)
            Thread.setDefaultUncaughtExceptionHandler(old)
            Listen.stop(ctx)
            file.delete()
        }
    }
}
