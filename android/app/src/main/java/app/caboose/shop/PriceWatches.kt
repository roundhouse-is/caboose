package app.caboose.shop

import android.content.Context
import app.caboose.agent.ContextEngine
import app.caboose.agent.SearchWhere
import app.caboose.agent.Searching
import app.caboose.agent.WebSearch
import app.caboose.data.Prefs
import app.caboose.folders.Folder
import app.caboose.net.Robots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.time.LocalDate

/** Starts, fills and ends the watches of the person. One tap or one sentence starts one; see docs/design/watch-by-one-tap.md. */
object PriceWatches {
    /** A look under way: how many shop pages are done. */
    data class Live(val read: Int = 0, val pages: Int = 0)
    val live = MutableStateFlow<Map<Long, Live>>(emptyMap())
    private val jobs = HashMap<Long, Job>()
    private val edit = Mutex()

    /** What reads a page and searches. A test gives its own. */
    class Net(
        val open: suspend (String) -> ShopWatchDraft.ReadResult,
        val find: suspend (String, (Int, Int) -> Unit) -> ShopNameSearch.Outcome,
        val closed: suspend (String) -> Boolean,
    )
    internal fun net(ctx: Context) = Net(
        open = { ShopWatchDraft.fetchPage(ctx, it) },
        find = { words, onPage -> ShopTool.findByName(ctx, words, onPage) },
        closed = { url -> closed(ctx, url) },
    )

    /** Whether the rules of the site keep the daily check away from [url]. */
    private suspend fun closed(ctx: Context, url: String): Boolean {
        if (Closed.isClosed(ShopWatchDraft.hostOf(url))) return true
        val (robots, path) = ShopFetch.robotsFor(url, DbShopStore(ShopDesk.dao(ctx)), System.currentTimeMillis())
        return Robots.allows(robots.body, robots.status, path) != "allowed"
    }

    private fun today() = LocalDate.now().toString()

    // ---- start ----

    /** Starts a watch for [text] of the person, the words for a product or the link of a page, and looks in the background. */
    suspend fun start(ctx: Context, text: String, target: ShopText.Sum? = null, orderId: Long = 0, unit: String = ""): Long {
        val app = ctx.applicationContext
        val link = ShopLinks.one(text).ifEmpty { text.trim().takeIf { ShopLinks.isLink(it) }.orEmpty() }
        val name = if (link.isEmpty()) GiftPage.clean(text, 200) else ShopText.shopName(ShopWatchDraft.hostOf(link))
        val folder = ShopOrders.ensureShopping(app)
        val id = ShopDesk.dao(app).insertPriceWatch(PriceWatch(folderId = folder, name = name, words = if (link.isEmpty()) name else "", link = link, targetCents = target?.cents ?: -1, targetCurrency = target?.currency ?: "EUR",
            kind = if (link.isEmpty()) "" else WatchRules.ONE, createdAt = System.currentTimeMillis(), more = link.isEmpty(), fault = WatchRules.STOPPED, orderId = orderId, unit = unit))
        look(app, id)
        ShopCheckRunner.schedule(app)
        return id
    }

    /**
     * Starts a watch with pages that were read already, so nothing is read again: those of a gift idea, or of a draft in an old chat.
     * [w] without pages waits for [fill]. When the phone stops before that, the watch looks by itself.
     */
    suspend fun startWith(ctx: Context, w: PriceWatch, pages: List<WatchPick>, readAt: Long): Long {
        val app = ctx.applicationContext
        val id = ShopDesk.dao(app).insertPriceWatch(w.copy(fault = if (pages.isEmpty()) WatchRules.STOPPED else ""))
        if (pages.isNotEmpty()) fill(app, id, pages, readAt)
        ShopCheckRunner.schedule(app)
        return id
    }

    /** Gives a watch the [pages] that a look for something else has read. */
    suspend fun fill(ctx: Context, id: Long, pages: List<WatchPick>, readAt: Long, net: Net = net(ctx)) {
        val dao = ShopDesk.dao(ctx)
        add(ctx, id, pages, net, readAt)
        val none = dao.pagesOf(id).isEmpty()
        change(ctx, id) { it.copy(fault = if (none) WatchRules.NOTHING else "", lookedAt = readAt, nextDay = if (it.more) LocalDate.now().plusDays(7).toString() else "") }
        ContextEngine.scope.launch(Dispatchers.IO) { runCatching { askKind(ctx, id) } }
    }

    /** Undo of a start: nothing of the watch is left. */
    suspend fun undo(ctx: Context, id: Long) {
        cancel(id)
        edit.withLock {
            val dao = ShopDesk.dao(ctx)
            dao.pagesOf(id).forEach { dao.dropAlertsFor(it.id); dao.deleteWatch(it.id) }
            dao.deletePriceWatch(id)
        }
    }

    private fun cancel(id: Long) { synchronized(jobs) { jobs.remove(id) }?.cancel(); live.update { it - id } }

    // ---- look ----

    /** Looks in shops for the watch, one look at a time. [words] replaces its words, [anyway] skips the question if they are too wide. */
    fun look(ctx: Context, id: Long, words: String? = null, anyway: Boolean = false): Job? {
        val app = ctx.applicationContext
        synchronized(jobs) {
            if (jobs[id]?.isActive == true) return null
            live.update { it + (id to Live()) }
            return ContextEngine.scope.launch(Dispatchers.IO) {
                try { run(app, id, words, anyway) } catch (e: CancellationException) { throw e } catch (_: Exception) {} finally { live.update { it - id } }
            }.also { jobs[id] = it }
        }
    }

    /** Waits for the look of [id], if one is under way. */
    suspend fun wait(id: Long) { synchronized(jobs) { jobs[id] }?.join() }

    /** Goes on with every look that was cut short, and with those that waited for the web search to be on. */
    suspend fun resume(ctx: Context) {
        val on = ShopTool.searchOn(ctx)
        val gifts = GiftLooks.live.value.keys
        val waits = ShopDesk.dao(ctx).let { dao -> dao.allGiftsOnce().filter { it.id in gifts }.map { it.watchId } }
        for (w in running(ctx)) if (w.id !in waits && (w.fault == WatchRules.STOPPED && (on || w.link.isNotEmpty()) || w.fault == WatchRules.OFF && on)) look(ctx, w.id)
    }

    /** The watches that run now: none while they are paused or Your shopping is put away. */
    suspend fun running(ctx: Context): List<PriceWatch> {
        val dao = ShopDesk.dao(ctx)
        val shopping = dao.shoppingOnce()?.takeIf { it.state == Folder.KEPT } ?: return emptyList()
        if (dao.page(shopping.id)?.paused != false) return emptyList()
        return dao.priceWatches().filter { it.state == ShopWatch.ON }
    }

    internal suspend fun run(ctx: Context, id: Long, words: String?, anyway: Boolean, net: Net = net(ctx)) {
        val dao = ShopDesk.dao(ctx)
        val ask = words?.let { GiftPage.clean(it, 200) }?.ifEmpty { null }
        val w = change(ctx, id) { it.copy(words = ask ?: it.words, fault = WatchRules.STOPPED) } ?: return
        if (w.link.isNotEmpty() && dao.pagesOf(id).isEmpty()) {
            when (val got = net.open(w.link)) {
                is ShopWatchDraft.ReadResult.Ok -> {
                    add(ctx, id, listOf(pick(got.page)), net, System.currentTimeMillis())
                    change(ctx, id) { it.copy(fault = "", name = got.page.title.ifBlank { it.name }, words = it.words.ifEmpty { got.page.title }, lookedAt = System.currentTimeMillis()) }
                }
                is ShopWatchDraft.ReadResult.Fail -> change(ctx, id) { it.copy(fault = got.fault) }
            }
            if (!w.more) return
        }
        if (!ShopTool.searchOn(ctx)) { change(ctx, id) { it.copy(fault = WatchRules.OFF) }; return }
        if (!anyway && ask == null && dao.pagesOf(id).isEmpty() && (ShopTool.chance(ctx, WatchRules.WIDE_QUESTION, buildJsonObject { put("words", w.words) }) ?: 0.0) >= WatchRules.SURE) {
            change(ctx, id) { it.copy(fault = WatchRules.BROAD) }; return
        }
        val got = net.find(w.words) { done, of -> live.update { if (id in it) it + (id to Live(done, of)) else it } }
        val now = System.currentTimeMillis()
        val finds = (got as? ShopNameSearch.Outcome.Found)?.draft?.all.orEmpty()
        val had = dao.pagesOf(id).any { it.state == ShopWatch.ON }
        if (finds.isNotEmpty()) add(ctx, id, finds.map(::pick), net, now, if (had) now else 0)
        val read = when (got) { is ShopNameSearch.Outcome.Found -> got.draft.read; is ShopNameSearch.Outcome.Nothing -> got.read; ShopNameSearch.Outcome.Refused -> 0 }
        ended(ctx, id, answered = got != ShopNameSearch.Outcome.Refused, read = read, now = now)
        askKind(ctx, id)
    }

    /** Writes how a look ended and when the next one is. */
    private suspend fun ended(ctx: Context, id: Long, answered: Boolean, read: Int, now: Long) {
        val any = ShopDesk.dao(ctx).pagesOf(id).any { it.state == ShopWatch.ON }
        change(ctx, id) {
            val (next, empty) = WatchRules.next(if (!answered) WatchRules.REFUSED else if (any) WatchRules.FOUND else WatchRules.NOTHING, it.empty, today())
            it.copy(fault = if (!answered) WatchRules.SILENT else if (any) "" else WatchRules.NOTHING, nextDay = next, empty = empty, read = read, lookedAt = if (answered) now else it.lookedAt)
        }
    }

    /** One product or a kind of thing: asked once, when there is something to compare. */
    private suspend fun askKind(ctx: Context, id: Long) {
        val w = ShopDesk.dao(ctx).priceWatch(id)?.takeIf { it.kind.isEmpty() && it.words.isNotEmpty() } ?: return
        val kind = WatchRules.kind(ShopTool.chance(ctx, WatchRules.KIND_QUESTION, buildJsonObject { put("words", w.words) }))
        if (kind.isNotEmpty()) change(ctx, id) { it.copy(kind = kind) }
    }

    /** Changes the row of a watch. One that was taken back meanwhile has no row, and none comes back. */
    private suspend fun change(ctx: Context, id: Long, to: (PriceWatch) -> PriceWatch): PriceWatch? = edit.withLock { ShopDesk.dao(ctx).changePriceWatch(id, to) }

    private fun pick(p: ShopWatchDraft.ReadPage) = WatchPick(p.host, p.url, p.title, p.price, p.etag, p.modified, source = p.source, stated30Cents = p.stated30Cents, pieces = p.pieces, unit = p.unit, takesUsed = if (p.price.used) 1 else 0)
    private fun pick(p: ShopNameSearch.Pick) = WatchPick(p.host, p.url, p.title, p.price, p.etag, p.modified, p.ticked, p.doubt, p.source, p.stated30Cents, p.pieces, p.unit, p.note, if (p.used) 1 else 0)

    /** Watches the best of [finds], one for each shop, and keeps the doubtful ones for the person. A page the watch knows already stays as it is. */
    private suspend fun add(ctx: Context, id: Long, finds: List<WatchPick>, net: Net, readAt: Long, foundAt: Long = 0) {
        val sure = finds.filter { !it.doubt }.sortedBy { ShopCheck.total(it.price.cents, it.price.deliveryCents) }.distinctBy { it.host }
        val closed = if (sure.size > 1) coroutineScope { sure.map { p -> async { if (runCatching { net.closed(p.url) }.getOrDefault(false)) p.url else null } }.awaitAll() }.filterNotNull().toSet() else emptySet()
        edit.withLock {
            val dao = ShopDesk.dao(ctx)
            val w = dao.priceWatch(id) ?: return
            val known = dao.pagesOf(id)
            fun new(p: WatchPick) = known.none { it.url == p.url || it.host == p.host }
            val chosen = WatchRules.choose(sure.filter(::new).map { WatchRules.Find(it.url, ShopCheck.total(it.price.cents, it.price.deliveryCents), it.url in closed) }, known.count { it.state == ShopWatch.ON })
            for (url in chosen) insert(dao, w, sure.first { it.url == url }, ShopWatch.ON, readAt, foundAt, home(ctx))
            finds.filter { it.doubt && new(it) }.take(WatchRules.MOST).forEach { insert(dao, w, it, ShopWatch.DOUBT, readAt, 0, home(ctx)) }
        }
    }

    private suspend fun insert(dao: ShopDao, w: PriceWatch, p: WatchPick, state: String, readAt: Long, foundAt: Long, home: ShopNameSearch.Home) {
        val now = System.currentTimeMillis()
        val currency = home.unit(p.price.currency)
        val page = dao.insertWatch(ShopWatch(folderId = w.folderId, url = p.url, host = p.host, title = GiftPage.clean(p.title).ifEmpty { w.name }, currency = currency, state = state, createdAt = now, checkedAt = readAt,
            etag = p.etag, modified = p.modified, groupId = w.id, orderId = w.orderId, pieces = p.pieces.coerceAtLeast(1), piecesKnown = p.pieces > 0, unit = p.unit.ifBlank { w.unit }, foundAt = foundAt, note = p.note, takesUsed = p.takesUsed))
        dao.insertPrice(ShopPrice(watchId = page, at = readAt, cents = p.price.cents, deliveryCents = p.price.deliveryCents, listCents = p.price.listCents, currency = currency,
            source = p.source, stated30Cents = p.stated30Cents, sold = p.price.availability == ShopPrice.OUT))
    }

    // ---- one more search a day ----

    /**
     * The one search of a day, for the watch whose turn it is. It reads at most [NEW_PAGES] new pages, each only where the rules of its
     * site allow it, and never in the browser: nobody waits for it.
     */
    internal suspend fun more(ctx: Context, search: suspend (String) -> List<app.caboose.agent.Builtins.Hit> = { Searching.of(Prefs.get(ctx).value).hits(it) }) {
        val prefs = Prefs.get(ctx); val today = today()
        if (prefs.value.shopSearchDay == today || !ShopTool.searchOn(ctx)) return
        val dao = ShopDesk.dao(ctx)
        val all = running(ctx).filter { it.more && it.words.isNotEmpty() && it.fault != WatchRules.BROAD && it.id !in live.value }
        val turn = WatchRules.turn(all.map { w ->
            val pages = dao.pagesOf(w.id)
            WatchRules.Waits("${w.id}", w.nextDay, pages.none { it.state == ShopWatch.ON }, pages.any { it.state == ShopWatch.STOPPED && it.fault == ShopWatch.GONE && it.checkedAt > w.lookedAt })
        }, today)
        val w = all.firstOrNull { "${it.id}" == turn } ?: return
        prefs.update { it.copy(shopSearchDay = today) }
        val home = home(ctx)
        val hits = try { search(ShopNameSearch.shopQuery(w.words, WebSearch.wikiLanguage(prefs.value.language))) } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
        val now = System.currentTimeMillis()
        if (hits == null || hits.any { it.wikipediaOnly }) { ended(ctx, w.id, false, 0, now); return }
        val known = dao.pagesOf(w.id).map { it.host }.toSet()
        val new = hits.filter { h -> ShopWatchDraft.hostOf(h.url).let { it.isNotEmpty() && it !in known } }.distinctBy { ShopWatchDraft.hostOf(it.url) }.take(NEW_PAGES)
        val got = ShopNameSearch.run(w.words, new, home = home, wants = { ShopTool.wants(ctx, w.words, home) }, look = { Wants.look(ctx, it) }, score = { ShopTool.scoreName(ctx, w.words, it) }, read = { url ->
            if (closed(ctx, url)) ShopWatchDraft.ReadResult.Fail(ShopWatch.ROBOTS) else ShopWatchDraft.fetchPage(url, search = true, ask = { ShopPageRead.ask(ctx, it) })
        })
        val had = dao.pagesOf(w.id).any { it.state == ShopWatch.ON }
        if (got.all.isNotEmpty()) add(ctx, w.id, got.all.map(::pick), net(ctx), now, if (had) now else 0)
        ended(ctx, w.id, true, got.read, now)
        askKind(ctx, w.id)
    }
    private const val NEW_PAGES = 4
    internal fun home(ctx: Context) = ShopNameSearch.Home.of(SearchWhere.phone(Prefs.get(ctx).value.language).country)

    // ---- what the person changes ----

    /** Ends a watch and gives its Undo. */
    suspend fun stop(ctx: Context, id: Long): suspend () -> Unit {
        val dao = ShopDesk.dao(ctx)
        val looking = id in live.value
        cancel(id)
        val was = dao.priceWatch(id)?.state ?: ShopWatch.STOPPED
        dao.setPriceWatchState(id, ShopWatch.STOPPED)
        return { dao.setPriceWatchState(id, was); if (looking) look(ctx, id) }
    }

    /** Takes a page out for good, and gives its Undo. */
    suspend fun takeOut(ctx: Context, page: ShopWatch): suspend () -> Unit {
        val dao = ShopDesk.dao(ctx)
        dao.setWatchState(page.id, ShopWatch.OUT)
        return { dao.setWatchState(page.id, page.state) }
    }

    /** Watches a doubtful page. False when [WatchRules.MOST] are watched already. */
    suspend fun keep(ctx: Context, page: ShopWatch): Boolean = edit.withLock {
        val dao = ShopDesk.dao(ctx)
        if (dao.pagesOf(page.groupId).count { it.state == ShopWatch.ON } >= WatchRules.MOST) return false
        dao.setWatchState(page.id, ShopWatch.ON)
        true
    }

    /** The person's own page for the watch, by a link or a name. Gives empty when it is watched now, else the words that say why not. */
    suspend fun addOwn(ctx: Context, id: Long, text: String, net: Net = net(ctx)): String {
        val dao = ShopDesk.dao(ctx)
        val link = ShopLinks.one(text).ifEmpty { text.trim().takeIf { ShopLinks.isLink(it) }.orEmpty() }
        val pick = if (link.isNotEmpty()) when (val got = net.open(link)) {
            is ShopWatchDraft.ReadResult.Ok -> pick(got.page)
            is ShopWatchDraft.ReadResult.Fail -> return WatchFaults.link(got.fault)
        } else {
            if (!ShopTool.searchOn(ctx)) return WatchFaults.NAME_OFF
            val known = dao.pagesOf(id).filter { it.state != ShopWatch.DOUBT }.map { it.url }.toSet()
            when (val got = net.find(GiftPage.clean(text, 200)) { _, _ -> }) {
                is ShopNameSearch.Outcome.Found -> got.draft.picks.firstOrNull { it.url !in known }?.let(::pick) ?: run {
                    // What the page does not state is for the person to look at, also when they asked for it by name.
                    val pages = dao.pagesOf(id); val open = got.draft.doubts.filter { d -> pages.none { it.url == d.url || it.host == d.host } }
                    add(ctx, id, open.map(::pick), net, System.currentTimeMillis())
                    return if (open.isEmpty()) WatchFaults.none(text.trim()) else WatchFaults.UNSURE
                }
                is ShopNameSearch.Outcome.Nothing -> return WatchFaults.none(text.trim())
                ShopNameSearch.Outcome.Refused -> return WatchFaults.REFUSED
            }
        }
        return edit.withLock {
            val w = dao.priceWatch(id) ?: return ""
            val pages = dao.pagesOf(id)
            val same = pages.firstOrNull { it.url == pick.url }
            when {
                same?.state == ShopWatch.ON -> "That page is already watched here."
                pages.count { it.state == ShopWatch.ON } >= WatchRules.MOST -> WatchFaults.FULL
                same != null -> { dao.setWatchState(same.id, ShopWatch.ON); "" }
                else -> { insert(dao, w, pick, ShopWatch.ON, System.currentTimeMillis(), 0, home(ctx)); "" }
            }
        }
    }

    /** From now on the watch looks for more shops by itself, and does it at once. */
    suspend fun findOthers(ctx: Context, id: Long) { change(ctx, id) { it.copy(more = true, words = it.words.ifEmpty { it.name }) }; look(ctx, id, anyway = true) }

    /** The deals of a watch are seen, so Your turn no longer names them. */
    suspend fun looked(ctx: Context, id: Long) { val now = System.currentTimeMillis(); ShopDesk.dao(ctx).lookedAll(id, now) }

    // ---- what is said of a watch ----

    /** A watch with its pages, the newest price of each, and the drops of today. */
    data class State(val watch: PriceWatch, val pages: List<ShopWatch>, val latest: Map<Long, ShopPrice>, val drops: Map<Long, ShopDeal> = emptyMap()) {
        private fun total(p: ShopWatch) = latest[p.id]?.takeIf { !it.sold }?.let { ShopCheck.total(it.cents, it.deliveryCents) } ?: Long.MAX_VALUE
        /** What prices are compared in. A page in another currency is not among the cheapest, whatever its number is. */
        val currency = WatchRules.unit(if (watch.targetCents >= 0) watch.targetCurrency else "", pages.filter { it.state == ShopWatch.ON }.mapNotNull { latest[it.id]?.currency })
        private val cheapest = compareBy<ShopWatch>({ latest[it.id]?.currency != currency }, ::total)
        /** The watched pages, cheapest first; one that is sold out or has no price comes last. */
        val on = pages.filter { it.state == ShopWatch.ON }.sortedWith(cheapest)
        val doubts = pages.filter { it.state == ShopWatch.DOUBT }.sortedWith(cheapest)
        /** The currencies of the pages when none of them has that of the person's price, so that nothing can reach it. */
        val apart: List<String> = if (watch.targetCents < 0) emptyList() else on.mapNotNull { latest[it.id]?.currency }.distinct().takeIf { currency !in it }.orEmpty()
        val best: ShopWatch? = on.firstOrNull()
        private val price = best?.let { latest[it.id] }?.takeIf { !it.sold }?.let(::money).orEmpty()
        private val shop = best?.let { ShopText.shopName(it.host) }.orEmpty()
        val row: String get() = WatchRules.row(watch.kind, on.size, price, shop)
        val chat: String get() = WatchRules.chat(watch.kind, on.size, price, shop)
        fun shows(live: Boolean, searchOn: Boolean) = WatchRules.shows(on.size, doubts.size, live, watch.fault, searchOn, watch.link.isNotEmpty() && !watch.more)
        /** What the shop of [p] calls it, when that is not what was asked for. */
        fun own(p: ShopWatch) = if (watch.kind == WatchRules.ONE) WatchRules.title(watch.name, p.title, p.host) else ""
        /** The name of a page: of one product all shops sell the same. */
        fun name(p: ShopWatch) = if (watch.kind == WatchRules.ONE) watch.name else p.title
    }
    /** The price as the page of the shop has it, without delivery. */
    fun money(p: ShopPrice): String = ShopText.money(p.cents, p.currency)

    suspend fun state(ctx: Context, id: Long): State? {
        val dao = ShopDesk.dao(ctx); val w = dao.priceWatch(id) ?: return null
        val pages = dao.pagesOf(id)
        return State(w, pages, pages.mapNotNull { p -> dao.pricesOnce(p.id).lastOrNull()?.let { p.id to it } }.toMap())
    }

    /** What a notice and Your turn say of the open [deals], by watch. */
    suspend fun told(ctx: Context, deals: List<ShopDeal>): Map<PriceWatch, List<Pair<ShopDeal, WatchRules.Told>>> {
        val dao = ShopDesk.dao(ctx)
        val prices = dao.pricesById(deals.map { it.priceId }).associateBy { it.id }
        val pages = dao.watched().associateBy { it.id }; val watches = dao.priceWatches().associateBy { it.id }
        return deals.mapNotNull { d ->
            val p = pages[d.watchId] ?: return@mapNotNull null; val w = watches[p.groupId] ?: return@mapNotNull null
            val price = prices[d.priceId]
            w to (d to WatchRules.Told(if (w.kind == WatchRules.ONE) w.name else p.title, ShopText.shopName(p.host), price?.cents ?: d.cents, d.lowCents, price?.currency ?: p.currency,
                if (d.verdict == ShopDeal.MARK) w.targetCents else -1, if (d.verdict == ShopDeal.PIECE) p.unit.ifBlank { "piece" } else "", sent = price == null || price.deliveryCents >= 0, page = if (w.kind == WatchRules.ONE) WatchRules.title(w.name, p.title, p.host) else ""))
        }.groupBy({ it.first }, { it.second })
    }
}
