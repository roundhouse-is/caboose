package app.caboose.watch

import android.content.Context
import androidx.core.app.NotificationCompat
import app.caboose.R
import app.caboose.actions.ActionsStore
import app.caboose.actions.MorningAlarm
import app.caboose.data.AppDb
import app.caboose.data.Message
import app.caboose.data.Prefs
import app.caboose.folders.Folder
import app.caboose.surfaces.Links
import app.caboose.surfaces.Pile
import app.caboose.surfaces.Place
import app.caboose.surfaces.Shade
import app.caboose.work.Notif
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * Posts standing watch notifications with universal lock-screen redaction, quiet hours (22:00-07:00),
 * max 1 daily FYI digest, and MorningAlarm dedup keys so the same event never rings twice.
 */
object WatchNotifier {
    private const val IMMEDIATE_BASE_ID = 8600
    private const val DIGEST_ID = 8700
    private const val TAG_DIGEST = "watch_digest"

    internal fun shouldDeliver(ev: WatchEventRow, w: WatchRow): Boolean {
        if (ev.kind == WatchEventKind.BASELINE || ev.notifiedAt != 0L || ev.doneAt > 0L) return false
        val inactive = w.state == WatchState.DRAFT || w.state == WatchState.PAUSED ||
            w.state == WatchState.SNOOZED || w.state in WatchState.terminalStates
        return !(ev.kind != WatchEventKind.ENDED && inactive)
    }

    suspend fun deliver(
        ctx: Context,
        newEvents: List<WatchEventRow> = emptyList(),
        nowMs: Long = System.currentTimeMillis(),
        zone: ZoneId = ZoneId.systemDefault(),
        allowDigestWindow: Boolean = true,
    ) = withContext(Dispatchers.IO) {
        val db = AppDb.get(ctx)
        val dao = db.watches()
        val watches = dao.allWatches().associateBy { it.id }
        val folders = db.folders().allOnce().associateBy { it.id }
        val allUnnotified = (dao.unnotifiedEvents() + newEvents.filter { it.id > 0L && it.notifiedAt == 0L })
            .distinctBy { it.id }
            .filter { it.kind != WatchEventKind.BASELINE }

        // Keep chat-linked threads updated with dedicated WATCH UPDATE cards (check-ins stay outside chat).
        for (ev in allUnnotified) {
            if (ev.kind == WatchEventKind.CHECK_IN) continue
            val w = watches[ev.watchId] ?: continue
            val chatId = w.chatId?.takeIf { it.isNotBlank() } ?: continue
            if (db.dao().conversation(chatId) == null) continue
            val existing = db.dao().messagesOnce(chatId)
            val alreadyInChat = existing.any {
                it.kind == WatchUpdateNote.KIND && WatchUpdateNote.of(it.content)?.eventId == ev.id
            }
            if (!alreadyInChat) {
                val note = WatchUpdateNote(
                    watchId = w.id,
                    eventId = ev.id,
                    watchTitle = w.title,
                    goal = w.goal,
                    kind = ev.kind,
                    sourceKind = ev.sourceKind,
                    title = ev.title,
                    quote = ev.quote,
                    actionQuote = ev.actionQuote,
                    url = ev.url,
                    host = ev.host,
                    checkedAt = ev.checkedAt,
                    dueDay = ev.dueDay,
                    done = ev.doneAt > 0L,
                    followUp = WatchFollowUp.of(ev.followUpJson),
                    watchKind = w.kind,
                    terminalState = if (ev.kind == WatchEventKind.ENDED) {
                        ev.dedupKey.substringAfterLast(':', "").takeIf { it in WatchTerminal.entityEnded }
                            ?: if (w.kind == WatchType.ENTITY) w.terminalState else ""
                    } else "",
                    entityFacts = WatchEntityFacts.of(ev.entityFactsJson),
                )
                db.dao().insert(
                    Message(
                        conversationId = chatId,
                        role = "system",
                        content = note.encode(),
                        createdAt = ev.checkedAt.coerceAtLeast(nowMs),
                        kind = WatchUpdateNote.KIND,
                    )
                )
            }
        }

        if (allUnnotified.isEmpty()) return@withContext
        val prefs = Prefs.get(ctx)
        val settings = prefs.value
        val nowLocal = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDateTime()
        val today = nowLocal.toLocalDate()
        val alreadySaid = MorningAlarm.saidKeys(ctx, today)

        val pending = allUnnotified.mapNotNull { ev ->
            val w = watches[ev.watchId] ?: return@mapNotNull null
            if (!shouldDeliver(ev, w)) return@mapNotNull null
            WatchNoticePolicy.PendingEvent(
                id = ev.id,
                watchId = w.id,
                kind = ev.kind,
                title = "${w.title}: ${ev.title}",
                morningKey = ev.morningKey,
                policy = w.notifyPolicy,
                eventDayBypass = WatchSchedule.shouldBypassQuietForEvent(w.toSummary(), nowMs, settings.watchEventDayChecks),
                notifiedAt = ev.notifiedAt,
            )
        }
        if (pending.isEmpty()) return@withContext
        val plan = WatchNoticePolicy.plan(
            events = pending,
            nowLocal = nowLocal,
            alreadySaidKeys = alreadySaid,
            digestDay = settings.watchDigestDay,
            allowDigestWindow = allowDigestWindow,
        )

        val canPost = Notif.canPost(ctx)
        val postedIds = ArrayList<Long>()
        val eventById = allUnnotified.associateBy { it.id }

        if (canPost) {
            for (item in plan.immediate) {
                val ev = eventById[item.id] ?: continue
                val w = watches[item.watchId] ?: continue
                val healthLocked = w.folderId > 0L && folders[w.folderId]?.kind == Folder.HEALTH
                postImmediate(ctx, ev, w, healthLocked)
                postedIds += ev.id
            }
            if (plan.digest.isNotEmpty()) {
                val anyHealth = plan.digest.any { item ->
                    val w = watches[item.watchId]
                    w != null && w.folderId > 0L && folders[w.folderId]?.kind == Folder.HEALTH
                }
                postDigest(ctx, plan.digest, anyHealth)
                plan.digest.forEach { postedIds += it.id }
            }
        }

        if (plan.markedSaidKeys.isNotEmpty() && canPost) {
            MorningAlarm.markSaid(ctx, plan.markedSaidKeys, today)
        }
        // Events already spoken today (for example by MorningNotice) count as notified so they never repeat tomorrow.
        val alreadySpokenIds = pending
            .filter { it.notifiedAt == 0L && it.morningKey.isNotEmpty() && it.morningKey in alreadySaid }
            .map { it.id }
        val toMarkNotified = (postedIds + alreadySpokenIds).distinct()
        if (toMarkNotified.isNotEmpty()) {
            dao.markNotified(toMarkNotified, nowMs)
        }
        if (canPost && plan.digestDayToSave != null) {
            prefs.update { it.copy(watchDigestDay = plan.digestDayToSave) }
        }
        ActionsStore.bump()
    }

    private fun postImmediate(ctx: Context, ev: WatchEventRow, w: WatchRow, healthLocked: Boolean) {
        val id = IMMEDIATE_BASE_ID + (ev.id % 100L).toInt().coerceAtLeast(0)
        val (lockedTitle, lockedBody) = WatchNoticePolicy.lockedNotice()
        val label = when (ev.kind) {
            WatchEventKind.ACTION -> "Action needed"
            WatchEventKind.BLOCKED -> "Blocked"
            WatchEventKind.FAILED -> "Check failed"
            WatchEventKind.ENDED -> "Watch ended"
            else -> "Update"
        }
        val title = when {
            healthLocked -> lockedTitle
            ev.kind == WatchEventKind.CHECK_IN -> ev.title
            else -> "$label: ${w.title}"
        }
        val body = when {
            healthLocked -> lockedBody
            ev.kind == WatchEventKind.CHECK_IN -> {
                val why = ev.dedupKey.split(':').getOrNull(2).orEmpty()
                "${WatchStillRules.explanation(why)} Tap to keep, pause, or stop."
            }
            else -> ev.quote.ifBlank { ev.title }.take(240)
        }
        fun base() = NotificationCompat.Builder(ctx, Notif.CH_WATCH).setSmallIcon(R.drawable.ic_stat_caboose)
        val b = base()
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setPriority(
                when (ev.kind) {
                    WatchEventKind.ACTION -> NotificationCompat.PRIORITY_HIGH
                    WatchEventKind.CHECK_IN -> NotificationCompat.PRIORITY_LOW
                    else -> NotificationCompat.PRIORITY_DEFAULT
                }
            )
            .setAutoCancel(true)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(base().setContentTitle(lockedTitle).setContentText(lockedBody).build())
            .setContentIntent(Links.pending(ctx, id, Links.of(Place.Watch(w.id))))
        Shade.post(ctx, Pile.alone("watch:${ev.id}"), id, b, tag = "watch:${ev.id}")
    }

    private fun postDigest(ctx: Context, items: List<WatchNoticePolicy.PendingEvent>, anyHealth: Boolean) {
        val (lockedTitle, lockedBody) = WatchNoticePolicy.lockedNotice()
        val count = items.size
        val title = if (count == 1) "1 watch update" else "$count watch updates"
        val body = if (anyHealth) lockedBody else items.take(5).joinToString("\n") { "- ${it.title}" }
        fun base() = NotificationCompat.Builder(ctx, Notif.CH_WATCH).setSmallIcon(R.drawable.ic_stat_caboose)
        val b = base()
            .setContentTitle(if (anyHealth) lockedTitle else title)
            .setContentText(if (anyHealth) lockedBody else items.first().title)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setNumber(count)
            .setAutoCancel(true)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(base().setContentTitle(lockedTitle).setContentText(lockedBody).build())
            .setContentIntent(Links.pending(ctx, DIGEST_ID, Links.of(Place.Watches)))
        Shade.post(ctx, Pile.alone(TAG_DIGEST), DIGEST_ID, b, tag = TAG_DIGEST)
    }
}
