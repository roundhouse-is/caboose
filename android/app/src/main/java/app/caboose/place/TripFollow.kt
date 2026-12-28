package app.caboose.place

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import app.caboose.MainActivity
import app.caboose.R
import app.caboose.agent.ToolEnv
import app.caboose.net.RhException
import app.caboose.work.Notif
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first

/** How often the follow looks whether its time is over or the position has been missing for a while. */
private const val QUIET_LOOK_MS = 30_000L

/** The booking that a follow is for, by its folder and [app.caboose.folders.Ahead.One.key]. */
data class Booking(val folder: Long, val key: String)

/** One followed trip. [until] is in the clock that counts while the phone sleeps. */
data class Trip(val to: Target, val near: Double, val until: Long, val booking: Booking? = null) {
    /** The way to a booking: a locked phone does not say where, and a position every few minutes is enough. */
    val quiet get() = booking != null
    /** A notification has room for the station, not for its whole address. */
    val short get() = to.name.substringBefore(',')
}

/** Watches the way to one place while the user is under way. Positions are compared here and go nowhere, and nothing of it is stored. */
object TripFollow {
    const val MAX_MS = 2 * 3_600_000L
    const val NEAR_M = 300.0
    /** How often the position is looked at on the way to a booking. At 300 m around it, nobody is there for long before it is said. */
    internal const val SLOW_MS = 120_000L
    /** A position worse than this would call out too early or not at all. */
    private const val SHARP_M = 200f
    /** Ends what the model reads once it is on: a model took this for the tracking of a friend's flight. The iPhone app has the same words. */
    internal const val OWN = "It watches only where the user is, not a flight, a train or another person: never say that one of those is tracked."
    val trip = MutableStateFlow<Trip?>(null)
    /** Answered by the service: whether Android let it start. */
    @Volatile internal var started: CompletableDeferred<Boolean>? = null

    /** Null when this position says nothing, else how far is left. */
    fun left(t: Trip, f: Fix): Double? = if (f.within > SHARP_M || f.ageMs > 30_000) null else PlaceText.distance(f.spot, t.to.spot)
    fun close(t: Trip, left: Double) = left <= t.near

    suspend fun start(to: Target, near: Double, at: Fix?, env: ToolEnv): String {
        val n = near.coerceIn(50.0, 20_000.0)
        val t = Trip(to, n, SystemClock.elapsedRealtime() + MAX_MS)
        val left = at?.let { left(t, it) }
        if (left != null && close(t, left)) return "Not started: the user is already ${PlaceText.length(left)} from ${to.name}."
        val d = CompletableDeferred<Boolean>(); started = d
        trip.value = t
        val ok = runCatching { ContextCompat.startForegroundService(env.ctx, Intent(env.ctx, TripService::class.java)) }.isSuccess && withTimeoutOrNull(5_000) { d.await() } == true
        if (!ok) { trip.value = null; throw RhException("Not started. Android allows it only while Caboose is on the screen.") }
        env.acted()
        return "Following the user's own way to ${to.name}" + (left?.let { ", ${PlaceText.length(it)} from here in a straight line" } ?: "") +
            ". A notification shows the distance and tells the user within ${PlaceText.length(n)}. It ends there, when they tap Stop, or after ${MAX_MS / 3_600_000} hours. $OWN"
    }

    /**
     * Follows the way to [booking] after a tap on **Directions**, from the screen. It ends there, after [ms] or two hours, or when the booking
     * does, see [app.caboose.folders.LeaveDesk.followed]. It marks nothing as done.
     */
    suspend fun booked(ctx: Context, to: Target, booking: Booking, ms: Long) {
        if (trip.value != null || ms <= 0) return
        val d = CompletableDeferred<Boolean>(); started = d
        trip.value = Trip(to, NEAR_M, SystemClock.elapsedRealtime() + minOf(ms, MAX_MS), booking)
        // The maps app opens over Caboose next, and from behind it Android would not let this start.
        if (runCatching { ContextCompat.startForegroundService(ctx, Intent(ctx, TripService::class.java)) }.isFailure || withTimeoutOrNull(2_000) { d.await() } != true) trip.value = null
    }

    /** The notice names [to] another way from now on. */
    fun rename(t: Trip, to: String) { if (t.to.name != to) trip.compareAndSet(t, t.copy(to = t.to.copy(name = to))) }
    /** The booking that "You are close to" stands for in the shade and what the notice says, or null. */
    fun arrived(ctx: Context): Pair<Booking, String>? = ctx.getSystemService(NotificationManager::class.java).activeNotifications.orEmpty().firstOrNull { it.tag == null && it.id == TripService.ID_END }?.notification?.extras
        ?.let { e -> e.getLong(FOLDER, 0).takeIf { it != 0L }?.let { Booking(it, e.getString(KEY).orEmpty()) to e.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty() } }
    fun clear(ctx: Context) = NotificationManagerCompat.from(ctx).cancel(TripService.ID_END)
    internal const val FOLDER = "app.caboose.trip.folder"
    internal const val KEY = "app.caboose.trip.key"

    fun stop(ctx: Context): Boolean { val on = trip.value != null; trip.value = null; ctx.stopService(Intent(ctx, TripService::class.java)); return on }
}

/** In the foreground so that the position keeps coming with the screen off. Started from the screen only, and never by itself. */
// Lint in the full flavor reports a missing type although the merged manifest has one (location).
@SuppressLint("ForegroundServiceType")
class TripService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var job: Job? = null
    /** What the notice says now. */
    private var words = ""

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val t = TripFollow.trip.value; words = if (t?.quiet == true) "Caboose looks every few minutes where you are, until you are there." else "Looking for your position."
        if (intent?.action == ACTION_STOP || t == null) { TripFollow.trip.value = null; stopSelf(); return START_NOT_STICKY }
        val ok = runCatching { startForeground(ID, ongoing(t, words), ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION) }.isSuccess
        TripFollow.started?.complete(ok)
        if (!ok) { stopSelf(); return START_NOT_STICKY }
        job?.cancel(); job = scope.launch { follow(t) }
        return START_NOT_STICKY
    }

    private suspend fun follow(t: Trip) {
        var seen = SystemClock.elapsedRealtime()
        var left: Double? = null
        var sharp = 0L
        val named = scope.launch { TripFollow.trip.collect { if (it != null && it.to != t.to) show(it, words) } }
        val quiet = scope.launch {
            while (true) {
                delay(QUIET_LOOK_MS)
                // Also the way out when no position comes at all.
                if (SystemClock.elapsedRealtime() >= t.until) break
                if (SystemClock.elapsedRealtime() - seen > (if (t.quiet) 5 * TripFollow.SLOW_MS / 2 else 60_000)) show(t, "No position right now." + left?.let { " Last: ${PlaceText.length(it)} to go." }.orEmpty())
            }
            // Nobody asked for the way to a booking to be watched, so nobody is told that it is not any more.
            if (t.quiet) { TripFollow.trip.value = null; stopSelf() } else end(t, "Stopped following the trip", "Two hours are over." + left?.let { " ${PlaceText.length(it)} to ${t.short} were left." }.orEmpty())
        }
        try {
            (if (t.quiet) Position.slow(this, TripFollow.SLOW_MS) else Position.updates(this, precise = true, everyMs = 5_000)).first { l ->
                val f = Position.fix(l)
                val d = TripFollow.left(t, f) ?: run {
                    // Away from a town the rough one never says that somebody is there. Close by, one sharp look now and then does.
                    if (!t.quiet || PlaceText.distance(f.spot, t.to.spot) > f.within + t.near || SystemClock.elapsedRealtime() - sharp < TripFollow.SLOW_MS) return@first false
                    sharp = SystemClock.elapsedRealtime(); Position.now(this, true)?.let { TripFollow.left(t, it) } ?: return@first false
                }
                seen = SystemClock.elapsedRealtime(); left = d
                val done = TripFollow.close(t, d)
                if (!done) show(t, "${PlaceText.length(d)} to go in a straight line.")
                done
            }
        } finally { quiet.cancel(); named.cancel() }
        val last = TripFollow.trip.value ?: t
        end(last, "You are close to ${last.short}", "${PlaceText.length(left ?: t.near)} in a straight line.", near = true)
    }

    /** The last word of a trip, which stays until it is read. */
    @SuppressLint("MissingPermission")
    private fun end(t: Trip, title: String, text: String, near: Boolean = false) {
        if (Notif.canPost(this)) runCatching { NotificationManagerCompat.from(this).notify(ID_END, base(if (near) CH_NEAR else CH_TRIP, title, text, if (t.quiet) (if (near) "You are there" else title) else "").setAutoCancel(true).setPriority(NotificationCompat.PRIORITY_HIGH).addExtras(android.os.Bundle().apply { putLong(TripFollow.FOLDER, t.booking?.folder ?: 0); putString(TripFollow.KEY, t.booking?.key) }).build()) }
        TripFollow.trip.value = null
        stopSelf()
    }

    @SuppressLint("MissingPermission")
    private fun show(t: Trip, text: String) { words = text; if (Notif.canPost(this)) NotificationManagerCompat.from(this).notify(ID, ongoing(TripFollow.trip.value ?: t, text)) }

    private fun ongoing(t: Trip, text: String) = base(CH_TRIP, "On the way to ${t.short}", text, if (t.quiet) "On the way" else "").setOngoing(true).setOnlyAlertOnce(true)
        .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
        .addAction(0, "Stop", PendingIntent.getService(this, ID, Intent(this, TripService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)).build()

    /** [locked]: all that a locked phone says, where that is less. */
    private fun base(channel: String, title: String, text: String, locked: String = ""): NotificationCompat.Builder {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH_TRIP, "Trip", NotificationManager.IMPORTANCE_LOW).apply { description = "Shown while Caboose follows a trip you started" })
        nm.createNotificationChannel(NotificationChannel(CH_NEAR, "Close to the place", NotificationManager.IMPORTANCE_HIGH).apply { description = "Tells you when a followed trip is close to its end" })
        val open = app.caboose.surfaces.Links.app(this, ID)
        return NotificationCompat.Builder(this, channel).setSmallIcon(R.drawable.ic_stat_caboose).setContentTitle(title).setContentText(text).setGroup(CH_TRIP)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text)).setContentIntent(open)
            .apply { if (locked.isNotEmpty()) setVisibility(NotificationCompat.VISIBILITY_PRIVATE).setPublicVersion(NotificationCompat.Builder(this@TripService, channel).setSmallIcon(R.drawable.ic_stat_caboose).setContentTitle(locked).build()) }
    }

    override fun onDestroy() { scope.cancel(); TripFollow.trip.value = null; super.onDestroy() }

    companion object {
        const val ACTION_STOP = "app.caboose.TRIP_STOP"
        private const val CH_TRIP = "trip"
        private const val CH_NEAR = "trip_near"
        // A scheduled run posts under 7n+1, so these two are outside its series.
        private const val ID = 7810
        internal const val ID_END = 7811
    }
}
