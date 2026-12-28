package app.caboose.audio

import android.media.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.sqrt

const val REC_RATE = 16000

fun pcmToWav(pcm: ByteArray, rate: Int): ByteArray {
    val out = ByteArrayOutputStream(pcm.size + 44)
    val h = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
    h.put("RIFF".toByteArray()).putInt(36 + pcm.size).put("WAVE".toByteArray()).put("fmt ".toByteArray())
        .putInt(16).putShort(1).putShort(1).putInt(rate).putInt(rate * 2).putShort(2).putShort(16)
        .put("data".toByteArray()).putInt(pcm.size)
    out.write(h.array()); out.write(pcm)
    return out.toByteArray()
}

internal fun rms(buf: ByteArray, n: Int): Float {
    var sum = 0.0
    var i = 0
    while (i + 1 < n) {
        val v = (buf[i].toInt() and 0xff) or (buf[i + 1].toInt() shl 8)
        val s = v.toShort().toInt()
        sum += s.toDouble() * s; i += 2
    }
    val cnt = n / 2
    return if (cnt == 0) 0f else (sqrt(sum / cnt) / 32768.0).toFloat()
}

/** Microphone capture. The level is the [rms] of the newest 50 ms, for the bars of Live. */
class Recorder {
    val level = MutableStateFlow(0f)

    /**
     * Records 16 kHz mono PCM and returns a WAV, or null if nothing was said.
     * With [vad] it ends on silence after speech. It ends when [stop] completes or [enough] turns true, with what was said until then, and
     * with nothing when [muted] turns true.
     */
    suspend fun record(vad: Boolean, stop: CompletableDeferred<Unit>? = null, maxSeconds: Int = 60, began: () -> Unit = {}, enough: () -> Boolean = { false }, muted: () -> Boolean = { false }): ByteArray? = withContext(Dispatchers.IO) {
        val pcm = try {
            MicIn.open(REC_RATE, MediaRecorder.AudioSource.VOICE_RECOGNITION, 8192).use { mic ->
                capture({ mic.read(it, 0, it.size) }, { isActive }, muted, vad, { stop?.isCompleted == true || enough() }, maxSeconds, began) { level.value = it }
            }
        } finally {
            level.value = 0f
        }
        if (pcm == null || pcm.size < REC_RATE * 2 / 5) null else pcmToWav(pcm, REC_RATE)
    }
}

/**
 * What sounds at the frame [head]. [parts] are the loudness of the sound given to the player, each by the frame it starts at, and [end] is
 * the frame after the last. Sound may be given long before it is heard. Null when nothing sounds.
 */
internal fun loudAt(parts: Iterable<Pair<Long, Float>>, head: Long, end: Long): Float? {
    if (head >= end) return null
    var now: Float? = null
    for ((at, loud) in parts) { if (at > head) break; now = loud }
    return now
}

/** A 16-bit mono PCM stream whose bytes arrive as the server makes them. [cancel] stops the source behind it from any thread. */
class PcmStream(
    val rate: Int,
    private val source: InputStream,
    val cancel: () -> Unit = {},
    private val closeSource: () -> Unit = { runCatching { source.close() } },
) : Closeable {
    fun read(buf: ByteArray): Int = source.read(buf)
    fun readBytes(): ByteArray = source.readBytes()
    override fun close() {
        runCatching { cancel() }
        runCatching { closeSource() }
    }

    companion object {
        fun of(pcm: ByteArray, rate: Int): PcmStream = PcmStream(rate, ByteArrayInputStream(pcm))
    }
}

/** Minimal sink over [AudioTrack] so streaming playback, buffering and cancellation can be tested on the JVM. */
internal interface PcmSink {
    val bufferFrames: Int
    val headFrames: Long
    fun start()
    fun write(buf: ByteArray, offset: Int, size: Int): Int
    fun drainAt(frames: Long, onDone: () -> Unit)
    fun stop()
    fun release()
}

private class AndroidPcmSink(rate: Int, speed: Float) : PcmSink {
    private val track: AudioTrack = AudioTrack.Builder()
        .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANT).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
        .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(rate).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
        .setBufferSizeInBytes(maxOf(AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT), 16384))
        .setTransferMode(AudioTrack.MODE_STREAM).build()

    init {
        // Some phones refuse a speed they cannot play. Normal speed is better than silence.
        if (speed != 1f) runCatching { track.playbackParams = PlaybackParams().setSpeed(speed).setPitch(1f) }
    }

    override val bufferFrames: Int get() = track.bufferSizeInFrames
    override val headFrames: Long get() = track.playbackHeadPosition.toLong() and 0xffffffffL
    override fun start() { track.play() }
    override fun write(buf: ByteArray, offset: Int, size: Int): Int = track.write(buf, offset, size)
    override fun drainAt(frames: Long, onDone: () -> Unit) {
        track.setPlaybackPositionUpdateListener(object : AudioTrack.OnPlaybackPositionUpdateListener {
            override fun onMarkerReached(t: AudioTrack) { onDone() }
            override fun onPeriodicNotification(t: AudioTrack) {}
        }, android.os.Handler(android.os.Looper.getMainLooper()))
        track.notificationMarkerPosition = maxOf(frames.toInt(), 1)
    }
    override fun stop() { runCatching { track.pause(); track.flush() } }
    override fun release() { runCatching { track.pause(); track.flush(); track.stop() }; track.release() }
}

internal class ActivePlayback(private val stream: PcmStream) {
    val cancelled = AtomicBoolean(false)
    val drained = CompletableDeferred<Unit>()
    private val sinkRef = AtomicReference<PcmSink?>()

    /** Null before the sound starts and once its track is gone. */
    val headFrames: Long? get() = runCatching { sinkRef.get()?.headFrames }.getOrNull()

    fun attach(sink: PcmSink): Boolean {
        sinkRef.set(sink)
        if (cancelled.get()) {
            sink.stop()
            return false
        }
        return true
    }

    fun stop() {
        if (!cancelled.compareAndSet(false, true)) return
        drained.complete(Unit)
        sinkRef.get()?.stop()
        runCatching { stream.cancel() }
    }
}

internal suspend fun playPcmStream(
    stream: PcmStream,
    speed: Float,
    openSink: (rate: Int, speed: Float) -> PcmSink,
    /** The loudness of the next part and the frame after it, before it is written. */
    onPart: (loud: Float, end: Long) -> Unit,
    setActive: (ActivePlayback?) -> Unit,
    onStart: () -> Unit = {},
) = withContext(Dispatchers.IO) {
    val playback = ActivePlayback(stream)
    val done = AtomicBoolean(false)
    setActive(playback)
    val guard = launch(Dispatchers.Default, CoroutineStart.UNDISPATCHED) {
        try { awaitCancellation() } finally { if (!done.get()) playback.stop() }
    }
    var sink: PcmSink? = null
    var totalFrames = 0L
    try {
        // Bounded 50 ms read buffer, capped at 16 KiB.
        val chunk = (stream.rate / 20 * 2).coerceIn(2048, 16384)
        val raw = ByteArray(chunk)
        val out = ByteArray(chunk + 1)
        var hasCarry = false
        var carry: Byte = 0
        while (isActive && !playback.cancelled.get()) {
            val n = try {
                stream.read(raw)
            } catch (e: IOException) {
                if (playback.cancelled.get()) break
                currentCoroutineContext().ensureActive()
                throw e
            }
            if (n < 0) break
            if (n == 0) continue
            if (playback.cancelled.get() || !isActive) break
            var total = 0
            if (hasCarry) { out[0] = carry; total = 1 }
            System.arraycopy(raw, 0, out, total, n)
            total += n
            val even = total and 1.inv()
            hasCarry = (total and 1) != 0
            if (hasCarry) carry = out[even]
            if (even == 0) continue
            if (sink == null) {
                val created = openSink(stream.rate, speed)
                sink = created
                if (!playback.attach(created) || !isActive) break
                onStart()
                created.start()
            }
            onPart(rms(out, even), totalFrames + even / 2)
            var off = 0
            while (off < even && isActive && !playback.cancelled.get()) {
                val wrote = sink.write(out, off, even - off)
                if (wrote <= 0) break
                off += wrote
            }
            if (off > 0) totalFrames += off / 2
        }
        val activeSink = sink
        if (activeSink != null && totalFrames > 0 && isActive && !playback.cancelled.get()) {
            // The track says when its last frame has been played, so the sound is not cut off before it has drained.
            activeSink.drainAt(totalFrames) { playback.drained.complete(Unit) }
            if (activeSink.headFrames < totalFrames) {
                // The bound is the time that a full buffer takes to play, and a second for a track that never says so.
                withTimeoutOrNull(activeSink.bufferFrames * 1000L / stream.rate + 1_000L) { playback.drained.await() }
            }
        }
    } finally {
        done.set(true)
        guard.cancel()
        setActive(null)
        sink?.let { runCatching { it.stop() }; runCatching { it.release() } }
        withContext(NonCancellable + Dispatchers.IO) { runCatching { stream.close() } }
    }
}

/** Plays 16-bit mono PCM. */
class Speaker internal constructor(private val openSink: (rate: Int, speed: Float) -> PcmSink) {
    constructor() : this({ rate, speed -> AndroidPcmSink(rate, speed) })

    private val active = AtomicReference<ActivePlayback?>()
    /** A sound was begun and has not ended, also while it runs dry and waits for its next part. */
    val playing get() = active.get() != null
    private val parts = java.util.concurrent.ConcurrentLinkedDeque<Pair<Long, Float>>()
    @Volatile private var end = 0L
    /** The [rms] of what is heard now, null when nothing is. */
    val loud: Float? get() = active.get()?.headFrames?.let { loudAt(parts, it, end) }

    /** [speed] changes how fast it is, not how high it sounds. */
    suspend fun play(pcm: ByteArray, rate: Int, speed: Float = 1f) = play(PcmStream.of(pcm, rate), speed)

    /** Plays [stream] as chunks arrive. [speed] changes how fast it is, not how high it sounds. */
    suspend fun play(stream: PcmStream, speed: Float = 1f, onStart: () -> Unit = {}) {
        var mine: ActivePlayback? = null
        playPcmStream(
            stream = stream,
            speed = speed,
            openSink = openSink,
            onPart = { loud, to -> parts.addLast(end to loud); end = to },
            setActive = { next ->
                if (next != null) { mine = next; parts.clear(); end = 0; active.set(next) }
                else active.compareAndSet(mine, null)
            },
            onStart = onStart,
        )
    }

    fun stop() { active.get()?.stop() }
}
