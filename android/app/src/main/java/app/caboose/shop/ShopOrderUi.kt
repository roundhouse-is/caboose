package app.caboose.shop

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.caboose.actions.ActionsStore
import app.caboose.calendar.CalendarRead
import app.caboose.folders.Folder
import app.caboose.folders.FolderDesk
import app.caboose.folders.FolderEntry
import app.caboose.folders.FolderFile
import app.caboose.folders.FolderMail
import app.caboose.mail.Mime
import app.caboose.mail.ParcelNumber
import app.caboose.mail.Tracking
import app.caboose.share.ShareFiles
import app.caboose.surfaces.Links
import app.caboose.surfaces.Place
import app.caboose.ui.*
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val stepLabels = mapOf("ordered" to "Ordered", "paid" to "Paid", "packed" to "Packed", "carrier" to "With the carrier", "out" to "Out for delivery", "delivered" to "Delivered")

@Composable
internal fun ShopOrderTop(
    id: Long, f: Folder, mails: List<FolderMail>, entries: List<FolderEntry>, files: List<FolderFile>, closed: Boolean,
    onOpenMail: (Long) -> Unit, onOpenFile: (FolderFile) -> Unit, onSnack: (String) -> Unit, onNotOrder: () -> Unit,
    onTakeOut: () -> Unit = {}, onHaveIt: () -> Unit = {}, onNotHere: () -> Unit = {},
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val dao = remember { ShopDesk.dao(ctx) }
    val page by remember(id) { dao.pageFlow(id) }.collectAsStateWithLifecycle(null)
    val waiting by remember(id) { dao.waitingForFlow(id) }.collectAsStateWithLifecycle(emptyList())
    val p = page ?: return
    if (waiting.isNotEmpty()) {
        Column(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("It is kept on this phone and waits for your server.", style = T.body, color = C.text)
            OutlineButton("Take it out", Modifier.fillMaxWidth(), onClick = onTakeOut)
        }
        return
    }
    val folderDao = remember { FolderDesk.dao(ctx) }
    val tracked by remember(p.trackId) { if (p.trackId > 0L) folderDao.flow(p.trackId) else kotlinx.coroutines.flow.flowOf(null) }.collectAsStateWithLifecycle(null)
    // The shop a mail named, or blank: a payment service or an address is never shown as the seller.
    val named = ShopOrders.shopOf(f.name)
    val seller = named.ifBlank { "the seller" }
    val sellerFirst = named.ifBlank { "The seller" }
    val current = remember(entries) { entries.filter { !it.gone } }
    val stages = remember(current, mails) { current.filter { it.kind == "stage" }.sortedBy { it.at } }
    val mailById = remember(mails) { mails.associateBy { it.id } }
    fun fromOf(m: FolderMail?): String {
        val domain = m?.let { Mime.domain(it.sender).lowercase() }.orEmpty()
        val carrierHost = Tracking.carriers.any { c -> c.hosts.any { domain == it || domain.endsWith(".$it") } }
        return if (carrierHost || (p.shop.isNotBlank() && domain.isNotBlank() && domain != p.shop)) "carrier" else "shop"
    }
    val stageList = remember(stages) {
        stages.map { e ->
            OrderStep.Stage(e.value, isoOf(e.at), fromOf(mailById[e.sourceId]), e.quote, amountOf(e.quote))
        }
    }
    val tracking = remember(current) { OrderParcel.numbers(current) }
    val carrier = tracking.lastOrNull()?.who.orEmpty()
    val receivedAt = if (p.receivedAt > 0) isoOf(p.receivedAt) else null
    val step = remember(stageList, receivedAt, seller, carrier) { OrderStep.of(stageList, receivedAt, seller, carrier) }
    val isReceipt = current.any { it.kind == "stage" && it.value == "received" }
    val receivedStage = stages.lastOrNull { it.value == "received" }
    val orderNumber = (current.firstOrNull { it.kind == "number" && it.label == "order" }?.value?.ifBlank { p.number }.orEmpty().ifBlank { p.number })
        .takeIf { OrderRead.isId(it) }.orEmpty()
    val shownNumber = remember(orderNumber, mails) { orderNumber.takeIf { ParcelNumber.showsOrder(it, mails.map { m -> m.text }) }.orEmpty() }
    val links = remember(mails) { mails.flatMap { m -> Regex("https?://[^\\s<>\"']+").findAll(m.text).map { it.value.trimEnd('.', ',', ';', ')', ']') }.toList() } }
    val senderDomains = remember(mails, p.shop) { (mails.filter { !it.failed }.map { Mime.domain(it.sender).lowercase() } + p.shop.lowercase()).filter { it.isNotBlank() }.distinct() }
    val orderedEntry = stages.firstOrNull { it.value == "ordered" } ?: stages.minByOrNull { it.at }
    val deliveredEntry = stages.lastOrNull { it.value == "delivered" }
    val arrived = if (p.receivedAt > 0) ShopText.dateMs(p.receivedAt) else deliveredEntry?.let { ShopText.dateMs(it.at) }
    val returnsEntry = current.filter { it.kind == "returns" }.maxByOrNull { it.at }
    val returns = returnsEntry?.let { ReturnDay.Returns(it.value.toIntOrNull() ?: 0, if (it.label == "order") "order" else "delivery", it.label == "none") }
    val today = java.time.LocalDate.now().toString()
    val region = LocalConfiguration.current.locales[0].country
    val ret = ReturnDay.of(returns, orderedEntry?.let { ShopText.dateMs(it.at) } ?: ShopText.dateMs(f.createdAt), arrived, region, today, p.keepingAt > 0, named)
    val expectedEntry = current.filter { it.kind == "expect" }.maxByOrNull { it.at }
    val expectedWords = expectedEntry?.let { e -> OrderWords.Expected(e.value, e.due, ShopOrders.byName(mailById[e.sourceId], named)) }
    val late = OrderLate.of(sellerFirst, expectedEntry?.value, expectedEntry?.due, stageList, receivedAt, if (p.lateAt > 0) isoOf(p.lateAt) else null, today)
    val stepStage = stages.lastOrNull { it.value == step.step }
    val stageAt = when {
        step.step == "received" && p.receivedAt > 0L -> isoOf(p.receivedAt)
        else -> stepStage?.let { isoOf(it.at) }
    }
    val deliveredFromShop = step.step == "delivered" && stepStage != null && fromOf(mailById[stepStage.sourceId]) != "carrier"
    val wordsCarrier = if (deliveredFromShop) "" else carrier
    // The app writes these from the entries: a model's sentences here spoke past the facts, see "Where it stands" in docs/design/shopping.md.
    val parcels by remember { app.caboose.parcel.ParcelDesk.flow(ctx) }.collectAsStateWithLifecycle()
    val here = parcels.orEmpty().any { it.order == "$id" && it.state == app.caboose.parcel.Parcel.WAITING && !it.unsure }
    val where = OrderWords.of(named, wordsCarrier, step.step, stageAt, expectedWords, arrived, ret.lastDay.takeIf { it.isNotEmpty() }, here)
    fun openUrl(url: String) {
        val opened = runCatching { ShareFiles.start(ctx, Intent(Intent.ACTION_VIEW, Uri.parse(url)), false) }.getOrDefault(false)
        if (!opened) onSnack("Could not open the page.")
    }
    val canCalendar = remember(ctx) { runCatching { CalendarRead.canWrite(ctx) }.getOrDefault(false) }
    val calStop = remember(expectedEntry?.id, expectedEntry?.value, expectedEntry?.due, seller) { OrderCalendar.stops(seller, expectedEntry) }
    var showCal by remember { mutableStateOf(false) }
    if (showCal && calStop.isNotEmpty()) TripCalendar(calStop) { showCal = false }
    val invoicePaper = remember(mails, files) {
        mails.filter { it.isPaper && it.place == FolderMail.IN && it.file != 0L }.sortedByDescending { it.at }.firstOrNull { p ->
            val file = files.firstOrNull { it.id == p.file }
            file?.mime == FolderFile.PDF && Regex("(?i)invoice|rechnung|receipt").containsMatchIn(p.subject + "\n" + p.text.take(4000))
        }?.let { p -> files.firstOrNull { it.id == p.file }?.let { p to it } }
    }
    val invoiceEntry = current.filter { it.kind == "invoice" }.maxByOrNull { it.at }

    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        if (p.trackId > 0L) {
            Panel {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Kept as its own folder too: ${tracked?.shown ?: ""}", style = T.small, color = C.text2)
                    TextAction("Open the folder", C.text, "Open the folder ${tracked?.shown.orEmpty()}") { Links.wanted.value = Place.Folder(p.trackId) }
                }
            }
        }
        if (!closed) app.caboose.parcel.ParcelsPart(id)
        if (current.any { it.doubt == FolderEntry.NEW && !it.confirmed } && parcels.orEmpty().none { it.order == "$id" && it.asks.isNotEmpty() }) {
            Panel(border = C.amber, fill = C.amberBg) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("New. Check it", style = T.bold, color = C.accentText)
                    Text("Your order with $seller asks for nothing more. Check on ${carrier.ifBlank { seller }}'s own page.", style = T.body, color = C.text)
                }
            }
        }
        // Who has it, or tracks it by hand, bought it.
        if (p.foundAt > 0 && p.receivedAt == 0L && OrderParcel.given(current) == null) {
            Panel {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("New: ${named.ifBlank { "an" }} order, from a mail of ${ShopText.day(ShopText.dateMs(p.foundAt))}", style = T.bold, color = C.text)
                    OutlineButton("Not bought by me", onClick = onNotOrder)
                }
            }
        }
        if (p.kindBy == ShopPage.BY_PARCEL) Text("Moved to Orders: ${carrier.ifBlank { "The carrier" }}'s mail names a parcel.", style = T.small, color = C.text2)
        if (where.isNotBlank()) Text(where, style = T.body, color = C.text)
        if (!closed && p.lateAt > 0L) {
            Row(
                Modifier.fillMaxWidth().clip(CardShape).background(C.text).padding(start = 14.dp, end = 4.dp, top = 2.dp, bottom = 2.dp).semantics(mergeDescendants = false) {},
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text("Marked as asked", style = T.small, color = C.bg, modifier = Modifier.weight(1f))
                TextAction("Undo", C.bg, "Undo, put this order back in Your turn") {
                    scope.launch { ShopDesk.clearAsked(ctx, id); ActionsStore.bump() }
                }
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.semantics(mergeDescendants = true) {}) {
            val label = if (step.step == "received") listOf(step.label, ShopText.day(stageAt)).filter { it.isNotEmpty() }.joinToString(" ") else step.label
            if (label.isNotEmpty()) Text(label, style = T.bold.copy(fontSize = 22.sp, lineHeight = 28.sp), color = C.text)
            if (step.line.isNotEmpty()) Text(step.line, style = T.body, color = C.text2)
            if (step.words.isNotEmpty() && step.words != step.line) Text("\"${step.words}\"", style = T.body, color = C.text)
            if (!(isReceipt && stepStage?.value == "received")) stepStage?.let { e ->
                val m = mailById[e.sourceId]
                val source = "${senderName(m, sellerFirst)}'s mail, ${ShopText.stamp(e.at)}"
                Text(source, style = T.small, color = C.text2)
                if (e.source == FolderEntry.MAIL) TextAction("Open the mail", C.text) { onOpenMail(e.sourceId) }
            }
        }
        if (!closed && p.receivedAt > 0L) TextAction("Not here yet", C.text, "Not here yet, put this order back on its way", onClick = onNotHere)
        if (late.line.isNotBlank()) Text(late.line, style = T.body, color = C.text2)
        if (p.missingAt > 0L && p.receivedAt == 0L) Text("You said it did not come.", style = T.small, color = C.text2)
        if (!closed) {
            val buttons = buildList {
                if (OrderTrack.offered(step.step, p.receivedAt > 0L)) tracking.forEachIndexed { i, t ->
                    val url = OrderParcel.url(t, links, senderDomains, orderNumber)
                    if (url.isNotEmpty()) add(Triple(t, url, i))
                }
            }
            val addTracking = tracking.isEmpty() && OrderTrack.adds(step.step, p.receivedAt > 0L) && !isReceipt
            if (buttons.isEmpty() && addTracking && OrderTrack.haveIt(p.receivedAt, isReceipt)) {
                // Dismissive left, main right; at the largest text the main one goes on top.
                ButtonPair(even = false) {
                    OutlineButton("Add tracking", onClick = { OrderParcelUi.open.value = id })
                    PrimaryButton("I have it", onClick = onHaveIt)
                }
            } else if (buttons.isNotEmpty() || OrderTrack.haveIt(p.receivedAt, isReceipt)) {
                val stack = bigText()
                @Composable fun buttonItem(t: FolderEntry?, url: String?, index: Int) {
                    val label = when {
                        t == null -> "I have it"
                        tracking.size > 1 -> "Track parcel ${index + 1} of ${tracking.size}"
                        else -> "Track the parcel"
                    }
                    OutlineButton(label, Modifier.then(if (stack) Modifier.fillMaxWidth() else Modifier), onClick = {
                        if (t == null) onHaveIt()
                        else if (url != null) { val opened = runCatching { ShareFiles.start(ctx, Intent(Intent.ACTION_VIEW, Uri.parse(url)), false) }.getOrDefault(false); if (!opened) onSnack("Could not open the tracking page.") }
                    })
                }
                if (stack) Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    buttons.forEach { (t, url, i) -> buttonItem(t, url, i) }
                    if (OrderTrack.haveIt(p.receivedAt, isReceipt)) buttonItem(null, null, 0)
                } else Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    buttons.forEach { (t, url, i) -> buttonItem(t, url, i) }
                    if (OrderTrack.haveIt(p.receivedAt, isReceipt)) buttonItem(null, null, 0)
                }
            }
        }
        if (!isReceipt) OrderSteps(seller, stages, mailById, step.reached, step.step)
        Panel {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OrderDetail("Shop", ShopOrders.shopLine(named, p.shop))
                if (shownNumber.isNotEmpty()) OrderDetail("Order number", shownNumber, copySpoken = "Copy order number") { copyText(ctx, shownNumber) }
                val ordered = stages.firstOrNull { it.value == "ordered" }
                ordered?.let { OrderDetail("Ordered", ShopText.day(ShopText.dateMs(it.at))) }
                val items = current.filter { it.kind == "item" }.sortedBy { it.id }
                if (items.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("Items", style = T.small, color = C.text2)
                        items.forEach { e ->
                            val unit = Regex("(?i)\\b(pairs?|pieces?|packs?)\\b").find(e.words + " " + e.quote)?.value?.lowercase()?.trimEnd('s')?.ifBlank { null }.orEmpty()
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f).semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    if (e.words.isNotBlank()) Text(e.words, style = T.bold, color = C.text)
                                    val qty = e.label.toIntOrNull()?.let { "Quantity $it" }
                                    val price = e.value.takeIf { it.isNotBlank() }?.let { "Price " + ShopText.localMoney(it) }
                                    listOfNotNull(qty, price).takeIf { it.isNotEmpty() }?.let { Text(it.joinToString(" · "), style = T.small, color = C.text2) }
                                }
                                val menu = remember { mutableStateOf(false) }
                                MoreMenu(listOf(MsgAction("Watch its price") { menu.value = false
                                    val domain = p.shop.ifBlank { Mime.domain(mails.firstOrNull { it.senderName.isNotBlank() }?.sender.orEmpty()).lowercase() }
                                    val link = links.firstOrNull { l ->
                                        val h = runCatching { java.net.URI(l).host }.getOrNull()?.lowercase().orEmpty()
                                        domain.isNotBlank() && !ShopLinks.isSearch(l) && (h == domain || h.endsWith(".$domain"))
                                    }.orEmpty()
                                    ShopDesk.beginFrom(ctx, link.ifEmpty { e.words }, id, unit)
                                }), C.text2, "More for ${e.words}", menu)
                            }
                        }
                    }
                }
                val paid = current.filter { it.kind == "money" && it.label == "paid" }.maxByOrNull { it.at }
                paid?.let { e ->
                    val paidDay = if (isReceipt) ShopText.day(ShopText.dateMs(receivedStage?.at ?: e.at)) else ShopText.day(ShopText.dateMs(e.at))
                    val bits = listOfNotNull(
                        ShopText.localMoney(e.value),
                        e.words.takeIf { it.isNotBlank() },
                        paidDay.takeIf { it.isNotBlank() },
                    )
                    OrderDetail("Paid", bits.joinToString(", "))
                }
                // The delivery amount as the mail states it; amounts are never added up, so a total with fees stays the mail's.
                current.filter { it.kind == "money" && it.label == "delivery" }.maxByOrNull { it.at }?.let { OrderDetail("Delivery", ShopText.localMoney(it.value)) }
                val address = current.filter { it.kind == "number" && it.label == "address" }.maxByOrNull { it.at }
                if (address != null) {
                    val delivered = step.step in setOf("delivered", "received") || stages.any { it.value == "delivered" }
                    OrderDetail(if (delivered) "Delivered to" else "Ships to", address.value)
                }
                val track = tracking.lastOrNull()
                if (!isReceipt) {
                    if (track != null) {
                        OrderDetail("Carrier", listOf(track.who, "parcel number ${track.value}").filter { it.isNotBlank() }.joinToString(", "), copySpoken = "Copy parcel number") { copyText(ctx, track.value) }
                    } else {
                        OrderWords.noCarrier(seller, here || p.receivedAt > 0L).let { if (it.isNotEmpty()) OrderDetail("Carrier", it) }
                    }
                }
                val expected = current.filter { it.kind == "expect" }.maxByOrNull { it.at }
                if (!isReceipt) {
                    if (expected != null) {
                        val span = ShopText.rangeTo(expected.value, expected.due).ifEmpty { ShopText.day(expected.value) }
                        val by = ShopOrders.byName(mailById[expected.sourceId], seller)
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            OrderDetail("Expected", "$span, $by's words")
                            if (canCalendar && calStop.isNotEmpty() && p.receivedAt == 0L && !closed) {
                                TextAction("Add to calendar", C.accentText, "Add to calendar") { showCal = true }
                            }
                        }
                    } else {
                        OrderWords.noDay(here || p.receivedAt > 0L).let { if (it.isNotEmpty()) OrderDetail("Expected", it) }
                    }
                }
                if (invoicePaper != null) {
                    val (paper, file) = invoicePaper
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        OrderDetail("Invoice", paper.subject.ifBlank { "Invoice" })
                        TextAction("Open", C.text, "Open invoice") { onOpenFile(file) }
                    }
                } else if (invoiceEntry != null) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        OrderDetail("Invoice", "$sellerFirst keeps the invoice in your account")
                        TextAction("Open $seller's order page", C.text, "Open $seller's order page") { openUrl(invoiceEntry.value) }
                    }
                }
                if (isReceipt) {
                    OrderDetail("Return", "Bought in the shop: the shop's own return rules")
                } else if (ret.line.isNotEmpty() || ret.lastDay.isNotEmpty()) {
                    val shown = if (ret.lastDay.isEmpty() && ret.source.isNotEmpty() && ret.source != "The law, 14 days") "${ret.line}, ${ret.source}" else ret.line
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        OrderDetail("Return", shown)
                        if (ret.lastDay.isNotEmpty() && p.keepingAt == 0L && !closed) OutlineButton("Keeping it") {
                            scope.launch { dao.setKeepingAt(id, System.currentTimeMillis()); onSnack("Keeping it") }
                        }
                    }
                }
            }
        }
    }
}

private fun isoOf(ms: Long): String = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).toLocalDateTime().toString().take(16)
private fun amountOf(text: String): String = Regex("\\d[\\d.,]*\\s*[A-Z]{3}").find(text)?.value.orEmpty()
private fun senderName(m: FolderMail?, shop: String) = ShopOrders.byName(m, shop)

@Composable
private fun OrderDetail(label: String, value: String, copySpoken: String? = null, onCopy: (() -> Unit)? = null) {
    Column(Modifier.fillMaxWidth().then(if (onCopy != null) Modifier.clickable(role = Role.Button, onClickLabel = copySpoken, onClick = onCopy) else Modifier), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(label, style = T.small, color = C.text2)
        Text(value, style = T.bold, color = C.text)
        if (onCopy != null) Text("Tap to copy", style = T.small, color = C.text3)
    }
}

@Composable
private fun OrderSteps(shop: String, stages: List<FolderEntry>, mails: Map<Long, FolderMail>, reached: List<String>, now: String) {
    val all = OrderStep.stepStates(reached)
    // Steps not reached yet are one quiet line, not a row each that only says "not yet".
    val rows = all.filter { it.second != OrderStep.StepState.NOT_YET }
    val next = OrderStep.nextLine(all, now)
    Panel {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            rows.forEachIndexed { i, (key, state) ->
                val stage = stages.filter { it.value == key }.maxByOrNull { it.at }
                val hit = state == OrderStep.StepState.REACHED && stage != null
                val label = stepLabels[key] ?: key
                val source = stage?.let { e -> senderName(mails[e.sourceId], shop) + "'s mail, " + ShopText.stamp(e.at) }.orEmpty()
                val detail = when (state) {
                    OrderStep.StepState.REACHED -> source
                    OrderStep.StepState.NO_MAIL -> "no mail about it"
                    OrderStep.StepState.NOT_YET -> "not yet"
                }
                val spoken = "Step ${all.indexOfFirst { it.first == key } + 1} of ${all.size}, $label, $detail"
                Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) { contentDescription = spoken }, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(label, style = if (hit) T.bold else T.body, color = if (hit) C.text else C.text2)
                    Text(detail, style = T.small, color = if (state == OrderStep.StepState.NO_MAIL) C.text3 else C.text2)
                }
            }
            if (next.isNotEmpty()) Text(next, style = T.small, color = C.text2, modifier = Modifier.semantics { contentDescription = "Next steps: " + next.removePrefix("Next: ") })
        }
    }
}
