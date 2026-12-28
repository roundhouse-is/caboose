package app.caboose.audio

import app.caboose.MockWebServer
import app.caboose.asks.AskedCard
import app.caboose.asks.AskingCard
import app.caboose.asks.LiveAsk
import app.caboose.asks.Reply
import app.caboose.data.ModelServer
import app.caboose.net.Rh
import app.caboose.net.RhException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.mockwebserver.MockResponse
import okio.Buffer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

class SpeakerStreamTest {
    private class FakeSink(override val bufferFrames: Int = 8192) : PcmSink {
        val firstWrite = CompletableDeferred<Unit>()
        val writes = mutableListOf<ByteArray>()
        val stopped = AtomicBoolean(false)
        val released = AtomicBoolean(false)
        private val out = ByteArrayOutputStream()
        @Volatile private var writtenFrames = 0L

        override val headFrames: Long get() = writtenFrames

        override fun start() {}

        override fun write(buf: ByteArray, offset: Int, size: Int): Int {
            val copy = buf.copyOfRange(offset, offset + size)
            synchronized(this) {
                writes += copy
                out.write(copy)
                writtenFrames += size / 2
            }
            firstWrite.complete(Unit)
            return size
        }

        override fun drainAt(frames: Long, onDone: () -> Unit) {
            onDone()
        }

        override fun stop() { stopped.set(true) }
        override fun release() { released.set(true) }

        fun bytes(): ByteArray = synchronized(this) { out.toByteArray() }
    }

    private fun pcmBytes(size: Int, seed: Int = 1): ByteArray = ByteArray(size) { ((it + seed) and 0xff).toByte() }

    private fun slowResponse(chunk1: ByteArray, chunk2: ByteArray, delaySeconds: Long = 10): MockResponse {
        val body = Buffer().write(chunk1).write(chunk2)
        return MockResponse()
            .setHeader("Content-Type", "audio/pcm")
            .setHeader("x-roundhouse-sample-rate", "24000")
            .setChunkedBody(body, chunk1.size)
            .throttleBody(chunk1.size.toLong(), delaySeconds, TimeUnit.SECONDS)
    }

    @Test fun playbackStartsBeforeSlowBodyEnds() = MockWebServer().use { srv ->
        srv.start()
        val chunk1 = pcmBytes(2400, 1)
        val chunk2 = pcmBytes(2400, 7)
        srv.enqueue(slowResponse(chunk1, chunk2, delaySeconds = 10))
        val sink = FakeSink()
        val speaker = Speaker { _, _ -> sink }
        val rh = Rh(ModelServer("s1", srv.url("/").toString().trimEnd('/')))
        runBlocking {
            val playJob = launch(Dispatchers.Default) {
                val stream = rh.speechStream("Hello there.", "tts", "alba")
                speaker.play(stream, 1f)
            }
            try {
                val started = withTimeoutOrNull(3_000L) { sink.firstWrite.await() }
                assertNotNull("Expected playback to start before slow body finished", started)
                val got = sink.bytes()
                assertTrue("Expected even prefix before body ended, got ${got.size} bytes", got.isNotEmpty() && got.size % 2 == 0 && got.size <= chunk1.size)
                assertArrayEquals(chunk1.copyOf(got.size), got)
            } finally {
                playJob.cancel()
                withTimeoutOrNull(3_000L) { playJob.join() }
            }
        }
    }

    /** What a spoken yes may count for: never while the app's own sound is not over, also in a gap where nothing comes out of it. */
    @Test fun aYesCountsOnlyOnceTheAppsOwnSoundIsOver() = runBlocking {
        val sound = java.io.PipedOutputStream(); val source = java.io.PipedInputStream(sound, 1 shl 16)
        val sink = FakeSink(); val speaker = Speaker { _, _ -> sink }
        val did = mutableListOf<Int>(); val again = mutableListOf<String>(); var time = 0L
        val here = CoroutineScope(Dispatchers.Unconfined)
        val asks = LiveAsk(here, { again += it; true }, { _, _, _ -> Reply.YES }, {}, { speaker.playing }, { time })
        asks.ask(object : AskingCard {
            override val id = "a"
            override fun asked() = AskedCard("a", 0, "Dentist. Shall I add it?", "Shall I add it?", "the dentist")
            override suspend fun change(words: String): AskedCard? = null
            override fun allow(version: Int): Boolean { did += version; return true }
            override fun deny() {}
        })
        fun yes(since: Long) { time = since; asks.began(); asks.heard("Yes.", since) }
        val play = launch(Dispatchers.Default) { try { speaker.play(PcmStream(24_000, source), 1f) } finally { asks.sounded() } }
        // Closed also when a check fails, or the player would wait for its next part for ever.
        sound.use {
            sound.write(pcmBytes(2400)); sound.flush(); sink.firstWrite.await()
            yes(1_000); assertEquals("while it sounds", emptyList<Int>(), did)
            // Two silent parts, and then nothing more for a while: the sound is not over. With the second one written, the first is dealt with.
            repeat(2) { sound.write(ByteArray(2400)) }; sound.flush(); withTimeout(5_000) { while (sink.bytes().size < 7200) yield() }
            yes(2_000); assertEquals("in a gap of it", emptyList<Int>(), did)
            time = 3_000; sound.close(); play.join()
            yes(2_900); assertEquals("begun before its end", emptyList<Int>(), did)
            yes(3_300); assertEquals("after it", listOf(0), did)
        }
    }

    @Test fun stopCancelsSlowStreamPromptly() = MockWebServer().use { srv ->
        srv.start()
        val chunk1 = pcmBytes(2400, 3)
        val chunk2 = pcmBytes(2400, 9)
        srv.enqueue(slowResponse(chunk1, chunk2, delaySeconds = 10))
        val sink = FakeSink()
        val speaker = Speaker { _, _ -> sink }
        val rh = Rh(ModelServer("s1", srv.url("/").toString().trimEnd('/')))
        runBlocking {
            val playJob = launch(Dispatchers.Default) {
                val stream = rh.speechStream("Hello there.", "tts", "alba")
                speaker.play(stream, 1f)
            }
            try {
                val started = withTimeoutOrNull(3_000L) { sink.firstWrite.await() }
                assertNotNull("Expected playback to start before stopping", started)
                speaker.stop()
                val finished = withTimeoutOrNull(3_000L) { playJob.join() }
                assertNotNull("Expected Stop to end slow stream playback promptly", finished)
                assertTrue(sink.stopped.get())
                assertTrue(sink.released.get())
            } finally {
                playJob.cancel()
                withTimeoutOrNull(3_000L) { playJob.join() }
            }
        }
    }

    @Test fun coroutineCancelCancelsSlowStreamPromptly() = MockWebServer().use { srv ->
        srv.start()
        val chunk1 = pcmBytes(2400, 5)
        val chunk2 = pcmBytes(2400, 11)
        srv.enqueue(slowResponse(chunk1, chunk2, delaySeconds = 10))
        val sink = FakeSink()
        val speaker = Speaker { _, _ -> sink }
        val rh = Rh(ModelServer("s1", srv.url("/").toString().trimEnd('/')))
        runBlocking {
            val playJob = launch(Dispatchers.Default) {
                val stream = rh.speechStream("Hello there.", "tts", "alba")
                speaker.play(stream, 1f)
            }
            try {
                val started = withTimeoutOrNull(3_000L) { sink.firstWrite.await() }
                assertNotNull("Expected playback to start before cancelling", started)
                playJob.cancel()
                val finished = withTimeoutOrNull(3_000L) { playJob.join() }
                assertNotNull("Expected cancel to end slow stream playback promptly", finished)
                assertTrue(sink.stopped.get())
                assertTrue(sink.released.get())
            } finally {
                playJob.cancel()
                withTimeoutOrNull(3_000L) { playJob.join() }
            }
        }
    }

    @Test fun oddSizedChunksStayFrameAligned() = runBlocking {
        val parts = listOf(pcmBytes(3, 1), pcmBytes(5, 4), pcmBytes(1, 9), pcmBytes(7, 10))
        val expected = parts.fold(ByteArrayOutputStream()) { acc, b -> acc.write(b); acc }.toByteArray()
        var index = 0
        val source = object : InputStream() {
            override fun read(): Int = -1
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (index >= parts.size) return -1
                val part = parts[index++]
                val n = minOf(len, part.size)
                System.arraycopy(part, 0, b, off, n)
                return n
            }
        }
        val sink = FakeSink()
        Speaker { _, _ -> sink }.play(PcmStream(24000, source), 1f)
        assertTrue(sink.writes.all { it.size % 2 == 0 })
        assertArrayEquals(expected, sink.bytes())
    }

    @Test fun largeStreamUsesBoundedWritesAndDropsTrailingOddByte() = runBlocking {
        val totalEven = 256 * 1024
        var remaining = totalEven + 1
        val source = object : InputStream() {
            override fun read(): Int = -1
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (remaining <= 0) return -1
                val n = minOf(len, remaining, 32 * 1024)
                for (i in 0 until n) b[off + i] = (i and 0xff).toByte()
                remaining -= n
                return n
            }
        }
        val sink = FakeSink()
        Speaker { _, _ -> sink }.play(PcmStream(24000, source), 1f)
        assertEquals(totalEven, sink.bytes().size)
        assertTrue(sink.writes.all { it.size % 2 == 0 && it.size <= 16384 })
    }

    @Test fun httpErrorFailsWithoutOpeningSink() = MockWebServer().use { srv ->
        srv.start()
        srv.enqueue(MockResponse().setResponseCode(400).setBody("""{"error":{"message":"no voice"}}"""))
        val opened = AtomicInteger(0)
        val speaker = Speaker { _, _ -> opened.incrementAndGet(); FakeSink() }
        val rh = Rh(ModelServer("s1", srv.url("/").toString().trimEnd('/')))
        runBlocking {
            val err = runCatching {
                val stream = rh.speechStream("Hi.", "tts", "bad")
                speaker.play(stream, 1f)
            }.exceptionOrNull()
            assertTrue("Expected RhException, got $err", err is RhException)
            assertEquals(400, (err as RhException).code)
            assertEquals(0, opened.get())
        }
    }

    /** A second of sound may lie in the player before it is heard: the bars of Live show what is heard. */
    @Test fun theLoudnessIsThatOfTheSoundAtTheHead() = runBlocking {
        val given = CompletableDeferred<() -> Unit>()
        val sink = object : PcmSink by FakeSink() {
            @Volatile var head = 0L
            override val headFrames get() = head
            override fun drainAt(frames: Long, onDone: () -> Unit) { given.complete(onDone) }
        }
        fun tone(v: Int) = ByteArray(16_000) { if (it % 2 == 0) (v and 0xff).toByte() else (v shr 8).toByte() }
        val speaker = Speaker { _, _ -> sink }
        assertEquals(null, speaker.loud)
        val job = launch(Dispatchers.IO) { speaker.play(tone(16_384) + tone(328), 8_000) }
        // It is given in parts of 1024 frames.
        val done = given.await()
        assertEquals(0.5f, speaker.loud!!, 0.001f)
        sink.head = 7_100; assertEquals(0.5f, speaker.loud!!, 0.001f)
        sink.head = 8_300; assertEquals(0.01f, speaker.loud!!, 0.001f)
        sink.head = 16_000; assertEquals(null, speaker.loud)
        done(); job.join()
        assertEquals(null, speaker.loud)
    }
}
