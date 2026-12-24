package app.caboose.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import app.caboose.folders.*
import app.caboose.mail.MailText
import app.caboose.share.ChatText
import app.caboose.share.Kept
import app.caboose.share.ShareFiles
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * Trip expenses section: mail receipt offers with one-tap Not this/Not these/Pick/Add,
 * per-currency and per-day totals, Compare items requiring confirmation, and Share for an expense claim.
 */
@Composable
internal fun ExpensesPart(
    f: Folder,
    state: FolderState,
    files: List<FolderFile>,
    closed: Boolean,
    busy: Boolean,
    onAddExpense: () -> Unit,
    onFix: (FolderEntry) -> Unit,
    onSnack: (String) -> Unit,
    onSame: (FolderExpenses.Twin, Boolean) -> Unit = { _, _ -> },
    /** True for a receipt that is under the lock. */
    covered: (FolderFile) -> Boolean = { false },
) {
    val ctx = LocalContext.current
    val told = remember(f.told) { FolderTold.of(f) }
    val items = remember(state, told.movedSame) { FolderExpenses.items(state, ZoneId.systemDefault(), told.movedSame) }
    val twin = remember(items, closed) { if (closed) null else FolderExpenses.twins(items, told.movedSame).firstOrNull() }
    var hidden by remember(f.id) { mutableStateOf(emptySet<String>()) }
    val zone = remember { ZoneId.systemDefault() }
    val offers = if (closed) emptyList() else told.receipts.filterNot { o ->
        o.key in hidden || state.trip?.let { FolderExpenses.covered(o, items, it, zone) } == true
    }
    if (offers.isEmpty() && items.isEmpty()) return

    // The PDF of a claim holds the receipts.
    val asks = items.any { i -> files.firstOrNull { it.id == i.fileId }?.let(covered) == true }
    var picking by rememberSaveable { mutableStateOf(false) }
    var sharingClaim by rememberSaveable { mutableStateOf(false) }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (offers.isNotEmpty()) {
            ReceiptOffersCard(
                offers = offers,
                busy = busy,
                onAddAll = { FolderDesk.word(ctx, f.id) { it.acceptReceipts(f.id, offers) } },
                onPick = { picking = true },
                onDismiss = {
                    hidden = hidden + offers.map { it.key }
                    FolderDesk.word(ctx, f.id) { it.dismissReceipts(f.id, offers) }
                },
            )
        }
        if (items.isNotEmpty()) {
            val totals = remember(items) { FolderExpenses.totals(items) }
            val byDay = remember(items) { FolderExpenses.byDay(items) }
            val uncounted = remember(items) { items.count { it.needsCompare } }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Section("Expenses", Modifier.weight(1f))
                if (!closed) TextAction("Add", C.text, "Add an expense", onAddExpense)
            }
            Panel {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Total", style = T.small, color = C.text2)
                    if (totals.isEmpty()) {
                        Text("0.00", style = T.bold, color = C.text)
                    } else {
                        totals.forEach { t -> Text(t.shown, style = T.bold, color = C.text) }
                    }
                    if (uncounted > 0) {
                        Text(
                            if (uncounted == 1) "1 expense marked Compare is not counted until you check the amount."
                            else "$uncounted expenses marked Compare are not counted until you check them.",
                            style = T.small,
                            color = C.amberText,
                        )
                    }
                }
            }
            twin?.let { t -> SamePaymentCard(t) { yes -> onSame(t, yes) } }
            byDay.forEach { dayGroup ->
                val dayHeading = FolderTrip.on(dayGroup.day)
                val dayTotal = dayGroup.totals.joinToString(", ") { it.shown }
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (bigText() || androidx.compose.ui.platform.LocalDensity.current.fontScale >= 1.5f) {
                        Column(Modifier.semantics { heading() }, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(dayHeading, style = T.bold, color = C.text)
                            if (dayTotal.isNotEmpty()) Text(dayTotal, style = T.small, color = C.text2)
                        }
                    } else {
                        Row(Modifier.fillMaxWidth().semantics { heading() }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Text(dayHeading, style = T.bold, color = C.text, modifier = Modifier.weight(1f))
                            if (dayTotal.isNotEmpty()) Text(dayTotal, style = T.small, color = C.text2)
                        }
                    }
                    Panel {
                        dayGroup.items.forEachIndexed { i, item ->
                            if (i > 0) Rule()
                            ExpenseRow(item, closed, onFix)
                        }
                    }
                }
            }
            OutlineButton("Share for an expense claim", Modifier.fillMaxWidth()) { AppLockUi.unlocked(ctx, asks, PrivateWords.UNLOCK) { sharingClaim = true } }
        }
    }

    if (picking && offers.isNotEmpty()) {
        val pickerZone = remember(state) { receiptZone(state) }
        ReceiptPickSheet(offers, state.mails, pickerZone, { picking = false }) { chosen ->
            picking = false
            if (chosen.isNotEmpty()) FolderDesk.word(ctx, f.id) { it.acceptReceipts(f.id, chosen) }
        }
    }

    if (sharingClaim) AppLockUi.UnderLock(asks, { sharingClaim = false }) {
        ExpenseClaimShareSheet(f, items, files, onClose = { sharingClaim = false }, onSnack = onSnack)
    }
}

@Composable
private fun ReceiptOffersCard(
    offers: List<ReceiptOffer>,
    busy: Boolean,
    onAddAll: () -> Unit,
    onPick: () -> Unit,
    onDismiss: () -> Unit,
) {
    Panel(border = C.amber, fill = C.amberBg) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                if (offers.size == 1) "Receipt found from your trip days" else "${offers.size} receipts found from your trip days",
                style = T.bold,
                color = C.text,
            )
            offers.take(4).forEach { o ->
                val line = listOf(ReceiptPicker.title(o), MailText.header(o.amount).trim()).filter { it.isNotBlank() }.joinToString(", ")
                Text(line, style = T.body, color = C.text)
            }
            if (offers.size > 4) Text("And ${offers.size - 4} more", style = T.small, color = C.text2)
            val addLabel = when (offers.size) { 1 -> "Add"; 2 -> "Add both"; else -> "Add all" }
            val dismissLabel = if (offers.size == 1) "Not this" else "Not these"
            if (bigText() || androidx.compose.ui.platform.LocalDensity.current.fontScale >= 1.5f) {
                Column(Modifier.offset(x = (-8).dp)) {
                    TextAction(addLabel, C.accentText) { if (!busy) onAddAll() }
                    if (offers.size > 1) TextAction("Pick", C.text) { if (!busy) onPick() }
                    TextAction(dismissLabel, C.text2) { if (!busy) onDismiss() }
                }
            } else {
                Row(Modifier.offset(x = (-8).dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    TextAction(dismissLabel, C.text2) { if (!busy) onDismiss() }
                    if (offers.size > 1) TextAction("Pick", C.text) { if (!busy) onPick() }
                    TextAction(addLabel, C.accentText) { if (!busy) onAddAll() }
                }
            }
        }
    }
}

/** One question at a time, as about two papers of one bill. Both count until it is answered. */
@Composable
private fun SamePaymentCard(t: FolderExpenses.Twin, answer: (Boolean) -> Unit) {
    Panel(border = C.amber, fill = C.amberBg) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Is this the same payment?", style = T.bold, color = C.text, modifier = Modifier.semantics { heading() })
            for ((label, item) in listOf(t.typed.sourceLabel to t.typed, (if (t.read.isMail) "From a mail" else "From a receipt") to t.read)) {
                Column(Modifier.semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(label, style = T.small, color = C.text2)
                    Text(glue(item.line), style = T.body, color = C.text)
                }
            }
            ButtonPair {
                OutlineButton("Not the same", spoken = "These two are not the same payment") { answer(false) }
                PrimaryButton("Same payment", spoken = "These two are the same payment") { answer(true) }
            }
        }
    }
}

@Composable
private fun ExpenseRow(item: FolderExpenses.ExpenseItem, closed: Boolean, onFix: (FolderEntry) -> Unit) {
    val bodyMod = if (closed) Modifier.line() else Modifier.opens("edit expense") { onFix(item.entry) }
    val amountText = if (item.refund) "Money back: ${item.shown}" else item.shown
    Column(bodyMod, verticalArrangement = Arrangement.spacedBy(3.dp)) {
        if (bigText()) {
            Text(item.merchant.ifBlank { "Expense" }, style = T.bold, color = C.text)
            Text(amountText, style = T.bold, color = if (item.needsCompare) C.amberText else C.text)
        } else {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(item.merchant.ifBlank { "Expense" }, style = T.bold, color = C.text, modifier = Modifier.weight(1f))
                Text(amountText, style = T.bold, color = if (item.needsCompare) C.amberText else C.text)
            }
        }
        val meta = listOf(item.paidWith, item.sourceLabel.takeUnless { it.equals(item.merchant, ignoreCase = true) }.orEmpty(), item.duplicateNote).filter { it.isNotBlank() }.joinToString(" · ")
        if (meta.isNotBlank()) Text(meta, style = T.small, color = C.text2)
        if (item.needsCompare) {
            Text(
                if (item.otherAmount.isNotEmpty()) "Compare: server read ${item.shown}, photo shows ${item.otherAmount}"
                else "Compare: check the receipt amount",
                style = T.small.copy(fontWeight = FontWeight.Bold),
                color = C.amberText,
            )
            if (!closed) TextAction("Check the amount", C.accentText, "Check the amount for ${item.merchant}") { onFix(item.entry) }
        }
    }
}

private fun receiptZone(state: FolderState): ZoneId {
    val trip = state.trip ?: state.dayTrip ?: return ZoneId.systemDefault()
    val counts = LinkedHashMap<ZoneId, Int>()
    for (s in trip.stops) for (z in listOf(s.leg.from.zone, s.leg.to.zone)) {
        val id = Zones.of(z) ?: continue
        counts[id] = (counts[id] ?: 0) + 1
    }
    return counts.maxByOrNull { it.value }?.key ?: ZoneId.systemDefault()
}

private fun receiptMail(o: ReceiptOffer, mails: List<FolderMail>): FolderMail? {
    if (o.messageId.isNotBlank()) mails.firstOrNull { it.messageId == o.messageId }?.let { return it }
    return mails.firstOrNull { it.account == o.account && it.box == o.box && it.uid == o.uid }
}

private fun rawMailId(o: ReceiptOffer): String? {
    if (o.account.isBlank() || o.uid <= 0L) return null
    return "${o.account}-${if (o.box == "all") "a" else "i"}${o.uid}"
}

@Composable
private fun ReceiptPickSheet(offers: List<ReceiptOffer>, mails: List<FolderMail>, zone: ZoneId, onClose: () -> Unit, onConfirm: (List<ReceiptOffer>) -> Unit) {
    val ctx = LocalContext.current
    var selected by rememberSaveable { mutableStateOf(ReceiptPicker.defaultKeys(offers)) }
    var infos by remember { mutableStateOf<Map<String, ReceiptInfo>>(emptyMap()) }
    var fetching by remember { mutableStateOf(emptySet<String>()) }
    var detailKey by rememberSaveable { mutableStateOf<String?>(null) }
    val local = remember(offers, mails) {
        offers.mapNotNull { o -> receiptMail(o, mails)?.let { o.key to ReceiptPicker.read(MailText.clean(it.text)) } }.toMap()
    }
    val effective = remember(infos, local) { local + infos }
    LaunchedEffect(offers, local) {
        val missing = offers.filter { it.key !in local && it.key !in infos }
        if (missing.isEmpty()) return@LaunchedEffect
        fetching = fetching + missing.map { it.key }
        val got = withContext(Dispatchers.IO) {
            val work = FolderDesk.work(ctx)
            missing.mapNotNull { o ->
                val raw = rawMailId(o) ?: return@mapNotNull null
                val full = runCatching { work.mail(raw) }.getOrNull()?.second ?: return@mapNotNull null
                o.key to ReceiptPicker.read(MailText.clean(full.parsed.text))
            }.toMap()
        }
        infos = infos + got
        fetching = fetching - missing.map { it.key }.toSet()
    }
    val ordered = remember(offers, zone, effective) { ReceiptPicker.sorted(offers, zone, effective) }
    val detail = detailKey?.let { key -> ordered.firstOrNull { it.key == key } }
    if (detail == null) {
        PickSheet("Trip receipts", onClose) {
            Text(ReceiptPicker.INSTRUCTION, style = T.body, color = C.text)
            Panel {
                Column {
                    ordered.forEachIndexed { idx, o ->
                        if (idx > 0) Rule()
                        ReceiptPickRow(
                            o = o,
                            on = o.key in selected,
                            zone = zone,
                            info = effective[o.key] ?: ReceiptInfo(),
                            onOpen = { detailKey = o.key },
                            onToggle = { selected = if (o.key in selected) selected - o.key else selected + o.key },
                        )
                    }
                }
            }
            val ticked = ordered.filter { it.key in selected }
            Text(ReceiptPicker.total(ticked), style = T.bold, color = C.text, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            PrimaryButton("Add selected", Modifier.fillMaxWidth(), enabled = selected.isNotEmpty()) {
                onConfirm(ticked)
            }
        }
    } else {
        ReceiptDetailSheet(
            o = detail,
            zone = zone,
            info = effective[detail.key] ?: ReceiptInfo(),
            loading = detail.key in fetching,
            counted = detail.key in selected,
            onToggle = { selected = if (detail.key in selected) selected - detail.key else selected + detail.key },
            onClose = { detailKey = null },
        )
    }
}

@Composable
private fun ReceiptPickRow(o: ReceiptOffer, on: Boolean, zone: ZoneId, info: ReceiptInfo, onOpen: () -> Unit, onToggle: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            Modifier.weight(1f).heightIn(min = 56.dp).clip(RoundedCornerShape(8.dp))
                .clickable(onClickLabel = "Open", role = Role.Button, onClick = onOpen)
                .clearAndSetSemantics {
                    contentDescription = ReceiptPicker.spoken(o, zone, info)
                    role = Role.Button
                    onClick(label = "Open") { onOpen(); true }
                }
                .padding(start = 14.dp, top = 10.dp, bottom = 10.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(ReceiptPicker.title(o), style = T.bold, color = C.text)
            Text(ReceiptPicker.line(o, zone, info), style = T.small, color = C.text2)
        }
        Box(
            Modifier.size(48.dp)
                .toggleable(
                    value = on,
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    role = Role.Checkbox,
                    onValueChange = { onToggle() },
                )
                .clearAndSetSemantics {
                    contentDescription = ReceiptPicker.checkbox(on)
                    role = Role.Checkbox
                    toggleableState = ToggleableState(on)
                    onClick { onToggle(); true }
                },
            contentAlignment = Alignment.Center,
        ) {
            Checkbox(
                checked = on,
                onCheckedChange = null,
                colors = CheckboxDefaults.colors(checkedColor = C.text, checkmarkColor = C.bg, uncheckedColor = C.text2),
            )
        }
    }
}

@Composable
private fun ReceiptDetailSheet(o: ReceiptOffer, zone: ZoneId, info: ReceiptInfo, loading: Boolean, counted: Boolean, onToggle: () -> Unit, onClose: () -> Unit) {
    var showMail by remember(o.key) { mutableStateOf(false) }
    val d = ReceiptPicker.details(o, zone, info)
    PickSheet(if (showMail) "Mail" else "Receipt", if (showMail) ({ showMail = false }) else onClose) {
        if (showMail) {
            Text(d.subject, style = T.bold.copy(fontSize = 20.sp), color = C.text, modifier = Modifier.semantics { heading() })
            Text(listOf(d.sender, d.whenText).filter { it.isNotBlank() }.joinToString(", "), style = T.small, color = C.text2)
            Rule()
            Text(if (d.text.isNotBlank()) d.text else "This mail has no text.", style = T.body, color = C.text)
            OutlineButton("Back to the receipt", Modifier.fillMaxWidth()) { showMail = false }
        } else {
            Panel {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (d.merchant.isNotBlank()) DetailLine("Merchant", d.merchant)
                    DetailLine("Date and time", d.whenText)
                    DetailLine("Amount", d.amount)
                    if (d.place.isNotBlank()) DetailLine("Place", d.place)
                    DetailLine("Mail subject", d.subject)
                    DetailLine("Sender", d.sender)
                }
            }
            when {
                d.text.isNotBlank() -> Unit
                loading -> Text("Loading the mail", style = T.small, color = C.text2)
                else -> Text("The mail's text is not available.", style = T.small, color = C.text2)
            }
            OutlineButton(ReceiptPicker.OPEN_MAIL, Modifier.fillMaxWidth()) { showMail = true }
            SwitchRow(ReceiptPicker.CHOICE, counted) { onToggle() }
        }
    }
}

@Composable
private fun DetailLine(label: String, value: String) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(label, style = T.small, color = C.text2)
        Text(value, style = T.body, color = C.text)
    }
}

@Composable
private fun ExpenseClaimShareSheet(
    f: Folder,
    items: List<FolderExpenses.ExpenseItem>,
    files: List<FolderFile>,
    onClose: () -> Unit,
    onSnack: (String) -> Unit,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var fault by remember { mutableStateOf("") }
    PickSheet("Share for an expense claim", onClose) {
        Text("Includes totals by currency, every day's expenses, and numbered receipt attachments.", style = T.small, color = C.text2)
        if (fault.isNotEmpty()) Text(fault, style = T.small, color = C.amberText)
        if (busy) {
            TaskLine("Preparing expense claim")
        } else {
            PrimaryButton("Share PDF with receipts", Modifier.fillMaxWidth()) {
                busy = true; fault = ""
                scope.launch {
                    try {
                        val out = withContext(Dispatchers.IO) {
                            runCatching {
                                val job = coroutineContext
                                val file = File(ShareFiles.folder(ctx, null), ChatText.fileName("${f.shown}-expenses") + ".pdf")
                                try { FolderExpenses.writeClaimPdf(ctx, f.shown, items, files, file, LocalDate.now()) { job.ensureActive() }; file }
                                catch (e: Throwable) { file.delete(); throw e }
                            }.getOrElse { e -> if (e is CancellationException) throw e; null }
                        }
                        if (out == null) { fault = "Could not make the PDF."; return@launch }
                        val sent = ShareFiles.hand(ctx, make = {
                            Kept(FileProvider.getUriForFile(ctx, ctx.packageName + ".files", out), out.name, ShareFiles.PDF)
                        })
                        if (sent != ShareFiles.Sent.DONE) fault = sent.why else onClose()
                    } catch (e: CancellationException) { throw e } catch (_: Exception) { fault = ShareFiles.Sent.NO_FILE.why } finally { busy = false }
                }
            }
            OutlineButton("Share CSV", Modifier.fillMaxWidth()) {
                busy = true; fault = ""
                scope.launch {
                    try {
                        val csvText = FolderExpenses.csv(items)
                        val sent = ShareFiles.hand(ctx, make = {
                            ShareFiles.pass(ctx, ShareFiles.folder(ctx, null), ChatText.fileName("${f.shown}-expenses"), "text/csv") { it.write(csvText.toByteArray(Charsets.UTF_8)) }
                        })
                        if (sent != ShareFiles.Sent.DONE) fault = sent.why else onClose()
                    } catch (e: CancellationException) { throw e } catch (_: Exception) { fault = ShareFiles.Sent.NO_FILE.why } finally { busy = false }
                }
            }
        }
    }
}
