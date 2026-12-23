package app.caboose.browser

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import app.caboose.R
import app.caboose.agent.Answer
import app.caboose.agent.Parts
import app.caboose.surfaces.ActionReceiver
import app.caboose.surfaces.Links
import app.caboose.surfaces.Pile
import app.caboose.surfaces.Place
import app.caboose.surfaces.Shade
import app.caboose.work.Notif
import kotlinx.coroutines.delay

/** The Stop that stays in reach while tasks browse out of sight, and the call for the user's turn. Neither carries page text. */
object BrowserNotice {
    const val ACTION_STOP = "app.caboose.BROWSER_STOP"
    private const val TASKS = "tasks"
    private const val CHANNEL = "browser"
    // A scheduled run posts under 7n+1, so these two are outside its series.
    private const val ID_RUN = 7805
    private const val ID_TELL = 7807

    /** Leads to the chat of [t] and its page. */
    fun open(ctx: Context, t: BrowserTask): PendingIntent = Links.pending(ctx, ID_TELL, Links.of(Place.Page(t.id, if (t.temporary) "" else t.chat)))

    internal fun title(modes: List<Mode>) = if (modes.size == 1) "Caboose is browsing" else "${modes.size} browser tasks"
    internal fun text(modes: List<Mode>): String {
        val queued = modes.count { it == Mode.Queued }
        return if (modes.size == 1) { if (queued > 0) "It waits its turn." else "You can do something else." }
            else listOfNotNull((modes.size - queued).takeIf { it > 0 }?.let { "$it at work" }, if (queued > 0) "$queued wait${if (queued == 1) "s" else ""}" else null).joinToString(", ")
    }

    /** For a notice that is about something else. */
    internal fun line(modes: List<Mode>) = "Browser: " + (if (modes.size == 1) (if (modes[0] == Mode.Queued) "1 waits" else "1 at work") else text(modes))

    /** It names the tasks it was made for, so a late tap never stops one that came after. */
    private fun stopping(ctx: Context, code: Int, l: List<BrowserTask>) = PendingIntent.getBroadcast(ctx, code, Intent(ctx, ActionReceiver::class.java).setAction(ACTION_STOP).setData(if (code == ID_RUN) null else Uri.parse("browser:${l.first().id}"))
        .putExtra(TASKS, l.map { it.id }.toTypedArray()), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    /** Ends [t] alone. */
    fun stopOne(ctx: Context, t: BrowserTask): PendingIntent = stopping(ctx, ID_TELL, listOf(t))

    fun ongoing(ctx: Context, l: List<Pair<BrowserTask, Mode>>) {
        if (!Notif.canPost(ctx)) return
        ctx.getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, "Browser", NotificationManager.IMPORTANCE_LOW).apply { description = "Shown while Caboose uses its browser and the page is not on screen" })
        val modes = l.map { it.second }
        val n = NotificationCompat.Builder(ctx, CHANNEL).setSmallIcon(R.drawable.ic_stat_caboose).setContentTitle(title(modes)).setGroup(CHANNEL).setContentText(text(modes))
            .setContentIntent(l.singleOrNull()?.let { open(ctx, it.first) } ?: Links.app(ctx, ID_RUN)).setOngoing(true).setOnlyAlertOnce(true).addAction(0, if (l.size == 1) "Stop" else "Stop all", stopping(ctx, ID_RUN, l.map { it.first })).build()
        try { NotificationManagerCompat.from(ctx).notify(ID_RUN, n) } catch (_: SecurityException) { /* notification permission was refused; the chat still has Stop */ }
    }

    /** Stop all also ends the parts of a job that have no page yet. */
    fun stop(i: Intent) { val l = i.getStringArrayExtra(TASKS).orEmpty().mapNotNull(Browser::find); l.forEach { it.stop() }; if (l.size > 1) l.forEach { t -> t.lane?.let { Parts.stopJob(it.key) } } }
    fun clear(ctx: Context) = NotificationManagerCompat.from(ctx).cancel(ID_RUN)

    /** Says that it is the user's turn, and takes that back when it is no longer waited for. Without a [name] it says no more than that. */
    internal suspend fun tell(ctx: Context, t: BrowserTask, name: String?, ui: BrowserUi, waitMs: Long) {
        val b = if (name == null) called("Caboose needs you", "Open the chat to go on.")
            else called(ui.turn?.let { "${it.title.substringAfter(": ").lowercase().replaceFirstChar(Char::uppercase)}: ${ui.host}" } ?: "Caboose waits for the page", ui.doing()).setSubText(name)
        hold(ctx, t, b, waitMs)
    }

    /** The question of a temporary chat, or of one under the lock: that there is one, not what it is. */
    internal suspend fun quiet(ctx: Context, t: BrowserTask, waitMs: Long): Answer = if (hold(ctx, t, called("Caboose needs your OK", "Open the chat to answer."), waitMs)) Answer.Late else Answer.Unseen

    private fun called(title: String, text: String) = { ctx: Context -> NotificationCompat.Builder(ctx, Notif.CH_APPROVAL).setSmallIcon(R.drawable.ic_stat_caboose).setContentTitle(title).setContentText(text)
        .setStyle(NotificationCompat.BigTextStyle().bigText(text)).setPriority(NotificationCompat.PRIORITY_HIGH).setCategory(NotificationCompat.CATEGORY_REMINDER) }
    private fun ((Context) -> NotificationCompat.Builder).setSubText(s: String) = { c: Context -> this(c).setSubText(s) }

    /** One for each task, so none takes the place of another. False when it could not be shown. */
    private suspend fun hold(ctx: Context, t: BrowserTask, b: (Context) -> NotificationCompat.Builder, waitMs: Long): Boolean {
        val alone = Pile.alone("browser:${t.id}")
        val shown = Shade.post(ctx, alone, ID_TELL, b(ctx).setContentIntent(open(ctx, t)).addAction(0, "Stop", stopOne(ctx, t)), tag = t.id)
        try { delay(waitMs) } finally { Shade.cancel(ctx, alone, ID_TELL, t.id) }
        return shown
    }
}
