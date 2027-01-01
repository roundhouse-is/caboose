package app.caboose.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.media.PlaybackParams
import app.caboose.folders.HealthChats
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.IOException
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
    /** Said when a sound could not start, or broke off. The one screen that listens takes it, and nothing is kept for a screen that opens later. */
    val trouble = Channel<String>()
    const val NOT_PLAYED = "The sound could not be played."

    private val scope = CoroutineScope(SupervisorJob())
    /** Runs making and playing; tests give another one so playback can be joined or driven. */
    @Volatile internal var dispatcher: CoroutineDispatcher = Dispatchers.IO
    /** Builds the track the sound goes to; tests give a fake so no AudioTrack is built. */
    @Volatile internal var player: ListenPlayer = AndroidPlayer
    private val jobs = ConcurrentHashMap<String, Job>()

    // ----- making -----

    /**
     * Starts making [file] from [words] and returns at once. The sound grows in a WAV beside it, see [AudioStore.making], which plays while
     * it is made. An m4a [file] is written from it at the end. [done] hears whether all of it was said, after that.
     */
    fun start(file: File, words: String, maker: SpeechMaker<Pair<ByteArray, Int>>, why: (Throwable) -> String, done: (Boolean) -> Unit = {}): Job {
        val path = file.path
        val wavFile = AudioStore.making(path).also { it.parentFile?.mkdirs(); it.writeBytes(ByteArray(0)) }
        failed.update { it - path }; making.update { it + (path to 0L) }
        return scope.launch(dispatcher) {
            val wav = GrowingWav(wavFile)
            var whole = false
            try { whole = ReadAloud.keep(words, maker, wav) { n -> making.update { if (path in it) it + (path to n) else it } } }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { if (wav.bytes == 0L) failed.update { it + (path to why(e)) } }
            finally {
                // What plays holds the WAV open and reads on from it when it is removed here.
                if (wav.bytes > 0L) withContext(NonCancellable) { AudioStore.seal(path) }
                making.update { it - path }; jobs.remove(path)
            }
            done(whole)
        }.also { jobs[path] = it }
    }

    fun start(file: File, chunks: List<suspend () -> String>, maker: SpeechMaker<Pair<ByteArray, Int>>, numbers: NumberWords? = null, why: (Throwable) -> String, done: (Boolean) -> Unit = {}): Job {
        val path = file.path
        val wavFile = AudioStore.making(path).also { it.parentFile?.mkdirs(); it.writeBytes(ByteArray(0)) }
        failed.update { it - path }; making.update { it + (path to 0L) }
        return scope.launch(dispatcher) {
            val wav = GrowingWav(wavFile)
            var whole = false
            try { whole = ReadAloud.keepChunks(chunks, maker, wav, numbers) { n -> making.update { if (path in it) it + (path to n) else it } } }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { if (wav.bytes == 0L) failed.update { it + (path to why(e)) } }
            finally {
                if (wav.bytes > 0L) withContext(NonCancellable) { AudioStore.seal(path) }
                making.update { it - path }; jobs.remove(path)
            }
            done(whole)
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
    @Volatile private var track: ListenTrack? = null
    private var playing: Job? = null
    private var hush: Job? = null
    private var focus: AudioFocusRequest? = null
    @Volatile private var lost = false
    /** Counts what was started and stopped. A playback whose number is no longer this one is over, and leaves the state to the one after it. */
    @Volatile private var turns = 0

    private val attrs = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()

    /** Plays [path] from [fromMs], or goes on with it when it is the one that plays. */
    @Synchronized fun play(ctx: Context, path: String, title: String, chat: String?, fromMs: Long? = null, speed: Float? = null) {
        val app = ctx.applicationContext
        speed?.let { setSpeed(it) }
        val n = now.value
        if (n != null && n.path == path && playing?.isActive == true) { fromMs?.let { seek(it) }; resume(app); return }
        stopPlayer()
        val turn = turns
        ctl.value = Ctl(seek = fromMs?.let { bytesAt(path, it) })
        now.value = Now(path, title, chat, true, fromMs ?: 0, lengthOf(path), path in making.value)
        if (!askFocus(app)) { now.value = now.value?.copy(playing = false); ctl.value = Ctl(playing = false) }
        ListenService.start(app); hush(app)
        playing = scope.launch(dispatcher) {
            try { loop(path, turn) }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { if (turn == turns) trouble.trySend(NOT_PLAYED) }
            finally { synchronized(this@Listen) { if (turn == turns) { hush?.cancel(); now.value = null; giveUpFocus(app) } } }
        }
    }

    /** Ends what is read from a chat under the lock when the lock shuts, as the chat itself is hidden then. Also while it is paused: the controls stand on the lock screen. */
    @Synchronized private fun hush(app: Context) {
        hush?.cancel()
        val chat = now.value?.chat ?: return; val turn = turns
        hush = scope.launch { HealthChats.awaitShut(app, chat); synchronized(this@Listen) { if (turn == turns) stop(app) } }
    }

    /** Waits for the current playback to finish; tests call it after stopping so none outlive them. */
    internal suspend fun join() { playing?.join() }

    fun resume(ctx: Context) {
        val n = now.value ?: return
        if (n.playing) return
        if (!askFocus(ctx.applicationContext)) return
        ctl.update { Ctl(true, it.seek) }; now.value = n.copy(playing = true)
        runCatching { track?.start() }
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

    fun setSpeed(s: Float) { speed.value = s; runCatching { track?.speed(s) } }

    fun stop(ctx: Context) { synchronized(this) { stopPlayer(); now.value = null }; giveUpFocus(ctx.applicationContext) }

    /** Ends all work on [path]. The player goes first: one that waits for a sound whose making ends would say that it could not be played. */
    fun end(ctx: Context, path: String) { if (now.value?.path == path) stop(ctx); cancel(path) }

    /** Ends playback and any in-flight generation for clips stored under [dir]. */
    fun endUnder(ctx: Context, dir: File) {
        val prefix = runCatching { dir.canonicalPath }.getOrElse { dir.absolutePath }.trimEnd(File.separatorChar) + File.separator
        fun inside(path: String): Boolean {
            val full = runCatching { File(path).canonicalPath }.getOrElse { File(path).absolutePath }
            return full.startsWith(prefix)
        }
        now.value?.path?.takeIf(::inside)?.let { stop(ctx) }
        jobs.keys.filter(::inside).forEach(::cancel)
    }

    @Synchronized private fun stopPlayer() {
        turns++
        hush?.cancel()
        ctl.value = Ctl(playing = false, stop = true)
        runCatching { track?.pause(); track?.flush() }
        playing?.cancel()
    }

    private fun rateOf(path: String) = AudioStore.info(path).first
    private fun lengthOf(path: String) = AudioStore.info(path).second
    private fun bytesAt(path: String, ms: Long): Long { val (r, len) = AudioStore.info(path); return if (r <= 0) 0 else (ms.coerceAtMost(len) * r / 1000 * 2) and 1L.inv() }

    private fun open(path: String): PcmSource? = runCatching { AudioStore.sound(path).let { if (it.path.endsWith(".wav")) WavSource(it) else AacSource(it) } }.getOrNull()

    private suspend fun loop(path: String, turn: Int) {
        // The first part may still be on its way.
        combine(making, ctl) { m, c -> c.stop || path !in m || (m[path] ?: 0) > 0 }.first { it }
        if (ctl.value.stop || turn != turns) return
        // A sound that could not be made has its own words in [failed].
        val src = open(path) ?: if (path in failed.value) return else throw IOException("no sound")
        src.use { play(path, it, turn) }
    }

    /** Sound there is now: what the maker says while it makes, which is written before it says so, else what the source has. */
    private fun ready(path: String, src: PcmSource): Long = making.value[path] ?: src.available()

    private suspend fun play(path: String, src: PcmSource, turn: Int) {
        val rate = src.rate.takeIf { it > 0 } ?: return
        val t = player.open(rate)
        synchronized(this) { if (turn == turns) track = t else { t.release(); return } }
        val drained = MutableStateFlow(0)
        t.onMarker { drained.update { it + 1 } }
        runCatching { if (speed.value != 1f) t.speed(speed.value) }
        var pos = 0L; var base = 0L; var head0 = 0L; var sent = 0L; var marked = -1L; var dry = false
        fun at() = (base + t.head - head0).coerceAtLeast(base) * 1000 / rate
        fun tell(making: Boolean = path in this.making.value) = now.update { n -> if (n?.path == path && turn == turns) n.copy(at = at(), length = GrowingWav.ms(ready(path, src), rate), making = making) else n }
        try {
            run {
                val buf = ByteArray(rate / 10 * 2)
                if (ctl.value.playing) t.start()
                while (true) {
                    val c = ctl.value
                    if (c.stop || turn != turns) return
                    if (c.seek != null) {
                        runCatching { t.pause(); t.flush() }
                        pos = c.seek and 1L.inv(); base = pos / 2; dry = false; head0 = t.head; sent = 0; marked = -1
                        ctl.update { if (it.seek == c.seek) Ctl(it.playing, null, it.stop) else it }
                        if (ctl.value.playing) t.start()
                        tell(); continue
                    }
                    if (!c.playing) {
                        runCatching { t.pause() }; tell()
                        ctl.first { it.playing || it.seek != null || it.stop }
                        if (ctl.value.playing && ctl.value.seek == null) t.start()
                        continue
                    }
                    val end = ready(path, src)
                    if (pos >= end || dry) {
                        if (path in making.value) {
                            tell(true)
                            combine(making, ctl) { m, k -> k !== c || path !in m || (m[path] ?: 0) > pos }.first { it }
                            dry = false; continue
                        }
                        // All of it is written: the track says when the last of it has been heard.
                        if (marked < 0) { marked = head0 + sent; t.marker = marked.toInt().coerceAtLeast(1); tell(false) }
                        val seen = drained.value
                        if (t.head >= marked) break
                        // The bound is the time that a full buffer takes to play, and a second for a track that never says so.
                        val ended = withTimeoutOrNull(t.bufferFrames * 1000L / rate + 1_000L) {
                            combine(drained, ctl) { d, k -> if (d != seen) true else if (k !== c) false else null }.first { it != null }
                        }
                        if (ended != false) break
                        continue
                    }
                    val n = src.read(pos, buf, minOf(buf.size.toLong(), end - pos).toInt() and 1.inv())
                    // An m4a can say that it is a little longer than the sound in it.
                    if (n <= 0) { dry = true; continue }
                    val w = t.write(buf, 0, n)
                    if (w < 0) throw IOException("the track broke off")
                    pos += w; sent += w / 2
                    tell()
                }
            }
        } finally {
            synchronized(this) { if (track === t) track = null }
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

    /** Builds the track that the sound goes to; tests hand [player] a fake so no AudioTrack is built. */
    internal interface ListenPlayer { fun open(rate: Int): ListenTrack }

    internal interface ListenTrack {
        val bufferFrames: Int
        val head: Long
        var marker: Int
        fun onMarker(reached: () -> Unit)
        fun start()
        fun pause()
        fun flush()
        fun stop()
        fun release()
        fun write(buf: ByteArray, offset: Int, size: Int): Int
        fun speed(s: Float)
    }

    private object AndroidPlayer : ListenPlayer { override fun open(rate: Int): ListenTrack = AndroidTrack(rate) }

    private class AndroidTrack(rate: Int) : ListenTrack {
        private val t = AudioTrack.Builder().setAudioAttributes(attrs)
            .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(rate).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            .setBufferSizeInBytes(maxOf(AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT), rate / 4 * 2))
            .setTransferMode(AudioTrack.MODE_STREAM).build()
        override val bufferFrames: Int get() = t.bufferSizeInFrames
        override val head: Long get() = t.playbackHeadPosition.toLong() and 0xffffffffL
        override var marker: Int
            get() = t.notificationMarkerPosition
            set(value) { t.notificationMarkerPosition = value }
        override fun onMarker(reached: () -> Unit) {
            t.setPlaybackPositionUpdateListener(object : AudioTrack.OnPlaybackPositionUpdateListener {
                override fun onMarkerReached(track: AudioTrack) { reached() }
                override fun onPeriodicNotification(track: AudioTrack) {}
            }, android.os.Handler(android.os.Looper.getMainLooper()))
        }
        override fun start() { t.play() }
        override fun pause() { t.pause() }
        override fun flush() { t.flush() }
        override fun stop() { t.stop() }
        override fun release() { t.release() }
        override fun write(buf: ByteArray, offset: Int, size: Int): Int = t.write(buf, offset, size)
        override fun speed(s: Float) { t.playbackParams = PlaybackParams().setSpeed(s).setPitch(1f) }
    }
}
