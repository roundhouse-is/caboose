package app.caboose.automation

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import app.caboose.R
import app.caboose.surfaces.Links
import app.caboose.work.Notif

/** The notification's Stop button. */
class ScreenStopReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) { if (intent.action == ScreenNotice.ACTION_STOP) ScreenHub.engine(ctx).stop() }
}

/** The backup stop while a task runs, and the one line a task leaves behind. None of them carries text from another app or the chat. */
object ScreenNotice {
    const val ACTION_STOP = "app.caboose.SCREEN_STOP"
    private const val CHANNEL = "screen_control"
    // A scheduled run posts under 7n+1, so these two are outside its series.
    private const val ID_RUN = 7801
    private const val ID_TELL = 7803

    fun ongoing(ctx: Context) {
        if (!Notif.canPost(ctx)) return
        ctx.getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, "Screen control", NotificationManager.IMPORTANCE_LOW).apply { description = "Shown while Caboose is using another app" })
        val stop = PendingIntent.getBroadcast(ctx, ID_RUN, Intent(ctx, ScreenStopReceiver::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = NotificationCompat.Builder(ctx, CHANNEL).setSmallIcon(R.drawable.ic_stat_caboose).setContentTitle("Caboose is using another app").setGroup(CHANNEL)
            .setContentText("Stop is here and on the screen.").setOngoing(true).setOnlyAlertOnce(true).setContentIntent(Links.app(ctx, ID_RUN + 1)).addAction(0, "Stop", stop).build()
        try { NotificationManagerCompat.from(ctx).notify(ID_RUN, n) } catch (_: SecurityException) { /* notification permission was refused; the overlay still has Stop */ }
    }

    fun clear(ctx: Context) { NotificationManagerCompat.from(ctx).cancel(ID_RUN); Notif.cancel(ctx, ID_TELL) }

    fun tell(ctx: Context, title: String, text: String) = Notif.post(ctx, ID_TELL, title, text, Notif.CH_APPROVAL)
}
