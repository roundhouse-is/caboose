package app.caboose.surfaces

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import app.caboose.R
import app.caboose.agent.ToolStep
import app.caboose.net.RhException
import app.caboose.work.Notif
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicInteger

/**
 * Opens another app for a phone tool. Every Android version the app supports (10 and later) may drop an activity started by an app
 * with nothing on the screen, and the app is not told. So then the user gets a notification instead, and the tap opens it.
 */
object PhoneStart {
    /** How the result of a step starts when it still needs the user's tap. Read back by [waiting]. */
    const val WAITS = "Waiting for your tap: "
    private val next = AtomicInteger((System.currentTimeMillis() % 1_000_000).toInt() + 100_000)

    /** Returns [done] when the app was on the screen, else a result that says the action is not done yet. [what] names it, like "set an alarm for 07:30". */
    suspend fun open(ctx: Context, i: Intent, what: String, done: String): String = withContext(Dispatchers.Main) {
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (ProcessLifecycleOwner.get().lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) { ctx.startActivity(i); done }
        else if (notify(ctx, i, what)) pending(what)
        else throw RhException("Not done. Caboose is in the background and may not show notifications, so it could not $what.")
    }

    fun pending(what: String) = "$WAITS$what. It is not done yet. A notification is waiting, and it happens only when the user taps it."

    /** The first line of a [pending] result without the explanation, or null when the step is done or failed. */
    fun waiting(result: String): String? = if (result.startsWith(WAITS)) result.removePrefix(WAITS).substringBefore(". It is not done yet.") else null

    /** What a background run reports: the actions that still need a tap come first, whatever the model wrote. */
    fun report(text: String, steps: List<ToolStep>): String {
        val w = steps.filter { it.status == "done" }.mapNotNull { waiting(it.result) }
        return if (w.isEmpty()) text else "Not done yet. Tap the notification to ${w.joinToString(", and to ")}.\n\n$text".trim()
    }

    /** The same for an answer that is spoken and says that it is done: only what is true. The words of the model stay where something else was really done. */
    fun aloud(text: String, steps: List<ToolStep>): String = report(if (steps.any { it.status == "done" && it.risk != "read" && waiting(it.result) == null }) text else "", steps)

    private fun notify(ctx: Context, i: Intent, what: String): Boolean {
        if (!Notif.canPost(ctx) || !NotificationManagerCompat.from(ctx).areNotificationsEnabled()) return false
        Notif.channels(ctx)
        val id = next.incrementAndGet()
        val tap = PendingIntent.getActivity(ctx, id, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_ONE_SHOT)
        val title = "Tap to $what"
        val b = NotificationCompat.Builder(ctx, Notif.CH_APPROVAL).setSmallIcon(R.drawable.ic_stat_caboose)
            .setContentTitle(title).setContentText("It is not done yet.").setStyle(NotificationCompat.BigTextStyle().setBigContentTitle(title).bigText("It is not done yet."))
            .setPriority(NotificationCompat.PRIORITY_HIGH).setCategory(NotificationCompat.CATEGORY_REMINDER).setContentIntent(tap).setAutoCancel(true)
        return Shade.post(ctx, Pile.alone("start:$id"), id, b)
    }
}
