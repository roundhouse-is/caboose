package app.caboose.remind

import android.app.AlarmManager
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.room.*
import app.caboose.R
import app.caboose.agent.Builtins
import app.caboose.agent.ToolEnv
import app.caboose.cards.FactCard
import app.caboose.data.AppDb
import app.caboose.mail.MailText
import app.caboose.net.RhException
import app.caboose.surfaces.ActionReceiver
import app.caboose.surfaces.Links
import app.caboose.surfaces.NoticeText
import app.caboose.surfaces.Pile
import app.caboose.surfaces.Plan
import app.caboose.surfaces.Shade
import app.caboose.work.Notif
import app.caboose.work.Scheduler
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Words and a time. It needs no model and no server. [shownAt] is when its notice came, 0 before that. Done deletes the row. */
@Entity(tableName = "reminders")
@Serializable
data class PlainReminder(@PrimaryKey(autoGenerate = true) val id: Long = 0, val text: String, val at: Long, val shownAt: Long = 0)

@Dao
interface ReminderDao {
    @Query("SELECT * FROM reminders ORDER BY at, id") fun all(): Flow<List<PlainReminder>>
    @Query("SELECT * FROM reminders ORDER BY at, id") suspend fun allOnce(): List<PlainReminder>
    @Query("SELECT * FROM reminders WHERE at >= :from AND at < :to ORDER BY at, id") suspend fun between(from: Long, to: Long): List<PlainReminder>
    @Query("SELECT * FROM reminders WHERE id = :id") suspend fun one(id: Long): PlainReminder?
    @Insert suspend fun insert(r: PlainReminder): Long
    @Query("DELETE FROM reminders WHERE id = :id") suspend fun delete(id: Long)
    @Query("DELETE FROM reminders") suspend fun clear()
    /** 1 for the first caller after its time, so that the alarm and a start of the app do not both ring. */
    @Query("UPDATE reminders SET shownAt = :now WHERE id = :id AND shownAt = 0 AND at <= :now") suspend fun claim(id: Long, now: Long): Int
    @Query("UPDATE reminders SET at = :at, shownAt = 0 WHERE id = :id") suspend fun move(id: Long, at: Long)
    @Query("UPDATE reminders SET text = :text, at = :at, shownAt = 0 WHERE id = :id") suspend fun change(id: Long, text: String, at: Long): Int
}

/** The 12 to 13 migration. Matches what Room generates for [PlainReminder]. */
internal val MIGRATION_12_13 = listOf("CREATE TABLE IF NOT EXISTS `reminders` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `text` TEXT NOT NULL, `at` INTEGER NOT NULL, `shownAt` INTEGER NOT NULL)")

/** A plain reminder: an alarm of Android, a notice with Done and Later, and a row in the Timetable. See docs/architecture/scheduling.md. */
object Reminders {
    const val NAME = "reminder_add"
    const val LABEL = "reminder.add"
    const val ACTION_DUE = "app.caboose.REMINDER_DUE"
    const val ACTION_DONE = "app.caboose.REMINDER_DONE"
    /** **I paid it** on the notice of a bill, which does more than end the reminder. */
    const val ACTION_PAID = "app.caboose.REMINDER_PAID"
    const val ACTION_LATER = "app.caboose.REMINDER_LATER"
    const val EXTRA_ID = "reminder"
    private const val TAG = "reminder"
    private const val MAX_TEXT = 300

    private val stamp = DateTimeFormatter.ofPattern("EEE d MMM yyyy, HH:mm", Locale.ENGLISH)
    private val ampm = DateTimeFormatter.ofPattern("h:mm a", Locale.ENGLISH)
    private val replyTime = Regex("(?<![\\d:.+-])(?:(\\d{1,2})(?::(\\d{2}))?\\s*([ap])(\\.m\\.|m)(?![\\p{L}\\d:])|(\\d{1,2}):(\\d{2})(?::\\d{2})?(?![\\d:]|\\s*[ap](?:\\.m\\.|m)(?![\\p{L}\\d:])))", RegexOption.IGNORE_CASE)
    fun time(at: Long, z: ZoneId = ZoneId.systemDefault()): String = stamp.format(Instant.ofEpochMilli(at).atZone(z))
    internal fun clock12(at: Long, z: ZoneId = ZoneId.systemDefault()): String = ampm.format(Instant.ofEpochMilli(at).atZone(z))
    internal fun saidTime(at: Long, z: ZoneId = ZoneId.systemDefault()): String = "${time(at, z)} (${clock12(at, z)})"

    /**
     * Fixes a single opposite-half-of-day time mention matching a reminder's clock face, e.g. "9 PM" or "21:00" for 09:00.
     * Returns null when multiple times are mentioned or when the hour/minute does not match the reminder.
     */
    internal fun fixMeridiem(answer: String, hour: Int, minute: Int): String? {
        val m = replyTime.findAll(answer).toList().singleOrNull() ?: return null
        val g = m.groupValues
        val expectedFace = if (hour % 12 == 0) 12 else hour % 12
        val expectedPm = hour >= 12
        if (g[1].isNotEmpty()) {
            val h = g[1].toIntOrNull() ?: return null
            val min = if (g[2].isEmpty()) 0 else g[2].toIntOrNull() ?: return null
            val isPm = g[3].equals("p", ignoreCase = true)
            if (h != expectedFace || min != minute || isPm == expectedPm) return null
            val flipped = if (g[3][0].isUpperCase()) (if (expectedPm) 'P' else 'A') else (if (expectedPm) 'p' else 'a')
            val at = m.groups[3]!!.range.first
            return answer.replaceRange(at, at + 1, flipped.toString())
        }
        val h24 = g[5].toIntOrNull() ?: return null
        val min = g[6].toIntOrNull() ?: return null
        if (h24 != (hour + 12) % 24 || min != minute) return null
        return answer.replaceRange(m.range, "%02d:%02d".format(Locale.ENGLISH, hour, minute))
    }

    private fun JsonObject.word(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull.orEmpty().trim()

    fun of(a: JsonObject, now: Long, z: ZoneId = ZoneId.systemDefault()): PlainReminder {
        val text = MailText.clean(a.word("title")).replace(Regex("\\s+"), " ").trim().take(MAX_TEXT).ifEmpty { throw RhException("A reminder needs words.") }
        val due = a.word("due").replace(' ', 'T')
        // A date alone would ring at midnight.
        if (runCatching { java.time.LocalDate.parse(due) }.isSuccess) throw RhException("Give a time of day too. Ask the user when, if they did not say.")
        val at = Builtins.parseTime(due, z)
        if (at <= now) throw RhException("${time(at, z)} is over already.")
        return PlainReminder(text = text, at = at)
    }

    /** When the call [a] is due on the clock of the phone, or null when it names no time. */
    fun due(a: JsonObject, z: ZoneId = ZoneId.systemDefault()): java.time.LocalDateTime? = runCatching { Instant.ofEpochMilli(of(a, 0, z).at).atZone(z).toLocalDateTime() }.getOrNull()

    fun summary(a: JsonObject, notice: String = "Caboose shows a notice then."): String =
        runCatching { of(a, 0) }.map { r -> (ReminderChange.old(a)?.let { "Change the reminder: ${r.text}\n${time(it.at)}\nto ${time(r.at)}" } ?: "Remind you: ${r.text}\n${time(r.at)}") + "\n$notice" }.getOrDefault("Remind you: ${a.word("title").take(MAX_TEXT)}\n$notice")

    /** Not the database of the chat: that of a temporary one is gone when the reminder is due. */
    private fun dao(ctx: Context) = AppDb.get(ctx).reminders()

    /** Plans it and gives its id, which [done] takes. */
    suspend fun add(ctx: Context, r: PlainReminder): Long = dao(ctx).insert(r).also { arm(ctx, r.copy(id = it)) }

    /** Gives a reminder other words and another time. False when it is gone. */
    suspend fun change(ctx: Context, id: Long, text: String, at: Long): Boolean {
        if (dao(ctx).change(id, text, at) == 0) return false
        hide(ctx, id); arm(ctx, PlainReminder(id, text, at)); return true
    }

    /** The reminder [id] when it is still the one with the words [text]: on another phone the number can belong to another one. */
    suspend fun held(ctx: Context, id: Long, text: String): PlainReminder? = dao(ctx).one(id)?.takeIf { it.text == text }

    /** An open reminder already matching [r] on title (case-insensitive) and due time. */
    suspend fun same(ctx: Context, r: PlainReminder): PlainReminder? =
        dao(ctx).allOnce().firstOrNull { it.shownAt == 0L && it.at == r.at && it.text.equals(r.text, ignoreCase = true) }

    suspend fun run(a: JsonObject, env: ToolEnv): String {
        val now = System.currentTimeMillis(); val r = of(a, now)
        val old = ReminderChange.old(a)?.takeIf { held(env.ctx, it.id, it.text) != null && change(env.ctx, it.id, r.text, r.at) }
        // The same words at the same time are the same reminder. A run that was stopped just after it had set one asks for it again.
        val id = old?.id ?: same(env.ctx, r)?.also { arm(env.ctx, it) }?.id ?: add(env.ctx, r)
        env.draw(FactCard(FactCard.REMINDER, at = now, title = r.text, ref = "$id", due = r.at, state = if (old == null) FactCard.SET else FactCard.CHANGED, was = old?.at ?: 0, had = old?.text.orEmpty()))
        return (if (old == null) "Reminder set for ${saidTime(r.at)}: ${r.text}" else "Reminder changed from ${saidTime(old.at)} to ${saidTime(r.at)}: ${r.text}. There is one reminder, not two.") + (if (Scheduler.canExact(env.ctx)) "" else "\nIt can come a few minutes late: Android has not allowed Caboose exact alarms. The user can allow them in the Timetable.") +
            if (canShow(env.ctx)) "" else "\nAndroid does not let Caboose show notices yet. Tell the user to allow them, or this stays silent."
    }

    fun canShow(ctx: Context) = Notif.canPost(ctx) && NotificationManagerCompat.from(ctx).areNotificationsEnabled() &&
        ctx.getSystemService(NotificationManager::class.java).getNotificationChannel(Notif.CH_REMIND)?.importance != NotificationManager.IMPORTANCE_NONE

    private fun act(ctx: Context, action: String, id: Long) = PendingIntent.getBroadcast(ctx, id.toInt(), Intent(ctx, ActionReceiver::class.java).setAction(action).putExtra(EXTRA_ID, id), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    /** Both kinds of alarm also ring in Doze. The inexact one needs no permission and can be some minutes late. */
    private fun arm(ctx: Context, r: PlainReminder) {
        val am = ctx.getSystemService(AlarmManager::class.java); val due = act(ctx, ACTION_DUE, r.id)
        if (Scheduler.canExact(ctx)) try { am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, r.at, due); return } catch (_: SecurityException) { }
        am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, r.at, due)
    }

    suspend fun due(ctx: Context, id: Long) {
        val r = dao(ctx).one(id) ?: return
        // One of a bill that is paid stays unsaid, and is there again when the bill is open again.
        if (id in app.caboose.folders.BillPaid.quiet(AppDb.get(ctx))) return
        if (dao(ctx).claim(id, System.currentTimeMillis()) == 1) show(ctx, r, quiet = false)
        // The clock of the phone was set back after the alarm was planned.
        else if (r.shownAt == 0L) arm(ctx, r)
    }

    /** Alarms do not survive a restart, an update or a forced stop. [again]: notices went too, so those without an answer come back without a sound. */
    suspend fun restore(ctx: Context, again: Boolean) { val quiet = app.caboose.folders.BillPaid.quiet(AppDb.get(ctx)); dao(ctx).allOnce().forEach { r ->
        if (r.shownAt > 0) { if (again && r.id !in quiet) show(ctx, r, quiet = true) } else if (r.at <= System.currentTimeMillis()) due(ctx, r.id) else arm(ctx, r)
    } }

    /** Takes the notices of bills down that are paid now. */
    suspend fun hush(ctx: Context) = app.caboose.folders.BillPaid.quiet(AppDb.get(ctx)).forEach { if ((dao(ctx).one(it)?.shownAt ?: 0L) > 0L) hide(ctx, it) }

    /** Done, and also what deleting one does. */
    suspend fun done(ctx: Context, id: Long) { ctx.getSystemService(AlarmManager::class.java).cancel(act(ctx, ACTION_DUE, id)); dao(ctx).delete(id); hide(ctx, id) }

    /** The person is done with what it is about. The other notice of the same step of a letter goes too. */
    suspend fun finish(ctx: Context, id: Long) { app.caboose.letters.LetterKeep.done(ctx, id); done(ctx, id) }

    suspend fun later(ctx: Context, id: Long) {
        val at = Plan.snoozeAt(System.currentTimeMillis()); hide(ctx, id)
        dao(ctx).move(id, at); dao(ctx).one(id)?.let { arm(ctx, it) }
    }

    /** Those of a backup take the place of those on the phone. */
    suspend fun replace(ctx: Context, all: List<PlainReminder>) { dao(ctx).allOnce().forEach { done(ctx, it.id) }; all.forEach { dao(ctx).insert(it) }; restore(ctx, again = true) }

    private fun pile(id: Long) = Pile.alone("$TAG:$id")
    private fun hide(ctx: Context, id: Long) = Shade.cancel(ctx, pile(id), id.toInt(), TAG)

    private suspend fun show(ctx: Context, r: PlainReminder, quiet: Boolean) {
        val words = app.caboose.bills.BillTold.words(ctx, setOf(r.id), java.time.LocalDate.now())[r.id] ?: r.text
        // "Done" can mean "seen", and a bill that is still to pay would be gone.
        val end = if (app.caboose.bills.BillTold.reminded(ctx, r.id) != null) "I paid it" to ACTION_PAID else "Done" to ACTION_DONE
        fun b() = NotificationCompat.Builder(ctx, Notif.CH_REMIND).setSmallIcon(R.drawable.ic_stat_caboose).setContentTitle("Reminder").setWhen(r.at).setShowWhen(true)
        Shade.post(ctx, pile(r.id), r.id.toInt(), b().setContentText(NoticeText.line(words)).setStyle(NotificationCompat.BigTextStyle().bigText(NoticeText.styled(words)))
            .setCategory(NotificationCompat.CATEGORY_REMINDER).setPriority(NotificationCompat.PRIORITY_HIGH).setSilent(quiet)
            // What it says is private, that there is one is not.
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE).setPublicVersion(b().setContentText("Unlock to read it").build())
            .setContentIntent(Links.timetable(ctx, "$TAG:${r.id}".hashCode()))
            .addAction(0, end.first, act(ctx, end.second, r.id)).addAction(0, "Later", act(ctx, ACTION_LATER, r.id)), tag = TAG)
    }
}
