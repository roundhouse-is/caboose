package app.caboose.surfaces

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.os.Bundle
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import app.caboose.R
import app.caboose.messages.MsgNotif
import app.caboose.work.Notif

/** Notices that are folded into one row, and where they are listed. [title] is what the row says where only its name may show. */
class Pile private constructor(val key: String, val title: String, val listed: (Context, Int, String) -> PendingIntent) {
    companion object {
        val Mail = Pile("mail", "Mail") { ctx, code, box -> Links.mail(ctx, code, box) }
        val Replies = Pile("replies", "Reply help") { ctx, code, _ -> MsgNotif.log(ctx, code) }
        val Timetable = Pile("timetable", "Timetable") { ctx, code, _ -> Links.timetable(ctx, code) }
        /** For a notice that is never folded with others, because it has buttons or leads to a chat of its own. */
        fun alone(key: String) = Pile(key, "Caboose") { ctx, code, _ -> Links.app(ctx, code) }
    }
}

/**
 * Notices under a row of our own. Android folds loose notices of one app into a row by itself, where the buttons are gone and a tap only opens
 * the app. Since Android 16 it does so with a group that has no such row, too. A tap on ours leads to the one thing all of them are about,
 * else to the place where they are listed. A row over a single notice is not seen.
 */
object Shade {
    private fun row(pile: Pile) = "row:${pile.key}"
    private const val SPOT = "app.caboose.spot"

    /** What a notice is about: [about] is one mail or chat, [box] the mailbox, or blank. */
    data class Spot(val about: String, val box: String = "")
    sealed interface Lead { data class One(val about: String) : Lead; data class Listed(val box: String) : Lead }

    /** Where a tap on the folded row goes. */
    fun lead(spots: List<Spot>): Lead = spots.map { it.about }.distinct().singleOrNull()?.let { Lead.One(it) } ?: Lead.Listed(spots.map { it.box }.distinct().singleOrNull().orEmpty())

    /** When the last of them goes by itself, as a time from now. 0 when one stays. [ends]: for each notice the milliseconds it has left, or 0. */
    fun stays(ends: List<Long>): Long = if (ends.any { it <= 0 }) 0 else ends.max()

    /** The lines of a folded row, from (title, line) of each notice, newest first. Android shows no more than [ROW_LINES]. */
    fun summary(said: List<Pair<String, String>>): List<String> =
        said.take(ROW_LINES).map { (t, l) -> listOf(t, l).filter { it.isNotBlank() }.joinToString(": ") }.filter { it.isNotBlank() }
    private const val ROW_LINES = 5

    private data class Child(val tag: String?, val id: Int, val n: Notification, val left: Long)

    private fun children(ctx: Context, pile: Pile): List<Child> = ctx.getSystemService(NotificationManager::class.java).activeNotifications.orEmpty()
        .filter { it.tag != row(pile) && it.notification.group == pile.key }.map { Child(it.tag, it.id, it.notification, left(it.notification, System.currentTimeMillis() - it.postTime)) }

    private fun left(n: Notification, age: Long) = if (n.timeoutAfter <= 0) 0 else (n.timeoutAfter - age).coerceAtLeast(1)

    /** False when Caboose may not post. */
    fun post(ctx: Context, pile: Pile, id: Int, b: NotificationCompat.Builder, spot: Spot = Spot(pile.key), tag: String? = null): Boolean {
        if (!Notif.canPost(ctx)) return false
        val n = b.setGroup(pile.key).addExtras(Bundle().apply { putString(SPOT, spot.about); putString("$SPOT.box", spot.box) }).build()
        try { NotificationManagerCompat.from(ctx).notify(tag, id, n) } catch (_: SecurityException) { return false }
        top(ctx, pile, children(ctx, pile).filter { it.id != id || it.tag != tag } + Child(tag, id, n, left(n, 0)))
        return true
    }

    /** Takes a notice back, and the row over it when it was the last one. Android takes neither with the other. */
    fun cancel(ctx: Context, pile: Pile, id: Int, tag: String? = null) {
        NotificationManagerCompat.from(ctx).cancel(tag, id)
        top(ctx, pile, children(ctx, pile).filter { it.id != id || it.tag != tag })
    }

    @SuppressLint("MissingPermission")
    private fun top(ctx: Context, pile: Pile, all: List<Child>) {
        val nm = NotificationManagerCompat.from(ctx)
        if (all.isEmpty()) { nm.cancel(row(pile), 0); return }
        val lead = lead(all.map { Spot(it.n.extras.getString(SPOT).orEmpty(), it.n.extras.getString("$SPOT.box").orEmpty()) })
        val open = (if (lead is Lead.One) all.last().n.contentIntent else null) ?: pile.listed(ctx, row(pile).hashCode(), (lead as? Lead.Listed)?.box.orEmpty())
        val b = NotificationCompat.Builder(ctx, all.last().n.channelId).setSmallIcon(R.drawable.ic_stat_caboose).setContentTitle(pile.title).setGroup(pile.key).setGroupSummary(true)
            // The notices make the sound. This row only holds them.
            .setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_CHILDREN).setOnlyAlertOnce(true).setContentIntent(open)
            // With the row all of them go. A list does not open any of them, so there they stay, and so does one with buttons.
            .setAutoCancel(lead is Lead.One && all.all { it.n.flags and Notification.FLAG_AUTO_CANCEL != 0 })
        stays(all.map { it.left }).let { if (it > 0) b.setTimeoutAfter(it) }
        // What the row says where Android shows it folded: a line for each notice, newest first. A locked phone hides it as it hides the most private of them.
        val said = all.reversed().map { it.n.extras.let { e -> e.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty() to e.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty() } }
        summary(said).let { b.setContentText(it.firstOrNull()).setStyle(NotificationCompat.InboxStyle().also { st -> it.forEach(st::addLine) }) }
        b.setNumber(all.size).setVisibility(all.minOf { it.n.visibility })
        try { nm.notify(row(pile), 0, b.build()) } catch (_: SecurityException) { }
    }
}
