package app.caboose.shop

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.caboose.ui.*
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import java.time.LocalDate

/** Asks what to watch, over whatever is open. The watch starts at once and the sheet closes. */
@Composable
fun ShopWatchHost() {
    val open by ShopDesk.addWatch.collectAsStateWithLifecycle()
    if (!open) return
    val ctx = LocalContext.current
    OneFieldSheet("What do you want to watch?", "What do you want to watch?", "Orrin T3 headphones, black", "A product, or only a kind of thing. A link works too.", "", "Watch it", { ShopDesk.addWatch.value = false }, { null }, shown = false) { text ->
        ShopDesk.addWatch.value = false
        app.caboose.agent.ContextEngine.scope.launch {
            val id = PriceWatches.start(ctx, text)
            val name = ShopDesk.dao(ctx).priceWatch(id)?.name.orEmpty()
            ShopDesk.ended.value = GiftLooks.Did("Watching ${WatchRules.short(name)}") { PriceWatches.undo(ctx, id) }
        }
    }
}

/**
 * Compact shortcut to Price watches in Your shopping so rows never duplicate Watching -> All watches.
 * Preserves Add a watch, Pause all watches, Undo, and Gift lists intact.
 */
@Composable
internal fun ShopWatchesPart(id: Long, closed: Boolean, page: ShopPage, gifts: List<ShopGift>, snack: SnackbarHostState) {
    val ctx = LocalContext.current; val scope = rememberCoroutineScope(); val dao = remember { ShopDesk.dao(ctx) }
    val states by remember {
        combine(dao.priceWatchesFlow(), dao.allWatchesFlow(), dao.latestPricesFlow(), dao.dealsSinceFlow(LocalDate.now().atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli())) { ws, pages, prices, deals ->
            val by = pages.groupBy { it.groupId }; val latest = prices.associateBy { it.watchId }; val drops = deals.associateBy { it.watchId }
            ws.filter { it.state == ShopWatch.ON }.map { PriceWatches.State(it, by[it.id].orEmpty(), latest, drops) }
        }
    }.collectAsStateWithLifecycle(null)
    val hubOpen by app.caboose.watch.WatchDesk.openHub.collectAsStateWithLifecycle()
    LaunchedEffect(hubOpen) {
        if (!hubOpen) {
            ShopDesk.ended.collect { did ->
                if (did != null && !app.caboose.watch.WatchDesk.openHub.value) {
                    ShopDesk.ended.value = null
                    if (did.fresh) scope.launch { if (snack.offerUndo(ctx, did.said)) did.undo() }
                }
            }
        }
    }
    val live by PriceWatches.live.collectAsStateWithLifecycle()
    val alerts by remember { dao.allAlertsFlow() }.collectAsStateWithLifecycle(emptyList())
    val ofGifts = gifts.filter { it.state == ShopGift.IDEA && GiftLook.of(it.look).own }.map { it.watchId }.toSet()
    val all = states ?: return
    val rows = all.filter { it.watch.id !in ofGifts }
    if (all.isEmpty()) return
    val summaryItems = rows.map { s ->
        val w = s.watch
        val cheaper = s.on.count { it.id in s.drops }
        val hasAlert = s.on.any { p -> alerts.any { it.watchId == p.id && it.state == ShopAlert.ASKED } }
        app.caboose.watch.WatchUiRules.PriceItemInput(
            id = w.id,
            title = w.name,
            state = w.state,
            line = s.row,
            cheaperCount = cheaper,
            hasAlert = hasAlert,
            pausedAll = page.paused,
            createdAt = w.createdAt,
        )
    }
    val summaryLine = app.caboose.watch.WatchUiRules.shopShortcutSummary(summaryItems, page.paused)
    val cheaperTotal = summaryItems.sumOf { it.cheaperCount }
    val alertTotal = summaryItems.count { it.hasAlert }
    val openWatching = { app.caboose.watch.WatchDesk.openHubTo(app.caboose.watch.WatchUiRules.Filter.PRICES) }
    Part("Price watches") {
        if (rows.isEmpty()) {
            Text(summaryLine, style = T.body, color = C.text2, modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp))
        } else {
            Column(
                Modifier.fillMaxWidth().clickable(role = Role.Button, onClickLabel = "Open in Watching", onClick = openWatching)
                    .heightIn(min = 56.dp).padding(horizontal = 14.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically),
            ) {
                Text(summaryLine, style = T.bold, color = C.text)
                if (live.keys.any { k -> rows.any { it.watch.id == k } }) {
                    GiftLampLine("Looking in shops", GiftPage.Lamp.AMBER)
                } else if (cheaperTotal > 0) {
                    GiftLampLine(if (cheaperTotal == 1) "Cheaper today" else "$cheaperTotal cheaper today", GiftPage.Lamp.GREEN)
                } else if (alertTotal > 0) {
                    GiftLampLine("A price alert mail to look at", GiftPage.Lamp.AMBER)
                } else {
                    Text("Managed in Watching with your other watches.", style = T.small, color = C.text2)
                }
            }
        }
        if (!closed) {
            Rule()
            Column(Modifier.padding(horizontal = 14.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (rows.isNotEmpty()) OutlineButton("Open in Watching", Modifier.fillMaxWidth(), onClick = openWatching)
                OutlineButton("Add a watch", Modifier.fillMaxWidth()) { ShopDesk.addWatch.value = true }
                if (all.isNotEmpty()) OutlineButton(if (page.paused) "Watch again" else "Pause all watches", Modifier.fillMaxWidth()) { scope.launch { dao.setPaused(id, !page.paused); if (page.paused) ShopCheckRunner.dueOnOpen(ctx) } }
            }
        }
    }
}
