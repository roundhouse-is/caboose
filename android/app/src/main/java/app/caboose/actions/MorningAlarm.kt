package app.caboose.actions

import android.content.Context
import androidx.core.app.NotificationCompat
import app.caboose.R
import app.caboose.data.AppDb
import app.caboose.folders.Folder
import app.caboose.folders.FolderCare
import app.caboose.folders.FolderDesk
import app.caboose.folders.FolderRemind
import app.caboose.remind.Reminders
import app.caboose.surfaces.Links
import app.caboose.surfaces.NoticeText
import app.caboose.surfaces.Pile
import app.caboose.surfaces.Shade
import app.caboose.work.Notif
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.time.ZonedDateTime

/** Gathers the day's morning reminders into one notification ("3 things for you"), keeping timed reminders separate. */
object MorningAlarm {
    private const val TAG = "morning"
    private const val ID = 8401
    private fun pile() = Pile.alone(TAG)

    fun buildNotification(ctx: Context, g: MorningGathered): NotificationCompat.Builder {
        fun base() = NotificationCompat.Builder(ctx, Notif.CH_REMIND)
            .setSmallIcon(R.drawable.ic_stat_caboose)
            .setContentTitle(g.title)
        return base()
            .setContentText(NoticeText.line(g.body))
            .setStyle(NotificationCompat.BigTextStyle().bigText(NoticeText.styled(g.body)))
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setNumber(g.count)
            .setAutoCancel(true)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(base().setContentTitle(g.lockedTitle).setContentText(g.lockedBody).build())
            .setContentIntent(Links.timetable(ctx, ID))
    }

    /** Posts one gathered morning notice if 2+ morning items are due today, or one gift is the only one, and one of them is news, once a day and never in the quiet hours, returning folder IDs whose morning nudges were gathered. */
    suspend fun gatherForFolders(ctx: Context, open: List<Folder>, looked: Set<Long>, outIds: List<Int>): Set<Long> {
        if (!Reminders.canShow(ctx)) return emptySet()
        val now = ZonedDateTime.now()
        val said = said(ctx)
        if (FolderRemind.asleep(now) || said.day == now.toLocalDate().toString()) return emptySet()
        val db = AppDb.get(ctx)
        val candidates = ActionsStore.morningCandidates(ctx, db, now, looked = looked)
        val plan = MorningNotice.plan(candidates, now.toLocalDate())
        val g = plan.gathered ?: plan.separate.singleOrNull { it.alone != null }?.let(MorningNotice::solo) ?: return emptySet()
        if (!MorningNotice.speaks(g, said, now.toLocalDate())) return emptySet()
        val care = FolderCare(FolderDesk.work(ctx))
        val gatheredFolders = HashSet<Long>()
        val marks = ArrayList<Triple<Long, List<String>, Boolean>>()
        val inMorning = g.items.map { it.id }.toSet()
        for (f in open) {
            if (f.id.toInt() in outIds) continue
            val shown = inMorning.filter { it.startsWith("folder:${f.id}:") }.map { it.removePrefix("folder:${f.id}:") }.toSet()
            if (shown.isEmpty()) continue
            val notice = care.notice(f.id, f.id in looked, out = false, mark = false) ?: continue
            val picked = notice.keys.filter { it in shown }
            if (picked.isEmpty()) continue
            val keys = care.together(f.id, picked).toList()
            if (keys.isEmpty()) continue
            val whole = notice.keys.all { it in keys }
            if (whole) gatheredFolders += f.id
            marks += Triple(f.id, keys, whole)
        }
        if (!Shade.post(ctx, pile(), ID, buildNotification(ctx, g), tag = TAG)) return emptySet()
        keep(ctx, MorningNotice.said(g, now.toLocalDate()))
        for ((id, keys, whole) in marks) care.mark(id, keys, whole)
        return gatheredFolders
    }

    private fun kv(ctx: Context) = ctx.applicationContext.getSharedPreferences("morning_said", Context.MODE_PRIVATE)
    private fun said(ctx: Context): MorningSaid = kv(ctx).getString("said", null)?.let { runCatching { Json.decodeFromString<MorningSaid>(it) }.getOrNull() } ?: MorningSaid()
    private fun keep(ctx: Context, said: MorningSaid) = kv(ctx).edit().putString("said", Json.encodeToString(said)).apply()

    fun clear(ctx: Context) {
        Shade.cancel(ctx, pile(), ID, TAG)
    }
}
