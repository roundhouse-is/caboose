package app.caboose.calls

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import app.caboose.R
import app.caboose.messages.Gate
import app.caboose.messages.Quiet
import app.caboose.work.Notif
import app.caboose.work.Scheduler
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

internal fun clock(ms: Long): String = DateTimeFormatter.ofPattern("HH:mm").format(Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()))

/** Missed calls waiting out the hold. In memory only: a restart ends with no card, and the phone app's own notice is still there. */
object FollowUps {
    private class Hold(val app: CallApp, val firstAt: Long, val open: PendingIntent?) { var count = 1; val keys = HashSet<String>() }

    val sightings = CallSightings()
    private val holds = HashMap<String, Hold>()

    @Synchronized fun holding() = holds.isNotEmpty()

    /** The caller has checked that this is a new missed call from a picked person. */
    @Synchronized fun missed(ctx: Context, p: CallPerson, app: CallApp, key: String, open: PendingIntent?, now: Long) {
        CallStore.get(ctx).add(CallLog(now, p.name, CallEvent.Missed))
        val shown = CallCards.shownCount(ctx, p.id)
        if (shown > 0) { CallCards.missed(ctx, p, app, shown + 1, now, open); return }
        val h = holds[p.id]?.also { it.count++ } ?: Hold(app, now, open).also { holds[p.id] = it }
        h.keys += key
        advance(ctx, p, h, gone = false, wrote = false)
    }

    @Synchronized fun originalGone(ctx: Context, key: String) {
        val (id, h) = holds.entries.firstOrNull { key in it.value.keys } ?: return
        h.keys -= key
        if (h.keys.isEmpty()) CallStore.get(ctx).person(id)?.let { advance(ctx, it, h, gone = true, wrote = false) } ?: drop(ctx, id)
    }

    @Synchronized fun wrote(ctx: Context, name: String, at: Long) {
        val p = CallStore.get(ctx).state().people.firstOrNull { it.id in holds && MissedCalls.sameName(name, it.name) } ?: return
        val h = holds[p.id] ?: return
        if (at > h.firstAt) advance(ctx, p, h, gone = false, wrote = true)
    }

    /** The hold alarm. Switches are read again: one turned off during the hold ends it. */
    @Synchronized fun due(ctx: Context, id: String) {
        val h = holds[id] ?: return
        val st = CallStore.get(ctx).state()
        val p = st.people.firstOrNull { it.id == id && it.followUp }
        if (p == null || !st.on || st.pausedUntil > System.currentTimeMillis()) drop(ctx, id) else advance(ctx, p, h, gone = false, wrote = false)
    }

    @Synchronized fun clear(ctx: Context) = holds.keys.toList().forEach { drop(ctx, it) }

    private fun drop(ctx: Context, id: String) { holds.remove(id); CallAlarms.cancel(ctx, CallAlarms.HOLD, id) }

    private fun advance(ctx: Context, p: CallPerson, h: Hold, gone: Boolean, wrote: Boolean) {
        val now = System.currentTimeMillis()
        when (val s = FollowUp.step(h.firstAt, h.count, now, gone, wrote, Scheduler.canExact(ctx))) {
            is Step.Wait -> CallAlarms.set(ctx, CallAlarms.HOLD, p.id, s.until)
            is Step.Card -> { drop(ctx, p.id); CallCards.missed(ctx, p, h.app, s.count, h.firstAt, h.open) }
            is Step.Drop -> { drop(ctx, p.id); if (s.reason == DropReason.Folded) CallStore.get(ctx).add(CallLog(now, p.name, CallEvent.Folded)) }
        }
    }
}

object CallAlarms {
    const val HOLD = "app.caboose.call.HOLD"
    const val REMIND = "app.caboose.call.REMIND"
    const val SNOOZE = "app.caboose.call.SNOOZE"
    const val DONE = "app.caboose.call.DONE"

    /** The person id sits in the data URI, so each person has a PendingIntent of their own. */
    fun broadcast(ctx: Context, action: String, id: String): PendingIntent =
        PendingIntent.getBroadcast(ctx, 0, Intent(ctx, CallReceiver::class.java).setAction(action).setData(personUri(id)), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

    fun personUri(id: String): Uri = Uri.fromParts("caboose-person", id, null)

    /** Exact when Android allows it. A reminder still comes without it, possibly late. */
    fun set(ctx: Context, action: String, id: String, at: Long) {
        val am = ctx.getSystemService(AlarmManager::class.java)
        val pi = broadcast(ctx, action, id)
        try {
            if (Scheduler.canExact(ctx)) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi) else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
        } catch (_: SecurityException) { am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi) }
    }
    fun cancel(ctx: Context, action: String, id: String) = ctx.getSystemService(AlarmManager::class.java).cancel(broadcast(ctx, action, id))
}

object Reminders {
    fun set(ctx: Context, p: CallPerson, at: Long) {
        val store = CallStore.get(ctx)
        store.update { it.copy(reminders = it.reminders + (p.id to at)) }
        store.add(CallLog(System.currentTimeMillis(), p.name, CallEvent.ReminderSet))
        CallAlarms.set(ctx, CallAlarms.REMIND, p.id, at)
    }
    fun remove(ctx: Context, id: String) {
        CallStore.get(ctx).update { it.copy(reminders = it.reminders - id) }
        CallAlarms.cancel(ctx, CallAlarms.REMIND, id)
    }
    fun due(ctx: Context, id: String) {
        val store = CallStore.get(ctx)
        if (id !in store.state().reminders) return
        store.update { it.copy(reminders = it.reminders - id) }
        store.person(id)?.let { CallCards.reminder(ctx, it) }
    }
    /** Alarms do not survive a restart or an update. One that came due in between is shown now. */
    fun restore(ctx: Context) {
        val now = System.currentTimeMillis()
        CallStore.get(ctx).state().reminders.forEach { (id, at) -> if (at <= now) due(ctx, id) else CallAlarms.set(ctx, CallAlarms.REMIND, id, at) }
    }
}

/** Caboose's own notifications about calls. No action here sends a text or places a call. */
object CallCards {
    private const val CH = "missed_calls"
    private const val TAG_MISSED = "missed_call"
    private const val TAG_REMIND = "call_back"
    private const val X_SHOWN = "app.caboose.call.count"

    private fun channel(ctx: Context) = ctx.getSystemService(NotificationManager::class.java)
        .createNotificationChannel(NotificationChannel(CH, "Missed calls", NotificationManager.IMPORTANCE_DEFAULT).apply { lockscreenVisibility = Notification.VISIBILITY_PRIVATE })

    private fun nid(id: String) = id.hashCode()

    /** How many calls the card on screen counts, or 0 when there is none. The notification itself is the record. */
    fun shownCount(ctx: Context, id: String): Int = ctx.getSystemService(NotificationManager::class.java).activeNotifications
        .firstOrNull { it.tag == TAG_MISSED && it.id == nid(id) }?.notification?.extras?.getInt(X_SHOWN) ?: 0

    private fun base(ctx: Context, title: String, text: String): NotificationCompat.Builder {
        channel(ctx)
        val pub = NotificationCompat.Builder(ctx, CH).setSmallIcon(R.drawable.ic_stat_caboose).setContentTitle("Caboose").setContentText("Missed call follow-up").build()
        return NotificationCompat.Builder(ctx, CH).setSmallIcon(R.drawable.ic_stat_caboose).setContentTitle(title).setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text)).setVisibility(NotificationCompat.VISIBILITY_PRIVATE).setPublicVersion(pub)
            .setOnlyAlertOnce(true).setAutoCancel(true)
    }

    private fun post(ctx: Context, tag: String, id: String, b: NotificationCompat.Builder) {
        if (!Notif.canPost(ctx)) return
        try { NotificationManagerCompat.from(ctx).notify(tag, nid(id), b.build()) } catch (_: SecurityException) { }
    }

    fun missed(ctx: Context, p: CallPerson, app: CallApp, count: Int, at: Long, open: PendingIntent?) {
        fun act(action: String) = CallActions.pending(ctx, action, p.id, app, count, at, open)
        val draft = if (p.number.isBlank()) "" else " Draft: ${Templates.first}"
        val hour = Instant.now().atZone(ZoneId.systemDefault()).hour
        val b = base(ctx, FollowUp.title(p.name, count), "${clock(at)}, ${app.word}.$draft")
            .setSilent(Gate.inQuiet(Quiet(), hour)).setCategory(MissedCalls.MISSED).setTimeoutAfter(FollowUp.CARD_MS).setContentIntent(act(CallActions.SHEET))
            .addExtras(android.os.Bundle().apply { putInt(X_SHOWN, count) })
        if (p.number.isBlank()) {
            if (open != null) b.addAction(0, openLabel(app), act(CallActions.OPEN))
            b.addAction(0, "Add number", act(CallActions.NUMBER))
        } else b.addAction(0, "Text", act(CallActions.TEXT)).addAction(0, "Call back", act(CallActions.BACK))
        post(ctx, TAG_MISSED, p.id, b.addAction(0, "Remind me", act(CallActions.REMIND)))
    }

    fun openLabel(app: CallApp) = if (app == CallApp.Phone) "Open phone" else "Open WhatsApp"

    fun reminder(ctx: Context, p: CallPerson) {
        val b = base(ctx, "Call ${p.name} back", "You asked to be reminded.").setCategory(NotificationCompat.CATEGORY_REMINDER)
        if (p.number.isNotBlank()) {
            val back = CallActions.pending(ctx, CallActions.BACK, p.id, CallApp.Phone, 1, 0, null)
            b.setContentIntent(back).addAction(0, "Call back", back)
        }
        post(ctx, TAG_REMIND, p.id, b.addAction(0, "1 hour", CallAlarms.broadcast(ctx, CallAlarms.SNOOZE, p.id)).addAction(0, "Done", CallAlarms.broadcast(ctx, CallAlarms.DONE, p.id)))
    }

    fun endMissed(ctx: Context, id: String) = NotificationManagerCompat.from(ctx).cancel(TAG_MISSED, nid(id))
    fun endReminder(ctx: Context, id: String) = NotificationManagerCompat.from(ctx).cancel(TAG_REMIND, nid(id))
}

/** The hold alarm, the reminder alarm, the two reminder buttons that open nothing, and the restart. */
class CallReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, i: Intent) {
        val id = i.data?.schemeSpecificPart.orEmpty()
        when (i.action) {
            CallAlarms.HOLD -> FollowUps.due(ctx, id)
            CallAlarms.REMIND -> Reminders.due(ctx, id)
            CallAlarms.SNOOZE -> { CallCards.endReminder(ctx, id); CallStore.get(ctx).person(id)?.let { Reminders.set(ctx, it, System.currentTimeMillis() + 3_600_000L) } }
            CallAlarms.DONE -> CallCards.endReminder(ctx, id)
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED, AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED -> Reminders.restore(ctx)
        }
    }
}
