package app.caboose.mem

import android.content.Context
import androidx.work.*
import app.caboose.data.AppDb
import app.caboose.data.Prefs
import app.caboose.data.Settings
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import java.util.concurrent.TimeUnit

/** Starts thread sync in the background. No turn waits for it, and with the switch off nothing is queued. */
object MemSync {
    private const val WORK = "mem-sync"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun on(s: Settings) = MemHub.active(s) && s.memSync

    /** Called when the user turns Mem or the sync switch on. Chats from before are not sent unless they go on. */
    fun startFromNow(ctx: Context) = MemSyncStore.get(ctx).update { it.copy(since = System.currentTimeMillis(), error = "") }

    private data class Cfg(val on: Boolean, val url: String, val key: String) { override fun toString() = "Cfg(on=$on)" }

    @OptIn(ExperimentalCoroutinesApi::class)
    fun watch(ctx: Context) {
        val app = ctx.applicationContext
        scope.launch {
            var first = true
            Prefs.get(app).flow.map { Cfg(on(it), it.memUrl, it.memKey) }.distinctUntilChanged().collectLatest { c ->
                val changed = !first; first = false
                if (!c.on) { WorkManager.getInstance(app).cancelUniqueWork(WORK); return@collectLatest }
                if (changed) schedule(app, ExistingWorkPolicy.REPLACE)
                combine(AppDb.get(app).dao().lastMessageId(), MemSyncStore.get(app).flow) { _, _ -> }.collect { schedule(app, ExistingWorkPolicy.KEEP) }
            }
        }
    }

    /** Tries again now, for instance after a check that went well. */
    fun kick(ctx: Context) { val app = ctx.applicationContext; scope.launch { if (on(Prefs.get(app).value)) schedule(app, ExistingWorkPolicy.REPLACE) } }

    suspend fun schedule(ctx: Context, policy: ExistingWorkPolicy) {
        val wait = MemSyncPlan.nextDelay(AppDb.get(ctx).dao().chatHeads(), MemSyncStore.get(ctx).value, System.currentTimeMillis()) ?: return
        WorkManager.getInstance(ctx).enqueueUniqueWork(WORK, policy, OneTimeWorkRequestBuilder<MemSyncWorker>()
            .setInitialDelay(wait, TimeUnit.MILLISECONDS).setBackoffCriteria(BackoffPolicy.LINEAR, 15, TimeUnit.MINUTES)
            .setConstraints(Constraints(requiredNetworkType = NetworkType.CONNECTED)).build())
    }
}

class MemSyncWorker(private val ctx: Context, p: WorkerParameters) : CoroutineWorker(ctx, p) {
    override suspend fun doWork(): Result {
        val prefs = Prefs.get(ctx); val s = prefs.value
        if (!MemSync.on(s)) return Result.success()
        val dao = AppDb.get(ctx).dao()
        val source = object : ChatSource {
            override suspend fun heads() = dao.chatHeads()
            override suspend fun title(chat: String) = dao.conversation(chat)?.title
            override suspend fun messages(chat: String) = dao.messagesOnce(chat)
        }
        val client = MemHub.client(s)
        // Asked once for each run, and only if a chat is in a space or goes to one.
        var list: SpaceList? = null
        suspend fun gone(space: String): Boolean {
            val l = list ?: run { MemHub.settled(s); MemHub.spaces.value }.also { list = it }
            return l is SpaceList.Known && l.find(space) == null
        }
        if (s.memSpace.isNotEmpty()) gone(s.memSpace)
        val usable = MemSyncPass(source, MemSyncStore.get(ctx), s.memUrl, client::importThread, { prefs.value.let { MemSync.on(it) && it.memUrl == s.memUrl } },
            space = { prefs.value.memSpace }, gone = ::gone).run()
        if (!usable) return Result.retry()
        MemSync.schedule(ctx, ExistingWorkPolicy.APPEND_OR_REPLACE)
        return Result.success()
    }
}
