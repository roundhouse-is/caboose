package app.caboose.speech

import android.app.ActivityManager
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.SharedPreferences
import android.content.res.Configuration
import android.net.ConnectivityManager
import android.os.Build
import androidx.work.*
import app.caboose.net.Http
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Where the hearing of the phone stands. [note] says why it stopped or cannot be, [done] is what was loaded, in bytes, [complete] that all its files are here. */
data class EarState(val at: At, val done: Long = 0, val note: String = "", val complete: Boolean = false) {
    enum class At { Unfit, None, Waiting, Loading, Checking, Ready, Broken }
    val can get() = when (at) { At.Unfit -> EarCan.No; At.Ready -> EarCan.Hear; else -> EarCan.Load }
}

/**
 * The hearing of the phone: its download, and the words of a recording. The model runs in a process of its own ([EarService]), so one
 * that hangs or runs out of memory does not take the app along, and ending it gives all of its memory back.
 */
object PhoneEar {
    private val now = MutableStateFlow(EarState(EarState.At.Unfit))
    val state: StateFlow<EarState> = now
    val ready get() = now.value.at == EarState.At.Ready
    val can get() = now.value.can
    /** Whether Parakeet fits this phone at all. Where it does not, the system recognizer may listen instead. */
    val fits get() = now.value.at != EarState.At.Unfit

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val turn = Mutex()
    private lateinit var ctx: Context
    private var disk: SharedPreferences? = null
    private lateinit var files: EarFiles
    private var link: EarLink? = null
    private var closing: Job? = null
    /** Live is on and the next words may come at any time. */
    @Volatile private var held = false
    /** The model for listening takes memory, so it is let go when nothing was heard for this long. */
    private const val IDLE_MS = 60_000L
    private const val WORK = "phone_ear"
    /** Set from the tap until it is there: whether mobile data may be used. */
    private const val WANTED = "mobile"
    /** Set once the model has started on this phone, so files that never started are not taken as ready after a restart. */
    private const val PROVED = "ready"
    internal const val FAILED = "This phone could not listen. Delete the download and download it again."
    private var config = -1

    fun dir(c: Context) = File(c.noBackupFilesDir, "ear")

    @Synchronized fun attach(c: Context) {
        val first = disk == null
        if (!first && config == EarBuild.version) return
        ctx = c.applicationContext
        config = EarBuild.version
        files = EarFiles(dir(ctx), EarBuild.base(EarModel.BASE), EarBuild.model(EarModel.files), Http.client) { ctx.noBackupFilesDir.usableSpace }
        if (first) {
            disk = ctx.getSharedPreferences("phone_ear", Context.MODE_PRIVATE)
            ctx.registerComponentCallbacks(object : ComponentCallbacks2 {
                override fun onConfigurationChanged(c: Configuration) {}
                @Deprecated("Deprecated in Java") override fun onLowMemory() = spare()
                override fun onTrimMemory(level: Int) {
                    // The screen being gone is no shortage, and Live goes on without it.
                    @Suppress("DEPRECATION")
                    if (level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND || level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW || level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL) spare()
                }
            })
        }
        refresh()
    }

    /** Reads whether Parakeet fits again, also after a debug launch flag changed what this build pretends to have. */
    fun refresh() {
        if (disk == null) return
        val am = ctx.getSystemService(ActivityManager::class.java)
        val why = EarBuild.why(EarFit.why(Build.SUPPORTED_ABIS.toList(), ActivityManager.MemoryInfo().also(am::getMemoryInfo).totalMem, am.isLowRamDevice))
        now.value = when {
            why != null -> EarState(EarState.At.Unfit, note = why)
            disk!!.contains(WANTED) -> EarState(EarState.At.Waiting, files.have(), complete = files.here())
            files.here() && disk!!.getBoolean(PROVED, false) -> EarState(EarState.At.Ready, files.bytes, complete = true)
            files.here() -> EarState(EarState.At.Broken, files.bytes, FAILED, complete = true)
            else -> EarState(EarState.At.None, files.have())
        }
    }

    // ---- download ----

    fun metered(): Boolean = ctx.getSystemService(ConnectivityManager::class.java).isActiveNetworkMetered

    /** Only after a tap on a button that states the size. It goes on when the app is left, and where it stopped when the network goes. */
    fun load(mobile: Boolean) {
        disk?.edit()?.putBoolean(WANTED, mobile)?.apply()
        now.value = EarState(EarState.At.Waiting, files.have(), complete = files.here())
        WorkManager.getInstance(ctx).enqueueUniqueWork(WORK, ExistingWorkPolicy.REPLACE, OneTimeWorkRequestBuilder<EarWorker>()
            .setConstraints(Constraints(requiredNetworkType = if (mobile) NetworkType.CONNECTED else NetworkType.UNMETERED))
            .setBackoffCriteria(BackoffPolicy.LINEAR, WorkRequest.MIN_BACKOFF_MILLIS, TimeUnit.MILLISECONDS).build())
    }

    /** Ends the download and keeps what is there for another time. */
    fun stop() { settle(EarState.At.None); WorkManager.getInstance(ctx).cancelUniqueWork(WORK) }

    fun delete() {
        stop()
        scope.launch { turn.withLock { close(); files.delete(); disk?.edit()?.remove(PROVED)?.apply(); now.value = EarState(EarState.At.None) } }
    }

    private fun settle(at: EarState.At, note: String = "") { disk?.edit()?.remove(WANTED)?.apply(); now.value = EarState(at, files.have(), note, complete = files.here()) }
    private val wanted get() = disk?.contains(WANTED) == true

    /** True when it ended, for good or not. False asks for another try. */
    internal suspend fun fetch(): Boolean {
        if (!wanted) return true
        try {
            now.value = EarState(EarState.At.Loading, files.have())
            files.load { if (wanted) now.value = EarState(EarState.At.Loading, it) }
            now.value = EarState(EarState.At.Checking, files.bytes, complete = files.here())
            // It counts once the model has started on this phone.
            if (EarBuild.active) { if (EarBuild.startFails) throw EarFault(FAILED) }
            else turn.withLock { open() }
            rest()
            disk?.edit()?.putBoolean(PROVED, true)?.apply()
            settle(EarState.At.Ready)
        } catch (e: CancellationException) {
            if (wanted) now.value = EarState(EarState.At.Waiting, files.have())
            throw e
        } catch (e: EarFault) { settle(EarState.At.Broken, e.message.orEmpty())
        } catch (e: IOException) { if (wanted) now.value = EarState(EarState.At.Waiting, files.have()); return false }
        return true
    }

    // ---- hearing ----

    /** Starts the model while the person still speaks, so that the words come soon after. */
    fun warm() { if (ready && !EarBuild.active) scope.launch { turn.withLock { runCatching { open() } }; rest() } }

    /** From the start of Live to its end. The memory is given back with the end. */
    fun hold(on: Boolean) { held = on; if (on) warm() else if (disk != null && !EarBuild.active) scope.launch { turn.withLock { if (!held) close() } } }

    /** The words of a WAV recording made by the app. Blank when nothing was said. */
    suspend fun hear(wav: ByteArray): String {
        if (EarBuild.active) {
            if (EarBuild.startFails) throw EarFault(FAILED)
            return EarBuild.heard()
        }
        return try {
            turn.withLock {
                withContext(Dispatchers.IO) {
                    val pcm = wav.copyOfRange(WAV_HEAD.coerceAtMost(wav.size), wav.size)
                    // Android may have ended the process since the last time. Once is bad luck, twice is not.
                    try { open().hear(pcm) } catch (e: EarGone) { close(); try { open().hear(pcm) } catch (e: EarGone) { close(); throw EarFault(GONE) } }
                }
            }
        } catch (e: EarSlow) { throw EarFault(SLOW) } finally { rest() }
    }

    private const val WAV_HEAD = 44
    private const val SLOW = "This phone took too long to make out the words. Say it again."
    private const val GONE = "This phone has too little free memory to listen now. Close other apps and say it again."

    /** Only with [turn]. */
    private suspend fun open(): EarLink {
        closing?.cancel()
        link?.takeIf { it.alive }?.let { return it }
        close()
        val l = EarLink(ctx); link = l
        try { l.start(dir(ctx)) } catch (e: EarGone) { close(); throw EarFault(GONE) } catch (e: EarSlow) { close(); throw EarFault(SLOW) } catch (e: Exception) { close(); throw e }
        return l
    }

    /** Only with [turn]. */
    private fun close() { link?.end(); link = null }

    private fun rest() {
        closing?.cancel()
        closing = scope.launch { delay(IDLE_MS); if (!held) turn.withLock { if (!held) close() } }
    }

    /** Memory is short. Not in the middle of a sentence, and the next one starts it again. */
    private fun spare() { if (turn.tryLock()) try { close() } finally { turn.unlock() } }
}

class EarWorker(c: Context, p: WorkerParameters) : CoroutineWorker(c, p) {
    override suspend fun doWork(): Result = if (PhoneEar.fetch()) Result.success() else Result.retry()
}
