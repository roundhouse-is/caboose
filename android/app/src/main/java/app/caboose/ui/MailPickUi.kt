package app.caboose.ui

import android.app.Application
import android.app.DatePickerDialog
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import app.caboose.folders.FolderMail
import app.caboose.mail.*
import app.caboose.net.told
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.ZoneId

/** Where the page to pick mails was opened from: [folder] for one, or 0 for a chat. [words] are looked for at once. */
data class PickAsk(val purpose: PickFor, val folder: Long = 0, val words: String = "", val room: Int = purpose.most)

/** Holds the page to pick mails over a turn of the phone or a change of the text size. */
class MailPickVm(app: Application) : AndroidViewModel(app) {
    val picker = MutableStateFlow<MailPicker?>(null)
    var ask: PickAsk? = null; private set
    var typing by mutableStateOf(""); var reading by mutableStateOf<PickRow?>(null)
    var busy by mutableStateOf(""); var fault by mutableStateOf("")
    /** Files that do not go along, by the key of the mail and the number of the part. */
    val skip = mutableStateListOf<Pair<String, String>>()
    private var trouble = emptyList<String?>()

    fun open(a: PickAsk, links: (() -> List<Linked>)? = null) {
        if (ask == a && picker.value != null) return
        ask = a; typing = a.words; load(links, a.words, PickTime(), emptyList())
    }
    private var source: (() -> List<Linked>)? = null
    private fun load(links: (() -> List<Linked>)?, words: String, time: PickTime, kept: List<PickRow>) {
        if (links != null) source = links; val a = ask ?: return
        viewModelScope.launch {
            val l = withContext(Dispatchers.IO) { (source ?: { MailHub.linkedAll(getApplication()) })() }
            trouble = l.map { it.trouble }; val old = picker.value
            picker.value = MailPicker(l, a.purpose, room = a.room).also { p -> kept.forEach(p::tick); if (words.isBlank()) p.time(time) else { p.find(words); if (time != PickTime()) p.time(time) } }
            old?.close()
        }
    }
    /** Back from the page of a sign-in: the mailbox that needed it is asked now, and what was set and ticked is still there. */
    fun back() {
        val p = picker.value ?: return; if (p.state.value.boxes.values.none { it == PickBox.SIGN_IN }) return
        viewModelScope.launch {
            val now = withContext(Dispatchers.IO) { (source ?: { MailHub.linkedAll(getApplication()) })().map { it.trouble } }
            if (now != trouble) p.state.value.let { load(null, it.typed, it.time, it.picked) }
        }
    }
    fun find(words: String, address: String = "") { typing = words; picker.value?.find(words, address) }

    /** One time that mails are added. [stopped] when the person went back while they went in. */
    private class Run { var job: Job? = null; @Volatile var putting = false; @Volatile var stopped = false }
    private var run: Run? = null

    /** Gets [rows] and gives them to [put], which asks before each mail whether it still goes in. A fault stands on the page, and nothing is ticked off. */
    fun add(rows: List<PickRow>, put: suspend (List<Pair<PickRow, Full>>, alive: () -> Boolean) -> Unit, done: () -> Unit) {
        val p = picker.value ?: return; if (busy.isNotEmpty() || rows.isEmpty()) return
        busy = "Getting ${MailPick.mails(rows.size)}"; fault = ""
        val mine = Run(); run = mine
        mine.job = viewModelScope.launch {
            try { val got = rows.map { it to p.read(it) }; busy = "Adding ${MailPick.mails(rows.size)}"; mine.putting = true; put(got) { !mine.stopped }; if (run === mine) { end(); done() } }
            catch (e: CancellationException) { throw e } catch (e: Exception) { if (run === mine) fault = "${MailPick.notAdded(rows.size)} ${e.told("Try again.")}" } finally { if (run === mine) { run = null; busy = "" } }
        }
    }
    /** The person goes back. Nothing more goes in, and what is in already is said by who put it there. */
    fun leave() { run?.let { if (it.putting) it.stopped = true else it.job?.cancel() }; run = null; busy = ""; end() }
    fun end() { picker.value?.close(); picker.value = null; ask = null; typing = ""; reading = null; fault = ""; skip.clear() }
    override fun onCleared() { picker.value?.close() }
}

/**
 * "Add mails": the newest mails of the mailboxes with a search, to tick one or several. [here] says of a mail that it is there already, and [known]
 * are senders to offer while typing. [onAdd] gets the whole mails, and asks before each whether the person still wants it.
 */
@Composable
internal fun MailPickPage(ask: PickAsk, here: (PickRow) -> String?, known: List<MailPick.Sender>, onSignIn: (String) -> Unit, onAdd: suspend (List<Pair<PickRow, Full>>, skip: Set<Pair<String, String>>, alive: () -> Boolean) -> Unit,
                          vm: MailPickVm = viewModel(key = "mail-pick"), links: (() -> List<Linked>)? = null, now: Long = remember { System.currentTimeMillis() }, onBack: () -> Unit) {
    LaunchedEffect(ask) { vm.open(ask, links) }
    fun close() { vm.leave(); onBack() }
    fun add(rows: List<PickRow>) = vm.add(rows, { l, alive -> onAdd(l, vm.skip.toSet(), alive) }, onBack)
    LifecycleResumeEffect(ask) { vm.back(); onPauseOrDispose { } }
    // A finger or a screen reader does not reach the page below.
    Box(Modifier.fillMaxSize().background(C.bg).pointerInput(Unit) { }) {
        val picker = vm.picker.collectAsStateWithLifecycle().value
        BackHandler(onBack = ::close)
        val row = vm.reading
        when {
            picker == null -> Column(Modifier.fillMaxSize().safeDrawingPadding()) { ScreenBar("Add mails", calm = true, leading = { IconBtn(Ic.Back, "Back", onClick = ::close) }); Box(Modifier.padding(16.dp)) { TaskLine("Getting your newest mails") } }
            row != null -> ReadFirst(row, picker, ask.purpose, here(row), vm, now, onAdd = { if (picker.others(row)) picker.hold(row).also { if (it) vm.reading = null } else { add(listOf(row)); true } }) { vm.reading = null }
            else -> Picks(picker, vm, here, known, now, onSignIn, ::add, ::close)
        }
    }
}

@Composable
private fun Picks(picker: MailPicker, vm: MailPickVm, here: (PickRow) -> String?, known: List<MailPick.Sender>, now: Long, onSignIn: (String) -> Unit, onAdd: (List<PickRow>) -> Unit, onBack: () -> Unit) {
    val s by picker.state.collectAsStateWithLifecycle(); val big = bigText(); val zone = remember { ZoneId.systemDefault() }; val focus = LocalFocusManager.current
    var asksTime by rememberSaveable { mutableStateOf(false) }; var asksDays by rememberSaveable { mutableStateOf(false) }; var full by remember { mutableStateOf(false) }
    // While the words are not looked for yet, the page offers whom they may mean.
    val typing = vm.typing.trim() != s.typed && vm.typing.isNotBlank()
    fun find(words: String, address: String = "") { focus.clearFocus(); vm.find(words, address) }
    fun time(p: PickSpan) { if (p == PickSpan.DATES) asksDays = true else picker.time(PickTime(p)) }
    val offers = if (typing) MailPick.senders(vm.typing, s.rows.map { MailPick.Sender(MailText.header(it.header.fromName), it.header.from) } + known) else emptyList()
    val list = rememberLazyListState()
    val atEnd by remember { derivedStateOf { list.layoutInfo.let { i -> (i.visibleItemsInfo.lastOrNull()?.index ?: 0) >= i.totalItemsCount - 5 } } }
    LaunchedEffect(atEnd, s.rows.size, s.open) { if (atEnd && s.rows.isNotEmpty()) picker.next() }
    LaunchedEffect(s.typed, s.address, s.time, s.inside) { list.scrollToItem(0) }
    val foot: @Composable () -> Unit = { if (s.picked.isNotEmpty() || vm.busy.isNotEmpty() || vm.fault.isNotEmpty()) AddBar(s.picked.size, picker.purpose, vm, full) { onAdd(s.picked) } }
    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        ScreenBar("Add mails", calm = true, leading = { IconBtn(Ic.Back, "Back", onClick = onBack) })
        LazyColumn(Modifier.weight(1f).imePadding(), list, contentPadding = PaddingValues(16.dp)) {
            item("field") { WordsField(vm.typing, onChange = { vm.typing = it; if (it.isEmpty() && s.asked) picker.find("") }) { find(vm.typing) } }
            if (typing) {
                item("offers") { Column(Modifier.padding(top = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (offers.isNotEmpty()) { Section("People and senders"); Panel { offers.forEachIndexed { i, o -> if (i > 0) Rule(); GoRow(o.name.ifBlank { o.address }, if (o.name.isBlank()) "" else o.address, "look for mails from and to this address") { find(o.name.ifBlank { o.address }, o.address) } } } }
                    PrimaryButton("Search your mail", Modifier.fillMaxWidth()) { find(vm.typing) }
                    Text("Only your mailbox gets these words.", style = T.small, color = C.text2)
                } }
            } else {
                item("time") { Column(Modifier.padding(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (big) Panel { GoRow(days(MailPick.line(s.time)), "", "change the time") { asksTime = true } }
                    else { Times(s.time) { time(it) }; if (s.time.span == PickSpan.DATES || s.time.span !in PickSpan.buttons) Text(MailPick.line(s.time), style = T.small, color = C.text2) }
                    if (s.address.isNotEmpty()) Text("From and to ${s.address}", style = T.small, color = C.text2)
                    if (s.inside) Text("Looked inside the mails too.", style = T.small, color = C.text2)
                    s.boxes.forEach { (box, how) -> BoxCard(s, box, how, onAgain = { picker.again(box) }, onSignIn = { onSignIn(box) }) }
                } }
                if (s.waiting) item("waiting") { TaskLine(if (s.asked) "Searching your mail" else "Getting your newest mails") }
                else if (s.rows.isEmpty() && !s.open && s.answered.isNotEmpty()) item("none") { Nothing(s, onShow = { picker.time(PickTime(it)) }, onInside = picker::inside) }
                else if (s.rows.isNotEmpty()) {
                    item("head") { Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), horizontalArrangement = Arrangement.SpaceBetween) { Stencil(MailPick.mails(s.total), modifier = Told); if (!big) Stencil("Newest first") } }
                    itemsIndexed(s.rows, key = { _, r -> r.key }) { i, r ->
                        val shape = RoundedCornerShape(topStart = if (i == 0) 14.dp else 0.dp, topEnd = if (i == 0) 14.dp else 0.dp, bottomStart = if (i == s.rows.lastIndex) 14.dp else 0.dp, bottomEnd = if (i == s.rows.lastIndex) 14.dp else 0.dp)
                        Column(Modifier.fillMaxWidth().clip(shape).background(C.surface).border(1.dp, C.line, shape)) {
                            MailPickRow(r, if (s.boxes.size > 1) s.name(r.box) else "", here(r), s.picked.any { it.key == r.key }, now, zone, onTick = { full = !picker.tick(r) }) { focus.clearFocus(); vm.reading = r }
                        }
                    }
                    if (s.loadingMore) item("more") { Box(Modifier.padding(top = 12.dp)) { TaskLine("Getting older mails", told = false) } }
                    else if (!s.open) MailPick.wider(s.time).firstOrNull()?.let { w -> item("further") { OutlineButton("Look further back", Modifier.fillMaxWidth().padding(top = 12.dp), spoken = "Look further back: ${w.line}") { picker.time(PickTime(w)) } } }
                }
            }
        }
        // Also in large text: the list can be long, and what a tick did must be in sight.
        if (!typing) foot()
    }
    if (asksTime) PickSheet("How far back", { asksTime = false }) { Panel { PickSpan.buttons.forEachIndexed { i, p -> if (i > 0) Rule(); GoRow(if (p == PickSpan.DATES) "From day to day" else p.line, if (p == s.time.span) "Shown now" else "", "show these") { asksTime = false; time(p) } } } }
    if (asksDays) DaysSheet(s.time, onClose = { asksDays = false }) { a, b -> asksDays = false; picker.time(PickTime(PickSpan.DATES, a, b)) }
}

@Composable
private fun WordsField(value: String, onChange: (String) -> Unit, onFind: () -> Unit) =
    Row(Modifier.fillMaxWidth().clip(PillShape).background(C.surface).border(2.dp, C.edge, PillShape).padding(start = 16.dp).heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Image(rememberVectorPainter(Ic.Search), null, colorFilter = ColorFilter.tint(C.text2), modifier = Modifier.size(20.dp))
        Box(Modifier.weight(1f).padding(vertical = 12.dp)) {
            if (value.isEmpty()) Text("Address or subject", style = T.body, color = C.text2)
            BasicTextField(value, onChange, textStyle = T.body.copy(color = C.text), cursorBrush = SolidColor(C.accent), singleLine = true, keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { onFind() }),
                modifier = Modifier.fillMaxWidth().semantics { contentDescription = "Address or subject" })
        }
        if (value.isNotEmpty()) IconBtn(Ic.Close, "Clear", C.text2) { onChange("") } else Spacer(Modifier.width(6.dp))
    }

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Times(t: PickTime, onPick: (PickSpan) -> Unit) = FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
    PickSpan.buttons.forEach { p -> Chip(p.label, p == t.span) { onPick(p) } }
}

/** What a mailbox needs when it did not answer. Nothing for one that did. */
@Composable
private fun BoxCard(s: PickState, box: String, how: PickBox, onAgain: () -> Unit, onSignIn: () -> Unit) {
    val name = s.name(box); val only = s.boxes.size == 1; val shown = MailPick.from(s.answered.filter { b -> s.rows.any { it.box == b } }.map(s::name))
    val (title, line, button) = when (how) {
        PickBox.ASKING, PickBox.DONE -> return
        PickBox.SLOW -> Triple("$name is slow to answer", shown.ifEmpty { "Its mails come here when it does." }, "Try now")
        PickBox.OFFLINE -> if (only) Triple("No connection", "Your mails are in your mailbox, not on this phone. The list comes when the connection is back.", "Try again") else Triple("No connection to $name", shown, "Try again")
        PickBox.DOWN -> Triple("$name did not answer", shown.ifEmpty { "Your mails are safe in your mailbox." }, "Try again")
        PickBox.NO_SEARCH -> Triple("$name cannot search for these letters", "Use other words, or pick a time and look through the mails.", "")
        PickBox.SIGN_IN -> Triple("$name needs you to sign in again", if (only) "Then your mails are here." else shown.ifEmpty { "Then its mails are here." }, "Sign in")
    }
    Panel(border = C.amber, fill = C.amberBg) { Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Column(Told, verticalArrangement = Arrangement.spacedBy(4.dp)) { Text(title, style = T.bold, color = C.text); if (line.isNotEmpty()) Text(line, style = T.body, color = C.text) }
        if (button.isNotEmpty()) OutlineButton(button, spoken = "$button: $name") { if (how == PickBox.SIGN_IN) onSignIn() else onAgain() }
    } }
}

@Composable
private fun Nothing(s: PickState, onShow: (PickSpan) -> Unit, onInside: () -> Unit) = Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
    Text(MailPick.none(s.time, s.asked), style = headText(), color = C.text, modifier = Told)
    val m = s.more
    if (m == null) TaskLine("Looking further back") else {
        Text(MailPick.more(s.time, m.span, m.count, s.inside, s.asked), style = T.body, color = C.text, modifier = Told)
        m.span?.let { span -> PrimaryButton(MailPick.show(m.count), Modifier.fillMaxWidth()) { onShow(span) } }
        if (s.typed.isNotEmpty() && s.address.isEmpty() && !s.inside) OutlineButton("Look inside the mails too", Modifier.fillMaxWidth(), onClick = onInside)
    }
    Text(MailPick.reach(s.inboxOnly.map(s::name), s.boxes.size), style = T.small, color = C.text2)
}

@Composable
private fun TickMark(on: Boolean, dim: Boolean = false) = Box(Modifier.size(iconSize(24)).clip(RoundedCornerShape(6.dp)).background(if (on && !dim) C.text else C.surface).border(2.dp, if (dim) C.line else C.text, RoundedCornerShape(6.dp)), contentAlignment = Alignment.Center) {
    if (on) Image(rememberVectorPainter(Ic.Check), null, colorFilter = ColorFilter.tint(if (dim) C.text2 else C.bg), modifier = Modifier.size(iconSize(16)))
}

@Composable
private fun MailPickRow(r: PickRow, box: String, here: String?, on: Boolean, now: Long, zone: ZoneId, onTick: () -> Unit, onRead: () -> Unit) {
    val big = bigText(); val time = days(MailPick.at(r.header.dateMs, now, zone)); val files = MailPick.fileCount(r.files.size)
    val small = listOf(box, files).filter { it.isNotEmpty() }.joinToString(", ")
    val spoken = listOf(r.who, r.subject, time, box, files, here.orEmpty()).filter { it.isNotEmpty() }.joinToString(", ")
    val tick = Modifier.focusRing(CardShape).then(if (here != null) Modifier.semantics(mergeDescendants = true) { contentDescription = spoken } else Modifier.toggleable(on, role = Role.Checkbox) { onTick() }.semantics { contentDescription = spoken })
    val words: @Composable () -> Unit = { Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        if (big) { Text(r.who, style = T.bold, color = C.text); Text(time, style = T.small, color = C.text2) }
        else Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Text(r.who, style = T.bold, color = C.text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f)); Text(time, style = T.small, color = C.text2) }
        Text(r.subject, style = T.body, color = C.text, maxLines = if (big) 4 else 2, overflow = TextOverflow.Ellipsis)
        if (small.isNotEmpty()) Text(small, style = T.small, color = C.text2)
        if (here != null) Text(here, style = T.small.copy(fontWeight = T.bold.fontWeight), color = C.text)
    } }
    val read: @Composable () -> Unit = { IconBtn(Ic.Chevron, "Read this mail: ${r.subject}", onClick = onRead) }
    if (big) Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) { Box(Modifier.then(tick).padding(14.dp)) { TickMark(on || here != null, here != null) }; read() }
        // The words tick as well, and a screen reader already said them at the box.
        Box(Modifier.fillMaxWidth().then(if (here == null) Modifier.pointerInput(r.key, on) { detectTap(onTick) } else Modifier).padding(start = 14.dp, end = 14.dp, bottom = 14.dp).semantics(mergeDescendants = true) { }) { words() }
    } else Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f).then(tick).padding(start = 14.dp, top = 12.dp, bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) { TickMark(on || here != null, here != null); Box(Modifier.weight(1f)) { words() } }
        read()
    }
}
private suspend fun androidx.compose.ui.input.pointer.PointerInputScope.detectTap(run: () -> Unit) = detectTapGestures(onTap = { run() })

@Composable
private fun AddBar(n: Int, purpose: PickFor, vm: MailPickVm, full: Boolean, onAdd: () -> Unit) {
    Column(Modifier.fillMaxWidth().background(C.bg)) {
        Rule(thick = true)
        Column(Modifier.fillMaxWidth().padding(if (bigText()) 12.dp else 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (vm.fault.isNotEmpty()) Text(vm.fault, style = T.body, color = C.accentText, modifier = Told)
            if (vm.busy.isNotEmpty()) TaskLine(vm.busy) else {
                Text(if (full) MailPick.full(purpose.most) else purpose.line, style = T.small, color = C.text2, modifier = if (full) Told else Modifier)
                if (n > 0) PrimaryButton(MailPick.button(n), Modifier.fillMaxWidth(), onClick = onAdd)
            }
        }
    }
}

/** One mail to read before it goes in. */
@Composable
private fun ReadFirst(r: PickRow, picker: MailPicker, purpose: PickFor, here: String?, vm: MailPickVm, now: Long, /** False when no more go at once. */ onAdd: () -> Boolean, onBack: () -> Unit) {
    var full by remember { mutableStateOf(false) }; var mail by remember(r.key) { mutableStateOf(picker.readBefore(r)) }; var fault by remember(r.key) { mutableStateOf("") }; var turn by remember { mutableIntStateOf(0) }
    LaunchedEffect(r.key, turn) { if (mail == null) try { fault = ""; mail = picker.read(r) } catch (e: CancellationException) { throw e } catch (e: Exception) { fault = e.told("The mail could not be loaded.") } }
    val big = bigText(); val zone = remember { ZoneId.systemDefault() }
    BackHandler(onBack = onBack)
    val foot: @Composable () -> Unit = { if (here != null) Text(here, style = T.bold, color = C.text) else Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (vm.fault.isNotEmpty()) Text(vm.fault, style = T.body, color = C.accentText, modifier = Told)
        if (vm.busy.isNotEmpty()) TaskLine(vm.busy) else { Text(if (full) MailPick.full(purpose.most) else purpose.line, style = T.small, color = C.text2, modifier = if (full) Told else Modifier); PrimaryButton("Add this mail", Modifier.fillMaxWidth(), enabled = mail != null) { full = !onAdd() } }
    } }
    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        ScreenBar("Mail", calm = true, leading = { IconBtn(Ic.Back, "Back to the list", onClick = onBack) })
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            MailTop(r, now)
            val files = MailPick.files(mail?.files ?: r.mail.files)
            if (files.isNotEmpty()) Panel { files.forEachIndexed { i, f -> if (i > 0) Rule(); if (purpose == PickFor.CHAT && here == null && MailFiles.refusal(f) == null) AlongRow(f, r.key to f.section !in vm.skip) { on -> if (on) vm.skip -= r.key to f.section else vm.skip += r.key to f.section } else Column(Modifier.fillMaxWidth().padding(14.dp).semantics(mergeDescendants = true) { }) { Text(f.name, style = T.bold, color = C.text); Text(MailPick.size(f.bytes.toLong()), style = T.small, color = C.text2) } } }
            val m = mail
            if (m != null) { Rule(); Shape(m) } else if (fault.isNotEmpty()) { Text(fault, style = T.body, color = C.text, modifier = Told); OutlineButton("Try again") { turn++ } } else TaskLine("Getting the mail")
        }
        Rule(thick = true); Box(Modifier.fillMaxWidth().padding(if (big) 12.dp else 16.dp)) { foot() }
    }
}

/** A file that goes along with the mail, unless its tick is taken off. */
@Composable
private fun AlongRow(f: MailFile, on: Boolean, onChange: (Boolean) -> Unit) = Row(Modifier.fillMaxWidth().focusRing(CardShape).toggleable(on, role = Role.Checkbox, onValueChange = onChange).padding(14.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
    TickMark(on); Column(Modifier.weight(1f)) { Text(f.name, style = T.bold, color = C.text); Text((if (on) "Goes along, " else "Stays in your mailbox, ") + MailPick.size(f.bytes.toLong()), style = T.small, color = C.text2) }
}

/** The text of a mail in its shape, with the parts that a kept mail has too. */
@Composable
private fun Shape(m: Full) {
    val kept = remember(m) { m.parsed.let { p -> FolderMail(account = "", box = "", uid = m.header.uid, sender = m.header.from, subject = "", at = 0, text = MailText.clean(p.text), look = p.look) } }
    MailLookView(kept, emptyList(), "") { Text(kept.text, style = T.body, color = C.text) }
}

/** What a mail is about, who wrote it and when. */
@Composable
private fun MailTop(r: PickRow, now: Long) {
    val zone = remember { ZoneId.systemDefault() }
    Text(r.subject, style = headText(), color = C.text)
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(r.who, style = T.bold, color = C.text); if (r.who != r.header.from) Text(r.header.from, style = T.small, color = C.text2)
        val t = java.time.Instant.ofEpochMilli(r.header.dateMs).atZone(zone).toLocalTime().format(java.time.format.DateTimeFormatter.ofPattern("HH:mm")); val d = MailPick.at(r.header.dateMs, now, zone)
        Text(days(if (d == t) "Today, $t" else "$d, $t"), style = T.small, color = C.text2)
    }
}

/** A whole mail with the names of its files. */
@Composable
internal fun MailToRead(r: PickRow) {
    MailTop(r, remember { System.currentTimeMillis() })
    if (r.files.isNotEmpty()) Panel { r.files.forEachIndexed { i, f -> if (i > 0) Rule(); Column(Modifier.fillMaxWidth().padding(14.dp)) { Text(f.name, style = T.bold, color = C.text); Text(MailPick.size(f.bytes.toLong()), style = T.small, color = C.text2) } } }
    Rule(); Shape(r.mail)
}

/** Two days, both included. */
@Composable
internal fun DaysSheet(had: PickTime, onClose: () -> Unit, onShow: (LocalDate, LocalDate) -> Unit) {
    val ctx = LocalContext.current; val today = remember { LocalDate.now() }
    var from by rememberSaveable { mutableStateOf("${had.from ?: today.minusMonths(1)}") }; var to by rememberSaveable { mutableStateOf("${had.to ?: today}") }
    fun pick(day: String, set: (String) -> Unit) { val d = LocalDate.parse(day)
        DatePickerDialog(ctx, { _, y, m, n -> set("${LocalDate.of(y, m + 1, n)}") }, d.year, d.monthValue - 1, d.dayOfMonth).apply { datePicker.maxDate = System.currentTimeMillis() }.show() }
    PickSheet("From day to day", onClose) {
        Panel { GoRow("From", days(MailPick.on(LocalDate.parse(from))), "pick the first day") { pick(from) { from = it } }; Rule(); GoRow("To", days(MailPick.on(LocalDate.parse(to))), "pick the last day") { pick(to) { to = it } } }
        ButtonPair { OutlineButton("Cancel", onClick = onClose); PrimaryButton("Show mails") { onShow(LocalDate.parse(from), LocalDate.parse(to)) } }
    }
}
