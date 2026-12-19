package app.caboose.shop

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.caboose.agent.UiShow
import app.caboose.share.ShareFiles
import app.caboose.surfaces.Links
import app.caboose.surfaces.Place
import app.caboose.ui.*
import kotlinx.coroutines.launch

@Composable
fun ShopDealHost() {
    val dealId by ShopDesk.dealOpen.collectAsStateWithLifecycle()
    val watchIdIn by ShopDesk.watchOpen.collectAsStateWithLifecycle()
    if (dealId == null && watchIdIn == null) return
    val ctx = LocalContext.current
    val dao = remember { ShopDesk.dao(ctx) }
    var watchId by remember { mutableStateOf<Long?>(watchIdIn) }
    LaunchedEffect(dealId, watchIdIn) {
        val id = watchIdIn ?: dealId?.let { dao.deal(it)?.watchId }
        watchId = id
    }
    val id = watchId ?: return
    val watch by remember(id) { dao.watchFlow(id) }.collectAsStateWithLifecycle(null)
    val prices by remember(id) { dao.pricesFlow(id) }.collectAsStateWithLifecycle(emptyList())
    val deals by remember(id) { dao.dealsFlow(id) }.collectAsStateWithLifecycle(emptyList())
    val w = watch ?: return
    val folderWatches by remember(w.folderId) { dao.allFolderWatchesFlow(w.folderId) }.collectAsStateWithLifecycle(emptyList())
    val groupKey = if (w.groupId > 0) w.groupId else w.id
    val group = remember(folderWatches, groupKey) { folderWatches.filter { (if (it.groupId > 0) it.groupId else it.id) == groupKey }.sortedBy { it.createdAt } }
    val keys = remember(group) { group.map { it.id to it.checkedAt } }
    var shopPrices by remember { mutableStateOf<Map<Long, List<ShopPrice>>>(emptyMap()) }
    LaunchedEffect(keys) {
        shopPrices = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { group.associate { it.id to dao.pricesOnce(it.id) } }
    }
    val alerts by remember { dao.allAlertsFlow() }.collectAsStateWithLifecycle(emptyList())
    var piece by remember(w.orderId) { mutableStateOf<OrderPiece?>(null) }
    LaunchedEffect(w.orderId) { piece = if (w.orderId > 0) ShopPiece.of(ctx, w.orderId) else null }
    fun close() { ShopDesk.dealOpen.value = null; ShopDesk.watchOpen.value = null }
    val shownAlerts = alerts.filter { it.state != ShopAlert.NO && (it.watchId == w.id || it.watchId == groupKey || group.any { g -> g.id == it.watchId }) }
    DealCard(w, group, prices, deals, shownAlerts, dealId ?: 0L, shopPrices, piece, alertSheet = {
        ShopDesk.watchSheet.value = ShopDesk.WatchSheet(w.folderId, null, groupId = groupKey)
    }, onClose = ::close)
}

@Composable
private fun DealCard(w: ShopWatch, group: List<ShopWatch>, prices: List<ShopPrice>, deals: List<ShopDeal>, alerts: List<ShopAlert>, dealId: Long, shopPrices: Map<Long, List<ShopPrice>>, piece: OrderPiece?, alertSheet: () -> Unit, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val best = remember(group, shopPrices) {
        group.minByOrNull { g -> shopPrices[g.id]?.lastOrNull()?.let { ShopCheck.total(it.cents, it.deliveryCents) } ?: Long.MAX_VALUE } ?: w
    }
    val bestPrices = shopPrices[best.id] ?: prices
    val last = bestPrices.lastOrNull() ?: prices.lastOrNull()
    val host = best.host.removePrefix("www.").substringBefore('.').replaceFirstChar { it.uppercase() }
    val rows = bestPrices.map { Verdict.Row(ShopText.dateMs(it.at), it.cents, it.deliveryCents, it.source) }
    val verdict = last?.let { Verdict.of(rows, best.markCents, it.listCents, deals.map { d -> d.cents }, it.stated30Cents, best.pieces, best.unit,
        orderTotalCents = piece?.totalCents ?: -1, orderPieces = piece?.qty ?: 1, orderDay = piece?.day.orEmpty()) }
    val modelOnly = bestPrices.isNotEmpty() && bestPrices.all { it.source == ShopPrice.MODEL }
    val alertMail = alerts.filter { it.state == ShopAlert.YES }.maxByOrNull { it.at }
    val alertPrice = alertMail?.let { a -> bestPrices.lastOrNull { it.source == ShopPrice.MAIL && it.at == a.at } }
    FullScreenDialog(C.bg, onClose) {
        Column(Modifier.fillMaxSize().background(C.bg).safeDrawingPadding()) {
            ScreenBar(best.title, calm = true, leading = { IconBtn(Ic.Back, "Back", onClick = onClose) })
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                if (last != null) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(ShopText.money(ShopCheck.total(last.cents, last.deliveryCents), last.currency), style = T.bold.copy(fontSize = 30.sp, lineHeight = 36.sp), color = C.text)
                        val sub = when {
                            alertPrice != null && alertMail != null -> "from the alert mail, ${ShopText.clock(alertMail.at)}"
                            last.deliveryCents >= 0 -> "with delivery, $host"
                            else -> "Delivery not stated on the page"
                        }
                        Text(sub, style = T.body, color = C.text2)
                    }
                } else {
                    Text("No price yet", style = T.body, color = C.text2)
                }
                if (verdict != null && verdict.verdict.isNotEmpty()) Text(verdict.words, style = T.bold, color = C.text)
                if (verdict != null && verdict.flag.isNotEmpty()) Text(verdict.flag, style = T.body, color = C.amberText)
                if (modelOnly) Text("Price read from the page's words", style = T.small, color = C.text2)
                if (last?.source == ShopPrice.MAIL && alertMail != null) Text("Found in a price alert mail from ${alertMail.sender.substringAfter('@')} at ${ShopText.clock(alertMail.at)}. Caboose has not seen it on the shop's page yet.", style = T.small, color = C.text2)
                alerts.filter { it.state == ShopAlert.ASKED && it.watchId == best.id }.forEach { alert ->
                    Panel(border = C.amber, fill = C.amberBg) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Is this price alert from ${alert.sender.substringAfter('@')} about your watch?", style = T.bold, color = C.text)
                            Text("\"${alert.title}\"", style = T.small, color = C.text2)
                            if (bigText()) Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlineButton("No", Modifier.fillMaxWidth()) { scope.launch { ShopAlerts.answer(ctx, alert.id, false) } }
                                PrimaryButton("Yes", Modifier.fillMaxWidth()) { scope.launch { ShopAlerts.answer(ctx, alert.id, true) } }
                            } else ButtonPair {
                                OutlineButton("No") { scope.launch { ShopAlerts.answer(ctx, alert.id, false) } }
                                PrimaryButton("Yes") { scope.launch { ShopAlerts.answer(ctx, alert.id, true) } }
                            }
                        }
                    }
                }
                if (bestPrices.size >= 2 && last != null) {
                    val chart = remember(bestPrices, host, last.currency) {
                        UiShow.Chart(
                            title = "Price history",
                            alt = "",
                            kind = "line",
                            x = bestPrices.map { ShopText.day(ShopText.dateMs(it.at)) },
                            series = listOf(UiShow.Series(host, bestPrices.map { ShopCheck.total(it.cents, it.deliveryCents) / 100.0 })),
                            unit = last.currency.ifBlank { best.currency },
                            more = 0,
                            ref = last.stated30Cents.takeIf { it >= 0 }?.let { it / 100.0 },
                        )
                    }
                    ChartView(chart, source = "Caboose's daily checks")
                }
                if (last != null && last.stated30Cents >= 0) Text("The shop's own lowest price of the last 30 days was ${ShopText.money(last.stated30Cents, last.currency)}", style = T.small, color = C.text2)
                if (group.size > 1 || best.orderId > 0) {
                    Column(verticalArrangement = Arrangement.spacedBy(0.dp)) {
                        group.forEach { g ->
                            val p = shopPrices[g.id]?.lastOrNull()
                            val gh = g.host.removePrefix("www.").substringBefore('.').replaceFirstChar { it.uppercase() }
                            Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(gh, style = T.bold, color = C.text)
                                    val line = when {
                                        p == null -> "No price yet"
                                        p.source == ShopPrice.MAIL -> "${ShopText.money(ShopCheck.total(p.cents, p.deliveryCents), p.currency)}, from the alert mail, ${ShopText.clock(p.at)}"
                                        p.source == ShopPrice.SAME -> "${ShopText.money(ShopCheck.total(p.cents, p.deliveryCents), p.currency)}, unchanged, ${ShopText.clock(g.checkedAt)}"
                                        else -> "${ShopText.money(ShopCheck.total(p.cents, p.deliveryCents), p.currency)}, checked ${ShopText.clock(g.checkedAt)}"
                                    }
                                    Text(line, style = T.small, color = C.text2)
                                }
                            }
                        }
                    }
                    TextAction("Add a shop", C.text) { alertSheet() }
                } else if (best.checkedAt > 0) Text("Checked ${best.host}, ${ShopText.clock(best.checkedAt)}", style = T.small, color = C.text2)
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    PrimaryButton("Open the shop", Modifier.fillMaxWidth()) {
                        val opened = runCatching { ShareFiles.start(ctx, Intent(Intent.ACTION_VIEW, Uri.parse(best.url)), false) }.getOrDefault(false)
                        if (!opened) android.widget.Toast.makeText(ctx, "Could not open the shop.", android.widget.Toast.LENGTH_SHORT).show()
                    }
                    OutlineButton("Bought it", Modifier.fillMaxWidth()) {
                        scope.launch {
                            val id = ShopWatchDraft.buy(ctx, best.id)
                            if (id != null) Links.wanted.value = Place.Folder(id)
                            onClose()
                        }
                    }
                    OutlineButton("Keep watching", Modifier.fillMaxWidth()) {
                        scope.launch {
                            if (dealId > 0) ShopDesk.dao(ctx).setDealLooked(dealId, System.currentTimeMillis())
                            onClose()
                        }
                    }
                    OutlineButton("Stop watching", Modifier.fillMaxWidth()) {
                        scope.launch { ShopWatchDraft.stop(ctx, best.id); onClose() }
                    }
                }
            }
        }
    }
}
