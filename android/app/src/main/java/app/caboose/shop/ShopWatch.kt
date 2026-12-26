package app.caboose.shop

import android.content.Context
import androidx.core.app.NotificationCompat
import androidx.work.*
import app.caboose.R
import app.caboose.agent.ContextEngine
import app.caboose.data.Prefs
import app.caboose.folders.Folder
import app.caboose.surfaces.Links
import app.caboose.surfaces.Pile
import app.caboose.surfaces.Place
import app.caboose.surfaces.Shade
import app.caboose.work.Notif
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import java.time.Duration
import java.time.LocalDateTime
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit

/** One page of a watch draft, or one shop of a product found by name. */
data class WatchPick(
    val host: String, val url: String, val title: String, val price: PriceRead.Price,
    val etag: String = "", val modified: String = "", val ticked: Boolean = true, val doubt: Boolean = false,
    val source: String = ShopPrice.PAGE, val stated30Cents: Long = -1, val pieces: Int = 0, val unit: String = "", val note: String = "", val takesUsed: Int = -1,
)

/** A watch as a draft card of an old chat holds it. */
data class WatchDraft(
    val url: String, val host: String, val title: String, val price: PriceRead.Price, val markCents: Long,
    val etag: String = "", val modified: String = "",
    val picks: List<WatchPick> = emptyList(),
    val orderId: Long = 0, val pieces: Int = 1, val unit: String = "", val piecesKnown: Boolean = false,
    val name: String = "",
) {
    val allPicks: List<WatchPick>
        get() = if (picks.isNotEmpty()) picks else listOf(WatchPick(host, url, title, price, etag, modified))
}

object ShopWatchDraft {
    fun hostOf(url: String): String = runCatching { java.net.URI(url).host }.getOrNull()?.lowercase().orEmpty()

    fun pathOf(url: String): String = runCatching { java.net.URI(url).path }.getOrNull().orEmpty()

    /** [start]: how its visible text begins, to tell what kind of page it is. */
    data class ReadPage(val url: String, val host: String, val title: String, val price: PriceRead.Price, val etag: String = "", val modified: String = "",
        val source: String = ShopPrice.PAGE, val stated30Cents: Long = -1, val pieces: Int = 0, val unit: String = "", val piecesKnown: Boolean = false, val start: String = "")
    sealed interface ReadResult {
        data class Ok(val page: ReadPage) : ReadResult
        data class Fail(val fault: String) : ReadResult
    }

    /** [search]: one of many results, where a page that was read and has no price is no shop, so it is not drawn as well. */
    suspend fun fetchPage(ctx: Context, url: String, search: Boolean = false): ReadResult =
        fetchPage(url, search, { text -> ShopPageRead.ask(ctx, text) }) { u -> drawn(u) }

    /** The page in Caboose's browser, up to the moment its structured data has the price. */
    suspend fun drawn(url: String): String? = app.caboose.browser.PageBrowser.html(url) { PriceRead.of(it, url) != null }

    /**
     * A page the person asked for, by its link or by a product's name, is their visit (owner, 21 Dec 2026), so robots rules, which are for
     * crawlers, do not stop it; the daily check in the background keeps them. The plain read first, as the app's own agent. When that is
     * turned away (a wall that answers bots with an error) or finds no price, as on a page that draws its words with scripts, [browser]
     * renders it and the price is read from what it shows. Null from [browser] means it could not render the page either.
     */
    suspend fun fetchPage(url: String, search: Boolean = false, ask: suspend (String) -> PageRead.Result? = { null }, browser: suspend (String) -> String? = { null }): ReadResult {
        val clean = url.trim()
        val parsed = runCatching { app.caboose.agent.Ssrf.check(clean) }.getOrNull() ?: return ReadResult.Fail("noanswer")
        if (ShopLinks.isSearch(clean, priced = true)) return ReadResult.Fail(ShopWatch.MANY)
        val host = parsed.host.lowercase()
        val plain = plainRead(clean, host, ask)
        if (plain !is ReadResult.Fail || plain.fault == ShopWatch.GONE || plain.fault == ShopWatch.MANY || (search && plain.fault == ShopWatch.NOPRICE)) return plain
        val html = try { browser(clean) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { null } ?: return plain
        return rendered(clean, host, html, ask) ?: plain
    }

    private const val THIN = 200

    private fun PageRead.Result.price() = PriceRead.Price(cents, currency, deliveryCents, listCents, title, shipsTo = delivers,
        availability = when (stock) { "in" -> "InStock"; "out" -> ShopPrice.OUT; else -> "" }, used = used)

    private suspend fun plainRead(clean: String, host: String, ask: suspend (String) -> PageRead.Result?): ReadResult {
        val res = ShopFetch.get(clean)
        if (res.status == 404 || res.status == 410) return ReadResult.Fail(ShopWatch.GONE)
        if (res.status !in 200..299) return ReadResult.Fail("noanswer")
        val byCode = PriceRead.of(res.body, res.url.ifBlank { clean })
        val text = PageRead.visible(res.body)
        // Next to no words: scripts draw the page, or it is a check before the page.
        if (byCode == null && text.length < THIN) return ReadResult.Fail("noanswer")
        var model: PageRead.Result? = null
        if (byCode == null || byCode.listCents >= 0) model = runCatching { ask(text) }.getOrNull()
        if (byCode?.gone == true || (byCode == null && model?.gone == true)) return ReadResult.Fail(ShopWatch.GONE)
        if (byCode != null) {
            val stated30 = model?.stated30Cents ?: -1
            return ReadResult.Ok(ReadPage(clean, host, byCode.title.ifBlank { host }, byCode, res.etag, res.modified, ShopPrice.PAGE, stated30, model?.pieces ?: 0, model?.unit.orEmpty(), (model?.pieces ?: 0) > 0, text.take(Wants.START)))
        }
        if (model?.many == true) return ReadResult.Fail(ShopWatch.MANY)
        if (model == null || model.cents < 0) return ReadResult.Fail(ShopWatch.NOPRICE)
        val price = model.price()
        return ReadResult.Ok(ReadPage(clean, host, model.title.ifBlank { host }, price, res.etag, res.modified, ShopPrice.MODEL, model.stated30Cents, model.pieces, model.unit, model.pieces > 0, text.take(Wants.START)))
    }

    /** The page as the browser drew it: structured data first, then the model on its visible text. Null when neither has a price. */
    internal suspend fun rendered(url: String, host: String, html: String, ask: suspend (String) -> PageRead.Result?): ReadResult? {
        val byCode = PriceRead.of(html, url); val text = PageRead.visible(html)
        val model = if (byCode == null || byCode.listCents >= 0) runCatching { ask(text) }.getOrNull() else null
        if (byCode?.gone == true || (byCode == null && model?.gone == true)) return ReadResult.Fail(ShopWatch.GONE)
        if (byCode != null) return ReadResult.Ok(ReadPage(url, host, byCode.title.ifBlank { host }, byCode, source = ShopPrice.BROWSER, stated30Cents = model?.stated30Cents ?: -1,
            pieces = model?.pieces ?: 0, unit = model?.unit.orEmpty(), piecesKnown = (model?.pieces ?: 0) > 0, start = text.take(Wants.START)))
        if (model?.many == true) return ReadResult.Fail(ShopWatch.MANY)
        if (model == null || model.cents < 0) return null
        val price = model.price()
        return ReadResult.Ok(ReadPage(url, host, model.title.ifBlank { host }, price, source = ShopPrice.BROWSER, stated30Cents = model.stated30Cents, pieces = model.pieces, unit = model.unit, piecesKnown = model.pieces > 0, start = text.take(Wants.START)))
    }

    /** Watches the pages of a [draft] in an old chat. [readAt] is when their prices were read, so that one of an earlier day is checked soon. */
    suspend fun create(ctx: Context, folderId: Long, draft: WatchDraft, readAt: Long = 0): Long {
        val now = System.currentTimeMillis()
        val name = draft.name.ifBlank { draft.title }.ifBlank { draft.host }
        val one = draft.allPicks.size == 1
        return PriceWatches.startWith(ctx, PriceWatch(folderId = folderId, name = name, words = name, link = if (one) draft.url else "", targetCents = draft.markCents, targetCurrency = draft.allPicks.first().price.currency.ifBlank { "EUR" }, kind = if (one) WatchRules.ONE else "",
            createdAt = now, more = !one, orderId = draft.orderId, unit = draft.unit),
            draft.allPicks.map { it.copy(doubt = it.doubt || !it.ticked, pieces = if (draft.piecesKnown || draft.orderId > 0) draft.pieces else it.pieces, unit = draft.unit) }, if (readAt in 1..now) readAt else now)
    }

    suspend fun buy(ctx: Context, watchId: Long): Long? {
        val dao = ShopDesk.dao(ctx)
        val w = dao.watch(watchId) ?: return null
        val last = dao.pricesOnce(watchId).lastOrNull()
        val shopping = ShopOrders.ensureShopping(ctx)
        val folderDao = app.caboose.folders.FolderDesk.dao(ctx)
        val now = System.currentTimeMillis()
        val name = "${w.host}: ${w.title}".take(120)
        val id = folderDao.insert(Folder(name = name, state = Folder.KEPT, createdAt = now, checkedAt = now))
        dao.putPage(ShopPage(folderId = id, role = ShopPage.ORDER, parentId = shopping, number = "", shop = w.host))
        val price = last?.let { " for ${ShopText.money(it.cents, it.currency)}" }.orEmpty()
        val sentence = "You said you bought it at ${w.host}$price."
        folderDao.insertEntries(listOf(app.caboose.folders.FolderEntry(folderId = id, kind = "stage", value = "ordered", quote = sentence, words = sentence,
            source = app.caboose.folders.FolderEntry.SAID, sourceId = -now, at = now, fix = app.caboose.folders.FolderEntry.MINE, fixedAt = now)))
        folderDao.setSaid(id, Folder.NONE)
        dao.setPriceWatchState(w.groupId, ShopWatch.BOUGHT)
        dao.setWatchOrder(watchId, id)
        return id
    }
}

/** Runs the daily check of all watches and sends at most one deal notice a day. */
object ShopCheckRunner {
    const val WORK = "shop-watch"
    const val NOTICE_WORK = "shop-deal-notice"
    private const val TWELVE_HOURS = 12 * 3_600_000L
    private const val DAY = 24 * 3_600_000L
    fun schedule(ctx: Context) {
        val now = ZonedDateTime.now()
        val minute = 7 * 60 + java.util.Random().nextInt(180)
        var at = now.toLocalDate().atTime(minute / 60, minute % 60).atZone(now.zone)
        if (!at.isAfter(now)) at = at.plusDays(1)
        val delay = Duration.between(now, at).toMillis().coerceAtLeast(1000)
        val req = PeriodicWorkRequestBuilder<ShopWorker>(24, TimeUnit.HOURS)
            .setInitialDelay(delay, TimeUnit.MILLISECONDS)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        WorkManager.getInstance(ctx).enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.KEEP, req)
    }

    fun dueOnOpen(ctx: Context) {
        val app = ctx.applicationContext
        ContextEngine.scope.launch(Dispatchers.IO) { runCatching { runAll(app, open = true) } }
    }

    private val once = Mutex()

    /**
     * Checks the watched pages, tells what got cheaper, and looks for more shops for one watch. [open]: the person opened Your shopping.
     * Only then is a page read in the browser: a page that was read there before, or on a site whose terms forbid background reads, at
     * most once a day, and one the plain check could not read. The background never does.
     */
    suspend fun runAll(ctx: Context, open: Boolean = false) = once.withLock {
        PriceWatches.resume(ctx)
        val watches = PriceWatches.running(ctx)
        val dao = ShopDesk.dao(ctx)
        val ids = watches.map { it.id }.toSet()
        // Several watches can hold the same page: it is read once, but apart when only one of them takes a used one.
        val pages = dao.watched().filter { it.groupId in ids }.groupBy { it.url to it.takesUsed }.values.sortedBy { same -> same.minOf { it.checkedAt } }
        val side = Semaphore(SIDE)
        coroutineScope { pages.forEach { same -> launch { side.withPermit { runCatching { check(ctx, same, open) }.onFailure { if (it is CancellationException) throw it } } } } }
        for (w in watches) judge(ctx, w)
        sendNotice(ctx)
        PriceWatches.more(ctx)
    }
    /** Shops read side by side. */
    private const val SIDE = 4

    /** One check of a page, for each watch that holds it. */
    private suspend fun check(ctx: Context, same: List<ShopWatch>, open: Boolean) {
        val dao = ShopDesk.dao(ctx); val store = DbShopStore(dao)
        val now = System.currentTimeMillis(); val w = same.minBy { it.checkedAt }
        val visit = store.prices(w.id).lastOrNull()?.source == ShopPrice.BROWSER || Closed.isClosed(w.host)
        val age = now - w.checkedAt
        if (if (visit) !open || age < DAY else age < TWELVE_HOURS) return
        suspend fun rendered(of: ShopWatch) = ShopCheck.rendered(store, of, now, { text -> ShopPageRead.ask(ctx, text) }) { ShopWatchDraft.drawn(it) }
        var updated = if (visit) rendered(w) else ShopCheck.check(store, w, now) { text -> ShopPageRead.ask(ctx, text) }
        if (!visit && open && updated.fault in ShopCheck.BROWSER_FAULTS) updated = rendered(updated)
        val price = if (updated.fault.isEmpty()) store.prices(w.id).lastOrNull() else null
        for (o in same) {
            var n = updated
            if (o.id != w.id) {
                n = o.copy(checkedAt = updated.checkedAt, fault = updated.fault, faultSince = updated.faultSince, etag = updated.etag, modified = updated.modified, title = updated.title, currency = updated.currency, takesUsed = updated.takesUsed)
                price?.let { store.addPrice(it.copy(id = 0, watchId = o.id)); ShopCheck.ended(store, o, it.currency, ShopCheck.total(it.cents, it.deliveryCents)) }
            }
            if (n.fault == ShopWatch.GONE && WatchRules.leaves(ShopText.dateMs(n.faultSince), ShopText.dateMs(now))) n = n.copy(state = ShopWatch.STOPPED)
            if (n != updated || n.state != updated.state) store.updateWatch(n)
        }
    }

    /** Keeps what got cheaper today in [w], by the rules of [WatchRules.drops]. For something bought before also what costs less for each piece. */
    suspend fun judge(ctx: Context, w: PriceWatch) {
        val dao = ShopDesk.dao(ctx); val now = System.currentTimeMillis(); val today = ShopText.dateMs(now)
        val pages = dao.pagesOf(w.id).filter { it.state == ShopWatch.ON }
        val rows = pages.associate { it.id to dao.pricesOnce(it.id) }; val deals = pages.associate { it.id to dao.dealsOnce(it.id) }
        val order = ShopPiece.of(ctx, w.orderId)
        val beside = pages.associate { p ->
            val last = rows.getValue(p.id).lastOrNull()
            p.id to Verdict.of(rows.getValue(p.id).filter { it.currency == last?.currency }.map { Verdict.Row(ShopText.dateMs(it.at), it.cents, it.deliveryCents) }, last?.listCents ?: -1, last?.stated30Cents ?: -1,
                if (p.piecesKnown) p.pieces else 0, p.unit, order?.totalCents ?: -1, order?.qty ?: 1, order?.day.orEmpty())
        }
        val drops = WatchRules.drops(w.kind, pages.map { p ->
            WatchRules.Page("${p.id}", rows.getValue(p.id).map { WatchRules.Check(ShopText.dateMs(it.at), ShopCheck.total(it.cents, it.deliveryCents), it.sold, it.cents, it.deliveryCents >= 0, it.currency) }, deals.getValue(p.id).map { it.cents }, beside.getValue(p.id).void)
        }, w.targetCents, today, w.targetCurrency)
        suspend fun keep(p: ShopWatch, cents: Long, verdict: String, low: Long) { dao.insertDeal(ShopDeal(watchId = p.id, priceId = rows.getValue(p.id).last().id, cents = cents, at = now, verdict = verdict, lowCents = low)) }
        for (d in drops) keep(pages.first { "${it.id}" == d.id }, d.total, if (d.price) ShopDeal.MARK else ShopDeal.LOWEST, d.low)
        if (order != null) for (p in pages) {
            val last = rows.getValue(p.id).lastOrNull() ?: continue; val total = ShopCheck.total(last.cents, last.deliveryCents); val v = beside.getValue(p.id)
            if (v.piece.isNotEmpty() && !v.void && !last.sold && ShopText.dateMs(last.at) == today && drops.none { it.id == "${p.id}" } && deals.getValue(p.id).none { it.cents == total }) keep(p, total, ShopDeal.PIECE, -1)
        }
    }

    /** Tells of all open drops in one notice, the biggest by name. */
    suspend fun sendNotice(ctx: Context) {
        if (!Notif.canPost(ctx) || PriceWatches.running(ctx).isEmpty()) return
        val dao = ShopDesk.dao(ctx); val nowMs = System.currentTimeMillis()
        val told = PriceWatches.told(ctx, dao.openDealsOnce().filter { it.toldAt == 0L }).values.flatten()
        val big = WatchRules.biggest(told) { it.second } ?: return
        val now = LocalDateTime.now()
        val at = DealNotice.at(Prefs.get(ctx).value.shopNoticeDay, now) ?: return
        if (at <= now) {
            val (title, body) = WatchRules.notice(told.map { it.second })
            post(ctx, title, body, big.first.id)
            told.forEach { dao.setDealTold(it.first.id, nowMs) }
            Prefs.get(ctx).update { it.copy(shopNoticeDay = now.toLocalDate().toString()) }
        } else WorkManager.getInstance(ctx).enqueueUniqueWork(NOTICE_WORK, ExistingWorkPolicy.REPLACE,
            OneTimeWorkRequestBuilder<ShopWorker>().setInitialDelay(Duration.between(now, at).toMillis().coerceAtLeast(1000), TimeUnit.MILLISECONDS)
                .setInputData(workDataOf("notice" to true)).build())
    }

    private fun post(ctx: Context, title: String, body: String, dealId: Long) {
        fun base() = NotificationCompat.Builder(ctx, Notif.CH_DEALS).setSmallIcon(R.drawable.ic_stat_caboose)
        val b = base().setContentTitle(title).setContentText(body).setStyle(NotificationCompat.BigTextStyle().bigText(body)).setAutoCancel(true)
            .setCategory(NotificationCompat.CATEGORY_REMINDER).setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(base().setContentTitle(DealNotice.LOCKED).setContentText(DealNotice.LOCKED_LINE).build())
            .setContentIntent(Links.pending(ctx, 8512, Links.of(Place.Shop(dealId))))
        Shade.post(ctx, Pile.alone("shop_deal"), 8511, b, tag = "shop_deal")
    }
}

class ShopWorker(private val ctx: Context, p: WorkerParameters) : CoroutineWorker(ctx, p) {
    override suspend fun doWork(): Result {
        if (inputData.getBoolean("notice", false)) ShopCheckRunner.sendNotice(applicationContext)
        else ShopCheckRunner.runAll(applicationContext)
        return Result.success()
    }
}
