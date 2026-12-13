package app.caboose.skills

import android.content.Context
import androidx.work.*
import app.caboose.agent.Action
import app.caboose.agent.Caps
import app.caboose.agent.Catalog
import app.caboose.agent.Router
import app.caboose.data.ModelJob
import app.caboose.data.Prefs
import java.util.concurrent.TimeUnit

/** Runs once a chat that used a skill has been quiet for two minutes. Every later turn of it starts the wait again. */
class SkillCheckWorker(private val ctx: Context, p: WorkerParameters) : CoroutineWorker(ctx, p) {
    override suspend fun doWork(): Result {
        val prefs = SkillPrefs.get(ctx)
        val s = Prefs.get(ctx).value
        val every = prefs.suggestEvery.value
        if (every <= 0 || !prefs.on.value || !s.of(ModelJob.Chat).ready) return Result.success()
        val job = SkillSuggest(SkillRuntime.repo(ctx), prefs, every)
        val due = job.due()
        if (due.isEmpty()) return Result.success()
        if (!app.caboose.work.Reach.gateway(s)) return if (runAttemptCount < app.caboose.work.Reach.TRIES) Result.retry() else Result.success()
        Catalog.load(s)
        if (!Caps.of(Catalog.models, s).skills) return Result.success()
        val pick = Router.pick(Action.Background, s)
        job.improve(due) { f, uses -> SkillImprove.ask(s, pick, f, uses, "") }
        return Result.success()
    }

    companion object {
        private const val WORK = "skill-check"
        private const val IDLE_MIN = 2L

        fun idle(ctx: Context) {
            if (SkillPrefs.get(ctx).suggestEvery.value <= 0) return
            WorkManager.getInstance(ctx).enqueueUniqueWork(WORK, ExistingWorkPolicy.REPLACE,
                OneTimeWorkRequestBuilder<SkillCheckWorker>().setInitialDelay(IDLE_MIN, TimeUnit.MINUTES)
                    .setConstraints(Constraints(requiredNetworkType = NetworkType.CONNECTED)).build())
        }
        fun cancel(ctx: Context) { WorkManager.getInstance(ctx).cancelUniqueWork(WORK) }
    }
}
