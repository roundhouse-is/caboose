package app.caboose.shop

import android.app.NotificationManager
import android.content.Context
import androidx.core.app.NotificationCompat
import androidx.work.*
import app.caboose.R
import app.caboose.agent.ContextEngine
import app.caboose.data.ModelJob
import app.caboose.data.Prefs
import app.caboose.folders.Folder
import app.caboose.surfaces.Links
import app.caboose.surfaces.Pile
import app.caboose.surfaces.Place
import app.caboose.surfaces.Shade
import app.caboose.work.Notif
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.TimeUnit

/** One page of a watch draft, or one shop of a product found by name. */
data class WatchPick(
    val host: String, val url: String, val title: String, val price: PriceRead.Price,
    val etag: String = "", val modified: String = "", val ticked: Boolean = true, val doubt: Boolean = false,
    val source: String = ShopPrice.PAGE, val stated30Cents: Long = -1,
)

/** What Add a watch reads before making the watch. */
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

sealed interface WatchRead {
    data class Draft(val draft: WatchDraft) : WatchRead
    data class Fault(val fault: String) : WatchRead
}

object ShopWatchDraft {
    fun hostOf(url: String): String = runCatching { java.net.URI(url).host }.getOrNull()?.lowercase().orEmpty()

    data class ReadPage(val url: String, val host: String, val title: String, val price: PriceRead.Price, val etag: String = "", val modified: String = "",
        val source: String = ShopPrice.PAGE, val stated30Cents: Long = -1, val pieces: Int = 0, val unit: String = "", val piecesKnown: Boolean = false)
    sealed interface ReadResult {
        data class Ok(val page: ReadPage) : ReadResult
        data class Fail(val fault: String) : ReadResult
    }

    suspend fun fetchPage(ctx: Context, url: String, now: Long = System.currentTimeMillis()): ReadResult {
        val store = DbShopStore(ShopDesk.dao(ctx))
        return fetchPage(store, url, now) { text -> ShopPageRead.ask(ctx, text) }
    }

    suspend fun fetchPage(store: ShopStore, url: String, now: Long = System.currentTimeMillis(), ask: suspend (String) -> PageRead.Result? = { null }): ReadResult {
        val clean = url.trim()
        if (Closed.urlClosed(clean)) return ReadResult.Fail(ShopWatch.ROBOTS)
        val parsed = runCatching { app.caboose.agent.Ssrf.check(clean) }.getOrNull() ?: return ReadResult.Fail("noanswer")
        val (robots, path) = ShopFetch.robotsFor(clean, store, now)
        if (app.caboose.net.Robots.allows(robots.body, robots.status, path) != "allowed") return ReadResult.Fail(ShopWatch.ROBOTS)
        val res = ShopFetch.get(clean)
        if (res.status !in 200..299) return ReadResult.Fail("noanswer")
        val host = parsed.host.lowercase()
        val byCode = PriceRead.of(res.body, res.url.ifBlank { clean })
        var model: PageRead.Result? = null
        if (byCode == null || byCode.listCents >= 0) model = runCatching { ask(PageRead.visible(res.body)) }.getOrNull()
        if (byCode != null) {
            val stated30 = model?.stated30Cents ?: -1
            return ReadResult.Ok(ReadPage(clean, host, byCode.title.ifBlank { host }, byCode, res.etag, res.modified, ShopPrice.PAGE, stated30, model?.pieces ?: 0, model?.unit.orEmpty(), (model?.pieces ?: 0) > 0))
        }
        if (model == null || model.cents < 0) return ReadResult.Fail(ShopWatch.NOPRICE)
        val price = PriceRead.Price(model.cents, model.currency, model.deliveryCents, model.listCents, model.title)
        return ReadResult.Ok(ReadPage(clean, host, model.title.ifBlank { host }, price, res.etag, res.modified, ShopPrice.MODEL, model.stated30Cents, model.pieces, model.unit, model.pieces > 0))
    }

    suspend fun read(ctx: Context, url: String, markCents: Long): WatchRead {
        val clean = url.trim()
        val parsed = runCatching { app.caboose.agent.Ssrf.check(clean) }.getOrNull() ?: return WatchRead.Fault("noanswer")
        val res = fetchPage(ctx, clean)
        return when (res) {
            is ReadResult.Ok -> WatchRead.Draft(WatchDraft(clean, parsed.host.lowercase(), res.page.title, res.page.price, markCents, res.page.etag, res.page.modified,
                picks = listOf(WatchPick(res.page.host, res.page.url, res.page.title, res.page.price, res.page.etag, res.page.modified, true, false, res.page.source, res.page.stated30Cents)),
                pieces = if (res.page.pieces > 0) res.page.pieces else 1, unit = res.page.unit, piecesKnown = res.page.piecesKnown))
            is ReadResult.Fail -> WatchRead.Fault(res.fault)
        }
    }

    private suspend fun insertWatch(ctx: Context, folderId: Long, pick: WatchPick, markCents: Long, now: Long, groupId: Long = 0, orderId: Long = 0, pieces: Int = 1, unit: String = ""): Long {
        val dao = ShopDesk.dao(ctx)
        val id = dao.insertWatch(ShopWatch(folderId = folderId, url = pick.url, host = pick.host, title = pick.title, currency = pick.price.currency.ifBlank { "EUR" },
            markCents = markCents, state = ShopWatch.ON, createdAt = now, checkedAt = now, etag = pick.etag, modified = pick.modified,
            groupId = groupId, orderId = orderId, pieces = pieces, unit = unit))
        dao.insertPrice(ShopPrice(watchId = id, at = now, cents = pick.price.cents, deliveryCents = pick.price.deliveryCents, listCents = pick.price.listCents,
            currency = pick.price.currency.ifBlank { "EUR" }, source = pick.source, stated30Cents = pick.stated30Cents))
        return id
    }

    suspend fun create(ctx: Context, folderId: Long, draft: WatchDraft): List<Long> {
        val now = System.currentTimeMillis()
        val dao = ShopDesk.dao(ctx)
        val picks = draft.allPicks.filter { it.ticked && !it.doubt }.ifEmpty { draft.allPicks.take(1) }
        val ids = ArrayList<Long>()
        for (p in picks) {
            val pick = p.copy(title = when { draft.title.isNotBlank() -> draft.title; p.title.isNotBlank() -> p.title; else -> p.host })
            ids += insertWatch(ctx, folderId, pick, draft.markCents, now, orderId = draft.orderId, pieces = draft.pieces, unit = draft.unit)
        }
        val first = ids.firstOrNull() ?: return emptyList()
        if (ids.size > 1) {
            dao.setGroup(first, first)
            ids.drop(1).forEach { dao.setGroup(it, first) }
        }
        ShopCheckRunner.schedule(ctx)
        return ids
    }

    /** Adds another shop to an existing watch group. */
    suspend fun addShop(ctx: Context, folderId: Long, groupId: Long, url: String, markCents: Long): ReadResult {
        val res = fetchPage(ctx, url)
        if (res !is ReadResult.Ok) return res
        val page = res.page
        val now = System.currentTimeMillis()
        val existing = ShopDesk.dao(ctx).allWatchesOnce().filter { it.id == groupId || it.groupId == groupId }
        if (existing.any { it.url == page.url || it.host == page.host }) return ReadResult.Fail("same")
        val w = existing.firstOrNull()
        val pick = WatchPick(page.host, page.url, page.title, page.price, page.etag, page.modified, true, false, page.source, page.stated30Cents)
        insertWatch(ctx, folderId, pick, if (markCents >= 0) markCents else (w?.markCents ?: -1), now, groupId = groupId, orderId = w?.orderId ?: 0, pieces = w?.pieces ?: 1, unit = w?.unit.orEmpty())
        return res
    }

    suspend fun stop(ctx: Context, watchId: Long) {
        val dao = ShopDesk.dao(ctx)
        val w = dao.watch(watchId)
        if (w != null && w.groupId > 0) {
            dao.setGroupState(w.groupId, ShopWatch.STOPPED)
            dao.allWatchesOnce().filter { it.groupId == w.groupId || it.id == w.groupId }.forEach { dao.goneAll(it.id) }
        } else {
            dao.setWatchState(watchId, ShopWatch.STOPPED)
            dao.goneAll(watchId)
        }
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
        dao.setWatchState(watchId, ShopWatch.BOUGHT)
        dao.setWatchOrder(watchId, id)
        dao.goneAll(watchId)
        return id
    }
}

/** Runs the daily check of all watches and sends at most one deal notice a day. */
object ShopCheckRunner {
    const val WORK = "shop-watch"
    const val NOTICE_WORK = "shop-deal-notice"
    private const val TWELVE_HOURS = 12 * 3_600_000L
    private val fmt = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm", Locale.ENGLISH)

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
        ContextEngine.scope.launch(Dispatchers.IO) { runCatching { runAll(app) } }
    }

    suspend fun runAll(ctx: Context) {
        val dao = ShopDesk.dao(ctx)
        val shopping = dao.shoppingOnce() ?: return
        if (shopping.state != Folder.KEPT) return
        val page = dao.page(shopping.id) ?: return
        if (page.paused) return
        val now = System.currentTimeMillis()
        val watches = dao.watchesOnce(shopping.id).filter { it.state == ShopWatch.ON && now - it.checkedAt >= TWELVE_HOURS }
        val store = DbShopStore(dao)
        for (w in watches) {
            val updated = ShopCheck.check(store, w, now) { text -> ShopPageRead.ask(ctx, text) }
            val prices = store.prices(w.id)
            val last = prices.lastOrNull() ?: continue
            if (updated.fault.isNotEmpty()) continue
            val rows = prices.map { Verdict.Row(ShopText.dateMs(it.at), it.cents, it.deliveryCents, it.source) }
            val deals = store.deals(w.id)
            val piece = ShopPiece.of(ctx, updated.orderId)
            val v = Verdict.of(rows, updated.markCents, last.listCents, deals.map { it.cents }, last.stated30Cents, updated.pieces, updated.unit,
                piece?.totalCents ?: -1, piece?.qty ?: 1, piece?.day.orEmpty())
            if (v.deal) store.addDeal(ShopDeal(watchId = w.id, priceId = last.id, cents = ShopCheck.total(last.cents, last.deliveryCents), at = now, verdict = v.verdict))
        }
        sendNotice(ctx)
    }

    suspend fun sendNotice(ctx: Context) {
        if (!Notif.canPost(ctx)) return
        val dao = ShopDesk.dao(ctx)
        val shopping = dao.shoppingOnce() ?: return
        if (shopping.state != Folder.KEPT) return
        val nowMs = System.currentTimeMillis()
        val zone = ZoneId.systemDefault()
        val now = Instant.ofEpochMilli(nowMs).atZone(zone)
        val watches = dao.allWatchesOnce().associateBy { it.id }
        val deals = dao.allDeals().filter { !it.gone && it.toldAt == 0L && it.lookedAt == 0L && watches[it.watchId]?.state == ShopWatch.ON }
        val list = deals.map { DealNotice.Deal(watches[it.watchId]?.title.orEmpty(), Instant.ofEpochMilli(it.at).atZone(zone).toLocalDateTime().format(fmt)) }
        val current = now.toLocalDateTime().format(fmt)
        val plan = DealNotice.plan(list, Prefs.get(ctx).value.shopNoticeDay, current)
        when (plan.send) {
            "now" -> {
                post(ctx, plan, deals.firstOrNull()?.id ?: 0L)
                deals.forEach { dao.setDealTold(it.id, nowMs) }
                Prefs.get(ctx).update { it.copy(shopNoticeDay = now.toLocalDate().toString()) }
            }
            "at" -> {
                val target = runCatching { LocalDateTime.parse(plan.at) }.getOrNull() ?: return
                val delay = Duration.between(now.toLocalDateTime(), target).toMillis().coerceAtLeast(1000)
                WorkManager.getInstance(ctx).enqueueUniqueWork(NOTICE_WORK, ExistingWorkPolicy.REPLACE,
                    OneTimeWorkRequestBuilder<ShopWorker>().setInitialDelay(delay, TimeUnit.MILLISECONDS)
                        .setInputData(workDataOf("notice" to true))
                        .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()).build())
            }
            else -> {}
        }
    }

    private fun post(ctx: Context, plan: DealNotice.Plan, dealId: Long) {
        fun base() = NotificationCompat.Builder(ctx, Notif.CH_DEALS).setSmallIcon(R.drawable.ic_stat_caboose)
        val b = base().setContentTitle(plan.title).setContentText(plan.body).setAutoCancel(true)
            .setCategory(NotificationCompat.CATEGORY_REMINDER).setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(base().setContentTitle(plan.lockedTitle).setContentText(plan.lockedBody).build())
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
