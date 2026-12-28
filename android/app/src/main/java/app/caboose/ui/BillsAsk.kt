package app.caboose.ui

import android.app.DatePickerDialog
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.caboose.folders.*
import app.caboose.folders.Folder
import app.caboose.mail.*
import app.caboose.net.told
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** "Are these bills?": one card for each sender whose mails may be bills. An answer stays on the page with its Undo. */
@Composable
internal fun MaybePage(f: Folder, view: BillsView, nav: BillsNav, state: FolderState, today: LocalDate, /** Those of a medical bill while the lock is shut: they show no subject. */ locked: Map<Long, String>, onOpen: (FolderMail) -> Unit, onFill: (BillCase) -> Unit, onBack: () -> Unit) {
    val ctx = LocalContext.current; val zone = remember { ZoneId.systemDefault() }
    LaunchedEffect(view.maybes) { view.maybes.forEach { m -> if (nav.asked.none { it.sender == m.sender }) nav.asked += m } }
    fun answer(m: BillsPage.Maybe, yes: Boolean) = FolderDesk.word(ctx, f.id) { w ->
        val undo = w.answerBills(f.id, m.mails.map { it.id }.toSet(), yes)
        withContext(Dispatchers.Main) { nav.answers[m.sender] = BillsNav.Answer(m, yes, undo) }
        if (yes) FolderDesk.look(ctx, f.id, now = true)
    }
    fun undo(m: BillsPage.Maybe) { val a = nav.answers.remove(m.sender) ?: return; FolderDesk.word(ctx, f.id) { it.undoAnswer(f.id, a.undo) } }
    Shown("Are these bills?", onBack) {
        val open = nav.asked.filter { a -> a.sender in nav.answers || view.maybes.any { it.sender == a.sender } }
        if (open.any { it.sender !in nav.answers }) Text("Tap a mail to read it first.", style = T.small, color = C.text2)
        if (open.isEmpty()) Text("Nothing to ask any more.", style = T.body, color = C.text)
        for (m in open) key(m.sender) {
            val a = nav.answers[m.sender]
            if (a != null) Panel(fill = C.surface2) { Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                val (title, line) = if (a.yes) BillsPage.saidYes(m) else BillsPage.saidNo(m)
                Text(title, style = T.bold, color = C.text, modifier = Told); Text(glue(line), style = T.body, color = C.text)
                // The bill is there once the server read the mail. What it could not find is asked right here.
                val bill = view.cases.firstOrNull { c -> BillsPage.asks(c) && c.papers.any { p -> m.mails.any { it.id == p.mail } || state.mails.firstOrNull { it.id == p.mail }?.let { x -> m.mails.any { it.id == x.part } } == true } }
                Row(Modifier.offset(x = (-8).dp)) {
                    TextAction("Undo", C.text, "Undo: $title") { undo(m) }
                    if (a.yes && bill != null) TextAction(when (BillsPage.ask(bill.info)) { BillsPage.Ask.SUM -> "Add the amount"; BillsPage.Ask.DAY -> "Add the day"; else -> "Have a look" }, C.text) { onFill(bill) }
                }
            } } else Panel { Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val mail = m.mails.first()
                Column(Modifier.fillMaxWidth().clickable(onClickLabel = "read the mail", role = Role.Button) { onOpen(mail) }.semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(m.name, style = T.bold, color = C.text)
                    if (mail.id !in locked) Text(MailText.header(mail.subject).ifBlank { "No subject" }, style = T.body, color = C.text, maxLines = 3, overflow = TextOverflow.Ellipsis)
                    Text(days(BillsPage.came(m, zone, today)), style = T.small, color = C.text2)
                    Text(glue(BillsPage.names(mail)), style = T.body, color = C.text)
                }
                ButtonPair { OutlineButton("Not a bill", spoken = "Not a bill: ${m.name}") { answer(m, false) }; OutlineButton("It is a bill", spoken = "It is a bill: ${m.name}") { answer(m, true) } }
            } }
        }
    }
}

/** The one thing of a bill that could not be read or is in doubt, beside its paper: whether it has to be paid, the account, the total, or the day to pay by. */
@Composable
internal fun MissingPage(f: Folder, c: BillCase, cases: List<BillCase>, state: FolderState, files: List<FolderFile>, covered: Set<Long>, today: LocalDate, onPaper: (Long) -> Unit, snack: SnackbarHostState, /** Not one of this page, which an answer closes. */ scope: CoroutineScope, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val ask = BillsPage.ask(c.info)
    /** [counts] when the answer may count for the other bills of the company too, which the receipt says then. */
    suspend fun receipt(said: String, w: FolderWork, counts: Boolean) = if (counts) BillVendor.receipt(said, w.others(f.id, c.id), FolderBill.who(c.info.payee)) else said
    fun say(said: String, more: Boolean, counts: Boolean = false, word: suspend (FolderWork) -> List<FolderEntry>) {
        FolderDesk.word(ctx, f.id) { w -> val old = word(w).ifEmpty { return@word }; val all = receipt(said, w, counts); scope.launch { if (snack.offerUndo(ctx, BillsPage.did(c.name, all))) FolderDesk.word(ctx, f.id) { it.undo(f.id, entries = old) } } }
        // With the day missing too the page goes on to that.
        if (!more) onBack()
    }
    fun fill(said: String, more: Boolean, counts: Boolean = false, word: suspend (FolderWork) -> FolderEntry?) = say(said, more, counts) { listOfNotNull(word(it)) }
    fun paid() {
        FolderDesk.word(ctx, f.id) { w -> val ids = w.oldPaid(f.id, setOf(c.id)).ifEmpty { return@word }; scope.launch { if (snack.offerUndo(ctx, BillsPage.didPay(listOf(c.name)))) FolderDesk.word(ctx, f.id) { it.untell(f.id, ids) } } }
        onBack()
    }
    var naming by rememberSaveable(c.id) { mutableStateOf(false) }
    // What was said before this question came up can still be taken back.
    Shown(c.name, onBack, actions = {
        SheetMoreMenu(listOfNotNull(if (BillsPage.nameless(c)) null else MsgAction("Change the name", note = "Now ${c.name}") { naming = true },
            MsgAction("Not a bill", note = "It leaves your bills and the sums") { say(NOT_A_BILL, false) { it.notBill(f.id, c.id) } }), C.text, "More for this bill", c.name)
    }, snack = snack) {
        NamePart(c, naming, { naming = it }) { n -> say(BillsPage.renamed(n), true) { it.nameBill(f.id, c.id, n) } }
        val paper = c.current; val m = paper?.let { p -> state.mails.firstOrNull { it.id == p.mail } }
        val look = paperPage(listOfNotNull(m?.id), covered)
        if (m != null && !look.unlock) Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val file = files.firstOrNull { it.id == m.file && m.file != 0L }
            Box(Modifier.fillMaxWidth().clickable(onClickLabel = "open it", role = Role.Button) { onPaper(m.id) }.semantics(mergeDescendants = true) { contentDescription = if (m.isPaper) "The paper of ${c.name}" else "The mail of ${c.name}" }) {
                if (file != null) BoxWithConstraints(Modifier.fillMaxWidth()) { PaperMark(file, PaperLook.Size(maxWidth.value, if (bigText()) 130f else 200f, true)) }
                else Panel { Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(MailText.header(m.subject).ifBlank { "No subject" }, style = T.bold, color = C.text)
                    Text(m.text.lines().map { it.trim() }.filter { it.isNotEmpty() }.take(5).joinToString("\n"), style = T.body, color = C.text, maxLines = 6, overflow = TextOverflow.Ellipsis)
                } }
            }
            Text(if (m.isPaper) "Tap the paper to see it large." else "Tap the mail to read it.", style = T.small, color = C.text2)
        } else if (m != null) Panel { UnlockRow("Unlock to see the paper") { onPaper(m.id) } }
        if (ask == BillsPage.Ask.SENT) {
            // What else is in doubt is asked on this page after a no.
            val then = remember(c, m) { state.bills.firstOrNull { it.first.id == c.id }?.first?.let { e -> FolderBill.of(BillSide.pays(e, c.info, m?.text.orEmpty(), m?.let(FolderBill::codes).orEmpty())) } }
            fun answer(sent: Boolean) = say(if (sent) "Kept under Invoices you sent" else "It is a bill to pay", !sent && (then?.check == true || then?.missing?.isNotEmpty() == true), sent) { it.sentBill(f.id, c.id, sent) }
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(BillsPage.question(c.info), style = headText(), color = C.text)
                // Who is billed by a medical paper is under the lock with it.
                Text(glue(BillSide.line(if (billLocked(c, covered)) c.info.copy(billedTo = "") else c.info)), style = T.body, color = C.text)
            }
            // Nobody knows which one is likely, so none stands out.
            ButtonPair { OutlineButton("No, I have to pay it") { answer(false) }; OutlineButton("Yes, I sent it") { answer(true) } }
        } else if (ask == BillsPage.Ask.PAY || ask == BillsPage.Ask.ACCOUNT) {
            val codes = remember(m) { m?.let(FolderBill::codes).orEmpty() }
            // What else is in doubt is asked on this page next.
            fun answer(said: String, account: String = "") { val then = FolderBill.answered(c.info, m?.text.orEmpty(), codes, account); fill(said, then.check || then.missing.isNotEmpty()) { it.fillBill(f.id, c.id, account = account, owed = account.isEmpty()) } }
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(BillsPage.question(c.info), style = headText(), color = C.text)
                Text(BillsPage.checkWhy(c.info), style = T.body, color = C.text)
            }
            if (ask == BillsPage.Ask.ACCOUNT) {
                val both = remember(m) { FolderBill.accounts(m?.text.orEmpty(), codes) }
                Panel {
                    GoRow(app.caboose.bills.BillSay.account(both?.first ?: c.info.account), "In print", "take this account") { answer("Account saved", both?.first ?: c.info.account) }
                    if (both != null) { Rule(); GoRow(app.caboose.bills.BillSay.account(both.second), "In the code", "take this account") { answer("Account saved", both.second) } }
                }
                OutlineButton("Later", Modifier.fillMaxWidth(), onClick = onBack)
            } else ButtonPair {
                if (c.info.why == app.caboose.bills.Bill.COLLECTED) OutlineButton("It is taken by itself") { fill("Taken by itself", false, true) { it.fillBill(f.id, c.id, taken = true) } }
                else if (c.info.why == FolderBill.PAID) OutlineButton("It is paid") { paid() }
                else OutlineButton("Nothing to pay") { fill("Nothing to pay", false, true) { it.fillBill(f.id, c.id, nothing = true) } }
                PrimaryButton("I have to pay it") { answer("It is a bill to pay") }
            }
        } else if (ask == BillsPage.Ask.SUM) {
            var t by rememberSaveable(c.id) { mutableStateOf(c.current?.info?.amount ?: c.info.amount) }
            // The money of most bills, when the paper names none.
            var currency by rememberSaveable(c.id) { mutableStateOf(c.info.currency.ifEmpty { cases.map { it.info.currency }.filter { it.isNotEmpty() }.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key ?: runCatching { java.util.Currency.getInstance(java.util.Locale.getDefault()).currencyCode }.getOrNull() ?: "EUR" }) }
            val known = c.info.currency.isNotEmpty() && c.info.why != FolderBill.CURRENCY; val ok = BillMail.normalizeAmount(t)?.let { BillTotals.cents(it) }?.let { it > 0 } == true && currency.trim().length == 3
            val focus = remember { FocusRequester() }; LaunchedEffect(c.id) { runCatching { focus.requestFocus() } }
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(BillsPage.question(c.info), style = headText(), color = C.text)
                if (c.info.check) Text(BillsPage.checkWhy(c.info), style = T.body, color = C.text)
                SumField(t, { t = it }, "The total", focus) { style ->
                    if (known) Text(currency, style = style) else FilledField(currency, { currency = it }, { n -> n.filter(Char::isLetter).take(3).uppercase() }, Modifier.width(if (bigText()) 110.dp else 64.dp).semantics { contentDescription = "The currency, three letters" }, style)
                }
                c.due?.let { Text(days("${if (FolderBill.DAY in c.info.typed) "You typed the day" else "Read from the paper"}: pay by ${FolderBill.day(it, today)}."), style = T.small, color = C.text2) }
            }
            ButtonPair {
                OutlineButton("Later", onClick = onBack)
                PrimaryButton("Save", enabled = ok) { fill("${BillTotals.shown(BillMail.normalizeAmount(t) ?: t, currency)} saved", FolderBill.DAY in c.info.missing) { it.fillBill(f.id, c.id, amount = t, currency = currency) } }
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(BillsPage.question(c.info), style = headText(), color = C.text)
                Text(if (m?.isPaper == false) "The mail names no day." else "The paper names no day.", style = T.body, color = C.text)
            }
            ButtonPair {
                OutlineButton("There is no day") { fill("No day to pay by", false, true) { it.fillBill(f.id, c.id, noDay = true) } }
                PrimaryButton("Pick a day") { DatePickerDialog(ctx, { _, y, mo, d -> val day = LocalDate.of(y, mo + 1, d); fill("Pay by ${FolderBill.day(day, today)}", false) { it.fillBill(f.id, c.id, day = day) } }, today.year, today.monthValue - 1, today.dayOfMonth).show() }
            }
            Text("Without a day it stands last under To pay next, and nothing reminds you.", style = T.small, color = C.text2)
        }
    }
}

/** One line that can have words in it already: they are gone on from their end. A field that holds plain text begins before them. [keep] leaves of what is typed what belongs here. */
@Composable
internal fun FilledField(value: String, onChange: (String) -> Unit, keep: (String) -> String, modifier: Modifier, style: androidx.compose.ui.text.TextStyle, keyboard: KeyboardOptions = KeyboardOptions.Default) {
    var held by remember { mutableStateOf(TextFieldValue(value, TextRange(value.length))) }
    BasicTextField(if (held.text == value) held else TextFieldValue(value, TextRange(value.length)), { n ->
        // What is left out before the caret takes the caret back with it.
        val kept = keep(n.text); held = if (kept == n.text) n else TextFieldValue(kept, TextRange(minOf(keep(n.text.take(n.selection.end)).length, kept.length))); onChange(kept)
    }, modifier, textStyle = style, singleLine = true, cursorBrush = SolidColor(C.accent), keyboardOptions = keyboard)
}

/** The box for a sum of money, [said] is what it asks for. [after] stands behind it: the currency. */
@Composable
internal fun SumField(value: String, onChange: (String) -> Unit, said: String, focus: FocusRequester, after: @Composable (androidx.compose.ui.text.TextStyle) -> Unit) =
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(C.surface).border(2.dp, C.text, RoundedCornerShape(14.dp)).padding(14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        val style = T.bold.copy(fontSize = 22.sp, lineHeight = 28.sp, color = C.text)
        FilledField(value, onChange, { n -> n.filter { it.isDigit() || it == '.' || it == ',' }.take(12) }, Modifier.weight(1f).focusRequester(focus).semantics { contentDescription = said }, style, KeyboardOptions(keyboardType = KeyboardType.Decimal))
        after(style)
    }

/** The invoices that the person sent: nothing on them is to pay. Each one opens its paper, and can go back to the bills. */
@Composable
internal fun SentPage(f: Folder, sent: List<BillsPage.Sent>, /** The rows under the lock, see [PrivatePapers.covered]. */ covered: Set<Long>, closed: Boolean, snack: SnackbarHostState, scope: CoroutineScope, onPaper: (Long) -> Unit, onBack: () -> Unit) {
    val ctx = LocalContext.current; var shown by remember { mutableIntStateOf(BillsPage.MORE) }
    fun back(s: BillsPage.Sent) = FolderDesk.word(ctx, f.id) { w ->
        val old = w.sentBill(f.id, s.id, sent = false).ifEmpty { return@word }
        scope.launch { if (snack.offerUndo(ctx, BillsPage.did(s.name, "It is a bill to pay"))) FolderDesk.word(ctx, f.id) { it.undo(f.id, entries = old) } }
    }
    Shown("Invoices you sent", onBack, snack = snack) {
        Text(if (sent.isEmpty()) "Nothing here any more." else "Others pay these to you, so there is nothing to pay.", style = T.body, color = C.text)
        for (one in sent.take(shown)) key(one.id) { val s = if (lockHides(one.hidden(covered))) one.shut else one; Panel { Column(Modifier.fillMaxWidth()) {
            MoneyRow(s.name, s.amount, s.line, Lamp.none, "", listOf(if (s.name == BillSide.NAMELESS) s.name else "Invoice to ${s.name}", s.amount, s.line).filter { it.isNotEmpty() }.joinToString(". ") + ".") { onPaper(s.mail) }
            if (!closed) { Rule(); Box(Modifier.fillMaxWidth().padding(14.dp)) { OutlineButton("This is a bill I have to pay", Modifier.fillMaxWidth(), spoken = "${if (s.name == BillSide.NAMELESS) "This invoice" else "The invoice to ${s.name}"} is a bill I have to pay") { back(s) } } }
        } } }
        if (sent.size > shown) Panel { GoRow("${sent.size - shown} more", "", "show them") { shown += BillsPage.MORE } }
    }
}

/** What was read and gave no bill, as far as it is kept: nothing is kept of a mail that was left out. */
@Composable
internal fun NoBillPage(f: Folder, state: FolderState, today: LocalDate, /** Those under the lock now, each with the name of its bill, which is all that its row says. */ locked: Map<Long, String>, onOpen: (FolderMail) -> Unit, onAgain: (FolderMail) -> Unit, onNotThis: (FolderMail) -> Unit, snack: SnackbarHostState, scope: CoroutineScope, onBack: () -> Unit) {
    val ctx = LocalContext.current; val zone = remember { ZoneId.systemDefault() }; val none = remember(state) { BillsPage.noBill(state) }
    fun day(at: Long) = FolderBill.day(Instant.ofEpochMilli(at).atZone(zone).toLocalDate(), today)
    fun name(m: FolderMail) = locked[m.id] ?: BillMail.cleanWho(m.senderName).ifEmpty { "A paper" }
    fun takeBack(m: FolderMail, e: FolderEntry) = FolderDesk.word(ctx, f.id) { w -> val old = w.takeBack(f.id, e.id).ifEmpty { return@word }
        scope.launch { if (snack.offerUndo(ctx, BillsPage.did(name(m), BillVendor.TOOK_BACK))) FolderDesk.word(ctx, f.id) { it.undo(f.id, entries = old) } } }
    Shown("Read, but no bill", onBack, snack = snack) {
        if (none.isEmpty()) Text("Nothing here any more.", style = T.body, color = C.text)
        else {
            var shown by remember { mutableIntStateOf(BillsPage.MORE) }
            Panel { none.take(shown).forEachIndexed { i, m -> if (i > 0) Rule()
                val said = state.nothing[m.id]
                WithMenu(listOfNotNull(said?.let { e -> MsgAction(BillVendor.TAKE_BACK, note = FolderBill.of(e)?.let(BillVendor::returns).orEmpty()) { takeBack(m, e) } }, MsgAction("Read it again", note = "Your server looks for a bill once more") { onAgain(m) }, MsgAction("Take it out", note = "It goes from this folder") { onNotThis(m) }), "More for ${locked[m.id] ?: m.subject}") { mod -> Box(mod) { MailRow(name(m), if (m.id in locked) "Unlock to read it" else m.subject, day(m.at) + (said?.takeIf { m.id !in locked }?.let(FolderBill::of)?.let { ". " + BillVendor.none(it) }.orEmpty())) { onOpen(m) } } }
            }; if (none.size > shown) { Rule(); GoRow("${none.size - shown} more") { shown += BillsPage.MORE } } }
        }
    }
}

/** What came of the mails that the person put in, until it is closed. */
@Composable
internal fun AddedCard(f: Folder, a: BillsPage.Added, locked: Map<Long, String>, snack: SnackbarHostState, scope: CoroutineScope, onNotThis: (FolderMail) -> Unit) {
    val ctx = LocalContext.current
    fun done() = FolderDesk.word(ctx, f.id) { FolderCare(it).tell(f.id) { t -> t.copy(added = emptyList()) } }
    fun isBill(m: FolderMail) = FolderDesk.word(ctx, f.id) { w ->
        val undo = w.answerBills(f.id, setOf(m.id), true); FolderDesk.look(ctx, f.id, now = true)
        scope.launch { if (snack.offerUndo(ctx, BillsPage.did(locked[m.id] ?: BillMail.cleanWho(m.senderName).ifEmpty { "A paper" }, "Read as a bill"))) FolderDesk.word(ctx, f.id) { it.undoAnswer(f.id, undo) } }
    }
    Panel(border = if (a.reading > 0) C.amber else C.line, fill = if (a.reading > 0) C.amberBg else C.surface) { Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(a.title, style = T.bold, color = C.text, modifier = Told)
        if (a.reading > 0) Text("You can leave this page.", style = T.body, color = C.text)
        a.none.forEach { m ->
            val name = locked[m.id] ?: MailText.header(m.subject).ifBlank { "No subject" }
            if (a.all > 1) Text("No bill found in \"$name\".", style = T.body, color = C.text) else Text(name, style = T.body, color = C.text)
            ButtonPair { OutlineButton("Take it out", spoken = "Take it out: $name") { onNotThis(m) }; OutlineButton("It is a bill", spoken = "It is a bill: $name") { isBill(m) } }
        }
        if (a.reading == 0) Box(Modifier.offset(x = (-8).dp)) { TextAction("Close", C.text, "Close what came of the mails", ::done) }
    } }
}

@Composable
private fun MailRow(who: String, subject: String, line: String, say: String = "open the mail", onOpen: () -> Unit) = Column(Modifier.opens(say, onOpen).semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(2.dp)) {
    Text(who, style = T.bold, color = C.text); Text(MailText.header(subject).ifBlank { "No subject" }, style = T.body, color = C.text); Text(days(line), style = T.small, color = C.text2)
}

internal const val NOT_A_BILL = "Not a bill. It is under Read, but no bill"
internal const val MISSING_BILL = "Is a bill missing?"
internal const val MISSING_BILL_NOTE = "Find its mail, or add the paper"

/** Where to look, for Your bills: each mailbox with what was looked at and found, and the way to a mail that was missed. */
@Composable
internal fun BillsWhere(f: Folder, view: BillsView, state: FolderState, today: LocalDate, onNone: () -> Unit, onMissing: () -> Unit, onClose: () -> Unit) {
    val ctx = LocalContext.current; val scope = rememberCoroutineScope(); val mail = view.mail ?: return
    val since = remember(f.told, f.createdAt) { FolderCheck.date(FolderTold.of(f).billsSince) ?: BillMail.sinceDate(Instant.ofEpochMilli(f.createdAt).atZone(ZoneId.systemDefault()).toLocalDate()) }
    val of = remember(view.cases, state) { BillsPage.boxes(view.cases, state) }
    PickSheet("Where to look", onClose) {
        if (mail.boxes.isEmpty()) Text("Caboose can look in your mail once a mailbox is connected.", style = T.body, color = C.text)
        else Panel { MailboxRows(mail.boxes, mail.on, onChange = { id, on -> scope.launch { turnMailbox(ctx, f, id, on) } }, showAddress = false, note = { b -> if (b.id !in mail.on) "Off" else mail.reach.firstOrNull { it.boxId == b.id }?.let { BillsPage.box(it, of[b.id] ?: 0, since) } ?: "On" }) }
        val none = remember(state) { BillsPage.noBill(state).size }
        Panel {
            if (none > 0) { GoRow("Read, but no bill", BillsPage.mails(none)) { onClose(); onNone() }; Rule() }
            GoRow(MISSING_BILL, MISSING_BILL_NOTE, "add it") { onClose(); onMissing() }
        }
        if (f.checkedAt > 0 && mail.on.isNotEmpty()) Text("Checked ${BillsPage.checked(f.checkedAt, ZoneId.systemDefault(), today)}.", style = T.small, color = C.text2)
        Text(BILLS_MAIL, style = T.small, color = C.text2)
    }
}

/** Turns a mailbox of Your bills on or off. One that is on is looked through at once. */
internal suspend fun turnMailbox(ctx: Context, folder: Folder, id: String, on: Boolean) {
    val chosen = folder.boxIds()
    FolderDesk.dao(ctx).setBoxes(folder.id, (if (on) chosen + id else chosen - id).joinToString(","))
    if (folder.kind == Folder.BILLS) {
        FolderDesk.syncBillsReadStatus(ctx, folder.id)
        if (on) FolderDesk.look(ctx, folder.id, now = true)
    }
}
