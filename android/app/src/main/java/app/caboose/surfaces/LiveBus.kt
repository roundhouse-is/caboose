package app.caboose.surfaces

import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import app.caboose.LiveService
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

/** What the microphone does in a Live session. The notification repeats it, so it must be what is so. */
enum class Mic(val line: String) {
    Off("Starting. The microphone is off."),
    Listening("Listening. The microphone is in use."),
    Answering("Answering. The microphone is off."),
    Muted("Muted. The microphone is off."),
    Failed("The microphone stopped. Open Live to try again."),
}

/** Carries the Live notification's buttons to the screen that owns the session, and the state of the microphone back. */
object LiveBus {
    const val ACTION_MUTE = "app.caboose.LIVE_MUTE"
    const val ACTION_END = "app.caboose.LIVE_END"
    const val NOTIF_ID = 77

    val commands = MutableSharedFlow<LiveCmd>(extraBufferCapacity = 4)
    val mic = MutableStateFlow(Mic.Off)
    @Volatile var startedAt = 0L

    fun build(ctx: Context, mic: Mic): android.app.Notification {
        val muted = mic == Mic.Muted
        fun act(action: String, code: Int) = PendingIntent.getService(ctx, code, Intent(ctx, LiveService::class.java).setAction(action), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return NotificationCompat.Builder(ctx, Notif.CH_LIVE).setSmallIcon(R.drawable.ic_stat_caboose)
            .setContentTitle("On air").setGroup(Notif.CH_LIVE).setContentText(mic.line)
            .setUsesChronometer(true).setShowWhen(true).setWhen(startedAt).setOngoing(true).setOnlyAlertOnce(true)
            .setContentIntent(Links.app(ctx, NOTIF_ID))
            .addAction(0, if (muted) "Unmute" else "Mute", act(ACTION_MUTE, 1)).addAction(0, "End", act(ACTION_END, 2)).build()
    }

    /** The service was asked for and has not yet come to the front. Android ends the app when it is stopped before that. */
    private var coming = false
    private var wanted = false
    fun start(ctx: Context) { wanted = true; coming = true; ContextCompat.startForegroundService(ctx, Intent(ctx, LiveService::class.java)) }
    /** A service that is still coming stops itself in [front]. */
    fun stop(ctx: Context) { wanted = false; if (!coming) ctx.stopService(Intent(ctx, LiveService::class.java)) }
    /** The service is in the front. Returns whether Live still goes on. */
    fun front(): Boolean { coming = false; return wanted }

    /** Re-posts the notification when the state of the microphone changes. Cancel the returned job when the service stops. */
    fun watch(service: Service): Job = CoroutineScope(SupervisorJob() + Dispatchers.Main).launch {
        mic.collect { m ->
            runCatching { service.getSystemService(android.app.NotificationManager::class.java).notify(NOTIF_ID, build(service, m)) }
        }
    }
}
