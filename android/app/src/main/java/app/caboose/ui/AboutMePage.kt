package app.caboose.ui

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.caboose.agent.AboutDesk
import app.caboose.agent.AboutMe
import app.caboose.agent.Budget
import app.caboose.agent.Catalog
import app.caboose.agent.ContextWindow
import app.caboose.agent.shorten
import app.caboose.data.*
import app.caboose.mem.MemHub
import app.caboose.notforme.NotForMe
import app.caboose.notforme.NotSuggestedStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** So many things of a topic stand on the page. The others are behind Show all. */
private const val SHOWN = 3
private const val NOT_FOR_ME = "not-for-me"; private const val PAYEES = "payees"

/** What Caboose knows about the person, by what it is useful for. A tap opens one thing. See docs/design/about-me.md. */
@Composable
fun AboutMePage(onBack: () -> Unit, onBackup: () -> Unit, onInstructions: () -> Unit = {}, onChat: (String) -> Unit = {}) {
    val ctx = LocalContext.current
    val db = remember { AppDb.get(ctx) }; val desk = remember { AboutDesk(ctx) }; val prefs = remember { Prefs.get(ctx) }
    val scope = rememberCoroutineScope()
    // Null until the phone has read them, so that a full page never begins as an empty one.
    val stored by remember { db.dao().memories() }.collectAsStateWithLifecycle(null)
    val paid by remember { db.bills().all() }.collectAsStateWithLifecycle(emptyList())
    val payees = remember(paid) { app.caboose.bills.BillMemory.payees(paid) }
    val places by remember { NotSuggestedStore.places(ctx) }.collectAsStateWithLifecycle(emptyList())
    val s by prefs.flow.collectAsStateWithLifecycle()
    val snack = remember { SnackbarHostState() }
    /** A topic, [NOT_FOR_ME] or [PAYEES] while that stands in the place of the page. */
    var sub by rememberSaveable { mutableStateOf("") }
    var adding by rememberSaveable { mutableStateOf(false) }
    var menu by rememberSaveable { mutableStateOf(false) }
    val list = rememberLazyListState()
    val open = rememberAboutThing(snack, onChat)
    val all = stored.orEmpty()
    val parts = remember(all) { AboutMe.parts(all) }; val never = remember(all) { all.filter { it.never }.sortedByDescending { it.neverAt } }
    LaunchedEffect(all.count { it.topic.isEmpty() }, s.aboutOff) { withContext(Dispatchers.IO) { desk.sort() } }
    // The words that it is off come above the list, where a list further down would not show them.
    LaunchedEffect(s.aboutOff) { if (s.aboutOff) list.scrollToItem(0) }
    BackHandler(sub.isNotEmpty()) { sub = "" }
    val back = { if (sub.isEmpty()) onBack() else sub = "" }
    // The last one of a list that stands on its own went.
    LaunchedEffect(sub, all, payees, places) {
        if (stored != null && when (sub) { "" -> false; NOT_FOR_ME -> false; PAYEES -> false; else -> parts.none { it.first == sub } }) sub = ""
    }

    Box(Modifier.fillMaxSize().background(C.bg)) {
        Column(Modifier.fillMaxSize()) {
            ScreenBar(when (sub) { "" -> AboutMe.TITLE; NOT_FOR_ME -> NotForMe.NOT_FOR_ME; PAYEES -> "Payees from your bills"; else -> AboutMe.topics[sub].orEmpty() }, calm = true, leading = { IconBtn(Ic.Back, "Back", onClick = back) }) {
                if (sub.isEmpty()) {
                    if (parts.isNotEmpty() && !s.aboutOff) OutlineButton("Add", spoken = "Add something about you") { adding = true }
                    IconBtn(Ic.More, "More for About me") { menu = true }
                }
            }
            if (stored != null) key(sub) {
                LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = if (sub.isEmpty()) list else rememberLazyListState(), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 24.dp)) {
                    when (sub) {
                        "" -> {
                            if (s.aboutOff) item("off") { Off { prefs.update { it.copy(aboutOff = false) } } }
                            else if (parts.isEmpty()) item("empty") { Nothing { adding = true } }
                            if (MemHub.active(s) && !s.aboutOff) item("mem") { Text(MEM, style = T.small, color = C.text2, modifier = Modifier.padding(bottom = 16.dp)) }
                            parts.forEach { (t, l) -> item(t) { Topic(AboutMe.topics.getValue(t), l, open) { sub = t } } }
                            item("also") {
                                AboutPart("Also here") {
                                    WayInto("How Caboose talks to you", s.instructions.trim().lineSequence().firstOrNull().orEmpty().ifEmpty { "Nothing written yet" }, onClick = onInstructions)
                                    if (never.isNotEmpty() || places.isNotEmpty()) { Rule(); WayInto(NotForMe.NOT_FOR_ME, AboutMe.notForMe(never.size, places.size)) { sub = NOT_FOR_ME } }
                                    if (payees.isNotEmpty()) { Rule(); WayInto("Payees from your bills", "${payees.size} kept, for a warning when an account changes") { sub = PAYEES } }
                                    Rule()
                                    WayInto("Stored on this phone", if (s.lastBackup > 0) "Last backup ${whenLabel(s.lastBackup)}" + (if (BackupPlan.fails(s)) ". New ones do not work" else "") else if (BackupPlan.fails(s)) "Backups do not work" else "Not backed up yet", onClick = onBackup)
                                }
                            }
                        }
                        NOT_FOR_ME -> notForMe(never, places, again = { m -> scope.launch { desk.set(m, AboutMe.FITS); if (snack.offerUndo(ctx, "\"${shorten(m.text, 40)}\" counts again when it fits.")) desk.back(listOf(m)) } },
                            suggest = { p -> scope.launch { val undo = NotSuggestedStore.remove(ctx, p); if (snack.offerUndo(ctx, NotForMe.againNote(p.name))) undo() } })
                        PAYEES -> {
                            item("why") { Text("Payees and accounts you chose to keep from bills. They warn you when an account changes. They stay on this phone and in a locked backup, and no server gets them.", style = T.small, color = C.text2, modifier = Modifier.padding(bottom = 10.dp)) }
                            items(payees, { "${it.name} ${it.account}" }) { p -> Box(Modifier.padding(bottom = 10.dp)) { PayeeRow(p) { scope.launch { val old = db.bills().allOnce(); db.bills().forget(p.name, p.account)
                                if (snack.offerUndo(ctx, "Forgot ${p.name}")) { val now = db.bills().allOnce().map { it.id }.toSet(); old.filter { it.id !in now }.forEach { db.bills().insert(it) } } } } } }
                        }
                        else -> items(parts.firstOrNull { it.first == sub }?.second.orEmpty(), { it.id }) { m -> AboutRow(m, Modifier.padding(vertical = 2.dp)) { open(m) }; Rule() }
                    }
                }
            }
        }
        PassingMessage(snack, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(16.dp))
    }
    if (adding) AboutWrite("What should Caboose know?", "", null, { adding = false }) { t, _ ->
        adding = false
        scope.launch { if (!desk.add(t)) snack.offer(ctx, "That is here already.") }
    }
    if (menu) AboutMenu(s.aboutOff, all, { menu = false }, { off -> prefs.update { it.copy(aboutOff = off) } }, snack) {
        menu = false
        scope.launch { val forgot = desk.delete(all); if (snack.offerUndo(ctx, "Everything in About me is deleted.")) desk.back(all, forgot) }
    }
}

private const val MEM = "Nowledge Mem is on, and chats read that instead of this page. A new fact is kept here or, when you allow it, in your Mem."

/** Says [text] for a moment, with nothing to take back. */
private suspend fun SnackbarHostState.offer(ctx: Context, text: String) { currentSnackbarData?.dismiss(); kotlinx.coroutines.withTimeoutOrNull(offerMs(ctx)) { showSnackbar(text, duration = androidx.compose.material3.SnackbarDuration.Indefinite) } }

@Composable
private fun AboutPart(title: String, content: @Composable ColumnScope.() -> Unit) = Column(Modifier.padding(bottom = 18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { Section(title); Panel(content = content) }

@Composable
private fun Topic(title: String, l: List<Memory>, open: (Memory) -> Unit, onAll: () -> Unit) = AboutPart(title) {
    // One more row takes the place of the way to it.
    val some = if (l.size <= SHOWN + 1) l else l.take(SHOWN)
    some.forEachIndexed { i, m -> if (i > 0) Rule(); key(m.id) { AboutRow(m, Modifier.padding(horizontal = 14.dp)) { open(m) } } }
    if (some.size < l.size) { Rule(); WayInto("Show all ${l.size}", spoken = "Show all ${l.size}: $title", onClick = onAll) }
}

/** One thing: its words, where it comes from, and a mark when it counts always. */
@Composable
internal fun AboutRow(m: Memory, modifier: Modifier = Modifier, onOpen: () -> Unit) {
    val big = bigText()
    Row(Modifier.fillMaxWidth().clickable(role = Role.Button, onClickLabel = "Open", onClick = onOpen).then(modifier).heightIn(min = 60.dp).padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(m.text, style = T.bold, color = C.text, maxLines = if (big) 6 else 3, overflow = TextOverflow.Ellipsis)
            Text(AboutMe.proof(m), style = T.small, color = C.text2)
            if (big) LeverMark(m, Modifier.padding(top = 4.dp))
        }
        if (!big) LeverMark(m)
        Image(rememberVectorPainter(Ic.Chevron), null, colorFilter = ColorFilter.tint(C.text2), modifier = Modifier.size(minOf(iconSize(20), 28.dp)))
    }
}

@Composable
private fun LeverMark(m: Memory, modifier: Modifier = Modifier) {
    val lever = AboutMe.lever(m); if (lever == AboutMe.FITS) return
    val col = if (lever == AboutMe.ALWAYS) C.amberText else C.text2
    Box(modifier.border(2.dp, col, RoundedCornerShape(4.dp)).padding(horizontal = 6.dp, vertical = 2.dp)) { Text(if (m.never) NotForMe.NOT_FOR_ME else lever, style = T.small.copy(fontWeight = FontWeight.Bold), color = col) }
}

/** A row that leads somewhere else. */
@Composable
private fun WayInto(title: String, detail: String = "", icon: ImageVector? = null, spoken: String = "", onClick: () -> Unit) =
    Row(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).then(if (spoken.isEmpty()) Modifier else Modifier.semantics(mergeDescendants = true) { contentDescription = spoken }).heightIn(min = 56.dp).padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        if (icon != null && !bigText()) Image(rememberVectorPainter(icon), null, colorFilter = ColorFilter.tint(C.text), modifier = Modifier.size(iconSize()))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = T.bold, color = C.text)
            if (detail.isNotEmpty()) Text(detail, style = T.small, color = C.text2, maxLines = if (bigText()) 4 else 2, overflow = TextOverflow.Ellipsis)
        }
        Image(rememberVectorPainter(Ic.Chevron), null, colorFilter = ColorFilter.tint(C.text2), modifier = Modifier.size(minOf(iconSize(20), 28.dp)))
    }

@Composable
private fun Nothing(onAdd: () -> Unit) = Column(Modifier.padding(bottom = 22.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
    Text("Nothing here yet", style = T.bold.copy(fontSize = 20.sp, lineHeight = 26.sp), color = C.text, modifier = Modifier.semantics { heading() })
    Text("Tell Caboose what it should know about you, such as what you eat, where you live or how you like to travel.", style = T.body, color = C.text)
    PrimaryButton("Tell Caboose something", Modifier.fillMaxWidth(), onClick = onAdd)
    Text("It also keeps what you mention in chats. You see all of it here.", style = T.small, color = C.text2)
}

@Composable
private fun Off(onOn: () -> Unit) = Column(Modifier.padding(bottom = 22.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
    Text("About me is off", style = T.bold.copy(fontSize = 20.sp, lineHeight = 26.sp), color = C.text, modifier = Modifier.semantics { heading() })
    Text("Nothing new is kept, and answers do not use what stands here.", style = T.body, color = C.text)
    PrimaryButton("Turn it on", Modifier.fillMaxWidth(), onClick = onOn)
}

private fun LazyListScope.notForMe(things: List<Memory>, places: List<NotForMe.Place>, again: (Memory) -> Unit, suggest: (NotForMe.Place) -> Unit) {
    item("why") { Text(if (things.isEmpty() && places.isEmpty()) "Nothing is turned down." else "Caboose does not use these and does not bring them up again.", style = T.body, color = C.text, modifier = Modifier.padding(bottom = 14.dp)) }
    if (things.isNotEmpty()) {
        item("things") { Section("Things") }
        items(things, { "m${it.id}" }) { m -> TurnedDown(m.text, "Since ${AboutMe.day(m.neverAt.takeIf { it > 0 } ?: m.createdAt)}", "", "Use again") { again(m) } }
    }
    if (places.isNotEmpty()) {
        item("places") { Section("Places", modifier = Modifier.padding(top = if (things.isEmpty()) 0.dp else 18.dp)) }
        items(places, { "p${it.id}" }) { p -> TurnedDown(p.name, p.address, p.reason, NotForMe.SUGGEST_AGAIN) { suggest(p) } }
    }
}

@Composable
private fun TurnedDown(name: String, line: String, more: String, action: String, onAgain: () -> Unit) {
    val words: @Composable (Modifier) -> Unit = { mod -> Column(mod, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(name, style = T.bold, color = C.text)
        listOf(line, more).filter { it.isNotBlank() }.forEach { Text(it, style = T.small, color = C.text2) }
    } }
    Column {
        if (bigText()) Column(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) { words(Modifier.fillMaxWidth()); OutlineButton(action, Modifier.fillMaxWidth(), spoken = "$action: $name", onClick = onAgain) }
        else Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) { words(Modifier.weight(1f)); OutlineButton(action, spoken = "$action: $name", onClick = onAgain) }
        Rule()
    }
}

/** Opens one thing over the page it stands on: this page, the search or the panel of a chat. What it does is said in [snack], with Undo. */
@Composable
internal fun rememberAboutThing(snack: SnackbarHostState, onChat: (String) -> Unit): (Memory) -> Unit {
    val ctx = LocalContext.current; val scope = rememberCoroutineScope(); val desk = remember { AboutDesk(ctx) }
    var id by rememberSaveable { mutableStateOf<Long?>(null) }
    val all by remember { AppDb.get(ctx).dao().memories() }.collectAsStateWithLifecycle(null)
    // Read before a thing is open, or its sheet grows under the finger when the name of the chat comes.
    val chats by remember { AppDb.get(ctx).dao().conversations() }.collectAsStateWithLifecycle(null)
    val m = all?.firstOrNull { it.id == id }
    if (m != null) AboutThing(m, all.orEmpty(), chats, { id = null }, onChat = { id = null; onChat(it) },
        onLever = { l ->
            if (l == AboutMe.NEVER) id = null
            scope.launch { desk.set(m, l); if (snack.offerUndo(ctx, "\"${shorten(m.text, 40)}\" " + when (l) { AboutMe.NEVER -> "does not count and will not come back."; AboutMe.ALWAYS -> "counts always."; else -> "counts when it fits." })) desk.back(listOf(m)) }
        },
        onChange = { t, topic -> id = null; scope.launch { desk.change(m, t, topic); if (snack.offerUndo(ctx, "Changed")) desk.back(listOf(m)) } },
        onDelete = { id = null; scope.launch { val forgot = desk.delete(listOf(m)); if (snack.offerUndo(ctx, "Deleted: ${shorten(m.text, 40)}")) desk.back(listOf(m), forgot) } })
    return { id = it.id }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AboutThing(m: Memory, all: List<Memory>, chats: List<app.caboose.data.Conversation>?, onClose: () -> Unit, onChat: (String) -> Unit, onLever: (String) -> Unit, onChange: (String, String) -> Unit, onDelete: () -> Unit) {
    val ctx = LocalContext.current
    val s by Prefs.get(ctx).flow.collectAsStateWithLifecycle(); val lists by Catalog.lists.collectAsStateWithLifecycle()
    var changing by rememberSaveable(m.id) { mutableStateOf(false) }
    if (changing) { AboutWrite("What is right?", m.text, AboutMe.topic(m.topic).ifEmpty { AboutMe.OTHER }, { changing = false }, onChange); return }
    ModalBottomSheet(onDismissRequest = onClose, sheetState = wholeSheet(), containerColor = C.bg, contentColor = C.text, shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).navigationBarsPadding().padding(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text(m.text, style = if (m.text.length > 120) T.body else T.bold.copy(fontSize = 20.sp, lineHeight = 26.sp), color = C.text, modifier = Modifier.semantics { heading() })
            val from = chats?.firstOrNull { it.id == m.chat }
            if (from != null) Panel { WayInto(AboutMe.proof(m), chatShownTitle(ctx, from), spoken = "${AboutMe.proof(m)}. Open the chat") { onChat(from.id) } }
            else Text(AboutMe.proof(m) + if (m.chat.isNotEmpty() && chats != null) ". The chat is no longer here." else "", style = T.small, color = C.text2)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("How much does it count?", style = T.bold, color = C.text, modifier = Modifier.semantics { heading() })
                val lever = AboutMe.lever(m)
                Levers(lever) { if (it != lever) onLever(it) }
                val room = remember(s, lists) { Budget.forCtx(ContextWindow.of(ctx, s.url, s.chatModel, Catalog.find(s.chatModel))).memories }; val tells = remember(s, lists) { AboutDesk.mayTell(s) }
                Text(when { s.aboutOff -> "About me is off, so nothing goes along."; MemHub.active(s) && lever != AboutMe.NEVER -> "Nowledge Mem is on, and chats read that instead."
                    else -> AboutMe.does(lever, tells, room, out = AboutMe.start(all, room, tells).none { it.id == m.id }) }, style = T.small, color = C.text2)
            }
            // Under each other the last one of a pair stands on top, and that is no place for Delete.
            val big = bigText()
            ButtonPair(gap = 10.dp) {
                if (big) OutlineButton("Delete", onClick = onDelete)
                OutlineButton("Change") { changing = true }
                if (!big) OutlineButton("Delete", onClick = onDelete)
            }
        }
    }
}

/** The three words side by side, or one under the other where they do not fit. They stay one control, as the choice is one. */
@Composable
private fun Levers(on: String, onPick: (String) -> Unit) {
    val stacked = bigText(); val shape = RoundedCornerShape(if (stacked) 18.dp else 26.dp)
    @Composable fun one(l: String, modifier: Modifier) = Box(modifier.heightIn(min = 48.dp).background(if (l == on) C.text else C.bg).selectable(l == on, role = Role.RadioButton) { onPick(l) }.padding(horizontal = 6.dp, vertical = 8.dp), contentAlignment = Alignment.Center) {
        Text(l, style = T.bold, color = if (l == on) C.bg else C.text, maxLines = if (stacked) 2 else 1)
    }
    val ground = Modifier.fillMaxWidth().clip(shape).selectableGroup().border(2.dp, C.text, shape).padding(2.dp)
    if (stacked) Column(ground) { AboutMe.levers.forEachIndexed { i, l -> if (i > 0) Rule(); one(l, Modifier.fillMaxWidth()) } }
    else Row(ground) { AboutMe.levers.forEach { one(it, Modifier.weight(if (it == AboutMe.FITS) 1.3f else 1f)) } }
}

/** Where a thing is written or changed. With [topic] it can also move to another part of the page. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun AboutWrite(title: String, start: String, topic: String?, onClose: () -> Unit, onSave: (String, String) -> Unit) {
    var t by rememberSaveable(stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue(start, TextRange(start.length))) }
    var under by rememberSaveable { mutableStateOf(topic.orEmpty()) }
    ModalBottomSheet(onDismissRequest = onClose, sheetState = wholeSheet(), containerColor = C.bg, contentColor = C.text, shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)) {
        Column(Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).navigationBarsPadding().padding(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(title, style = T.bold.copy(fontSize = 20.sp, lineHeight = 26.sp), color = C.text, modifier = Modifier.semantics { heading() })
            BasicTextField(t, { t = it }, textStyle = T.body.copy(color = C.text), cursorBrush = SolidColor(C.accent), modifier = Modifier.fillMaxWidth().border(2.dp, C.edge, RoundedCornerShape(12.dp)).padding(12.dp).heightIn(min = 60.dp, max = 220.dp).semantics { contentDescription = title })
            if (topic != null) {
                Text("Topic", style = T.bold, color = C.text)
                FlowRow(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp)) { AboutMe.topics.forEach { (k, name) -> Chip(name, k == under, role = Role.RadioButton) { under = k } } }
            } else Text("One thing at a time, such as \"I eat no meat\".", style = T.small, color = C.text2)
            ButtonPair(gap = 10.dp) { OutlineButton("Cancel", onClick = onClose); PrimaryButton("Save", enabled = t.text.isNotBlank()) { onSave(t.text, under) } }
        }
    }
}

/** What Caboose may keep, and what can be done with all of it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AboutMenu(off: Boolean, all: List<Memory>, onClose: () -> Unit, onOff: (Boolean) -> Unit, snack: SnackbarHostState, onDelete: () -> Unit) {
    val ctx = LocalContext.current; val scope = rememberCoroutineScope()
    var sure by remember { mutableStateOf(false) }; var fault by remember { mutableStateOf(false) }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { to -> if (to != null) scope.launch {
        val ok = withContext(Dispatchers.IO) { runCatching { ctx.contentResolver.openOutputStream(to, "wt")!!.use { it.write(AboutMe.file(all).toByteArray()) } }.isSuccess }
        if (ok) { onClose(); snack.offer(ctx, "Saved") } else fault = true
    } }
    if (sure) {
        AlertDialog({ sure = false }, containerColor = C.surface, title = { Text(if (all.size == 1) "Delete the one thing here?" else "Delete all ${all.size} things?", style = T.bold, color = C.text) },
            text = { Text("What you turned down goes too, so it could come back. Your chats stay.", style = T.body, color = C.text) },
            confirmButton = { TextAction("Delete") { sure = false; onDelete() } }, dismissButton = { TextAction("Cancel", C.text2) { sure = false } })
    }
    ModalBottomSheet(onDismissRequest = onClose, sheetState = wholeSheet(), containerColor = C.bg, contentColor = C.text, shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).navigationBarsPadding().padding(bottom = 16.dp)) {
            Text("What Caboose may keep", style = T.bold.copy(fontSize = 20.sp, lineHeight = 26.sp), color = C.text, modifier = Modifier.padding(bottom = 6.dp).semantics { heading() })
            Column(Modifier.selectableGroup()) {
                listOf(Triple(false, "What comes up in chats", "Keeps what you mention about yourself and uses it in answers."), Triple(true, "Nothing", "Nothing new is kept and nothing is used. What is here stays until you delete it.")).forEach { (o, name, line) ->
                    Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).selectable(o == off, role = Role.RadioButton) { onOff(o) }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        RadioButton(o == off, null, colors = RadioButtonDefaults.colors(C.text, C.text3))
                        Column(Modifier.weight(1f)) { Text(name, style = T.bold, color = C.text); Text(line, style = T.small, color = C.text2) }
                    }
                }
            }
            if (all.isNotEmpty()) {
                Rule()
                Act("Save as a file", C.text) { fault = false; save.launch("About me.txt") }
                if (fault) Text("Could not save it. Is there room left there?", style = T.small, color = C.accentText)
                Rule()
                Act("Delete everything", C.accentText) { sure = true }
            }
        }
    }
}

@Composable
private fun Act(text: String, color: androidx.compose.ui.graphics.Color, onClick: () -> Unit) = Box(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).heightIn(min = 56.dp).padding(vertical = 10.dp), contentAlignment = Alignment.CenterStart) { Text(text, style = T.bold, color = color) }
