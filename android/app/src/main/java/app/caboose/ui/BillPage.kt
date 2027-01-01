package app.caboose.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.caboose.bills.BankApps
import app.caboose.bills.BillSay
import app.caboose.folders.*
import app.caboose.share.ShareFiles
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The page of one bill: what is owed and until when, the best way to pay it, other ways, and its papers. What is taken by itself has nothing to pay and says how to end it. */
@Composable
internal fun BillPage(f: Folder, c: BillCase, taken: BillsPage.Taken?, step: FolderEntry?, paper: FolderMail?, state: FolderState, files: List<FolderFile>, covered: Set<Long>, /** The papers that Make private is about, see [BillCases.papers]. */ papers: Set<Long>, today: LocalDate, closed: Boolean, health: HealthLink?, onOpenFolder: (Long) -> Unit, startCancel: Boolean = false, snack: SnackbarHostState, scope: CoroutineScope,
    onAddContract: () -> Unit, onOlder: () -> Unit, onPaper: (Long) -> Unit, onPay: () -> Unit, onBack: () -> Unit) {
    val ctx = LocalContext.current; val scroll = rememberScrollState()
    val sub = remember(c, taken, today) { taken?.sub ?: if (c.section == BillSections.SUBSCRIPTIONS) BillSubs.sub(c, today) else null }
    var cancelSheet by rememberSaveable(c.id) { mutableStateOf(startCancel && sub != null && sub.cancelUrl.isEmpty()) }
    var cancelOpened by rememberSaveable(c.id) { mutableStateOf(false) }
    LaunchedEffect(startCancel, sub?.cancelUrl) { if (startCancel && sub != null && sub.cancelUrl.isNotEmpty() && !cancelOpened) { cancelOpened = true; openCancelPage(ctx, sub.cancelUrl) } }
    var moving by rememberSaveable(c.id) { mutableStateOf(false) }
    var writing by rememberSaveable(c.id) { mutableStateOf(false) }
    var writingInsurer by rememberSaveable(c.id) { mutableStateOf(false) }
    var whoPays by rememberSaveable(c.id) { mutableStateOf(false) }
    var copying by rememberSaveable(c.id) { mutableStateOf(false) }
    var code by rememberSaveable(c.id) { mutableStateOf(false) }
    var asksPart by rememberSaveable(c.id) { mutableStateOf(false) }
    var asksCoin by rememberSaveable(c.id) { mutableStateOf(false) }
    var naming by rememberSaveable(c.id) { mutableStateOf(false) }
    val seen by remember { app.caboose.data.AppDb.get(ctx).bills().all() }.collectAsStateWithLifecycle(emptyList())
    /** Does what the person says of the bill, shows the top of the page where it is seen, and offers the way back. [word] gives null when there was nothing to change. */
    fun say(said: String, word: suspend (FolderWork) -> (suspend (FolderWork) -> Unit)?) = FolderDesk.word(ctx, f.id) { w ->
        val back = word(w) ?: return@word
        scope.launch { scroll.animateScrollTo(0) }
        scope.launch { if (snack.offerUndo(ctx, BillsPage.did(c.name, said))) FolderDesk.word(ctx, f.id) { back(it) } }
    }
    fun paid() { say("Marked paid") { w -> (if (c.unknown) w.oldPaid(f.id, setOf(c.id)) else listOfNotNull(FolderCare(w).done(f.id, c.id))).takeIf { it.isNotEmpty() }?.let { ids -> { x: FolderWork -> x.untell(f.id, ids) } } } }
    // The whole of what is left is no part, so that marks the bill paid.
    fun part(amount: String) { asksPart = false; if (BillTotals.cents(amount) == BillTotals.cents(c.info.amount)) paid() else say("$amount ${c.info.currency}".trim() + " marked paid") { w -> w.partBill(f.id, c.id, amount)?.let { old -> { x: FolderWork -> x.undo(f.id, entries = listOf(old)) } } } }
    fun coin(code: String) { asksCoin = false; say("Currency $code saved") { w -> w.fillBill(f.id, c.id, currency = code)?.let { old -> { x: FolderWork -> x.undo(f.id, entries = listOf(old)) } } } }
    fun partBack() = say("Payment taken back") { w -> w.partBack(f.id, c.id).takeIf { it.isNotEmpty() }?.let { old -> { x: FolderWork -> x.undo(f.id, entries = old) } } }
    fun owed() { say("Marked not paid yet") { w -> w.notPaidYet(f.id, c.id)?.let { old -> { x: FolderWork -> x.undo(f.id, entries = listOf(old)) } } } }
    fun move(key: String) { moving = false; say("Moved to ${BillSections.heading(key)}") { w -> w.moveBill(f.id, c.id, key).takeIf { it.isNotEmpty() }?.let { old -> { x: FolderWork -> x.undo(f.id, entries = old) } } } }
    // Both bills ask which of two accounts is right, since neither can be paid before.
    val asked = c.question
    fun join(same: Boolean) { say(if (same) "Joined to the bill" else "Kept apart") { w -> w.joinBill(f.id, asked?.step ?: c.id, same, asked?.there?.step ?: 0).takeIf { it.isNotEmpty() }?.let { old -> { x: FolderWork -> x.undo(f.id, entries = old) } } } }
    fun unpaid(done: FolderEntry) = say("Marked unpaid") { w -> w.unpaid(f.id, c, done).let { old -> { x: FolderWork -> x.undo(f.id, entries = old) } } }
    fun name(typed: String) { say(BillsPage.renamed(typed)) { w -> w.nameBill(f.id, c.id, typed).takeIf { it.isNotEmpty() }?.let { old -> { x: FolderWork -> x.undo(f.id, entries = old) } } } }
    // The bill is none any more, so its page closes.
    fun leave(word: suspend (FolderWork) -> Pair<List<FolderEntry>, String>) = FolderDesk.word(ctx, f.id) { w ->
        val (old, said) = word(w); if (old.isEmpty()) return@word
        scope.launch { onBack() }
        scope.launch { if (snack.offerUndo(ctx, BillsPage.did(c.name, said))) FolderDesk.word(ctx, f.id) { it.undo(f.id, entries = old) } }
    }
    fun sent() = leave { w -> w.sentBill(f.id, c.id, sent = true) to BillVendor.receipt("Kept under Invoices you sent", w.others(f.id, c.id), FolderBill.who(c.info.payee)) }
    fun answerShare(mode: String, amount: String) = say(when (mode) {
        FolderBill.SHARE_NONE -> "Insurer pays the whole bill"
        FolderBill.SHARE_ALL -> "You pay the whole bill"
        else -> "Your part set to ${BillTotals.shown(amount, c.info.currency)}"
    }) { w -> w.answerShare(f.id, c.id, mode, amount)?.let { old -> { x: FolderWork -> x.undo(f.id, entries = listOf(old)) } } }
    fun gotRefund() = say("Got the refund") { w -> w.refundReceived(f.id, c.id, received = true)?.let { old -> { x: FolderWork -> x.undo(f.id, entries = listOf(old)) } } }
    fun notBill() = leave { w -> w.notBill(f.id, c.id) to NOT_A_BILL }
    fun takeBack() = say(BillVendor.TOOK_BACK) { w -> w.takeBack(f.id, c.id).takeIf { it.isNotEmpty() }?.let { old -> { x: FolderWork -> x.undo(f.id, entries = old) } } }
    val vendor = FolderBill.who(c.info.payee); val answer = BillVendor.note(c.info, vendor)
    val told = remember(f.told) { FolderTold.of(f) }
    val mk = remember(c) { BillSections.merchantKey(c.read) }
    val category = remember(c, told.categoryOverrides, told.merchantCategories) { BillCategories.resolve(c, told.categoryOverrides, told.merchantCategories) }
    val isAutoPay = remember(c, told.autoPayMerchants, told.autoPayBills, told.autoPayOffMerchants, told.autoPayOffBills) {
        BillSeries.isAutoPay(c, told.autoPayMerchants.toSet(), told.autoPayBills.toSet(), told.autoPayOffMerchants.toSet(), told.autoPayOffBills.toSet())
    }
    var pickingCat by rememberSaveable(c.id) { mutableStateOf(false) }
    fun setCategory(key: String) {
        pickingCat = false
        val before = told
        FolderDesk.word(ctx, f.id) { w ->
            FolderCare(w).tell(f.id) { t -> t.copy(categoryOverrides = t.categoryOverrides + (mk to key)) }
            scope.launch {
                if (snack.offerUndo(ctx, BillsPage.did(c.name, "Category ${BillCategories.heading(key)}"))) {
                    FolderDesk.word(ctx, f.id) { back -> FolderCare(back).tell(f.id) { before } }
                }
            }
        }
    }
    fun toggleAutoPay() {
        val before = told
        val next = !isAutoPay
        FolderDesk.word(ctx, f.id) { w ->
            FolderCare(w).tell(f.id) { t ->
                val idsOn = if (next) (t.autoPayBills + c.id).distinct() else t.autoPayBills - c.id
                val idsOff = if (next) t.autoPayOffBills - c.id else (t.autoPayOffBills + c.id).distinct()
                t.copy(autoPayBills = idsOn, autoPayOffBills = idsOff)
            }
            scope.launch {
                if (snack.offerUndo(ctx, BillsPage.did(c.name, if (next) "Marked auto-pay" else "Turned auto-pay off"))) {
                    FolderDesk.word(ctx, f.id) { back -> FolderCare(back).tell(f.id) { before } }
                }
            }
        }
    }
    val earlierPaid = c.earlier
    val receiptMail = remember(state, c.paidProof) {
        c.paidProof?.takeIf { it.how == BillMail.HOW_MAIL && it.mail > 0L }?.let { proof -> state.mails.firstOrNull { it.id == proof.mail } }?.takeIf { m -> c.papers.none { it.mail == m.id } }
    }
    val hidden = BillCases.hidden(c, covered)
    val locked = lockHides(hidden)
    fun openWhoPays() = AppLockUi.unlocked(ctx, hidden, PrivateWords.UNLOCK) { whoPays = true }
    fun openWriteInsurer() = AppLockUi.unlocked(ctx, hidden, PrivateWords.UNLOCK) { writingInsurer = true }
    // The rows of a bill stay open; a private paper of it, or one of a medical bill, opens only after the lock.
    val listed = (listOfNotNull(receiptMail?.id) + c.papers.map { it.mail }).filter { it > 0L }.ifEmpty { listOfNotNull(paper?.id) }
    val look = paperPage(listed, covered)
    val ways = remember(c) { BillsPage.ways(c) }
    fun openPaper() { (c.current?.mail ?: paper?.id)?.let(onPaper) }
    fun go(w: BillsPage.Way) { when (w) {
        BillsPage.Way.UPI -> BillsPage.upi(c.info)?.let { (link, _) -> if (!BankApps.openPublic(ctx, link)) scope.launch { snack.showSnackbar("No app on this phone takes UPI payments.") } }
        BillsPage.Way.BANK -> onPay()
        BillsPage.Way.PAGE -> ShareFiles.startOrSay(ctx, Intent(Intent.ACTION_VIEW, Uri.parse(c.info.link)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), false)
        BillsPage.Way.CODE -> code = true
        BillsPage.Way.COPY -> copying = true
        BillsPage.Way.PAPER -> openPaper()
    } }
    // A page of bills has no list of papers, so the word about those of this bill is said here.
    val privacy = rememberPrivacy { snack.offerUndo(ctx, it) }
    val own = state.papers.filter { it.id in papers }
    Shown(c.name, onBack, actions = {
        if (!closed) SheetMoreMenu(listOfNotNull(if (BillsPage.nameless(c)) null else MsgAction("Change the name", note = "Now ${c.name}") { naming = true; scope.launch { scroll.animateScrollTo(0) } },
            MsgAction("Move to another section", note = "Now under ${BillSections.heading(c.section)}") { moving = true },
            if (answer.isEmpty()) null else MsgAction(BillVendor.TAKE_BACK, note = answer) { takeBack() },
            BillCases.word(state, c)?.let { word -> MsgAction("Not paid after all", note = "It goes back to the bills to pay") { unpaid(word) } },
            if (c.said.isEmpty()) null else MsgAction("Take back the part you paid", note = "You said ${BillTotals.text(BillTotals.Money(c.info.currency, c.said.sumOf { it.cents }))}") { partBack() },
            if (c.info.isRefundCase && c.info.refundState == FolderBill.REFUND_RECEIVED) MsgAction("Mark refund waiting", note = "Moves back to Waiting") { say("Refund marked waiting") { w -> w.refundReceived(f.id, c.id, received = false)?.let { old -> { x: FolderWork -> x.undo(f.id, entries = listOf(old)) } } } } else null,
            MsgAction("I sent this invoice", note = "Somebody else pays it, so it is no bill of yours") { sent() },
            MsgAction("Not a bill", note = "It leaves your bills and the sums") { notBill() },
            if (own.isEmpty()) null else privacy.action(own.any { it.id in covered }) { own.mapNotNull { PrivatePapers.key(ctx, it, files) }.distinctBy { it.hash } }), C.text, "More for this bill", c.name)
    }, scroll = scroll, snack = snack) {
        val debit = c.info.paper == BillPaper.DEBIT && isAutoPay
        val insurerInfo = hasInsurerInfo(c)
        val split = c.info.isSplitShare
        val unstated = c.info.unstatedShare
        val insurerAll = c.info.isInsurerPaysAll
        val refundCase = c.info.isRefundCase
        val insRem = c.insurerReminder
        if (insurerInfo) {
            val statusLabel = when {
                refundCase -> if (c.info.refundState == FolderBill.REFUND_RECEIVED) "Refund received" else "Paid full - Refund expected"
                insRem != null -> "Insurer's turn"
                insurerAll -> "Insurer pays"
                unstated -> "Check share"
                c.info.shareCurrencyMismatch -> "Check share"
                split -> "Stated share"
                else -> "Insurer involved"
            }
            if (bigText()) {
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(statusLabel, style = T.small.copy(fontWeight = FontWeight.Bold), color = C.text2)
                    WhoPaysPill(label = if (refundCase) "Refund" else "Who pays") { openWhoPays() }
                }
            } else {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(
                        statusLabel,
                        style = T.small.copy(fontWeight = FontWeight.Bold),
                        color = C.text2,
                        modifier = Modifier.weight(1f).padding(end = 8.dp).padding(top = 14.dp),
                    )
                    WhoPaysPill(label = if (refundCase) "Refund" else "Who pays") { openWhoPays() }
                }
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (split) Text("Your part", style = T.small, color = C.text2)
            else if (refundCase) Text("Cash paid", style = T.small, color = C.text2)
            else if (unstated) Text("Whole bill · ${glue(BillTotals.shown(c.info.wholeBill, c.info.currency))}", style = T.bold, color = C.text)
            if (!unstated && c.info.payableAmount.isNotEmpty()) BigMoney(c, if (debit) when (c.info.sub.billing) { BillSubs.MONTH -> " a month"; BillSubs.YEAR -> " a year"; else -> "" } else "")
            if (split) {
                Text(glue(BillCases.splitLine(c.info)), style = T.body, color = C.text)
                val ownerCents = BillTotals.cents(c.info.ownerShare)
                val totalCents = BillTotals.cents(c.info.wholeBill)
                val rest = c.info.insurerRest
                if (ownerCents != null && totalCents != null && rest.isNotEmpty()) {
                    SplitBar(
                        ownerCents = ownerCents,
                        totalCents = totalCents,
                        ownerLabel = "You: ${BillTotals.shown(c.info.ownerShare, c.info.ownerShareCurrency)}",
                        insurerLabel = "Insurer: ${BillTotals.shown(rest, c.info.currency)} (not your debt)",
                    )
                }
            }
            if (split && !c.open && insRem == null && c.info.insurerRest.isNotEmpty()) {
                val restShown = glue(BillTotals.shown(c.info.insurerRest, c.info.currency))
                Text("Rest: insurer ($restShown, not your debt)", style = T.small, color = C.text2)
            }
            if (insurerAll) Text(glue(BillCases.insurerAllLine(c.info)), style = T.body, color = C.text)
            if (c.partly.isNotEmpty() && !split) Text(glue(c.partly), style = T.bold, color = C.text)
            BillsPage.about(c, today, locked).takeIf { it.isNotEmpty() }?.let { Text(it, style = T.body, color = C.text) }
            if (!insurerAll && !refundCase) {
                if (insRem != null) {
                    val paidDay = c.paid?.let { BillCases.short(it, today) }
                    val closedLine = if (insRem.shareInfo.isInsurerPaysAll) "0.00 ${insRem.currency} yours · nothing left open."
                        else if (paidDay != null) "Your part paid · $paidDay · 0.00 ${insRem.currency} left for you."
                        else "Your part paid · 0.00 ${insRem.currency} left for you."
                    LampLine(closedLine, Lamp.green)
                } else {
                    LampLine(if (debit) c.paid?.let { "${if (it < today) "Taken" else "Will be taken"} from your account on ${FolderBill.day(it, today)}" } ?: "Taken from your account" else BillsPage.line(c), BillsPage.lamp(c))
                }
            }
            val proofMethod = c.info.paymentMethod.ifEmpty { if (debit) "SEPA debit" else "" }
            if (proofMethod.isNotEmpty()) Text(glue(if (debit) "Direct debit · $proofMethod" else if (!c.open) "Paid via $proofMethod" else "Method: $proofMethod"), style = T.small, color = C.text2)
            for (l in listOf(BillsPage.named(c.info), if (insRem == null) BillsPage.parts(c) else "", BillsPage.typed(c.info), BillVendor.line(c.info, vendor), if (c.info.counted) "The day is counted from the date of the bill." else "", if (insRem == null) c.sums else "",
                if (c.paidTo.isNotEmpty()) "Paid to ${c.paidTo}" else "", if (c.how == BillSections.UNSURE) "Section not sure: ${BillSections.heading(c.section)}. Move it if it is wrong." else "")) if (l.isNotEmpty()) Text(glue(l), style = T.small, color = C.text2)
        }
        if (refundCase) {
            RefundPanel(
                c = c,
                locked = locked,
                closed = closed,
                today = today,
                onGotRefund = ::gotRefund,
                onWriteInsurer = ::openWriteInsurer,
            )
        }
        if (insRem != null) {
            InsurerReminderPanel(
                c = c,
                r = insRem,
                closed = closed,
                today = today,
                onWriteInsurer = ::openWriteInsurer,
                onCheckReminder = { insRem.paper.id.let { stepId -> c.papers.firstOrNull { it.step == stepId }?.mail ?: paper?.id }?.let(onPaper) },
            )
        }
        if (!closed && unstated) {
            SharePromptCard(c, ::answerShare)
        }
        if (!closed && c.info.shareCurrencyMismatch) {
            Panel(border = C.amber) {
                Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    LampLine("Whole bill and your share use different currencies. Nothing was subtracted.", Lamp.amber)
                    Text("Whole bill: ${glue(BillTotals.shown(c.info.wholeBill, c.info.currency))}", style = T.body, color = C.text)
                    Text("Stated share: ${glue(BillTotals.shown(c.info.ownerShare, c.info.ownerShareCurrency))}", style = T.body, color = C.text)
                    OutlineButton("Check who pays", Modifier.fillMaxWidth()) { openWhoPays() }
                    OutlineButton("Pay", Modifier.fillMaxWidth(), enabled = false) {}
                }
            }
        }
        if (!locked) Panel {
            Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val catLine = BillCategories.sourceLine(category, c, hidden = BillCases.hidden(c, covered))
                Text("Category", style = T.small, color = C.text2)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(category.heading, style = T.bold, color = C.text)
                        if (catLine.isNotEmpty()) Text(catLine, style = T.small, color = C.text2)
                    }
                    if (!closed && mk.isNotEmpty()) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (category.key == BillCategories.UNCATEGORISED && !category.delicate) {
                            TextAction("Look up", C.text) {
                                scope.launch {
                                    when (val r = MerchantLookup.runForBill(ctx, f.id, c, state.let { BillCases.of(it, ZoneId.systemDefault(), today, told.autoPayMerchants.toSet(), told.autoPayBills.toSet(), told.autoPayOffMerchants.toSet(), told.autoPayOffBills.toSet()) }, userTapped = true)) {
                                        is MerchantLookup.Outcome.Found -> snack.showSnackbar("${c.name}: ${BillCategories.heading(r.key)} (${r.source})")
                                        MerchantLookup.Outcome.DelicateBlocked -> snack.showSnackbar("Kept on this phone.")
                                        else -> snack.showSnackbar("Could not identify ${c.name}. Use Change.")
                                    }
                                }
                            }
                        }
                        TextAction("Change", C.text) { pickingCat = true }
                    }
                }
                if (!closed) {
                    Rule()
                    OutlineButton(if (isAutoPay) "Turn off auto-pay" else "This is auto-pay", Modifier.fillMaxWidth()) { toggleAutoPay() }
                }
            }
        }
        if (!closed) NamePart(c, naming, { naming = it }, ::name)
        if (!closed && c.info.currency.isEmpty() && BillTotals.cents(c.info.amount) != null) {
            if (asksCoin) WordField("Which currency is it?", c.info.currency, "The currency, three letters", { n -> n.filter(Char::isLetter).take(3).uppercase() }, { it.length == 3 }, { asksCoin = false }, ::coin)
            else OutlineButton("Add the currency", Modifier.fillMaxWidth()) { asksCoin = true }
        }
        if (debit) Text("Nothing to do", style = headText(), color = C.text)
        val warn = if (c.open) BillsPage.noPay(c.info) else ""
        if (warn.isNotEmpty()) Text(warn, style = T.bold, color = C.text)
        // A card in a chat waits for this answer, so it can be given in a closed folder too.
        asked?.let { cmp -> CompareView(cmp, BillCases.why(cmp, paperPage(listOf(cmp.here.mail, cmp.there.mail), covered).shut), today, onPaper, ::join) }
        if (!closed && c.waits.isNotEmpty()) LampLine(c.waits, Lamp.amber)
        if (c.newAccount.isNotEmpty()) LampLine(c.newAccount, Lamp.amber)
        if (c.again.isNotEmpty()) Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(c.again, style = T.body, color = C.text)
            if (!closed) ButtonPair {
                if (earlierPaid != null) OutlineButton("Not paid after all") { unpaid(earlierPaid) }
                PrimaryButton("I paid, write to them") { writing = true }
            }
        }
        // Nobody knows whether it is paid, so that is the question, and how to pay it comes after the answer.
        if (!closed && c.unknown && !unstated && !c.info.shareCurrencyMismatch) Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            // While two papers are compared, that question is the main one.
            if (asked != null) OutlineButton("I paid it", Modifier.fillMaxWidth()) { paid() } else PrimaryButton("I paid it", Modifier.fillMaxWidth()) { paid() }
            OutlineButton("Not paid yet", Modifier.fillMaxWidth()) { owed() }
        } else if (!closed && c.open && !unstated && !c.info.shareCurrencyMismatch && !insurerAll && !refundCase && insRem == null) Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            // While two papers are compared or a sender asks again, that question is the main one.
            val main = ways.firstOrNull(); val quiet = asked != null || c.again.isNotEmpty()
            val ownerShown = glue(c.amount)
            val mainLabel = if (split && main == BillsPage.Way.BANK) "Pay $ownerShown" else main?.let(::wayName).orEmpty()
            if (main != null) { if (quiet) OutlineButton(mainLabel, Modifier.fillMaxWidth()) { go(main) } else PrimaryButton(mainLabel, Modifier.fillMaxWidth()) { go(main) } }
            if (asksPart) PartField(c, { asksPart = false }, ::part)
            else if (split) OutlineButton("I paid $ownerShown", Modifier.fillMaxWidth()) { paid() }
            else if (BillTotals.cents(c.info.amount) == null) OutlineButton("I paid it", Modifier.fillMaxWidth()) { paid() }
            else ButtonPair { OutlineButton("I paid it") { paid() }; OutlineButton("I paid a part") { asksPart = true } }
            main?.let { if (split && it == BillsPage.Way.BANK) "Opens your bank app with $ownerShown. Never pays by itself." else wayHint(it, c) }?.let { Text(it, style = T.small, color = C.text2) }
        }
        if (!locked) BillVisit.line(c.info, today)?.let { Text(it, style = T.body, color = C.text) }
        // The visit is in Your health already: this links to it and holds no copy.
        val visit = health?.takeIf { c.section == "medical" && BillVisit.inHealth(c.info.treated, it.appointments) != null }
        if (visit != null) Panel { GoRow("See the visit in Your health") { onOpenFolder(visit.folderId) } }
        val others = if (c.unknown) emptyList() else ways.drop(1)
        if (!closed && others.isNotEmpty()) Titled("Other ways") { Panel { others.forEachIndexed { i, w -> if (i > 0) Rule(); GoRow(if (w == BillsPage.Way.PAGE) "Pay on their page" else wayName(w), when (w) { BillsPage.Way.PAGE -> hostLine(c); BillsPage.Way.CODE -> "To scan it with another phone"; BillsPage.Way.COPY -> "Account, reference, amount"; else -> "" }) { go(w) } } } }
        if (!closed && c.open && !c.unknown && ways.firstOrNull() == BillsPage.Way.PAGE && c.info.reference.isNotEmpty()) Titled("Their page may ask for") { Panel { CopyRow(c.info.reference, "Reference") } }
        if (sub != null && !closed) EndPart(sub, debit, look.words, onAddContract) { if (sub.cancelUrl.isNotEmpty()) openCancelPage(ctx, sub.cancelUrl) else cancelSheet = true }
        if (c.papers.isNotEmpty() || receiptMail != null || taken?.older?.isNotEmpty() == true) Titled("Papers") { Panel {
            var n = 0
            if (look.unlock) { n++; UnlockRow("Unlock to open the papers") }
            else { receiptMail?.let { m -> n++; GoRow("Payment confirmation" + c.paid?.let { " of ${FolderBill.day(it, today)}" }.orEmpty(), if (m.id in look.shut) PrivateWords.PRIVATE else BillMail.stepMailSource(m)) { onPaper(m.id) } }
            c.papers.reversed().forEach { p -> val m = state.mails.firstOrNull { it.id == p.mail } ?: return@forEach
                if (n++ > 0) Rule()
                GoRow(BillsPage.paperTitle(p, !m.isPaper, today), if (m.id in look.shut) PrivateWords.PRIVATE else if (m.isPaper) paperLine(m, files.firstOrNull { it.id == m.file && m.file != 0L }) else BillsPage.IN_MAIL, if (m.isPaper) "open its paper" else "open its mail") { onPaper(m.id) } } }
            taken?.older?.takeIf { it.isNotEmpty() }?.let { if (n > 0) Rule(); GoRow(if (it.size == 1) "1 older bill" else "${it.size} older bills") { onOlder() } }
        } }
    }
    if (moving) PickSheet("Move to", { moving = false }) { BillSections.all.filter { it.key != c.section }.forEach { s -> SheetRow(s.heading, "") { move(s.key) } } }
    if (pickingCat) PickSheet("Category", { pickingCat = false }) { BillCategories.shelves.filter { it.key != BillCategories.UNCATEGORISED && it.key != category.key }.forEach { s -> SheetRow(s.heading, "") { setCategory(s.key) } } }
    if (cancelSheet) CancelSubSheet(f.id, c.id, { cancelSheet = false }) { said -> cancelSheet = false; scope.launch { snack.showSnackbar(said) } }
    if (copying) CopySheet(BillsPage.details(c.info), BillsPage.warn(c, seen)) { copying = false }
    if (code) BillsPage.code(c.info)?.let { CodeScreen(it, BillsPage.warn(c, seen)) { code = false } }
    if (whoPays) {
        AppLockUi.UnderLock(hidden, { whoPays = false }) {
            WhoPaysSheet(
                c = c,
                state = state,
                locked = locked,
                today = today,
                closed = closed,
                onOpenMail = onPaper,
                onAnswer = if (!closed && !c.info.isRefundCase) ({ mode, amt -> whoPays = false; answerShare(mode, amt) }) else null,
                onClose = { whoPays = false },
            )
        }
    }
    if (writingInsurer) {
        val srcId = if (c.info.isRefundCase) c.info.refundSourceMail else c.info.shareSourceMail
        val rawSrc = state.mails.firstOrNull { it.id == srcId && srcId > 0L }
        val srcMail = rawSrc?.takeIf { !it.isPaper && !it.own }
            ?: rawSrc?.part?.takeIf { it != 0L }?.let { pid -> state.mails.firstOrNull { !it.isPaper && !it.own && it.id == pid } }
        val insurerLabel = (if (c.info.isRefundCase) c.info.refundInsurer else c.info.insurerName).ifEmpty { "insurer" }
        AppLockUi.UnderLock(hidden, { writingInsurer = false }) {
            BillPaidMailSheet(
                folderId = f.id,
                caseName = insurerLabel,
                initial = BillMail.insurerDraft(c, srcMail?.sender.orEmpty(), today, locked = locked),
                accountId = srcMail?.account.orEmpty(),
                onClose = { writingInsurer = false },
            ) { msg -> writingInsurer = false; scope.launch { snack.showSnackbar(msg) } }
        }
    }
    if (writing) {
        val mail = state.mails.firstOrNull { !it.isPaper && !it.own && it.id == paper?.id } ?: state.mails.lastOrNull { !it.isPaper && !it.own && c.papers.any { p -> p.mail == it.id } }
        val proof = earlierPaid?.let(BillMail::paidOf)
        val day = proof?.day?.takeIf { it.isNotEmpty() }?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: earlierPaid?.takeIf { proof?.undated != true }?.let { Instant.ofEpochMilli(it.at).atZone(ZoneId.systemDefault()).toLocalDate() }
        BillPaidMailSheet(f.id, c.name, BillMail.paidDraft(c, proof, day, mail?.sender.orEmpty(), today), mail?.account.orEmpty(), onClose = { writing = false }) { msg -> writing = false; scope.launch { snack.showSnackbar(msg) } }
    }
}

/** Asks for the name of a bill that nobody could read, or changes the one that it has while [naming]. */
@Composable
internal fun NamePart(c: BillCase, naming: Boolean, onNaming: (Boolean) -> Unit, onName: (String) -> Unit) {
    val nameless = BillsPage.nameless(c)
    if (naming) WordField("Whom is this bill from?", if (nameless) "" else c.name, "The name of the bill", { it.take(60) }, { it.isNotBlank() || c.info.named.isNotEmpty() }, { onNaming(false) }) { onNaming(false); onName(it) }
    else if (nameless) Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Nobody could read whom this bill is from.", style = T.body, color = C.text); OutlineButton("Add the name", Modifier.fillMaxWidth()) { onNaming(true) }
    }
}

/** Asks for one thing that the paper did not say, right where it is missing. [keep] is what may be typed and [ok] whether it can be saved. */
@Composable
private fun WordField(title: String, value: String, said: String, keep: (String) -> String, ok: (String) -> Boolean, onClose: () -> Unit, onSave: (String) -> Unit) {
    var t by rememberSaveable(title) { mutableStateOf(value) }
    val focus = remember { FocusRequester() }; LaunchedEffect(title) { runCatching { focus.requestFocus() } }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, style = headText(), color = C.text)
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(C.surface).border(2.dp, C.text, RoundedCornerShape(14.dp)).padding(14.dp)) {
            FilledField(t, { t = it }, keep, Modifier.weight(1f).focusRequester(focus).semantics { contentDescription = said }, T.bold.copy(fontSize = 22.sp, lineHeight = 28.sp, color = C.text))
        }
        ButtonPair { OutlineButton("Cancel", onClick = onClose); PrimaryButton("Save", enabled = ok(t)) { onSave(t.trim()) } }
    }
}

/** Asks how much of the bill was paid, right where the person says that it was. */
@Composable
private fun PartField(c: BillCase, onClose: () -> Unit, onSave: (String) -> Unit) {
    var t by rememberSaveable(c.id) { mutableStateOf("") }
    val sum = BillMail.normalizeAmount(t)?.takeIf { it != "0.00" }; val more = sum != null && !BillsPage.part(c, sum) && BillTotals.cents(sum) != BillTotals.cents(c.info.amount)
    val focus = remember { FocusRequester() }; LaunchedEffect(c.id) { runCatching { focus.requestFocus() } }
    Column(Modifier.padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("How much did you pay?", style = headText(), color = C.text)
        SumField(t, { t = it }, "The part you paid", focus) { Text(c.info.currency, style = it) }
        if (more) Text("That is more than the ${glue(c.amount)} that is left.", style = T.body, color = C.text)
        ButtonPair { OutlineButton("Cancel", onClick = onClose); PrimaryButton("Save", enabled = sum != null && !more) { sum?.let(onSave) } }
    }
}

private fun wayName(w: BillsPage.Way) = when (w) {
    BillsPage.Way.UPI -> "Pay with a UPI app"
    BillsPage.Way.BANK -> "Open in my bank app"
    BillsPage.Way.PAGE -> "Open their payment page"
    BillsPage.Way.CODE -> "Show the code"
    BillsPage.Way.COPY -> "Copy details"
    BillsPage.Way.PAPER -> "Open the paper"
}
private fun hostLine(c: BillCase) = "${BillsPage.host(c.info.link)}, where the mail came from"
private fun wayHint(w: BillsPage.Way, c: BillCase): String? = when (w) {
    BillsPage.Way.UPI -> if (BillsPage.upi(c.info)?.second == true) "The amount is filled in. You confirm it in that app." else "You type the amount in that app."
    BillsPage.Way.BANK -> "Caboose shows you the payment first. You confirm it in your bank app."
    BillsPage.Way.PAGE -> "${hostLine(c)}."
    BillsPage.Way.CODE -> "Scan it with the app that pays, from another phone."
    BillsPage.Way.PAPER -> if (BillsPage.nameless(c)) "See on the paper who gets the money before you pay." else c.noAccount.ifEmpty { "No way to pay could be read. The paper says how." }
    BillsPage.Way.COPY -> null
}

/** What a paper is: "PDF, 2 pages, and the mail it came with". The pages are counted from the file, which the phone keeps small pictures of. */
@Composable
private fun paperLine(m: FolderMail, file: FolderFile?): String {
    val ctx = LocalContext.current
    val pages by produceState<Int?>(null, file?.id) { value = file?.let { withContext(Dispatchers.IO) { runCatching { PaperMarkFiles.get(ctx, it, PaperMarkFiles.mark(it.mime), 64, 64)?.pages }.getOrNull() } } }
    return BillsPage.paperLine(file?.mime == FolderFile.PDF && m.box != FolderMail.CAMERA, pages, m.box == FolderMail.CAMERA, m.part != 0L)
}

/** How a subscription ends, in the words of its papers, and the letter that ends it. */
@Composable
private fun EndPart(sub: BillSubs.Sub, debit: Boolean, /** False while a paper that the sentences are out of is under the lock. What they say stays. */ words: Boolean, onAddContract: () -> Unit, onCancel: () -> Unit) {
    val clauses = listOf(sub.sub.term, sub.sub.notice, sub.sub.renewal, sub.sub.cancelBy)
    // A bill of power or rent that names no contract is only a bill.
    if (!debit && clauses.all { it.value.isEmpty() } && sub.cancelUrl.isEmpty()) return
    Titled("How to end it") { Panel {
        Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}.padding(horizontal = 14.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(days(sub.howToEnd), style = T.body, color = C.text)
            if (sub.ends.isNotEmpty()) Text(days(sub.ends), style = T.body, color = C.text)
            if (words) clauses.map { it.quote }.filter { it.isNotEmpty() }.distinct().forEach { Text("\"$it\"", style = T.small, color = C.text2) }
        }
        Rule(); GoRow("Write to cancel", "", "write to cancel", onCancel)
        if (sub.end == "End date not known") { Rule(); GoRow("Add the contract", "Then Caboose can say until when to cancel", "add the contract", onAddContract) }
    } }
}

@Composable
private fun CopyRow(value: String, label: String) {
    val ctx = LocalContext.current
    HeadingAction(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), heading = { Column(verticalArrangement = Arrangement.spacedBy(2.dp)) { Text(value, style = T.bold, color = C.text); Text(label, style = T.small, color = C.text2) } }) { OutlineButton("Copy", spoken = "Copy the ${label.lowercase()}") { copyText(ctx, value) } }
}

/** Two papers side by side, and the question whether they are one bill. At the largest text they stand one above the other. */
@Composable
private fun CompareView(cmp: Compare, why: String, today: LocalDate, onPaper: (Long) -> Unit, answer: (Boolean) -> Unit) {
    val big = bigText()
    val twoReceipts = cmp.rule == BillJoin.TWICE && cmp.here.info.paper in BillPaper.settled && cmp.there.info.paper in BillPaper.settled
    val leftTitle = if (twoReceipts) "Receipt A" else "Earlier"
    val rightTitle = if (twoReceipts) "Receipt B" else "This paper"
    val leftOpen: (() -> Unit)? = if (twoReceipts && cmp.there.mail > 0L) ({ onPaper(cmp.there.mail) }) else null
    val rightOpen: (() -> Unit)? = if (twoReceipts && cmp.here.mail > 0L) ({ onPaper(cmp.here.mail) }) else null
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(if (twoReceipts) "Same payment?" else "Is this the same bill?", style = T.bold.copy(fontSize = 18.sp, lineHeight = 24.sp), color = C.text)
        if (why.isNotEmpty()) Text(glue(why), style = T.body, color = C.text)
        if (big) Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            CompareSide(leftTitle, cmp.there, cmp.thereInto, today, cmp.differs, if (twoReceipts) "Open Receipt A" else "", leftOpen)
            CompareSide(rightTitle, cmp.here, cmp.hereInto, today, cmp.differs, if (twoReceipts) "Open Receipt B" else "", rightOpen)
        } else Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.weight(1f)) { CompareSide(leftTitle, cmp.there, cmp.thereInto, today, cmp.differs, if (twoReceipts) "Open Receipt A" else "", leftOpen) }
            Box(Modifier.weight(1f)) { CompareSide(rightTitle, cmp.here, cmp.hereInto, today, cmp.differs, if (twoReceipts) "Open Receipt B" else "", rightOpen) }
        }
        ButtonPair {
            OutlineButton(if (twoReceipts) "Two separate payments" else "Not the same", spoken = if (twoReceipts) "These are two separate payments" else "These papers are not the same bill") { answer(false) }
            // With another account no answer is the likely one, so none stands out.
            val sameLabel = if (twoReceipts) "Same payment (keep once)" else "Same bill"
            val sameSpoken = if (twoReceipts) "These receipts are the same payment, keep once" else "These papers are the same bill"
            if (cmp.accounts) OutlineButton(sameLabel, spoken = sameSpoken) { answer(true) } else PrimaryButton(sameLabel, spoken = sameSpoken) { answer(true) }
        }
    }
}

@Composable
private fun CompareSide(title: String, p: CasePaper, into: String, today: LocalDate, differs: List<BillJoin.Differ>, openLabel: String = "", onOpen: (() -> Unit)? = null) = Panel { Column(Modifier.fillMaxWidth().padding(14.dp).semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(6.dp)) {
    Text(title, style = T.small, color = C.text2)
    Text(p.label + (p.day?.let { ", " + FolderBill.day(it, today).replace(' ', ' ') } ?: ""), style = T.bold, color = C.text)
    val amount = glue(BillTotals.shown(p.info.amount, p.info.currency))
    if (amount.isNotEmpty()) Line(amount, T.bold.copy(fontSize = 18.sp, lineHeight = 24.sp), BillJoin.Differ.sum in differs)
    p.info.number.takeIf { it.isNotEmpty() }?.let { Text("Number $it", style = T.body, color = C.text) }
    p.info.txnId.takeIf { it.isNotEmpty() }?.let { Text("Txn $it", style = T.small, color = C.text2) }
    p.info.lines.forEach { l -> Text("${l.label.replaceFirstChar(Char::uppercase)} ${glue(l.amount)}", style = T.body, color = C.text) }
    p.info.due.takeIf { it.isNotEmpty() }?.let { d -> runCatching { LocalDate.parse(d) }.getOrNull()?.let { Line("Pay by " + FolderBill.day(it, today).replace(' ', ' '), T.body, BillJoin.Differ.day in differs) } }
    if (BillJoin.Differ.account in differs) Line("Account ${BillSay.account(into)}", T.body, true)
    if (onOpen != null && openLabel.isNotEmpty()) TextAction(openLabel, C.text) { onOpen() }
} }

/** A line of a paper. One that differs from the other paper has the colour of a doubt and says so. */
@Composable
private fun Line(text: String, style: TextStyle, differs: Boolean) {
    if (!differs) { Text(text, style = style, color = C.text); return }
    Column { Text(text, style = style.copy(fontWeight = FontWeight.Bold), color = C.amberText); Text("Compare", style = T.small.copy(fontWeight = FontWeight.Bold), color = C.amberText) }
}
