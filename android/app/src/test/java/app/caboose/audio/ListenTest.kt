package app.caboose.audio

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAudioTrack
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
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

    /** A track that waits in [write] until it is let go and then breaks off. */
    private class Track(private val held: CountDownLatch) : Listen.ListenTrack {
        val inWrite = CountDownLatch(1)
        override val bufferFrames = 100
        override val head = 0L
        override var marker = 0
        override fun onMarker(reached: () -> Unit) {}
        override fun start() {}
        override fun pause() {}
        override fun flush() {}
        override fun stop() {}
        override fun release() {}
        override fun speed(s: Float) {}
        override fun write(buf: ByteArray, offset: Int, size: Int): Int { inWrite.countDown(); held.await(20, TimeUnit.SECONDS); return -1 }
    }

    private fun sound(ctx: Application, name: String) = File(ctx.cacheDir, name).apply { writeBytes(AudioStore.wav(ByteArray(4_800), 24_000)) }

    /** What [Listen.trouble] said while [file] played to its end. */
    private suspend fun said(ctx: Application, file: File): List<String> = coroutineScope {
        val said = CopyOnWriteArrayList<String>()
        val ear = launch(Dispatchers.Unconfined) { for (why in Listen.trouble) said += why }
        Listen.play(ctx, file.path, "Title", null)
        withTimeout(5_000) { Listen.join() }
        ear.cancel(); said.toList()
    }

    @Test fun aSoundThatCannotStartSaysSo() = runBlocking {
        val ctx: Application = ApplicationProvider.getApplicationContext()
        val file = sound(ctx, "listen_says_so.wav")
        ShadowAudioTrack.enableIllegalStateOnPlay(true)
        try {
            Listen.stop(ctx)
            assertEquals(listOf("The sound could not be played."), said(ctx, file))
            assertEquals("a sound that is gone", listOf("The sound could not be played."), said(ctx, File(ctx.cacheDir, "listen_gone.m4a")))
        } finally { ShadowAudioTrack.enableIllegalStateOnPlay(false); Listen.stop(ctx); file.delete() }
    }

    /** The old playback ends late, when the same sound plays anew: it says nothing and leaves the new one alone. */
    @Test fun anOldPlaybackThatEndsLateLeavesTheNewOneAlone() = runBlocking {
        val ctx: Application = ApplicationProvider.getApplicationContext()
        val file = sound(ctx, "listen_twice.wav")
        val letGo = List(2) { CountDownLatch(1) }; val tracks = letGo.map { Track(it) }; val next = AtomicInteger()
        val threads = Executors.newFixedThreadPool(2)
        val player = Listen.player; val dispatcher = Listen.dispatcher
        val said = CopyOnWriteArrayList<String>()
        val ear = launch(Dispatchers.Unconfined) { for (why in Listen.trouble) said += why }
        try {
            Listen.stop(ctx)
            Listen.player = object : Listen.ListenPlayer { override fun open(rate: Int) = tracks[next.getAndIncrement()] }
            Listen.dispatcher = threads.asCoroutineDispatcher()
            Listen.play(ctx, file.path, "Title", null); assertTrue(tracks[0].inWrite.await(5, TimeUnit.SECONDS))
            Listen.stop(ctx)
            Listen.play(ctx, file.path, "Title", null); assertTrue(tracks[1].inWrite.await(5, TimeUnit.SECONDS))
            letGo[0].countDown()
            // The new one holds the second thread, so this runs once the old one has left the first.
            threads.submit {}.get(5, TimeUnit.SECONDS)
            assertEquals(file.path, Listen.now.value?.path)
            assertEquals(emptyList<String>(), said.toList())
        } finally {
            Listen.stop(ctx); letGo.forEach { it.countDown() }; withTimeout(5_000) { Listen.join() }
            ear.cancel(); Listen.player = player; Listen.dispatcher = dispatcher; threads.shutdown(); file.delete()
        }
    }
}
