package app.caboose.surfaces

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import app.caboose.R
import app.caboose.agent.Answer
import app.caboose.work.Notif
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/** Open approvals for background runs, and for chats that are out of sight. A request that nobody answers is not done. */
class ApprovalBook {
    private val open = ConcurrentHashMap<Int, CompletableDeferred<Boolean>>()
    // A notice can outlive the process. Another start for each one keeps its buttons from answering a later question.
    private val next = AtomicInteger(20_000 + java.security.SecureRandom().nextInt(500_000_000))

    fun open(): Pair<Int, CompletableDeferred<Boolean>> {
        val id = next.incrementAndGet()
        return id to CompletableDeferred<Boolean>().also { open[id] = it }
    }

    fun waiting(id: Int) = open.containsKey(id)

    /** True when a run was still waiting on this request. */
    fun resolve(id: Int, allow: Boolean): Boolean = open.remove(id)?.complete(allow) == true

    /** Silence is not a yes, and it is not reported as a no either. */
    suspend fun await(id: Int, d: CompletableDeferred<Boolean>, timeoutMs: Long): Answer {
        val r = try { withTimeoutOrNull(timeoutMs) { d.await() } } finally { open.remove(id) }
        return when (r) { true -> Answer.Yes; false -> Answer.No; null -> Answer.Late }
    }
}

object Approvals {
    const val ACTION_ALLOW = "app.caboose.APPROVE_ONCE"
    const val ACTION_DENY = "app.caboose.APPROVE_NOT_NOW"
    const val EXTRA_ID = "approval"
    const val YES = "Allow once"
    const val TIMEOUT_MS = 5L * 60 * 1000
    val book = ApprovalBook()

    /** What would happen, as the title, since a phone or a watch cuts the rest. Then that it waits, and with which values. */
    fun lines(summary: String): Pair<String, List<String>> = summary.lines().let { it.first() to listOf("Needs your OK") + it.drop(1) }

    /** Heads-up notification with Allow once and Not now. With [openChat] there is no yes, because something has to be picked on the card first, and it leads there. Says whether it was answered, timed out or could not be shown. */
    suspend fun ask(ctx: Context, run: String, summary: String, waitMs: Long = TIMEOUT_MS, yes: String = YES, openChat: PendingIntent? = null, /** Where a tap leads, else to a box with the question. */ tap: PendingIntent? = null, /** Ends the work that asks. */ stop: PendingIntent? = null): Answer {
        val (id, d) = book.open()
        if (!Notif.canPost(ctx) || !NotificationManagerCompat.from(ctx).areNotificationsEnabled()) { book.resolve(id, false); return Answer.Unseen }
        fun act(action: String) = PendingIntent.getBroadcast(ctx, id * 2 + (if (action == ACTION_ALLOW) 0 else 1),
            Intent(ctx, ActionReceiver::class.java).setAction(action).putExtra(EXTRA_ID, id), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val (head, lined) = lines(summary)
        val rest = if (openChat != null) listOf(lined.first(), "Pick the day in the chat.") + lined.drop(1) else lined
        val b = NotificationCompat.Builder(ctx, Notif.CH_APPROVAL).setSmallIcon(R.drawable.ic_stat_caboose)
            .setContentTitle(head).setContentText(rest.filter { it.isNotBlank() }.joinToString(" · ")).setSubText(run)
            .setStyle(NotificationCompat.BigTextStyle().bigText(rest.joinToString("\n")))
            .setPriority(NotificationCompat.PRIORITY_HIGH).setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setContentIntent(openChat ?: tap ?: ApprovalActivity.pending(ctx, id, run, summary, yes))
            // Later than the wait below: Android reports its own timeout through the delete intent, which would count as "Not now".
            .setTimeoutAfter(waitMs + 30_000).setDeleteIntent(act(ACTION_DENY))
            .addAction(0, if (openChat != null) "Open chat" else yes, if (openChat != null) openChat else act(ACTION_ALLOW)).addAction(0, "Not now", act(ACTION_DENY)).apply { if (stop != null) addAction(0, "Stop", stop) }
        val alone = Pile.alone("approval:$id")
        if (!Shade.post(ctx, alone, id, b)) { book.resolve(id, false); return Answer.Unseen }
        // Also when the asker was stopped: a card that answers nothing must not stay.
        return try { book.await(id, d, waitMs) } finally { Shade.cancel(ctx, alone, id) }
    }
}
