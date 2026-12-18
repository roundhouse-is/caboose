package app.caboose.shop

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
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
    var url by rememberSaveable(sheet) { mutableStateOf(sheet.draft?.url.orEmpty()) }
    var mark by rememberSaveable(sheet) { mutableStateOf(sheet.draft?.markCents?.takeIf { it >= 0 }?.let { ShopText.money(it).substringBefore('\u00A0') }.orEmpty()) }
    var draft by remember(sheet) { mutableStateOf(sheet.draft) }
    var fault by remember(sheet) { mutableStateOf("") }
    var reading by remember(sheet) { mutableStateOf(false) }
    ModalBottomSheet(onDismissRequest = onClose, sheetState = wholeSheet(), containerColor = C.bg, contentColor = C.text, shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().imePadding()) {
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                when {
                    fault.isNotEmpty() -> {
                        Display("Add a watch", 28)
                        val message = when (fault) {
                            ShopWatch.ROBOTS -> "Its site asks apps not to read it. Caboose cannot watch this page."
                            ShopWatch.NOPRICE -> "Caboose cannot read a price on this page yet."
                            else -> "Could not open this page."
                        }
                        Text(message, style = T.body, color = C.text, modifier = Told)
                    }
                    reading -> {
                        Display("Add a watch", 28)
                        TaskLine("Reading the page...")
                    }
                    draft != null -> {
                        val d = draft!!
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Display("A watch", 28)
                            Text("Draft", style = T.bold.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.ExtraBold), color = C.accentText)
                        }
                        Text(d.title, style = T.bold.copy(fontSize = 20.sp, lineHeight = 26.sp), color = C.text)
                        val price = d.price
                        Text("Today: ${ShopText.money(price.cents, price.currency)} at ${d.host}", style = T.body, color = C.text)
                        Text(if (price.deliveryCents >= 0) "Delivery: ${ShopText.money(price.deliveryCents, price.currency)}" else "Delivery not stated on the page", style = T.body, color = C.text)
                        Text(if (d.markCents >= 0) "Tell me when: it costs ${ShopText.money(d.markCents)} or less with delivery" else "Tell me when: it is the lowest Caboose has seen", style = T.body, color = C.text)
                        Text("Where Caboose looks: this page, once a day", style = T.body, color = C.text)
                        Text("Until: you stop it", style = T.body, color = C.text)
                    }
                    else -> {
                        Display("Add a watch", 28)
                        Text("Link to the product page", style = T.small, color = C.text2)
                        Field(url, "https://shop.example/product", label = "Link to the product page") { url = it.trim() }
                        Text("Tell me when it costs", style = T.small, color = C.text2)
                        Field(mark, "90 €", label = "Tell me when it costs") { mark = it.replace("\n", " ") }
                        Text("Leave empty to hear when it is the lowest Caboose has seen", style = T.small, color = C.text2)
                    }
                }
                Spacer(Modifier.height(4.dp))
            }
            Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                when {
                    fault.isNotEmpty() -> OutlineButton("Close", Modifier.fillMaxWidth(), onClick = onClose)
                    reading -> Unit
                    draft != null -> {
                        val d = draft!!
                        if (bigText()) {
                            PrimaryButton("Watch it", Modifier.fillMaxWidth()) { scope.launch { ShopWatchDraft.create(ctx, sheet.folderId, d); onClose() } }
                            OutlineButton("Cancel", Modifier.fillMaxWidth(), onClick = onClose)
                        } else ButtonPair {
                            OutlineButton("Cancel", onClick = onClose)
                            PrimaryButton("Watch it") { scope.launch { ShopWatchDraft.create(ctx, sheet.folderId, d); onClose() } }
                        }
                    }
                    else -> OutlineButton("Read the page", Modifier.fillMaxWidth(), enabled = url.isNotBlank(), onClick = {
                        reading = true; fault = ""
                        scope.launch {
                            when (val r = ShopWatchDraft.read(ctx, url, ShopText.cents(mark) ?: -1L)) {
                                is WatchRead.Draft -> { draft = r.draft }
                                is WatchRead.Fault -> { fault = r.fault }
                            }
                            reading = false
                        }
                    })
                }
            }
        }
    }
}

@Composable
internal fun ShopWatchesList(id: Long, closed: Boolean, page: ShopPage, watches: List<ShopWatch>, onSnack: (String) -> Unit) {
    if (closed && watches.isEmpty()) return
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val dao = remember { ShopDesk.dao(ctx) }
    Part("Watching") {
        Column {
            watches.forEachIndexed { i, w ->
                if (i > 0) Rule()
                WatchRow(w, onStop = { scope.launch { ShopWatchDraft.stop(ctx, w.id); onSnack("Stopped: ${w.title}") } }, onOpen = { ShopDesk.watchOpen.value = w.id })
            }
            if (watches.isNotEmpty()) Rule()
            Column(Modifier.padding(horizontal = 14.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (!closed) {
                    OutlineButton("Add a watch", Modifier.fillMaxWidth()) { ShopDesk.watchSheet.value = ShopDesk.WatchSheet(id) }
                    if (watches.isNotEmpty()) OutlineButton(if (page.paused) "Watch again" else "Pause all watches", Modifier.fillMaxWidth()) {
                        scope.launch { dao.setPaused(id, !page.paused); onSnack(if (page.paused) "Watches check again" else "All watches paused") }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun WatchRow(w: ShopWatch, onStop: () -> Unit, onOpen: () -> Unit) {
    val ctx = LocalContext.current
    val prices by remember(w.id) { ShopDesk.dao(ctx).pricesFlow(w.id) }.collectAsStateWithLifecycle(emptyList())
    val last = prices.lastOrNull()
    val menu = remember { mutableStateOf(false) }
    val faultLine = when (w.fault) {
        ShopWatch.ROBOTS -> "Its site asks apps not to read it. Not checked."
        ShopWatch.NOPRICE -> "Could not find the price on this page since ${ShopText.day(ShopText.dateMs(w.faultSince))}"
        ShopWatch.ANSWERED -> "The shop's page did not answer since ${ShopText.day(ShopText.dateMs(w.faultSince))}"
        else -> ""
    }
    Row(Modifier.fillMaxWidth().clip(CardShape).background(C.surface).border(2.dp, C.line, CardShape).combinedClickable(role = Role.Button, onClickLabel = "open", onLongClickLabel = "Stop watching", onLongClick = { menu.value = true }, onClick = onOpen).heightIn(min = 56.dp).padding(start = 14.dp, top = 10.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(w.title, style = T.bold, color = C.text)
            val now = last?.let { ShopText.money(ShopCheck.total(it.cents, it.deliveryCents), it.currency) + " now" + if (w.markCents >= 0) ". You said ${ShopText.money(w.markCents)}" else "" }
            if (now != null) Text(now, style = T.body, color = C.text)
            if (faultLine.isNotEmpty()) Text(faultLine, style = T.small, color = C.amberText)
            else if (w.checkedAt > 0) Text("Checked ${ShopText.clock(w.checkedAt)}", style = T.small, color = C.text2)
        }
        MoreMenu(listOf(MsgAction("Stop watching") { menu.value = false; onStop() }), C.text2, "More for ${w.title}", menu)
    }
}
