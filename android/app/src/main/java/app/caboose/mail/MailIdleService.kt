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

    fun plan(ctx: Context, core: MailCore): IdleMachine.Plan =
        core.store.value.let { p -> IdleMachine.decide(p.watchContinuously, p.watch, core.ready(), Notif.canPost(ctx)) }

    /** The accounts that should have a connection open now. */
    fun wanted(ctx: Context): List<MailCore> = MailHub.accounts(ctx).all.filter { plan(ctx, it) == IdleMachine.Plan.Run }

    /** Starts, changes or stops the service so that it has one connection for each account that wants one. */
    fun apply(ctx: Context) { if (wanted(ctx).isNotEmpty()) start(ctx) else stop(ctx) }

    /** Called when the app opens. A foreground service may start only while the app is visible, so this is the way back after a reboot. */
    fun resume(ctx: Context) { if (wanted(ctx).isNotEmpty()) start(ctx) }

    private fun start(ctx: Context) {
        try { ctx.startForegroundService(Intent(ctx, MailIdleService::class.java)) } catch (_: Exception) { }
    }

    fun stop(ctx: Context) { ctx.stopService(Intent(ctx, MailIdleService::class.java)) }

    fun channel(ctx: Context) {
        ctx.getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CH, "Watching mail", NotificationManager.IMPORTANCE_LOW).apply { description = "Shown while Caboose holds a connection open to a mailbox" })
    }

    fun notification(ctx: Context, accounts: Int): Notification {
        channel(ctx)
        val open = PendingIntent.getActivity(ctx, ID, Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val off = PendingIntent.getService(ctx, ID + 1, Intent(ctx, MailIdleService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return NotificationCompat.Builder(ctx, CH).setSmallIcon(R.drawable.ic_stat_caboose).setContentTitle("Watching your mail").setGroup(CH)
            .setContentText(if (accounts > 1) "Caboose keeps a connection open to $accounts mailboxes to see new mail at once." else "Caboose keeps a connection open to see new mail at once.").setOngoing(true).setOnlyAlertOnce(true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(open).addAction(0, "Turn off", off).build()
    }
}

/** The connections of all accounts with "Watch continuously" on, in one service with one notification. Each one lives and ends on its own. */
// The type is declared in the manifest. Lint cannot see it through the start call.
@android.annotation.SuppressLint("ForegroundServiceType")
class MailIdleService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lines = HashMap<String, IdleLine>()
    private var net: ConnectivityManager.NetworkCallback? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == MailIdle.ACTION_STOP) {
            MailHub.accounts(this).all.forEach { c -> c.store.update { it.copy(watchContinuously = false) } }
            synchronized(this) { shutdown() }; return START_NOT_STICKY
        }
        reconcile()
        return START_STICKY
    }

    /** Opens and closes connections until they match the switches, and ends the service with the last one. */
    @Synchronized private fun reconcile() {
        val want = MailIdle.wanted(this)
        // startForegroundService() requires this call within seconds, even when the service then stops at once.
        val n = MailIdle.notification(this, want.size)
        if (Build.VERSION.SDK_INT >= 34) startForeground(MailIdle.ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE) else startForeground(MailIdle.ID, n)
        val ids = want.map { it.id }.toSet()
        lines.keys.filter { it !in ids }.forEach { lines.remove(it)?.end() }
        want.filter { lines[it.id]?.over != false }.forEach { c -> lines[c.id] = IdleLine(applicationContext, c, scope) { ended() }.also { it.begin() } }
        if (lines.isEmpty()) shutdown() else if (net == null) watchNetwork()
    }

    /** A connection gave up for good, for example because its sign-in ended. The others go on. */
    @Synchronized private fun ended() { if (lines.values.all { it.over }) shutdown() }

    private fun watchNetwork() {
        val cm = getSystemService(ConnectivityManager::class.java)
        fun tell(e: IdleMachine.Event) = synchronized(this) { lines.values.toList() }.forEach { it.network(e) }
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) { tell(IdleMachine.Event.NetworkBack) }
            override fun onLost(network: Network) { tell(IdleMachine.Event.NetworkLost) }
        }
        net = cb
        runCatching { cm.registerDefaultNetworkCallback(cb) }
    }

    private fun shutdown() {
        lines.values.forEach { it.end() }; lines.clear()
        net?.let { runCatching { getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(it) } }; net = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() { synchronized(this) { shutdown() }; scope.cancel(); super.onDestroy() }
}

/**
 * One IMAP IDLE connection to one account. The pure rules are in [IdleMachine]; this runs them.
 * A push only wakes [MailWatch.pass], which reads past the watermark exactly as the periodic job does.
 */
private class IdleLine(private val ctx: Context, private val core: MailCore, private val scope: CoroutineScope, private val onOver: () -> Unit) {
    private val events = Channel<Pair<Int, IdleMachine.Event>>(Channel.UNLIMITED)
    @Volatile private var gen = 0
    @Volatile private var live: ImapClient? = null
    @Volatile var over = false; private set
    private var loop: Job? = null
    private var session: Job? = null
    private var timer: Job? = null

    fun begin() { loop = scope.launch { run() } }
    fun network(e: IdleMachine.Event) { events.trySend(gen to e) }

    /** Closes the connection. Nothing of this line runs afterwards. */
    fun end() { over = true; gen++; loop?.cancel(); timer?.cancel(); session?.cancel(); live?.abort(); events.close() }

    private suspend fun run() {
        var m = IdleMachine.Model()
        fun apply(e: IdleMachine.Event) {
            val (next, act) = IdleMachine.step(m, e); m = next
            when (act) {
                IdleMachine.Action.None -> {}
                IdleMachine.Action.Connect -> connect()
                IdleMachine.Action.Sync -> scope.launch { runCatching { MailWatch.pass(ctx, core, true); app.caboose.folders.FolderWatch.pass(ctx) } }
                is IdleMachine.Action.Wait -> { timer?.cancel(); timer = scope.launch { delay(act.ms); events.trySend(gen to IdleMachine.Event.WaitElapsed) } }
                IdleMachine.Action.AwaitNetwork -> { timer?.cancel(); gen++; live?.abort() }
                is IdleMachine.Action.Stop -> { end(); onOver() }
            }
        }
        apply(IdleMachine.Event.Start)
        for ((g, e) in events) {
            val stale = g != gen && e !is IdleMachine.Event.NetworkBack && e !is IdleMachine.Event.NetworkLost
            if (stale) continue
            val p = core.store.value
            if (!core.ready() || !p.watchContinuously || !p.watch) { apply(IdleMachine.Event.SignedOut); break }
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
                ImapClient.open(MailTokens(core).fresh()).use { c ->
                    live = c
                    // Ended while it was connecting: end() had no connection to close yet.
                    if (mine != gen) return@launch
                    if ("IDLE" !in c.capabilities()) { tell(IdleMachine.Event.Failed(IdleMachine.FailKind.NoIdle)); return@launch }
                    c.examine("INBOX")
                    tell(IdleMachine.Event.Connected)
                    while (isActive && mine == gen) {
                        tell(if (c.idle(IdleMachine.renewIn(System.currentTimeMillis())) == ImapClient.IdleEnd.Pushed) IdleMachine.Event.Pushed else IdleMachine.Event.Renewed)
                    }
                }
            } catch (e: kotlin.coroutines.cancellation.CancellationException) { throw e
            } catch (e: Exception) {
                val f = Faults.classify(e)
                val kind = when (f.fault) {
                    Fault.SignInAgain, Fault.PasswordRefused, Fault.AppPasswordsOff, Fault.NeedsAppPassword -> IdleMachine.FailKind.Auth
                    Fault.Cert -> IdleMachine.FailKind.Cert
                    else -> IdleMachine.FailKind.Transient
                }
                if (mine == gen) {
                    if (kind != IdleMachine.FailKind.Transient) MailWatch.fail(ctx, core, f, System.currentTimeMillis())
                    tell(IdleMachine.Event.Failed(kind))
                }
            }
        }
    }
}
