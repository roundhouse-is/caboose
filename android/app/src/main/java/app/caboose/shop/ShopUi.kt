package app.caboose.shop

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.caboose.agent.Catalog
import app.caboose.data.ModelJob
import app.caboose.data.Prefs
import app.caboose.folders.Folder
import app.caboose.folders.FolderDesk
import app.caboose.folders.FolderEntry
import app.caboose.folders.FolderMail
import app.caboose.folders.FolderState
import app.caboose.mail.MailHub
import app.caboose.ui.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

@Composable
internal fun ShopHome(id: Long, f: Folder, closed: Boolean, onOpenOrder: (Long) -> Unit, onOpenDeal: (Long) -> Unit, onSnack: (String) -> Unit, snack: SnackbarHostState) {
    val ctx = LocalContext.current
    app.caboose.scan.WarmUpScanner()
    val scope = rememberCoroutineScope()
    var adding by rememberSaveable { mutableStateOf(false) }
    var choosing by rememberSaveable { mutableStateOf(false) }
    val page by remember(id) { ShopDesk.dao(ctx).pageFlow(id) }.collectAsStateWithLifecycle(null)
    val orders by remember(id) { ShopDesk.dao(ctx).ordersFlow(id) }.collectAsStateWithLifecycle(emptyList())
    val watches by remember(id) { ShopDesk.dao(ctx).watchesFlow(id) }.collectAsStateWithLifecycle(emptyList())
    val deals by remember(id) { ShopDesk.dao(ctx).openDealsFlow(id) }.collectAsStateWithLifecycle(emptyList())
    val allWatches by remember { ShopDesk.dao(ctx).allWatchesFlow() }.collectAsStateWithLifecycle(emptyList())
    val mails by remember { MailHub.accounts(ctx) }.flow.collectAsStateWithLifecycle()
    val settings by Prefs.get(ctx).flow.collectAsStateWithLifecycle()
    val lists by Catalog.lists.collectAsStateWithLifecycle()
    val hasMailbox = mails.any { it.store.value.read }
    val serverId = settings.pick(ModelJob.Chat).server
    val serverReady = settings.of(ModelJob.Chat).ready
    val list = lists[serverId]
    val canAskModel = serverReady && (list == null || list.models.any { it.modality == ModelJob.Chat.kind })
    val p = page ?: return
    if (!closed) {
        OutlineButton("Add", Modifier.fillMaxWidth()) { choosing = true }
    }
    val linked = remember(mails) { MailHub.linkedAll(ctx).filter { it.store.value.read } }
    val chosen = f.boxIds()
    val shown = chosen
    val findState by ShopFind.state.collectAsStateWithLifecycle()
    val finding = findState[id]
    if (!closed && hasMailbox && canAskModel && p.findAsked == ShopPage.ASK_NOT && finding == null) {
        val one = linked.singleOrNull()?.takeIf { it.trouble == null }
        fun turnOn(boxId: String, on: Boolean) {
            val next = if (on) chosen + boxId else chosen - boxId
            scope.launch { FolderDesk.dao(ctx).setBoxes(id, next.joinToString(",")) }
        }
        Panel {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                val title = if (one != null) "Find your orders in ${one.named(linked)}?"
                    else if (orders.isNotEmpty()) "Find your other orders in your mail?" else "Find your orders in your mail?"
                Text(title, style = T.bold, color = C.text)
                Text("Caboose copies order and shipping mails from these mailboxes to this phone, and your server reads them. It looks for new ones until you close Your shopping.", style = T.small, color = C.text2)
                if (one == null) MailboxRows(linked, chosen, onChange = { boxId, on -> turnOn(boxId, on) })
                val ready = one != null || linked.any { it.trouble == null && it.id in shown }
                if (bigText()) Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlineButton("No", Modifier.fillMaxWidth()) { ShopFind.no(ctx, id) }
                    PrimaryButton("Find them", Modifier.fillMaxWidth(), enabled = ready) {
                        scope.launch {
                            if (one != null) FolderDesk.dao(ctx).setBoxes(id, one.id)
                            ShopFind.find(ctx, id)
                        }
                    }
                } else Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                    OutlineButton("No") { ShopFind.no(ctx, id) }
                    PrimaryButton("Find them", enabled = ready) {
                        scope.launch {
                            if (one != null) FolderDesk.dao(ctx).setBoxes(id, one.id)
                            ShopFind.find(ctx, id)
                        }
                    }
                }
            }
        }
    }
    DisposableEffect(id) { onDispose { ShopFind.seen(id) } }
    if (finding != null) {
        val card = finding.card
        if (finding.kept.isNotEmpty()) Panel {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(finding.kept, style = T.body, color = C.text, modifier = Modifier.fillMaxWidth().then(Told))
                val undo = { scope.launch { ShopOrders.removeForUndo(ctx, finding.made); ShopFind.state.value = ShopFind.state.value - id }; Unit }
                val done = { ShopFind.state.value = ShopFind.state.value - id }
                if (bigText()) Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    PrimaryButton("Done", Modifier.fillMaxWidth()) { done() }
                    OutlineButton("Undo", Modifier.fillMaxWidth()) { undo() }
                } else Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                    OutlineButton("Undo") { undo() }
                    PrimaryButton("Done") { done() }
                }
            }
        }
        else if (card != null) ShopFindCard(card, finding.keeping, onKeep = { chosen ->
            shopFindKeep(ctx, id, card, chosen, onSnack)
        }, onNotNow = { ShopFind.state.value = ShopFind.state.value - id })
        else if (finding.fault.isEmpty()) TaskLine(finding.line.ifBlank { "Searching your mail" })
    }
    LaunchedEffect(id) { ShopCheckRunner.dueOnOpen(ctx); runCatching { ShopOrders.merge(ctx.applicationContext, id) } }
    val todayDeals = deals.filter { ShopText.dateMs(it.at) == java.time.LocalDate.now().toString() }
    if (todayDeals.isNotEmpty()) {
        val watchTitles = allWatches.associate { it.id to it.title }
        Part("A deal came in today") {
            todayDeals.forEachIndexed { i, d ->
                if (i > 0) Rule()
                Column(Modifier.fillMaxWidth().clickable(onClickLabel = "look at the deal", role = Role.Button) { onOpenDeal(d.id) }.padding(horizontal = 14.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(watchTitles[d.watchId] ?: "A deal", style = T.bold, color = C.text)
                    Text(if (d.verdict == "lowest") "The lowest Caboose has seen" else "Under your mark", style = T.small, color = C.text2)
                }
            }
        }
    }
    ShopOrdersPart(id, closed, orders, onOpenOrder, canFurther = hasMailbox && p.findAsked != ShopPage.ASK_NOT)
    ShopWatchesPart(id, closed, p, watches, hasMailbox, orders.isNotEmpty(), onOpenDeal, onSnack)
    if (!hasMailbox && orders.isEmpty() && watches.isEmpty()) {
        Panel {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Add a watch to hear when a price drops.", style = T.body, color = C.text)
                OutlineButton("Add a watch") { ShopDesk.watchSheet.value = ShopDesk.WatchSheet(id) }
            }
        }
    }
    if (choosing) app.caboose.ui.PickSheet("Add to Your shopping", { choosing = false }) {
        app.caboose.ui.SheetRow("A receipt", "A photo or a PDF of a receipt") { choosing = false; adding = true }
        app.caboose.ui.SheetRow("A watch", "A product page whose price you want to follow") { choosing = false; ShopDesk.watchSheet.value = ShopDesk.WatchSheet(id) }
    }
    if (adding) ShopReceiptSheet(id, onClose = { adding = false }, onAdded = { oid ->
        scope.launch { if (snack.offerUndo(ctx, "Receipt kept")) FolderDesk.dao(ctx).setState(oid, Folder.REMOVED) }
    }, onFault = { msg -> scope.launch { snack.showSnackbar(msg) } })
}

private fun shopFindKeep(ctx: android.content.Context, id: Long, card: ShopFind.Card, chosen: Set<String>, onSnack: (String) -> Unit) {
    app.caboose.agent.ContextEngine.scope.launch {
        runCatching { ShopFind.keep(ctx, id, card, chosen) }.onFailure { onSnack(it.message.orEmpty().ifBlank { "Could not keep these orders." }) }
    }
}

@Composable
private fun ShopFindCard(card: ShopFind.Card, keeping: Int, onKeep: (Set<String>) -> Unit, onNotNow: () -> Unit) {
    val busy = keeping > 0
    val sure = card.orders.filter { !it.doubt }
    val doubt = card.orders.filter { it.doubt }
    val rows = remember(card) { card.orders.map { c -> FindCard.Row(c.id, c.doubt) } }
    val picked = rememberSaveable(card) { mutableStateOf(FindCard.ticked(rows)) }
    @Composable fun row(c: ShopFind.Candidate) {
        val on = c.id in picked.value
        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).toggleable(on, role = Role.Checkbox) { picked.value = if (on) picked.value - c.id else picked.value + c.id }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Checkbox(on, null, colors = CheckboxDefaults.colors(checkedColor = C.text, checkmarkColor = C.bg, uncheckedColor = C.edge))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(c.item, style = T.bold, color = C.text)
                Text("${c.shop}, ${ShopText.day(c.ordered)}", style = T.small, color = C.text2)
            }
        }
    }
    // While keeping, the line takes the card's place, so it is the first thing seen and heard at any text size; the rows wait behind it unchanged.
    if (busy) return Panel { Column(Modifier.padding(14.dp)) { TaskLine(ShopFind.keepingLine(keeping)) } }
    Panel {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(FindCard.heading(rows), style = T.bold, color = C.text)
            if (sure.isNotEmpty()) Column { sure.forEach { row(it) } }
            if (doubt.isNotEmpty()) {
                Section("Not sure these are orders")
                Column { doubt.forEach { row(it) } }
            }
            if (bigText()) Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlineButton("Not now", Modifier.fillMaxWidth(), onClick = onNotNow)
                PrimaryButton(FindCard.keepLabel(picked.value.size), Modifier.fillMaxWidth(), enabled = picked.value.isNotEmpty(), onClick = { onKeep(picked.value) })
            } else ButtonPair {
                OutlineButton("Not now", onClick = onNotNow)
                PrimaryButton(FindCard.keepLabel(picked.value.size), enabled = picked.value.isNotEmpty(), onClick = { onKeep(picked.value) })
            }
        }
    }
}

@Composable
private fun ShopOrdersPart(id: Long, closed: Boolean, orders: List<ShopPage>, onOpenOrder: (Long) -> Unit, canFurther: Boolean) {
    if (orders.isEmpty()) return
    var all by rememberSaveable { mutableStateOf(false) }
    val rows = orders
    Part("Orders") {
        rows.take(5).forEachIndexed { i, page ->
            if (i > 0) Rule()
            ShopOrderRow(page, onOpenOrder)
        }
        if (rows.size > 5) {
            Rule()
            TextAction("All orders", C.text) { all = true }
        }
    }
    if (all) ShopAllOrders(rows, onOpenOrder, id, canFurther) { all = false }
}

@Composable
private fun ShopOrderRow(page: ShopPage, onOpenOrder: (Long) -> Unit) {
    val ctx = LocalContext.current
    val folderDao = remember { FolderDesk.dao(ctx) }
    val f by remember(page.folderId) { folderDao.flow(page.folderId) }.collectAsStateWithLifecycle(null)
    val entries by remember(page.folderId) { folderDao.entries(page.folderId) }.collectAsStateWithLifecycle(emptyList())
    val mails by remember(page.folderId) { folderDao.mails(page.folderId) }.collectAsStateWithLifecycle(emptyList())
    val name = f?.shown ?: page.number
    val shop = name.substringBefore(":").trim().let(ShopOrders::named)
    val item = name.substringAfter(": ", name).trim()
    val state = remember(mails, entries) { FolderState(mails, entries) }
    val stages = entries.filter { it.kind == "stage" && !it.gone }.sortedBy { it.at }.map { OrderStep.Stage(it.value, ShopText.dateMs(it.at), "shop", it.quote) }
    val tracking = entries.lastOrNull { it.kind == "number" && it.label == "tracking" && !it.gone }
    val step = OrderStep.of(stages, if (page.receivedAt > 0) ShopText.dateMs(page.receivedAt) else null, shop, tracking?.who.orEmpty())
    val expected = entries.filter { it.kind == "expect" && !it.gone }.maxByOrNull { it.at }
    val returnsEntry = entries.filter { it.kind == "returns" && !it.gone }.maxByOrNull { it.at }
    val returns = returnsEntry?.let { ReturnDay.Returns(it.value.toIntOrNull() ?: 0, if (it.label == "order") "order" else "delivery", it.label == "none") }
    val orderedEntry = entries.filter { it.kind == "stage" && it.value == "ordered" && !it.gone }.minByOrNull { it.at }
    val deliveredEntry = entries.filter { it.kind == "stage" && it.value == "delivered" && !it.gone }.maxByOrNull { it.at }
    val arrived = if (page.receivedAt > 0) ShopText.dateMs(page.receivedAt) else deliveredEntry?.let { ShopText.dateMs(it.at) }
    val region = LocalConfiguration.current.locales[0].country
    val ret = ReturnDay.of(returns, orderedEntry?.let { ShopText.dateMs(it.at) } ?: f?.createdAt?.let { ShopText.dateMs(it) }, arrived, region, java.time.LocalDate.now().toString(), page.keepingAt > 0, shop)
    val next = when {
        expected != null -> {
            val span = ShopText.rangeTo(expected.value, expected.due).ifEmpty { ShopText.day(expected.value) }
            val by = shop.ifBlank { "The mail" }
            if (expected.value != expected.due && !expected.value.isNullOrBlank() && !expected.due.isNullOrBlank()) "$by expects delivery $span" else "$by expects it $span"
        }
        ret.lastDay.isNotEmpty() -> "Return until ${ShopText.day(ret.lastDay)}"
        returnsEntry?.label == "none" -> "${shop.ifBlank { "The mail" }} says it cannot be returned"
        ret.line.isNotEmpty() -> ret.line
        else -> ""
    }
    Column(Modifier.fillMaxWidth().clickable(onClickLabel = "open the order", role = Role.Button) { onOpenOrder(page.folderId) }.padding(horizontal = 14.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(item, style = T.bold, color = C.text)
        val stepLabel = step.label.ifEmpty { "Ordered" }
        val paidWith = entries.lastOrNull { it.kind == "money" && it.label == "paid" && !it.gone }?.words.orEmpty().trim()
        Text(ShopOrders.rowLine(shop, stepLabel, paidWith), style = T.small, color = C.text2)
        if (next.isNotBlank()) Text(next, style = T.small, color = C.text2)
    }
}

@Composable
private fun ShopAllOrders(rows: List<ShopPage>, onOpenOrder: (Long) -> Unit, shoppingId: Long, canFurther: Boolean, onClose: () -> Unit) {
    val ctx = LocalContext.current
    var q by rememberSaveable { mutableStateOf("") }
    val search = rows.size >= 10
    val folderDao = remember { FolderDesk.dao(ctx) }
    var byId by remember { mutableStateOf<Map<Long, Folder>>(emptyMap()) }
    LaunchedEffect(rows) {
        byId = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { rows.associate { it.folderId to folderDao.one(it.folderId) }.mapValues { it.value ?: Folder(name = "", createdAt = 0) } }
    }
    FullScreenDialog(C.bg, onClose) {
        Column(Modifier.fillMaxSize().background(C.bg).safeDrawingPadding()) {
            ScreenBar("All orders", calm = true, leading = { IconBtn(Ic.Back, "Back", onClick = onClose) })
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (search) Field(q, "Search orders", label = "Search orders") { q = it }
                val shown = rows.filter { q.isBlank() || (byId[it.folderId]?.shown.orEmpty().contains(q.trim(), true)) }
                var lastMonth = ""
                shown.forEach { page ->
                    val f = byId[page.folderId]
                    val month = f?.createdAt?.let { java.time.Instant.ofEpochMilli(it).atZone(java.time.ZoneId.systemDefault()).format(java.time.format.DateTimeFormatter.ofPattern("MMMM yyyy", java.util.Locale.ENGLISH)) }.orEmpty()
                    if (month != lastMonth) { Section(month); lastMonth = month }
                    key(page.folderId) { ShopOrderRow(page, onOpenOrder) }
                }
                if (shown.isEmpty()) Text("No order matches.", style = T.body, color = C.text2)
                if (canFurther) {
                    Rule()
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("Orders from the last two years", style = T.small, color = C.text2)
                        OutlineButton("Look further back") { ShopFind.find(ctx, shoppingId, days = 730, max = 600); onClose() }
                    }
                }
            }
        }
    }
}

@Composable
private fun ShopWatchesPart(id: Long, closed: Boolean, page: ShopPage, watches: List<ShopWatch>, hasMailbox: Boolean, hasOrders: Boolean, onOpenDeal: (Long) -> Unit, onSnack: (String) -> Unit) {
    if (watches.isEmpty() && (!hasOrders || !hasMailbox)) return
    ShopWatchesList(id, closed, page, watches, onSnack)
}
