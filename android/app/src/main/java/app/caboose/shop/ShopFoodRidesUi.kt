package app.caboose.shop

import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.caboose.folders.Folder
import app.caboose.folders.FolderDesk
import app.caboose.folders.FolderEntry
import app.caboose.folders.FolderFile
import app.caboose.folders.FolderFiles
import app.caboose.folders.FolderMail
import app.caboose.folders.PrivatePapers
import app.caboose.ui.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Every food and ride kept, loaded again whenever a purchase changes its kind. Null until read. */
@Composable
internal fun rememberFoodRides(): List<ShopSpend.Shown>? {
    val ctx = LocalContext.current
    val pages by remember { ShopDesk.dao(ctx).spendFlow() }.collectAsStateWithLifecycle(emptyList())
    var shown by remember { mutableStateOf<List<ShopSpend.Shown>?>(null) }
    LaunchedEffect(pages) { shown = withContext(Dispatchers.IO) { ShopSpend.all(ctx.applicationContext) } }
    return shown
}

/** The quiet part at the end of Your shopping: one row for this month, or the newest one. Absent when nothing was kept. */
@Composable
internal fun FoodRidesPart(all: List<ShopSpend.Shown>?, onOpen: () -> Unit) {
    val row = FoodRides.row(all.orEmpty().map { it.item }, LocalDate.now().toString()) ?: return
    Part(FoodRides.TITLE) {
        Column(Modifier.fillMaxWidth().clickable(onClickLabel = "open food and rides", role = Role.Button, onClick = onOpen).padding(horizontal = 14.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(row.title, style = T.bold, color = C.text)
            if (row.line.isNotEmpty()) Text(row.line, style = T.small, color = C.text2)
        }
    }
}

/** The receipt of the once re-sort, with Undo. */
@Composable
internal fun FoodRidesMoved(shoppingId: Long) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val moved by ShopSpend.moved.collectAsStateWithLifecycle()
    val ids = moved[shoppingId].orEmpty()
    if (ids.isEmpty()) return
    fun close() { ShopSpend.moved.value = ShopSpend.moved.value - shoppingId }
    Panel {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(FoodRides.moved(ids.size), style = T.body, color = C.text, modifier = Modifier.fillMaxWidth().then(Told))
            ButtonPair {
                OutlineButton("Undo") { scope.launch { ShopSpend.keepAsOrders(ctx.applicationContext, ids); close() } }
                PrimaryButton("Done") { close() }
            }
        }
    }
}

private val longDay = DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.ENGLISH)

/** What a screen reader says for one purchase: "Pad Thai Box, Lotus Kitchen, Monday 21 December, 19 euros 13." */
internal fun spokenRow(s: ShopSpend.Shown): String {
    val day = ShopText.date(s.item.day)?.format(longDay).orEmpty()
    val amount = app.caboose.folders.BillCases.spokenCents(s.item.cents, s.item.currency)
    return listOf(s.title, s.shop, day, amount).filter { it.isNotBlank() }.joinToString(", ") + "."
}

/**
 * The Food and rides screen: months newest first, the newest open with its total and rows, earlier ones folded to one row each.
 * With [from] and [to] it shows only the days of a trip.
 */
@Composable
internal fun FoodRidesScreen(loaded: List<ShopSpend.Shown>?, from: String = "", to: String = "", onOpen: (Long) -> Unit, onClose: () -> Unit) {
    val today = LocalDate.now().toString()
    val all = loaded.orEmpty()
    val shown = if (from.isNotEmpty()) all.filter { s -> s.item in FoodRides.within(all.map { it.item }, from, to) } else all
    val byId = shown.associateBy { it.item.id }
    val months = FoodRides.months(shown.map { it.item }, today)
    // Blank until the person opens another month: the newest one, once the list is read.
    var picked by rememberSaveable { mutableStateOf("") }
    val open = picked.ifEmpty { months.firstOrNull()?.key.orEmpty() }
    var full by rememberSaveable { mutableStateOf(false) }
    val big = bigText()
    FullScreenDialog(C.bg, onClose) {
        Column(Modifier.fillMaxSize().background(C.bg).safeDrawingPadding()) {
            ScreenBar(FoodRides.TITLE, calm = true, leading = { IconBtn(Ic.Back, "Back", onClick = onClose) })
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (loaded != null && months.isEmpty()) Text("Nothing here yet.", style = T.body, color = C.text2)
                months.forEach { m ->
                    key(m.key) {
                        if (m.key == open) {
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.semantics(mergeDescendants = true) { heading() }) {
                                if (big || m.total.isEmpty()) {
                                    Text(m.label, style = T.bold.copy(fontSize = 20.sp, lineHeight = 26.sp), color = C.text)
                                    if (m.total.isNotEmpty()) Text(m.total, style = T.bold, color = C.text)
                                } else Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    Text(m.label, style = T.bold.copy(fontSize = 20.sp, lineHeight = 26.sp), color = C.text, modifier = Modifier.weight(1f))
                                    Text(m.total, style = T.bold.copy(fontSize = 20.sp, lineHeight = 26.sp), color = C.text, textAlign = TextAlign.End)
                                }
                                Text("${m.counts}. ${FoodRides.NOTE}", style = T.small, color = C.text2)
                            }
                            val rows = m.items.mapNotNull { byId[it.id] }
                            val head = if (full) rows else rows.take(6)
                            Panel {
                                head.forEachIndexed { i, s ->
                                    if (i > 0) Rule()
                                    FoodRideRow(s, big) { onOpen(s.item.id) }
                                }
                                if (rows.size > head.size) {
                                    Rule()
                                    // In line with the rows above it, which start 14 dp in; the action has 8 dp of its own.
                                    Box(Modifier.padding(start = 6.dp)) { TextAction("${rows.size - head.size} more in ${m.label}", C.text) { full = true } }
                                }
                            }
                        } else Panel {
                            Column(Modifier.fillMaxWidth().clickable(onClickLabel = "open ${m.label}", role = Role.Button) { picked = m.key; full = false }.padding(horizontal = 14.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text("${m.label}: ${m.counts}", style = T.bold, color = C.text)
                                if (m.total.isNotEmpty()) Text(m.total, style = T.small, color = C.text2)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FoodRideRow(s: ShopSpend.Shown, big: Boolean, onOpen: () -> Unit) {
    val amount = when {
        s.item.cents < 0 -> ""
        s.item.currency.isBlank() -> "${ShopText.money(s.item.cents, "")}, ${app.caboose.folders.BillTotals.NO_COIN}"
        else -> ShopText.money(s.item.cents, s.item.currency)
    }
    val status = if (s.item.cents >= 0) "Paid" else ""
    val second = listOf(s.shop, ShopText.day(s.item.day), status).filter { it.isNotBlank() }.joinToString(" · ")
    val spoken = spokenRow(s)
    Box(Modifier.fillMaxWidth().clickable(onClickLabel = "open it", role = Role.Button, onClick = onOpen).clearAndSetSemantics { contentDescription = spoken }.padding(horizontal = 14.dp, vertical = 12.dp)) {
        if (big || amount.isEmpty()) Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(s.title, style = T.bold, color = C.text)
            if (amount.isNotEmpty()) Text(amount, style = T.bold, color = C.text)
            LampLine(second, if (s.item.cents >= 0) app.caboose.folders.Lamp.green else app.caboose.folders.Lamp.none)
        } else Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(s.title, style = T.bold, color = C.text)
                LampLine(second, if (s.item.cents >= 0) app.caboose.folders.Lamp.green else app.caboose.folders.Lamp.none)
            }
            Text(amount, style = T.bold, color = C.text, textAlign = TextAlign.End)
        }
    }
}

/** The link in a trip folder: one row for the food and rides of its days, opening the list of those days. Nothing is copied. */
@Composable
fun TripFoodRides(from: String, to: String) {
    if (from.isEmpty()) return
    val all = rememberFoodRides()
    val line = FoodRides.trip(all.orEmpty().map { it.item }, from, to) ?: return
    var open by rememberSaveable { mutableStateOf(false) }
    Panel {
        Column(Modifier.fillMaxWidth().clickable(onClickLabel = "open food and rides on this trip", role = Role.Button) { open = true }.padding(horizontal = 14.dp, vertical = 12.dp)) {
            Text(line, style = T.bold, color = C.text)
        }
    }
    if (open) FoodRidesScreen(all, from, to, onOpen = { id -> open = false; app.caboose.surfaces.Links.wanted.value = app.caboose.surfaces.Place.Folder(id) }) { open = false }
}

/**
 * The page of one food delivery or ride: when, from where, what or the route, paid, the receipt mail, and Share for an expense claim.
 * Never parcel steps, Received, Track, a return day, the New banner or the order number.
 */
@Composable
internal fun ShopSpendTop(id: Long, f: Folder, mails: List<FolderMail>, entries: List<FolderEntry>, files: List<FolderFile>, onOpenMail: (Long) -> Unit, onSnack: (String) -> Unit) {
    val ctx = LocalContext.current
    val sheet = app.caboose.ui.rememberOneSheet()
    val page by remember(id) { ShopDesk.dao(ctx).pageFlow(id) }.collectAsStateWithLifecycle(null)
    val p = page ?: return
    val s = remember(p, f, entries, mails) { ShopSpend.shown(p, f, entries, mails) }
    val live = entries.filter { !it.gone }
    val zone = ZoneId.systemDefault()
    fun clock(ms: Long) = Instant.ofEpochMilli(ms).atZone(zone).toLocalTime().format(DateTimeFormatter.ofPattern("HH:mm", Locale.ENGLISH))
    val day = ShopText.day(ShopText.dateMs(s.at))
    val ride = p.kind == ShopPage.RIDE
    val sameDay = ShopText.dateMs(s.at) == ShopText.dateMs(s.endAt)
    val whenLine = if (ride && s.endAt > s.at && sameDay) "$day, ${clock(s.at)} to ${clock(s.endAt)}" else "$day, ${clock(s.at)}"
    val shop = s.shop.ifBlank { "" }
    val under = if (s.app.isNotEmpty() && s.app != shop) "$shop, through ${s.app}" else shop
    val own = mails.filter { !it.isPaper && !it.own && it.place == FolderMail.IN }.sortedBy { it.at }
    val receipt = own.lastOrNull()
    val paperMails = remember(mails, files) {
        mails.filter { it.isPaper && it.file != 0L && files.any { fl -> fl.id == it.file && fl.mime == FolderFile.PDF } }
            .sortedByDescending { it.at }
    }
    val paper = remember(paperMails, files) {
        paperMails.firstOrNull()?.let { m -> files.firstOrNull { it.id == m.file && it.mime == FolderFile.PDF } }
    }
    val paid = live.filter { it.kind == "money" && it.label == "paid" }.maxByOrNull { it.at }
    val tip = live.filter { it.kind == "money" && it.label == "tip" }.maxByOrNull { it.at }
    val serviceFee = live.filter { it.kind == "money" && it.label == "service_fee" }.maxByOrNull { it.at }
    val taxInvoices = remember(live) { live.mapNotNull(RidePdf::decode) }
    val taxMailByInv = remember(live) {
        live.filter { it.kind == "invoice" && it.label == "tax" }.mapNotNull { e -> RidePdf.decode(e)?.let { it to e.sourceId } }
    }
    val linked = remember(taxInvoices, paid) {
        if (taxInvoices.isEmpty()) null else RidePdf.link(
            taxInvoices,
            paid?.value?.let { ShopText.cents(it) },
            paid?.value?.let { app.caboose.folders.BillMail.splitMoney(it).second }.orEmpty(),
            paid?.words.orEmpty(),
        )
    }
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.semantics(mergeDescendants = true) {}) {
            Text(whenLine, style = T.bold.copy(fontSize = 22.sp, lineHeight = 28.sp), color = C.text)
            if (paid != null) Text(ShopText.money(paid.value), style = T.bold.copy(fontSize = 28.sp, lineHeight = 34.sp), color = C.text)
            if (under.isNotBlank()) Text(under, style = T.body, color = C.text2)
            val proofText = linked?.paymentProof?.ifEmpty { paid?.words.orEmpty() } ?: paid?.words.orEmpty()
            if (linked?.needsCheck == true) {
                LampLine("Check · ${linked.checkReason}", app.caboose.folders.Lamp.amber)
            } else if (paid != null) {
                LampLine(if (proofText.isNotEmpty()) "Paid · $proofText" else "Paid", app.caboose.folders.Lamp.green)
            }
        }
        Panel {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                val routeFrom = live.firstOrNull { it.kind == "route" && it.label == "from" }?.value.orEmpty()
                val routeTo = live.firstOrNull { it.kind == "route" && it.label == "to" }?.value.orEmpty()
                val items = live.filter { it.kind == "item" }.sortedBy { it.id }
                if (ride && (routeFrom.isNotEmpty() || routeTo.isNotEmpty())) {
                    if (routeFrom.isNotEmpty()) SpendDetail("From", listOf(routeFrom))
                    if (routeTo.isNotEmpty()) SpendDetail("To", listOf(routeTo))
                }
                if (items.isNotEmpty() || tip != null || serviceFee != null) {
                    val lines = buildList {
                        items.forEach { e ->
                            val n = e.label.toIntOrNull() ?: 1
                            add(listOf((if (n > 1) "$n " else "") + e.words.ifBlank { if (ride) "Fare" else "Item" }, ShopText.money(e.value)).filter { it.isNotBlank() }.joinToString(", "))
                        }
                        tip?.let { add("Tip, ${ShopText.money(it.value)}") }
                        serviceFee?.let { add("Service fee, ${ShopText.money(it.value)}") }
                        ShopSpend.delivery(live)?.let { add("Delivery, ${ShopText.money(it.value)}") }
                    }
                    SpendDetail(if (ride) "Breakdown" else "What", bold = false, lines = lines)
                }
                val tourId = linked?.tourId?.ifEmpty { null } ?: live.firstOrNull { it.kind == "number" && it.label == "tour" }?.value.orEmpty()
                if (tourId.isNotEmpty()) SpendDetail("Matched by", listOf(tourId))
                if (receipt != null) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        SpendDetail("Receipt mail", listOf("${ShopOrders.byName(receipt, shop)}'s mail, ${ShopText.stamp(receipt.at)}"))
                        TextAction("Open receipt mail", C.text) { onOpenMail(receipt.id) }
                    }
                }
            }
        }
        if (taxMailByInv.isNotEmpty()) {
            Titled("Tax invoices") {
                Panel {
                    taxMailByInv.forEachIndexed { idx, (inv, mailId) ->
                        if (idx > 0) Rule()
                        GoRow(inv.label, inv.amountText) { if (mailId > 0L) onOpenMail(mailId) }
                    }
                }
            }
        }
        OutlineButton("Share expense PDF", Modifier.fillMaxWidth()) {
            // The receipt PDFs go out, so a private one asks first.
            AppLockUi.unlocked(ctx, paper != null && PrivatePapers.asks(ctx, FolderFiles.file(ctx, paper)), PrivateWords.UNLOCK) { sheet.open {
                val out = withContext(Dispatchers.IO) { runCatching { ShopSpendShare.file(ctx, f, s, live, own, paper, files, paperMails) }.getOrNull() }
                val why = if (out == null) "Could not make the receipt." else ShopSpendShare.send(ctx, out)
                if (why.isNotEmpty()) onSnack(why)
                why.isEmpty()
            } }
        }
    }
}

@Composable
private fun SpendDetail(label: String, lines: List<String>, bold: Boolean = true) {
    Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(label, style = T.small, color = C.text2)
        lines.forEachIndexed { i, l -> Text(l, style = if (i == 0 && bold) T.bold else T.body, color = if (i == 0 || !bold) C.text else C.text2) }
    }
}
