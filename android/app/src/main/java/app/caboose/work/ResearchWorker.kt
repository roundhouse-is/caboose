package app.caboose.work

import app.caboose.net.told
import app.caboose.surfaces.Shade
import app.caboose.surfaces.Pile
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.*
import app.caboose.R
import app.caboose.agent.Catalog
import app.caboose.agent.Jobs
import app.caboose.agent.PlanLine
import app.caboose.agent.Report
import app.caboose.agent.ResearchKept
import app.caboose.agent.ResearchRun
import app.caboose.agent.ServerGone
import app.caboose.agent.Research
import app.caboose.agent.ResearchJob
import app.caboose.agent.ResearchPrep
import app.caboose.data.AppDb
import app.caboose.data.Message
import app.caboose.data.ModelServer
import app.caboose.data.Prefs
import app.caboose.data.Settings
import app.caboose.data.WorkStep
import app.caboose.net.Json
import app.caboose.net.Rh
import app.caboose.surfaces.Links
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString

/**
 * Runs the research engine as a background job that outlives the screen. The user's tap on Start is the consent:
 * the worker is only ever enqueued from that button. Android can stop it or end the app, and WorkManager then starts it again. It goes on
 * from what it has kept, see [ResearchKept].
 */
class ResearchWorker(ctx: Context, p: WorkerParameters) : CoroutineWorker(ctx, p) {
    private val app = applicationContext
    private val dao = AppDb.get(app).dao()

    private suspend fun message(id: Long): Message? = dao.messagesOnce(inputData.getString(CONV).orEmpty()).firstOrNull { it.id == id }

    private suspend fun write(m: Message, j: ResearchRun) = dao.update(m.copy(content = ResearchJob.encode(j)))

    override suspend fun doWork(): Result {
        val msgId = inputData.getLong(MSG, 0)
        val conv = inputData.getString(CONV).orEmpty()
        val m = message(msgId) ?: return Result.failure()
        var job = ResearchJob.decode(m.content) ?: return Result.failure()
        val note = noteOf(msgId)
        val notes = Notes(app, msgId, conv).load()
        ensureChannel(app)
        // The steps go last, so a start that finds them knows that the end was not told yet.
        suspend fun end(title: String, text: String): Result {
            write(m, job); quiet(app, note); finished(app, note, title, text, conv); notes.close()
            return if (job.status == ResearchRun.DONE) Result.success() else Result.failure()
        }
        // Android starts a job again that it did not see end.
        if (!job.active) return when {
            notes.none || job.status == ResearchRun.STOPPED -> { notes.close(); quiet(app, note); if (job.status == ResearchRun.DONE) Result.success() else Result.failure() }
            job.status == ResearchRun.DONE -> end(ResearchJob.doneTitle(job), ResearchJob.doneText(job))
            else -> end("Research stopped", job.reason)
        }
        fun failed(why: String) { job = job.copy(status = ResearchRun.FAILED, stage = "", endedAt = System.currentTimeMillis(), reason = why.take(120)) }
        val server = serverOf(app)
        val keyWords = Prefs.get(app).value.keyTrouble(server)
        suspend fun later(refused: Boolean = false): Result {
            notes.away()
            // A server that is off says nothing of the key, so it counts from the first refusal again.
            job = job.copy(refusals = if (refused) job.refusals + 1 else minOf(job.refusals, 1))
            job = if (job.refusals > 1) ResearchJob.waiting(job, keyWords) else ResearchJob.waiting(job)
            write(m, job); waits(app, note, job, conv); return Result.retry()
        }
        suspend fun answers() = Rh(server).answers()
        try {
            job = if (job.keyRefused) ResearchJob.waiting(job, job.stage) else ResearchJob.waiting(job); write(m, job)
            // After a refusal one word is asked first, and nothing is shown or read while the key is still refused.
            val refused = job.refusals > 0 && answers() && Research.refusesKey(Rh(server), Jobs.research(Prefs.get(app).value).model.ifBlank { Prefs.get(app).value.chatModel })
            // The person entered another key while the old one was asked about.
            if (refused && !server.sameLogin(serverOf(app))) return doWork()
            // After the tap on Start a server gets two minutes to come up. A later try looks once and shows nothing, so a night without the
            // server costs next to nothing.
            val first = runAttemptCount == 0
            if (first && !refused) front(note, job, conv)
            val up = if (refused) false else if (first) Reach.until(Reach.PROBES, Reach.EVERY_MS) { answers() } else answers()
            if (!up && !notes.awayTooLong()) return later(refused)
            if (!first) front(note, job, conv)
            // Why it is given up. What is checked by then still becomes a report, which says what is missing.
            val finish = when { refused -> keyWords; !up -> ResearchJob.AWAY; notes.begin() -> ""; else -> ResearchJob.GAVE_UP }
            if (finish.isNotEmpty() && notes.kept?.claims.isNullOrEmpty()) { failed(if (finish == ResearchJob.AWAY) "Cannot reach the server." else finish); return end("Research stopped", job.reason) }
            job = job.copy(status = ResearchRun.WORKING, stage = "Starting", startedAt = System.currentTimeMillis() - (notes.kept?.spentMs ?: 0)); write(m, job); running(app, note, job, id, conv)
            Catalog.load(Prefs.get(app).value)
            val plannedLines = job.lines.takeIf { it.isNotEmpty() }?.map { PlanLine(it.question, it.avenues) }
                ?: job.subs.takeIf { it.isNotEmpty() }?.map { PlanLine(it, ResearchPrep.defaultAvenues(it)) }
            fun ended(report: Report) = ResearchJob.ended(
                j = job.copy(
                    lines = report.lines.ifEmpty { job.lines },
                    checkedClaims = report.checkedClaims,
                    disagreements = report.disagreements,
                    deepModel = report.deepModel,
                    opened = report.opened,
                ),
                sources = report.sources.size,
                partial = report.partial,
                now = System.currentTimeMillis(),
                refused = report.refused,
                light = report.light.isLight,
                lightReasons = report.light.reasons,
                docId = report.docId,
                checkedClaims = report.checkedClaims,
                reason = report.failReason,
            )
            val report = Research.run(
                ctx = app,
                convId = conv,
                question = ResearchJob.asked(job),
                model = inputData.getString(MODEL).orEmpty(),
                depth = job.parsedDepth,
                lines = plannedLines,
                planFallback = job.planFallback,
                given = ResearchJob.givenAddresses(job),
                kept = notes.kept,
                keep = notes::keep,
                // One that has another address or key by now is none that this start can ask.
                away = { !server.sameLogin(serverOf(app)) || !answers() },
                finish = finish,
                stored = { job = ended(it); write(m, job) },
            ) { p ->
                job = job.copy(
                    status = ResearchJob.statusOf(p.stage),
                    stage = p.stage,
                    lines = if (p.lines.isNotEmpty()) p.lines else job.lines,
                    checkedClaims = p.checkedClaims,
                    disagreements = p.disagreements,
                )
                write(m, job); running(app, note, job, id, conv)
            }
            if (report.checkedClaims == 0) job = ended(report)
            return if (job.status == ResearchRun.DONE) end(ResearchJob.doneTitle(job), ResearchJob.doneText(job)) else end("No report", job.reason)
        } catch (e: CancellationException) {
            withContext(NonCancellable) {
                val works = WorkManager.getInstance(app)
                // One that [wake] put in its place goes on, so nobody has stopped the research.
                val cancelled = works.getWorkInfoByIdFlow(id).first()?.state.let { it == null || it == WorkInfo.State.CANCELLED } &&
                    works.getWorkInfosForUniqueWorkFlow(ResearchJob.workName(msgId)).first().all { it.state.isFinished }
                // The report is there, and only its notice is missing. The next start tells it.
                if (job.status == ResearchRun.DONE) { if (cancelled) { notes.close(); quiet(app, note) }; return@withContext }
                job = ResearchJob.interrupted(job, cancelled, System.currentTimeMillis()); write(m, job)
                if (cancelled) { notes.close(); quiet(app, note) } else waits(app, note, job, conv)
            }
            throw e
        } catch (e: ServerGone) {
            notes.uncount()
            // With another key by now, the old one was refused.
            return later(e.refused && server.sameLogin(serverOf(app)))
        } catch (e: Exception) {
            failed(e.told("Something went wrong.")); return end("Research stopped", job.reason)
        }
    }

    /**
     * The notice of a running research holds its work in the foreground, so a phone that lies still does not stop it. Android allows it only
     * soon after the app was on the screen, which it is at the tap on Start. A later start goes without, as far as Android lets it.
     */
    private suspend fun front(note: Int, j: ResearchRun, conv: String) {
        val n = working(app, note, j, id, conv).build()
        try { setForeground(if (Build.VERSION.SDK_INT >= 29) ForegroundInfo(note, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC) else ForegroundInfo(note, n)) }
        catch (e: CancellationException) { throw e } catch (_: IllegalStateException) { }
    }

    /** What a research has done so far, in the table of steps. */
    private class Notes(ctx: Context, msgId: Long, private val conv: String) {
        private val dao = AppDb.get(ctx).workSteps()
        private val work = workOf(msgId)
        private var moved = false
        var kept: ResearchKept? = null
            private set
        /** Nothing is written down: it has not begun, or its end was told. */
        var none = true
            private set

        suspend fun load() = apply { none = dao.of(work).isEmpty(); kept = dao.one(work, KEPT)?.let { runCatching { Json.decodeFromString<ResearchKept>(it.result) }.getOrNull() } }
        /** Counts a start. False when the last ones all ended before anything was done. */
        suspend fun begin() = dao.begin(work, "", WorkStep.BEGUN, conv, System.currentTimeMillis()).tries <= WorkStep.MAX_STARTS
        suspend fun keep(k: ResearchKept) {
            val now = System.currentTimeMillis()
            dao.put(WorkStep(work, KEPT, WorkStep.REPEATS, result = Json.encodeToString(k), at = now))
            if (!moved) { dao.put(WorkStep(work, "", WorkStep.BEGUN, result = conv, at = now)); dao.drop(work, AWAY); moved = true }
        }
        /** The server is away since the first time that nothing was done in between. */
        suspend fun away() {
            val now = System.currentTimeMillis()
            if (dao.one(work, AWAY) == null) dao.put(WorkStep(work, AWAY, WorkStep.REPEATS, at = now))
            if (dao.one(work, "") == null) dao.put(WorkStep(work, "", WorkStep.BEGUN, result = conv, at = now))
        }
        suspend fun awayTooLong() = dao.one(work, AWAY)?.let { System.currentTimeMillis() - it.at >= AWAY_MS } == true
        /** A start that the server ended is none that broke off by itself. */
        suspend fun uncount() { if (!awayTooLong()) dao.one(work, "")?.let { dao.put(it.copy(tries = 0)) } }
        suspend fun close() = dao.end(work)
    }

    companion object {
        const val MSG = "msg"
        const val CONV = "conv"
        const val MODEL = "model"
        const val CHANNEL = "research"

        fun enqueue(ctx: Context, conv: String, messageId: Long, model: String, policy: ExistingWorkPolicy = ExistingWorkPolicy.KEEP): Operation {
            val req = OneTimeWorkRequestBuilder<ResearchWorker>()
                .setInputData(workDataOf(MSG to messageId, CONV to conv, MODEL to model))
                .setConstraints(Constraints(requiredNetworkType = NetworkType.CONNECTED))
                .setBackoffCriteria(BackoffPolicy.LINEAR, Reach.BACKOFF_S, java.util.concurrent.TimeUnit.SECONDS).build()
            return WorkManager.getInstance(ctx).enqueueUniqueWork(ResearchJob.workName(messageId), policy, req)
        }

        /** The research goes to the server of its own job, which can be another one than that of the chats. */
        private fun serverOf(ctx: Context): ModelServer = Jobs.research(Prefs.get(ctx).value).server

        /** A research that waits for its server or for a key goes on with the new login at once. */
        suspend fun follow(ctx: Context, settings: Flow<Settings>) =
            settings.map { Jobs.research(it).server }.distinctUntilChanged { a, b -> a.sameLogin(b) }.drop(1).collect { try { wake(ctx) } catch (e: CancellationException) { throw e } catch (_: Exception) { } }

        private val waking = Mutex()

        /**
         * The app came to the front. What waits for a server that answers again goes on now and not at its next try. [follow] can come at the
         * same moment, so only the start that was seen waiting is replaced, and never the one that the other has just made.
         */
        suspend fun wake(ctx: Context) {
            val waiting = AppDb.get(ctx).workSteps().going().filter { it.work.startsWith(WORK) }.ifEmpty { return }
            val works = WorkManager.getInstance(ctx)
            for (w in waiting) {
                val id = w.work.removePrefix(WORK).toLongOrNull() ?: continue
                suspend fun resting() = works.getWorkInfosForUniqueWorkFlow(ResearchJob.workName(id)).first().firstOrNull { it.state == WorkInfo.State.ENQUEUED && it.runAttemptCount > 0 }?.id
                val seen = resting() ?: continue
                if (Rh(serverOf(ctx)).answers()) waking.withLock { if (resting() == seen) enqueue(ctx, w.result, id, "", ExistingWorkPolicy.REPLACE).await() }
            }
        }

        private const val KEPT = "kept"
        private const val AWAY = "away"
        /** A computer that sleeps over a weekend is still waited for. */
        const val AWAY_MS = 3 * 86_400_000L
        private const val WORK = "research:"
        private fun workOf(messageId: Long) = WORK + messageId
        /** The person starts it anew, and it begins at its first page. */
        suspend fun forget(ctx: Context, messageId: Long) = AppDb.get(ctx).workSteps().end(workOf(messageId))

        suspend fun cancel(ctx: Context, messageId: Long) {
            WorkManager.getInstance(ctx).cancelUniqueWork(ResearchJob.workName(messageId))
            forget(ctx, messageId)
            noteOf(messageId).let { n -> quiet(ctx, n); Shade.cancel(ctx, pile(ENDED, n), n, ENDED) }
        }

        /** It neither runs nor waits any more. */
        private fun quiet(ctx: Context, n: Int) { Shade.cancel(ctx, pile(RUNS, n), n); Shade.cancel(ctx, pile(LATER, n), n, LATER) }

        // The id is that of the message, which the next research may have as well. The tag keeps them apart. The notice that holds the work in
        // the foreground can have none, so its id is one that no other notice has.
        private const val RUNS = "research"
        private const val LATER = "research_later"
        private const val ENDED = "research_ended"
        private fun pile(tag: String, id: Int) = Pile.alone("$tag:$id")
        private fun noteOf(messageId: Long) = (messageId.toInt() and 0x7fffff) or 0x52000000

        private fun ensureChannel(ctx: Context) {
            ctx.getSystemService(NotificationManager::class.java)
                .createNotificationChannel(NotificationChannel(CHANNEL, "Research", NotificationManager.IMPORTANCE_DEFAULT).apply { description = "Progress and results of research jobs" })
        }

        /** Ongoing and quiet. The text names the stage and never any report content. */
        private fun working(ctx: Context, id: Int, j: ResearchRun, work: java.util.UUID, conv: String) =
            NotificationCompat.Builder(ctx, CHANNEL).setSmallIcon(R.drawable.ic_stat_caboose).setContentTitle("Researching")
                .setContentText(j.stage.ifBlank { "Working" }).setOngoing(true).setOnlyAlertOnce(true).setContentIntent(Links.chat(ctx, id, conv))
                .addAction(0, "Cancel", WorkManager.getInstance(ctx).createCancelPendingIntent(work))
        private fun running(ctx: Context, id: Int, j: ResearchRun, work: java.util.UUID, conv: String) {
            if (!Notif.canPost(ctx)) return
            Shade.cancel(ctx, pile(LATER, id), id, LATER)
            Shade.post(ctx, pile(RUNS, id), id, working(ctx, id, j, work, conv))
        }

        /** In the place of the notice of a running one, until it goes on. */
        private fun waits(ctx: Context, id: Int, j: ResearchRun, conv: String) {
            if (!Notif.canPost(ctx)) return
            val b = NotificationCompat.Builder(ctx, CHANNEL).setSmallIcon(R.drawable.ic_stat_caboose).setContentTitle("Research not finished yet").setContentText(ResearchJob.laterText(j))
                .setOnlyAlertOnce(true).setContentIntent(Links.chat(ctx, id, conv))
            Shade.cancel(ctx, pile(RUNS, id), id)
            Shade.post(ctx, pile(LATER, id), id, b, tag = LATER)
        }

        private fun finished(ctx: Context, id: Int, title: String, text: String, conv: String) {
            if (!Notif.canPost(ctx)) return
            val b = NotificationCompat.Builder(ctx, CHANNEL).setSmallIcon(R.drawable.ic_stat_caboose).setContentTitle(title).setContentText(text)
                .setContentIntent(Links.chat(ctx, id, conv)).setAutoCancel(true)
            Shade.post(ctx, pile(ENDED, id), id, b, tag = ENDED)
        }
    }
}
