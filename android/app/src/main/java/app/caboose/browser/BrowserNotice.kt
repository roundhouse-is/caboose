package app.caboose.browser

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import app.caboose.MainActivity
import app.caboose.R
import app.caboose.surfaces.ActionReceiver
import app.caboose.work.Notif

/** The Stop that stays in reach while the agent browses and the panel is not on screen, and the call for the user's turn. Neither carries page text. */
object BrowserNotice {
    const val ACTION_STOP = "app.caboose.BROWSER_STOP"
    private const val CHANNEL = "browser"
    // A scheduled run posts under 7n+1, so these two are outside its series.
    private const val ID_RUN = 7805
    private const val ID_TELL = 7807

    fun ongoing(ctx: Context) {
        if (!Notif.canPost(ctx)) return
        ctx.getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, "Browser", NotificationManager.IMPORTANCE_LOW).apply { description = "Shown while Caboose uses its browser and the page is not on screen" })
        val stop = PendingIntent.getBroadcast(ctx, ID_RUN, Intent(ctx, ActionReceiver::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val open = PendingIntent.getActivity(ctx, ID_RUN, Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = NotificationCompat.Builder(ctx, CHANNEL).setSmallIcon(R.drawable.ic_stat_caboose).setContentTitle("Caboose is browsing")
            .setContentText("Stop is here and in the chat.").setContentIntent(open).setOngoing(true).setOnlyAlertOnce(true).addAction(0, "Stop", stop).build()
        try { NotificationManagerCompat.from(ctx).notify(ID_RUN, n) } catch (_: SecurityException) { /* notification permission was refused; the chat still has Stop */ }
    }

    fun clear(ctx: Context) = NotificationManagerCompat.from(ctx).cancel(ID_RUN)
    fun tell(ctx: Context, t: YourTurn) = Notif.post(ctx, ID_TELL, "Caboose needs you", t.copy("page", "tap Continue"), Notif.CH_APPROVAL)
    fun told(ctx: Context) = NotificationManagerCompat.from(ctx).cancel(ID_TELL)
}
