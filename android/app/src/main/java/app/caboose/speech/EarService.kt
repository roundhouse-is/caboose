package app.caboose.speech

import android.app.ActivityManager
import android.app.Application
import android.app.Service
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.*
import android.system.OsConstants
import com.k2fsa.sherpa.onnx.*
import java.io.File
import java.io.IOException
import java.nio.ByteOrder
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withTimeoutOrNull

/** The process of the model has ended. */
internal class EarGone : IOException()
/** It did not answer in time and was ended. */
internal class EarSlow : IOException()

private const val LOAD = 1
private const val HEAR = 2
private const val DIR = "dir"
private const val SOUND = "sound"
private const val SIZE = "size"
private const val TEXT = "text"
private const val FAULT = "fault"

/**
 * The speech model in a process of its own, which the app can end while the model is busy. The sound comes in shared memory and is
 * never written to a file.
 */
class EarService : Service() {
    private val worker = HandlerThread("ear").apply { start() }
    private val work by lazy { Handler(worker.looper) }
    private var model: OfflineRecognizer? = null

    private val orders = Messenger(Handler(Looper.getMainLooper()) { m ->
        val order = Message.obtain(m)
        work.post { answer(order) }
        true
    })
    override fun onBind(intent: Intent?): IBinder = orders.binder
    /** Nobody needs it any more. Only the end of the process gives the memory of the model back. */
    override fun onDestroy() { Process.killProcess(Process.myPid()) }

    private fun answer(m: Message) {
        val said = Bundle()
        try { if (m.what == LOAD) load(File(m.data.getString(DIR)!!)) else said.putString(TEXT, hear(m.data)) }
        catch (e: Throwable) { said.putString(FAULT, e.javaClass.simpleName) }
        runCatching { m.replyTo.send(Message.obtain().apply { data = said }) }
    }

    private fun load(dir: File) {
        if (model != null) return
        fun at(name: String) = File(dir, name).path
        val parts = OfflineTransducerModelConfig().apply { encoder = at(EarModel.ENCODER); decoder = at(EarModel.DECODER); joiner = at(EarModel.JOINER) }
        val m = OfflineModelConfig().apply { transducer = parts; tokens = at(EarModel.TOKENS); modelType = "nemo_transducer"; numThreads = Runtime.getRuntime().availableProcessors().coerceIn(1, 4); debug = false }
        model = OfflineRecognizer(null, OfflineRecognizerConfig().apply { modelConfig = m })
    }

    private fun hear(d: Bundle): String {
        d.classLoader = SharedMemory::class.java.classLoader
        @Suppress("DEPRECATION") val shared = d.getParcelable<SharedMemory>(SOUND)!!
        val pcm = ShortArray(d.getInt(SIZE) / 2)
        shared.use { s -> val b = s.mapReadOnly(); try { b.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(pcm) } finally { SharedMemory.unmap(b) } }
        val r = model ?: error("not loaded")
        return EarCut.parts(pcm).map { p ->
            // Half a second of silence behind it, so that the last word is not left open.
            val x = FloatArray(p.count() + RATE / 2); for (i in p) x[i - p.first] = pcm[i] / 32768f
            val s = r.createStream()
            try { s.acceptWaveform(x, RATE); r.decode(s); r.getResult(s).text.trim() } finally { s.release() }
        }.filter { it.isNotEmpty() }.joinToString(" ").let(EarWords::said)
    }

    companion object {
        private const val RATE = 16_000
        const val PROCESS = ":ear"
        /** The rest of the app has nothing to start in this process. */
        fun isHere() = Application.getProcessName().endsWith(PROCESS)
    }
}

/** The way to one process of [EarService]. Once that has ended, another one is made. */
internal class EarLink(private val ctx: Context) : ServiceConnection {
    private val there = CompletableDeferred<Messenger>()
    private val gone = CompletableDeferred<Unit>()
    private var bound = false
    val alive get() = !gone.isCompleted

    override fun onServiceConnected(n: ComponentName?, b: IBinder) { there.complete(Messenger(b)) }
    // Android would start it again by itself, without the model.
    override fun onServiceDisconnected(n: ComponentName?) = drop()
    override fun onBindingDied(n: ComponentName?) = drop()
    override fun onNullBinding(n: ComponentName?) = drop()

    @Synchronized private fun drop() { gone.complete(Unit); if (bound) { bound = false; runCatching { ctx.unbindService(this) } } }

    /** Ends the process from here, because one that hangs may not take an order either. */
    fun end() {
        if (alive) ctx.getSystemService(ActivityManager::class.java).runningAppProcesses.orEmpty().filter { it.processName.endsWith(EarService.PROCESS) }.forEach { Process.killProcess(it.pid) }
        drop()
    }

    suspend fun start(dir: File) {
        synchronized(this) { bound = true }
        if (!ctx.bindService(Intent(ctx, EarService::class.java), this, Context.BIND_AUTO_CREATE or Context.BIND_IMPORTANT)) { drop(); throw EarGone() }
        ask(LOAD, EarLimits.LOAD_MS) { putString(DIR, dir.path) }
    }

    suspend fun hear(pcm: ByteArray): String {
        if (pcm.size < 2) return ""
        return SharedMemory.create(SOUND, pcm.size).use { shared ->
            val b = shared.mapReadWrite(); try { b.put(pcm) } finally { SharedMemory.unmap(b) }
            shared.setProtect(OsConstants.PROT_READ)
            ask(HEAR, EarLimits.hear(pcm.size)) { putParcelable(SOUND, shared); putInt(SIZE, pcm.size) }.getString(TEXT).orEmpty()
        }
    }

    private suspend fun ask(what: Int, limit: Long, fill: Bundle.() -> Unit): Bundle {
        val reply = CompletableDeferred<Bundle>()
        val back = Messenger(Handler(Looper.getMainLooper()) { m -> reply.complete(Bundle(m.data)); true })
        val said = withTimeoutOrNull(limit) {
            val to = select<Messenger> { there.onAwait { it }; gone.onAwait { throw EarGone() } }
            try { to.send(Message.obtain(null, what).apply { replyTo = back; data = Bundle().apply(fill) }) } catch (e: RemoteException) { drop(); throw EarGone() }
            select<Bundle> { reply.onAwait { it }; gone.onAwait { throw EarGone() } }
        } ?: run { end(); throw EarSlow() }
        if (said.containsKey(FAULT)) { end(); throw EarFault("This phone could not listen. Delete the download in Settings, under Voice, and load it again.") }
        return said
    }
}
