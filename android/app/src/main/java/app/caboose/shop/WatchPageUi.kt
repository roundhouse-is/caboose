package app.caboose.shop

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.caboose.agent.UiShow
import app.caboose.browser.Browser
import app.caboose.browser.Errand
import app.caboose.cards.FactCard
import app.caboose.cards.FactCards
import app.caboose.data.Prefs
import app.caboose.share.ShareFiles
import app.caboose.surfaces.Links
import app.caboose.surfaces.Place
import app.caboose.ui.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate

/** Everything the page of a watch shows. [record] has the prices of each page, the oldest first. */
internal class WatchView(val state: PriceWatches.State, val record: Map<Long, List<ShopPrice>>)

/** The watch [id] as it stands, or null while it is read or when it is gone. */
@Composable
internal fun rememberWatch(id: Long): State<WatchView?> {
    val ctx = LocalContext.current
    return remember(id) {
        val dao = ShopDesk.dao(ctx)
        combine(dao.priceWatchFlow(id), dao.pagesOfFlow(id), dao.pricesOfFlow(id), dao.dealsOfFlow(id)) { w, pages, prices, deals ->
            val today = LocalDate.now().toString()
            w?.let {
                val record = prices.groupBy { it.watchId }
                WatchView(PriceWatches.State(it, pages, record.mapValues { r -> r.value.last() }, deals.filter { d -> !d.gone && ShopText.dateMs(d.at) == today }.associateBy { d -> d.watchId }), record)
            }
        }
    }.collectAsStateWithLifecycle(null)
}

@Composable
internal fun rememberSearchOn(): Boolean {
    val ctx = LocalContext.current
    val settings by Prefs.get(ctx).flow.collectAsStateWithLifecycle()
    return remember(settings) { ShopTool.searchOn(ctx) }
}

private fun openShop(ctx: Context, url: String) { if (GiftPage.web(url)) ShareFiles.startOrSay(ctx, Intent(Intent.ACTION_VIEW, Uri.parse(url)), false) }

/** The page of a watch, over whatever is open. That of a gift idea is the page of the idea. */
@Composable
fun WatchPageHost() {
    val deal by ShopDesk.dealOpen.collectAsStateWithLifecycle()
    val open by ShopDesk.watchOpen.collectAsStateWithLifecycle()
    val ctx = LocalContext.current
    LaunchedEffect(deal, open) {
        val dao = ShopDesk.dao(ctx)
        val id = open ?: deal?.let { d -> dao.deal(d)?.let { dao.watch(it.watchId)?.groupId } } ?: return@LaunchedEffect
        ShopDesk.dealOpen.value = null
        val gift = dao.allGiftsOnce().firstOrNull { it.watchId == id && it.state == ShopGift.IDEA && GiftLook.of(it.look).own }
        PriceWatches.looked(ctx, id)
        if (gift != null) { ShopDesk.watchOpen.value = null; GiftDesk.giftOpen.value = gift.id } else ShopDesk.watchOpen.value = id
    }
    open?.let { id -> if (deal == null) key(id) { WatchScreen(id) { ShopDesk.watchOpen.value = null } } }
}

@Composable
private fun WatchScreen(id: Long, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val view by rememberWatch(id)
    val snack = remember { SnackbarHostState() }
    val v = view ?: return
    LaunchedEffect(id) {
        if (ShopDesk.begun.value != id) return@LaunchedEffect
        ShopDesk.begun.value = null
        if (snack.offerUndo(ctx, "Watching ${WatchRules.short(v.state.watch.name)}")) { PriceWatches.undo(ctx, id); onClose() }
    }
    FullScreenDialog(C.bg, onClose) {
        Box(Modifier.fillMaxSize().background(C.bg).safeDrawingPadding()) {
            Column(Modifier.fillMaxSize()) {
                ScreenBar(v.state.watch.name, calm = true, leading = { IconBtn(Ic.Back, "Back", onClick = onClose) })
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    WatchBody(v, snack, onLeave = onClose, onBought = { page ->
                        scope.launch { ShopWatchDraft.buy(ctx, page.id)?.let { Links.wanted.value = Place.Folder(it) }; onClose() }
                    }, onStop = { scope.launch { ShopDesk.ended.value = GiftLooks.Did("Stopped: ${WatchRules.short(v.state.watch.name)}", PriceWatches.stop(ctx, id)); onClose() } })
                    Spacer(Modifier.height(if (snack.currentSnackbarData != null) 72.dp else 8.dp))
                }
            }
            PassingMessage(snack, Modifier.align(Alignment.BottomCenter).fillMaxWidth())
        }
    }
}

/** What stands on the page of a watch, also on that of a gift idea, which has its own way to say that it is bought and gives no [onBought]. */
@Composable
internal fun WatchBody(v: WatchView, snack: SnackbarHostState, onLeave: () -> Unit, onBought: ((ShopWatch) -> Unit)?, onStop: () -> Unit, onIdeas: (() -> Unit)? = null) {
    val ctx = LocalContext.current; val scope = rememberCoroutineScope()
    val s = v.state; val w = s.watch
    val live = PriceWatches.live.collectAsStateWithLifecycle().value[w.id]
    val searchOn = rememberSearchOn()
    var adding by rememberSaveable { mutableStateOf(false) }
    val shows = s.shows(live != null, searchOn)
    // What waited for the web search goes on as soon as it is on.
    LaunchedEffect(w.id, w.fault, searchOn, shows) { if (live == null && shows == WatchRules.Shows.LOOKING) withContext(Dispatchers.IO) { PriceWatches.resume(ctx) } }
    val stop = @Composable { OutlineButton("Stop watching", Modifier.fillMaxWidth(), onClick = onStop) }
    Alerts(s)
    if (live != null || shows == WatchRules.Shows.LOOKING) {
        GiftLampLine(WatchRules.looking(live?.read ?: 0, live?.pages ?: 0), GiftPage.Lamp.AMBER)
        if (shows == WatchRules.Shows.LOOKING) { Text("You can leave this page. The prices will be here.", style = T.small, color = C.text2); stop() }
    }
    when (shows) {
        WatchRules.Shows.LOOKING -> Unit
        WatchRules.Shows.ITEMS -> {
            Items(v, onBought) { page -> scope.launch { val back = PriceWatches.takeOut(ctx, page); if (snack.offerUndo(ctx, "Taken out: ${WatchRules.short(if (w.kind == WatchRules.ONE) ShopText.shopName(page.host) else page.title)}")) back() } }
            Pieces(s)
            TellMe(s, snack, scope)
            Foot(if (w.more) "Looks for more once a week" else "Watches only what is here", "Add one") { adding = true }
            if (!w.more) OutlineButton("Find other shops", Modifier.fillMaxWidth(), enabled = live == null) { scope.launch { PriceWatches.findOthers(ctx, w.id) } }
            stop()
        }
        WatchRules.Shows.DOUBT -> {
            PageTitle("Do any of these fit?")
            Text("Caboose is not sure, so it watches none of them yet.", style = T.body, color = C.text)
            Doubts(s, snack)
            Foot(if (w.nextDay > LocalDate.now().plusDays(1).toString()) "Looks again ${ShopText.day(w.nextDay)}" else "Looks again tomorrow") { PriceWatches.look(ctx, w.id) }
            stop()
        }
        WatchRules.Shows.NONE -> {
            var words by rememberSaveable(w.lookedAt) { mutableStateOf(w.words) }
            PageTitle("No shop with a price yet")
            val soon = w.empty <= 1
            Text((if (w.read == 1) "Caboose read 1 shop page. " else if (w.read > 1) "Caboose read ${w.read} shop pages. " else "") +
                "Your watch stays: it looks again ${if (soon) "tomorrow, then once a week" else "once a week"}. Other words may help.", style = T.body, color = C.text)
            Text("Words for the search", style = T.bold, color = C.text)
            Field(words, "glass teapot with a warmer", label = "Words for the search") { words = it }
            PrimaryButton("Look again", Modifier.fillMaxWidth(), enabled = words.isNotBlank()) { PriceWatches.look(ctx, w.id, words) }
            stop()
        }
        WatchRules.Shows.SILENT -> {
            PageTitle("The web search does not answer")
            Text("Nothing was looked up yet. Your watch stays, and Caboose tries again by itself.", style = T.body, color = C.text)
            PrimaryButton("Try now", Modifier.fillMaxWidth()) { PriceWatches.look(ctx, w.id) }
            stop()
        }
        WatchRules.Shows.OFF -> {
            PageTitle("Web search is off")
            Text("Caboose needs it to find the shops. Your watch stays and starts as soon as web search is on.", style = T.body, color = C.text)
            PrimaryButton("Turn on web search", Modifier.fillMaxWidth()) { onLeave(); Links.wanted.value = Place.Connections("search") }
            stop()
        }
        WatchRules.Shows.BROAD -> {
            PageTitle("Many things would fit")
            Text("Caboose did not look in shops yet. More exact words make prices that can be compared.", style = T.body, color = C.text)
            if (onIdeas != null) PrimaryButton("Get gift ideas", Modifier.fillMaxWidth(), onClick = onIdeas)
            else {
                var words by rememberSaveable(w.id) { mutableStateOf(w.words) }
                Text("Words for the search", style = T.bold, color = C.text)
                Field(words, "glass teapot with a warmer", label = "Words for the search") { words = it }
                PrimaryButton("Look in shops", Modifier.fillMaxWidth(), enabled = words.isNotBlank() && words.trim() != w.words) { PriceWatches.look(ctx, w.id, words) }
            }
            OutlineButton("Watch anyway", Modifier.fillMaxWidth()) { PriceWatches.look(ctx, w.id, anyway = true) }
            stop()
        }
        WatchRules.Shows.LINK -> LinkFault(w, stop)
    }
    if (adding) AddOneSheet(s, snack) { adding = false }
}

/** A price alert mail that may be about the watch: the person says. */
@Composable
private fun Alerts(s: PriceWatches.State) {
    val ctx = LocalContext.current; val scope = rememberCoroutineScope()
    val alerts by remember { ShopDesk.dao(ctx).allAlertsFlow() }.collectAsStateWithLifecycle(emptyList())
    val ids = s.on.map { it.id }.toSet()
    alerts.filter { it.state == ShopAlert.ASKED && it.watchId in ids }.forEach { alert ->
        Panel(border = C.amber, fill = C.amberBg) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Is this price alert from ${ShopText.senderName(alert.sender)} about your watch?", style = T.bold, color = C.text)
                Text("\"${alert.title}\"", style = T.small, color = C.text2)
                ButtonPair {
                    OutlineButton("No") { scope.launch { ShopAlerts.answer(ctx, alert.id, false) } }
                    PrimaryButton("Yes") { scope.launch { ShopAlerts.answer(ctx, alert.id, true) } }
                }
            }
        }
    }
}

/** The cheapest as a card and the others as rows. What got cheaper today stands first. */
@Composable
private fun Items(v: WatchView, onBought: ((ShopWatch) -> Unit)?, onOut: (ShopWatch) -> Unit) {
    val s = v.state; val w = s.watch; val today = LocalDate.now().toString()
    val cheaper = remember(s) {
        val all = s.on.filter { it.id in s.drops }
        val big = WatchRules.biggest(all) { p -> WatchRules.Told("", "", s.latest[p.id]?.cents ?: 0, s.drops.getValue(p.id).lowCents) }
        listOfNotNull(big) + all.filter { it.id != big?.id }
    }
    val rest = s.on - cheaper.toSet(); val first = cheaper.firstOrNull() ?: rest.first()
    val again = v.record.values.any { it.size > 1 }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        when {
            cheaper.isNotEmpty() -> PartHead("Cheaper today", if (s.on.size == 1) "" else "${cheaper.size} of ${WatchRules.many(w.kind, s.on.size)}")
            again -> PartHead(WatchRules.head(w.kind, s.on.size), checked(s.on.maxOf { it.checkedAt }, today))
            else -> PartHead("Watching ${WatchRules.many(w.kind, s.on.size)}", if (s.on.size > 1) "Cheapest first" else "")
        }
        Big(v, first, today, onBought, onOut)
        if (cheaper.size > 1) Panel { cheaper.drop(1).forEachIndexed { i, p -> if (i > 0) Rule(); PageRow(s, p, today, onOut) } }
    }
    Chart(v, first)
    val others = if (cheaper.isEmpty()) rest - first else rest
    if (others.isNotEmpty()) {
        var all by rememberSaveable(w.id) { mutableStateOf(false) }
        val shown = if (all || others.size <= FEW + 1) others else others.take(if (cheaper.isEmpty()) FEW else 1)
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (cheaper.isNotEmpty()) PartHead(if (others.size == 1) "The other one" else "The other ${others.size}") else if (again) PartHead(WatchRules.rest(w.kind))
            Panel {
                shown.forEachIndexed { i, p -> if (i > 0) Rule(); PageRow(s, p, today, onOut) }
                if (shown.size < others.size) { Rule(); Box(Modifier.padding(horizontal = 6.dp)) { TextAction("Show ${others.size - shown.size} more", C.text) { all = true } } }
            }
        }
    }
    if (s.on.all { it.fault == ShopWatch.ROBOTS || Closed.isClosed(it.host) }) Text(WatchFaults.ONLY_OPEN, style = T.small, color = C.text2)
}
private const val FEW = 5

private fun checked(at: Long, today: String) = "Checked " + if (ShopText.dateMs(at) == today) ShopText.clock(at) else ShopText.day(ShopText.dateMs(at))
private fun delivery(p: ShopPrice) = when { p.deliveryCents == 0L -> "Free delivery"; p.deliveryCents > 0 -> "Delivery ${ShopText.money(p.deliveryCents, p.currency)}"; else -> "Delivery not stated" }

/** What is worth to know beside a price, with its lamp: a drop, a new find, a fault, or that nothing changed since the start. */
@Composable
private fun Beside(s: PriceWatches.State, p: ShopWatch, record: List<ShopPrice>, today: String) {
    val last = s.latest[p.id]; val drop = s.drops[p.id]
    if (drop != null) {
        val piece = if (drop.verdict == ShopDeal.PIECE) "Cheaper per ${p.unit.ifBlank { "piece" }} than last time" else ""
        val line = piece.ifEmpty { if (last != null && drop.lowCents > last.cents) "Its lowest until now was ${ShopText.money(drop.lowCents, p.currency)}" else "At your price" }
        GiftLampLine(line, GiftPage.Lamp.GREEN)
    }
    if (p.note.isNotEmpty()) Text(p.note, style = T.small, color = C.amberText)
    if (last?.sold == true) Text("Sold out", style = T.small, color = C.amberText)
    if (last?.source == ShopPrice.MAIL) Text("From a price alert mail, ${ShopText.day(ShopText.dateMs(last.at))}", style = T.small, color = C.text2)
    val fault = WatchFaults.page(p)
    if (fault.isNotEmpty()) Text(fault, style = T.small, color = if (p.fault == ShopWatch.SERVER) C.text2 else C.amberText)
    else if (p.foundAt > System.currentTimeMillis() - 7 * 86_400_000L) GiftLampLine("New since ${ShopText.day(ShopText.dateMs(p.foundAt))}", GiftPage.Lamp.AMBER)
    val start = record.firstOrNull()
    if (drop == null && fault.isEmpty() && start != null && last != null && ShopText.dateMs(start.at) != today && start.id != last.id && record.all { it.cents == last.cents && it.deliveryCents == last.deliveryCents })
        Text("As when the watch began, ${ShopText.day(ShopText.dateMs(start.at))}", style = T.small, color = C.text2)
}

@Composable
private fun Big(v: WatchView, p: ShopWatch, today: String, onBought: ((ShopWatch) -> Unit)?, onOut: (ShopWatch) -> Unit) {
    val ctx = LocalContext.current; val s = v.state; val last = s.latest[p.id]; val shop = ShopText.shopName(p.host); val one = s.watch.kind == WatchRules.ONE
    val record = v.record[p.id].orEmpty()
    Column(Modifier.testTag("watch-cheapest").fillMaxWidth().clip(CardShape).background(C.surface).border(3.dp, C.text, CardShape).padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f).padding(top = 6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(if (one) shop else p.title, style = T.bold.copy(fontSize = 18.sp, lineHeight = 24.sp), color = C.text, modifier = Modifier.semantics { heading() })
                s.own(p).let { if (it.isNotEmpty()) Text(it, style = T.body, color = C.text) }
            }
            Out(if (one) shop else p.title) { onOut(p) }
        }
        if (last != null) {
            // The sum is big and its currency small.
            val price = PriceWatches.money(last); val sum = price.takeWhile { !it.isWhitespace() }
            Text(buildAnnotatedString { append(sum); withStyle(SpanStyle(fontSize = 18.sp)) { append(price.drop(sum.length)) } }, style = T.bold.copy(fontSize = 34.sp, lineHeight = 40.sp), color = C.text)
            Text(if (one) delivery(last) else "$shop, ${delivery(last).replaceFirstChar { it.lowercase() }}", style = T.body, color = C.text)
        } else Text("No price yet", style = T.body, color = C.text2)
        Beside(s, p, record, today)
        val order by produceState<OrderPiece?>(null, s.watch.orderId) { value = ShopPiece.of(ctx, s.watch.orderId) }
        if (last != null) {
            val beside = remember(record, p, order) { Verdict.of(record.filter { it.currency == last.currency }.map { Verdict.Row(ShopText.dateMs(it.at), it.cents, it.deliveryCents) }, last.listCents, last.stated30Cents, if (p.piecesKnown) p.pieces else 0, p.unit, order?.totalCents ?: -1, order?.qty ?: 1, order?.day.orEmpty()) }
            if (beside.piece.isNotEmpty()) Text(beside.piece, style = T.body, color = C.text)
            if (beside.flag.isNotEmpty()) Text(beside.flag, style = T.small, color = C.amberText)
            if (last.stated30Cents >= 0 && !beside.void) Text("The shop's own lowest price of the last 30 days was ${ShopText.money(last.stated30Cents, last.currency)}", style = T.small, color = C.text2)
        }
        if (onBought != null) ButtonPair { OutlineButton("Bought it") { onBought(p) }; PrimaryButton("Open the shop") { openShop(ctx, p.url) } }
        else PrimaryButton("Open the shop", Modifier.fillMaxWidth()) { openShop(ctx, p.url) }
    }
}

@Composable
private fun Out(name: String, onOut: () -> Unit) = IconBtn(Ic.Close, "Take out $name", C.text2, onOut)

@Composable
private fun PageRow(s: PriceWatches.State, p: ShopWatch, today: String, onOut: (ShopWatch) -> Unit) {
    val ctx = LocalContext.current; val last = s.latest[p.id]; val shop = ShopText.shopName(p.host); val one = s.watch.kind == WatchRules.ONE
    Row(Modifier.fillMaxWidth().clickable(onClickLabel = "open the shop", role = Role.Button) { openShop(ctx, p.url) }.padding(start = 14.dp, top = 10.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(if (one) shop else p.title, style = T.body, color = C.text)
            s.own(p).let { if (it.isNotEmpty()) Text(it, style = T.small, color = C.text2) }
            Text(if (last == null) "No price yet" else if (one) PriceWatches.money(last) else "${PriceWatches.money(last)} at $shop", style = T.bold, color = C.text)
            if (last != null && s.drops[p.id] == null) Text(delivery(last), style = T.small, color = C.text2)
            Beside(s, p, emptyList(), today)
        }
        Out(if (one) shop else p.title) { onOut(p) }
    }
}

@Composable
private fun Chart(v: WatchView, p: ShopWatch) {
    val rows = v.record[p.id].orEmpty().takeIf { it.size > 1 } ?: return
    val shop = ShopText.shopName(p.host)
    val chart = remember(rows, shop) {
        UiShow.Chart(title = "Price at $shop", alt = "", kind = "line", x = rows.map { ShopText.day(ShopText.dateMs(it.at)) }, series = listOf(UiShow.Series(shop, rows.map { it.cents / 100.0 })),
            unit = rows.last().currency, more = 0, ref = rows.last().stated30Cents.takeIf { it >= 0 }?.let { it / 100.0 })
    }
    ChartView(chart, source = "Caboose's daily checks")
}

/** Something bought before is compared by the piece. When a page does not say how many are in a pack, the person can. */
@Composable
private fun Pieces(s: PriceWatches.State) {
    val p = s.best?.takeIf { s.watch.orderId > 0 && (!it.piecesKnown || it.pieces == 1) } ?: return
    val ctx = LocalContext.current; val scope = rememberCoroutineScope()
    var open by rememberSaveable { mutableStateOf(false) }
    Part("Pieces in one pack") { Setting(if (p.piecesKnown) "${p.pieces}" else "The shop's page does not say", "To compare with what you paid last time", if (p.piecesKnown) "Change" else "Set it") { open = true } }
    if (open) OneFieldSheet("Pieces in one pack", "Pieces in one pack", "6", "Caboose tells you when a piece costs less than last time.", if (p.piecesKnown) "${p.pieces}" else "", "Set it", { open = false },
        { if ((it.trim().toIntOrNull() ?: 0) > 0) null else "Write a number, like 6." }) { n -> open = false; scope.launch { ShopDesk.dao(ctx).setPieces(p.id, n.trim().toInt()) } }
}

@Composable
private fun Setting(title: String, line: String, word: String, onClick: () -> Unit) {
    val words = @Composable { m: Modifier -> Column(m, verticalArrangement = Arrangement.spacedBy(2.dp)) { Text(title, style = T.bold, color = C.text); Text(line, style = T.small, color = C.text2) } }
    if (bigText()) Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { words(Modifier); OutlineButton(word, Modifier.fillMaxWidth(), onClick = onClick) }
    else Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) { words(Modifier.weight(1f)); OutlineButton(word, onClick = onClick) }
}

@Composable
private fun TellMe(s: PriceWatches.State, snack: SnackbarHostState, scope: CoroutineScope) {
    val w = s.watch; val ctx = LocalContext.current; var open by rememberSaveable { mutableStateOf(false) }
    fun set(sum: ShopText.Sum?) = scope.launch {
        val dao = ShopDesk.dao(ctx)
        dao.setTarget(w.id, sum?.cents ?: -1, sum?.currency ?: w.targetCurrency)
        if (snack.offerUndo(ctx, if (sum == null) "Your price is taken out" else "Price set: ${ShopText.money(sum.cents, sum.currency)}")) dao.setTarget(w.id, w.targetCents, w.targetCurrency)
    }
    val one = w.kind == WatchRules.ONE
    Part("Tell me when") {
        if (w.targetCents < 0) Setting("It gets clearly cheaper", "At least ${WatchRules.PERCENT} percent under its lowest price so far", "Set a price") { open = true }
        else Setting("${if (one) "It" else "An item"} costs ${ShopText.money(w.targetCents, w.targetCurrency)} or less", if (s.apart.isEmpty()) "With delivery, where the shop states it" else "The prices here are in ${s.apart.joinToString()}, so Caboose cannot compare them with this", "Change") { open = true }
    }
    if (open) PriceSheet(s, one, { open = false }) { open = false; set(it) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun WatchSheetFrame(title: String, onClose: () -> Unit, foot: @Composable () -> Unit, content: @Composable ColumnScope.() -> Unit) =
    ModalBottomSheet(onDismissRequest = onClose, sheetState = wholeSheet(), containerColor = C.bg, contentColor = C.text, shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().imePadding()) {
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) { Display(title, 28); content() }
            Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { foot() }
        }
    }

@Composable
private fun PriceSheet(s: PriceWatches.State, one: Boolean, onClose: () -> Unit, onSet: (ShopText.Sum?) -> Unit) {
    val w = s.watch
    var value by rememberSaveable { mutableStateOf(if (w.targetCents >= 0) ShopText.money(w.targetCents, w.targetCurrency) else "") }
    val label = if (one) "It costs this or less" else "An item costs this or less"
    val sum = ShopText.sum(value, s.currency)
    WatchSheetFrame("Tell me at a price", onClose, foot = {
        ButtonPair { OutlineButton("Cancel", onClick = onClose); PrimaryButton("Set the price", enabled = sum != null && sum.cents > 0) { onSet(sum) } }
        if (w.targetCents >= 0) OutlineButton("Take the price out", Modifier.fillMaxWidth()) { onSet(null) }
    }) {
        Text(label, style = T.bold, color = C.text)
        Field(value, "35 €", label = label) { value = it }
        Text("With delivery, where the shop states it. ${if (one) "A price that is" else "An item that is"} under it already is not news.", style = T.small, color = C.text2)
    }
}

/** What Caboose was not sure about, each with one tap to watch it. */
@Composable
private fun Doubts(s: PriceWatches.State, snack: SnackbarHostState?, onFull: () -> Unit = {}) {
    val ctx = LocalContext.current; val scope = rememberCoroutineScope()
    Panel {
        s.doubts.forEachIndexed { i, p ->
            if (i > 0) Rule()
            val price = s.latest[p.id]?.let(PriceWatches::money).orEmpty(); val shop = ShopText.shopName(p.host)
            val act = { scope.launch { if (!PriceWatches.keep(ctx, p)) onFull() else if (snack != null && snack.offerUndo(ctx, "Watching ${WatchRules.short(p.title)}")) ShopDesk.dao(ctx).setWatchState(p.id, ShopWatch.DOUBT) }; Unit }
            val words = @Composable { m: Modifier -> Column(m.clickable(onClickLabel = "open the shop", role = Role.Button) { openShop(ctx, p.url) }, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(p.title, style = T.bold, color = C.text); Text(if (price.isEmpty()) shop else "$price at $shop", style = T.body, color = C.text)
                if (p.note.isNotEmpty()) Text(p.note, style = T.small, color = C.amberText) } }
            if (bigText()) Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { words(Modifier.fillMaxWidth()); OutlineButton("Watch", Modifier.fillMaxWidth(), spoken = "Watch ${p.title}", onClick = act) }
            else Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) { words(Modifier.weight(1f)); OutlineButton("Watch", spoken = "Watch ${p.title}", onClick = act) }
        }
    }
}

@Composable
private fun AddOneSheet(s: PriceWatches.State, snack: SnackbarHostState, onClose: () -> Unit) {
    val ctx = LocalContext.current; val scope = rememberCoroutineScope()
    var value by rememberSaveable { mutableStateOf("") }; var said by rememberSaveable { mutableStateOf("") }; var busy by remember { mutableStateOf(false) }
    WatchSheetFrame("Add one", onClose, foot = {
        ButtonPair {
            OutlineButton("Cancel", onClick = onClose)
            PrimaryButton("Add it", enabled = value.isNotBlank() && !busy) {
                busy = true; said = ""
                scope.launch { said = try { withContext(Dispatchers.IO) { PriceWatches.addOwn(ctx, s.watch.id, value) } } finally { busy = false }; if (said.isEmpty()) onClose() }
            }
        }
    }) {
        if (s.doubts.isNotEmpty()) { Section("Found, not sure they fit"); Doubts(s, null) { said = WatchFaults.FULL } }
        Section("Something else")
        Field(value, "Name or link", label = "Name or link") { value = it; said = "" }
        if (busy) TaskLine(if (ShopLinks.isLink(value)) "Reading the page" else "Looking in shops")
        if (said.isNotEmpty()) Text(said, style = T.body, color = C.text, modifier = Told)
    }
}

/** A link of the person whose page gives no price. They can open it once, and Caboose reads it again when they come back. */
@Composable
private fun LinkFault(w: PriceWatch, stop: @Composable () -> Unit) {
    val ctx = LocalContext.current
    var opened by rememberSaveable { mutableStateOf(false) }
    val away = Browser.shown.collectAsStateWithLifecycle().value != null
    LaunchedEffect(away) { if (!away && opened) { opened = false; PriceWatches.look(ctx, w.id) } }
    PageTitle("No price from this page yet")
    Text(WatchFaults.link(w.fault), style = T.body, color = C.text, modifier = Told)
    if (w.fault == ShopWatch.GONE) PrimaryButton("Find other shops", Modifier.fillMaxWidth()) { ContextJob.run { PriceWatches.findOthers(ctx, w.id) } }
    else {
        Text(WatchFaults.HINT, style = T.small, color = C.text2)
        PrimaryButton("Open the page", Modifier.fillMaxWidth()) { Browser.openForUser(ctx, "", w.link, errand = WatchFaults.ERRAND); opened = true }
        OutlineButton("Find other shops", Modifier.fillMaxWidth()) { ContextJob.run { PriceWatches.findOthers(ctx, w.id) } }
    }
    stop()
}
private object ContextJob { fun run(what: suspend () -> Unit) { app.caboose.agent.ContextEngine.scope.launch(Dispatchers.IO) { runCatching { what() } } } }

// ---- in a chat ----

/** The watch that an answer started. It shows how it stands now, also in an old chat. */
@Composable
internal fun WatchCard(c: FactCard, acts: CardActs) {
    val ctx = LocalContext.current; val scope = rememberCoroutineScope()
    // By the moment it began: a backup gives the watch another number, and in a chat from another phone the old one can belong to another watch.
    val found by remember(c.at) { ShopDesk.dao(ctx).priceWatchAtFlow(c.at) }.collectAsStateWithLifecycle(-1L); val id = found ?: 0L
    val view by rememberWatch(id)
    val live = PriceWatches.live.collectAsStateWithLifecycle().value[id]
    val searchOn = rememberSearchOn()
    val s = view?.state
    val runs = s != null && s.watch.state == ShopWatch.ON && c.state != FactCard.OUT
    var busy by remember(c) { mutableStateOf(false) }
    val line = when {
        c.state == FactCard.OUT -> ""
        s == null -> if (found == null) "This watch is not on this phone." else ""
        s.watch.state == ShopWatch.BOUGHT -> "Bought"
        !runs -> "Stopped"
        else -> when (s.shows(live != null, searchOn)) {
            WatchRules.Shows.ITEMS -> s.chat
            WatchRules.Shows.LOOKING -> WatchRules.looking(live?.read ?: 0, live?.pages ?: 0)
            else -> WatchFaults.row(s, searchOn)
        }
    }
    Column(Modifier.testTag("card-watch").cardBox().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Stencil(if (runs || s == null && found != null) "Watching" else "Not watching", color = C.text2)
            Text(if (s != null) s.watch.name else c.title, style = T.bold, color = C.text)
            if (line.isNotEmpty()) { if (live != null) GiftLampLine(line, GiftPage.Lamp.AMBER) else Text(line, style = T.body, color = C.text) }
        }
        // Undo takes all of it back, which only fits a watch that has just begun.
        val undo: (@Composable (Modifier) -> Unit)? = if (runs && acts.change != null && ShopText.dateMs(c.at) == LocalDate.now().toString()) { m -> OutlineButton("Undo", m, spoken = "Undo, ${c.title}", enabled = !busy) {
            busy = true
            scope.launch(NonCancellable) { withContext(Dispatchers.IO) { PriceWatches.undo(ctx, id) }; acts.change.invoke(c.copy(state = FactCard.OUT, changedAt = System.currentTimeMillis())) }
        } } else null
        val open: (@Composable (Modifier) -> Unit)? = if (runs && live == null) { m -> OutlineButton("Open the watch", m, spoken = "Open the watch, ${c.title}") { ShopDesk.watchOpen.value = id } } else null
        if (undo != null && open != null) ButtonPair { undo(Modifier); open(Modifier) } else (undo ?: open)?.invoke(Modifier.fillMaxWidth())
    }
}

/** Words of a watch that has no price to show. Both phones say the same. */
internal object WatchFaults {
    val ERRAND = Errand("Do what the page asks, then go back.", "Back to the watch")
    const val HINT = "If the page asks you to show you are a person, open it in Caboose's browser and do that once. When you come back, Caboose reads it again."
    const val FULL = "10 are watched here already. Take one out first."
    const val NAME_OFF = "Web search is off. With a link, Caboose reads that page."
    const val REFUSED = "The web search does not answer right now. A link works."
    const val UNSURE = "Caboose is not sure that what it found fits. Look at it above."
    const val ONLY_OPEN = "These sites ask apps not to check them by themselves. Caboose looks when you open Your shopping."
    fun none(name: String) = "No new shop with a price found for $name."

    fun link(fault: String): String = when (fault) {
        ShopWatch.GONE -> "This page says it is no longer listed."
        ShopWatch.MANY -> "This page shows many offers, not one product. Open the one you mean and share its link."
        ShopWatch.NOPRICE -> "Caboose cannot read a price on this page, also not in its browser."
        else -> "Caboose could not read this page, also not in its browser."
    }

    /** Why the price of a watched page is not of today. */
    fun page(p: ShopWatch): String {
        val since = if (p.faultSince > 0) " since ${ShopText.day(ShopText.dateMs(p.faultSince))}" else ""
        return when (p.fault) {
            ShopWatch.ROBOTS -> "Its site asks apps not to check it by themselves. Caboose looks when you open Your shopping."
            ShopWatch.NOPRICE -> "Could not find the price on this page$since"
            ShopWatch.MANY -> "This page shows many offers now, not one product$since"
            ShopWatch.USED -> "This page sells a used one now$since"
            ShopWatch.ANSWERED -> "The shop's page did not answer$since"
            ShopWatch.SERVER -> "Waiting for your server to read this page$since"
            ShopWatch.GONE -> "No longer listed$since"
            else -> ""
        }
    }

    /** The line of a watch that watches no page yet. */
    fun row(s: PriceWatches.State, searchOn: Boolean): String = when (s.shows(false, searchOn)) {
        WatchRules.Shows.BROAD -> "Very wide words. Tap to make them more exact."
        WatchRules.Shows.OFF -> "Web search is off"
        WatchRules.Shows.SILENT -> "The web search does not answer. Caboose tries again."
        WatchRules.Shows.DOUBT -> if (s.doubts.size == 1) "1 find to look at" else "${s.doubts.size} finds to look at"
        WatchRules.Shows.LINK -> link(s.watch.fault)
        else -> "No shop with a price yet"
    }
}
