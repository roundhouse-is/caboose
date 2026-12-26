package app.caboose.parcel

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import app.caboose.R
import app.caboose.actions.DayDesk
import app.caboose.remind.Reminders
import app.caboose.surfaces.ActionReceiver
import app.caboose.surfaces.Links
import app.caboose.work.Notif
import app.caboose.surfaces.Pile
import app.caboose.surfaces.Place
import app.caboose.work.Scheduler
import app.caboose.surfaces.Shade
import app.caboose.widget.WidgetSync
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.ZonedDateTime

/** Shows the notices of [ParcelPlan], two at most for each parcel, and plans one alarm for the next. Every change of the parcels and of the clock calls [run]. */
object ParcelWatch {
    const val ACTION_DUE = "app.caboose.PARCEL_DUE"
    const val ACTION_PICKED = "app.caboose.PARCEL_PICKED"
    const val ACTION_UNDO = "app.caboose.PARCEL_UNDO"
    const val TAG = "parcel"
    private const val ID = "parcel"
    /** One that could not ring in time, since the phone was off, still says what it has to for this long. */
    private const val LATE_HOURS = 3L
    private const val UNDO_MS = 120_000L
    private val turn = Mutex()

    fun now(): ZonedDateTime = DayDesk.now()

    suspend fun run(ctx: Context, now: ZonedDateTime = now()) {
        runCatching { WidgetSync.render(ctx) }
        val rang = turn.withLock { look(ctx, now) }
        if (rang.isNotEmpty()) ParcelDesk.change(ctx, now) { l -> l.map { p -> rang[p.id]?.let { p.copy(told = p.told + it) } ?: p } }
    }

    private fun look(ctx: Context, now: ZonedDateTime): Map<String, String> {
        val all = ParcelDesk.all(ctx); val region = ParcelDesk.region; val at = now.toLocalDateTime(); val rang = HashMap<String, String>()
        val nm = ctx.getSystemService(android.app.NotificationManager::class.java)
        val open = all.associate { it.id.hashCode() to it }
        nm.activeNotifications.orEmpty().filter { it.tag == TAG }.forEach { n -> val p = open[n.id]; if (p == null || p.state != Parcel.WAITING && n.notification.extras.getString("$TAG.state") != p.state) Shade.cancel(ctx, Pile.alone("$TAG:${n.id}"), n.id, TAG) }
        if (!Reminders.canShow(ctx)) { alarm(ctx, null); return rang }
        var next: java.time.LocalDateTime? = null
        for (p in all) for (n in ParcelPlan.notices(p, region, now.zone)) {
            if (n.key in p.told) continue
            if (n.at > at) { next = listOfNotNull(next, n.at).min(); continue }
            if (n.at.plusHours(LATE_HOURS) < at || ParcelPlan.phase(p, at, region, now.zone).let { it != ParcelPlan.WAITING && it != ParcelPlan.LAST }) continue
            if (show(ctx, p, now)) rang[p.id] = n.key
        }
        alarm(ctx, next?.atZone(now.zone))
        return rang
    }

    private fun act(ctx: Context, action: String, p: String) = PendingIntent.getBroadcast(ctx, p.hashCode(), Intent(ctx, ActionReceiver::class.java).setAction(action).putExtra(ID, p), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    private fun alarm(ctx: Context, at: ZonedDateTime?) {
        val am = ctx.getSystemService(AlarmManager::class.java); val due = act(ctx, ACTION_DUE, ""); val ms = at?.toInstant()?.toEpochMilli()
        if (ms == null) { am.cancel(due); return }
        if (Scheduler.canExact(ctx)) try { am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, ms, due); return } catch (_: SecurityException) { }
        am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, ms, due)
    }

    private fun builder(ctx: Context) = NotificationCompat.Builder(ctx, Notif.CH_REMIND).setSmallIcon(R.drawable.ic_stat_caboose)
    private fun button(label: String, to: PendingIntent) = NotificationCompat.Action.Builder(0, label, to).setAuthenticationRequired(true).build()
    private fun show(ctx: Context, p: Parcel, now: ZonedDateTime): Boolean {
        val s = ParcelPlan.said(p, now.toLocalDateTime(), ParcelDesk.region, now.zone); val id = p.id.hashCode()
        val b = builder(ctx).setContentTitle(s.title).setContentText(s.text).setStyle(NotificationCompat.BigTextStyle().bigText(s.text)).setCategory(NotificationCompat.CATEGORY_REMINDER).setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true).setVisibility(NotificationCompat.VISIBILITY_PRIVATE).setPublicVersion(builder(ctx).setShowWhen(false).setContentTitle(s.lockedTitle).setContentText(s.lockedText).build())
            .setContentIntent(Links.pending(ctx, "$TAG:${p.id}".hashCode(), Links.of(Place.Parcel(p.id))))
            .addAction(button(ParcelPlan.show(p), Links.pending(ctx, "$TAG:code:${p.id}".hashCode(), Links.of(Place.Parcel(p.id, code = true)))))
            .addAction(button("Picked up", act(ctx, ACTION_PICKED, p.id)))
        return Shade.post(ctx, Pile.alone("$TAG:$id"), id, b, tag = TAG)
    }

    suspend fun answer(ctx: Context, intent: Intent) {
        val id = intent.getStringExtra(ID).orEmpty()
        when (intent.action) {
            ACTION_PICKED -> { ParcelDesk.say(ctx, id, Parcel.PICKED) ?: return; val n = id.hashCode()
                Shade.post(ctx, Pile.alone("$TAG:$n"), n, builder(ctx).setContentTitle("Picked up").setSilent(true).setTimeoutAfter(UNDO_MS).setAutoCancel(true).setVisibility(NotificationCompat.VISIBILITY_PRIVATE).setPublicVersion(builder(ctx).setContentTitle("Picked up").build())
                    .setContentIntent(Links.pending(ctx, "$TAG:$id".hashCode(), Links.of(Place.Parcel(id)))).addExtras(android.os.Bundle().apply { putString("$TAG.state", Parcel.PICKED) }).addAction(button("Undo", act(ctx, ACTION_UNDO, id))), tag = TAG) }
            ACTION_UNDO -> { Shade.cancel(ctx, Pile.alone("$TAG:${id.hashCode()}"), id.hashCode(), TAG); ParcelDesk.back(ctx, id) }
            else -> run(ctx)
        }
    }
}
