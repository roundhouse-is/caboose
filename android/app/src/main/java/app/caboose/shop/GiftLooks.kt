package app.caboose.shop

import android.content.Context
import app.caboose.agent.ContextEngine
import app.caboose.data.Prefs
import app.caboose.net.Decide
import app.caboose.net.Scored
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Looks in shops for gift ideas, one look for each idea at a time. It goes on when the page is left, and ends in the idea's own row. */
object GiftLooks {
    /** A look under way: the words that went to the web search and how many shop pages are done. */
    data class Live(val words: String = "", val read: Int = 0, val pages: Int = 0)

    val live = MutableStateFlow<Map<Long, Live>>(emptyMap())
    private val edit = Mutex()

    /** The person opened the idea's page: the first time looks by itself, never again after that. */
    fun open(ctx: Context, id: Long): Job? = start(ctx, id, null, true)

    /** The person asked for a look, with their own [words] or with those of the idea. */
    fun again(ctx: Context, id: Long, words: String? = null): Job? = start(ctx, id, words, false)

    private fun start(ctx: Context, id: Long, words: String?, first: Boolean): Job? {
        val app = ctx.applicationContext
        synchronized(this) {
            if (id in live.value) return null
            live.update { it + (id to Live()) }
        }
        return ContextEngine.scope.launch(Dispatchers.IO) {
            // A look that broke leaves the mark it made at the start, and the page says that it was cut short.
            try { look(app, id, words, first) } catch (e: CancellationException) { throw e } catch (_: Exception) {} finally { live.update { it - id } }
        }
    }

    /** One look. [read] fetches a shop's page; a test gives its own. */
    internal suspend fun look(ctx: Context, id: Long, words: String?, first: Boolean,
        read: suspend (String, Boolean) -> ShopWatchDraft.ReadResult = { url, search -> ShopWatchDraft.fetchPage(ctx, url, search) }) {
        val g = ShopDesk.dao(ctx).gift(id) ?: return
        val old = GiftLook.of(g.look)
        if (first && (old.tried > 0 || g.state != ShopGift.IDEA)) return
        val link = GiftPage.link(g).ifEmpty { null }
        val search = ShopTool.searchOn(ctx)
        if (!search && link == null) return
        // The person's own words go as typed; those of the idea without the name of who it is for.
        val ask = words?.let { GiftPage.clean(it, 200) } ?: GiftPage.words(g.idea, GiftPage.names(g))
        live.update { if (id in it) it + (id to Live(ask)) else it }
        change(ctx, id) { it.copy(words = ask, tried = System.currentTimeMillis(), fault = GiftLook.STOPPED) }
        coroutineScope {
            val page = link?.let { async { read(it, false) } }
            val broad = search && (ask.isEmpty() || (first && link == null && wide(ctx, ask)))
            val shops = if (!search || broad) null else ShopTool.findByName(ctx, ask, onPage = { done, of -> live.update { if (id in it) it + (id to Live(ask, done, of)) else it } }) { read(it, true) }
            val kept = page?.await()
            change(ctx, id) { l -> ended(l, broad, shops, kept, System.currentTimeMillis()) }
        }
    }

    /** The idea's look after a look ended. What a failed look did not bring stays from before, with its day. */
    internal fun ended(l: GiftLook, broad: Boolean, shops: ShopNameSearch.Outcome?, kept: ShopWatchDraft.ReadResult?, now: Long): GiftLook {
        var n = l.copy(tried = now, fault = "")
        when (shops) {
            is ShopNameSearch.Outcome.Found -> n = n.copy(at = now, read = shops.draft.read, found = shops.draft.all.filter { GiftPage.web(it.url) }.map {
                GiftProduct(GiftPage.clean(it.title), GiftPage.clean(it.host), it.url, it.price.cents, it.price.deliveryCents, it.price.currency.ifBlank { "EUR" }, it.source, now, it.doubt)
            })
            is ShopNameSearch.Outcome.Nothing -> n = n.copy(read = shops.read, fault = GiftLook.NOTHING)
            ShopNameSearch.Outcome.Refused -> n = n.copy(fault = GiftLook.SILENT)
            null -> if (broad) n = n.copy(fault = GiftLook.BROAD)
        }
        when (kept) {
            is ShopWatchDraft.ReadResult.Ok -> kept.page.let { p ->
                n = n.copy(keptFault = "", at = if (n.found.isEmpty()) now else n.at,
                    kept = GiftProduct(GiftPage.clean(p.title), GiftPage.clean(p.host), p.url, p.price.cents, p.price.deliveryCents, p.price.currency.ifBlank { "EUR" }, p.source, now))
            }
            is ShopWatchDraft.ReadResult.Fail -> n = n.copy(keptFault = kept.fault)
            null -> Unit
        }
        return n
    }

    /** Whether the words name only a wide kind of gift. No model or no answer: just look. */
    private suspend fun wide(ctx: Context, words: String): Boolean =
        ((Decide.of(Prefs.get(ctx).value).score(GiftPage.BROAD_QUESTION, buildJsonObject { put("words", words) }, 3_000, "interactive") as? Scored.Of)?.p() ?: 0.0) >= GiftPage.BROAD

    /** Changes the look on the idea's own row. An idea taken out meanwhile has no row, and none comes back. */
    private suspend fun change(ctx: Context, id: Long, to: (GiftLook) -> GiftLook) = edit.withLock {
        val dao = ShopDesk.dao(ctx)
        dao.gift(id)?.let { dao.setGiftLook(id, to(GiftLook.of(it.look)).encode()) }
    }

    /** Who gave the [link] of an idea, unless something else has said it meanwhile. */
    internal suspend fun tell(ctx: Context, id: Long, link: String, byHand: Boolean) = edit.withLock {
        val dao = ShopDesk.dao(ctx)
        dao.gift(id)?.let { g -> GiftLook.of(g.look).let { if (g.link == link && it.byHand == null) dao.setGiftLook(id, it.copy(byHand = byHand).encode()) } }
    }

    /** The product of the idea's running watch with its latest price, or null when nothing is watched. */
    suspend fun watched(ctx: Context, g: ShopGift): GiftProduct? {
        val dao = ShopDesk.dao(ctx)
        return group(dao, g.watchId).filter { it.state == ShopWatch.ON }.map { w ->
            val p = dao.pricesOnce(w.id).lastOrNull()
            GiftProduct(GiftPage.clean(w.title), GiftPage.clean(w.host), w.url, p?.cents ?: -1, p?.deliveryCents ?: -1, p?.currency ?: w.currency, p?.source ?: ShopPrice.PAGE, p?.at ?: 0)
        }.minByOrNull { if (it.cents >= 0) it.total else Long.MAX_VALUE }
    }

    private suspend fun group(dao: ShopDao, watchId: Long): List<ShopWatch> {
        val w = if (watchId > 0) dao.watch(watchId) ?: return emptyList() else return emptyList()
        return if (w.groupId > 0) dao.allWatchesOnce().filter { it.groupId == w.groupId || it.id == w.groupId } else listOf(w)
    }

    /** What became of an idea's watch: it ended, or it goes on without the idea. */
    private enum class End(val said: String) { NONE(""), STOPPED(". Its price is no longer watched."), LEFT(". Its price is still watched.") }
    /** What an Undo puts back: the watch the idea had, and where it ended, its shops' states and the deals that were open. */
    private class Before(val watchId: Long, val own: Boolean, val states: List<Pair<Long, String>>, val deals: List<Long>, val end: End)

    /** The idea gets the watch, or none with 0. [own]: a gift idea started it. */
    private suspend fun link(dao: ShopDao, id: Long, watchId: Long, own: Boolean) {
        val g = dao.gift(id) ?: return
        dao.setGiftWatch(id, watchId)
        val l = GiftLook.of(g.look)
        if (l.own != own) dao.setGiftLook(id, l.copy(own = own).encode())
    }
    private suspend fun back(dao: ShopDao, id: Long, b: Before) {
        if (b.end == End.STOPPED) {
            b.states.forEach { (w, s) -> dao.setWatchState(w, s) }
            if (b.deals.isNotEmpty()) dao.dealsBack(b.deals)
        }
        link(dao, id, b.watchId, b.own)
    }
    /** The other ideas that watch one of [watches]. */
    private suspend fun others(dao: ShopDao, id: Long, watches: Collection<Long>): List<ShopGift> =
        dao.allGiftsOnce().filter { o -> o.id != id && o.state == ShopGift.IDEA && o.watchId > 0 && group(dao, o.watchId).any { it.id in watches } }

    /** Takes the watch off the idea. It ends only when a gift idea started it and no other idea watches the same: else it is not the idea's to end. */
    private suspend fun end(ctx: Context, dao: ShopDao, g: ShopGift): Before {
        val ws = group(dao, g.watchId); val own = GiftLook.of(g.look).own
        val end = when {
            ws.none { it.state == ShopWatch.ON } -> End.NONE
            own && others(dao, g.id, ws.map { it.id }).isEmpty() -> End.STOPPED
            else -> End.LEFT
        }
        val b = Before(g.watchId, own, ws.map { it.id to it.state }, ws.flatMap { dao.dealsOnce(it.id) }.filter { !it.gone }.map { it.id }, end)
        if (end == End.STOPPED) ShopWatchDraft.stop(ctx, g.watchId)
        if (end != End.NONE) link(dao, g.id, 0, false)
        return b
    }

    /** Watches [p] for the idea; the watch it had before ends. Gives the Undo, or null when there is nothing to watch. */
    suspend fun watch(ctx: Context, id: Long, p: GiftProduct): (suspend () -> Unit)? = edit.withLock {
        val dao = ShopDesk.dao(ctx)
        val g = dao.gift(id) ?: return@withLock null
        if (p.cents < 0 || !GiftPage.web(p.url)) return@withLock null
        // The person or another idea may watch this very page already: one page is checked once a day, not twice.
        val same = dao.watchesOnce(g.folderId).firstOrNull { it.state == ShopWatch.ON && it.url == p.url }
        if (same != null && group(dao, g.watchId).any { it.id == same.id }) return@withLock null
        val b = end(ctx, dao, g)
        val price = PriceRead.Price(p.cents, p.currency, p.delivery, -1, p.name)
        val made = if (same != null) 0L else ShopWatchDraft.create(ctx, g.folderId, WatchDraft(p.url, p.host, p.name, price, -1, picks = listOf(WatchPick(p.host, p.url, p.name, price, source = p.source))), p.at).first()
        link(dao, id, same?.id ?: made, same == null || others(dao, id, listOf(same.id)).any { GiftLook.of(it.look).own })
        suspend {
            edit.withLock {
                // Another idea may watch it by now.
                if (made > 0 && others(dao, id, listOf(made)).isEmpty()) { dao.deleteWatch(made); dao.dropAlertsFor(made) }
                back(dao, id, b)
            }
        }
    }

    /** What was done, for the line with Undo. */
    class Did(val said: String, val undo: suspend () -> Unit)

    suspend fun stopWatching(ctx: Context, id: Long): Did? = edit.withLock {
        val dao = ShopDesk.dao(ctx)
        val g = dao.gift(id) ?: return@withLock null
        val b = end(ctx, dao, g)
        if (b.end == End.NONE) return@withLock null
        Did(if (b.end == End.STOPPED) "Its price is no longer watched" else "Taken off this idea. Its price is still watched.") { edit.withLock { back(dao, id, b) } }
    }

    /** Takes the idea out, and its watch with it. */
    suspend fun takeOut(ctx: Context, id: Long): Did? = edit.withLock {
        val dao = ShopDesk.dao(ctx)
        val g = dao.gift(id) ?: return@withLock null
        val b = end(ctx, dao, g)
        dao.deleteGift(id)
        Did("Idea taken out" + b.end.said) { edit.withLock { dao.insertGift(g); back(dao, id, b) } }
    }

    /** Marks the idea bought, with [p] or without a known product. Its watch ends. */
    suspend fun bought(ctx: Context, id: Long, p: GiftProduct?): Did? = mark(ctx, id, ShopGift.BOUGHT, "Marked bought") { it.copy(bought = p, boughtAt = System.currentTimeMillis()) }

    /** Marks the idea given, and keeps which product was bought. Its watch ends. */
    suspend fun given(ctx: Context, id: Long): Did? = mark(ctx, id, ShopGift.GIVEN, "Marked given") { it }

    private suspend fun mark(ctx: Context, id: Long, state: String, said: String, to: (GiftLook) -> GiftLook): Did? = edit.withLock {
        val dao = ShopDesk.dao(ctx)
        val g = dao.gift(id) ?: return@withLock null
        val was = GiftLook.of(g.look)
        val b = end(ctx, dao, g)
        dao.gift(id)?.let { dao.setGiftLook(id, to(GiftLook.of(it.look)).encode()) }
        dao.setGiftState(id, state)
        Did(said + b.end.said) {
            edit.withLock {
                // A look may have ended since: only what was marked goes back.
                dao.gift(id)?.let { now -> dao.setGiftLook(id, GiftLook.of(now.look).copy(bought = was.bought, boughtAt = was.boughtAt).encode()) }
                dao.setGiftState(id, g.state)
                back(dao, id, b)
            }
        }
    }

    /** Not bought, or Not given, on the idea's page: the shops come back. A given idea that was bought is bought again. */
    suspend fun unmark(ctx: Context, id: Long) = edit.withLock {
        val dao = ShopDesk.dao(ctx)
        val g = dao.gift(id) ?: return@withLock
        val l = GiftLook.of(g.look)
        if (g.state == ShopGift.GIVEN && l.boughtAt > 0) dao.setGiftState(id, ShopGift.BOUGHT)
        else { dao.setGiftLook(id, l.copy(bought = null, boughtAt = 0).encode()); dao.setGiftState(id, ShopGift.IDEA) }
    }

    /** The idea gets the link of a shop page, and Caboose looks there. */
    suspend fun addLink(ctx: Context, id: Long, link: String): Boolean {
        val clean = ShopLinks.one(link).ifEmpty { link.trim() }
        if (!GiftPage.web(clean)) return false
        ShopDesk.dao(ctx).setGiftLink(id, clean)
        change(ctx, id) { it.copy(kept = null, keptFault = "", byHand = true) }
        again(ctx, id)
        return true
    }
}
