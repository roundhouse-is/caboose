package app.caboose.browser

import android.app.ActivityManager
import android.content.Context
import app.caboose.agent.PartLane
import app.caboose.agent.ToolEnv
import app.caboose.data.Prefs
import app.caboose.turns.Away
import app.caboose.turns.Turns
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.job
import kotlinx.coroutines.launch

/**
 * The browser tasks: one for each reply that uses the browser, or for each part of a job, side by side. They share the cookie jar and nothing else. A task begins with
 * the first browser call of a reply and ends with the reply, however that ends. One page at a time is on the screen, and only the person puts it there.
 */
@OptIn(ExperimentalCoroutinesApi::class)
object Browser {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val _tasks = MutableStateFlow<List<BrowserTask>>(emptyList())
    val tasks: StateFlow<List<BrowserTask>> get() = _tasks
    private val _shown = MutableStateFlow<BrowserTask?>(null)
    /** The task whose page is open over the app. */
    val shown: StateFlow<BrowserTask?> get() = _shown
    /** That page is before somebody's eyes. */
    val panelUp = MutableStateFlow(false)

    @Volatile private var room = 3
    internal val desk = BrowserDesk<BrowserTask> { room }
    private var notice: Job? = null

    /** Pages at once. Each takes memory for as long as its task runs. */
    internal fun room(totalBytes: Long) = if (totalBytes < 4_000_000_000) 2 else 3

    // ---- whose task it is ----

    /** The task of the reply [job]. One that was stopped is still its task. */
    internal fun of(job: Job?, privateTask: Boolean? = null): BrowserTask? {
        if (job == null) return null
        _tasks.value.firstOrNull { it.ownedBy(job) && it.stopped() }?.let { return it }
        return if (privateTask == null) _tasks.value.lastOrNull { it.ownedBy(job) }
        else _tasks.value.lastOrNull { it.ownedBy(job) && it.privateTask == privateTask }
    }
    fun find(id: String): BrowserTask? = _tasks.value.firstOrNull { it.id == id }

    /** The task of the reply that runs here. */
    internal suspend fun task(env: ToolEnv, privateTask: Boolean? = null): BrowserTask {
        if (privateTask == null) of(currentCoroutineContext().job)?.let { it.wake(); return it }
        val priv = (privateTask == true) || env.temporary || env.prefs.value.privateBrowser
        return begin(currentCoroutineContext().job, env.chat, env.ctx.applicationContext, env.temporary, env.attended, env.lane, priv)
    }

    @Synchronized internal fun begin(job: Job, chat: String = "", ctx: Context? = null, temporary: Boolean = false, attended: Boolean = true, lane: PartLane? = null, privateTask: Boolean = false): BrowserTask {
        val priv = privateTask || temporary
        of(job, priv)?.let { it.wake(); return it }
        // A page the person kept open after the last reply of this chat goes on with the next one, unless private.
        val t = (if (!priv) _tasks.value.firstOrNull { !it.privateTask && lane == null && it.lane == null && chat.isNotEmpty() && it.chat == chat && it.over } else null)
            ?: BrowserTask(ctx, chat, temporary, attended, lane, priv).also { n -> _tasks.update { it + n } }
        t.begin(job)
        if (ctx != null && notice?.isActive != true) {
            room = ActivityManager.MemoryInfo().also { ctx.getSystemService(ActivityManager::class.java).getMemoryInfo(it) }.let { room(it.totalMem) }
            notice = scope.launch { keepStopInReach(ctx) }
        }
        job.invokeOnCompletion { t.finish(job); tidy(t) }
        return t
    }

    /** The reply [job] goes on in parts, see [BrowserTask.rest]. */
    internal fun rest(job: Job) { _tasks.value.filter { it.ownedBy(job) }.forEach { it.rest() } }

    /** Lets go of the page of a task that is over or was stopped, unless somebody is looking at it. */
    @Synchronized internal fun tidy(t: BrowserTask) {
        if (_shown.value === t) return
        if (t.over) _tasks.update { it - t }
        if (!t.ui.value.mode.active) t.release()
    }

    /** The person may be signed in there: they allowed this site and the browser holds cookies of it. */
    internal fun knows(ctx: Context, url: String, privateTask: Boolean = false): Boolean {
        if (privateTask || Prefs.get(ctx).value.privateBrowser) return false
        val host = BrowserUrl.check(url).host.lowercase(); val store = BrowserStore.get(ctx)
        return SiteList.allows(store.sites.value, host) && store.hasCookies(host)
    }

    /** Names of private profiles still held by live tasks. */
    internal fun activePrivateProfiles(): Set<String> = _tasks.value.mapNotNull { it.profileName }.toSet()

    /** Opens [url] in Caboose's browser panel with the person driving, in an empty jar when private. [errand] when no chat sent them. */
    internal fun openForUser(ctx: Context, chat: String, url: String, privateTask: Boolean = false, errand: Errand? = null) {
        val checked = BrowserUrl.check(url).toString()
        val appCtx = ctx.applicationContext
        val priv = privateTask || Prefs.get(appCtx).value.privateBrowser
        val t = BrowserTask(appCtx, chat, temporary = false, attended = true, lane = null, privateTask = priv)
        t.errand = errand
        _tasks.update { it + t }
        show(t)
        scope.launch { runCatching { t.openAsUser(appCtx, checked) } }
    }

    internal fun debugSetTask(t: BrowserTask?) {
        _tasks.update { cur -> cur.filterNot { it.id == debugSeedId } + listOfNotNull(t?.also { debugSeedId = it.id }) }
    }
    @Volatile private var debugSeedId: String? = null

    // ---- the page on the screen ----

    fun show(t: BrowserTask) { if (t !in _tasks.value) return; val was = _shown.value; _shown.value = t; if (was != null && was !== t) { was.closed(); tidy(was) } }
    fun hide() { val t = _shown.value ?: return; _shown.value = null; t.closed(); tidy(t) }

    /** Whether nobody sees what [t] asks: neither its page nor its chat is on the screen. Turning the phone hides both for a moment, which does not count. */
    internal fun away(t: BrowserTask): Flow<Boolean> = combine(Turns.seen, _shown, panelUp) { seen, shown, up -> if (shown != null && up) shown === t else t.chat.isNotEmpty() && seen?.chat == t.chat }
        .distinctUntilChanged().transformLatest { if (it) emit(false) else { delay(GRACE_MS); emit(true) } }.distinctUntilChanged()

    // ---- what runs ----

    /** The tasks with the mode each is in, newest state. */
    val modes: Flow<List<Pair<BrowserTask, Mode>>> = _tasks.flatMapLatest { l -> if (l.isEmpty()) flowOf(emptyList()) else combine(l.map { t -> t.ui.map { t to it.mode } }) { it.filter { (_, m) -> m.active } } }.distinctUntilChanged()

    /** The parts that use the browser, by [PartLane.key]. */
    val parts: Flow<Map<String, Pair<BrowserTask, BrowserUi>>> = _tasks.map { l -> l.filter { it.lane != null } }.distinctUntilChanged()
        .flatMapLatest { l -> if (l.isEmpty()) flowOf(emptyMap()) else combine(l.map { t -> t.ui.map { t to it } }) { a -> a.associateBy { it.first.lane!!.key } } }
    internal fun part(key: String): BrowserTask? = _tasks.value.firstOrNull { it.lane?.key == key }
    /** The sites the part [key] is on, one after the other. */
    internal fun sites(key: String): Flow<String> = parts.mapNotNull { it[key]?.second?.site?.ifBlank { null } }.distinctUntilChanged()

    /** While a task is out of sight a notification carries Stop. One that needs the person has its own, and the notice of the answers has Stop for those it keeps going. */
    private suspend fun keepStopInReach(ctx: Context) {
        val held = combine(Away.held, Turns.running) { h, r -> if (h) r.mapNotNull { it.chat }.toSet() else emptySet() }.distinctUntilChanged()
        val unseen = modes.map { l -> l.filter { !it.second.needsYou } }.flatMapLatest { l -> if (l.isEmpty()) flowOf(emptyList()) else combine(l.map { (t, m) -> away(t).map { if (it) t to m else null } }) { it.filterNotNull() } }
        try { combine(unseen, held) { l, h -> l.filter { it.first.chat !in h } }.distinctUntilChanged().collectLatest { if (it.isEmpty()) BrowserNotice.clear(ctx) else BrowserNotice.ongoing(ctx, it) } } finally { BrowserNotice.clear(ctx) }
    }

    /** Turning the phone hides the page for less than this, which is not being away. */
    private const val GRACE_MS = 1_000L
}
