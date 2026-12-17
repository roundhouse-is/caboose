package app.caboose.realtime

import android.content.Context
import android.media.*
import android.os.Build
import app.caboose.audio.MicException
import app.caboose.audio.MicIn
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
 * The phone's audio set up as for a call while a realtime session runs, so that its echo canceller works: most phones take the
 * canceller's reference only from the call path, which is `MODE_IN_COMMUNICATION` with sound of `USAGE_VOICE_COMMUNICATION`. Without a
 * headset the call goes to the loudspeaker, not the earpiece. Opened before the player and the microphone, closed after both: the mode
 * comes first, since the device chosen for a call belongs to the app that set the mode last, and the selection lives until it is cleared.
 * Then the mode the phone had comes back.
 */
class RtCallAudio(ctx: Context) : AutoCloseable {
    private val am = ctx.getSystemService(AudioManager::class.java)
    private val mode = am.mode
    @Suppress("DEPRECATION") private val speaker = am.isSpeakerphoneOn
    private val devices = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>) = route()
        override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>) = route()
    }

    init {
        am.mode = AudioManager.MODE_IN_COMMUNICATION
        route()
        am.registerAudioDeviceCallback(devices, android.os.Handler(android.os.Looper.getMainLooper()))
    }

    /** A headset carries the call, so the answer's sound does not reach the microphone. */
    val headset: Boolean get() =
        if (Build.VERSION.SDK_INT >= 31) am.communicationDevice?.type in HEADSETS
        else am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any { it.type in WIRED }

    /** A headset that can carry a call where there is one, else the loudspeaker. */
    private fun route() {
        if (Build.VERSION.SDK_INT >= 31) {
            val all = am.availableCommunicationDevices
            val pick = HEADSETS.firstNotNullOfOrNull { t -> all.firstOrNull { it.type == t } } ?: all.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
            if (pick != null && am.communicationDevice?.id != pick.id) am.setCommunicationDevice(pick)
        } else {
            @Suppress("DEPRECATION")
            am.isSpeakerphoneOn = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).none { it.type in WIRED }
        }
    }

    override fun close() {
        am.unregisterAudioDeviceCallback(devices)
        @Suppress("DEPRECATION")
        if (Build.VERSION.SDK_INT >= 31) am.clearCommunicationDevice() else am.isSpeakerphoneOn = speaker
        am.mode = mode
    }

    private companion object {
        /** In the order they are chosen for the call. */
        val HEADSETS = listOf(AudioDeviceInfo.TYPE_BLE_HEADSET, AudioDeviceInfo.TYPE_BLUETOOTH_SCO, AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADPHONES)
        val WIRED = setOf(AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_USB_HEADSET)
    }
}

/**
 * The microphone for a realtime session: the voice call source, which phones tune for talking, with the echo canceller where the phone
 * has one, opened after [RtCallAudio] so that the canceller hears the call path. The person's sound is never kept.
 */
class RtMic(private val call: RtCallAudio, private val rate: Int = RtWire.RATE) : RtSource {
    val level = MutableStateFlow(0f)
    override val headset get() = call.headset

    override suspend fun run(part: (ByteArray) -> Unit) {
        val bytes = rate * 2 * RtWire.PART_MS / 1000
        MicIn.open(rate, MediaRecorder.AudioSource.VOICE_COMMUNICATION, bytes * 4, echo = true).use { mic ->
            try {
                while (currentCoroutineContext().isActive) {
                    val buf = ByteArray(bytes); var n = 0
                    while (n < bytes) { val r = mic.read(buf, n, bytes - n); if (r <= 0) throw MicException("The microphone stopped."); n += r }
                    level.value = pcmLevel(buf)
                    part(buf)
                }
            } finally {
                level.value = 0f
            }
        }
    }
}

/**
 * Plays the answers as they come, on one track for the session, as the sound of a call, see [RtCallAudio]. [kept] gets each part as it is played, for the sound that the chat keeps.
 * The track says when it has played all it was given, so nothing waits for a fixed time.
 */
class RtPlayer(private val rate: Int = RtWire.RATE, private val kept: (ByteArray) -> Unit = {}) : RtSink {
    val level = MutableStateFlow(0f)
    private val queue = LinkedBlockingQueue<ByteArray>()
    private val track: AudioTrack = AudioTrack.Builder()
        .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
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
    /** The level of each part of [RtWire.PART_MS] given to the track, by the frame it starts at: what plays at the head now. */
    private val levels = java.util.concurrent.ConcurrentLinkedDeque<Pair<Long, Float>>()
    override val outDb: Float get() {
        val h = head()
        if (h >= written) return -100f
        while (levels.size > 1 && (levels.elementAtOrNull(1)?.first ?: Long.MAX_VALUE) <= h) levels.pollFirst()
        return levels.peekFirst()?.takeIf { it.first <= h }?.second?.plus(gainDb) ?: -100f
    }
    /** The volume of [duck] in dB, 0 at full volume: the guard compares the microphone with what really leaves the loudspeaker. */
    @Volatile private var gainDb = 0f

    override fun duck(on: Boolean) {
        val g = if (on) EchoGuard.DUCK else 1f
        runCatching { track.setVolume(g) }
        gainDb = (20 * kotlin.math.log10(g.toDouble())).toFloat()
    }

    private fun head() = track.playbackHeadPosition.toLong() and 0xffffffffL

    private val writer = Thread {
        while (open) {
            val pcm = try { queue.take() } catch (_: InterruptedException) { break }
            if (pcm.isEmpty()) continue
            val gen = generation
            val part = rate * 2 * RtWire.PART_MS / 1000
            for (at in pcm.indices step part) levels.addLast(written + at / 2 to EchoGuard.db(pcm.copyOfRange(at, minOf(pcm.size, at + part))))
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
        written = 0; markAt = 0; level.value = 0f; levels.clear()
        duck(false)
    }

    fun close() { open = false; queue.clear(); writer.interrupt(); runCatching { track.pause(); track.flush(); track.stop() }; track.release() }
}
