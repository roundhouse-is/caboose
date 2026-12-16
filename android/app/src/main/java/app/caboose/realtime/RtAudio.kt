package app.caboose.realtime

import android.annotation.SuppressLint
import android.content.Context
import android.media.*
import android.media.audiofx.AcousticEchoCanceler
import app.caboose.audio.MicException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.isActive
import java.util.concurrent.LinkedBlockingQueue
import kotlin.math.sqrt

/** Level of 16-bit PCM, 0..1, for the turntable. */
internal fun pcmLevel(b: ByteArray): Float {
    var sum = 0.0; var i = 0
    while (i + 1 < b.size) { val s = ((b[i].toInt() and 0xff) or (b[i + 1].toInt() shl 8)).toShort().toInt(); sum += s.toDouble() * s; i += 2 }
    return if (b.size < 2) 0f else (sqrt(sum / (b.size / 2)) / 32768.0 * 10).toFloat().coerceIn(0f, 1f)
}

/**
 * The microphone for a realtime session: the voice call source, which phones tune for talking, with the echo canceller where the phone
 * has one. The person's sound is never kept.
 */
class RtMic(private val ctx: Context, private val rate: Int = RtWire.RATE) : RtSource {
    val level = MutableStateFlow(0f)
    private val headset get() = (ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager).getDevices(AudioManager.GET_DEVICES_OUTPUTS).any { it.type in HEADSETS }
    override val duplex get() = AcousticEchoCanceler.isAvailable() || headset

    @SuppressLint("MissingPermission")
    override suspend fun run(part: (ByteArray) -> Unit) {
        val bytes = rate * 2 * RtWire.PART_MS / 1000
        val min = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val rec = AudioRecord(MediaRecorder.AudioSource.VOICE_COMMUNICATION, rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, bytes * 4))
        if (rec.state != AudioRecord.STATE_INITIALIZED) { rec.release(); throw MicException("The microphone is not available.") }
        val aec = if (AcousticEchoCanceler.isAvailable()) runCatching { AcousticEchoCanceler.create(rec.audioSessionId)?.apply { enabled = true } }.getOrNull() else null
        try {
            rec.startRecording()
            if (rec.recordingState != AudioRecord.RECORDSTATE_RECORDING) throw MicException("The microphone is in use by another app.")
            while (currentCoroutineContext().isActive) {
                val buf = ByteArray(bytes); var n = 0
                while (n < bytes) { val r = rec.read(buf, n, bytes - n); if (r <= 0) throw MicException("The microphone stopped."); n += r }
                level.value = pcmLevel(buf)
                part(buf)
            }
        } finally {
            level.value = 0f
            aec?.release(); runCatching { rec.stop() }; rec.release()
        }
    }

    private companion object {
        val HEADSETS = setOf(AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLUETOOTH_SCO, AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_BLE_HEADSET)
    }
}

/**
 * Plays the answers as they come, on one track for the session. [kept] gets each part as it is played, for the sound that the chat keeps.
 * The track says when it has played all it was given, so nothing waits for a fixed time.
 */
class RtPlayer(private val rate: Int = RtWire.RATE, private val kept: (ByteArray) -> Unit = {}) : RtSink {
    val level = MutableStateFlow(0f)
    private val queue = LinkedBlockingQueue<ByteArray>()
    private val track: AudioTrack = AudioTrack.Builder()
        .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANT).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
        .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(rate).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
        .setBufferSizeInBytes(maxOf(AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT), rate / 5 * 2))
        .setTransferMode(AudioTrack.MODE_STREAM).build()
    /** Frames written since the last flush, and the head position of the last [mark]. */
    @Volatile private var written = 0L
    @Volatile private var markAt = 0L
    @Volatile private var generation = 0
    @Volatile private var open = true
    override var drained: () -> Unit = {}
    override val playing get() = queue.isNotEmpty() || head() < written

    private fun head() = track.playbackHeadPosition.toLong() and 0xffffffffL

    private val writer = Thread {
        while (open) {
            val pcm = try { queue.take() } catch (_: InterruptedException) { break }
            if (pcm.isEmpty()) continue
            val gen = generation
            track.write(pcm, 0, pcm.size)
            if (gen != generation) continue
            written += pcm.size / 2
            level.value = pcmLevel(pcm)
            kept(pcm)
            if (queue.isEmpty()) track.notificationMarkerPosition = written.toInt().coerceAtLeast(1)
        }
    }.apply { name = "rt-player"; isDaemon = true }

    init {
        track.setPlaybackPositionUpdateListener(object : AudioTrack.OnPlaybackPositionUpdateListener {
            override fun onMarkerReached(t: AudioTrack) { if (queue.isEmpty() && head() >= written) { level.value = 0f; drained() } }
            override fun onPeriodicNotification(t: AudioTrack) {}
        }, android.os.Handler(android.os.Looper.getMainLooper()))
        track.play(); writer.start()
    }

    override fun play(pcm: ByteArray) { queue.put(pcm) }

    override fun mark() { markAt = head() }

    override fun playedMs(): Long = ((head() - markAt).coerceAtLeast(0)) * 1000 / rate

    override fun stop() {
        generation++; queue.clear()
        runCatching { track.pause(); track.flush(); track.play() }
        written = 0; markAt = 0; level.value = 0f
    }

    fun close() { open = false; queue.clear(); writer.interrupt(); runCatching { track.pause(); track.flush(); track.stop() }; track.release() }
}
