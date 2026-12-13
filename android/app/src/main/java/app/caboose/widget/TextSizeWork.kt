package app.caboose.widget

import android.content.Context
import android.provider.Settings
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit

/**
 * Draws the widget again when the text size of the phone changes. The home screen enlarges the words by itself,
 * but which lines have room is decided when the app draws, and a layout cannot ask for the text size.
 * Android watches the setting and starts the app only when it changed. Such a watch is good for one change, so each run sets the next.
 */
class TextSizeWork(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        // The next watch waits for the end of this work, and one drawing that went wrong must not end the watch.
        if (WidgetSync.placed(applicationContext)) watch(applicationContext, ExistingWorkPolicy.APPEND_OR_REPLACE)
        runCatching { WidgetSync.render(applicationContext) }
        return Result.success()
    }

    companion object {
        private const val WORK = "widget-text-size"
        // Long enough for the new size to have reached the app, and for a finger that is still on the slider.
        private const val SETTLE_S = 1L
        private const val LATEST_S = 5L

        fun watch(ctx: Context, policy: ExistingWorkPolicy = ExistingWorkPolicy.KEEP) {
            val change = Constraints.Builder()
                .addContentUriTrigger(Settings.System.getUriFor(Settings.System.FONT_SCALE), false)
                .setTriggerContentUpdateDelay(SETTLE_S, TimeUnit.SECONDS)
                .setTriggerContentMaxDelay(LATEST_S, TimeUnit.SECONDS)
                .build()
            WorkManager.getInstance(ctx).enqueueUniqueWork(WORK, policy, OneTimeWorkRequestBuilder<TextSizeWork>().setConstraints(change).build())
        }

        fun stop(ctx: Context) { WorkManager.getInstance(ctx).cancelUniqueWork(WORK) }
    }
}
