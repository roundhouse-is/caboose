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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogWindowProvider
import app.caboose.bills.*
import app.caboose.data.Message
import app.caboose.data.Prefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDate

private const val ONLY_YOU = "Your bank app shows the transfer. Check it there. Only you can send it."
private const val BANK_NAME = "Your bank checks the name. Stop if it warns you."

/** Everything the card asks a person to type or to pick, one at a time. */
private sealed interface BillAsk {
    data class Type(val field: String, val title: String, val start: String) : BillAsk
    data object Bank : BillAsk
    data object Leave : BillAsk
    data object Copy : BillAsk
    data object Code : BillAsk
}

/** The card of a bill. The app draws it from what it read itself: no model can make one or change a number on it. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BillCardRow(m: Message, desk: BillDesk, prefs: Prefs, temporary: Boolean) {
    val n = remember(m.content) { BillNote.of(m) } ?: return
    val b = n.bill; val today = remember { LocalDate.now() }; val ctx = LocalContext.current
    var ask by remember(m.id) { mutableStateOf<BillAsk?>(null) }
    var whole by remember(m.id) { mutableStateOf(b.kind == Bill.PAY) }
    val notices = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { desk.remind(m) }
    fun remind() { if (android.os.Build.VERSION.SDK_INT >= 33 && !app.caboose.work.Notif.canPost(ctx)) notices.launch(Manifest.permission.POST_NOTIFICATIONS) else desk.remind(m) }
    fun go() {
        val bank = prefs.value.bank
        if (b.link != null && n.took != false && BillCode.read(b.link!!)?.kind == BillCode.PAYME) { desk.public(m); return }
        if (bank.id.isEmpty() || desk.gone()) { ask = BillAsk.Bank; return }
        when (desk.ways(n).firstOrNull()) { null -> ask = BillAsk.Copy; Way.saved -> ask = BillAsk.Leave; else -> desk.hand(m, desk.ways(n).first()) }
    }

    Column(Modifier.fillMaxWidth().padding(start = gutter()).clip(CardShape).background(C.surface).border(2.dp, if (n.paidOn != null) C.green else C.edge, CardShape).padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        when {
            b.kind == Bill.SEVERAL -> { Head("This page has two payments. Which one?".takeIf { b.options.size == 2 } ?: "This page has ${b.options.size} payments. Which one?")
                b.options.forEach { c -> Choice(c.amount?.let { BillSay.amount(it, c.currency) } ?: "No amount", listOfNotNull(c.payee, c.reference).joinToString(", ")) { desk.edit(m) { it.copy(bill = BillRead.pick(it.bill, c)) } } }
                return@Column }
            !whole -> { Head(b.payee ?: "Bill"); Line(if (b.kind == Bill.CREDIT) BillSay.CREDIT else BillSay.COLLECTED, C.amber)
                TextAction("Show the details") { whole = true }
                return@Column }
        }
        Head(b.payee?.let { "Pay $it" } ?: "Pay a bill")
        if (b.kind != Bill.PAY) Line(if (b.kind == Bill.CREDIT) BillSay.CREDIT else BillSay.COLLECTED, C.amber)
        b.amount?.let { Display(BillSay.amount(it, b.currency), if (bigText()) 28 else 36) }
        BillSay.due(b, today)?.let { Text(it, style = T.body, color = C.text) }
        n.again?.let { Line("You marked this bill as paid on ${BillSay.date(it, today)}.", C.amber) }

        val dir = m.mediaPath?.substringBeforeLast('/')
        val strips by produceState<Bitmap?>(null, n.strips) { if (n.strips.isNotEmpty() && dir != null) value = withContext(Dispatchers.IO) { runCatching { BitmapFactory.decodeFile("$dir/${n.strips}") }.getOrNull() } }
        val closed = n.paidOn != null
        @Composable fun field(key: String, title: String, value: String?, mark: Mark, style: TextStyle, none: String, start: String = value.orEmpty()) =
            BillField(title, value, BillSay.mark(mark, key in n.typed, n.matched), key in b.look && !n.matched && !closed, style, none, strips.takeIf { !n.matched && !closed }, n.cuts[key].takeIf { mark == Mark.compare || mark == Mark.missing }) { if (!closed) ask = BillAsk.Type(key, title, start) }

        // The name and the amount stand above already, and come again only when there is something to look at.
        if (b.marks.payee == Mark.compare && !n.matched || b.payee == null) field("payee", "Payee", b.payee, b.marks.payee, T.bold, "Type who gets the money")
        if (b.marks.amount == Mark.compare && !n.matched || b.amount == null) field("amount", "Amount", b.amount?.let { BillSay.amount(it, b.currency) }, b.marks.amount, T.bold, "Type the amount", b.amount.orEmpty())
        val accountOff = b.differs.firstOrNull { it.field == "account" }
        if (b.accounts.isNotEmpty() && b.account == null) {
            Text("This bill has ${if (b.accounts.size == 2) "two" else "${b.accounts.size}"} accounts. Which one is for this payment?", style = T.bold, color = C.text)
            b.accounts.forEach { a -> Choice(BillSay.account(a), "") { desk.edit(m) { it.type("account", a).let { x -> x.copy(typed = x.typed - "account") } } } }
        } else if (accountOff == null) {
            if (b.account == null && b.wrong.isNotEmpty()) Line(BillSay.MISREAD, C.accent)
            field("account", "Account", b.account?.let(BillSay::account), b.marks.account, T.monoB.copy(fontSize = 16.sp, lineHeight = 23.sp), "Type the account number", b.account?.let(BillSay::account) ?: b.wrong.firstOrNull()?.let(BillSay::account).orEmpty())
        }
        field("reference", "Reference", b.reference?.let { if (Checks.reference(it)) BillSay.account(it) else it }, b.marks.reference, T.bold, "None found. Type one", b.reference.orEmpty())
        if (b.due == null && !closed) TextAction("Add the date to pay by") { ask = BillAsk.Type("due", "Date to pay by", "") }

        if (closed) {
            Line("Noted as paid on ${BillSay.date(n.paidOn!!, today)}. " + if (temporary) "Nothing of it is kept." else "The bill is filed in this chat.", C.green)
            Box(Modifier.offset(x = (-8).dp)) { TextAction("Not paid after all", C.text2) { desk.unpaid(m) } }
            return@Column
        }

        // Red only where two facts disagree.
        b.differs.firstOrNull()?.let { d ->
            Column(Modifier.fillMaxWidth().clip(CardShape).background(C.redBg).border(2.dp, C.accent, CardShape).padding(12.dp).semantics { liveRegion = LiveRegionMode.Polite }, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(BillSay.differs(d, b.currency), style = T.bold, color = C.text)
                Text("Look at the bill, or call the sender on a number you already have. Then pick one.", style = T.small, color = C.text)
                fun shown(v: String) = if (d.field == "account") BillSay.account(v) else BillSay.amount(v, b.currency)
                Choice(shown(d.code), "From the code") { desk.edit(m) { it.pick(d, print = false) } }
                Choice(shown(d.print), "From the print") { desk.edit(m) { it.pick(d, print = true) } }
            }
            return@Column
        }
        // One line at most: the account that changed says more than the country.
        if (n.before != null) Line(BillSay.changed(n.before), C.amber) else b.abroad?.let { Text(BillSay.abroad(it), style = T.small, color = C.text2) }
        val asksNow = n.way != null

        if (asksNow) After(m, n, desk, prefs.value.bank.name, temporary, ::remind, { ask = BillAsk.Copy }, ::go, { ask = BillAsk.Leave })
        else if (b.payee == null || b.account == null || b.amount == null) Text("Type what is missing from the bill.", style = T.small, color = C.text2)
        else if (b.look.isNotEmpty() && !n.matched) {
            Text("Compare the amber lines with your bill.", style = T.body, color = C.text)
            PrimaryButton("They match", Modifier.fillMaxWidth()) { desk.change(m) { x, _ -> x.copy(matched = true) } }
        } else {
            PrimaryButton("Open in my bank app", Modifier.fillMaxWidth()) { go() }
            Text("$ONLY_YOU $BANK_NAME", style = T.small, color = C.text2)
        }
        if (!asksNow) n.remindOn?.let { Text("Reminder on ${BillSay.date(it, today)}.", style = T.small, color = C.text2) }
        if (b.account != null && b.payee != null) FlowRow(Modifier.offset(x = (-8).dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            // What the question above offers already is not said twice.
            if (n.took != false) TextAction("Copy details", C.text) { ask = BillAsk.Copy }
            if (!temporary && n.remindOn == null && !n.notYet) TextAction("Remind me", C.text) { remind() }
            if (n.ready) TextAction("Show the code", C.text) { ask = BillAsk.Code }
            if (!asksNow) TextAction("I paid it", C.text) { desk.paid(m) }
        }
    }

    when (val a = ask) {
        is BillAsk.Type -> TypeDialog(a, { ask = null }) { v -> desk.edit(m) { it.type(a.field, v) }; ask = null }
        BillAsk.Bank -> BankSheet(prefs.value.bank.name.takeIf { desk.gone() }, { ask = null }) { desk.choose(it); ask = null; go() }
        BillAsk.Leave -> LeaveSheet(prefs.value.bank.name, { ask = null }) { ask = null; desk.hand(m, Way.saved) }
        BillAsk.Copy -> CopySheet(b) { ask = null }
        BillAsk.Code -> CodeScreen(b) { ask = null }
        null -> {}
    }
}

/** What to ask once the person is back from the bank app. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun After(m: Message, n: BillNote, desk: BillDesk, bank: String, temporary: Boolean, remind: () -> Unit, copy: () -> Unit, again: () -> Unit, saved: () -> Unit) =
    Column(Modifier.fillMaxWidth().clip(CardShape).background(C.surface2).padding(12.dp).semantics { liveRegion = LiveRegionMode.Polite }, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val today = LocalDate.now()
        when {
            n.took == null -> {
                Text(if (n.way == Way.saved) "Did $bank fill in the details from the saved picture?" else "Did your bank app open with the details?", style = T.bold, color = C.text)
                ButtonPair { OutlineButton("No") { desk.took(m, false) }; PrimaryButton("Yes") { desk.took(m, true) } }
            }
            n.took == false -> {
                // What did not work is now the last way, so the first one left is another, or there is none.
                val next = remember(n) { desk.ways(n).firstOrNull()?.takeIf { it != n.way } }
                Text(if (next != null) "Then try another way." else "Then copy the details, or scan the code with a second device.", style = T.bold, color = C.text)
                when (next) { null -> {}; Way.saved -> PrimaryButton("Save picture", Modifier.fillMaxWidth(), onClick = saved); else -> PrimaryButton(if (next == Way.pdf) "Send it as a PDF" else "Send the payment picture", Modifier.fillMaxWidth()) { desk.hand(m, next) } }
                if (m.mediaPath != null) OutlineButton("Send the original bill", Modifier.fillMaxWidth()) { desk.original(m) }
                if (n.way == Way.saved) OutlineButton("Try the saved picture again", Modifier.fillMaxWidth(), onClick = saved)
                OutlineButton("Copy details", Modifier.fillMaxWidth(), onClick = copy)
                ButtonPair { OutlineButton("Not yet paid") { desk.change(m) { x, _ -> x.copy(way = null, took = null) } }; OutlineButton("Paid") { desk.paid(m) } }
            }
            n.notYet && !temporary && n.remindOn == null -> {
                Text("Remind you on ${BillSay.date(BillSay.remindOn(n.bill.due, today).toString(), today)}?", style = T.bold, color = C.text)
                ButtonPair { OutlineButton("No") { desk.change(m) { x, _ -> x.copy(way = null, took = null, notYet = false) } }; PrimaryButton("Remind me", onClick = remind) }
            }
            else -> {
                Text("Did you pay it?", style = T.bold, color = C.text)
                ButtonPair { OutlineButton("Not yet") { if (temporary || n.remindOn != null) desk.change(m) { x, _ -> x.copy(way = null, took = null) } else desk.notYet(m) }; PrimaryButton("Paid") { desk.paid(m) } }
                Box(Modifier.offset(x = (-8).dp)) { TextAction("Open ${bank.ifEmpty { "my bank app" }} again", C.text, onClick = again) }
                n.remindOn?.let { Text("Reminder on ${BillSay.date(it, today)}.", style = T.small, color = C.text2) }
            }
        }
    }

@Composable private fun Head(text: String) = Text(text, style = T.bold.copy(fontSize = 18.sp, lineHeight = 24.sp), color = C.text, modifier = Modifier.semantics { heading() })

@Composable private fun Line(text: String, lamp: Color) = Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(8.dp)) { Box(Modifier.padding(top = 6.dp)) { Lamp(lamp) }; Text(text, style = T.small, color = C.text) }

@Composable private fun Choice(title: String, detail: String, onClick: () -> Unit) =
    Column(Modifier.fillMaxWidth().heightIn(min = 52.dp).clip(CardShape).border(2.dp, C.edge, CardShape).focusRing(CardShape).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 14.dp, vertical = 12.dp), verticalArrangement = Arrangement.Center) {
        Text(title, style = T.bold, color = C.text); if (detail.isNotEmpty()) Text(detail, style = T.small, color = C.text2)
    }

/** One line of the card. A tap lets the person type it. [look] makes it amber, with the place on the bill under it. */
@Composable
private fun BillField(title: String, value: String?, mark: String, look: Boolean, style: TextStyle, none: String, strips: Bitmap?, cut: Spot?, onType: () -> Unit) =
    Column(Modifier.fillMaxWidth().then(if (look) Modifier.clip(CardShape).background(C.amberBg).border(2.dp, C.amber, CardShape) else Modifier).focusRing(CardShape).clickable(role = Role.Button, onClickLabel = "Change", onClick = onType)
        .semantics(mergeDescendants = true) {}.heightIn(min = 48.dp).padding(horizontal = if (look) 12.dp else 0.dp, vertical = if (look) 10.dp else 2.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(if (mark.isEmpty()) title else "$title · $mark", style = T.small, color = if (look) C.text else C.text2)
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

/** Without the empty paper at the end of the line, so that the words come as large as they can. */
private fun inked(b: Bitmap): Bitmap {
    val px = IntArray(b.width * b.height).also { b.getPixels(it, 0, b.width, 0, 0, b.width, b.height) }
    val last = (b.width - 1 downTo 0).firstOrNull { x -> (0 until b.height).count { y -> android.graphics.Color.green(px[y * b.width + x]) < 110 } > 1 } ?: return b
    return Bitmap.createBitmap(b, 0, 0, (last + b.height / 2).coerceIn(1, b.width), b.height)
}

/** Says what is wrong with what was typed, and never puts it right by itself. */
@Composable
private fun TypeDialog(a: BillAsk.Type, onClose: () -> Unit, onSave: (String) -> Unit) {
    var t by remember { mutableStateOf(a.start) }; var wrong by remember { mutableStateOf("") }
    AlertDialog(onDismissRequest = onClose, containerColor = C.surface, title = { Text(a.title, style = T.bold, color = C.text) },
        text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Field(t, when (a.field) { "amount" -> "84.30"; "due" -> "28.12.2026"; else -> a.title }, singleLine = a.field == "amount" || a.field == "due", mono = a.field == "account", label = a.title) { t = it; wrong = "" }
            if (wrong.isNotEmpty()) Text(wrong, style = T.small, color = C.accentText, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Assertive })
        } },
        confirmButton = { TextAction("Save") { when (val r = BillTyped.check(a.field, t)) { is BillTyped.Ok -> onSave(r.value); is BillTyped.No -> wrong = r.why } } },
        dismissButton = { TextAction("Cancel", C.text2, onClose) })
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BillSheet(onClose: () -> Unit, content: @Composable ColumnScope.() -> Unit) = ModalBottomSheet(onDismissRequest = onClose, sheetState = wholeSheet(), containerColor = C.bg, contentColor = C.text, shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).navigationBarsPadding().padding(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp), content = content)
}

/** The apps of this phone, likely banks first. The list stays on the phone. [gone] is the name of one that was removed. */
@Composable
fun BankSheet(gone: String?, onClose: () -> Unit, onPick: (BankApp) -> Unit) {
    val ctx = LocalContext.current
    val all by produceState<List<BankApp>?>(null) { value = withContext(Dispatchers.IO) { BankApps.all(ctx) } }
    BillSheet(onClose) {
        Head(if (gone != null) "Your bank app is gone. Pick another one." else "Which app is your bank?")
        Text("You can change this in Settings.", style = T.small, color = C.text2)
        val (first, rest) = all.orEmpty().partition(BankApps::bank)
        LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(first, key = { it.id }) { a -> Choice(a.name, if (a.ways.size > 1) "Takes the payment from Caboose" else "") { onPick(a) } }
            if (first.isNotEmpty() && rest.isNotEmpty()) item("rest") { Section("Other apps", modifier = Modifier.padding(top = 8.dp)) }
            items(rest, key = { it.id }) { a -> Choice(a.name, "") { onPick(a) } }
        }
    }
}

/** For a bank app that takes nothing from other apps. The last thing the person reads before the app changes. */
@Composable
private fun LeaveSheet(bank: String, onClose: () -> Unit, onGo: () -> Unit) = BillSheet(onClose) {
    Head("Save the picture, then open $bank")
    Text("In your bank app: Send, scan the code, pick the saved picture.", style = T.bold, color = C.text)
    Text("A camera cannot scan the screen it is on, so Caboose saves the payment picture to your photos. It is deleted there when you say that you paid.", style = T.body, color = C.text)
    Text("Only you can send the transfer. $BANK_NAME", style = T.small, color = C.text2)
    PrimaryButton("Save picture and open $bank", Modifier.fillMaxWidth(), onClick = onGo)
}

@Composable
private fun CopySheet(b: Bill, onClose: () -> Unit) {
    val ctx = LocalContext.current; var copied by remember { mutableStateOf("") }
    BillSheet(onClose) {
        Head("Copy details")
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("Payee" to b.payee, "Account" to b.account, "Amount" to b.amount, "Reference" to b.reference).forEach { (title, v) -> if (v != null) {
                val shown = when (title) { "Account" -> BillSay.account(v); "Amount" -> BillSay.amount(v, b.currency); else -> v }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Column(Modifier.weight(1f)) { Text(title, style = T.small, color = C.text2); Text(shown, style = T.bold, color = C.text) }
                    TextAction(if (copied == title) "Copied" else "Copy", C.accentText, "${if (copied == title) "Copied" else "Copy"} ${title.lowercase()}") {
                        // As German banks take it, with a comma.
                        copy(ctx, if (title == "Amount" && b.account.orEmpty().take(2) in setOf("DE", "AT")) v.replace('.', ',') else v); copied = title }
                }
            } }
        }
    }
}

private fun copy(ctx: Context, text: String) = ctx.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("payment", text))

/** The code for the camera of a second device, as bright as the screen gets. */
@Composable
private fun CodeScreen(b: Bill, onClose: () -> Unit) = FullScreenDialog(Color.White, onClose) {
    val window = (LocalView.current.parent as? DialogWindowProvider)?.window
    SideEffect { window?.attributes = window?.attributes?.apply { screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_FULL } }
    val code by produceState<Bitmap?>(null, b) { value = withContext(Dispatchers.Default) { PaymentPicture.code(b)?.let { PaymentPicture.code(it, 900) } } }
    val ink = Color(0xFF141412)
    Column(Modifier.fillMaxSize().background(Color.White).safeDrawingPadding().verticalScroll(rememberScrollState()).padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
        code?.let { Image(it.asImageBitmap(), "Payment code", Modifier.fillMaxWidth().widthIn(max = 520.dp).aspectRatio(1f), filterQuality = FilterQuality.None) }
            ?: Text("No code can be made for this bill. Copy the details.", style = T.body, color = ink)
        Text("For a second device. A camera cannot scan the screen it is on.", style = T.bold, color = ink, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        Text(listOfNotNull(b.payee, b.amount?.let { BillSay.amount(it, b.currency) }).joinToString(", "), style = T.body, color = ink, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        Box(Modifier.heightIn(min = 52.dp).clip(PillShape).background(ink).clickable(role = Role.Button, onClick = onClose).padding(horizontal = 32.dp), contentAlignment = Alignment.Center) { Text("Close", style = T.bold, color = Color.White) }
    }
}

/** Where a bill comes from. */
@Composable
fun ScanSheet(onClose: () -> Unit, onCamera: () -> Unit, onPhoto: () -> Unit, onFile: () -> Unit) = BillSheet(onClose) {
    Head("Scan a bill")
    Text("Hold the bill in the frame. The code is enough.", style = T.body, color = C.text)
    PrimaryButton("Take a photo", Modifier.fillMaxWidth()) { onClose(); onCamera() }
    OutlineButton("Pick photos of it", Modifier.fillMaxWidth()) { onClose(); onPhoto() }
    OutlineButton("Pick a PDF", Modifier.fillMaxWidth()) { onClose(); onFile() }
    Text("Caboose reads it on this phone and pays nothing. Your server is asked only when a bill without a code leaves something open. It then gets the words, never the picture.", style = T.small, color = C.text2)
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

/** Somebody who was paid before, in the list of what Caboose remembers. */
@Composable
fun PayeeRow(p: Payee, onForget: () -> Unit) =
    Row(Modifier.fillMaxWidth().clip(CardShape).background(C.surface).padding(start = 14.dp, end = 4.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(p.name, style = T.body, color = C.text)
            Text(BillSay.account(p.account), style = T.mono, color = C.text2)
            Text("${if (p.bills == 1) "1 bill" else "${p.bills} bills"}, last on ${BillSay.date(java.time.Instant.ofEpochMilli(p.last).atZone(java.time.ZoneId.systemDefault()).toLocalDate().toString(), LocalDate.now())}", style = T.small, color = C.text2)
        }
        IconBtn(Ic.Close, "Forget payee: ${p.name}", C.text3, onForget)
    }
