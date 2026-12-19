package app.caboose.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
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
 * Trip expenses section: mail receipt offers with one-tap Add/Pick/Not these,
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
) {
    val ctx = LocalContext.current
    val told = remember(f.told) { FolderTold.of(f) }
    val items = remember(state) { FolderExpenses.items(state, ZoneId.systemDefault()) }
    var hidden by remember(f.id) { mutableStateOf(emptySet<String>()) }
    val zone = remember { ZoneId.systemDefault() }
    val offers = if (closed) emptyList() else told.receipts.filterNot { o ->
        o.key in hidden || state.trip?.let { FolderExpenses.covered(o, items, it, zone) } == true
    }
    if (offers.isEmpty() && items.isEmpty()) return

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
                if (!closed) TextAction("Add", C.accentText, "Add an expense", onAddExpense)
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
            OutlineButton("Share for an expense claim", Modifier.fillMaxWidth()) { sharingClaim = true }
        }
    }

    if (picking && offers.isNotEmpty()) {
        ReceiptPickSheet(offers, { picking = false }) { chosen ->
            picking = false
            if (chosen.isNotEmpty()) FolderDesk.word(ctx, f.id) { it.acceptReceipts(f.id, chosen) }
        }
    }

    if (sharingClaim) {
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
                val who = o.senderName.ifBlank { o.sender }
                val line = listOf(MailText.header(o.subject).ifBlank { who }, o.amount).filter { it.isNotBlank() }.joinToString(" - ")
                Text(line, style = T.body, color = C.text)
            }
            if (offers.size > 4) Text("And ${offers.size - 4} more", style = T.small, color = C.text2)
            val addLabel = when (offers.size) { 1 -> "Add"; 2 -> "Add both"; else -> "Add all" }
            if (bigText() || androidx.compose.ui.platform.LocalDensity.current.fontScale >= 1.5f) {
                Column(Modifier.offset(x = (-8).dp)) {
                    TextAction(addLabel, C.accentText) { if (!busy) onAddAll() }
                    if (offers.size > 1) TextAction("Pick", C.text) { if (!busy) onPick() }
                    TextAction("Not these", C.text2) { if (!busy) onDismiss() }
                }
            } else {
                Row(Modifier.offset(x = (-8).dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    TextAction(addLabel, C.accentText) { if (!busy) onAddAll() }
                    if (offers.size > 1) TextAction("Pick", C.text) { if (!busy) onPick() }
                    TextAction("Not these", C.text2) { if (!busy) onDismiss() }
                }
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
        val meta = listOf(item.paidWith, item.sourceLabel, item.duplicateNote).filter { it.isNotBlank() }.joinToString(" · ")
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

@Composable
private fun ReceiptPickSheet(offers: List<ReceiptOffer>, onClose: () -> Unit, onConfirm: (List<ReceiptOffer>) -> Unit) {
    var selected by rememberSaveable { mutableStateOf(offers.indices.toSet()) }
    PickSheet("Trip receipts", onClose) {
        offers.forEachIndexed { idx, o ->
            val on = idx in selected
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).toggleable(on, role = Role.Checkbox) {
                    selected = if (on) selected - idx else selected + idx
                }.padding(vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(MailText.header(o.subject).ifBlank { "Receipt" }, style = T.bold, color = C.text)
                    Text(listOf(o.senderName.ifBlank { o.sender }, o.amount).filter { it.isNotBlank() }.joinToString(" - "), style = T.small, color = C.text2)
                }
                Text(if (on) "Included" else "Skip", style = T.small, color = if (on) C.accentText else C.text2)
            }
        }
        PrimaryButton("Add selected", Modifier.fillMaxWidth(), enabled = selected.isNotEmpty()) {
            onConfirm(offers.filterIndexed { idx, _ -> idx in selected })
        }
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
                            val job = coroutineContext
                            val file = File(ShareFiles.folder(ctx, null), ChatText.fileName("${f.shown}-expenses") + ".pdf")
                            FolderExpenses.writeClaimPdf(ctx, f.shown, items, files, file, LocalDate.now()) { job.ensureActive() }
                            file
                        }
                        val kept = Kept(FileProvider.getUriForFile(ctx, ctx.packageName + ".files", out), out.name, ShareFiles.PDF)
                        if (!ShareFiles.start(ctx, ShareFiles.send(ctx, kept), true)) onSnack("No app on this phone can take it.")
                        onClose()
                    } catch (e: CancellationException) { throw e } catch (_: Exception) { fault = "Could not make the PDF." } finally { busy = false }
                }
            }
            OutlineButton("Share CSV", Modifier.fillMaxWidth()) {
                busy = true; fault = ""
                scope.launch {
                    try {
                        val csvText = FolderExpenses.csv(items)
                        val kept = withContext(Dispatchers.IO) {
                            ShareFiles.pass(ctx, ShareFiles.folder(ctx, null), ChatText.fileName("${f.shown}-expenses"), "text/csv") {
                                it.write(csvText.toByteArray(Charsets.UTF_8))
                            }
                        }
                        if (!ShareFiles.start(ctx, ShareFiles.send(ctx, kept), true)) onSnack("No app on this phone can take it.")
                        onClose()
                    } catch (e: CancellationException) { throw e } catch (_: Exception) { fault = "Could not make the CSV." } finally { busy = false }
                }
            }
        }
    }
}
