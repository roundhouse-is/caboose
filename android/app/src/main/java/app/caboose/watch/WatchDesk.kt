package app.caboose.watch

import android.content.Context
import android.content.SharedPreferences
import androidx.room.withTransaction
import app.caboose.data.AppDb
import app.caboose.data.Prefs
import app.caboose.folders.Folder
import app.caboose.shop.DbShopStore
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

class DbWatchStore(private val db: AppDb) : WatchStore {
    private val dao = db.watches()
    private val folders = db.folders()

    override suspend fun watch(id: Long): WatchRow? = dao.watch(id)
    override suspend fun updateWatch(w: WatchRow) = dao.updateWatch(w)
    override suspend fun sourcesOf(watchId: Long): List<WatchSourceRow> = dao.sourcesOf(watchId)
    override suspend fun updateSource(s: WatchSourceRow) = dao.updateSource(s)
    override suspend fun eventsOf(watchId: Long): List<WatchEventRow> = dao.eventsOf(watchId)
    override suspend fun insertEvent(e: WatchEventRow): Long = dao.insertEvent(e)
    override suspend fun isHealthFolder(folderId: Long): Boolean =
        WatchLock.inheritsHealthLock(folderId, folderId > 0L && folders.one(folderId)?.kind == Folder.HEALTH)
}

/** SharedPreferences-backed `watching` timing recorder (numbers only, never names/URLs/text). */
class PrefsWatchRunTiming(private val sp: SharedPreferences) : WatchRunTiming {
    constructor(ctx: Context) : this(ctx.applicationContext.getSharedPreferences("watch_run_times", Context.MODE_PRIVATE))

    @Serializable
    private data class SavedEntry(
        val n: Int,
        val kind: String = WatchRunTimes.KIND_WATCHING,
        val plannedMs: Long,
        val startedMs: Long? = null,
        val way: String? = null,
        val end: String? = null,
    )

    @Serializable
    private data class SavedState(val next: Int = 1, val entries: List<SavedEntry> = emptyList())

    private val json = Json { ignoreUnknownKeys = true }

    @Synchronized
    override fun begin(plannedMs: Long, way: String, nowMs: Long): Int {
        val state = load()
        val n = state.next
        val entry = SavedEntry(n = n, plannedMs = plannedMs, startedMs = nowMs, way = way)
        save(SavedState(n + 1, prune(state.entries + entry, nowMs)))
        return n
    }

    @Synchronized
    override fun end(token: Int, end: String, nowMs: Long) {
        if (token <= 0) return
        val state = load()
        val updated = state.entries.map { if (it.n == token) it.copy(end = end) else it }
        save(SavedState(state.next, prune(updated, nowMs)))
    }

    @Synchronized
    override fun missed(plannedMs: Long, nowMs: Long) {
        val state = load()
        val n = state.next
        val entry = SavedEntry(n = n, plannedMs = plannedMs)
        save(SavedState(n + 1, prune(state.entries + entry, nowMs)))
    }

    @Synchronized
    fun summary(nowMs: Long = System.currentTimeMillis()): WatchRunTimes.Line? {
        val entries = load().entries.map {
            WatchRunTimes.Entry(it.n, it.kind, it.plannedMs, it.startedMs, it.way, it.end)
        }
        return WatchRunTimes.summarize(entries, nowMs, WatchRunTimes.KIND_WATCHING)
    }

    private fun prune(entries: List<SavedEntry>, nowMs: Long): List<SavedEntry> {
        val cutoff = nowMs - WatchLimits.RUN_TIMES_KEPT_DAYS * 86_400_000L
        return entries.filter { it.plannedMs >= cutoff }.takeLast(WatchLimits.RUN_TIMES_MOST)
    }

    private fun load(): SavedState =
        sp.getString("log", null)?.let { runCatching { json.decodeFromString<SavedState>(it) }.getOrNull() } ?: SavedState()

    private fun save(state: SavedState) {
        sp.edit().putString("log", json.encodeToString(state)).apply()
    }
}

/** Room + backup repository facade for standing watches. Wave 2 UI and chat tool call through here. */
object WatchDesk {
    fun dao(ctx: Context): WatchDao = AppDb.get(ctx).watches()

    fun engine(ctx: Context): WatchEngine {
        val app = ctx.applicationContext
        val db = AppDb.get(app)
        val prefs = Prefs.get(app)
        val net = DefaultWatchNet(
            shopStore = DbShopStore(db.shop()),
            settings = { prefs.value },
            saveRests = { rests, last -> prefs.update { it.copy(searchRests = rests, searchLast = last) } },
        )
        return WatchEngine(
            store = DbWatchStore(db),
            net = net,
            judge = DefaultWatchJudge { prefs.value },
            timing = PrefsWatchRunTiming(app),
        )
    }

    suspend fun create(
        ctx: Context,
        title: String,
        goal: String,
        plan: WatchStart.Plan.Ready,
        chatId: String? = null,
        folderId: Long = 0L,
        notifyPolicy: String = WatchNotifyPolicy.ESSENTIAL,
        eventStartAt: Long = 0L,
        eventEndAt: Long = 0L,
        eventDayChecks: Boolean = false,
        now: Long = System.currentTimeMillis(),
    ): Long? {
        val db = AppDb.get(ctx)
        val dao = db.watches()
        if (plan.kind != WatchType.PRICE && dao.activeNonPriceCount() >= WatchLimits.MAX_ACTIVE_NON_PRICE) {
            return null
        }
        val initialState = if (plan.startPollingImmediately) WatchState.READING else WatchState.DRAFT
        val id = db.withTransaction {
            val id = dao.insertWatch(
                WatchRow(
                    title = title.trim().take(160),
                    goal = goal.trim().take(400),
                    kind = plan.kind,
                    state = initialState,
                    notifyPolicy = notifyPolicy,
                    followUpMode = WatchFollowUpMode.REPORT,
                    externalEnabled = plan.externalEnabled,
                    eventStartAt = eventStartAt,
                    eventEndAt = eventEndAt,
                    eventDayChecks = eventDayChecks,
                    chatId = chatId,
                    folderId = folderId,
                    createdAt = now,
                    updatedAt = now,
                )
            )
            for (spec in plan.sources) {
                dao.insertSource(
                    WatchSourceRow(
                        watchId = id,
                        slot = spec.slot,
                        url = spec.url,
                        query = spec.query,
                        state = WatchSourceState.ON,
                    )
                )
            }
            id
        }
        runCatching { WatchScheduler.schedule(ctx) }
        return id
    }

    suspend fun startDraft(ctx: Context, id: Long, now: Long = System.currentTimeMillis()): Boolean {
        val dao = dao(ctx)
        val w = dao.watch(id) ?: return false
        if (w.state != WatchState.DRAFT) return false
        if (w.kind != WatchType.PRICE && dao.activeNonPriceCount() >= WatchLimits.MAX_ACTIVE_NON_PRICE) return false
        dao.setState(id, WatchState.READING, now)
        runCatching { WatchScheduler.schedule(ctx) }
        return true
    }

    suspend fun pause(ctx: Context, id: Long, now: Long = System.currentTimeMillis()) =
        dao(ctx).setSnooze(id, WatchState.PAUSED, 0L, now)

    suspend fun snooze(ctx: Context, id: Long, untilMs: Long, now: Long = System.currentTimeMillis()) =
        dao(ctx).setSnooze(id, WatchState.SNOOZED, untilMs, now)

    internal suspend fun canReactivate(
        watch: WatchRow,
        activeNonPriceCount: suspend () -> Int,
    ): Boolean =
        watch.state in WatchState.activeCapStates ||
            watch.kind == WatchType.PRICE ||
            activeNonPriceCount() < WatchLimits.MAX_ACTIVE_NON_PRICE

    suspend fun resume(ctx: Context, id: Long, now: Long = System.currentTimeMillis()): Boolean {
        val dao = dao(ctx)
        val w = dao.watch(id) ?: return false
        if (!canReactivate(w) { dao.activeNonPriceCount() }) return false
        dao.setSnooze(id, WatchState.ON, 0L, now)
        runCatching { WatchScheduler.schedule(ctx) }
        return true
    }

    suspend fun stop(ctx: Context, id: Long, now: Long = System.currentTimeMillis()) {
        val dao = dao(ctx)
        val w = dao.watch(id) ?: return
        dao.updateWatch(w.copy(state = WatchState.ENDED, terminalState = WatchTerminal.STOPPED, endedAt = now, updatedAt = now))
    }

    suspend fun undoStop(ctx: Context, id: Long, now: Long = System.currentTimeMillis()): Boolean {
        val dao = dao(ctx)
        val w = dao.watch(id) ?: return false
        if (w.state != WatchState.ENDED || w.terminalState != WatchTerminal.STOPPED) return false
        if (!canReactivate(w) { dao.activeNonPriceCount() }) return false
        dao.updateWatch(w.copy(state = WatchState.ON, terminalState = "", endedAt = 0L, updatedAt = now))
        runCatching { WatchScheduler.schedule(ctx) }
        return true
    }

    suspend fun delete(ctx: Context, id: Long) = dao(ctx).deleteWatch(id)

    suspend fun linkChat(ctx: Context, id: Long, chatId: String, now: Long = System.currentTimeMillis()) =
        dao(ctx).linkChat(id, chatId, now)

    suspend fun markRead(ctx: Context, watchId: Long, now: Long = System.currentTimeMillis()) =
        dao(ctx).markAllRead(watchId, now)

    suspend fun markEventDone(ctx: Context, eventId: Long, now: Long = System.currentTimeMillis()) =
        dao(ctx).markDone(eventId, now)

    suspend fun copy(ctx: Context): WatchCopy = dao(ctx).copy()

    suspend fun replace(ctx: Context, copy: WatchCopy) {
        dao(ctx).replace(copy)
        if (copy.watches.any { it.state !in WatchState.nonPollingStates }) {
            runCatching { WatchScheduler.schedule(ctx) }
        }
    }
}
