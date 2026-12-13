package app.caboose.surfaces

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import app.caboose.R
import app.caboose.work.Notif
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/** Open approvals for background runs. A request that nobody answers is a no. */
class ApprovalBook {
    private val open = ConcurrentHashMap<Int, CompletableDeferred<Boolean>>()
    private val next = AtomicInteger(20_000)

    fun open(): Pair<Int, CompletableDeferred<Boolean>> {
        val id = next.incrementAndGet()
        return id to CompletableDeferred<Boolean>().also { open[id] = it }
    }

    /** True when a run was still waiting on this request. */
    fun resolve(id: Int, allow: Boolean): Boolean = open.remove(id)?.complete(allow) == true

    suspend fun await(id: Int, d: CompletableDeferred<Boolean>, timeoutMs: Long): Boolean {
        val r = withTimeoutOrNull(timeoutMs) { d.await() } ?: false
        open.remove(id)
        return r
    }
}

object Approvals {
    const val ACTION_ALLOW = "app.caboose.APPROVE_ONCE"
    const val ACTION_DENY = "app.caboose.APPROVE_NOT_NOW"
    const val EXTRA_ID = "approval"
    const val TIMEOUT_MS = 5L * 60 * 1000
    val book = ApprovalBook()

    /** Heads-up notification with Allow once and Not now. Returns the answer, or false when it times out or cannot be shown. */
    suspend fun ask(ctx: Context, run: String, summary: String): Boolean {
        val (id, d) = book.open()
        if (!Notif.canPost(ctx)) { book.resolve(id, false); return false }
        fun act(action: String) = PendingIntent.getBroadcast(ctx, id * 2 + (if (action == ACTION_ALLOW) 0 else 1),
            Intent(ctx, ActionReceiver::class.java).setAction(action).putExtra(EXTRA_ID, id), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = NotificationCompat.Builder(ctx, Notif.CH_APPROVAL).setSmallIcon(R.drawable.ic_stat_caboose)
            .setContentTitle("Caboose needs your OK").setContentText(summary).setSubText(run)
            .setStyle(NotificationCompat.BigTextStyle().bigText(summary))
            .setPriority(NotificationCompat.PRIORITY_HIGH).setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setTimeoutAfter(TIMEOUT_MS).setDeleteIntent(act(ACTION_DENY))
            .addAction(0, "Allow once", act(ACTION_ALLOW)).addAction(0, "Not now", act(ACTION_DENY)).build()
        try { NotificationManagerCompat.from(ctx).notify(id, n) } catch (_: SecurityException) { book.resolve(id, false); return false }
        val ok = book.await(id, d, TIMEOUT_MS)
        NotificationManagerCompat.from(ctx).cancel(id)
        return ok
    }
}
