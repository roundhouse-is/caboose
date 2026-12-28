package app.caboose.surfaces

import android.app.AlarmManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import app.caboose.folders.AheadWatch
import app.caboose.parcel.ParcelWatch
import app.caboose.folders.FolderWatch
import app.caboose.remind.Reminders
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
        val reminder = intent.getLongExtra(Reminders.EXTRA_ID, -1)
        val auto = intent.getLongExtra(Scheduler.EXTRA_AUTO, -1)
        when (intent.action) {
            Approvals.ACTION_ALLOW -> Approvals.book.resolve(intent.getIntExtra(Approvals.EXTRA_ID, -1), true)
            Approvals.ACTION_DENY -> Approvals.book.resolve(intent.getIntExtra(Approvals.EXTRA_ID, -1), false)
            app.caboose.browser.BrowserNotice.ACTION_STOP -> app.caboose.browser.BrowserNotice.stop(intent)
            Scheduler.ACTION_SNOOZE -> if (auto >= 0) {
                Scheduler.snooze(ctx, auto)
                Shade.cancel(ctx, Pile.Timetable, intent.getIntExtra(Scheduler.EXTRA_NOTIF, 0))
            }
            Reminders.ACTION_DUE -> async { Reminders.due(ctx, reminder) }
            Reminders.ACTION_DONE -> async { Reminders.finish(ctx, reminder) }
            Reminders.ACTION_PAID -> async { app.caboose.bills.BillTold.noticed(ctx, reminder); Reminders.hush(ctx) }
            Reminders.ACTION_LATER -> async { Reminders.later(ctx, reminder) }
            FolderWatch.ACTION_DUE -> async { FolderWatch.ring(ctx) }
            FolderWatch.ACTION_DONE, FolderWatch.ACTION_MEDICINE, FolderWatch.ACTION_LATER, FolderWatch.ACTION_CLOSE, FolderWatch.ACTION_GONE -> async { FolderWatch.answer(ctx, intent.action!!, intent.getLongExtra(FolderWatch.EXTRA_ID, -1)) }
            app.caboose.actions.MorningAlarm.ACTION_DONE, app.caboose.actions.MorningAlarm.ACTION_LATER, app.caboose.actions.MorningAlarm.ACTION_GONE -> async { app.caboose.actions.MorningAlarm.answer(ctx, intent.action!!) }
            AheadWatch.ACTION_DUE -> async { AheadWatch.run(ctx) }
            AheadWatch.ACTION_CLOSE, AheadWatch.ACTION_UNDO, AheadWatch.ACTION_GONE, AheadWatch.ACTION_ANSWER, AheadWatch.ACTION_ASK_AGAIN -> async { AheadWatch.answer(ctx, intent) }
            ParcelWatch.ACTION_DUE, ParcelWatch.ACTION_PICKED, ParcelWatch.ACTION_UNDO -> async { ParcelWatch.answer(ctx, intent) }
            Scheduler.ACTION_ALARM -> if (auto >= 0) Scheduler.fire(ctx, auto)
        }
    }
}

/** Alarms do not survive a reboot or an update, so put them back. WorkManager restores its own work. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        when (intent.action) {
            // Both end an answer that was being written, and nobody has seen that yet.
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED -> async { Reminders.restore(ctx, again = true); AheadWatch.run(ctx, again = true); ParcelWatch.run(ctx); FolderWatch.restore(ctx); Scheduler.reschedule(ctx); app.caboose.turns.Away.sayLost() }
            AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED -> async { Reminders.restore(ctx, again = false); AheadWatch.run(ctx); ParcelWatch.run(ctx); Scheduler.reschedule(ctx) }
            // The next notice is counted from a clock that is no longer right.
            Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED -> async { AheadWatch.run(ctx); ParcelWatch.run(ctx) }
        }
    }
}
