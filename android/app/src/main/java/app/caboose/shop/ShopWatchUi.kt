package app.caboose.shop

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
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

/** The watches of the person in Your shopping. That of a gift idea stands with the idea. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ShopWatchesPart(id: Long, closed: Boolean, page: ShopPage, gifts: List<ShopGift>, snack: SnackbarHostState) {
    val ctx = LocalContext.current; val scope = rememberCoroutineScope(); val dao = remember { ShopDesk.dao(ctx) }
    val states by remember {
        combine(dao.priceWatchesFlow(), dao.allWatchesFlow(), dao.latestPricesFlow(), dao.dealsSinceFlow(LocalDate.now().atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli())) { ws, pages, prices, deals ->
            val by = pages.groupBy { it.groupId }; val latest = prices.associateBy { it.watchId }; val drops = deals.associateBy { it.watchId }
            ws.filter { it.state == ShopWatch.ON }.map { PriceWatches.State(it, by[it.id].orEmpty(), latest, drops) }
        }
    }.collectAsStateWithLifecycle(null)
    LaunchedEffect(Unit) { ShopDesk.ended.collect { did -> if (did != null) { ShopDesk.ended.value = null; if (did.fresh) scope.launch { if (snack.offerUndo(ctx, did.said)) did.undo() } } } }
    val live by PriceWatches.live.collectAsStateWithLifecycle()
    val alerts by remember { dao.allAlertsFlow() }.collectAsStateWithLifecycle(emptyList())
    val searchOn = rememberSearchOn(); val today = LocalDate.now().toString()
    val ofGifts = gifts.filter { it.state == ShopGift.IDEA && GiftLook.of(it.look).own }.map { it.watchId }.toSet()
    val all = states ?: return
    val rows = all.filter { it.watch.id !in ofGifts }
    if (closed && all.isEmpty()) return
    Part("Watching") {
        if (rows.isEmpty()) Text(if (all.isEmpty()) "Nothing watched yet. Caboose tells you when a price drops." else "Only gift ideas are watched. They stand in your gift lists.", style = T.body, color = C.text2, modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp))
        rows.forEachIndexed { i, s ->
            if (i > 0) Rule()
            val w = s.watch; val looks = live[w.id]
            fun stop() { scope.launch { val back = PriceWatches.stop(ctx, w.id); if (snack.offerUndo(ctx, "Stopped: ${WatchRules.short(w.name)}")) back() } }
            Column(Modifier.fillMaxWidth().combinedClickable(role = Role.Button, onClickLabel = "open", onLongClickLabel = "Stop watching", onLongClick = { stop() }) { ShopDesk.watchOpen.value = w.id }.heightIn(min = 56.dp).padding(horizontal = 14.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically)) {
                Text(w.name, style = T.bold, color = C.text)
                val shows = s.shows(looks != null, searchOn)
                when (shows) {
                    WatchRules.Shows.LOOKING -> GiftLampLine(WatchRules.looking(looks?.read ?: 0, looks?.pages ?: 0), GiftPage.Lamp.AMBER)
                    WatchRules.Shows.ITEMS -> {
                        Text(s.row, style = T.body, color = C.text)
                        val n = s.on.count { it.id in s.drops }; val at = s.on.maxOf { it.checkedAt }
                        val fault = s.on.singleOrNull()?.let(WatchFaults::page).orEmpty()
                        if (n > 0) GiftLampLine(if (n == 1) "Cheaper today" else "$n cheaper today", GiftPage.Lamp.GREEN)
                        else if (fault.isNotEmpty()) Text(fault, style = T.small, color = C.amberText)
                        else if (!page.paused) Text("Checked ${GiftPage.time(at, today)}", style = T.small, color = C.text2)
                    }
                    else -> Text(WatchFaults.row(s, searchOn), style = T.body, color = C.text)
                }
                if (s.on.any { p -> alerts.any { it.watchId == p.id && it.state == ShopAlert.ASKED } }) GiftLampLine("A price alert mail to look at", GiftPage.Lamp.AMBER)
                if (page.paused) Text("Paused", style = T.small, color = C.text2)
            }
        }
        if (!closed) {
            Rule()
            Column(Modifier.padding(horizontal = 14.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlineButton("Add a watch", Modifier.fillMaxWidth()) { ShopDesk.addWatch.value = true }
                if (all.isNotEmpty()) OutlineButton(if (page.paused) "Watch again" else "Pause all watches", Modifier.fillMaxWidth()) { scope.launch { dao.setPaused(id, !page.paused); if (page.paused) ShopCheckRunner.dueOnOpen(ctx) } }
            }
        }
    }
}
