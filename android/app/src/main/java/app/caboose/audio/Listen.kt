package app.caboose.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.media.PlaybackParams
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.RandomAccessFile
import java.util.concurrent.ConcurrentHashMap

/**
 * Sound that is kept in the chat: making a file part by part while it already plays, and the one player for such files, which goes on
 * in the background through [ListenService]. Only one file plays at a time.
 */
object Listen {
    /** What plays. [at] and [length] are in ms, and [length] grows while the file is still [making]. */
    data class Now(val path: String, val title: String, val chat: String?, val playing: Boolean, val at: Long, val length: Long, val making: Boolean, val jumps: Int = 0)

    val now = MutableStateFlow<Now?>(null)
    /** Files being made, by path, with the bytes of sound so far. A path leaves when its file is done or has failed. */
    val making = MutableStateFlow<Map<String, Long>>(emptyMap())
    /** Files of which nothing could be made, with the words why. */
    val failed = MutableStateFlow<Map<String, String>>(emptyMap())
    val speed = MutableStateFlow(1f)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val jobs = ConcurrentHashMap<String, Job>()

    // ----- making -----

    /** Starts making [file] from [words] and returns at once. [done] hears whether all of it was said, after the end. */
    fun start(file: File, words: String, maker: SpeechMaker<Pair<ByteArray, Int>>, why: (Throwable) -> String, done: (Boolean) -> Unit = {}): Job {
        val path = file.path
        file.parentFile?.mkdirs(); file.writeBytes(ByteArray(0))
        failed.update { it - path }; making.update { it + (path to 0L) }
        return scope.launch {
            val wav = GrowingWav(file)
            try { done(ReadAloud.keep(words, maker, wav) { n -> making.update { if (path in it) it + (path to n) else it } }) }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { if (wav.bytes == 0L) failed.update { it + (path to why(e)) } }
            finally { making.update { it - path }; jobs.remove(path) }
        }.also { jobs[path] = it }
    }

    /** Stops making [path], what is made stays. */
    fun cancel(path: String) { jobs.remove(path)?.cancel() }

    /** Waits until [path] has its first sound, which is null, or has failed, which gives the words why. Bound by [ms]. */
    suspend fun firstSound(path: String, ms: Long): String? = withTimeoutOrNull(ms) {
        combine(making, failed) { m, f -> f[path] ?: if ((m[path] ?: 0L) > 0L || path !in m) "" else null }.first { it != null }
    }.let { if (it == null) ReadAloud.UNREADABLE else it.ifEmpty { null } }

    // ----- playing -----

    private class Ctl(val playing: Boolean = true, val seek: Long? = null, val stop: Boolean = false)
    private val ctl = MutableStateFlow(Ctl())
    @Volatile private var track: AudioTrack? = null
    private var player: Job? = null
    private var focus: AudioFocusRequest? = null
    @Volatile private var lost = false

    private val attrs = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()

    /** Plays [path] from [fromMs], or goes on with it when it is the one that plays. */
    @Synchronized fun play(ctx: Context, path: String, title: String, chat: String?, fromMs: Long? = null) {
        val app = ctx.applicationContext
        val n = now.value
        if (n != null && n.path == path && player?.isActive == true) { fromMs?.let { seek(it) }; resume(app); return }
        stopPlayer()
        ctl.value = Ctl(seek = fromMs?.let { bytesAt(path, it) })
        now.value = Now(path, title, chat, true, fromMs ?: 0, lengthOf(path), path in making.value)
        if (!askFocus(app)) { now.value = now.value?.copy(playing = false); ctl.value = Ctl(playing = false) }
        ListenService.start(app)
        player = scope.launch { try { loop(path) } finally { synchronized(this@Listen) { if (now.value?.path == path && ctl.value.stop.not()) { now.value = null; giveUpFocus(app) } } } }
    }

    fun resume(ctx: Context) {
        val n = now.value ?: return
        if (n.playing) return
        if (!askFocus(ctx.applicationContext)) return
        ctl.update { Ctl(true, it.seek) }; now.value = n.copy(playing = true)
        runCatching { track?.play() }
        ListenService.start(ctx.applicationContext)
    }

    fun pause() {
        val n = now.value ?: return
        ctl.update { Ctl(false, it.seek) }; now.value = n.copy(playing = false)
        // A write that waits for room returns when the track pauses, so the loop sees this at once.
        runCatching { track?.pause() }
    }

    fun toggle(ctx: Context) { if (now.value?.playing == true) pause() else resume(ctx) }

    fun seek(ms: Long) {
        val n = now.value ?: return
        val to = bytesAt(n.path, ms.coerceIn(0, maxOf(n.length, 0)))
        ctl.update { Ctl(it.playing, to) }; now.value = n.copy(at = GrowingWav.ms(to, rateOf(n.path)), jumps = n.jumps + 1)
        runCatching { track?.pause() }
    }

    fun skip(ms: Long) { now.value?.let { seek((it.at + ms).coerceAtLeast(0)) } }

    fun setSpeed(s: Float) { speed.value = s; runCatching { track?.playbackParams = PlaybackParams().setSpeed(s).setPitch(1f) } }

    fun stop(ctx: Context) { synchronized(this) { stopPlayer(); now.value = null }; giveUpFocus(ctx.applicationContext) }

    @Synchronized private fun stopPlayer() {
        ctl.value = Ctl(playing = false, stop = true)
        runCatching { track?.pause(); track?.flush() }
        player?.cancel(); player = null
    }

    private fun rateOf(path: String) = GrowingWav.rate(File(path))
    private fun lengthOf(path: String) = File(path).let { GrowingWav.ms(GrowingWav.sound(it), GrowingWav.rate(it)) }
    private fun bytesAt(path: String, ms: Long): Long { val r = rateOf(path); return if (r <= 0) 0 else (ms * r / 1000 * 2).coerceAtMost(GrowingWav.sound(File(path))) }

    /** Sound in the file now: what the maker says while it makes, which is written before it says so, else what the file has. */
    private fun ready(path: String): Long = making.value[path] ?: GrowingWav.sound(File(path))

    private suspend fun loop(path: String) {
        val file = File(path)
        // The first part may still be on its way.
        combine(making, ctl) { m, c -> c.stop || path !in m || (m[path] ?: 0) > 0 }.first { it }
        if (ctl.value.stop) return
        val rate = GrowingWav.rate(file).takeIf { it > 0 } ?: return
        val t = AudioTrack.Builder().setAudioAttributes(attrs)
            .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(rate).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            .setBufferSizeInBytes(maxOf(AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT), rate / 4 * 2))
            .setTransferMode(AudioTrack.MODE_STREAM).build()
        track = t
        val drained = MutableStateFlow(0)
        t.setPlaybackPositionUpdateListener(object : AudioTrack.OnPlaybackPositionUpdateListener {
            override fun onMarkerReached(track: AudioTrack) { drained.update { it + 1 } }
            override fun onPeriodicNotification(track: AudioTrack) {}
        }, android.os.Handler(android.os.Looper.getMainLooper()))
        runCatching { if (speed.value != 1f) t.playbackParams = PlaybackParams().setSpeed(speed.value).setPitch(1f) }
        var pos = 0L; var base = 0L; var head0 = 0L; var sent = 0L; var marked = -1L
        fun at() = (base + (t.playbackHeadPosition.toLong() and 0xffffffffL) - head0).coerceAtLeast(base) * 1000 / rate
        fun tell(making: Boolean = path in this.making.value) = now.update { n -> if (n?.path == path) n.copy(at = at(), length = GrowingWav.ms(ready(path), rate), making = making) else n }
        try {
            RandomAccessFile(file, "r").use { f ->
                val buf = ByteArray(rate / 10 * 2)
                if (ctl.value.playing) t.play()
                while (true) {
                    val c = ctl.value
                    if (c.stop) return
                    if (c.seek != null) {
                        runCatching { t.pause(); t.flush() }
                        pos = c.seek and 1L.inv(); base = pos / 2; head0 = t.playbackHeadPosition.toLong() and 0xffffffffL; sent = 0; marked = -1
                        ctl.update { if (it.seek == c.seek) Ctl(it.playing, null, it.stop) else it }
                        if (ctl.value.playing) t.play()
                        tell(); continue
                    }
                    if (!c.playing) {
                        runCatching { t.pause() }; tell()
                        ctl.first { it.playing || it.seek != null || it.stop }
                        if (ctl.value.playing && ctl.value.seek == null) t.play()
                        continue
                    }
                    val end = ready(path)
                    if (pos >= end) {
                        if (path in making.value) {
                            tell(true)
                            combine(making, ctl) { m, k -> k !== c || path !in m || (m[path] ?: 0) > pos }.first { it }
                            continue
                        }
                        // All of it is written: the track says when the last of it has been heard.
                        if (marked < 0) { marked = head0 + sent; t.notificationMarkerPosition = marked.toInt().coerceAtLeast(1); tell(false) }
                        val seen = drained.value
                        if ((t.playbackHeadPosition.toLong() and 0xffffffffL) >= marked) break
                        // The bound is the time that a full buffer takes to play, and a second for a track that never says so.
                        val ended = withTimeoutOrNull(t.bufferSizeInFrames * 1000L / rate + 1_000L) {
                            combine(drained, ctl) { d, k -> if (d != seen) true else if (k !== c) false else null }.first { it != null }
                        }
                        if (ended != false) break
                        continue
                    }
                    val n = minOf(buf.size.toLong(), end - pos).toInt() and 1.inv()
                    f.seek(GrowingWav.HEADER + pos); f.readFully(buf, 0, n)
                    val w = t.write(buf, 0, n)
                    if (w < 0) break
                    pos += w; sent += w / 2
                    tell()
                }
            }
        } finally {
            track = null
            runCatching { t.pause(); t.flush(); t.stop() }; t.release()
        }
    }

    // ----- audio focus -----

    private fun askFocus(ctx: Context): Boolean {
        val am = ctx.getSystemService(AudioManager::class.java) ?: return true
        val r = focus ?: AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN).setAudioAttributes(attrs).setWillPauseWhenDucked(false)
            .setOnAudioFocusChangeListener { change ->
                when (change) {
                    AudioManager.AUDIOFOCUS_LOSS -> { lost = false; pause() }
                    AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> if (now.value?.playing == true) { lost = true; pause() }
                    AudioManager.AUDIOFOCUS_GAIN -> if (lost) { lost = false; resume(ctx) }
                }
            }.build().also { focus = it }
        return am.requestAudioFocus(r) != AudioManager.AUDIOFOCUS_REQUEST_FAILED
    }

    private fun giveUpFocus(ctx: Context) { focus?.let { ctx.getSystemService(AudioManager::class.java)?.abandonAudioFocusRequest(it) }; lost = false }
}
