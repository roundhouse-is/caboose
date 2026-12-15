package app.caboose.audio

import android.annotation.SuppressLint
import android.media.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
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

/** Microphone capture. Level is 0..1 for the UI. */
class Recorder {
    val level = MutableStateFlow(0f)

    /**
     * Records 16 kHz mono PCM and returns a WAV, or null if nothing was said.
     * With [vad] it ends on silence after speech; otherwise it ends when [stop] completes. It ends at once when [muted] turns true.
     */
    @SuppressLint("MissingPermission")
    suspend fun record(vad: Boolean, stop: CompletableDeferred<Unit>? = null, maxSeconds: Int = 60, muted: () -> Boolean = { false }): ByteArray? = withContext(Dispatchers.IO) {
        val minBuf = AudioRecord.getMinBufferSize(REC_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val rec = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, REC_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(minBuf, 8192))
        if (rec.state != AudioRecord.STATE_INITIALIZED) { rec.release(); throw MicException("The microphone is not available.") }
        val pcm = try {
            rec.startRecording()
            if (rec.recordingState != AudioRecord.RECORDSTATE_RECORDING) throw MicException("The microphone is in use by another app.")
            capture({ rec.read(it, 0, it.size) }, { isActive }, muted, vad, { stop?.isCompleted == true }, maxSeconds) { level.value = it }
        } finally {
            level.value = 0f
            runCatching { rec.stop() }; rec.release()
        }
        if (pcm == null || pcm.size < REC_RATE * 2 / 5) null else pcmToWav(pcm, REC_RATE)
    }
}

/** Plays 16-bit mono PCM. */
class Speaker {
    val level = MutableStateFlow(0f)
    @Volatile private var track: AudioTrack? = null

    /** [speed] changes how fast it is, not how high it sounds. */
    suspend fun play(pcm: ByteArray, rate: Int, speed: Float = 1f) = withContext(Dispatchers.IO) {
        val t = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANT).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(rate).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            .setBufferSizeInBytes(maxOf(AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT), 16384))
            .setTransferMode(AudioTrack.MODE_STREAM).build()
        track = t
        try {
            // Some phones refuse a speed they cannot play. Normal speed is better than silence.
            if (speed != 1f) runCatching { t.playbackParams = android.media.PlaybackParams().setSpeed(speed).setPitch(1f) }
            // The track says when its last frame has been played, so the sound is not cut off before it has drained.
            val drained = CompletableDeferred<Unit>()
            t.setPlaybackPositionUpdateListener(object : AudioTrack.OnPlaybackPositionUpdateListener {
                override fun onMarkerReached(track: AudioTrack) { drained.complete(Unit) }
                override fun onPeriodicNotification(track: AudioTrack) {}
            }, android.os.Handler(android.os.Looper.getMainLooper()))
            t.notificationMarkerPosition = maxOf(pcm.size / 2, 1)
            t.play()
            var off = 0
            val chunk = rate / 20 * 2
            while (off < pcm.size && isActive) {
                val n = minOf(chunk, pcm.size - off)
                t.write(pcm, off, n)
                level.value = (rms(pcm.copyOfRange(off, off + n), n) * 10f).coerceIn(0f, 1f)
                off += n
            }
            // The bound is the time that a full buffer takes to play, and a second for a track that never says so.
            if (isActive) withTimeoutOrNull(t.bufferSizeInFrames * 1000L / rate + 1_000L) { drained.await() }
        } finally {
            level.value = 0f
            runCatching { t.pause(); t.flush(); t.stop() }; t.release(); track = null
        }
    }

    fun stop() { runCatching { track?.pause(); track?.flush() } }
}
