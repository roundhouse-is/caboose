package app.caboose.skills

import android.content.Context
import androidx.work.*
import app.caboose.agent.Caps
import app.caboose.agent.Catalog
import app.caboose.data.Prefs
import app.caboose.net.Rh
import java.util.concurrent.TimeUnit

/** Runs once a chat that used a skill has been quiet for two minutes. Every later turn of it starts the wait again. */
class SkillCheckWorker(private val ctx: Context, p: WorkerParameters) : CoroutineWorker(ctx, p) {
    override suspend fun doWork(): Result {
        val prefs = SkillPrefs.get(ctx)
        val s = Prefs.get(ctx).value
        val every = prefs.suggestEvery.value
        if (every <= 0 || !prefs.on.value || s.url.isBlank() || s.key.isBlank()) return Result.success()
        val job = SkillSuggest(SkillRuntime.repo(ctx), prefs, every)
        val due = job.due()
        if (due.isEmpty()) return Result.success()
        // The process may have been started for this work, before any screen loaded the model list.
        if (Catalog.models.isEmpty()) runCatching { Catalog.models = Rh(s).models() }
        val pick = SkillImprove.autoPick(s)
        if (pick == null || !Caps.of(Catalog.models, s).skills) return Result.success()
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
