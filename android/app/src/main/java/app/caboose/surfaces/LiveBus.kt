package app.caboose.surfaces

import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import app.caboose.LiveService
import app.caboose.MainActivity
import app.caboose.R
import app.caboose.work.Notif
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

enum class LiveCmd { Mute, End }

/** Carries the Live notification's buttons to the screen that owns the session, and the mute state back. */
object LiveBus {
    const val ACTION_MUTE = "app.caboose.LIVE_MUTE"
    const val ACTION_END = "app.caboose.LIVE_END"
    const val NOTIF_ID = 77

    val commands = MutableSharedFlow<LiveCmd>(extraBufferCapacity = 4)
    val muted = MutableStateFlow(false)
    @Volatile var startedAt = 0L

    fun build(ctx: Context, muted: Boolean): android.app.Notification {
        fun act(action: String, code: Int) = PendingIntent.getService(ctx, code, Intent(ctx, LiveService::class.java).setAction(action), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val open = PendingIntent.getActivity(ctx, 0, Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(ctx, Notif.CH_LIVE).setSmallIcon(R.drawable.ic_stat_caboose)
            .setContentTitle("On air").setContentText(if (muted) "Muted. The microphone is not being heard." else "Listening. The microphone is in use.")
            .setUsesChronometer(true).setShowWhen(true).setWhen(startedAt).setOngoing(true).setOnlyAlertOnce(true)
            .setContentIntent(open)
            .addAction(0, if (muted) "Unmute" else "Mute", act(ACTION_MUTE, 1)).addAction(0, "End", act(ACTION_END, 2)).build()
    }

    /** Re-posts the notification when the mute state changes. Cancel the returned job when the service stops. */
    fun watch(service: Service): Job = CoroutineScope(SupervisorJob() + Dispatchers.Main).launch {
        muted.collect { m ->
            runCatching { service.getSystemService(android.app.NotificationManager::class.java).notify(NOTIF_ID, build(service, m)) }
        }
    }
}
