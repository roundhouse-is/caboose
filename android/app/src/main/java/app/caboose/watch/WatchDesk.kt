package app.caboose.watch

import android.content.Context
import android.content.SharedPreferences
import android.net.ConnectivityManager
import androidx.room.withTransaction
import app.caboose.data.AppDb
import app.caboose.data.Prefs
import app.caboose.folders.Folder
import app.caboose.shop.DbShopStore
import kotlinx.coroutines.flow.MutableStateFlow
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
    override suspend fun setFollowUp(eventId: Long, followUpJson: String) = dao.setFollowUp(eventId, followUpJson)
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

    fun hasNetwork(ctx: Context): Boolean = runCatching {
        ctx.getSystemService(ConnectivityManager::class.java)?.activeNetwork != null
    }.getOrDefault(false)

    fun engine(ctx: Context): WatchEngine {
        val app = ctx.applicationContext
        val db = AppDb.get(app)
        val prefs = Prefs.get(app)
        val net = DefaultWatchNet(
            shopStore = DbShopStore(db.shop()),
            settings = { prefs.value },
            saveRests = { rests, last -> prefs.update { it.copy(searchRests = rests, searchLast = last) } },
            online = { hasNetwork(app) },
        )
        val judge = DefaultWatchJudge { prefs.value }
        return WatchEngine(
            store = DbWatchStore(db),
            net = net,
            judge = judge,
            timing = PrefsWatchRunTiming(app),
            followUpJudge = judge,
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

    suspend fun watchAgain(ctx: Context, id: Long, now: Long = System.currentTimeMillis()): Boolean {
        val db = AppDb.get(ctx)
        val dao = db.watches()
        val w = dao.watch(id) ?: return false
        if (!canReactivate(w) { dao.activeNonPriceCount() }) return false
        db.withTransaction {
            dao.sourcesOf(id).forEach { s ->
                val resetState = s.state == WatchSourceState.ENDED
                if (resetState || s.goneSinceDay.isNotEmpty()) {
                    dao.updateSource(
                        s.copy(
                            state = if (resetState) WatchSourceState.ON else s.state,
                            goneSinceDay = "",
                            lastFault = if (resetState) "" else s.lastFault,
                            consecutiveFailures = if (resetState) 0 else s.consecutiveFailures,
                            firstFailureAt = if (resetState) 0L else s.firstFailureAt,
                        )
                    )
                }
            }
            dao.updateWatch(
                w.copy(
                    state = WatchState.READING,
                    terminalState = "",
                    endedAt = 0L,
                    snoozeUntil = 0L,
                    consecutiveFailures = 0,
                    firstFailureAt = 0L,
                    entityStatusJson = "",
                    updatedAt = now,
                )
            )
        }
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

    /** Navigation state for the pushed All watches and Watch detail screens. */
    val openHub = MutableStateFlow(false)
    val hubFilter = MutableStateFlow(WatchUiRules.Filter.ALL)
    val openWatch = MutableStateFlow<Long?>(null)
    val openAdd = MutableStateFlow(false)
    val begun = MutableStateFlow<Long?>(null)

    fun openHubTo(filter: WatchUiRules.Filter = WatchUiRules.Filter.ALL) {
        hubFilter.value = filter
        openHub.value = true
    }

    suspend fun setFollowUpMode(ctx: Context, id: Long, mode: String, now: Long = System.currentTimeMillis()): Boolean {
        val db = AppDb.get(ctx)
        val dao = db.watches()
        val w = dao.watch(id) ?: return false
        val official = dao.sourcesOf(id).firstOrNull { it.slot == WatchSourceSlot.OFFICIAL }?.url.orEmpty()
        val isHealth = w.folderId > 0L && db.folders().one(w.folderId)?.kind == Folder.HEALTH
        val avail = WatchFollowUpRules.availability(
            isHealthLocked = WatchLock.inheritsHealthLock(w.folderId, isHealth),
            officialUrl = official,
            temporaryChat = false,
            hasNetwork = hasNetwork(ctx),
        )
        val effective = WatchFollowUpRules.effectiveMode(mode, avail)
        if (mode == WatchFollowUpMode.REPORT_DEEP && effective != WatchFollowUpMode.REPORT_DEEP) return false
        dao.setFollowUpMode(id, effective, now)
        app.caboose.actions.ActionsStore.bump()
        return true
    }

    suspend fun keepStillWatching(
        ctx: Context,
        watchId: Long,
        eventId: Long = 0L,
        now: Long = System.currentTimeMillis(),
    ): (suspend () -> Unit)? {
        val dao = dao(ctx)
        val w = dao.watch(watchId) ?: return null
        val prevStillAt = w.stillAt
        val openCheckIns = dao.eventsOf(watchId).filter { it.kind == WatchEventKind.CHECK_IN && (it.doneAt == 0L || it.id == eventId) }
        dao.setStillAt(watchId, now, now)
        openCheckIns.forEach { dao.markDone(it.id, now) }
        app.caboose.actions.ActionsStore.bump()
        return suspend {
            dao.setStillAt(watchId, prevStillAt, System.currentTimeMillis())
            openCheckIns.forEach { dao.insertEvent(it) }
            app.caboose.actions.ActionsStore.bump()
        }
    }

    suspend fun pauseStillWatching(
        ctx: Context,
        watchId: Long,
        eventId: Long = 0L,
        now: Long = System.currentTimeMillis(),
    ): (suspend () -> Unit)? {
        val dao = dao(ctx)
        val w = dao.watch(watchId) ?: return null
        val openCheckIns = dao.eventsOf(watchId).filter { it.kind == WatchEventKind.CHECK_IN && (it.doneAt == 0L || it.id == eventId) }
        dao.setSnooze(watchId, WatchState.PAUSED, 0L, now)
        openCheckIns.forEach { dao.markDone(it.id, now) }
        app.caboose.actions.ActionsStore.bump()
        return suspend {
            dao.setSnooze(watchId, w.state, w.snoozeUntil, System.currentTimeMillis())
            openCheckIns.forEach { dao.insertEvent(it) }
            app.caboose.actions.ActionsStore.bump()
        }
    }

    suspend fun stopStillWatching(
        ctx: Context,
        watchId: Long,
        eventId: Long = 0L,
        now: Long = System.currentTimeMillis(),
    ): (suspend () -> Unit)? {
        val dao = dao(ctx)
        val w = dao.watch(watchId) ?: return null
        val openCheckIns = dao.eventsOf(watchId).filter { it.kind == WatchEventKind.CHECK_IN && (it.doneAt == 0L || it.id == eventId) }
        stop(ctx, watchId, now)
        openCheckIns.forEach { dao.markDone(it.id, now) }
        app.caboose.actions.ActionsStore.bump()
        return suspend {
            undoStop(ctx, watchId)
            openCheckIns.forEach { dao.insertEvent(it) }
            app.caboose.actions.ActionsStore.bump()
        }
    }

    suspend fun pauseAll(ctx: Context, paused: Boolean) {
        app.caboose.data.Prefs.get(ctx).update { it.copy(watchAllPaused = paused) }
        if (!paused) runCatching { WatchScheduler.schedule(ctx) }
    }

    suspend fun setEventDayChecks(ctx: Context, id: Long, enabled: Boolean, now: Long = System.currentTimeMillis()) {
        val dao = dao(ctx)
        val w = dao.watch(id) ?: return
        dao.updateWatch(w.copy(eventDayChecks = enabled, updatedAt = now))
        if (enabled) app.caboose.data.Prefs.get(ctx).update { it.copy(watchEventDayChecks = true) }
        runCatching { WatchScheduler.schedule(ctx) }
    }

    suspend fun updateSettings(
        ctx: Context,
        id: Long,
        title: String,
        goal: String,
        officialUrl: String,
        externalEnabled: Boolean,
        query: String,
        notifyPolicy: String,
        followUpMode: String,
        eventDayChecks: Boolean,
        now: Long = System.currentTimeMillis(),
    ): Boolean {
        val db = AppDb.get(ctx)
        val dao = db.watches()
        val w = dao.watch(id) ?: return false
        val cleanUrl = officialUrl.trim().takeIf { it.isNotEmpty() }?.let(WatchDedup::cleanUrl).orEmpty()
        val cleanQuery = query.trim().take(WatchLimits.MAX_QUERY_CHARS)
        val wantExternal = if (w.kind == WatchType.ENTITY || cleanUrl.isEmpty()) true else externalEnabled
        val nextKind = when {
            w.kind == WatchType.ENTITY -> WatchType.ENTITY
            cleanUrl.isNotEmpty() && wantExternal -> WatchType.COMPOUND
            cleanUrl.isNotEmpty() -> WatchType.PAGE
            else -> WatchType.TOPIC
        }
        val online = hasNetwork(ctx)
        db.withTransaction {
            val isHealth = w.folderId > 0L && db.folders().one(w.folderId)?.kind == Folder.HEALTH
            val followUpAvail = WatchFollowUpRules.availability(
                isHealthLocked = WatchLock.inheritsHealthLock(w.folderId, isHealth),
                officialUrl = cleanUrl,
                temporaryChat = false,
                hasNetwork = online,
            )
            val effectiveFollowUp = WatchFollowUpRules.effectiveMode(followUpMode, followUpAvail)
            val sources = dao.sourcesOf(id)
            val official = sources.firstOrNull { it.slot == WatchSourceSlot.OFFICIAL }
            val external = sources.firstOrNull { it.slot == WatchSourceSlot.EXTERNAL }
            if (cleanUrl.isNotEmpty()) {
                if (official != null) {
                    val urlChanged = official.url != cleanUrl
                    dao.updateSource(
                        official.copy(
                            url = cleanUrl,
                            state = if (urlChanged) WatchSourceState.ON else official.state,
                            lastFault = if (urlChanged) "" else official.lastFault,
                            etag = if (urlChanged) "" else official.etag,
                            lastModified = if (urlChanged) "" else official.lastModified,
                            contentHash = if (urlChanged) "" else official.contentHash,
                            discoveredFeedUrl = if (urlChanged) "" else official.discoveredFeedUrl,
                            discoveredIndexUrl = if (urlChanged) "" else official.discoveredIndexUrl,
                            goneSinceDay = if (urlChanged) "" else official.goneSinceDay,
                        )
                    )
                } else {
                    dao.insertSource(WatchSourceRow(watchId = id, slot = WatchSourceSlot.OFFICIAL, url = cleanUrl, state = WatchSourceState.ON))
                }
            }
            if (wantExternal) {
                val q = cleanQuery.ifBlank { WatchEntity.buildSearchQuery(title, goal) }
                if (external != null) {
                    dao.updateSource(external.copy(query = q, state = WatchSourceState.ON))
                } else if (q.isNotBlank()) {
                    dao.insertSource(WatchSourceRow(watchId = id, slot = WatchSourceSlot.EXTERNAL, query = q, state = WatchSourceState.ON))
                }
            } else if (external != null) {
                dao.updateSource(external.copy(state = WatchSourceState.ENDED))
            }
            dao.updateWatch(
                w.copy(
                    title = title.trim().ifBlank { w.title }.take(160),
                    goal = goal.trim().take(400),
                    kind = nextKind,
                    externalEnabled = wantExternal && cleanUrl.isNotEmpty(),
                    notifyPolicy = notifyPolicy,
                    followUpMode = effectiveFollowUp,
                    eventDayChecks = eventDayChecks,
                    updatedAt = now,
                )
            )
        }
        if (eventDayChecks) app.caboose.data.Prefs.get(ctx).update { it.copy(watchEventDayChecks = true) }
        app.caboose.actions.ActionsStore.bump()
        return true
    }

    suspend fun keepSearchOnly(ctx: Context, id: Long, now: Long = System.currentTimeMillis()): Boolean {
        val db = AppDb.get(ctx)
        val dao = db.watches()
        val w = dao.watch(id) ?: return false
        val sources = dao.sourcesOf(id)
        val external = sources.firstOrNull { it.slot == WatchSourceSlot.EXTERNAL && it.state == WatchSourceState.ON } ?: return false
        db.withTransaction {
            sources.filter { it.slot == WatchSourceSlot.OFFICIAL || it.slot == WatchSourceSlot.FEED }.forEach {
                dao.updateSource(it.copy(state = WatchSourceState.ENDED))
            }
            dao.updateWatch(w.copy(kind = WatchType.TOPIC, state = WatchState.ON, externalEnabled = false, updatedAt = now))
            if (external.query.isBlank()) {
                dao.updateSource(external.copy(query = WatchEntity.buildSearchQuery(w.title, w.goal)))
            }
        }
        app.caboose.actions.ActionsStore.bump()
        return true
    }

    suspend fun replaceOfficialUrl(ctx: Context, id: Long, url: String, now: Long = System.currentTimeMillis()): Boolean {
        val clean = WatchDedup.cleanUrl(url.trim())
        if (clean.isEmpty()) return false
        val db = AppDb.get(ctx)
        val dao = db.watches()
        val w = dao.watch(id) ?: return false
        val sources = dao.sourcesOf(id)
        db.withTransaction {
            val official = sources.firstOrNull { it.slot == WatchSourceSlot.OFFICIAL }
            if (official != null) {
                dao.updateSource(
                    official.copy(
                        url = clean, state = WatchSourceState.ON, lastFault = "", etag = "", lastModified = "",
                        contentHash = "", sectionHashesJson = "{}", baselineSnapshot = "",
                        discoveredFeedUrl = "", discoveredIndexUrl = "", goneSinceDay = "",
                        consecutiveFailures = 0, firstFailureAt = 0L,
                    )
                )
            } else {
                dao.insertSource(WatchSourceRow(watchId = id, slot = WatchSourceSlot.OFFICIAL, url = clean, state = WatchSourceState.ON))
            }
            dao.updateWatch(w.copy(state = WatchState.READING, terminalState = "", endedAt = 0L, consecutiveFailures = 0, firstFailureAt = 0L, entityStatusJson = "", updatedAt = now))
        }
        app.caboose.actions.ActionsStore.bump()
        return true
    }

    suspend fun markReadAndRecalc(ctx: Context, watchId: Long, now: Long = System.currentTimeMillis()) {
        val dao = dao(ctx)
        dao.markAllRead(watchId, now)
        recalcState(dao, watchId, now)
        app.caboose.actions.ActionsStore.bump()
    }

    suspend fun markEventDoneAndRecalc(ctx: Context, eventId: Long, now: Long = System.currentTimeMillis()): (suspend () -> Unit)? {
        val dao = dao(ctx)
        val ev = dao.allEvents().firstOrNull { it.id == eventId } ?: return null
        val prevWatch = dao.watch(ev.watchId) ?: return null
        dao.markDone(eventId, now)
        recalcState(dao, ev.watchId, now)
        app.caboose.actions.ActionsStore.bump()
        return suspend {
            dao.insertEvent(ev)
            dao.updateWatch(prevWatch.copy(updatedAt = System.currentTimeMillis()))
            app.caboose.actions.ActionsStore.bump()
        }
    }

    suspend fun recalcState(dao: WatchDao, watchId: Long, now: Long = System.currentTimeMillis()) {
        val w = dao.watch(watchId) ?: return
        val sources = dao.sourcesOf(watchId)
        val events = dao.eventsOf(watchId)
        val hasUnreadAction = events.any { it.kind == WatchEventKind.ACTION && it.doneAt == 0L }
        val hasUnreadFyi = events.any { it.kind == WatchEventKind.FYI && it.readAt == 0L }
        val agg = WatchLifecycle.aggregate(
            watchType = w.kind,
            currentState = w.state,
            snoozeUntil = w.snoozeUntil,
            sources = sources.map { it.toSummary() },
            hasUnreadAction = hasUnreadAction,
            hasUnreadFyi = hasUnreadFyi,
            terminalState = w.terminalState,
            eventEndAt = w.eventEndAt,
            now = now,
        )
        if (agg.state != w.state) dao.setState(watchId, agg.state, now)
    }

    suspend fun checkNow(ctx: Context, id: Long, now: Long = System.currentTimeMillis()): WatchCheckOutcome {
        val out = engine(ctx).checkWatch(id, now = now, isUserVisit = true, plannedMs = now, way = WatchRunTimes.WAY_APP)
        runCatching { WatchNotifier.deliver(ctx, out.newEvents, now) }
        app.caboose.actions.ActionsStore.bump()
        return out
    }
}
