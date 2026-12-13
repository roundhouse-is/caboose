package app.caboose.work

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.*
import app.caboose.MainActivity
import app.caboose.R
import app.caboose.agent.ResearchRun
import app.caboose.agent.Research
import app.caboose.agent.ResearchJob
import app.caboose.data.AppDb
import app.caboose.data.Message
import app.caboose.data.Prefs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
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
        val note = msgId.toInt() and 0x7fffff
        val start = System.currentTimeMillis()
        job = job.copy(status = ResearchRun.WORKING, stage = "Starting", startedAt = start, endedAt = 0, reason = "")
        write(m, job); ensureChannel(app); running(app, note, job, id)
        try {
            val report = Research.run(app, conv, ResearchJob.asked(job), inputData.getString(MODEL).orEmpty(), job.subs.ifEmpty { null }) { line ->
                job = job.copy(status = ResearchJob.statusOf(line), stage = line)
                write(m, job); running(app, note, job, id)
            }
            job = job.copy(status = ResearchRun.DONE, stage = "", endedAt = System.currentTimeMillis(), found = report.sources.size, gaps = report.partial)
            write(m, job)
            NotificationManagerCompat.from(app).cancel(note)
            finished(app, note, ResearchJob.doneTitle(job), ResearchJob.doneText(job))
            return Result.success()
        } catch (e: CancellationException) {
            withContext(NonCancellable) {
                write(m, job.copy(status = ResearchRun.STOPPED, stage = "", endedAt = System.currentTimeMillis()))
                NotificationManagerCompat.from(app).cancel(note)
            }
            throw e
        } catch (e: Exception) {
            val why = (e.message ?: "Something went wrong.").take(120)
            write(m, job.copy(status = ResearchRun.FAILED, stage = "", endedAt = System.currentTimeMillis(), reason = why))
            NotificationManagerCompat.from(app).cancel(note)
            finished(app, note, "Research stopped", why)
            return Result.failure()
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
                .setConstraints(Constraints(requiredNetworkType = NetworkType.CONNECTED)).build()
            WorkManager.getInstance(ctx).enqueueUniqueWork(ResearchJob.workName(messageId), ExistingWorkPolicy.KEEP, req)
        }

        fun cancel(ctx: Context, messageId: Long) { WorkManager.getInstance(ctx).cancelUniqueWork(ResearchJob.workName(messageId)) }

        private fun ensureChannel(ctx: Context) {
            ctx.getSystemService(NotificationManager::class.java)
                .createNotificationChannel(NotificationChannel(CHANNEL, "Research", NotificationManager.IMPORTANCE_DEFAULT).apply { description = "Progress and results of research jobs" })
        }

        private fun open(ctx: Context, id: Int) = PendingIntent.getActivity(ctx, id, Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

        /** Ongoing and quiet. The text names the stage and never any report content. */
        private fun running(ctx: Context, id: Int, j: ResearchRun, work: java.util.UUID) {
            if (!Notif.canPost(ctx)) return
            val cancel = WorkManager.getInstance(ctx).createCancelPendingIntent(work)
            val b = NotificationCompat.Builder(ctx, CHANNEL).setSmallIcon(R.drawable.ic_stat_caboose).setContentTitle("Researching")
                .setContentText(j.stage.ifBlank { "Working" }).setOngoing(true).setOnlyAlertOnce(true).setContentIntent(open(ctx, id))
                .addAction(0, "Cancel", cancel)
            try { NotificationManagerCompat.from(ctx).notify(id, b.build()) } catch (_: SecurityException) { /* permission refused */ }
        }

        private fun finished(ctx: Context, id: Int, title: String, text: String) {
            if (!Notif.canPost(ctx)) return
            val b = NotificationCompat.Builder(ctx, CHANNEL).setSmallIcon(R.drawable.ic_stat_caboose).setContentTitle(title).setContentText(text)
                .setContentIntent(open(ctx, id)).setAutoCancel(true)
            try { NotificationManagerCompat.from(ctx).notify(id + 1, b.build()) } catch (_: SecurityException) { /* permission refused */ }
        }
    }
}
