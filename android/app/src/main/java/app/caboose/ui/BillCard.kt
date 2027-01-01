package app.caboose.ui

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.view.WindowManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogWindowProvider
import app.caboose.bills.*
import app.caboose.data.Message
import app.caboose.data.Prefs
import app.caboose.folders.BillCase
import app.caboose.folders.BillCases
import app.caboose.folders.BillLink
import app.caboose.folders.BillPaid
import app.caboose.folders.BillTotals
import app.caboose.folders.BillsPage
import app.caboose.folders.Folder
import app.caboose.folders.FolderDesk
import app.caboose.folders.FolderPapers
import app.caboose.folders.FolderState
import app.caboose.folders.PrivatePapers
import app.caboose.scan.Spot
import app.caboose.surfaces.Links
import app.caboose.surfaces.Place
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.time.LocalDate
import java.time.ZoneId

private const val ONLY_YOU = "Your bank app shows the transfer. Check it there. Only you can send it."
private const val BANK_NAME = "Your bank checks the name. Stop if it warns you."

/** Everything the card asks a person to type or to pick, one at a time. */
@Serializable
private sealed interface BillAsk {
    @Serializable data class Type(val field: String, val title: String, val start: String) : BillAsk
    @Serializable data object Bank : BillAsk
    @Serializable data object Copy : BillAsk
    @Serializable data object Code : BillAsk
    companion object { val saver = Saver<BillAsk?, String>({ it?.let { a -> Json.encodeToString<BillAsk>(a) } }, { Json.decodeFromString<BillAsk>(it) }) }
}

/** The card of a bill. The app draws it from what it read itself: no model can make one or change a number on it. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BillCardRow(m: Message, desk: BillDesk, prefs: Prefs, temporary: Boolean) {
    val n = remember(m.content) { BillNote.of(m) } ?: return
    val b = n.bill; val today = remember { LocalDate.now() }; val ctx = LocalContext.current
    var ask by rememberSaveable(m.id, stateSaver = BillAsk.saver) { mutableStateOf<BillAsk?>(null) }
    var whole by rememberSaveable(m.id) { mutableStateOf(b.kind == Bill.PAY) }
    val notices = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { desk.remind(m) }
    fun remind() { if (android.os.Build.VERSION.SDK_INT >= 33 && !app.caboose.work.Notif.canPost(ctx)) notices.launch(Manifest.permission.POST_NOTIFICATIONS) else desk.remind(m) }
    fun go() {
        val bank = prefs.value.bank
        val link = b.link?.let { BillCode.read(it)?.kind }
        if (b.link != null && n.took != false && (link == BillCode.PAYME || link == BillCode.UPI)) { desk.public(m); return }
        if (bank.id.isEmpty() || desk.gone()) { ask = BillAsk.Bank; return }
        when (desk.ways(n).firstOrNull()) { null -> ask = BillAsk.Copy; else -> desk.hand(m, desk.ways(n).first()) }
    }
    /** The same way once more. The best way of the next bill can be another one. */
    fun again() {
        val w = n.way
        if (w != null && n.app.isNotEmpty() && n.app == prefs.value.bank.name && !desk.gone() && w in desk.ways(n)) desk.hand(m, w) else go()
    }
    fun copyAll() = copy(ctx, BillSay.allDetails(b), temporary)
    val destination = BillMemory.account(b)
    val live = liveBill(n, m.mediaPath)
    val activeCase = live.bill ?: live.there.bill
    val activeInfo = activeCase?.info
    val isSplit = activeInfo?.isSplitShare == true
    val isUnstated = activeInfo?.unstatedShare == true
    val isMismatch = activeInfo?.shareCurrencyMismatch == true
    val isInsurerAll = activeInfo?.isInsurerPaysAll == true
    val isRefund = activeInfo?.isRefundCase == true
    var whoPays by rememberSaveable(m.id) { mutableStateOf(false) }
    /** The page of the bill asks which of two accounts is right, or that is not known yet: no way to pay stands on the card. */
    val held = live.asks != false || isUnstated || isMismatch || isInsurerAll || isRefund
    val copyOnly = (b.scheme == Bill.NZ || b.scheme == Bill.AU) && !held
    val kept by produceState<Boolean?>(null, b.payee, destination, m.content) { value = if (temporary || b.payee == null || destination == null) true else desk.kept(b) }
    val asksKeep = BillMemory.asksKeep(n, temporary, kept)
    val scope = rememberCoroutineScope(); val folders = openFolders().orEmpty(); var picking by rememberSaveable(m.id) { mutableStateOf(false) }
    fun keepIn(f: app.caboose.folders.Folder) { if (f.kind == Folder.BILLS) { desk.keepHere(m, f); return }; scope.launch { desk.tell(desk.file(m, f) ?: "Kept in ${f.shown}") } }
    /** Keep in a folder, for the More menu: not in a temporary chat, and not again once Your bills has it. */
    val keepAction = if (temporary || n.keptIn != 0L || folders.isEmpty()) null
        else MsgAction(if (folders.size == 1) "Keep in ${folders[0].shown}" else "Keep in a folder") { if (folders.size == 1) keepIn(folders[0]) else picking = true }
    if (picking) FolderSheet(folders, { picking = false }) { picking = false; keepIn(it) }

    Column(Modifier.fillMaxWidth().padding(start = gutter()).clip(CardShape).background(C.surface).border(2.dp, if (live.closed && !live.none) C.green else C.edge, CardShape).padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        when {
            b.kind == Bill.SEVERAL -> { PaperHead("This page has two payments. Which one?".takeIf { b.options.size == 2 } ?: "This page has ${b.options.size} payments. Which one?")
                b.options.forEach { c -> PaperChoice(c.amount?.let { BillSay.amount(it, c.currency) } ?: "No amount", listOfNotNull(c.payee, c.reference).joinToString(", ")) { desk.edit(m) { it.copy(bill = BillRead.pick(it.bill, c)) } } }
                return@Column }
            !whole -> { PaperHead(b.payee ?: "Bill"); PaperLine(if (b.kind == Bill.CREDIT) BillSay.CREDIT else BillSay.COLLECTED, C.amber)
                OutlineButton("Show the details", Modifier.fillMaxWidth()) { whole = true }
                return@Column }
        }
        PaperHead(b.payee?.let { if (live.closed || isInsurerAll || isRefund) it else "Pay $it" } ?: if (live.closed || isInsurerAll || isRefund) "Bill" else "Pay a bill")
        if (b.kind != Bill.PAY) PaperLine(if (b.kind == Bill.CREDIT) BillSay.CREDIT else BillSay.COLLECTED, C.amber)
        if (activeCase != null && hasInsurerInfo(activeCase)) {
            WhoPaysPill(label = if (isRefund) "Refund" else "Who pays") {
                val covered = activeCase.medical || live.medical == true || (m.mediaPath != null && PrivatePapers.asks(ctx, File(m.mediaPath), live.medical != false))
                AppLockUi.unlocked(ctx, covered, PrivateWords.UNLOCK) { whoPays = true }
            }
        }
        when {
            isSplit && activeInfo != null -> {
                Text("Your part", style = T.small, color = C.text2)
                val ownerDisplay = activeInfo.ownerShare.takeIf { BillTotals.cents(it) != null }?.let { BillSay.amount(it, activeInfo.ownerShareCurrency) } ?: BillTotals.shown(activeInfo.ownerShare, activeInfo.ownerShareCurrency)
                Display(ownerDisplay, if (bigText()) 28 else 36)
                Text(glue(BillCases.splitLine(activeInfo)), style = T.body, color = C.text)
                val ownerCents = BillTotals.cents(activeInfo.ownerShare)
                val totalCents = BillTotals.cents(activeInfo.wholeBill)
                val rest = activeInfo.insurerRest
                if (ownerCents != null && totalCents != null && rest.isNotEmpty()) {
                    SplitBar(
                        ownerCents = ownerCents,
                        totalCents = totalCents,
                        ownerLabel = "You: ${BillTotals.shown(activeInfo.ownerShare, activeInfo.ownerShareCurrency)}",
                        insurerLabel = "Insurer: ${BillTotals.shown(rest, activeInfo.currency)} (not your debt)",
                    )
                }
            }
            isInsurerAll && activeInfo != null -> {
                Display(BillSay.amount("0.00", activeInfo.payableCurrency), if (bigText()) 28 else 36)
                Text(glue(BillCases.insurerAllLine(activeInfo)), style = T.body, color = C.text)
            }
            isUnstated && activeInfo != null -> {
                Text("Whole bill · ${glue(BillTotals.shown(activeInfo.wholeBill, activeInfo.currency))}", style = T.bold, color = C.text)
                PaperLine("Check who pays. Do not assume the full sum is yours.", C.amber)
            }
            isRefund && activeInfo != null -> {
                Text("Cash paid", style = T.small, color = C.text2)
                val cashDisplay = activeInfo.payableAmount.takeIf { BillTotals.cents(it) != null }?.let { BillSay.amount(it, activeInfo.payableCurrency) } ?: BillTotals.shown(activeInfo.payableAmount, activeInfo.payableCurrency)
                Display(cashDisplay, if (bigText()) 28 else 36)
                PaperLine(BillCases.refundStateLine(activeInfo), if (activeInfo.refundState == app.caboose.folders.FolderBill.REFUND_RECEIVED) C.green else C.text2)
            }
            else -> b.amount?.let { amount ->
                WithBillCopy(amount.takeIf { copyOnly }, "amount", temporary) { Display(BillSay.amount(amount, b.currency), if (bigText()) 28 else 36) }
            }
        }
        // Nothing of a payment stands on it, and the way back is that of the page of the bill.
        if (live.none) {
            PaperLine(BillSay.nothing(live.there.gone?.why), C.text2)
            ButtonPair { OutlineButton("Undo", spoken = "Undo, it is a bill to pay") { desk.billAgain(m) }; if (m.mediaPath != null) MoreButton(listOf(MsgAction("What else does it say?") { desk.letter(m) })) }
            return@Column
        }
        BillSay.due(b, today, "due" in n.typed)?.let { Text(it, style = T.body, color = C.text) }
        n.again?.let { PaperLine("You marked this bill as paid on ${BillSay.date(it, today)}.", C.amber) }

        val dir = m.mediaPath?.substringBeforeLast('/')
        val strips by produceState<Bitmap?>(null, n.strips) { if (n.strips.isNotEmpty() && dir != null) value = withContext(Dispatchers.IO) { runCatching { BitmapFactory.decodeFile("$dir/${n.strips}") }.getOrNull() } }
        val closed = live.closed
        // They are pictures of the bill, so they go with it.
        val shut = AppLockUi.hides(m.mediaPath != null && asks(File(m.mediaPath), live.medical != false))
        @Composable fun field(key: String, title: String, value: String?, mark: Mark, style: TextStyle, none: String, start: String = value.orEmpty(), copy: String? = null, copyNoun: String? = null) =
            BillField(title, value, BillSay.mark(mark, key in n.typed, n.matched, b.scheme, key).takeUnless { it == BillSay.FROM_CODE }.orEmpty(), key in b.look && !n.matched && !closed, style, none, strips.takeIf { !n.matched && !closed && !shut }, n.cuts[key].takeIf { mark == Mark.compare || mark == Mark.missing }, onType = { if (!closed) ask = BillAsk.Type(key, title, start) }, copy = copy, copyNoun = copyNoun, temporary = temporary)

        // What was read from the code is said once here, and not again on each field.
        if (listOf("account" to b.marks.account, "reference" to b.marks.reference, "biller" to b.marks.biller, "particulars" to b.marks.particulars, "code" to b.marks.codeField).any { (k, m) -> m == Mark.code && k !in n.typed }) Text(BillSay.FROM_CODE, style = T.small, color = C.text2)
        // The name and the amount stand above already, and come again only when there is something to look at.
        if (b.marks.payee == Mark.compare && !n.matched || b.payee == null) field("payee", "Payee", b.payee, b.marks.payee, T.bold, "Type who gets the money")
        if (b.marks.amount == Mark.compare && !n.matched || b.amount == null) field("amount", "Amount", b.amount?.let { BillSay.amount(it, b.currency) }, b.marks.amount, T.bold, "Type the amount", b.amount.orEmpty())
        val accountOff = b.differs.firstOrNull { it.field == "account" }
        if (b.scheme == Bill.AU) {
            field("biller", "Biller code", b.biller, b.marks.biller, T.bold, "Type the biller code", b.biller.orEmpty(), copy = b.biller.takeIf { copyOnly }, copyNoun = "biller code")
        } else if (b.accounts.isNotEmpty() && b.account == null) {
            Text("This bill has ${if (b.accounts.size == 2) "two" else "${b.accounts.size}"} accounts. Which one is for this payment?", style = T.bold, color = C.text)
            b.accounts.forEach { a -> PaperChoice(BillSay.account(a), "") { desk.edit(m) { it.type("account", a).let { x -> x.copy(typed = x.typed - "account") } } } }
        } else if (accountOff == null) {
            if (b.account == null && b.wrong.isNotEmpty()) PaperLine(BillSay.MISREAD, C.accent)
            field("account", if (b.scheme == Bill.UPI) "UPI ID" else "Account", b.account?.let(BillSay::account), b.marks.account, T.monoB.copy(fontSize = 16.sp, lineHeight = 23.sp), "Type the account number", b.account?.let(BillSay::account) ?: b.wrong.firstOrNull()?.let(BillSay::account).orEmpty(), copy = b.account.takeIf { copyOnly }, copyNoun = "account")
        }
        if (b.scheme == Bill.NZ) {
            field("particulars", "Particulars", b.particulars, b.marks.particulars, T.bold, "None found. Type one", b.particulars.orEmpty(), copy = b.particulars.takeIf { copyOnly }, copyNoun = "particulars")
            field("code", "Code", b.codeField, b.marks.codeField, T.bold, "None found. Type one", b.codeField.orEmpty(), copy = b.codeField.takeIf { copyOnly }, copyNoun = "code")
        }
        field("reference", if (b.scheme == Bill.AU) "Reference (CRN)" else "Reference", b.reference?.let { if (Checks.reference(it)) BillSay.account(it) else it }, b.marks.reference, T.bold, "None found. Type one", b.reference.orEmpty(), copy = b.reference.takeIf { copyOnly }, copyNoun = if (b.scheme == Bill.AU) "CRN" else "reference")

        if (shut && live.medical != null && !n.matched && !closed && n.strips.isNotEmpty() && b.look.any { it in n.cuts }) Panel { UnlockRow("Unlock to see the paper") }

        if (closed) {
            if (!isRefund && !isInsurerAll) {
                val closedLine = when {
                    isSplit && activeCase != null -> activeCase.state
                    n.paidOn == null -> BillSay.paidThere(live.there.bill?.state.orEmpty())
                    else -> "Noted as paid on ${BillSay.date(n.paidOn, today)}. " + if (temporary) "Nothing of it is kept." else "The bill is filed in this chat."
                }
                PaperLine(closedLine, C.green)
                if (isSplit && activeInfo != null && activeInfo.insurerRest.isNotEmpty()) {
                    Text("Rest: insurer (${glue(BillTotals.shown(activeInfo.insurerRest, activeInfo.currency))}, not your debt)", style = T.small, color = C.text2)
                }
                ButtonPair { OutlineButton("Not paid after all") { desk.unpaid(m) }; if (keepAction != null) MoreButton(listOf(keepAction)) }
            }
            YoursLine(m, n, desk, temporary)
            return@Column
        }

        // Red only where two facts disagree.
        b.differs.firstOrNull()?.let { d ->
            Column(Modifier.fillMaxWidth().clip(CardShape).background(C.redBg).border(2.dp, C.accent, CardShape).padding(12.dp).semantics { liveRegion = LiveRegionMode.Polite }, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(BillSay.differs(d, b.currency), style = T.bold, color = C.text)
                Text("Look at the bill, or call the sender on a number you already have. Then pick one.", style = T.small, color = C.text)
                fun shown(v: String, currency: String? = b.currency) = if (d.field == "account") BillSay.account(v) else BillSay.amount(v, currency)
                PaperChoice(shown(d.code, d.currency ?: b.currency), "From the code") { desk.edit(m) { it.pick(d, print = false) } }
                PaperChoice(shown(d.print), "From the print") { desk.edit(m) { it.pick(d, print = true) } }
            }
            return@Column
        }
        // One line at most: the account that changed says more than the country.
        val changed = n.before?.let(BillSay::changed) ?: live.bill?.takeIf { it.info.account.filterNot(Char::isWhitespace).equals(b.account?.filterNot(Char::isWhitespace), true) }?.newAccount.orEmpty()
        if (changed.isNotEmpty()) PaperLine(changed, C.amber) else b.abroad?.let { Text(BillSay.abroad(it), style = T.small, color = C.text2) }
        // A part was paid since, or taken back, so another sum is to pay than that of this card.
        val left = BillsPage.changed(live.bill, b.amount, n.rest)
        /** The part that this card counted on is not paid any more. Who says now that they paid it would close the card while the part is open. */
        val back = left?.left == false
        if (asksKeep && !isUnstated && !isMismatch && !isInsurerAll && !isRefund) {
            Text(BillSay.keep(b.payee!!), style = T.body, color = C.text)
            ButtonPair {
                OutlineButton("Not now") { desk.notNow(m) }
                PrimaryButton("Keep") { desk.keep(m) }
            }
        }
        val asksNow = n.way != null && !held && !back
        val asksSum = b.sums.isNotEmpty() && b.amount != null && !asksNow
        if (asksSum) {
            Text(BillSay.WHICH_SUM, style = T.bold, color = C.text)
            b.sums.forEach { s -> PaperChoice(BillSay.amount(s, b.currency), "") { desk.edit(m) { it.sum(s) } } }
        }
        val asksCoin = b.coins.isNotEmpty() && b.amount != null && !asksNow && !asksSum
        if (asksCoin) {
            Text(BillSay.WHICH_COIN, style = T.bold, color = C.text)
            b.coins.forEach { c -> PaperChoice(BillSay.coin(c), "") { desk.edit(m) { it.coin(c) } } }
            PaperChoice(BillSay.OTHER_COIN, "") { desk.edit(m) { it.coin(null) } }
        }

        val incomplete = b.payee == null || b.amount == null || destination == null && !n.keepsOnly || (b.scheme == Bill.AU && b.reference == null)
        if (asksNow) After(m, n, live.medical != false, desk, prefs.value.bank, temporary, ::remind, { copyAll(); ask = BillAsk.Copy }, ::again, ::go, { desk.hand(m, Way.saved) }, { ask = BillAsk.Code })
        else if (isUnstated || isMismatch) {
            if (isMismatch) PaperLine("Whole bill and your share use different currencies. Check who pays before paying.", C.amber)
            live.page?.let { p -> PrimaryButton("Look at it", Modifier.fillMaxWidth(), spoken = "Check who pays in Your bills") { Links.wanted.value = p } }
        } else if (live.asks == true) {
            PaperLine(BillsPage.WAITS, C.amber)
            live.page?.let { p -> PrimaryButton("Look at it", Modifier.fillMaxWidth(), spoken = "Look at the bill in Your bills") { Links.wanted.value = p } }
        } else if (held) {}
        else if (left != null) {
            Text(glue(left.line), style = T.bold, color = C.text)
            PrimaryButton(left.button, Modifier.fillMaxWidth()) { live.bill?.let { c -> desk.edit(m) { it.left(BillsPage.details(c.info), left.left) } } }
        } else if (asksCoin || asksSum) {}
        else if (incomplete) Text("Type what is missing from the bill.", style = T.small, color = C.text2)
        else if (b.look.isNotEmpty() && !n.matched) {
            Text("Compare the amber lines with your bill.", style = T.body, color = C.text)
            PrimaryButton("They match", Modifier.fillMaxWidth()) { desk.change(m) { x, _ -> x.copy(matched = true) } }
        } else if (n.keepsOnly) {
            Text(BillSay.NO_ACCOUNT, style = T.body, color = C.text)
            PrimaryButton("I paid it", Modifier.fillMaxWidth()) { desk.paid(m) }
            if (!temporary && n.remindOn == null) OutlineButton("Remind me", Modifier.fillMaxWidth()) { remind() }
        } else if (copyOnly) {
            Text("Copy the details into your bank app, in the order it asks for them.", style = T.small, color = C.text2)
            PrimaryButton("Copy details", Modifier.fillMaxWidth()) { copyAll(); ask = BillAsk.Copy }
        } else {
            val bank = prefs.value.bank.name
            // An app that takes no link opens empty: the button and the line say what to do there.
            val empty = remember(b, prefs.value.bank, ask) { prefs.value.bank.id.isNotEmpty() && !desk.gone() && desk.ways(n).firstOrNull() == Way.saved }
            if (empty) {
                PrimaryButton(BillSay.saveAndOpen(bank), Modifier.fillMaxWidth()) { go() }
                Text(BillSay.OPENS_EMPTY, style = T.body, color = C.text)
            } else PrimaryButton("Open in my bank app", Modifier.fillMaxWidth()) { go() }
            Text("$ONLY_YOU $BANK_NAME", style = T.small, color = C.text2)
        }
        if (!asksNow) n.remindOn?.let { Text("Reminder on ${BillSay.date(it, today)}.", style = T.small, color = C.text2) }
        // At most two ways besides the bank app stand as buttons; the rest is in More, in the same order on both phones.
        val showCode = !held && left == null && destination != null && b.payee != null && n.ready && n.took != false && PaymentPicture.code(b) != null
        val copyDetails = !held && left == null && destination != null && b.payee != null && n.took != false && !copyOnly && !asksSum
        if (showCode || copyDetails) ButtonPair {
            if (showCode) OutlineButton("Show the code") { ask = BillAsk.Code }
            if (copyDetails) OutlineButton("Copy details") { copyAll(); ask = BillAsk.Copy }
        }
        val more = listOfNotNull(
            MsgAction("Remind me") { remind() }.takeIf { !held && destination != null && b.payee != null && !temporary && n.remindOn == null && !n.notYet },
            MsgAction("I paid it") { desk.paid(m) }.takeIf { !held && destination != null && b.payee != null && !asksNow && !back },
            MsgAction("What else does it say?") { desk.letter(m) }.takeIf { (destination != null || n.keepsOnly) && b.payee != null && m.mediaPath != null },
            MsgAction("Add the date to pay by") { ask = BillAsk.Type("due", "Date to pay by", "") }.takeIf { !held && b.due == null },
            keepAction,
        )
        if (more.isNotEmpty()) MoreButton(more, Modifier.fillMaxWidth())
        YoursLine(m, n, desk, temporary)
    }

    when (val a = ask) {
        is BillAsk.Type -> PaperTyped(a.field, a.title, a.start, { ask = null }) { v -> desk.edit(m) { it.type(a.field, v) }; ask = null }
        BillAsk.Bank -> BankSheet(prefs.value.bank.name.takeIf { desk.gone() }, { ask = null }) { a ->
            val can = BankApps.ways(ctx, a.id, b); desk.choose(a); ask = null
            // An app that takes no link is not opened yet: the card first says what the button does and what to do there.
            if (Way.link in can || can.isEmpty()) go()
        }
        BillAsk.Copy -> CopySheet(b, temporary = temporary) { ask = null }
        BillAsk.Code -> CodeScreen(b) { ask = null }
        null -> {}
    }
    if (whoPays && activeCase != null) {
        val covered = activeCase.medical || live.medical == true || (m.mediaPath != null && asks(File(m.mediaPath), live.medical != false))
        val shut = lockHides(covered)
        AppLockUi.UnderLock(covered, { whoPays = false }) {
            WhoPaysSheet(activeCase, null, shut, today, closed = true, onOpenMail = null, onAnswer = null) { whoPays = false }
        }
    }
}

/** The bill of a card as Your bills has it now, null when it has none. [asks]: its [page] asks which of two accounts is right. [medical]: the paper of the card asks as one of a medical bill. Both are null until that is known. */
private data class LiveBill(val bill: BillCase?, val asks: Boolean?, val page: Place.Folder?, val medical: Boolean?,
    /** What Your bills says of the payment, and whether the bill is paid by that and by the card. */ val there: BillPaid.Answer = BillPaid.Answer(), val closed: Boolean = false) {
    /** The person said that there is nothing to pay on it. */
    val none get() = there.say == BillPaid.Say.nothing
}

@Composable
private fun liveBill(n: BillNote, file: String?): LiveBill {
    val linked = n.keptIn != 0L && n.keptPaper != 0L; val made = BillLink.page(n); val looks = n.medical == null || made
    val ctx = LocalContext.current; val card = remember(n) { BillLink.card(n) }; val words = PrivatePapers.turn
    val now by remember(card, n.paidOn, n.medical, looks, file, words) {
        BillLink.bills(FolderDesk.dao(ctx)).map { all ->
            val zone = ZoneId.systemDefault(); val today = LocalDate.now()
            val own = if (linked) all.firstOrNull { it.id == n.keptIn }?.let { b -> BillCases.of(FolderState(b.mails, FolderPapers.counted(b.mails, b.entries), zone), zone, today).firstOrNull { c -> c.papers.any { it.mail == n.keptPaper } } } else null
            val there = BillLink.find(ctx, card, listOfNotNull(file?.let(::File)), all, zone, today)
            // One that never went there has no bill there: only its paper may be private.
            val found = there.takeIf { looks }
            val say = BillPaid.shelf(all, zone, today).of(n); val closed = say.closed(n.paidOn)
            val bill = if (closed) null else own ?: found?.bill
            val asked = if (closed) null else if (own != null) own.takeIf { it.held != null }?.let { n.keptIn to it.id } else found?.held?.let { f -> f.bill?.let { f.folder to it.id } }
            val insurerTarget = if (closed) null else if (own != null) own.takeIf { it.info.unstatedShare || it.info.shareCurrencyMismatch }?.let { n.keptIn to it.id } else found?.takeIf { it.bill?.info?.unstatedShare == true || it.bill?.info?.shareCurrencyMismatch == true }?.let { f -> f.bill?.let { f.folder to it.id } }
            val page = (asked ?: insurerTarget)?.let { (id, step) -> Place.Folder(id, "bill:$step") }
            LiveBill(bill, asked != null, page, BillLink.asks(n.medical, made, there), say, closed)
        }.flowOn(Dispatchers.IO)
    }.collectAsState(LiveBill(null, if (n.paidOn == null && looks) null else false, null, null, closed = n.paidOn != null))
    return now
}

/** Where the bill went by itself, with the way back, or the offer to start Your bills. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun YoursLine(m: Message, n: BillNote, desk: BillDesk, temporary: Boolean) {
    val yours = openFolders()?.any { it.kind == app.caboose.folders.Folder.BILLS } ?: return
    when (BillsKeep.line(n, temporary, yours)) {
        BillsKeep.Line.kept -> Column(Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite }, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Kept in your bills.", style = T.body, color = C.text)
            ButtonPair {
                OutlineButton("Undo", spoken = "Undo, take it out of Your bills") { desk.keptOut(m) }
                OutlineButton("Not a bill", spoken = "Not a bill, nothing to pay") { desk.notBill(m) }
            }
        }
        BillsKeep.Line.start -> Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Your bills keeps this bill and the next ones in one place.", style = T.body, color = C.text)
            OutlineButton("Start Your bills", Modifier.fillMaxWidth()) { desk.startBills(m) }
        }
        BillsKeep.Line.none -> {}
    }
}

/** One button that opens the rest of what the card can do. */
@Composable
private fun MoreButton(actions: List<MsgAction>, modifier: Modifier = Modifier) {
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        OutlineButton("More", Modifier.fillMaxWidth(), spoken = "More for this bill") { open = true }
        androidx.compose.material3.DropdownMenu(open, { open = false }, shape = CardShape, containerColor = C.surface, tonalElevation = 0.dp, shadowElevation = 0.dp, border = androidx.compose.foundation.BorderStroke(2.dp, C.edge)) {
            actions.forEach { a -> androidx.compose.material3.DropdownMenuItem(text = { Text(a.label, style = T.body, color = C.text) }, onClick = { open = false; a.run() }, modifier = Modifier.heightIn(min = 48.dp)) }
        }
    }
}

/** What to ask once the person is back from the bank app. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun After(m: Message, n: BillNote, medical: Boolean, desk: BillDesk, bank: BankPick, temporary: Boolean, remind: () -> Unit, copy: () -> Unit, again: () -> Unit, open: () -> Unit, saved: () -> Unit, code: () -> Unit) =
    Column(Modifier.fillMaxWidth().clip(CardShape).background(C.surface2).padding(12.dp).semantics { liveRegion = LiveRegionMode.Polite }, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val today = LocalDate.now(); val ctx = LocalContext.current
        // The promise is for the bank app that the card went to, not for one chosen since.
        val promise = n.other && n.app == bank.name
        when {
            n.took == false -> {
                // The link on a bill goes to any app, so the bank app itself was not tried yet and may not even be chosen.
                val none = bank.id.isEmpty() || desk.gone()
                // What did not work with this bank app is now its last way, so the first one left is another, or there is none.
                val next = remember(n, bank) { if (none) null else desk.ways(n).firstOrNull()?.takeIf { it != n.way || n.app != bank.name } }
                Text(if (next != null || none) "Use one of these instead." else "Then copy the details, or scan the code with a second device.", style = T.bold, color = C.text)
                if (promise) Text(BillSay.OTHER_NEXT, style = T.body, color = C.text)
                if (n.way == Way.saved) Text(BillSay.OPENS_EMPTY, style = T.body, color = C.text)
                if (none) PrimaryButton("Open in my bank app", Modifier.fillMaxWidth(), onClick = open)
                when (next) { null -> {}; Way.link -> PrimaryButton("Open in my bank app", Modifier.fillMaxWidth()) { desk.hand(m, next) }; Way.saved -> PrimaryButton(BillSay.saveAndOpen(bank.name), Modifier.fillMaxWidth(), onClick = saved); else -> PrimaryButton(if (next == Way.pdf) "Send it as a PDF" else "Send the payment picture", Modifier.fillMaxWidth()) { desk.hand(m, next) } }
                if (m.mediaPath != null) OutlineButton("Send the original bill", Modifier.fillMaxWidth()) { AppLockUi.unlocked(ctx, PrivatePapers.asks(ctx, File(m.mediaPath), medical), PrivateWords.UNLOCK) { desk.original(m) } }
                if (n.way == Way.saved && next != Way.saved) OutlineButton("Try the saved picture again", Modifier.fillMaxWidth(), onClick = saved)
                if (PaymentPicture.code(n.bill) != null) OutlineButton("Show the code", Modifier.fillMaxWidth(), onClick = code)
                OutlineButton("Copy details", Modifier.fillMaxWidth(), onClick = copy)
                ButtonPair { OutlineButton("Not yet paid") { desk.change(m) { x, _ -> x.copy(way = null, took = null) } }; OutlineButton("Paid") { desk.paid(m) } }
            }
            n.notYet && !temporary && n.remindOn == null -> {
                Text("Remind you on ${BillSay.date(BillSay.remindOn(n.bill.due, today).toString(), today)}?", style = T.bold, color = C.text)
                ButtonPair { OutlineButton("No") { desk.change(m) { x, _ -> x.copy(way = null, took = null, notYet = false) } }; PrimaryButton("Remind me", onClick = remind) }
            }
            else -> {
                if (promise) Text(BillSay.OTHER_NEXT, style = T.body, color = C.text)
                if (n.way == Way.saved) Text(BillSay.OPENS_EMPTY, style = T.body, color = C.text)
                Text(BillSay.ASK_PAID, style = T.bold, color = C.text)
                ButtonPair { OutlineButton("Not yet") { if (temporary || n.remindOn != null) desk.change(m) { x, _ -> x.copy(way = null, took = null) } else desk.notYet(m) }; PrimaryButton("Paid") { desk.paid(m) } }
                n.way?.let { w -> Box(Modifier.offset(x = (-8).dp)) { TextAction(BillSay.NOT_WORKED, C.text) { desk.failed(m, w) } } }
                OutlineButton("Open ${bank.name.ifEmpty { "my bank app" }} again", Modifier.fillMaxWidth(), onClick = again)
                n.remindOn?.let { Text("Reminder on ${BillSay.date(it, today)}.", style = T.small, color = C.text2) }
            }
        }
    }

/** One line of the card. A tap lets the person type it. [look] makes it amber, with the place on the bill under it. */
@Composable
private fun BillField(title: String, value: String?, mark: String, look: Boolean, style: TextStyle, none: String, strips: Bitmap?, cut: Spot?, onType: () -> Unit, copy: String? = null, copyNoun: String? = null, temporary: Boolean = false) {
    @Composable fun body(modifier: Modifier = Modifier) {
        Column(modifier.focusRing(CardShape).clickable(role = Role.Button, onClickLabel = "Change", onClick = onType)
            .semantics(mergeDescendants = true) {}.heightIn(min = 48.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(BillSay.titled(title, mark), style = T.small, color = if (look) C.text else C.text2)
            Text(value ?: none, style = if (value == null) T.bold else style, color = if (value == null) C.accentText else C.text)
            if (strips != null && cut != null) {
                val piece = remember(strips, cut) { runCatching { val x = (cut.left * strips.width).toInt(); val y = (cut.top * strips.height).toInt(); inked(Bitmap.createBitmap(strips, x, y, ((cut.right - cut.left) * strips.width).toInt().coerceIn(1, strips.width - x), ((cut.bottom - cut.top) * strips.height).toInt().coerceIn(1, strips.height - y))) }.getOrNull() }
                piece?.let { BoxWithConstraints(Modifier.fillMaxWidth().padding(top = 4.dp).clip(RoundedCornerShape(8.dp)).background(Color.White)) {
                    // As wide as the card, up to a height that is easy to read.
                    val ratio = it.width.toFloat() / it.height; val h = minOf(maxWidth / ratio, if (bigText()) 120.dp else 40.dp)
                    Image(it.asImageBitmap(), "The same line on your bill", Modifier.size(h * ratio, h), filterQuality = FilterQuality.High)
                } }
            }
        }
    }
    Column(Modifier.fillMaxWidth().then(if (look) Modifier.clip(CardShape).background(C.amberBg).border(2.dp, C.amber, CardShape) else Modifier).padding(horizontal = if (look) 12.dp else 0.dp, vertical = if (look) 10.dp else 2.dp)) {
        WithBillCopy(copy, copyNoun, temporary) { body(Modifier.fillMaxWidth()) }
    }
}

/** At the end of a row, or under its value at the largest text size. */
@Composable
private fun WithBillCopy(value: String?, noun: String?, temporary: Boolean = false, content: @Composable () -> Unit) {
    if (value == null || noun == null) { content(); return }
    if (Adaptive.bigFont(LocalDensity.current.fontScale)) Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        content()
        BillCopyButton(noun, value, Modifier.align(Alignment.End), temporary)
    } else Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.weight(1f)) { content() }
        BillCopyButton(noun, value, temporary = temporary)
    }
}

/** Copies one field and says so on that row for two seconds. */
@Composable
private fun BillCopyButton(noun: String, value: String, modifier: Modifier = Modifier, temporary: Boolean = false) {
    val ctx = LocalContext.current
    var copied by remember { mutableStateOf(false) }
    var taps by remember { mutableIntStateOf(0) }
    LaunchedEffect(taps) { if (taps > 0) { delay(2_000); copied = false } }
    Box(modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp).clip(PillShape).border(2.dp, C.edge, PillShape).focusRing(PillShape)
        .clickable(role = Role.Button) { copy(ctx, value, temporary); copied = true; taps += 1 }.padding(horizontal = 12.dp)
        .semantics { contentDescription = if (copied) "Copied $noun" else "Copy $noun" }, contentAlignment = Alignment.Center) {
        Text(if (copied) "Copied" else "Copy", style = T.bold.copy(fontWeight = FontWeight.ExtraBold, fontSize = 14.sp), color = C.accentText)
    }
}

/** Without the empty paper at the end of the line, so that the words come as large as they can. */
private fun inked(b: Bitmap): Bitmap {
    val px = IntArray(b.width * b.height).also { b.getPixels(it, 0, b.width, 0, 0, b.width, b.height) }
    val last = (b.width - 1 downTo 0).firstOrNull { x -> (0 until b.height).count { y -> android.graphics.Color.green(px[y * b.width + x]) < 110 } > 1 } ?: return b
    return Bitmap.createBitmap(b, 0, 0, (last + b.height / 2).coerceIn(1, b.width), b.height)
}

/** The apps of this phone, likely banks first. The list stays on the phone. [gone] is the name of one that was removed. */
@Composable
fun BankSheet(gone: String?, onClose: () -> Unit, onPick: (BankApp) -> Unit) {
    val ctx = LocalContext.current
    val all by produceState<List<BankApp>?>(null) { value = withContext(Dispatchers.IO) { BankApps.all(ctx) } }
    PaperSheet(onClose) {
        PaperHead(if (gone != null) "Your bank app is gone. Pick another one." else "Which app is your bank?")
        Text("You can change this in Settings.", style = T.small, color = C.text2)
        val (first, rest) = all.orEmpty().partition(BankApps::bank)
        LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(first, key = { it.id }) { a -> PaperChoice(a.name, if (a.ways.size > 1) "Takes the payment from Caboose" else "") { onPick(a) } }
            if (first.isNotEmpty() && rest.isNotEmpty()) item("rest") { Section("Other apps", modifier = Modifier.padding(top = 8.dp)) }
            items(rest, key = { it.id }) { a -> PaperChoice(a.name, "") { onPick(a) } }
        }
    }
}

@Composable
internal fun CopySheet(b: Bill, warn: String = "", temporary: Boolean = false, onClose: () -> Unit) = PaperSheet(onClose) {
    PaperHead("Copy details")
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (warn.isNotEmpty()) Text(warn, style = T.bold, color = C.text)
        Text("Copy one field at a time, or all in order.", style = T.small, color = C.text2)
        BillSay.details(b).forEach { detail ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(Modifier.weight(1f)) { Text(detail.title, style = T.small, color = C.text2); Text(detail.shown, style = T.bold, color = C.text) }
                BillCopyButton(copyNoun(detail.title), detail.copy, temporary = temporary)
            }
        }
    }
}

private fun copyNoun(title: String) = if (title == "Reference (CRN)") "CRN" else title.lowercase()

private fun copy(ctx: Context, text: String, temporary: Boolean = false) {
    app.caboose.agent.TempResidue.recordExport(app.caboose.agent.TempResidue.ExportKind.COPY, temporary)
    ctx.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("payment", text))
}

/** The code for the camera of a second device, as bright as the screen gets. */
@Composable
internal fun CodeScreen(b: Bill, warn: String = "", onClose: () -> Unit) = FullScreenDialog(Color.White, onClose) {
    val window = (LocalView.current.parent as? DialogWindowProvider)?.window
    SideEffect { window?.attributes = window?.attributes?.apply { screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_FULL } }
    val code by produceState<Bitmap?>(null, b) { value = withContext(Dispatchers.Default) { PaymentPicture.code(b)?.let { PaymentPicture.code(it, 900) } } }
    val ink = Color(0xFF141412)
    Column(Modifier.fillMaxSize().background(Color.White).safeDrawingPadding().verticalScroll(rememberScrollState()).padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
        code?.let { Image(it.asImageBitmap(), "Payment code", Modifier.fillMaxWidth().widthIn(max = 520.dp).aspectRatio(1f), filterQuality = FilterQuality.None) }
            ?: Text("No code can be made for this bill. Copy the details.", style = T.body, color = ink)
        if (warn.isNotEmpty()) Text(warn, style = T.bold, color = ink, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        Text("For a second device. A camera cannot scan the screen it is on.", style = T.bold, color = ink, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        Text(listOfNotNull(b.payee, b.amount?.let { BillSay.amount(it, b.currency) }).joinToString(", "), style = T.body, color = ink, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        Box(Modifier.heightIn(min = 52.dp).clip(PillShape).background(ink).clickable(role = Role.Button, onClick = onClose).padding(horizontal = 32.dp), contentAlignment = Alignment.Center) { Text("Close", style = T.bold, color = Color.White) }
    }
}

/** Where a bill or a letter comes from. */
@Composable
fun ScanSheet(onClose: () -> Unit, onCamera: () -> Unit, onPhoto: () -> Unit, onFile: () -> Unit) = PaperSheet(onClose) {
    PaperHead("Scan a bill or letter")
    Text("Caboose tells which one it is. For a bill, the code is enough. A letter of several pages is best picked as photos or as a PDF.", style = T.body, color = C.text)
    PrimaryButton("Take a photo", Modifier.fillMaxWidth()) { onClose(); onCamera() }
    OutlineButton("Pick photos of it", Modifier.fillMaxWidth()) { onClose(); onPhoto() }
    OutlineButton("Pick a PDF", Modifier.fillMaxWidth()) { onClose(); onFile() }
    Text("The words are read on this phone. A bill that can be read completely stays here. For a letter, or when a bill leaves something open, your server gets the words, never the picture. Caboose pays nothing and answers nobody.", style = T.small, color = C.text2)
}

/** Settings: which app is the bank. */
@Composable
fun BankSettings(prefs: Prefs, bank: BankPick) {
    var picking by remember { mutableStateOf(false) }
    Text("Where a scanned bill opens. Caboose hands over the payee, account, amount and reference, and never pays.", style = T.small, color = C.text2)
    ActionRow("My bank app", bank.name.ifEmpty { "Not picked yet" }, if (bank.id.isEmpty()) "Pick" else "Change") { picking = true }
    if (bank.id.isNotEmpty()) Box(Modifier.offset(x = (-8).dp)) { TextAction("Forget it", C.text2) { prefs.update { it.copy(bank = BankPick()) } } }
    if (picking) BankSheet(null, { picking = false }) { a -> prefs.update { it.copy(bank = it.bank.copy(id = a.id, name = a.name)) }; picking = false }
}
