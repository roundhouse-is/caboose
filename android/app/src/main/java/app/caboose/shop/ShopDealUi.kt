package app.caboose.shop

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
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
    fun close() { ShopDesk.dealOpen.value = null; ShopDesk.watchOpen.value = null }
    DealCard(w, prices, deals, dealId ?: 0L, onClose = ::close)
}

@Composable
private fun DealCard(w: ShopWatch, prices: List<ShopPrice>, deals: List<ShopDeal>, dealId: Long, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val last = prices.lastOrNull()
    val host = w.host.removePrefix("www.").substringBefore('.').replaceFirstChar { it.uppercase() }
    val rows = prices.map { Verdict.Row(ShopText.dateMs(it.at), it.cents, it.deliveryCents) }
    val verdict = last?.let { Verdict.of(rows, w.markCents, it.listCents, deals.map { d -> d.cents }) }
    FullScreenDialog(C.bg, onClose) {
        Column(Modifier.fillMaxSize().background(C.bg).safeDrawingPadding()) {
            ScreenBar(w.title, calm = true, leading = { IconBtn(Ic.Back, "Back", onClick = onClose) })
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                if (last != null) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(ShopText.money(ShopCheck.total(last.cents, last.deliveryCents), last.currency), style = T.bold.copy(fontSize = 30.sp, lineHeight = 36.sp), color = C.text)
                        Text(if (last.deliveryCents >= 0) "with delivery, $host" else "Delivery not stated on the page", style = T.body, color = C.text2)
                    }
                } else {
                    Text("No price yet", style = T.body, color = C.text2)
                }
                if (verdict != null && verdict.verdict.isNotEmpty()) Text(verdict.words, style = T.bold, color = C.text)
                if (verdict != null && verdict.flag.isNotEmpty()) Text(verdict.flag, style = T.body, color = C.amberText)
                if (prices.size >= 2 && last != null) {
                    val chart = remember(prices, host, last.currency) {
                        UiShow.Chart(
                            title = "Price history",
                            alt = "",
                            kind = "line",
                            x = prices.map { ShopText.day(ShopText.dateMs(it.at)) },
                            series = listOf(UiShow.Series(host, prices.map { ShopCheck.total(it.cents, it.deliveryCents) / 100.0 })),
                            unit = last.currency.ifBlank { w.currency },
                            more = 0,
                        )
                    }
                    ChartView(chart, source = "Caboose's daily checks")
                }
                if (w.checkedAt > 0) Text("Checked ${w.host}, ${ShopText.clock(w.checkedAt)}", style = T.small, color = C.text2)
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    PrimaryButton("Open the shop", Modifier.fillMaxWidth()) {
                        val opened = runCatching { ShareFiles.start(ctx, Intent(Intent.ACTION_VIEW, Uri.parse(w.url)), false) }.getOrDefault(false)
                        if (!opened) android.widget.Toast.makeText(ctx, "Could not open the shop.", android.widget.Toast.LENGTH_SHORT).show()
                    }
                    OutlineButton("Bought it", Modifier.fillMaxWidth()) {
                        scope.launch {
                            val id = ShopWatchDraft.buy(ctx, w.id)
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
                        scope.launch { ShopWatchDraft.stop(ctx, w.id); onClose() }
                    }
                }
            }
        }
    }
}
