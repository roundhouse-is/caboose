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
import app.caboose.agent.CutStep
import app.caboose.agent.StepBook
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.*
import java.util.UUID
import java.util.concurrent.TimeUnit

object Notif {
    const val CH_AUTO = "automations"
    const val CH_LIVE = "live"
    const val CH_APPROVAL = "approvals"
    const val CH_SIGN_IN = "sign_in"
    const val CH_REMIND = "reminders"
    const val CH_DEALS = "shop_deals"
    const val CH_WATCH = "standing_watches"
    fun channels(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH_AUTO, "Timetable results", NotificationManager.IMPORTANCE_DEFAULT).apply { description = "Results of scheduled runs" })
        nm.createNotificationChannel(NotificationChannel(CH_APPROVAL, "Approvals", NotificationManager.IMPORTANCE_HIGH).apply { description = "Asks before a background run touches your phone" })
        nm.createNotificationChannel(NotificationChannel(CH_REMIND, "Reminders", NotificationManager.IMPORTANCE_HIGH).apply { description = "What you asked to be reminded of"; lockscreenVisibility = android.app.Notification.VISIBILITY_PRIVATE })
        nm.createNotificationChannel(NotificationChannel(CH_LIVE, "Live voice", NotificationManager.IMPORTANCE_LOW).apply { description = "Shown while a Live session is on air" })
        nm.createNotificationChannel(NotificationChannel(CH_SIGN_IN, "Signing in", NotificationManager.IMPORTANCE_LOW).apply { description = "Shown while you sign in to a service in the browser" })
        nm.createNotificationChannel(NotificationChannel(CH_DEALS, "Deals from your watches", NotificationManager.IMPORTANCE_DEFAULT).apply { description = "A deal from your watches, at most once a day"; lockscreenVisibility = android.app.Notification.VISIBILITY_PRIVATE })
        nm.createNotificationChannel(NotificationChannel(CH_WATCH, "Standing watches", NotificationManager.IMPORTANCE_DEFAULT).apply { description = "Action-needed alerts and at most one daily digest from your watches"; lockscreenVisibility = android.app.Notification.VISIBILITY_PRIVATE })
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

    /** A run that was stopped and waits for its next start has the name that [schedule] gives anew. It plans the next one itself, at its end. */
    private suspend fun underWay(ctx: Context, id: Long) = withContext(Dispatchers.IO) { WorkManager.getInstance(ctx).getWorkInfosForUniqueWork("auto-$id").get() }
        .any { !it.state.isFinished && (it.state == WorkInfo.State.RUNNING || it.runAttemptCount > 0) }

    suspend fun reschedule(ctx: Context) {
        AppDb.get(ctx).dao().automationsOnce().forEach { if (!it.enabled || !underWay(ctx, it.id)) schedule(ctx, it) }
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

/** The runs that Android stopped, see [StepBook]. Android starts a job under the same id again, so a run finds its steps by it. */
object RunSteps {
    private const val WORK = "run:"
    fun book(ctx: Context, id: UUID) = StepBook(AppDb.get(ctx), WORK + id)

    /** What is left of runs that have ended, and of those that never come back, such as one that Run now took the place of. A run that Android still starts again keeps its rows, and so does [but], the one that asks. */
    suspend fun sweep(ctx: Context, now: Long = System.currentTimeMillis(), but: UUID? = null) {
        val dao = AppDb.get(ctx).workSteps()
        // A research that waits is in the same table, and its own worker ends it.
        for (w in dao.going().map { it.work }) if (w.startsWith(WORK) && w != WORK + but && over(ctx, w)) replaced(ctx, w)
        for (w in dao.over(now - WorkStep.KEEP_MS)) if (w != WORK + but && over(ctx, w)) dao.end(w)
    }
    private suspend fun over(ctx: Context, work: String): Boolean {
        val id = runCatching { UUID.fromString(work.removePrefix(WORK)) }.getOrNull() ?: return true
        return withContext(Dispatchers.IO) { WorkManager.getInstance(ctx).getWorkInfoById(id).get() }?.state?.isFinished != false
    }

    /** Ends a run that was begun and that nothing starts again. Its chat says how far it came, and a step that may have been done is told like any other. */
    private suspend fun replaced(ctx: Context, work: String) {
        val db = AppDb.get(ctx); val dao = db.dao(); val book = StepBook(db, work).load(); val steps = book.left()
        val status = if (steps.any { it.status == CutStep.UNSURE }) RunHistory.UNSURE else "fault"
        val (a, chat) = db.withTransaction {
            val chat = db.workSteps().one(work, "")?.takeIf { it.state != WorkStep.DONE }?.let { dao.conversation(it.result) }
            book.close()
            if (chat == null) return@withTransaction null
            dao.insert(Message(conversationId = chat.id, role = "assistant", content = REPLACED, createdAt = System.currentTimeMillis(), toolJson = SavedSteps.encode(steps)))
            val a = RunHistory.automation(chat.id)?.let { dao.automation(it) }?.let { afterRun(it, it, scheduled = false, chat.createdAt, status, REPLACED) } ?: return@withTransaction null
            dao.update(a); db.runs().record(AutomationRun(automationId = a.id, at = chat.createdAt, status = status, text = REPLACED, conversationId = chat.id))
            a to chat.id
        } ?: return
        if (status == RunHistory.UNSURE) Notif.post(ctx, (a.id * 7 + 2).toInt(), CutStep.title(a.name), CutStep.WAITS, autoId = a.id, chat = chat)
    }
    const val REPLACED = "This run was stopped before its end and does not go on. Its steps show what was done until then."

    fun gaveUp(name: String) = "$name did not finish"
    const val GAVE_UP = "This run was stopped ${WorkStep.MAX_STARTS} times before its end, so Caboose gave it up. Its chat shows what was done until then."
}

/**
 * Runs one automation without a screen: the agent may only use tools that need no approval. Android gives such a job a few minutes and
 * stops it, or ends the app, and then starts it again under the same id. The run goes on in its chat from the steps it has written.
 */
class AutomationWorker(private val ctx: Context, p: WorkerParameters) : CoroutineWorker(ctx, p) {
    override suspend fun doWork(): Result {
        val db = AppDb.get(ctx); val dao = db.dao()
        val book = RunSteps.book(ctx, id).load(); val before = book.start
        val a = dao.automation(inputData.getLong("id", -1)) ?: return Result.success().also { book.close() }
        val scheduled = !inputData.getBoolean("now", false)
        val st = Prefs.get(ctx).value
        val waited = inputData.getBoolean("now", false) && !inputData.getBoolean("later", false) && before == null
        runCatching { RunSteps.sweep(ctx, but = id) }
        if (book.over) {
            // It was stopped just after its end.
            if (scheduled) Scheduler.schedule(ctx, a)
            return Result.success()
        }
        val tired = before != null && before.tries >= WorkStep.MAX_STARTS
        if (!tired && st.of(ModelJob.Chat).ready &&
            Reach.start(Reach.gateway(st), runAttemptCount, waited) == Reach.Start.LATER) return Result.retry()
        val had = before?.let { dao.conversation(it.result) }
        if (before != null && had == null) {
            // The person has deleted the chat of the run, so nothing of it is wanted.
            book.close(); if (scheduled) Scheduler.schedule(ctx, a)
            return Result.success()
        }
        val now = had?.createdAt ?: System.currentTimeMillis()
        val convId = had?.id ?: RunHistory.chatId(a.id, now)
        var chat: String? = had?.id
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
        // It ended by a fault after it had done something.
        var cut = false
        var steps: List<app.caboose.agent.ToolStep> = emptyList()
        val made = mutableListOf<app.caboose.documents.DocCard>()
        // What the end of the run puts into its chat.
        val rows = mutableListOf<Message>()
        fun answer(kept: List<app.caboose.agent.ToolStep>) = Message(conversationId = convId, role = "assistant", content = out.toString().trim(), createdAt = System.currentTimeMillis(), toolJson = SavedSteps.encode(kept))
        if (tired) {
            steps = book.left(); done = true; status = if (steps.any { it.status == CutStep.UNSURE }) RunHistory.UNSURE else "fault"
            out.append(RunSteps.GAVE_UP); rows += answer(steps)
        } else try {
            val s = Prefs.get(ctx).value
            if (!s.of(ModelJob.Chat).ready) throw app.caboose.net.RhException("No server is set up. Open Settings, then Models.")
            app.caboose.agent.Catalog.load(s)
            val user = db.withTransaction {
                book.begin(convId)
                if (had == null) dao.upsert(Conversation(convId, a.name, now, now))
                dao.messagesOnce(convId).firstOrNull { it.role == "user" } ?: Message(conversationId = convId, role = "user", content = a.prompt, createdAt = now).let { it.copy(id = dao.insert(it)) }
            }
            chat = convId
            // Interactive so that a tool needing approval raises a Gate; here the gate becomes a notification, and no answer means no.
            Agent(ctx).run(convId, listOf(user), null, useTools = true, interactive = true, action = app.caboose.agent.Action.Scheduled, only = RunTools.get(ctx).of(a.id, user.content), again = { book.once("again") }, book = book) { ev ->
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
            val unsure = steps.any { it.status == CutStep.UNSURE }
            rows += answer(app.caboose.agent.FoundLinks.carried(steps, steps.filter { it.parts.isNotEmpty() || it.id in missed || it.status == CutStep.UNSURE }))
            done = true
            asks = asks || card
            if (asks) status = RunHistory.ASKS else if (missed.isNotEmpty()) status = "open" else if (unsure) status = RunHistory.UNSURE
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // A server or a network that went away is a stop like any other: the next start goes on from the steps.
            if (Reach.passes(e) && (steps.isNotEmpty() || !waited) && (book.start?.tries ?: 0) < WorkStep.MAX_STARTS) return Result.retry()
            // It may have ended before it came to the steps of its earlier starts.
            if (before != null) book.left().let { if (it.size > steps.size) steps = it }
            cut = steps.isNotEmpty()
            status = if (steps.any { it.status == CutStep.UNSURE }) RunHistory.UNSURE else "fault"
            out = StringBuilder((out.trim().toString() + "\n\n" + e.told("Something went wrong.")).trim())
            if (cut) rows += answer(steps)
        }
        // Documents of an earlier start have no card yet. The chat is that of the run, so all of them are its own.
        if ((done || cut) && before != null) db.documents().of(convId).filter { d -> made.none { it.doc == d.id } }.forEach { d -> app.caboose.documents.DocTurn.card(db.documents(), d.id)?.let { made.add(it) } }
        // It read what is under the lock, and a notice can be read on a locked phone.
        val told = app.caboose.folders.HealthChats.told(ctx, convId)
        val title = if (!done && told) "${a.name} broke off" else if (!done && !cut) "${a.name} did not run" else if (tired || cut) RunSteps.gaveUp(a.name) else if (asks) app.caboose.agent.RunCheck.title(a.name) else if (status == RunHistory.UNSURE) CutStep.title(a.name) else a.name
        val said = out.toString().trim().ifBlank { "The run ended without an answer." }
        // Reply only where there is a server to answer it.
        val reply = RunReply.About(a.id, now, a.name, said).takeIf { Prefs.get(ctx).value.of(ModelJob.Chat).ready }
        val shown = if (!told) said else if (done && !tired) app.caboose.folders.HealthWords.RUN_READY else app.caboose.folders.HealthWords.RUN_BROKE
        Notif.post(ctx, (a.id * 7 + 1).toInt(), title, shown, autoId = a.id, chat = convId.takeIf { done || cut }, reply = reply)
        // All of the end at once, and after the notice, which only comes once more in its place: a run that is stopped here has either not ended or ended once.
        val updated = db.withTransaction {
            rows.forEach { dao.insert(it) }
            if (done || cut) made.forEach { dao.insert(it.row(convId, System.currentTimeMillis())) }
            book.ended()
            dao.automation(a.id)?.let { afterRun(it, a, scheduled, now, status, out.toString().trim().take(RunHistory.MAX_TEXT)) }?.also {
                dao.update(it)
                db.runs().record(AutomationRun(automationId = a.id, at = now, status = status, text = it.lastResult, conversationId = chat))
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
