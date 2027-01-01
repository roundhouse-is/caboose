package app.caboose.watch

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.caboose.agent.ContextEngine
import app.caboose.data.Prefs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Duration
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit

/** WorkManager scheduler and round-robin background runner for standing watches. */
object WatchScheduler {
    const val WORK = "standing-watch"
    const val EVENT_WORK = "standing-watch-event"
    private val runLock = Mutex()

    /** Daily jittered morning slot (07:00-09:59), matching HealthPage and ShopCheckRunner. */
    fun schedule(ctx: Context) {
        val now = ZonedDateTime.now()
        val minute = 7 * 60 + java.util.Random().nextInt(180)
        var at = now.toLocalDate().atTime(minute / 60, minute % 60).atZone(now.zone)
        if (!at.isAfter(now)) at = at.plusDays(1)
        val delay = Duration.between(now, at).toMillis().coerceAtLeast(1000L)
        val req = PeriodicWorkRequestBuilder<WatchWorker>(24, TimeUnit.HOURS)
            .setInitialDelay(delay, TimeUnit.MILLISECONDS)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setBackoffCriteria(BackoffPolicy.LINEAR, 30L, TimeUnit.SECONDS)
            .build()
        WorkManager.getInstance(ctx).enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.KEEP, req)
    }

    /** Optional Android-only 3h event-day cadence (default off/opt-in). Cancels cleanly when off or no event is active. */
    fun scheduleEventDay(ctx: Context, hasOptedInEventWatch: Boolean) {
        val wm = WorkManager.getInstance(ctx)
        val enabled = Prefs.get(ctx).value.watchEventDayChecks && hasOptedInEventWatch
        if (!enabled) {
            wm.cancelUniqueWork(EVENT_WORK)
            return
        }
        val req = PeriodicWorkRequestBuilder<WatchWorker>(WatchLimits.EVENT_DAY_INTERVAL_HOURS.toLong(), TimeUnit.HOURS)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setBackoffCriteria(BackoffPolicy.LINEAR, 30L, TimeUnit.SECONDS)
            .build()
        wm.enqueueUniquePeriodicWork(EVENT_WORK, ExistingPeriodicWorkPolicy.KEEP, req)
    }

    fun dueOnOpen(ctx: Context) {
        val app = ctx.applicationContext
        ContextEngine.scope.launch(Dispatchers.IO) { runCatching { runDue(app, open = true) } }
    }

    suspend fun runDue(
        ctx: Context,
        open: Boolean = false,
        now: Long = System.currentTimeMillis(),
        batchLimit: Int = Int.MAX_VALUE,
    ): List<WatchCheckOutcome> = runLock.withLock {
        val prefs = Prefs.get(ctx).value
        if (prefs.watchAllPaused) return emptyList()
        val dao = WatchDesk.dao(ctx)
        val all = autoEndAndArchive(dao, dao.allWatches(), now)
        val checkInEvents = ensureCheckIns(dao, all, now)
        val due = WatchSchedule.selectDue(
            watches = all.map { it.toSummary() },
            now = now,
            globalPaused = prefs.watchAllPaused,
            eventDaySettingEnabled = prefs.watchEventDayChecks,
            minIntervalMs = if (open) WatchLimits.DEFAULT_OPEN_REFRESH_MS else WatchLimits.DAILY_POLL_MS,
            batchLimit = batchLimit,
            includeOnOpen = open,
        )
        val hasEventWatch = all.any { w ->
            WatchSchedule.shouldBypassQuietForEvent(w.toSummary(), now, prefs.watchEventDayChecks)
        }
        scheduleEventDay(ctx, hasEventWatch)
        if (due.isEmpty()) {
            if (checkInEvents.isNotEmpty() || dao.unnotifiedEvents().isNotEmpty()) {
                runCatching { WatchNotifier.deliver(ctx, checkInEvents, now) }
            }
            return emptyList()
        }
        val engine = WatchDesk.engine(ctx)
        val way = if (open) WatchRunTimes.WAY_APP else WatchRunTimes.WAY_BACKGROUND
        val outcomes = due.map { w ->
            try {
                engine.checkWatch(w.id, now = now, isUserVisit = open, plannedMs = now, way = way)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                WatchCheckOutcome(w.id, WatchState.FAILED)
            }
        }
        runCatching { WatchNotifier.deliver(ctx, outcomes.flatMap { it.newEvents } + checkInEvents, now) }
        return outcomes
    }

    /** Creates at most one calm WatchStill check-in event per window (3m quiet / 6m old). */
    internal suspend fun ensureCheckIns(
        dao: WatchDao,
        all: List<WatchRow>,
        now: Long,
        zone: java.time.ZoneId = java.time.ZoneId.systemDefault(),
    ): List<WatchEventRow> {
        val today = java.time.Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val existing = dao.allEvents().map { it.toSummary() }
        val checkIn = WatchStillRules.evaluate(all.map { it.toSummary() }, existing, today, zone) ?: return emptyList()
        if (!WatchStillRules.shouldRecord(checkIn, existing)) return emptyList()
        val ev = WatchEventRow(
            watchId = checkIn.watchId,
            kind = WatchEventKind.CHECK_IN,
            sourceKind = WatchSourceKind.OFFICIAL,
            title = checkIn.title,
            checkedAt = now,
            dedupKey = checkIn.windowKey,
            morningKey = checkIn.morningKey,
        )
        return listOf(ev.copy(id = dao.insertEvent(ev)))
    }

    /** Transitions expired entity watches to ENDED and archives ended watches older than 7 days. */
    internal suspend fun autoEndAndArchive(dao: WatchDao, all: List<WatchRow>, now: Long): List<WatchRow> =
        all.map { w ->
            when {
                WatchLifecycle.shouldAutoEndEntity(w.kind, w.state, w.terminalState, w.eventEndAt, now) -> {
                    val endedAt = if (w.endedAt == 0L) now else w.endedAt
                    val endReason = w.terminalState.takeIf { it in WatchTerminal.entityEnded } ?: "event_end"
                    val ended = w.copy(
                        state = WatchState.ENDED,
                        endedAt = endedAt,
                        entityStatusJson = if (endReason == "event_end") "" else w.entityStatusJson,
                        updatedAt = now,
                    )
                    dao.updateWatch(ended)
                    val dedupKey = "ended:${w.id}:$endReason"
                    if (dao.eventsOf(w.id).none { it.dedupKey == dedupKey }) {
                        dao.insertEvent(
                            WatchEventRow(
                                watchId = w.id,
                                kind = WatchEventKind.ENDED,
                                sourceKind = WatchSourceKind.EXTERNAL,
                                title = if (endReason == "event_end") "Event ended" else "Ended: $endReason",
                                checkedAt = now,
                                dedupKey = dedupKey,
                                morningKey = WatchNoticePolicy.morningKey(w.id, dedupKey),
                            )
                        )
                    }
                    ended
                }
                WatchLifecycle.shouldArchive(w.state, w.endedAt, now) -> {
                    dao.setState(w.id, WatchState.ARCHIVED, now)
                    w.copy(state = WatchState.ARCHIVED, updatedAt = now)
                }
                else -> w
            }
        }
}

class WatchWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result = try {
        WatchScheduler.runDue(applicationContext, open = false)
        Result.success()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        if (runAttemptCount < 2) Result.retry() else Result.failure()
    }
}
