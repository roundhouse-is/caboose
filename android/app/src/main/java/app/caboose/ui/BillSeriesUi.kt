package app.caboose.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.caboose.folders.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.format.TextStyle
import java.util.Locale

/**
 * Detail screen for one recurring merchant series.
 * Shows the typical amount/range, estimated next date, category source, auto-pay toggle,
 * distinct invoices in the current month (with deltas) and older history, plus Split from series
 * and Not recurring with Undo.
 */
@Composable
internal fun SeriesPage(
    f: Folder,
    s: BillSeries.Series,
    today: LocalDate,
    covered: Set<Long>,
    closed: Boolean,
    snack: SnackbarHostState,
    scope: CoroutineScope,
    onAdd: () -> Unit,
    onOpenBill: (BillCase) -> Unit,
    onBack: () -> Unit,
) {
    val ctx = LocalContext.current
    val autoEvidence = when {
        s.autoPay && s.cases.any { it.info.paper == BillPaper.DEBIT } -> "Direct debit on paper"
        s.autoPay -> "Marked auto-pay by you"
        s.cases.any { it.info.paper == BillPaper.DEBIT } -> "Turned off by you"
        else -> "Manual payment"
    }
    val told = FolderTold.of(f)
    val category = BillCategories.resolve(s.newest, told.categoryOverrides, told.merchantCategories)
    val sub = BillSubs.sub(s.newest, today)
    val monthName = s.currentMonth?.month?.getDisplayName(TextStyle.FULL, Locale.ENGLISH).orEmpty()
    var pickingCat by remember { mutableStateOf(false) }

    fun updateTold(said: String, closeAfter: Boolean = false, change: (FolderTold) -> FolderTold) {
        val before = FolderTold.of(f)
        FolderDesk.word(ctx, f.id) { w ->
            FolderCare(w).tell(f.id, change)
            if (closeAfter) scope.launch { onBack() }
            scope.launch {
                if (snack.offerUndo(ctx, BillsPage.did(s.name, said))) {
                    FolderDesk.word(ctx, f.id) { back -> FolderCare(back).tell(f.id) { before } }
                }
            }
        }
    }

    fun splitBill(c: BillCase) {
        updateTold("Split ${c.amount} from series") { t ->
            t.copy(splitFromSeries = (t.splitFromSeries + c.id).distinct())
        }
    }

    fun toggleAutoPay() {
        val next = !s.autoPay
        val caseIds = s.cases.map { it.id }.toSet()
        updateTold(if (next) "Marked auto-pay" else "Turned auto-pay off") { t ->
            val onMerch = if (next) (t.autoPayMerchants + s.merchantKey).distinct() else t.autoPayMerchants - s.merchantKey
            val offMerch = if (next) t.autoPayOffMerchants - s.merchantKey else (t.autoPayOffMerchants + s.merchantKey).distinct()
            val onBills = if (next) t.autoPayBills else t.autoPayBills.filterNot { it in caseIds }
            val offBills = if (next) t.autoPayOffBills.filterNot { it in caseIds } else t.autoPayOffBills
            t.copy(autoPayMerchants = onMerch, autoPayOffMerchants = offMerch, autoPayBills = onBills, autoPayOffBills = offBills)
        }
    }

    fun markNotRecurring() {
        updateTold("Marked not recurring", closeAfter = true) { t ->
            t.copy(notRecurring = (t.notRecurring + s.merchantKey).distinct())
        }
    }

    Shown(s.name, onBack, actions = {
        if (!closed) SheetMoreMenu(
            listOf(
                MsgAction(if (s.autoPay) "Turn off auto-pay" else "This is auto-pay", note = autoEvidence) { toggleAutoPay() },
                MsgAction("Not recurring", note = "Bills stay under All bills") { markNotRecurring() },
            ),
            C.text,
            "More for ${s.name}",
            s.name,
        )
    }, snack = snack) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                glue(s.amountLine),
                style = T.bold.copy(fontSize = if (bigText()) 24.sp else 32.sp, fontWeight = FontWeight.ExtraBold, lineHeight = if (bigText()) 30.sp else 38.sp),
                color = C.text,
            )
            Text(glue(s.rangeLine), style = T.body, color = C.text2)
            s.nextEstimated?.let { next ->
                Text(days("Next ~${BillCases.short(next, today)} (est.)"), style = T.body, color = C.text)
            }
            if (s.largeJump) {
                LampLine("Higher than usual compared to recent bills", Lamp.amber)
            }
        }

        Panel {
            Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val hidden = BillCases.hidden(s.newest, covered)
                val fallback = if (hidden) "" else s.older.firstNotNullOfOrNull { old ->
                    if (BillCases.hidden(old, covered)) null else BillCategories.lineEvidence(old).ifEmpty { null }
                }.orEmpty()
                val catLine = BillCategories.sourceLine(category, s.newest, hidden = hidden, fallbackEvidence = fallback)
                Text("Category", style = T.small, color = C.text2)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(category.heading, style = T.bold, color = C.text)
                        if (catLine.isNotEmpty()) Text(catLine, style = T.small, color = C.text2)
                    }
                    if (!closed) TextAction("Change", C.text) { pickingCat = true }
                }
                Rule()
                Text("Auto-pay", style = T.small, color = C.text2)
                Text(autoEvidence, style = T.bold, color = C.text)
                if (!closed) {
                    OutlineButton(if (s.autoPay) "Turn off auto-pay" else "This is auto-pay", Modifier.fillMaxWidth()) {
                        toggleAutoPay()
                    }
                }
            }
        }

        if (s.newest.info.sub.notice.value.isNotEmpty() || s.newest.info.sub.term.value.isNotEmpty() || s.newest.info.sub.cancelBy.value.isNotEmpty()) {
            Titled("Contract") {
                Panel {
                    Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(days(sub.howToEnd), style = T.body, color = C.text)
                        if (sub.ends.isNotEmpty()) Text(days(sub.ends), style = T.small, color = C.text2)
                    }
                }
            }
        }

        if (s.currentMonthCases.isNotEmpty()) {
            val heading = if (monthName.isNotEmpty()) monthName else "Latest"
            val count = if (s.currentMonthCases.size > 1) "${s.currentMonthCases.size} invoices" else "1 invoice"
            Titled(heading, count) {
                Panel {
                    s.currentMonthCases.forEachIndexed { i, c ->
                        if (i > 0) Rule()
                        val prev = s.currentMonthCases.getOrNull(i + 1) ?: s.olderCases.firstOrNull()
                        val delta = BillSeries.deltaLine(c, prev)
                        Column(Modifier.fillMaxWidth()) {
                            BillRow(c, today, covered, about = true) { onOpenBill(c) }
                            if (delta.isNotEmpty() || (!closed && s.cases.size > 1)) {
                                Row(
                                    Modifier.fillMaxWidth().padding(horizontal = 14.dp).padding(bottom = 10.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Text(glue(delta), style = T.small, color = C.text2)
                                    if (!closed && s.cases.size > 1) {
                                        TextAction("Split from series", C.text2) { splitBill(c) }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        if (s.olderCases.isNotEmpty()) {
            Titled("Earlier", "${s.olderCases.size}") {
                Panel {
                    s.olderCases.forEachIndexed { i, c ->
                        if (i > 0) Rule()
                        BillRow(c, today, covered, about = true) { onOpenBill(c) }
                    }
                }
            }
        }

        if (!closed) {
            ButtonPair {
                OutlineButton("Not recurring") { markNotRecurring() }
                OutlineButton("Add bill or contract") { onAdd() }
            }
        }
    }
    if (pickingCat) PickSheet("Category", { pickingCat = false }) {
        BillCategories.shelves.filter { it.key != BillCategories.UNCATEGORISED && it.key != category.key }.forEach { shelf ->
            SheetRow(shelf.heading, "") {
                pickingCat = false
                updateTold("Category ${shelf.heading}") { t ->
                    t.copy(categoryOverrides = t.categoryOverrides + (s.merchantKey to shelf.key))
                }
            }
        }
    }
}
