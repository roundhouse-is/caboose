package app.caboose.shop

import app.caboose.folders.FolderPapers

import android.content.Context
import app.caboose.data.AppDb
import app.caboose.data.ModelJob
import app.caboose.data.Prefs
import app.caboose.folders.Folder
import app.caboose.folders.FolderDesk
import app.caboose.folders.FolderMail
import app.caboose.net.Decide
import app.caboose.net.Scored
import kotlinx.serialization.json.*

/** What an order of one item paid, for the price per piece verdict. */
data class OrderPiece(val totalCents: Long, val qty: Int, val day: String)

object ShopPiece {
    suspend fun of(ctx: Context, orderId: Long): OrderPiece? {
        if (orderId <= 0) return null
        val dao = FolderDesk.dao(ctx)
        val folder = dao.one(orderId) ?: return null
        val entries = FolderPapers.counted(dao.mailsOnce(orderId), dao.entriesOnce(orderId)).filter { !it.gone }
        val item = entries.filter { it.kind == "item" }.minByOrNull { it.id } ?: return null
        val total = ShopText.cents(item.value) ?: return null
        val qty = item.label.toIntOrNull()?.takeIf { it > 0 } ?: 1
        val ordered = entries.filter { it.kind == "stage" && it.value == "ordered" }.minByOrNull { it.at }
        val day = ShopText.dateMs(ordered?.at ?: folder.createdAt)
        return OrderPiece(total, qty, day)
    }
}

/** Price alert mails: read with a fixed request, matched by link, by a remembered sender and title, or by the decision model. */
object ShopAlerts {
    private fun key(m: FolderMail) = if (m.messageId.isNotBlank()) "id:${m.messageId}" else "u:${m.account}:${m.uid}:${m.at}"

    suspend fun read(work: app.caboose.folders.FolderWork, mail: FolderMail): AlertRead.Result? {
        val model = runCatching { work.model() }.getOrNull() ?: return null
        val input = AlertRead.input(mail.text.take(24_000))
        val raw = runCatching { model.ask(AlertRead.ASK, input) ?: model.ask(AlertRead.ASK, input) }.getOrNull() ?: return null
        val obj = runCatching {
            val from = raw.indexOf('{'); val to = raw.lastIndexOf('}')
            if (from < 0 || to < from) null else Json.parseToJsonElement(raw.substring(from, to + 1)).jsonObject
        }.getOrNull() ?: return null
        return AlertRead.accept(mail.text, obj)
    }

    private suspend fun scores(ctx: Context, mail: FolderMail, read: AlertRead.Result, watches: List<ShopWatch>): Pair<String, Double> {
        if (watches.isEmpty()) return "" to 0.0
        val settings = Prefs.get(ctx).value
        val questions = buildJsonObject {
            watches.forEach { w ->
                put("w${w.id}", Decide.noul("Is this price alert mail about the watched product \"${w.title.take(160)}\"? Answer yes only when the alert names the same product, even in other words or another pack size."))
            }
        }
        val state = buildJsonObject {
            put("subject", mail.subject.take(300)); put("sender", mail.sender.take(120))
            put("alert_product", read.product); put("alert_shop", read.shop); put("alert_price", if (read.cents >= 0) read.cents else -1)
            put("mail", mail.text.take(2_000))
        }
        val got = runCatching { Decide.of(settings).scores(questions, state, 3_000, "background") }.getOrNull()
        if (got is Scored.Of) {
            val scored = watches.map { w -> w.id to (got.p("w${w.id}") ?: 0.0) }
            val best = scored.maxByOrNull { it.second } ?: return "" to 0.0
            return best.first.toString() to best.second
        }
        val eq = watches.filter { ShopNameSearch.sameName(it.title, read.product.ifBlank { mail.subject }) }.maxByOrNull { it.createdAt }
        return if (eq != null) eq.id.toString() to 1.0 else "" to 0.0
    }

    suspend fun look(ctx: Context, mail: FolderMail, now: Long) {
        val app = ctx.applicationContext
        val work = FolderDesk.work(app)
        val read = read(work, mail) ?: return
        if (read.cents < 0) return
        val dao = ShopDesk.dao(app)
        val shopping = dao.shoppingOnce() ?: return
        if (shopping.state != Folder.KEPT) return
        val keptIds = FolderDesk.dao(app).allOnce().filter { it.state == Folder.KEPT }.map { it.id }.toSet()
        val watches = dao.allWatchesOnce().filter { it.state == ShopWatch.ON && it.folderId in keptIds }
        if (watches.isEmpty()) return
        val remembered = dao.allAlertsOnce().filter { it.state == ShopAlert.YES || it.state == ShopAlert.NO }.map { AlertMatch.Remembered(it.sender, it.title, it.state, it.watchId.toString()) }
        val byLinkOrMemory = AlertMatch.of(read, mail.sender, mail.subject, watches.map { AlertMatch.Watch(it.id.toString(), it.title, it.url) }, remembered)
        val (modelId, modelScore) = if (byLinkOrMemory.state != "none" || byLinkOrMemory.reason == "no") "" to 0.0 else scores(app, mail, read, watches)
        val res = AlertMatch.of(read, mail.sender, mail.subject, watches.map { AlertMatch.Watch(it.id.toString(), it.title, it.url) }, remembered, modelId, modelScore)
        when (res.state) {
            "joined" -> {
                val watch = watches.firstOrNull { it.id.toString() == res.watchId } ?: return
                if (res.reason == "remembered" || res.reason == "link") addMailPrice(app, watch, read, key(mail), mail.at, now)
            }
            "asked" -> {
                val watchId = res.watchId.toLongOrNull()?.takeIf { id -> watches.any { it.id == id } } ?: return
                if (dao.allAlertsOnce().any { it.mailKey == key(mail) && it.title == mail.subject }) return
                dao.insertAlert(ShopAlert(watchId = watchId, mailKey = key(mail), sender = mail.sender, title = mail.subject, currency = read.currency, state = ShopAlert.ASKED, cents = read.cents, at = mail.at))
            }
        }
    }

    suspend fun addMailPrice(ctx: Context, watch: ShopWatch, read: AlertRead.Result, ref: String, at: Long, now: Long) {
        val dao = ShopDesk.dao(ctx)
        if (dao.pricesOnce(watch.id).any { it.ref == ref && ref.isNotEmpty() }) return
        dao.insertPrice(ShopPrice(watchId = watch.id, at = at, cents = read.cents, deliveryCents = -1, listCents = -1, currency = read.currency, source = ShopPrice.MAIL, ref = ref))
        judge(ctx, watch, now)
    }

    suspend fun judge(ctx: Context, watch: ShopWatch, now: Long) {
        val dao = ShopDesk.dao(ctx)
        val prices = dao.pricesOnce(watch.id)
        val last = prices.lastOrNull() ?: return
        val total = ShopCheck.total(last.cents, last.deliveryCents)
        dao.goneBelow(watch.id, total)
        val rows = prices.map { Verdict.Row(ShopText.dateMs(it.at), it.cents, it.deliveryCents, it.source) }
        val deals = dao.dealsOnce(watch.id)
        val piece = ShopPiece.of(ctx, watch.orderId)
        val v = Verdict.of(rows, watch.markCents, last.listCents, deals.map { it.cents }, last.stated30Cents, watch.pieces, watch.unit,
            piece?.totalCents ?: -1, piece?.qty ?: 1, piece?.day.orEmpty())
        if (v.deal) dao.insertDeal(ShopDeal(watchId = watch.id, priceId = last.id, cents = total, at = now, verdict = v.verdict))
        shopDealNotice(ctx)
    }

    private suspend fun shopDealNotice(ctx: Context) {
        runCatching { ShopCheckRunner.sendNotice(ctx) }
    }

    suspend fun answer(ctx: Context, alertId: Long, yes: Boolean) {
        val app = ctx.applicationContext
        val dao = ShopDesk.dao(app)
        val alert = dao.alert(alertId) ?: return
        if (!yes) { dao.setAlertState(alert.id, ShopAlert.NO); return }
        val watch = dao.watch(alert.watchId) ?: return
        dao.setAlert(alert.id, alert.watchId, ShopAlert.YES)
        if (dao.pricesOnce(watch.id).none { it.ref == alert.mailKey && alert.mailKey.isNotEmpty() }) {
            dao.insertPrice(ShopPrice(watchId = watch.id, at = alert.at, cents = alert.cents, deliveryCents = -1, listCents = -1, currency = alert.currency, source = ShopPrice.MAIL, ref = alert.mailKey))
        }
        judge(app, watch, System.currentTimeMillis())
    }
}
