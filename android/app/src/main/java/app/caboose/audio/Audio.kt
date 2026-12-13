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

private fun rms(buf: ByteArray, n: Int): Float {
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
     * With [vad] it ends on silence after speech; otherwise it ends when [stop] completes.
     */
    @SuppressLint("MissingPermission")
    suspend fun record(vad: Boolean, stop: CompletableDeferred<Unit>? = null, maxSeconds: Int = 60): ByteArray? = withContext(Dispatchers.IO) {
        val minBuf = AudioRecord.getMinBufferSize(REC_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val rec = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, REC_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(minBuf, 8192))
        if (rec.state != AudioRecord.STATE_INITIALIZED) { rec.release(); throw IllegalStateException("The microphone is not available.") }
        val out = ByteArrayOutputStream()
        val buf = ByteArray(1600) // 50 ms
        var spoke = false
        var quietMs = 0
        var totalMs = 0
        var floor = 0.01f
        var calib = 0
        try {
            rec.startRecording()
            while (isActive) {
                val n = rec.read(buf, 0, buf.size)
                if (n <= 0) continue
                out.write(buf, 0, n)
                val l = rms(buf, n)
                level.value = (l * 14f).coerceIn(0f, 1f)
                totalMs += 50
                if (vad) {
                    if (calib < 6) { floor = maxOf(floor, l); calib++; continue }
                    val thr = maxOf(0.02f, floor * 2.2f)
                    if (l > thr) { spoke = true; quietMs = 0 } else if (spoke) quietMs += 50
                    if (spoke && quietMs >= 1100) break
                    if (!spoke && totalMs > 12000) { return@withContext null }
                } else if (stop?.isCompleted == true) break
                if (totalMs >= maxSeconds * 1000) break
            }
        } finally {
            level.value = 0f
            runCatching { rec.stop() }; rec.release()
        }
        if (vad && !spoke) return@withContext null
        val pcm = out.toByteArray()
        if (pcm.size < REC_RATE * 2 / 5) null else pcmToWav(pcm, REC_RATE)
    }
}

/** Plays 16-bit mono PCM. */
class Speaker {
    val level = MutableStateFlow(0f)
    @Volatile private var track: AudioTrack? = null

    suspend fun play(pcm: ByteArray, rate: Int) = withContext(Dispatchers.IO) {
        val t = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANT).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(rate).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            .setBufferSizeInBytes(maxOf(AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT), 16384))
            .setTransferMode(AudioTrack.MODE_STREAM).build()
        track = t
        try {
            t.play()
            var off = 0
            val chunk = rate / 20 * 2
            while (off < pcm.size && isActive) {
                val n = minOf(chunk, pcm.size - off)
                t.write(pcm, off, n)
                level.value = (rms(pcm.copyOfRange(off, off + n), n) * 10f).coerceIn(0f, 1f)
                off += n
            }
            // let the buffer drain
            val drainMs = 400L
            if (isActive) delay(drainMs)
        } finally {
            level.value = 0f
            runCatching { t.pause(); t.flush(); t.stop() }; t.release(); track = null
        }
    }

    fun stop() { runCatching { track?.pause(); track?.flush() } }
}
