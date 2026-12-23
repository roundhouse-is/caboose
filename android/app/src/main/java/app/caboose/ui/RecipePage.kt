package app.caboose.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.caboose.data.AppLock
import app.caboose.folders.*
import kotlinx.coroutines.launch
import java.io.File
import java.time.LocalDate
import java.time.ZoneId

/** Your health, for the visit of a medical bill: the folder and the day of each of its appointments, as written. */
internal data class HealthLink(val folderId: Long, val appointments: List<Pair<Long, String>>)

/**
 * A folder drawn by its kept recipe, block by block, see docs/design/generated-folders.md. It has no summary and no Your turn on top unless
 * its recipe has them. Gives false when the recipe is missing, fails, or leaves nothing to draw: then the general folder is drawn.
 */
@Composable
internal fun RecipePage(
    f: Folder, state: FolderState, files: List<FolderFile>, today: LocalDate, closed: Boolean,
    onAddBill: () -> Unit, onOpenPaper: (paper: Long, medical: Boolean) -> Unit, onPay: (File?, String) -> Unit,
    papers: @Composable (showAdd: Boolean) -> Unit, mails: @Composable () -> Unit, work: @Composable () -> Unit = {},
    health: HealthLink? = null, onOpenFolder: (Long) -> Unit = {},
    startCase: Long? = null, startCancel: Boolean = false,
): Boolean {
    val ctx = LocalContext.current
    val recipe = remember(f.recipe) { Recipes.of(f.recipe) } ?: return false
    val zone = remember { ZoneId.systemDefault() }
    val cases = remember(state, today) { BillCases.of(state, zone, today) }
    // A folder that holds papers, mails or entries has found something, even when none of them gave a bill.
    val none = remember(state) { state.mails.isEmpty() && state.timeline.isEmpty() }
    val parts = remember(recipe, cases, today, none) { RecipeParts.of(recipe, cases, today, none) } ?: return false
    var opened by rememberSaveable(f.id) { mutableStateOf<Long?>(startCase) }
    LaunchedEffect(startCase) { if (startCase != null) opened = startCase }
    // The sections whose Show all was tapped, as "|key|".
    var all by rememberSaveable(f.id) { mutableStateOf("") }
    var month by rememberSaveable(f.id) { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(18.dp)) {
        for (p in parts) when (p) {
            is RecipeParts.Due -> Part("To pay next") { p.cases.forEachIndexed { i, c -> if (i > 0) Rule(); BillRow(c) { opened = c.id } } }
            is RecipeParts.Totals -> BillTotals.line(p.month)?.let { line -> Panel { Text(glue(line), Modifier.clickable(onClickLabel = "open the month", role = Role.Button) { month = true }
                .fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 14.dp, vertical = 14.dp), style = T.body, color = C.text) } }
            is RecipeParts.Bills -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val key = "|${p.section}|"
                val shown = if (key in all) p.cases else p.cases.take(p.show)
                Part(if (p.section.isEmpty()) "Bills" else BillSections.heading(p.section)) {
                    // Cases of one treatment stand under their visit line.
                    if (p.section == "medical") BillVisit.groups(shown, today).forEachIndexed { g, grp ->
                        if (g > 0) Rule()
                        grp.line?.let { Text(it, Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp), style = T.small.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Bold), color = C.text2) }
                        grp.cases.forEachIndexed { i, c -> if (i > 0) Rule(); BillRow(c) { opened = c.id } }
                    } else shown.forEachIndexed { i, c -> if (i > 0) Rule(); BillRow(c) { opened = c.id } }
                }
                if (shown.size < p.cases.size) OutlineButton("Show all (${p.cases.size})", Modifier.fillMaxWidth(), spoken = "Show all ${p.cases.size} bills of ${BillSections.heading(p.section)}") { all += key }
            }
            is RecipeParts.Subs -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val key = "|subs|"
                val shown = if (key in all) p.subs else p.subs.take(p.show)
                Part(BillSections.heading(BillSections.SUBSCRIPTIONS)) {
                    if (p.total.isNotEmpty()) {
                        Text(glue(p.total), Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 14.dp), style = T.body, color = C.text)
                        Rule()
                    }
                    shown.forEachIndexed { i, s -> if (i > 0) Rule(); SubRow(s, { opened = s.id }, onAddBill) }
                }
                if (shown.size < p.subs.size) OutlineButton("Show all (${p.subs.size})", Modifier.fillMaxWidth(), spoken = "Show all ${p.subs.size} subscriptions") { all += key }
            }
            RecipeParts.Empty -> Panel { Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("No bills yet", style = T.bold.copy(fontSize = 18.sp, lineHeight = 24.sp), color = C.text)
                Text("Scan a bill or add a photo or PDF of one.", style = T.body, color = C.text)
                if (!closed) PrimaryButton("Add a bill", Modifier.fillMaxWidth(), onClick = onAddBill)
            } }
            // What was asked comes before the papers, as on every folder page.
            RecipeParts.Papers -> { work(); papers(RecipeParts.Empty !in parts) }
            RecipeParts.Mails -> mails()
        }
        if (RecipeParts.Papers !in parts) work()
    }
    if (month) parts.firstNotNullOfOrNull { it as? RecipeParts.Totals }?.let { t ->
        MonthPage(t.month, onOpen = { opened = it; month = false }) { month = false }
    }
    cases.firstOrNull { it.id == opened }?.let { c ->
        val step = state.bills.firstOrNull { it.first.id == c.id }?.first
        val paper = step?.let { e -> state.mails.firstOrNull { it.id == e.sourceId } }
        CasePage(f, c, step, paper, state, today, closed, health, onOpenFolder, startCancel = startCancel && opened == c.id, onAddContract = onAddBill, onPaper = { p -> (c.section == "medical").let { m -> AppLockUi.unlocked(ctx, m) { onOpenPaper(p, m) } } }, onPay = {
            val file = paper?.takeIf { it.isPaper }?.let { p -> files.firstOrNull { it.id == p.file && p.file != 0L } }?.let { FolderFiles.file(ctx, it) }
            onPay(file?.takeIf { it.isFile }, paper?.text.orEmpty())
        }) { opened = null }
    }
    return true
}

/** A subscription row: name and what for, per month and per year, next charge and how to end it. */
@Composable
private fun SubRow(s: BillSubs.Sub, onOpen: () -> Unit, onAddContract: () -> Unit) {
    val spoken = buildString {
        append(s.displayName).append(". ")
        if (s.money.isNotEmpty()) append(s.money).append(". ")
        if (s.next.isNotEmpty()) append("Next charge ").append(s.next).append(". ")
        append(s.end).append(".")
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Column(Modifier.fillMaxWidth().clickable(onClickLabel = "open the subscription", role = Role.Button, onClick = onOpen)
            .semantics(mergeDescendants = true) { contentDescription = spoken }
            .heightIn(min = 56.dp).padding(horizontal = 14.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(s.displayName, style = T.bold, color = C.text)
            if (s.money.isNotEmpty()) Text(s.money, style = T.body, color = C.text)
            if (s.next.isNotEmpty()) Text("Next charge " + s.next.replace(' ', '\u00A0'), style = T.body, color = C.text2)
            Text(s.end, style = T.body, color = C.text)
        }
        if (s.end == "End date not known") OutlineButton("Add ${s.name} contract", Modifier.fillMaxWidth().padding(horizontal = 14.dp).padding(bottom = 12.dp)) { onAddContract() }
    }
}

/** One case of Your bills, read as one sentence. At the largest text the amount goes under the name, and the state under the amount. */
@Composable
private fun BillRow(c: BillCase, hint: Boolean = true, onOpen: () -> Unit) {
    val big = bigText()
    val showPayBy = c.payBy.isNotEmpty() && c.state != "Due today" && !c.state.startsWith("Due ")
    Column(Modifier.fillMaxWidth().clickable(onClickLabel = "open the bill", role = Role.Button, onClick = onOpen).semantics(mergeDescendants = true) { contentDescription = c.spoken + (if (c.compare != null) " May be the same bill. Compare." else "") }
        .heightIn(min = 56.dp).padding(horizontal = 14.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        if (big || c.amount.isEmpty()) {
            Text(c.name, style = T.bold, color = C.text)
            if (c.amount.isNotEmpty()) Text(glue(c.amount), style = T.bold, color = C.text)
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(c.name, style = T.bold, color = C.text, modifier = Modifier.weight(1f))
                Text(glue(c.amount), style = T.bold, color = C.text)
            }
        }
        CaseState(c)
        if (showPayBy) PayBy(c.payBy)
        c.compare?.takeIf { hint }?.let { Text("May be the same bill. Compare.", style = T.body, color = C.text2) }
    }
}

/** "Pay by Mon 28 Dec" with non-breaking spaces so the label and date stay together on one line. */
@Composable
private fun PayBy(payBy: String) {
    val label = "Pay by "
    val date = payBy.removePrefix(label).replace(' ', '\u00A0')
    if (!payBy.startsWith(label)) Text(payBy, style = T.body, color = C.text2)
    else Text("Pay\u00A0by\u00A0$date", style = T.body, color = C.text2)
}

/** The state in words, with its lamp before them. A state without a lamp has no dot. */
@Composable
private fun CaseState(c: BillCase) = Row(verticalAlignment = if (bigText()) Alignment.Top else Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    lampColor(c.lamp)?.let { Box(Modifier.padding(top = if (bigText()) 12.dp else 0.dp)) { Lamp(it, 10.dp) } }
    Text(c.state, style = T.body, color = C.text)
}

@Composable
private fun lampColor(l: app.caboose.folders.Lamp): Color? = when (l) {
    app.caboose.folders.Lamp.red -> C.accent
    app.caboose.folders.Lamp.amber -> C.amber
    app.caboose.folders.Lamp.green -> C.green
    app.caboose.folders.Lamp.none -> null
}

/** The page of one case: what is owed, to whom, from which paper, and Pay or Paid. Caboose's own page, so nothing here asks first. */
@Composable
private fun CasePage(f: Folder, c: BillCase, step: FolderEntry?, paper: FolderMail?, state: FolderState, today: LocalDate, closed: Boolean, health: HealthLink?, onOpenFolder: (Long) -> Unit, startCancel: Boolean = false, onAddContract: () -> Unit = {}, onPaper: (Long) -> Unit, onPay: () -> Unit, onBack: () -> Unit) {
    val ctx = LocalContext.current; val scope = rememberCoroutineScope(); val snack = remember { SnackbarHostState() }; val scroll = rememberScrollState()
    val sub = remember(c, today) { if (c.section == BillSections.SUBSCRIPTIONS) BillSubs.sub(c, today) else null }
    var cancelSheet by rememberSaveable(c.id) { mutableStateOf(startCancel && c.section == BillSections.SUBSCRIPTIONS && c.info.sub.cancelUrl.value.isEmpty()) }
    var cancelOpened by rememberSaveable(c.id) { mutableStateOf(false) }
    LaunchedEffect(startCancel, sub?.cancelUrl) {
        if (startCancel && sub != null && sub.cancelUrl.isNotEmpty() && !cancelOpened) { cancelOpened = true; openCancelPage(ctx, sub.cancelUrl) }
    }
    fun paid() { FolderDesk.word(ctx, f.id) { w ->
        val done = FolderCare(w).done(f.id, c.id) ?: return@word
        // Back to the top, where the state now says paid, under the receipt.
        scope.launch { scroll.animateScrollTo(0) }
        scope.launch { if (snack.offerUndo(ctx, "Marked paid")) FolderDesk.word(ctx, f.id) { it.untell(f.id, listOf(done)) } }
    } }
    var moving by rememberSaveable(c.id) { mutableStateOf(false) }
    var writing by rememberSaveable(c.id) { mutableStateOf(false) }
    fun move(key: String) {
        moving = false
        FolderDesk.word(ctx, f.id) { w ->
            val old = w.moveBill(f.id, c.id, key) ?: return@word
            // Back to the top, where the section now says where it went, under the receipt.
            scope.launch { scroll.animateScrollTo(0) }
            scope.launch { if (snack.offerUndo(ctx, "Moved to ${BillSections.heading(key)}")) FolderDesk.word(ctx, f.id) { it.undo(f.id, entries = listOf(old)) } }
        }
    }
    fun join(same: Boolean) {
        FolderDesk.word(ctx, f.id) { w ->
            val old = w.joinBill(f.id, c.id, same) ?: return@word
            scope.launch { scroll.animateScrollTo(0) }
            scope.launch { if (snack.offerUndo(ctx, if (same) "Joined to the bill" else "Kept apart")) FolderDesk.word(ctx, f.id) { it.undo(f.id, entries = listOf(old)) } }
        }
    }
    fun notPaid() {
        val done = step?.let { BillCases.paidBy(state, it) } ?: return
        FolderDesk.word(ctx, f.id) { w ->
            val old = w.takeOut(f.id, done.id)
            scope.launch { scroll.animateScrollTo(0) }
            scope.launch { if (snack.offerUndo(ctx, "Marked unpaid")) FolderDesk.word(ctx, f.id) { it.undo(f.id, entries = old) } }
        }
    }
    val earlierPaid = remember(state, c.papers, c.open) {
        if (!c.open || c.papers.size <= 1) null
        else c.papers.dropLast(1).firstNotNullOfOrNull { p -> state.bills.firstOrNull { it.first.id == p.step }?.first?.let { BillCases.paidBy(state, it) } }
    }
    val receiptMail = remember(state, c.paidProof) {
        c.paidProof?.takeIf { it.how == BillMail.HOW_MAIL && it.mail > 0L }?.let { proof -> state.mails.firstOrNull { it.id == proof.mail } }
            ?.takeIf { m -> c.papers.none { it.mail == m.id } }
    }
    fun notPaidAgain() {
        val done = earlierPaid ?: return
        FolderDesk.word(ctx, f.id) { w ->
            val old = w.takeOut(f.id, done.id)
            scope.launch { scroll.animateScrollTo(0) }
            scope.launch { if (snack.offerUndo(ctx, "Marked unpaid")) FolderDesk.word(ctx, f.id) { it.undo(f.id, entries = old) } }
        }
    }
    FullScreenDialog(C.bg, onBack) {
        Box(Modifier.fillMaxSize().background(C.bg).safeDrawingPadding()) { Column(Modifier.fillMaxSize()) {
            ScreenBar(c.name, calm = true, leading = { IconBtn(Ic.Back, "Back to Your bills", onClick = onBack) })
            Column(Modifier.weight(1f).verticalScroll(scroll).padding(16.dp)) {
                // The receipt stands in the page under the name, so it covers nothing and is seen with the state it changed.
                SnackbarHost(snack, Modifier.fillMaxWidth().padding(bottom = if (snack.currentSnackbarData != null) 8.dp else 0.dp)) { Snackbar(it, actionOnNewLine = bigText()) }
                Column(verticalArrangement = Arrangement.spacedBy(18.dp)) {
                Panel { Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    val debit = c.info.paper == BillPaper.DEBIT
                    val futureDebit = debit && c.paid?.let { it > today } == true
                    if (c.amount.isNotEmpty()) CaseLine(if (c.open || futureDebit) "Amount now" else "Amount paid") { Text(glue(c.amount), style = T.bold.copy(fontSize = 20.sp, lineHeight = 26.sp), color = C.text) }
                    if (debit) CaseLine("Taken on") {
                        Text(c.paid?.let { FolderBill.day(it, today).replace(' ', '\u00A0') } ?: "No pay-by day", style = T.body, color = C.text)
                        if (c.info.counted) Text("Counted from the date of the bill", style = T.small, color = C.text2)
                    } else if (!c.settledByPaper && (c.open || c.due != null)) CaseLine("Pay by") {
                        Text(c.due?.let { FolderBill.day(it, today).replace(' ', '\u00A0') } ?: "No pay-by day", style = T.body, color = C.text)
                        if (c.info.counted) Text("Counted from the date of the bill", style = T.small, color = C.text2)
                    }
                    CaseLine("State") { CaseState(c) }
                    if (c.again.isNotEmpty()) Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(c.again, style = T.body, color = C.text)
                        if (!closed) ButtonPair {
                            PrimaryButton("I paid, write to them") { writing = true }
                            if (earlierPaid != null) OutlineButton("Not paid after all") { notPaidAgain() }
                        }
                    }
                    if (c.sums.isNotEmpty()) CaseLine("Check the amount") { Text(glue(c.sums), style = T.bold, color = C.text) }
                    BillVisit.line(c.info, today)?.let { line -> CaseLine("Visit") { Text(line, style = T.body, color = C.text) } }
                    CaseLine("Section") {
                        Text(BillSections.heading(c.section), style = T.body, color = C.text)
                        if (c.how == BillSections.UNSURE) Text("Section not sure. Move it if it is wrong.", style = T.small, color = C.text2)
                    }
                } }
                if (sub != null) {
                    Part("Subscription") { Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        if (sub.what.isNotEmpty()) CaseLine("What for") { Text(sub.what.replaceFirstChar { if (it.isLowerCase()) it.titlecase(java.util.Locale.ENGLISH) else it.toString() }, style = T.body, color = C.text) }
                        if (sub.money.isNotEmpty()) CaseLine("Amount") { Text(sub.money, style = T.body, color = C.text) }
                        if (sub.next.isNotEmpty()) CaseLine("Next charge") { Text(sub.next.replace(' ', '\u00A0'), style = T.body, color = C.text) }
                        CaseLine("How to end it") { Text(sub.howToEnd, style = T.body, color = C.text) }
                        if (sub.ends.isNotEmpty()) CaseLine("Ends") { Text(sub.ends, style = T.body, color = C.text) }
                        listOf("Term" to sub.sub.term, "Notice period" to sub.sub.notice, "Renewal" to sub.sub.renewal).forEach { (label, cl) ->
                            if (cl.value.isNotEmpty()) CaseLine(label) {
                                Text(cl.value, style = T.body, color = C.text)
                                if (cl.quote.isNotEmpty()) Text(cl.quote, style = T.small, color = C.text2)
                            }
                        }
                    } }
                    if (!closed) Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlineButton("Write to cancel", Modifier.fillMaxWidth(), spoken = "Write to cancel ${c.name}") {
                            if (sub.cancelUrl.isNotEmpty()) openCancelPage(ctx, sub.cancelUrl) else cancelSheet = true
                        }
                        if (sub.end == "End date not known") OutlineButton("Add ${sub.name} contract", Modifier.fillMaxWidth()) { onAddContract() }
                    }
                    if (cancelSheet) CancelSubSheet(f.id, c.id, { cancelSheet = false }) { said -> cancelSheet = false; scope.launch { snack.showSnackbar(said) } }
                }
                c.compare?.let { cmp -> if (!closed) CompareView(cmp, today, ::join) }
                if (!closed) {
                    OutlineButton(if (moving) "Keep it here" else "Move to another section", Modifier.fillMaxWidth()) { moving = !moving }
                    if (moving) Part("Move to") {
                        BillSections.all.filter { it.key != c.section }.forEachIndexed { i, s ->
                            if (i > 0) Rule()
                            Box(Modifier.opens("move the bill to ${s.heading}") { move(s.key) }.heightIn(min = 56.dp).padding(horizontal = 14.dp, vertical = 12.dp), contentAlignment = Alignment.CenterStart) {
                                Text(s.heading, style = T.body, color = C.text)
                            }
                        }
                    }
                }
                // The visit is in Your health already: this links to it and holds no copy.
                val visit = health?.takeIf { c.section == "medical" && BillVisit.inHealth(c.info.treated, it.appointments) != null }
                if (visit != null) OutlineButton("See the visit in Your\u00A0health", Modifier.fillMaxWidth(), spoken = "See the visit in Your health") { onOpenFolder(visit.folderId) }
                val account = c.info.account.takeIf { !c.settledByPaper && it.isNotEmpty() }; val reference = c.info.reference.takeIf { !c.settledByPaper && it.isNotEmpty() }
                if (account != null || reference != null) Part(if (c.open) "Pay to" else "Paid to") {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        Text(c.paidTo.ifEmpty { c.name }, style = T.bold, color = C.text)
                        account?.let { a -> Copyable("Account", a.chunked(4).joinToString(" "), a, "Copy the account") }
                        reference?.let { r -> Copyable("Reference", r, r, "Copy the reference") }
                    }
                }
                // The rows of a medical case stay open; its paper opens only after the lock, as health papers do.
                val locked = c.section == "medical" && AppLock.revision.let { AppLock.applies(ctx) && AppLock.shut(ctx) }
                if (paper != null && locked) Part("Steps") {
                    Column(Modifier.opens("unlock to open the paper") { AppLockUi.ask(ctx, HealthWords.LOCK_REASON) { ok -> if (ok) AppLock.unlock(ctx) } }.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 14.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("Unlock to open the paper", style = T.bold, color = C.text)
                        Text("Papers of a medical bill are kept as safe as Your health.", style = T.small, color = C.text2)
                    }
                } else if (c.papers.size > 1 || receiptMail != null) Part("Steps") {
                    c.papers.forEachIndexed { i, p ->
                        val m = state.mails.firstOrNull { it.id == p.mail } ?: return@forEachIndexed
                        if (i > 0) Rule()
                        val dateText = p.day?.let { FolderBill.day(it, today) }
                        val amtText = listOf(p.info.amount, p.info.currency).filter(String::isNotEmpty).joinToString(" ").takeIf { it.isNotEmpty() }
                        val detail = glue(if (m.isPaper) listOfNotNull(dateText, amtText).joinToString(", ") else listOfNotNull(BillMail.stepMailSource(m), dateText, amtText).joinToString(", "))
                        Row(Modifier.opens(if (m.isPaper) "open the ${p.label} paper" else "open the ${p.label} mail") { onPaper(m.id) }.heightIn(min = 56.dp).padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(p.label, style = T.bold, color = C.text)
                                Text(detail, style = T.small, color = C.text2)
                            }
                            Image(rememberVectorPainter(Ic.Chevron), null, colorFilter = ColorFilter.tint(C.text3), modifier = Modifier.size(18.dp))
                        }
                    }
                    if (receiptMail != null) {
                        if (c.papers.isNotEmpty()) Rule()
                        val rDay = c.paid?.let { FolderBill.day(it, today) }
                        val detail = glue(listOfNotNull(BillMail.stepMailSource(receiptMail), rDay).joinToString(", "))
                        Row(Modifier.opens("open payment confirmation mail") { onPaper(receiptMail.id) }.heightIn(min = 56.dp).padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text("Payment confirmation", style = T.bold, color = C.text)
                                Text(detail, style = T.small, color = C.text2)
                            }
                            Image(rememberVectorPainter(Ic.Chevron), null, colorFilter = ColorFilter.tint(C.text3), modifier = Modifier.size(18.dp))
                        }
                    }
                } else if (paper != null) Part("Steps") {
                    Row(Modifier.opens(if (paper.isPaper) "open its paper" else "open its mail") { onPaper(paper.id) }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(paper.subject.ifBlank { "The bill" }, style = T.bold, color = C.text)
                            Text(if (paper.isPaper) PaperWords.from(paper) else BillMail.stepMailSource(paper), style = T.small, color = C.text2)
                        }
                        Image(rememberVectorPainter(Ic.Chevron), null, colorFilter = ColorFilter.tint(C.text3), modifier = Modifier.size(18.dp))
                    }
                }
                if (!closed) {
                    // Pay first at every size: side by side when both fit, else stacked full width. A settled paper has no payment action.
                    if (c.open) ButtonPair {
                        PrimaryButton("Pay", spoken = "Pay ${c.name}", onClick = onPay)
                        OutlineButton("Paid", spoken = "Paid, mark it paid") { paid() }
                    } else if (!c.settledByPaper) OutlineButton("Not paid after all", Modifier.fillMaxWidth()) { notPaid() }
                }
            }
            }
        }
        }
    }
    if (writing) {
        val mail = state.mails.filter { !it.isPaper && !it.own && it.id == paper?.id }.firstOrNull()
            ?: state.mails.lastOrNull { !it.isPaper && !it.own && c.papers.any { p -> p.mail == it.id } }
        val earlierProof = earlierPaid?.let(BillMail::paidOf)
        val earlierDay = earlierProof?.day?.takeIf { it.isNotEmpty() }?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
            ?: earlierPaid?.let { java.time.Instant.ofEpochMilli(it.at).atZone(java.time.ZoneId.systemDefault()).toLocalDate() }
        val draft = BillMail.paidDraft(c, earlierProof, earlierDay, mail?.sender.orEmpty(), today)
        BillPaidMailSheet(f.id, c.name, draft, mail?.account.orEmpty(), onClose = { writing = false }) { msg ->
            writing = false
            scope.launch { snack.showSnackbar(msg) }
        }
    }
}

/** Two papers side by side, and the question whether they are one bill. At the largest text they stand one above the other. */
@Composable
private fun CompareView(cmp: Compare, today: LocalDate, answer: (Boolean) -> Unit) {
    val big = bigText()
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Is this the same bill?", style = T.bold.copy(fontSize = 18.sp, lineHeight = 24.sp), color = C.text)
        if (cmp.why.isNotEmpty()) Text(glue(cmp.why), style = T.body, color = C.text)
        if (big) Column(verticalArrangement = Arrangement.spacedBy(12.dp)) { CompareSide("Earlier", cmp.there, today); CompareSide("This paper", cmp.here, today) }
        else Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) { Box(Modifier.weight(1f)) { CompareSide("Earlier", cmp.there, today) }; Box(Modifier.weight(1f)) { CompareSide("This paper", cmp.here, today) } }
        ButtonPair {
            PrimaryButton("Same bill", spoken = "These papers are the same bill") { answer(true) }
            OutlineButton("Not the same", spoken = "These papers are not the same bill") { answer(false) }
        }
    }
}

@Composable
private fun CompareSide(title: String, p: CasePaper, today: LocalDate) = Panel { Column(Modifier.fillMaxWidth().padding(14.dp).semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(6.dp)) {
    Text(title, style = T.small, color = C.text2)
    Text(p.label + (p.day?.let { ", " + FolderBill.day(it, today).replace(' ', '\u00A0') } ?: ""), style = T.bold, color = C.text)
    val amount = listOf(p.info.amount, p.info.currency).filter(String::isNotEmpty).joinToString("\u00A0")
    if (amount.isNotEmpty()) Text(amount, style = T.bold.copy(fontSize = 18.sp, lineHeight = 24.sp), color = C.text)
    p.info.number.takeIf { it.isNotEmpty() }?.let { Text("Number $it", style = T.body, color = C.text) }
    p.info.lines.forEach { l -> Text("${l.label.replaceFirstChar(Char::uppercase)} ${glue(l.amount)}", style = T.body, color = C.text) }
    p.info.due.takeIf { it.isNotEmpty() }?.let { d -> runCatching { LocalDate.parse(d) }.getOrNull()?.let { Text("Pay by " + FolderBill.day(it, today).replace(' ', '\u00A0'), style = T.body, color = C.text) } }
} }

/** Keeps a number with its currency and a sum's plus with the number before it, so that a line never breaks inside them. */
internal fun glue(s: String) = s.replace(Regex("(\\d) (EUR|USD|GBP|CHF)\\b"), "$1\u00A0$2").replace(" + ", "\u00A0+ ")

@Composable
private fun CaseLine(label: String, value: @Composable ColumnScope.() -> Unit) = Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(2.dp)) {
    Text(label, style = T.small, color = C.text2)
    value()
}

/** A value on its own line that wraps anywhere, with Copy under it. */
@Composable
private fun Copyable(label: String, shown: String, copied: String, spoken: String) {
    val ctx = LocalContext.current
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        CaseLine(label) { Text(shown, style = T.monoB.copy(fontSize = 16.sp, lineHeight = 23.sp), color = C.text) }
        OutlineButton("Copy", spoken = spoken) { copyText(ctx, copied) }
    }
}

/** The month of the line under To pay next: what is open, what was paid and what is not counted, each case a row that opens its page. */
@Composable
private fun MonthPage(m: BillTotals.Month, onOpen: (Long) -> Unit, onBack: () -> Unit) = FullScreenDialog(C.bg, onBack) {
    Box(Modifier.fillMaxSize().background(C.bg).safeDrawingPadding()) { Column(Modifier.fillMaxSize()) {
        ScreenBar(m.name, calm = true, leading = { IconBtn(Ic.Back, "Back to Your bills", onClick = onBack) })
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
            Text(BillTotals.body(m).orEmpty(), style = T.body, color = C.text)
            for ((title, cases) in listOf("To pay" to m.open, "Paid" to m.paid)) {
                val counted = cases.filter { c -> m.check.none { it.id == c.id } && m.waiting.none { it.id == c.id } }
                if (counted.isNotEmpty()) Part(title) { counted.forEachIndexed { i, c -> if (i > 0) Rule(); BillRow(c) { onOpen(c.id) } } }
            }
            if (m.check.isNotEmpty() || m.waiting.isNotEmpty()) Part(if (m.waiting.isEmpty()) "Not counted: check the amount" else "Not counted") {
                (m.check.map { it to false } + m.waiting.map { it to true }).forEachIndexed { i, (c, waits) ->
                    if (i > 0) Rule()
                    Column { BillRow(c, hint = !waits) { onOpen(c.id) }; if (waits) Text(BillTotals.WAITING, Modifier.padding(start = 14.dp, end = 14.dp, bottom = 12.dp), style = T.body, color = C.text) }
                }
            }
        }
    } }
}
