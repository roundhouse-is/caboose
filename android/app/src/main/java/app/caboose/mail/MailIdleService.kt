package app.caboose.mail

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import app.caboose.MainActivity
import app.caboose.R
import app.caboose.work.Notif
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** Starts, stops and resumes the IDLE service from the switch and from app start. */
object MailIdle {
    const val CH = "mail_idle"
    const val ID = 4107
    const val ACTION_STOP = "app.caboose.mail.IDLE_STOP"

    fun plan(ctx: Context): IdleMachine.Plan {
        val hub = MailHub.get(ctx)
        val p = hub.store.value
        return IdleMachine.decide(p.watchContinuously, p.watch, hub.account() != null, Notif.canPost(ctx))
    }

    /** Applies the switch. Returns the plan so the screen can ask for the notification permission when that is what is missing. */
    fun apply(ctx: Context): IdleMachine.Plan {
        val plan = plan(ctx)
        if (plan == IdleMachine.Plan.Run) start(ctx) else stop(ctx)
        return plan
    }

    /** Called when the app opens. A foreground service may start only while the app is visible, so this is the way back after a reboot. */
    fun resume(ctx: Context) { if (MailHub.get(ctx).store.value.watchContinuously) apply(ctx) }

    private fun start(ctx: Context) {
        try { ctx.startForegroundService(Intent(ctx, MailIdleService::class.java)) } catch (_: Exception) { }
    }

    fun stop(ctx: Context) { ctx.stopService(Intent(ctx, MailIdleService::class.java)) }

    fun channel(ctx: Context) {
        ctx.getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CH, "Watching mail", NotificationManager.IMPORTANCE_LOW).apply { description = "Shown while Caboose holds a connection open to your mailbox" })
    }

    fun notification(ctx: Context): Notification {
        channel(ctx)
        val open = PendingIntent.getActivity(ctx, ID, Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val off = PendingIntent.getService(ctx, ID + 1, Intent(ctx, MailIdleService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return NotificationCompat.Builder(ctx, CH).setSmallIcon(R.drawable.ic_stat_caboose).setContentTitle("Watching your mail")
            .setContentText("Caboose keeps a connection open to see new mail at once.").setOngoing(true).setOnlyAlertOnce(true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(open).addAction(0, "Turn off", off).build()
    }
}

/**
 * One IMAP IDLE connection while "Watch continuously" is on. The pure rules are in [IdleMachine]; this runs them.
 * A push only wakes [MailWatch.pass], which reads past the watermark exactly as the periodic job does.
 */
// The type is declared in the manifest. Lint cannot see it through the start call.
@android.annotation.SuppressLint("ForegroundServiceType")
class MailIdleService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val events = Channel<Pair<Int, IdleMachine.Event>>(Channel.UNLIMITED)
    @Volatile private var gen = 0
    @Volatile private var live: ImapClient? = null
    private var session: Job? = null
    private var timer: Job? = null
    private var net: ConnectivityManager.NetworkCallback? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == MailIdle.ACTION_STOP) {
            MailHub.get(this).store.update { it.copy(watchContinuously = false) }
            shutdown(); return START_NOT_STICKY
        }
        // startForegroundService() requires this call within seconds, even when the service then stops at once.
        val n = MailIdle.notification(this)
        if (Build.VERSION.SDK_INT >= 34) startForeground(MailIdle.ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE) else startForeground(MailIdle.ID, n)
        if (MailIdle.plan(this) != IdleMachine.Plan.Run) { shutdown(); return START_NOT_STICKY }
        if (net == null) { watchNetwork(); scope.launch { run() } }
        return START_STICKY
    }

    private fun send(e: IdleMachine.Event) { events.trySend(gen to e) }

    private fun watchNetwork() {
        val cm = getSystemService(ConnectivityManager::class.java)
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) { send(IdleMachine.Event.NetworkBack) }
            override fun onLost(network: Network) { send(IdleMachine.Event.NetworkLost) }
        }
        net = cb
        runCatching { cm.registerDefaultNetworkCallback(cb) }
    }

    private suspend fun run() {
        var m = IdleMachine.Model()
        fun apply(e: IdleMachine.Event) {
            val (next, act) = IdleMachine.step(m, e); m = next
            when (act) {
                IdleMachine.Action.None -> {}
                IdleMachine.Action.Connect -> connect()
                IdleMachine.Action.Sync -> scope.launch { runCatching { MailWatch.pass(applicationContext, true) } }
                is IdleMachine.Action.Wait -> { timer?.cancel(); timer = scope.launch { delay(act.ms); send(IdleMachine.Event.WaitElapsed) } }
                IdleMachine.Action.AwaitNetwork -> { timer?.cancel(); gen++; live?.abort() }
                is IdleMachine.Action.Stop -> { shutdown() }
            }
        }
        apply(IdleMachine.Event.Start)
        for ((g, e) in events) {
            if (!scope.isActive) break
            val stale = g != gen && e !is IdleMachine.Event.NetworkBack && e !is IdleMachine.Event.NetworkLost && e != IdleMachine.Event.ToggleOff && e != IdleMachine.Event.SignedOut
            if (stale) continue
            val hub = MailHub.get(this)
            if (hub.account() == null || !hub.store.value.watchContinuously || !hub.store.value.watch) { apply(IdleMachine.Event.SignedOut); break }
            apply(e)
            if (m.phase == IdleMachine.Phase.Stopped) break
        }
    }

    private fun connect() {
        session?.cancel(); live?.abort()
        val mine = ++gen
        fun tell(e: IdleMachine.Event) { if (mine == gen) events.trySend(mine to e) }
        session = scope.launch {
            try {
                val acct = MailHub.tokens(applicationContext).fresh()
                ImapClient.open(acct).use { c ->
                    live = c
                    if ("IDLE" !in c.capabilities()) { tell(IdleMachine.Event.Failed(IdleMachine.FailKind.NoIdle)); return@launch }
                    c.examine("INBOX")
                    tell(IdleMachine.Event.Connected)
                    while (isActive && mine == gen) {
                        tell(if (c.idle(IdleMachine.RENEW_MS) == ImapClient.IdleEnd.Pushed) IdleMachine.Event.Pushed else IdleMachine.Event.Renewed)
                    }
                }
            } catch (e: kotlin.coroutines.cancellation.CancellationException) { throw e
            } catch (e: Exception) {
                val f = Faults.classify(e)
                val kind = when (f.fault) {
                    Fault.SignInAgain, Fault.PasswordRefused, Fault.AppPasswordsOff -> IdleMachine.FailKind.Auth
                    Fault.Cert -> IdleMachine.FailKind.Cert
                    else -> IdleMachine.FailKind.Transient
                }
                if (mine == gen) {
                    if (kind != IdleMachine.FailKind.Transient) MailWatch.fail(applicationContext, MailHub.get(applicationContext), f, System.currentTimeMillis())
                    tell(IdleMachine.Event.Failed(kind))
                }
            }
        }
    }

    private fun shutdown() {
        gen++
        timer?.cancel(); session?.cancel(); live?.abort()
        net?.let { runCatching { getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(it) } }; net = null
        events.close()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() { scope.cancel(); live?.abort(); super.onDestroy() }
}
