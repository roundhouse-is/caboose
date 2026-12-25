package app.caboose.work

import app.caboose.net.told
import app.caboose.surfaces.Shade
import app.caboose.surfaces.Pile
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import androidx.core.app.NotificationCompat
import androidx.work.*
import app.caboose.R
import app.caboose.agent.Catalog
import app.caboose.agent.PlanLine
import app.caboose.agent.ResearchRun
import app.caboose.agent.Research
import app.caboose.agent.ResearchJob
import app.caboose.agent.ResearchPrep
import app.caboose.data.AppDb
import app.caboose.data.Message
import app.caboose.data.Prefs
import app.caboose.surfaces.Links
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

/**
 * Runs the research engine as a background job that outlives the screen. The user's tap on Start is the consent:
 * the worker is only ever enqueued from that button. No foreground service, so a killed process leaves the job
 * for WorkManager to start again from the top.
 */
class ResearchWorker(ctx: Context, p: WorkerParameters) : CoroutineWorker(ctx, p) {
    private val app = applicationContext
    private val dao = AppDb.get(app).dao()

    private suspend fun message(id: Long): Message? = dao.messagesOnce(inputData.getString(CONV).orEmpty()).firstOrNull { it.id == id }

    private suspend fun write(m: Message, j: ResearchRun) = dao.update(m.copy(content = ResearchJob.encode(j)))

    override suspend fun doWork(): Result {
        val msgId = inputData.getLong(MSG, 0)
        val conv = inputData.getString(CONV).orEmpty()
        var m = message(msgId) ?: return Result.failure()
        var job = ResearchJob.decode(m.content) ?: return Result.failure()
        val note = noteOf(msgId)
        val start = System.currentTimeMillis()
        suspend fun end(title: String, text: String): Result {
            write(m, job); Shade.cancel(app, pile(RUNS, note), note, RUNS); finished(app, note, title, text, conv)
            return if (job.status == ResearchRun.DONE) Result.success() else Result.failure()
        }
        fun failed(why: String) { job = job.copy(status = ResearchRun.FAILED, stage = "", endedAt = System.currentTimeMillis(), reason = why.take(120)) }
        /** Null when the gateway answers. Otherwise the job waits for another try, or ends when there were enough. */
        suspend fun unreachable(): Result? = when (Reach.start(Reach.gateway(Prefs.get(app).value), runAttemptCount, waited = false)) {
            Reach.Start.GO -> null
            Reach.Start.LATER -> { job = ResearchJob.waiting(job); write(m, job); Shade.cancel(app, pile(RUNS, note), note, RUNS); Result.retry() }
            Reach.Start.GIVE_UP -> { failed("Cannot reach the server."); end("Research stopped", job.reason) }
        }
        ensureChannel(app)
        try {
            job = ResearchJob.waiting(job); write(m, job)
            unreachable()?.let { return it }
            job = job.copy(status = ResearchRun.WORKING, stage = "Starting", startedAt = start); write(m, job); running(app, note, job, id, conv)
            Catalog.load(Prefs.get(app).value)
            val plannedLines = job.lines.takeIf { it.isNotEmpty() }?.map { PlanLine(it.question, it.avenues) }
                ?: job.subs.takeIf { it.isNotEmpty() }?.map { PlanLine(it, ResearchPrep.defaultAvenues(it)) }
            val report = Research.run(
                ctx = app,
                convId = conv,
                question = ResearchJob.asked(job),
                model = inputData.getString(MODEL).orEmpty(),
                depth = job.parsedDepth,
                lines = plannedLines,
                planFallback = job.planFallback,
                given = ResearchJob.givenAddresses(job),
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
            // Nothing could be read because the connection went: that is not an answer about the sources.
            if (report.sources.isEmpty() && report.checkedClaims == 0) unreachable()?.let { return it }
            job = ResearchJob.ended(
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
            return if (job.status == ResearchRun.DONE) end(ResearchJob.doneTitle(job), ResearchJob.doneText(job)) else end("No report", job.reason)
        } catch (e: CancellationException) {
            withContext(NonCancellable) {
                val cancelled = WorkManager.getInstance(app).getWorkInfoByIdFlow(id).first()?.state.let { it == null || it == WorkInfo.State.CANCELLED }
                write(m, ResearchJob.interrupted(job, cancelled, System.currentTimeMillis()))
                Shade.cancel(app, pile(RUNS, note), note, RUNS)
            }
            throw e
        } catch (e: Exception) {
            failed(e.told("Something went wrong.")); return end("Research stopped", job.reason)
        }
    }

    companion object {
        const val MSG = "msg"
        const val CONV = "conv"
        const val MODEL = "model"
        const val CHANNEL = "research"

        fun enqueue(ctx: Context, conv: String, messageId: Long, model: String) {
            val req = OneTimeWorkRequestBuilder<ResearchWorker>()
                .setInputData(workDataOf(MSG to messageId, CONV to conv, MODEL to model))
                .setConstraints(Constraints(requiredNetworkType = NetworkType.CONNECTED))
                .setBackoffCriteria(BackoffPolicy.LINEAR, Reach.BACKOFF_S, java.util.concurrent.TimeUnit.SECONDS).build()
            WorkManager.getInstance(ctx).enqueueUniqueWork(ResearchJob.workName(messageId), ExistingWorkPolicy.KEEP, req)
        }

        fun cancel(ctx: Context, messageId: Long) {
            WorkManager.getInstance(ctx).cancelUniqueWork(ResearchJob.workName(messageId))
            noteOf(messageId).let { n -> for (t in listOf(RUNS, ENDED)) Shade.cancel(ctx, pile(t, n), n, t) }
        }

        // The id is that of the message, which a scheduled run or the next research may have as well. The tag keeps them apart.
        private const val RUNS = "research"
        private const val ENDED = "research_ended"
        private fun pile(tag: String, id: Int) = Pile.alone("$tag:$id")
        private fun noteOf(messageId: Long) = messageId.toInt() and 0x7fffff

        private fun ensureChannel(ctx: Context) {
            ctx.getSystemService(NotificationManager::class.java)
                .createNotificationChannel(NotificationChannel(CHANNEL, "Research", NotificationManager.IMPORTANCE_DEFAULT).apply { description = "Progress and results of research jobs" })
        }

        /** Ongoing and quiet. The text names the stage and never any report content. */
        private fun running(ctx: Context, id: Int, j: ResearchRun, work: java.util.UUID, conv: String) {
            if (!Notif.canPost(ctx)) return
            val cancel = WorkManager.getInstance(ctx).createCancelPendingIntent(work)
            val b = NotificationCompat.Builder(ctx, CHANNEL).setSmallIcon(R.drawable.ic_stat_caboose).setContentTitle("Researching")
                .setContentText(j.stage.ifBlank { "Working" }).setOngoing(true).setOnlyAlertOnce(true).setContentIntent(Links.chat(ctx, id, conv))
                .addAction(0, "Cancel", cancel)
            Shade.post(ctx, pile(RUNS, id), id, b, tag = RUNS)
        }

        private fun finished(ctx: Context, id: Int, title: String, text: String, conv: String) {
            if (!Notif.canPost(ctx)) return
            val b = NotificationCompat.Builder(ctx, CHANNEL).setSmallIcon(R.drawable.ic_stat_caboose).setContentTitle(title).setContentText(text)
                .setContentIntent(Links.chat(ctx, id, conv)).setAutoCancel(true)
            Shade.post(ctx, pile(ENDED, id), id, b, tag = ENDED)
        }
    }
}
