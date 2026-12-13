package app.caboose.surfaces

import android.app.AlarmManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationManagerCompat
import app.caboose.work.Scheduler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

private fun BroadcastReceiver.async(block: suspend () -> Unit) {
    val p = goAsync()
    CoroutineScope(Dispatchers.IO).launch { try { block() } finally { p.finish() } }
}

/** Notification buttons and the exact alarm. Not exported: only this app's own PendingIntents reach it. */
class ActionReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val auto = intent.getLongExtra(Scheduler.EXTRA_AUTO, -1)
        when (intent.action) {
            Approvals.ACTION_ALLOW -> Approvals.book.resolve(intent.getIntExtra(Approvals.EXTRA_ID, -1), true)
            Approvals.ACTION_DENY -> Approvals.book.resolve(intent.getIntExtra(Approvals.EXTRA_ID, -1), false)
            app.caboose.browser.BrowserNotice.ACTION_STOP -> app.caboose.browser.Browser.stop()
            Scheduler.ACTION_SNOOZE -> if (auto >= 0) {
                Scheduler.snooze(ctx, auto)
                NotificationManagerCompat.from(ctx).cancel(intent.getIntExtra(Scheduler.EXTRA_NOTIF, 0))
            }
            Scheduler.ACTION_ALARM -> if (auto >= 0) Scheduler.fire(ctx, auto)
        }
    }
}

/** Alarms do not survive a reboot or an update, so put them back. WorkManager restores its own work. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        when (intent.action) {
            // Both end an answer that was being written, and nobody has seen that yet.
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED -> async { Scheduler.reschedule(ctx); app.caboose.turns.Away.sayLost() }
            AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED -> async { Scheduler.reschedule(ctx) }
        }
    }
}
