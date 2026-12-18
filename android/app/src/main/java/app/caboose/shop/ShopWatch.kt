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

/** What Add a watch reads before making the watch. */
data class WatchDraft(
    val url: String, val host: String, val title: String, val price: PriceRead.Price, val markCents: Long,
    val etag: String = "", val modified: String = "",
)

sealed interface WatchRead {
    data class Draft(val draft: WatchDraft) : WatchRead
    data class Fault(val fault: String) : WatchRead
}

object ShopWatchDraft {
    fun hostOf(url: String): String = runCatching { java.net.URI(url).host }.getOrNull()?.lowercase().orEmpty()

    suspend fun read(ctx: Context, url: String, markCents: Long): WatchRead {
        val clean = url.trim()
        val parsed = runCatching { app.caboose.agent.Ssrf.check(clean) }.getOrNull() ?: return WatchRead.Fault("noanswer")
        val store = DbShopStore(ShopDesk.dao(ctx))
        val (robots, path) = ShopFetch.robotsFor(clean, store, System.currentTimeMillis())
        if (Robots.allows(robots.body, robots.status, path) != "allowed") return WatchRead.Fault(ShopWatch.ROBOTS)
        val res = ShopFetch.get(clean)
        if (res.status !in 200..299) return WatchRead.Fault("noanswer")
        val price = PriceRead.of(res.body, res.url.ifBlank { clean }) ?: return WatchRead.Fault(ShopWatch.NOPRICE)
        val host = parsed.host.lowercase()
        return WatchRead.Draft(WatchDraft(clean, host, price.title.ifBlank { host }, price, markCents, res.etag, res.modified))
    }

    suspend fun create(ctx: Context, folderId: Long, draft: WatchDraft): Long {
        val now = System.currentTimeMillis()
        val dao = ShopDesk.dao(ctx)
        val id = dao.insertWatch(ShopWatch(folderId = folderId, url = draft.url, host = draft.host, title = draft.title, currency = draft.price.currency,
            markCents = draft.markCents, state = ShopWatch.ON, createdAt = now, checkedAt = now, etag = draft.etag, modified = draft.modified))
        dao.insertPrice(ShopPrice(watchId = id, at = now, cents = draft.price.cents, deliveryCents = draft.price.deliveryCents, listCents = draft.price.listCents, currency = draft.price.currency, source = ShopPrice.PAGE))
        ShopCheckRunner.schedule(ctx)
        return id
    }

    suspend fun stop(ctx: Context, watchId: Long) {
        val dao = ShopDesk.dao(ctx)
        dao.setWatchState(watchId, ShopWatch.STOPPED)
        dao.goneAll(watchId)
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
            val updated = ShopCheck.check(store, w, now)
            val prices = store.prices(w.id)
            val last = prices.lastOrNull() ?: continue
            if (updated.fault.isNotEmpty()) continue
            val rows = prices.map { Verdict.Row(ShopText.dateMs(it.at), it.cents, it.deliveryCents) }
            val deals = store.deals(w.id)
            val v = Verdict.of(rows, updated.markCents, last.listCents, deals.map { it.cents })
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
