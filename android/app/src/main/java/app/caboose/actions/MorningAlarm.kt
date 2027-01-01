package app.caboose.actions

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import app.caboose.R
import app.caboose.data.AppDb
import app.caboose.folders.Folder
import app.caboose.folders.FolderCare
import app.caboose.folders.FolderDesk
import app.caboose.folders.FolderRemind
import app.caboose.folders.FolderWatch
import app.caboose.remind.Reminders
import app.caboose.surfaces.ActionReceiver
import app.caboose.surfaces.Links
import app.caboose.surfaces.NoticeText
import app.caboose.surfaces.Pile
import app.caboose.surfaces.Shade
import app.caboose.work.Notif
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZonedDateTime

/** The one notice of the morning for what would cost something if it waited longer, led by the most urgent thing. Timed reminders keep their own. See docs/architecture/scheduling.md. */
object MorningAlarm {
    const val ACTION_DONE = "app.caboose.MORNING_DONE"
    const val ACTION_LATER = "app.caboose.MORNING_LATER"
    const val ACTION_GONE = "app.caboose.MORNING_GONE"
    private const val TAG = "morning"
    private const val ID = 8401
    private val json = Json { ignoreUnknownKeys = true }
    private fun pile() = Pile.alone(TAG)

    /** [quiet]: it was there before, so nobody has to be called for it. */
    fun buildNotification(ctx: Context, g: MorningGathered, quiet: Boolean = false): NotificationCompat.Builder {
        fun base() = NotificationCompat.Builder(ctx, Notif.CH_REMIND).setSmallIcon(R.drawable.ic_stat_caboose)
        fun act(action: String) = PendingIntent.getBroadcast(ctx, ID, Intent(ctx, ActionReceiver::class.java).setAction(action), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val one = g.items.singleOrNull()
        val hasWatch = g.items.any { it.id.startsWith("watch:") }
        val lockedTitle = if (hasWatch) app.caboose.watch.WatchNoticePolicy.LOCKED_TITLE else g.lockedTitle
        val lockedBody = if (hasWatch) app.caboose.watch.WatchNoticePolicy.LOCKED_TEXT else g.lockedBody
        val b = base().setContentTitle(g.title)
            .setContentText(NoticeText.line(g.closed))
            .setStyle(NotificationCompat.BigTextStyle().bigText(NoticeText.styled(g.body)))
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setNumber(g.count)
            .setSilent(quiet)
            .setAutoCancel(true)
            .setDeleteIntent(act(ACTION_GONE))
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(base().setContentTitle(lockedTitle).setContentText(lockedBody).build())
            .setContentIntent(one?.link?.ifEmpty { null }?.let { Links.pending(ctx, ID, it) } ?: Links.timetable(ctx, ID))
        one?.let(::button)?.let { b.addAction(0, it, act(ACTION_DONE)) }
        return b.addAction(0, "Later", act(ACTION_LATER))
    }

    /** What the person can say of the one thing [c] of a notice, or null when it is answered on its page. */
    internal fun button(c: MorningCandidate): String? = when {
        c.health.isNotEmpty() -> null
        c.id.startsWith("letter:") || c.id.startsWith("shop:asks:") -> "Done"
        c.id.startsWith("bill:") -> "I paid it"
        c.id.startsWith("shop:return:") -> "Keeping it"
        else -> null
    }

    /** [folders]: those whose things are in the gathered notice. [waits]: how many things can wait, for a folder that speaks alone. */
    class Said(val folders: Set<Long> = emptySet(), val waits: Int = 0)

    /** Posts the notice of the morning when something in it is news, once a day and never in the quiet hours, and in the evening what was moved there. */
    suspend fun gatherForFolders(ctx: Context, open: List<Folder>, outIds: List<Int>, now: ZonedDateTime = ZonedDateTime.now()): Said {
        val today = now.toLocalDate()
        if (!Reminders.canShow(ctx) || FolderRemind.asleep(now)) return Said()
        val said = said(ctx)
        val alreadyWatchSaid = watchSaidKeys(ctx, today)
        val db = AppDb.get(ctx)
        val candidates = ActionsStore.morningCandidates(ctx, db, now).filterNot { it.id in alreadyWatchSaid }
        val plan = MorningNotice.plan(candidates, today, evening = said.day == "$today")
        val g = plan.gathered?.takeIf { MorningNotice.speaks(it, said, today) } ?: return Said(waits = plan.waits)
        val care = FolderCare(FolderDesk.work(ctx))
        val gatheredFolders = HashSet<Long>()
        val marks = ArrayList<Triple<Long, List<String>, Boolean>>()
        val inMorning = g.items.map { it.id }.toSet()
        for (f in open) {
            if (f.id.toInt() in outIds) continue
            val shown = inMorning.filter { it.startsWith("folder:${f.id}:") }.map { it.removePrefix("folder:${f.id}:") }.toSet()
            if (shown.isEmpty()) continue
            val notice = care.notice(f.id, out = false, mark = false) ?: continue
            val picked = notice.keys.filter { it in shown }
            if (picked.isEmpty()) continue
            val keys = care.together(f.id, picked).toList()
            if (keys.isEmpty()) continue
            val whole = notice.keys.all { it in keys }
            if (whole) gatheredFolders += f.id
            marks += Triple(f.id, keys, whole)
        }
        if (!Shade.post(ctx, pile(), ID, buildNotification(ctx, g), tag = TAG)) return Said(waits = plan.waits)
        keep(ctx, MorningNotice.said(g, today, said))
        for ((id, keys, whole) in marks) care.mark(id, keys, whole)
        markWatchEventsNotified(db, inMorning, now.toInstant().toEpochMilli())
        return Said(gatheredFolders, plan.waits)
    }

    /** Marks watch events spoken in [spokenKeys] as notified so they do not repeat on later days. */
    internal suspend fun markWatchEventsNotified(db: AppDb, spokenKeys: Set<String>, atMs: Long): List<Long> {
        val watchKeys = spokenKeys.filterTo(HashSet()) { it.startsWith("watch:") }
        if (watchKeys.isEmpty()) return emptyList()
        val watchDao = db.watches()
        val ids = watchDao.unnotifiedEvents()
            .filter { ev ->
                val key = ev.morningKey.ifBlank {
                    app.caboose.watch.WatchNoticePolicy.morningKey(ev.watchId, ev.dedupKey.ifBlank { "${ev.id}" })
                }
                key in watchKeys
            }
            .map { it.id }
        if (ids.isNotEmpty()) watchDao.markNotified(ids, atMs)
        return ids
    }

    /**
     * The notice of today again without a sound after the phone was started anew, with what is still to do. Gives the folders that it speaks for,
     * which would each have one of their own else.
     */
    suspend fun restore(ctx: Context, now: ZonedDateTime = ZonedDateTime.now()): Set<Long> {
        val said = said(ctx); val today = now.toLocalDate(); if (said.day != "$today" || said.shown.isEmpty()) return emptySet()
        val shown = said.shown.keys.map(::about).toSet()
        // What it said is not due a second time, so it is looked up among all that is there.
        val there = ActionsStore.morningCandidates(ctx, AppDb.get(ctx), now, restored = true).filter { about(it.id) in shown }.distinctBy { about(it.id) }.map { it.copy(rings = true, own = false) }
        MorningNotice.plan(there, today).gathered?.let { Shade.post(ctx, pile(), ID, buildNotification(ctx, it, quiet = true), tag = TAG) }
        return shown.mapNotNullTo(HashSet()) { folder(it) }
    }
    private fun folder(id: String) = id.takeIf { it.startsWith("folder:") }?.split(':')?.getOrNull(1)?.toLongOrNull()
    /** The thing of the notice [id] of a candidate, whichever of its days it is said on. */
    private fun about(id: String) = id.removeSuffix(MorningNotice.AT_EVENING).let { if (folder(it) != null && ":cancel:" !in it) it.substringBeforeLast(':') else it }

    /** A button of the notice, which is about all that it shows, or its end. */
    suspend fun answer(ctx: Context, action: String) {
        val said = said(ctx); val shown = said.shown.mapKeys { it.key.removeSuffix(MorningNotice.AT_EVENING) }
        // It is not brought back after this.
        keep(ctx, said.copy(shown = emptyMap()))
        if (action == ACTION_GONE) { shown.keys.mapNotNull(::folder).toSet().forEach { id -> FolderCare(FolderDesk.work(ctx)).tell(id) { it.copy(out = emptyList()) } }; return }
        clear(ctx)
        if (action == ACTION_DONE) shown.keys.singleOrNull()?.let { id -> ActionsStore.snapshot(ctx).rows.firstOrNull { it.id == id } }?.let { ActionsStore.done(ctx, it) }
        else later(ctx, shown, LocalDateTime.now())
        FolderWatch.refresh(ctx)
    }

    private suspend fun later(ctx: Context, shown: Map<String, String>, now: LocalDateTime) {
        val (own, other) = shown.entries.partition { it.key.startsWith("folder:") && ":cancel:" !in it.key }
        for ((id, day) in other) LaterStore.set(ctx, id, MorningNotice.later(day.ifEmpty { null }?.let(LocalDate::parse), now))
        val care = FolderCare(FolderDesk.work(ctx))
        for ((folder, l) in own.map { it.key.removePrefix("folder:") }.groupBy { it.substringBefore(':') }) care.later(folder.toLongOrNull() ?: continue, l.map { it.substringAfter(':').substringBeforeLast(':') })
        ActionsStore.bump()
    }

    /** When to look again for what is of no folder: each morning while there is any of it, and at 18:00 when the person moved something there. */
    suspend fun next(ctx: Context): ZonedDateTime? {
        val now = ZonedDateTime.now(); val today = now.toLocalDate(); fun at(d: LocalDate, t: java.time.LocalTime) = d.atTime(t).atZone(now.zone)
        val evening = at(today, MorningNotice.EVENING).takeIf { it > now && LaterStore.evening(ctx, today) }
        val morning = if (ActionsStore.mayRing(ctx, today)) at(today, MorningNotice.MORNING).let { if (it > now) it else at(today.plusDays(1), MorningNotice.MORNING) } else null
        return evening ?: morning
    }

    /** Keys already notified today (shared with standing watches so an immediate ACTION never rings again). */
    fun saidKeys(ctx: Context, today: LocalDate): Set<String> {
        val s = said(ctx)
        val morning = if (s.day == "$today") s.items.keys else emptySet()
        return morning + watchSaidKeys(ctx, today)
    }

    /** Records notified watch keys for [today] without mutating [MorningSaid.day]. */
    fun markSaid(ctx: Context, keys: Set<String>, today: LocalDate) {
        if (keys.isEmpty()) return
        val prefs = kv(ctx)
        val day = "$today"
        val base = if (prefs.getString("watch_said_day", null) == day) {
            prefs.getStringSet("watch_said_keys", emptySet()).orEmpty()
        } else {
            emptySet()
        }
        prefs.edit()
            .putString("watch_said_day", day)
            .putStringSet("watch_said_keys", HashSet(base + keys))
            .apply()
    }

    private fun watchSaidKeys(ctx: Context, today: LocalDate): Set<String> {
        val prefs = kv(ctx)
        return if (prefs.getString("watch_said_day", null) == "$today") {
            HashSet(prefs.getStringSet("watch_said_keys", emptySet()).orEmpty())
        } else {
            emptySet()
        }
    }

    private fun kv(ctx: Context) = ctx.applicationContext.getSharedPreferences("morning_said", Context.MODE_PRIVATE)
    private fun said(ctx: Context): MorningSaid = kv(ctx).getString("said", null)?.let { runCatching { json.decodeFromString<MorningSaid>(it) }.getOrNull() } ?: MorningSaid()
    private fun keep(ctx: Context, said: MorningSaid) = kv(ctx).edit().putString("said", Json.encodeToString(said)).apply()

    fun clear(ctx: Context) {
        Shade.cancel(ctx, pile(), ID, TAG)
    }
}
