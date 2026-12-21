package app.caboose.shop

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.caboose.browser.Browser
import app.caboose.browser.Errand
import app.caboose.ui.*
import kotlinx.coroutines.launch

@Composable
fun ShopWatchHost() {
    val sheet by ShopDesk.watchSheet.collectAsStateWithLifecycle()
    sheet?.let { AddWatchSheet(it) { ShopDesk.watchSheet.value = null } }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AddWatchSheet(sheet: ShopDesk.WatchSheet, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val groupMode = sheet.groupId > 0
    var input by rememberSaveable(sheet) { mutableStateOf(sheet.link.ifEmpty { sheet.draft?.url.orEmpty() }) }
    var mark by rememberSaveable(sheet) { mutableStateOf(sheet.draft?.markCents?.takeIf { it >= 0 }?.let { ShopText.money(it).substringBefore('\u00A0') }.orEmpty()) }
    var piecesIn by rememberSaveable(sheet) { mutableStateOf(sheet.draft?.pieces?.takeIf { it > 0 && !sheet.draft.piecesKnown }?.toString().orEmpty()) }
    val orderStart = sheet.order
    var draft by remember(sheet) { mutableStateOf(sheet.draft) }
    var ticked by remember(sheet) { mutableStateOf(sheet.draft?.picks?.filter { it.ticked && !it.doubt }?.map { it.url }?.toSet() ?: emptySet()) }
    var fault by remember(sheet) { mutableStateOf("") }
    // What the person can do after a fault: retry a search, give a link, or look at the page themselves.
    var next by remember(sheet) { mutableStateOf(Next.NONE) }
    var faultUrl by remember(sheet) { mutableStateOf("") }
    var reading by remember(sheet) { mutableStateOf(false) }
    val canName = remember { ShopTool.searchOn(ctx) }
    fun faultText(code: String): String = WatchFaults.link(code)
    fun addGroupShop() {
        val clean = input.trim()
        if (clean.isEmpty()) return
        reading = true; fault = ""
        scope.launch {
            val res = ShopWatchDraft.addShop(ctx, sheet.folderId, sheet.groupId, clean, ShopText.cents(mark) ?: -1)
            reading = false
            when (res) {
                is ShopWatchDraft.ReadResult.Ok -> onClose()
                is ShopWatchDraft.ReadResult.Fail -> fault = when (res.fault) {
                    "same" -> "That shop is already watched here."
                    else -> faultText(res.fault)
                }.also { next = if (res.fault == "same") Next.NONE else WatchFaults.next(true, res.fault); faultUrl = clean }
            }
        }
    }
    fun readPage() {
        val clean = input.trim()
        if (clean.isEmpty()) return
        reading = true; fault = ""
        val markCents = ShopText.cents(mark) ?: -1
        scope.launch {
            val isUrl = clean.startsWith("http://") || clean.startsWith("https://") || (clean.contains('.') && !clean.contains(' '))
            val r = if (isUrl) ShopWatchDraft.read(ctx, clean, markCents) else ShopTool.nameDraft(ctx, clean, markCents)
            reading = false
            when (r) {
                is WatchRead.Draft -> {
                    val d0 = r.draft
                    val ord = orderStart
                    val pieces = if (d0.piecesKnown && d0.pieces > 0) d0.pieces else (piecesIn.trim().toIntOrNull()?.takeIf { it > 0 } ?: d0.pieces.takeIf { it > 0 } ?: 1)
                    val unit = d0.unit.ifBlank { ord?.unit.orEmpty() }
                    draft = if (ord != null) d0.copy(orderId = ord.orderId, pieces = pieces, unit = unit, piecesKnown = d0.piecesKnown) else d0
                    ticked = d0.allPicks.filter { it.ticked && !it.doubt }.map { it.url }.toSet()
                    if (d0.piecesKnown) piecesIn = d0.pieces.toString()
                }
                is WatchRead.Fault -> {
                    fault = if (!isUrl) WatchFaults.name(r.fault, clean) else faultText(r.fault)
                    next = WatchFaults.next(isUrl, r.fault)
                    faultUrl = if (isUrl) clean else ""
                }
            }
        }
    }
    fun openPage() { Browser.openForUser(ctx, "", faultUrl, errand = WatchFaults.ERRAND); next = Next.OPENED }
    val away = Browser.shown.collectAsStateWithLifecycle().value != null
    LaunchedEffect(away) {
        if (!away && next == Next.OPENED) { next = Next.NONE; if (groupMode) addGroupShop() else readPage() }
    }
    ModalBottomSheet(onDismissRequest = onClose, sheetState = wholeSheet(), containerColor = C.bg, contentColor = C.text, shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().imePadding()) {
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                @Composable fun head(text: String) = Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Display(text, 28, modifier = Modifier.weight(1f))
                    IconBtn(Ic.Close, "Close", C.text, onClose)
                }
                when {
                    groupMode -> {
                        head("Add a shop")
                        if (fault.isNotEmpty()) Text(fault, style = T.body, color = C.text, modifier = Told)
                        else {
                            Text("Link to the product page", style = T.small, color = C.text2)
                            Field(input, "https://shop.example/product", label = "Link to the product page") { input = it }
                        }
                    }
                    fault.isNotEmpty() -> {
                        head("Add a watch")
                        Text(fault, style = T.body, color = C.text, modifier = Told)
                        WatchFaults.hint(next)?.let { Text(it, style = T.small, color = C.text2) }
                        if (draft != null) DraftCardBody(draft!!, ticked, mark) { ticked = it }
                    }
                    reading -> {
                        head("Add a watch")
                        TaskLine(if (input.trim().let { it.startsWith("http") || it.contains('/') }) "Reading the page..." else "Searching the web...")
                    }
                    draft != null -> {
                        val d = draft!!
                        DraftCardBody(d, ticked, mark, piecesIn, canEditPieces = d.orderId > 0 && !d.piecesKnown, onPieces = { piecesIn = it }) { ticked = it }
                        if (d.orderId > 0 && !d.piecesKnown) {
                            val ord = orderStart
                            val note = if (ord != null && ord.qty > 0 && ord.totalCents > 0) "The shop's page does not say. Your order was ${ord.qty} ${if (ord.unit.isNotBlank()) (if (ord.qty == 1) ord.unit else ord.unit + "s") else if (ord.qty == 1) "piece" else "pieces"} for ${ShopText.money(ord.totalCents)}." else "The shop's page does not say."
                            Text(note, style = T.small, color = C.text2)
                        }
                    }
                    else -> {
                        head("Add a watch")
                        Text(if (canName) "Link or product name" else "Link to the product page", style = T.small, color = C.text2)
                        Field(input, if (canName) "https://shop.example/product or a product name" else "https://shop.example/product", label = if (canName) "Link or product name" else "Link to the product page") { input = it }
                        if (!canName) Text("Turn on web search to start from a product's name.", style = T.small, color = C.text2)
                        if (orderStart != null) {
                            Text("Pieces in one pack", style = T.small, color = C.text2)
                            Field(piecesIn, "", label = "Pieces in one pack") { piecesIn = it.filter(Char::isDigit) }
                            val ord = orderStart
                            val unitText = ord.unit.ifBlank { "piece" }
                            if (ord.qty > 0) Text("Your order was ${ord.qty} ${if (ord.qty == 1) unitText else unitText + "s"} for ${if (ord.totalCents > 0) ShopText.money(ord.totalCents) else "—"}.", style = T.small, color = C.text2)
                        }
                        Text("Tell me when it costs", style = T.small, color = C.text2)
                        Field(mark, "90 €", label = "Tell me when it costs") { mark = it.replace("\n", " ") }
                        Text(if (orderStart != null) "Leave empty to hear when it is cheaper per ${orderStart.unit.ifBlank { "piece" }} than last time." else "Leave empty to hear when it is the lowest Caboose has seen.", style = T.small, color = C.text2)
                    }
                }
                Spacer(Modifier.height(4.dp))
            }
            Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                when {
                    groupMode -> if (fault.isNotEmpty()) {
                        if (next == Next.OPEN) ButtonPair {
                            OutlineButton("Close", onClick = onClose)
                            PrimaryButton("Open the page", onClick = { openPage() })
                        } else OutlineButton("Close", Modifier.fillMaxWidth(), onClick = onClose)
                    } else PrimaryButton("Add the shop", Modifier.fillMaxWidth(), enabled = input.isNotBlank() && !reading, onClick = { addGroupShop() })
                    fault.isNotEmpty() && draft == null -> when (next) {
                        Next.NONE -> OutlineButton("Close", Modifier.fillMaxWidth(), onClick = onClose)
                        else -> ButtonPair {
                            OutlineButton("Close", onClick = onClose)
                            when (next) {
                                Next.AGAIN -> PrimaryButton("Try again", onClick = { readPage() })
                                Next.LINK -> PrimaryButton("Add a link", onClick = { fault = ""; next = Next.NONE; input = "" })
                                Next.OPEN -> PrimaryButton("Open the page", onClick = { openPage() })
                                else -> PrimaryButton("Try again", onClick = { readPage() })
                            }
                        }
                    }
                    reading -> Unit
                    draft != null -> {
                        val d = draft!!
                        val act: () -> Unit = {
                            scope.launch {
                                val folder = if (sheet.folderId > 0) sheet.folderId else ShopOrders.ensureShopping(ctx)
                                val picks = if (d.picks.isNotEmpty()) d.picks.map { val on = it.url in ticked; it.copy(ticked = on, doubt = it.doubt && !on) } else d.picks
                                val parsedPieces = piecesIn.trim().toIntOrNull()?.takeIf { it > 0 } ?: if (d.piecesKnown) d.pieces else 1
                                val finalDraft = d.copy(
                                    markCents = ShopText.cents(mark) ?: d.markCents,
                                    picks = picks,
                                    pieces = if (d.orderId > 0) parsedPieces else d.pieces,
                                )
                                val made = ShopWatchDraft.create(ctx, folder, finalDraft)
                                if (sheet.giftId > 0L) made.firstOrNull()?.let { wid -> GiftDesk.setWatch(ctx, sheet.giftId, wid) }
                                onClose()
                            }
                            Unit
                        }
                        ButtonPair {
                            OutlineButton("Cancel", onClick = onClose)
                            PrimaryButton("Watch it", enabled = d.picks.none { it.doubt } || ticked.isNotEmpty(), onClick = act)
                        }
                    }
                    else -> PrimaryButton(if (canName && !input.trim().let { it.startsWith("http") || it.contains('/') }) "Find it" else "Read the page", Modifier.fillMaxWidth(), enabled = input.isNotBlank(), onClick = { readPage() })
                }
            }
        }
    }
}

@Composable
private fun DraftCardBody(d: WatchDraft, ticked: Set<String>, mark: String, piecesIn: String = "", canEditPieces: Boolean = false, onPieces: (String) -> Unit = {}, onTick: (Set<String>) -> Unit) {
    val picks = d.picks
    val multi = picks.size > 1 || picks.any { it.doubt }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Display("A watch", 28)
        Stencil("Draft", C.accentText)
    }
    if (multi) {
        Text(if (d.name.isNotBlank()) d.name else d.title, style = T.bold.copy(fontSize = 20.sp, lineHeight = 26.sp), color = C.text)
        val visible = picks.filter { !it.doubt }
        val doubts = picks.filter { it.doubt }
        Text(WatchFaults.found(visible.map { it.price }, d.name.ifBlank { d.title }), style = T.body, color = C.text)
        @Composable fun shop(p: WatchPick) {
            val on = p.url in ticked
            Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).toggleable(on, role = Role.Checkbox) { onTick(if (on) ticked - p.url else ticked + p.url) }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Checkbox(on, null, colors = CheckboxDefaults.colors(checkedColor = C.text, checkmarkColor = C.bg, uncheckedColor = C.edge))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    val price = ShopText.money(p.price.cents, p.price.currency)
                    Text("$price at ${p.host}" + if (p.price.deliveryCents < 0) ", delivery not stated" else "", style = T.bold, color = C.text)
                    if (p.price.deliveryCents == 0L) Text("Free delivery", style = T.small, color = C.text2)
                    else if (p.price.deliveryCents > 0L) Text("Delivery: ${ShopText.money(p.price.deliveryCents, p.price.currency)}", style = T.small, color = C.text2)
                    if (p.price.availability == "OutOfStock") Text("Out of stock today", style = T.small, color = C.text2)
                }
            }
        }
        visible.forEach { shop(it) }
        if (doubts.isNotEmpty()) {
            Section("Not sure about")
            doubts.forEach { shop(it) }
        }
        if (d.orderId > 0 && !d.piecesKnown) {
            Text("Pieces in one pack", style = T.small, color = C.text2)
            Field(piecesIn, "", label = "Pieces in one pack") { onPieces(it.filter(Char::isDigit)) }
            Text("Leave empty to hear when it is cheaper per piece than last time.", style = T.small, color = C.text2)
        }
        Text("Tell me when it costs", style = T.small, color = C.text2)
        Text(if (mark.isNotBlank()) "Tell me when: it costs ${mark} or less with delivery" else "Tell me when: it is the lowest Caboose has seen", style = T.body, color = C.text)
        Text("Where Caboose looks: these pages, once a day", style = T.body, color = C.text)
        Text("Until: you stop it", style = T.body, color = C.text)
    } else {
        Text(d.title, style = T.bold.copy(fontSize = 20.sp, lineHeight = 26.sp), color = C.text)
        val price = d.price
        Text("Today: ${ShopText.money(price.cents, price.currency)} at ${d.host}", style = T.body, color = C.text)
        Text(if (price.deliveryCents >= 0) "Delivery: ${ShopText.money(price.deliveryCents, price.currency)}" else "Delivery not stated on the page", style = T.body, color = C.text)
        if (d.orderId > 0 && !d.piecesKnown) {
            Text("Pieces in one pack", style = T.small, color = C.text2)
            Field(piecesIn, "", label = "Pieces in one pack") { onPieces(it.filter(Char::isDigit)) }
        }
        Text(if (d.markCents >= 0) "Tell me when: it costs ${ShopText.money(d.markCents)} or less with delivery" else "Tell me when: it is the lowest Caboose has seen", style = T.body, color = C.text)
        Text(if (d.allPicks.any { it.source == ShopPrice.BROWSER }) WatchFaults.BROWSER_WHERE else "Where Caboose looks: this page, once a day", style = T.body, color = C.text)
        Text("Until: you stop it", style = T.body, color = C.text)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ShopWatchesList(id: Long, closed: Boolean, page: ShopPage, watches: List<ShopWatch>, onSnack: (String) -> Unit) {
    if (closed && watches.isEmpty()) return
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val dao = remember { ShopDesk.dao(ctx) }
    val alerts by remember { dao.allAlertsFlow() }.collectAsStateWithLifecycle(emptyList())
    val groups = remember(watches) { watches.groupBy { if (it.groupId > 0) it.groupId else it.id }.map { (gid, ws) -> gid to ws.sortedBy { it.createdAt } }.sortedByDescending { it.second.firstOrNull()?.createdAt ?: 0L } }
    val ids = remember(watches) { watches.map { it.id to it.checkedAt } }
    var latest by remember { mutableStateOf<Map<Long, ShopPrice?>>(emptyMap()) }
    LaunchedEffect(ids) {
        latest = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { watches.associate { it.id to dao.pricesOnce(it.id).lastOrNull() } }
    }
    if (watches.isEmpty()) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Section("Watching")
            Text("Nothing watched yet. Caboose tells you when a price drops or an item is back in stock.", style = T.body, color = C.text2)
            if (!closed) OutlineButton("Add a watch", Modifier.fillMaxWidth()) { ShopDesk.watchSheet.value = ShopDesk.WatchSheet(id) }
        }
        return
    }
    Part("Watching") {
        Column {
            groups.forEachIndexed { i, (gid, ws) ->
                if (i > 0) Rule()
                val best = ws.mapNotNull { w -> latest[w.id]?.let { w to it } }.minByOrNull { ShopCheck.total(it.second.cents, it.second.deliveryCents) }?.first ?: ws.first()
                val multi = ws.size > 1
                GroupWatchRow(ws, best, latest, multi, alerts.filter { it.state == ShopAlert.ASKED && it.watchId == gid || it.watchId in ws.map { w -> w.id } && it.state == ShopAlert.ASKED },
                    onStop = { scope.launch { ShopWatchDraft.stop(ctx, best.id); onSnack("Stopped: ${best.title}") } },
                    onOpen = { ShopDesk.watchOpen.value = best.id },
                    onAlert = { alert, yes -> scope.launch {
                        dao.setAlert(alert.id, if (yes) gid else 0, if (yes) ShopAlert.YES else ShopAlert.NO)
                        onSnack(if (yes) "Alert kept for ${best.title}" else "Not this watch")
                    } },
                )
            }
            if (watches.isNotEmpty()) Rule()
            Column(Modifier.padding(horizontal = 14.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (!closed) {
                    OutlineButton(if (page.paused) "Watch again" else "Pause all watches", Modifier.fillMaxWidth()) {
                        scope.launch { dao.setPaused(id, !page.paused); onSnack(if (page.paused) "Watches check again" else "All watches paused") }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun GroupWatchRow(ws: List<ShopWatch>, best: ShopWatch, latest: Map<Long, ShopPrice?>, multi: Boolean, alerts: List<ShopAlert>, onStop: () -> Unit, onOpen: () -> Unit, onAlert: (ShopAlert, Boolean) -> Unit) {
    val ctx = LocalContext.current
    val menu = remember { mutableStateOf(false) }
    val last = latest[best.id]
    val faultLine = when (best.fault) {
        ShopWatch.ROBOTS -> "Its site asks apps not to check it by themselves. Caboose looks when you open Your shopping."
        ShopWatch.NOPRICE -> "Could not find the price on this page since ${ShopText.day(ShopText.dateMs(best.faultSince))}"
        ShopWatch.ANSWERED -> "The shop's page did not answer since ${ShopText.day(ShopText.dateMs(best.faultSince))}"
        ShopWatch.SERVER -> "Waiting for your server to read this page" + if (best.faultSince > 0) " since ${ShopText.day(ShopText.dateMs(best.faultSince))}" else ""
        ShopWatch.GONE -> "No longer listed since ${ShopText.day(ShopText.dateMs(best.faultSince))}"
        else -> ""
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(Modifier.fillMaxWidth().clip(CardShape).background(C.surface).border(2.dp, C.line, CardShape).combinedClickable(role = Role.Button, onClickLabel = "open", onLongClickLabel = "Stop watching", onLongClick = { menu.value = true }, onClick = onOpen).heightIn(min = 56.dp).padding(start = 14.dp, top = 10.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(best.title, style = T.bold, color = C.text)
                val hostLabel = ShopText.shopName(best.host)
                val now = last?.let { ShopText.money(ShopCheck.total(it.cents, it.deliveryCents), it.currency) + (if (multi) " at $hostLabel now, ${ws.size} shops" else " now") + if (best.markCents >= 0) ". You said ${ShopText.money(best.markCents)}" else "" }
                if (now != null) Text(now, style = T.body, color = C.text)
                if (faultLine.isNotEmpty()) Text(faultLine, style = T.small, color = if (best.fault == ShopWatch.SERVER) C.text2 else C.amberText)
                else if (best.checkedAt > 0) Text(if (last?.source == ShopPrice.BROWSER) WatchFaults.browserChecked(ShopText.clock(best.checkedAt)) else "Checked ${ShopText.clock(best.checkedAt)}", style = T.small, color = C.text2)
            }
            MoreMenu(listOf(MsgAction("Stop watching") { menu.value = false; onStop() }), C.text2, "More for ${best.title}", menu)
        }
        alerts.forEach { alert ->
            val sender = ShopText.senderName(alert.sender)
            Panel {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Is this price alert from $sender about ${best.title}?", style = T.bold, color = C.text)
                    Text("\"${alert.title}\"", style = T.small, color = C.text2)
                    ButtonPair {
                        OutlineButton("No") { onAlert(alert, false) }
                        PrimaryButton("Yes") { onAlert(alert, true) }
                    }
                }
            }
        }
    }
}

/** OPENED: the person is on the page in Caboose's browser, maybe to pass a check there. When they come back, the same session reads it again. */
internal enum class Next { NONE, AGAIN, LINK, OPEN, OPENED }

/** The words of Add a watch when it ends without a draft, and of a watch read in the browser. Both phones say the same. */
internal object WatchFaults {
    val ERRAND = Errand("Do what the page asks, then go back.", "Back to the watch")
    const val BROWSER_WHERE = "Where Caboose looks: this page, in its browser, when you open Your shopping, once a day at most"
    fun browserChecked(clock: String) = "Checked $clock in Caboose's browser. It looks again when you open Your shopping, once a day at most."

    /** The line over the shops found by name, with the range of their prices. Doubts stand below, for the person to tick. */
    fun found(prices: List<PriceRead.Price>, name: String): String {
        if (prices.isEmpty()) return "Caboose found prices, but is not sure they are for $name. Tick the ones to watch."
        val low = prices.minBy { it.cents }; val high = prices.maxBy { it.cents }
        val range = if (low.cents < high.cents) ", from ${ShopText.money(low.cents, low.currency)} to ${ShopText.money(high.cents, high.currency)}" else ""
        return "Caboose found ${if (prices.size == 1) "1 shop" else "${prices.size} shops"} with a price for $name$range. Untick any that is not the same product."
    }

    fun name(fault: String, name: String): String = when (fault) {
        "nosearch" -> "Turn on web search to start from a product's name."
        "search" -> "The web search does not answer right now. Nothing was read."
        "noprice" -> "Caboose found no shop with a price for $name."
        else -> "Could not open this page."
    }

    fun link(fault: String): String = when (fault) {
        ShopWatch.GONE -> "This page says it is no longer listed."
        ShopWatch.NOPRICE -> "Caboose cannot read a price on this page, also not in its browser."
        else -> "Caboose could not read this page, also not in its browser."
    }

    fun next(isUrl: Boolean, fault: String): Next = when {
        isUrl -> if (fault == ShopWatch.GONE) Next.NONE else Next.OPEN
        fault == "search" -> Next.AGAIN
        fault == "noprice" -> Next.LINK
        else -> Next.NONE
    }

    fun hint(next: Next): String? = when (next) {
        Next.LINK -> "Paste the link of the product page at a shop, and Caboose watches that page."
        Next.OPEN -> "If the page asks you to show you are a person, open it in Caboose's browser and do that once. When you come back, Caboose reads it again."
        else -> null
    }
}
