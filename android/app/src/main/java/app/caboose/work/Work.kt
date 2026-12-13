package app.caboose.work

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import kotlin.coroutines.cancellation.CancellationException
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.*
import app.caboose.MainActivity
import app.caboose.R
import app.caboose.agent.Agent
import app.caboose.agent.AgentEvent
import app.caboose.data.*
import app.caboose.surfaces.Approvals
import app.caboose.surfaces.Plan
import app.caboose.surfaces.ActionReceiver
import android.app.AlarmManager
import java.time.*
import java.util.concurrent.TimeUnit

object Notif {
    const val CH_AUTO = "automations"
    const val CH_LIVE = "live"
    const val CH_APPROVAL = "approvals"
    fun channels(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH_AUTO, "Timetable results", NotificationManager.IMPORTANCE_DEFAULT).apply { description = "Results of scheduled runs" })
        nm.createNotificationChannel(NotificationChannel(CH_APPROVAL, "Approvals", NotificationManager.IMPORTANCE_HIGH).apply { description = "Asks before a background run touches your phone" })
        nm.createNotificationChannel(NotificationChannel(CH_LIVE, "Live voice", NotificationManager.IMPORTANCE_LOW).apply { description = "Shown while a Live session is on air" })
    }
    fun canPost(ctx: Context) = android.os.Build.VERSION.SDK_INT < 33 ||
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    /** A result notification. With [autoId] it carries Open (to the Timetable) and Snooze 1h (run again in an hour). */
    fun post(ctx: Context, id: Int, title: String, text: String, channel: String = CH_AUTO, autoId: Long? = null) {
        if (!canPost(ctx)) return
        val open = PendingIntent.getActivity(ctx, id, Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val b = NotificationCompat.Builder(ctx, channel).setSmallIcon(R.drawable.ic_stat_caboose).setContentTitle(title)
            .setContentText(text.lineSequence().firstOrNull().orEmpty().take(120)).setStyle(NotificationCompat.BigTextStyle().bigText(text.take(1200)))
            .setContentIntent(open).setAutoCancel(true)
        if (autoId != null) {
            val link = PendingIntent.getActivity(ctx, id + 1, Intent(Intent.ACTION_VIEW, Uri.parse("is.roundhouse.caboose://timetable"), ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            val snooze = PendingIntent.getBroadcast(ctx, id + 2, Intent(ctx, ActionReceiver::class.java).setAction(Scheduler.ACTION_SNOOZE)
                .putExtra(Scheduler.EXTRA_AUTO, autoId).putExtra(Scheduler.EXTRA_NOTIF, id), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            b.addAction(0, "Open", link).addAction(0, "Snooze 1h", snooze)
        }
        try { NotificationManagerCompat.from(ctx).notify(id, b.build()) } catch (_: SecurityException) { /* notification permission was refused */ }
    }
}

object Scheduler {
    const val ACTION_ALARM = "app.caboose.AUTOMATION_ALARM"
    const val ACTION_SNOOZE = "app.caboose.AUTOMATION_SNOOZE"
    const val EXTRA_AUTO = "automation"
    const val EXTRA_NOTIF = "notif"

    fun nextRun(a: Automation, now: ZonedDateTime = ZonedDateTime.now()): ZonedDateTime? =
        Plan.nextRun(a.kind, a.hour, a.minute, a.onceAt, a.enabled, now)

    /** Exact alarms are a special permission from Android 12; before that they are always allowed. */
    fun canExact(ctx: Context): Boolean =
        android.os.Build.VERSION.SDK_INT < 31 || ctx.getSystemService(AlarmManager::class.java).canScheduleExactAlarms()

    private fun alarmIntent(ctx: Context, id: Long) = PendingIntent.getBroadcast(ctx, id.toInt(),
        Intent(ctx, ActionReceiver::class.java).setAction(ACTION_ALARM).putExtra(EXTRA_AUTO, id), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    private fun net() = Constraints(requiredNetworkType = NetworkType.CONNECTED)

    fun schedule(ctx: Context, a: Automation) {
        val wm = WorkManager.getInstance(ctx)
        val am = ctx.getSystemService(AlarmManager::class.java)
        val next = nextRun(a)
        var route = Plan.route(next != null, canExact(ctx))
        am.cancel(alarmIntent(ctx, a.id))
        if (route == Plan.Route.ALARM) {
            try { am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next!!.toInstant().toEpochMilli(), alarmIntent(ctx, a.id)); wm.cancelUniqueWork("auto-${a.id}") }
            catch (_: SecurityException) { route = Plan.Route.WORKER }
        }
        when (route) {
            Plan.Route.NONE -> wm.cancelUniqueWork("auto-${a.id}")
            Plan.Route.WORKER -> {
                val delay = Duration.between(ZonedDateTime.now(), next).toMillis().coerceAtLeast(1000)
                wm.enqueueUniqueWork("auto-${a.id}", ExistingWorkPolicy.REPLACE,
                    OneTimeWorkRequestBuilder<AutomationWorker>().setInitialDelay(delay, TimeUnit.MILLISECONDS)
                        .setInputData(workDataOf("id" to a.id)).setConstraints(net()).build())
            }
            Plan.Route.ALARM -> Unit
        }
    }

    /** The exact alarm went off: run now. The worker then schedules the next one. */
    fun fire(ctx: Context, id: Long) {
        WorkManager.getInstance(ctx).enqueueUniqueWork("auto-$id", ExistingWorkPolicy.REPLACE,
            OneTimeWorkRequestBuilder<AutomationWorker>().setInputData(workDataOf("id" to id)).setConstraints(net()).build())
    }

    /** Runs the automation once more in an hour. The regular schedule is not touched. */
    fun snooze(ctx: Context, id: Long, nowMs: Long = System.currentTimeMillis()) {
        val delay = Plan.snoozeDelayMs(nowMs, Plan.snoozeAt(nowMs))
        WorkManager.getInstance(ctx).enqueueUniqueWork("auto-snooze-$id", ExistingWorkPolicy.REPLACE,
            OneTimeWorkRequestBuilder<AutomationWorker>().setInitialDelay(delay, TimeUnit.MILLISECONDS)
                .setInputData(workDataOf("id" to id, "now" to true)).setConstraints(net()).build())
    }

    fun runNow(ctx: Context, a: Automation) {
        WorkManager.getInstance(ctx).enqueueUniqueWork("auto-now-${a.id}", ExistingWorkPolicy.REPLACE,
            OneTimeWorkRequestBuilder<AutomationWorker>().setInputData(workDataOf("id" to a.id, "now" to true)).build())
    }

    fun cancel(ctx: Context, id: Long) {
        WorkManager.getInstance(ctx).cancelUniqueWork("auto-$id")
        ctx.getSystemService(AlarmManager::class.java).cancel(alarmIntent(ctx, id))
    }

    suspend fun reschedule(ctx: Context) {
        AppDb.get(ctx).dao().automationsOnce().forEach { schedule(ctx, it) }
    }

    fun rescheduleAll(ctx: Context) = kotlinx.coroutines.runBlocking { reschedule(ctx) }

    fun scheduleBackup(ctx: Context) {
        val s = Prefs.get(ctx).value
        val wm = WorkManager.getInstance(ctx)
        if (s.backupFreq == "off" || s.backupUri.isBlank()) { wm.cancelUniqueWork("backup"); return }
        val days = backupPeriodDays(s.backupFreq)
        val c = Constraints(requiredNetworkType = if (s.backupWifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED, requiresCharging = true)
        wm.enqueueUniquePeriodicWork("backup", ExistingPeriodicWorkPolicy.UPDATE,
            PeriodicWorkRequestBuilder<BackupWorker>(days, TimeUnit.DAYS).setConstraints(c).build())
    }
}

/** Runs one automation without a screen: the agent may only use tools that need no approval. */
class AutomationWorker(private val ctx: Context, p: WorkerParameters) : CoroutineWorker(ctx, p) {
    override suspend fun doWork(): Result {
        val dao = AppDb.get(ctx).dao()
        val a = dao.automation(inputData.getLong("id", -1)) ?: return Result.success()
        val now = System.currentTimeMillis()
        val convId = "auto-${a.id}-$now"
        var out = StringBuilder()
        var status = "ok"
        var done = false
        try {
            val s = Prefs.get(ctx).value
            if (s.url.isBlank() || s.key.isBlank()) throw IllegalStateException("Roundhouse is not set up.")
            dao.upsert(Conversation(convId, a.name, now, now))
            val user = Message(conversationId = convId, role = "user", content = a.prompt, createdAt = now)
            dao.insert(user)
            // Interactive so that a tool needing approval raises a Gate; here the gate becomes a notification, and no answer means no.
            Agent(ctx).run(convId, listOf(user), null, useTools = true, interactive = true, action = app.caboose.agent.Action.Scheduled) { ev ->
                when (ev) {
                    is AgentEvent.Text -> out.append(ev.delta)
                    is AgentEvent.Gate -> ev.decide.complete(Approvals.ask(ctx, a.name, ev.summary))
                    else -> Unit
                }
            }
            dao.insert(Message(conversationId = convId, role = "assistant", content = out.toString().trim(), createdAt = System.currentTimeMillis()))
            done = true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            status = "fault"; out = StringBuilder(e.message ?: "Failed")
        }
        val title = if (done) a.name else "${a.name} did not run"
        Notif.post(ctx, (a.id * 7 + 1).toInt(), title, out.toString().trim().ifBlank { "Done." }, autoId = a.id)
        val updated = a.copy(lastRun = now, lastStatus = status, lastResult = out.toString().trim().take(600),
            enabled = if (a.kind == "once") false else a.enabled)
        dao.update(updated)
        if (!inputData.getBoolean("now", false)) Scheduler.schedule(ctx, updated)
        return Result.success()
    }
}

class BackupWorker(private val ctx: Context, p: WorkerParameters) : CoroutineWorker(ctx, p) {
    override suspend fun doWork(): Result {
        val prefs = Prefs.get(ctx); val s = prefs.value
        if (s.backupUri.isBlank()) return Result.success()
        return try {
            val bytes = Backup.build(ctx, if (s.backupEncrypt) s.backupPass else null)
            Backup.writeToFolder(ctx, Uri.parse(s.backupUri), bytes)
            prefs.update { it.copy(lastBackup = System.currentTimeMillis()) }
            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (runAttemptCount < 2) Result.retry()
            else { Notif.post(ctx, 9001, "Backup did not run", e.message ?: "Unknown error"); Result.failure() }
        }
    }
}
