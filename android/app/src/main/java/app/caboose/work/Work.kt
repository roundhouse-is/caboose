package app.caboose.work

import app.caboose.net.told
import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import kotlin.coroutines.cancellation.CancellationException
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.room.withTransaction
import androidx.work.*
import app.caboose.R
import app.caboose.agent.Agent
import app.caboose.agent.AgentEvent
import app.caboose.agent.Gates
import app.caboose.data.*
import app.caboose.surfaces.Approvals
import app.caboose.surfaces.Links
import app.caboose.surfaces.NoticeText
import app.caboose.surfaces.Pile
import app.caboose.surfaces.Shade
import app.caboose.surfaces.Plan
import app.caboose.surfaces.RunTools
import app.caboose.surfaces.ActionReceiver
import android.app.AlarmManager
import java.time.*
import java.util.concurrent.TimeUnit

object Notif {
    const val CH_AUTO = "automations"
    const val CH_LIVE = "live"
    const val CH_APPROVAL = "approvals"
    const val CH_SIGN_IN = "sign_in"
    const val CH_REMIND = "reminders"
    const val CH_DEALS = "shop_deals"
    fun channels(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH_AUTO, "Timetable results", NotificationManager.IMPORTANCE_DEFAULT).apply { description = "Results of scheduled runs" })
        nm.createNotificationChannel(NotificationChannel(CH_APPROVAL, "Approvals", NotificationManager.IMPORTANCE_HIGH).apply { description = "Asks before a background run touches your phone" })
        nm.createNotificationChannel(NotificationChannel(CH_REMIND, "Reminders", NotificationManager.IMPORTANCE_HIGH).apply { description = "What you asked to be reminded of"; lockscreenVisibility = android.app.Notification.VISIBILITY_PRIVATE })
        nm.createNotificationChannel(NotificationChannel(CH_LIVE, "Live voice", NotificationManager.IMPORTANCE_LOW).apply { description = "Shown while a Live session is on air" })
        nm.createNotificationChannel(NotificationChannel(CH_SIGN_IN, "Signing in", NotificationManager.IMPORTANCE_LOW).apply { description = "Shown while you sign in to a service in the browser" })
        nm.createNotificationChannel(NotificationChannel(CH_DEALS, "Deals from your watches", NotificationManager.IMPORTANCE_DEFAULT).apply { description = "A deal from your watches, at most once a day"; lockscreenVisibility = android.app.Notification.VISIBILITY_PRIVATE })
    }
    fun canPost(ctx: Context) = android.os.Build.VERSION.SDK_INT < 33 ||
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    /** What a notice says and which buttons it has, before Android draws it. [body] is shown when it is pulled open. */
    internal data class Shown(val line: String, val body: NoticeText.Shaped, val actions: List<String>)

    /** A scheduled run has Snooze 1h, and Reply when [reply] can be answered. A tap opens the rest, so there is no Open. */
    internal fun shown(text: String, scheduled: Boolean, reply: Boolean): Shown =
        Shown(NoticeText.line(text), NoticeText.shape(text), listOfNotNull(RunReply.LABEL.takeIf { scheduled && reply }, SNOOZE.takeIf { scheduled }))
    const val SNOOZE = "Snooze 1h"

    /**
     * A result notification. Its text may be markdown of the model, and comes formatted. A tap opens [chat] when there is one. With [autoId]
     * it is a scheduled run: without a chat it opens the Timetable, which says why, and it carries Snooze 1h (run again in an hour). With
     * [reply] it carries Reply too.
     */
    fun post(ctx: Context, id: Int, title: String, text: String, channel: String = CH_AUTO, autoId: Long? = null, chat: String? = null, reply: RunReply.About? = null) {
        if (!canPost(ctx)) return
        val open = when { chat != null -> Links.chat(ctx, id, chat); autoId != null -> Links.timetable(ctx, id); else -> Links.app(ctx, id) }
        val s = shown(text, autoId != null, reply != null)
        val b = NotificationCompat.Builder(ctx, channel).setSmallIcon(R.drawable.ic_stat_caboose).setContentTitle(title)
            .setContentText(s.line).setStyle(NotificationCompat.BigTextStyle().bigText(NoticeText.spans(s.body)))
            .setContentIntent(open).setAutoCancel(true)
        if (autoId != null) {
            if (reply != null) b.addAction(RunReply.action(ctx, id, reply))
            val snooze = PendingIntent.getBroadcast(ctx, id + 2, Intent(ctx, ActionReceiver::class.java).setAction(Scheduler.ACTION_SNOOZE)
                .putExtra(Scheduler.EXTRA_AUTO, autoId).putExtra(Scheduler.EXTRA_NOTIF, id), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            b.addAction(0, SNOOZE, snooze)
        }
        if (autoId != null) Shade.post(ctx, Pile.Timetable, id, b, Shade.Spot(chat ?: "timetable")) else Shade.post(ctx, alone(id), id, b)
    }
    private fun alone(id: Int) = Pile.alone("notice:$id")
    /** Takes back one that was posted without a scheduled run. */
    fun cancel(ctx: Context, id: Int) = Shade.cancel(ctx, alone(id), id)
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
    private fun OneTimeWorkRequest.Builder.retries() = setBackoffCriteria(BackoffPolicy.LINEAR, Reach.BACKOFF_S, TimeUnit.SECONDS)
    /** Starts the system's job, and with it the network, at once. Older versions would need a foreground notification for this. */
    private fun OneTimeWorkRequest.Builder.urgent() =
        if (android.os.Build.VERSION.SDK_INT >= 31) setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST) else this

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
                        .setInputData(workDataOf("id" to a.id)).setConstraints(net()).retries().build())
            }
            Plan.Route.ALARM -> Unit
        }
    }

    /** The exact alarm went off: run now. The worker then schedules the next one. Its own name, because [schedule] replaces what waits under the other and would stop this run. */
    fun fire(ctx: Context, id: Long) {
        WorkManager.getInstance(ctx).enqueueUniqueWork("auto-fire-$id", ExistingWorkPolicy.REPLACE,
            OneTimeWorkRequestBuilder<AutomationWorker>().setInputData(workDataOf("id" to id)).setConstraints(net()).retries().urgent().build())
    }

    /** Runs the automation once more in an hour. The regular schedule is not touched. */
    fun snooze(ctx: Context, id: Long, nowMs: Long = System.currentTimeMillis()) {
        val delay = Plan.snoozeDelayMs(nowMs, Plan.snoozeAt(nowMs))
        WorkManager.getInstance(ctx).enqueueUniqueWork("auto-snooze-$id", ExistingWorkPolicy.REPLACE,
            OneTimeWorkRequestBuilder<AutomationWorker>().setInitialDelay(delay, TimeUnit.MILLISECONDS)
                .setInputData(workDataOf("id" to id, "now" to true, "later" to true)).setConstraints(net()).retries().build())
    }

    fun runNow(ctx: Context, a: Automation) {
        WorkManager.getInstance(ctx).enqueueUniqueWork("auto-now-${a.id}", ExistingWorkPolicy.REPLACE,
            OneTimeWorkRequestBuilder<AutomationWorker>().setInputData(workDataOf("id" to a.id, "now" to true)).build())
    }

    fun cancel(ctx: Context, id: Long) {
        WorkManager.getInstance(ctx).run { cancelUniqueWork("auto-$id"); cancelUniqueWork("auto-fire-$id") }
        ctx.getSystemService(AlarmManager::class.java).cancel(alarmIntent(ctx, id))
    }

    suspend fun reschedule(ctx: Context) {
        AppDb.get(ctx).dao().automationsOnce().forEach { schedule(ctx, it) }
    }

    fun rescheduleAll(ctx: Context) = kotlinx.coroutines.runBlocking { reschedule(ctx) }

    /** [soon]: the place or the key is new, so the next one does not wait for the day the last one was planned for. */
    fun scheduleBackup(ctx: Context, soon: Boolean = false) {
        val s = Prefs.get(ctx).value
        val wm = WorkManager.getInstance(ctx)
        if (!BackupPlan.runs(s)) { wm.cancelUniqueWork("backup"); return }
        val days = backupPeriodDays(BackupPlan.every(s))
        val c = Constraints(requiredNetworkType = if (s.backupWifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED, requiresCharging = true)
        wm.enqueueUniquePeriodicWork("backup", if (soon) ExistingPeriodicWorkPolicy.CANCEL_AND_REENQUEUE else ExistingPeriodicWorkPolicy.UPDATE,
            PeriodicWorkRequestBuilder<BackupWorker>(days, TimeUnit.DAYS).setConstraints(c).build())
    }
}

/**
 * The schedule after a run. Only the outcome is written onto [fresh], the row as it is now, so an edit or a pause made while
 * the run was going stays. A one-off is over only when its own time came ([scheduled]), and not when it was moved meanwhile.
 */
internal fun afterRun(fresh: Automation, started: Automation, scheduled: Boolean, at: Long, status: String, result: String): Automation {
    val over = scheduled && fresh.kind == "once" && fresh.onceAt == started.onceAt
    return fresh.copy(lastRun = at, lastStatus = status, lastResult = result, enabled = fresh.enabled && !over)
}

/** The one more try of a run whose answer only asked. Android starts a killed worker again under the same [work] id, and that one gets no other. */
internal object SecondTry {
    /** False when this run has used it. Written before the try begins, since the process may end in it. */
    fun take(ctx: Context, automation: Long, work: String): Boolean {
        val sp = ctx.getSharedPreferences("run_again", Context.MODE_PRIVATE)
        return sp.getString("$automation", null) != work && sp.edit().putString("$automation", work).commit()
    }
}

/** The chats of one run of the timetable. Android stops a run after ten minutes, or kills it, and starts it anew under the same [work] id with another chat. */
object RunChats {
    private fun file(ctx: Context) = ctx.getSharedPreferences("run_chats", Context.MODE_PRIVATE)
    /** [chat] is the one that this try writes into. Written before it does anything. */
    fun begin(ctx: Context, automation: Long, work: String, chat: String) {
        val sp = file(ctx); val was = sp.getString("$automation", null)?.split('|').orEmpty()
        sp.edit().putString("$automation", ((if (was.firstOrNull() == work) was else listOf(work)) + chat).joinToString("|")).commit()
    }
    /** Those of the tries before the one of [chat], the oldest first. */
    fun before(ctx: Context, chat: String): List<String> = file(ctx).all.values.firstNotNullOfOrNull { v -> (v as? String)?.split('|')?.drop(1)?.takeIf { it.lastOrNull() == chat } }?.dropLast(1).orEmpty()
}

/** Runs one automation without a screen: the agent may only use tools that need no approval. */
class AutomationWorker(private val ctx: Context, p: WorkerParameters) : CoroutineWorker(ctx, p) {
    override suspend fun doWork(): Result {
        val dao = AppDb.get(ctx).dao()
        val a = dao.automation(inputData.getLong("id", -1)) ?: return Result.success()
        val st = Prefs.get(ctx).value
        val waited = inputData.getBoolean("now", false) && !inputData.getBoolean("later", false)
        if (st.of(ModelJob.Chat).ready &&
            Reach.start(Reach.gateway(st), runAttemptCount, waited) == Reach.Start.LATER) return Result.retry()
        val now = System.currentTimeMillis()
        val convId = RunHistory.chatId(a.id, now)
        var chat: String? = null
        var out = StringBuilder()
        var status = "ok"
        // The steps that waited for an OK which nobody gave.
        val missed = mutableSetOf<String>()
        // What a calendar tool would have done, by the step: what the model writes about it may be wrong.
        val undone = LinkedHashMap<String, String>()
        var asks = false
        // A job at the computer waits for a yes, on its card in the chat.
        var card = false
        var done = false
        var steps: List<app.caboose.agent.ToolStep> = emptyList()
        val made = mutableListOf<app.caboose.documents.DocCard>()
        try {
            val s = Prefs.get(ctx).value
            if (!s.of(ModelJob.Chat).ready) throw app.caboose.net.RhException("No server is set up. Open Settings, then Models.")
            app.caboose.agent.Catalog.load(s)
            dao.upsert(Conversation(convId, a.name, now, now)); chat = convId
            RunChats.begin(ctx, a.id, id.toString(), convId)
            val user = Message(conversationId = convId, role = "user", content = a.prompt, createdAt = now).let { it.copy(id = dao.insert(it)) }
            // Interactive so that a tool needing approval raises a Gate; here the gate becomes a notification, and no answer means no.
            Agent(ctx).run(convId, listOf(user), null, useTools = true, interactive = true, action = app.caboose.agent.Action.Scheduled, only = RunTools.get(ctx).of(a.id, a.prompt), again = { SecondTry.take(ctx, a.id, id.toString()) }) { ev ->
                when (ev) {
                    is AgentEvent.Text -> out.append(ev.delta)
                    is AgentEvent.Unsay -> ev.from(out)
                    is AgentEvent.Finished -> { asks = ev.asks; ev.cut?.let { out.append("\n\n").append(it) } }
                    // A day in doubt is picked on the card, so nothing here can allow it.
                    is AgentEvent.Gate -> {
                        Gates.outside(ev) { if (ev.onCard) app.caboose.agent.Answer.CannotAsk else Approvals.ask(ctx, a.name, ev.summary, yes = ev.yes) }
                        if (ev.answer == app.caboose.agent.Answer.Late || ev.answer == app.caboose.agent.Answer.Unseen || ev.answer == app.caboose.agent.Answer.CannotAsk) { if (ev.work.isEmpty()) missed += ev.step.id else card = true }
                        if (ev.step.id in missed && ev.step.name.startsWith("calendar.")) undone[ev.step.id] = ev.summary.lineSequence().first()
                    }
                    is AgentEvent.Steps -> steps = ev.steps
                    is AgentEvent.Doc -> made += ev.card
                    else -> app.caboose.agent.MadeRows.row(ev, convId, System.currentTimeMillis())?.let { dao.insert(it) }
                }
            }
            val waiting = SavedSteps.waiting(steps).map { it.id }
            missed.removeAll { id -> id !in waiting && steps.any { it.id == id } }
            out = StringBuilder(app.caboose.calendar.CalendarAccess.report(app.caboose.surfaces.PhoneStart.report(out.toString().trim(), steps), steps))
            undone.keys.retainAll(missed)
            if (undone.isNotEmpty()) out = StringBuilder(app.caboose.calendar.CalendarAdd.waits(undone.values) + "\n\n" + out)
            dao.insert(Message(conversationId = convId, role = "assistant", content = out.toString().trim(), createdAt = System.currentTimeMillis(),
                toolJson = SavedSteps.encode(app.caboose.agent.FoundLinks.carried(steps, steps.filter { it.parts.isNotEmpty() || it.id in missed }))))
            made.forEach { dao.insert(it.row(convId, System.currentTimeMillis())) }
            done = true
            asks = asks || card
            if (asks) status = RunHistory.ASKS else if (missed.isNotEmpty()) status = "open"
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            status = "fault"; out = StringBuilder((out.trim().toString() + "\n\n" + e.told("Something went wrong.")).trim())
        }
        // It read what is under the lock, and a notice can be read on a locked phone.
        val told = app.caboose.folders.HealthChats.told(ctx, convId)
        val title = if (!done && told) "${a.name} broke off" else if (!done) "${a.name} did not run" else if (asks) app.caboose.agent.RunCheck.title(a.name) else a.name
        val said = out.toString().trim().ifBlank { "The run ended without an answer." }
        // Reply only where there is a server to answer it.
        val reply = RunReply.About(a.id, now, a.name, said).takeIf { Prefs.get(ctx).value.of(ModelJob.Chat).ready }
        val shown = if (!told) said else if (done) app.caboose.folders.HealthWords.RUN_READY else app.caboose.folders.HealthWords.RUN_BROKE
        Notif.post(ctx, (a.id * 7 + 1).toInt(), title, shown, autoId = a.id, chat = convId.takeIf { done }, reply = reply)
        val scheduled = !inputData.getBoolean("now", false)
        val updated = AppDb.get(ctx).withTransaction {
            dao.automation(a.id)?.let { afterRun(it, a, scheduled, now, status, out.toString().trim().take(RunHistory.MAX_TEXT)) }?.also {
                dao.update(it)
                AppDb.get(ctx).runs().record(AutomationRun(automationId = a.id, at = now, status = status, text = it.lastResult, conversationId = chat))
            }
        }
        if (scheduled && updated != null) Scheduler.schedule(ctx, updated)
        return Result.success()
    }
}

class BackupWorker(private val ctx: Context, p: WorkerParameters) : CoroutineWorker(ctx, p) {
    override suspend fun doWork(): Result {
        val s = Prefs.get(ctx).value
        val byHand = inputData.getBoolean("now", false)
        if (byHand || s.backupDrive) return drive(byHand)
        if (s.backupUri.isBlank()) return Result.success()
        return try {
            Backup.toFolder(ctx)
            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // A fault that says what to do does not pass by itself.
            if (runAttemptCount < 2 && (e !is BackupFault || e.passing)) Result.retry() else failed(e)
        }
    }

    private suspend fun drive(byHand: Boolean): Result = try {
        app.caboose.drive.DriveBackup.run(ctx, byHand)
        Result.success()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        // By hand the screen says what went wrong. Trying again helps only against a fault that passes by itself. Each try goes on where
        // the last one stopped, and Android ends a job after ten minutes, so a large backup may need several.
        val passing = (e as? app.caboose.drive.DriveException)?.fault?.passing == true || (e as? BackupFault)?.passing == true
        if (byHand) Result.failure()
        else if (passing && runAttemptCount < 8) Result.retry()
        else failed(e)
    }

    private fun failed(e: Exception): Result {
        val why = e.told("Something went wrong. Open Settings, Backup, to try again.")
        Backup.failed(ctx, why); Notif.post(ctx, 9001, "Backup did not run", why)
        return Result.failure()
    }
}
