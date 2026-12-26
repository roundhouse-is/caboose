package app.caboose.ui

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.caboose.agent.AboutDesk
import app.caboose.data.AppDb
import app.caboose.data.AppLock
import app.caboose.data.Memory
import app.caboose.data.Prefs
import app.caboose.folders.*
import app.caboose.surfaces.Links
import app.caboose.surfaces.Place
import kotlinx.coroutines.launch

/** What the page of a trip and the list itself know of the packing list. */
internal class Pack { var view by mutableStateOf<PackDesk.View?>(null); var net by mutableStateOf(Packing.Net.FINE); var turn by mutableIntStateOf(0) }

/** The packing list of the folder [id], worked out again when something of it changes. Only while it is [open] the forecast is asked for. */
@Composable
internal fun rememberPack(id: Long, trip: Boolean, open: Boolean): Pack {
    val ctx = LocalContext.current; val p = remember(id) { Pack() }
    if (!trip) return p
    val lock = AppLock.revision; val prefs by Prefs.get(ctx).flow.collectAsStateWithLifecycle(); val network by GatewayLink.network.collectAsStateWithLifecycle()
    var here by remember { mutableStateOf(false) }
    LifecycleResumeEffect(Unit) { here = true; onPauseOrDispose { here = false } }
    LaunchedEffect(id, lock, p.net, p.turn, here, prefs.aboutOff, prefs.lockOn) {
        AppDb.get(ctx).invalidationTracker.createFlow("folders", "folder_mails", "folder_entries", "memories").collect { p.view = PackDesk.view(ctx, id, p.net) }
    }
    val v = p.view ?: return p
    val shown = open || v.at != Packing.At.NOWHERE
    if (shown && !v.closed) LaunchedEffect(v.towns, v.asks, network, here) { if (here && PackDesk.find(ctx, v)) p.turn++ }
    if (open && !v.closed) LaunchedEffect(v.near, network, here) {
        if (!here || v.near.isEmpty()) return@LaunchedEffect
        p.net = Packing.Net.ASKING; p.net = try { PackDesk.ask(ctx, v) } catch (e: kotlinx.coroutines.CancellationException) { p.net = Packing.Net.FINE; throw e }
        p.turn++
    }
    return p
}

/** The row on the page of a trip. */
@Composable
internal fun PackRow(v: PackDesk.View, onOpen: () -> Unit) = Panel { GoRow(FolderAdd.PACK.label, v.sheet.row, "open the packing list", onOpen) }

/** The packing list over the page of its trip: a tap on a line packs it. See docs/design/packing-list.md. */
@Composable
internal fun PackPage(id: Long, p: Pack, onBack: () -> Unit, onMail: (Long) -> Unit) {
    val ctx = LocalContext.current; val scope = rememberCoroutineScope(); val snack = remember { SnackbarHostState() }; val desk = remember { AboutDesk(ctx) }
    BackHandler(onBack = onBack)
    val v = p.view; val s = v?.sheet; val prefs by Prefs.get(ctx).flow.collectAsStateWithLifecycle()
    var adding by rememberSaveable { mutableStateOf(false) }; var changing by rememberSaveable { mutableStateOf<Int?>(null) }; var outside by rememberSaveable { mutableStateOf(false) }
    val memories by remember { AppDb.get(ctx).dao().memories() }.collectAsStateWithLifecycle(emptyList())
    val about = rememberAboutThing(snack) { Links.wanted.value = Place.Chat(it) }
    val live = v != null && !v.closed
    // The names go at once when the lock shuts, also before the list is worked out again.
    val shut = AppLockUi.hides(s != null && (s.locked || s.group(Packing.Kind.MEDICINES) != null || s.runsOut.isNotEmpty()))
    fun change(said: String? = null, also: suspend () -> Unit = {}, act: (PackData) -> PackData) { scope.launch { val old = FolderDesk.pack(ctx, id, act); if (said != null && old != null && snack.offerUndo(ctx, said)) { also(); FolderDesk.pack(ctx, id) { it.undo(old, act(old)) } } } }
    fun every(text: String, act: (PackData, Memory) -> PackData = { d, _ -> d }) { scope.launch {
        val done = desk.pack(text) ?: return@launch; val old = FolderDesk.pack(ctx, id) { act(it, done.first) }
        if (snack.offerUndo(ctx, "$text is on every trip from now on.")) { desk.unpack(done); old?.let { o -> FolderDesk.pack(ctx, id) { it.undo(o, act(o, done.first)) } } }
    } }
    fun menu(l: Packing.Line): List<MsgAction> = listOfNotNull(
        if (l.key.startsWith(Packing.OWN) && !prefs.aboutOff && v?.data?.own?.any { "${it.id}" == l.of } == true) MsgAction("Pack this every time", note = "Goes to Always pack in About me") { every(l.title) { d, m -> d.always(l.of.toInt(), "${m.id}") } } else null,
        if (l.key.startsWith(Packing.OWN) && v?.data?.own?.any { "${it.id}" == l.of } == true) MsgAction("Change", note = "Other words") { changing = l.of.toInt() } else null,
        memories.firstOrNull { l.key == "${Packing.ME}${it.id}" }?.let { m -> MsgAction("Change in About me", note = "For every trip") { about(m) } },
        v?.mail(l)?.let { m -> MsgAction("Open the mail", note = "Where it says so") { onMail(m) } },
        if (l.key.startsWith(Packing.MED)) MsgAction("Open in Your health", note = "How many a day, and the pack") { Links.wanted.value = Place.Folder(v!!.health, "medicine:${l.of}") } else null,
        MsgAction("Take it out", note = "Only of this trip", spoken = "Take it out: ${l.title}") { change("Taken out of this trip.") { it.takeOut(l.key) } },
    )

    Column(Modifier.fillMaxSize().background(C.bg).navigationBarsPadding()) {
        ScreenBar(FolderAdd.PACK.label, calm = true, fit = true, leading = { IconBtn(Ic.Back, "Back", onClick = onBack) }) {
            if (live) {
                CappedFont { OutlineButton("Add", spoken = "Add to the packing list") { adding = true } }
                SheetMoreMenu(listOfNotNull(
                    if (v.data.ticks.isEmpty()) null else MsgAction("Untick everything", note = "For the way home") { change("Nothing is ticked now.") { it.copy(ticks = emptyMap(), words = emptyMap()) } },
                    MsgAction("Take the list off this trip", note = "Add brings it back, with its ticks") { scope.launch {
                        val old = FolderDesk.pack(ctx, id) { it.copy(on = PackData.NO) }; if (old != null && snack.offerUndo(ctx, "The list is off this trip.")) FolderDesk.pack(ctx, id) { it.copy(on = old.on) } else onBack()
                    } }), C.text, "More for the packing list", FolderAdd.PACK.label)
            }
        }
        if (s != null) Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
            v.frame?.let { f -> listOf(Packing.and(f.towns), f.spoken).filter { it.isNotEmpty() }.joinToString(", ") }?.takeIf { it.isNotEmpty() }?.let { Text(it, style = T.small, color = C.text2) }
            val kinds = Packing.Kind.entries; val last = if (s.group(Packing.Kind.THINGS) != null || s.group(Packing.Kind.MAYBE) == null) Packing.Kind.THINGS else Packing.Kind.MAYBE
            for (k in kinds) {
                val g = s.group(k); val med = k == Packing.Kind.MEDICINES; val hidden = med && (shut || s.locked)
                val lines = if (hidden) emptyList() else g?.lines.orEmpty(); val rows = ArrayList<@Composable () -> Unit>()
                lines.forEach { l -> rows += { PackLine(l, if (live) menu(l) else emptyList(), if (l.asks) ({ Links.wanted.value = Place.Folder(v.health, "medicine:${l.of}") }) else null, if (live) ({ change { d -> d.tick(l) } }) else null) } }
                if (k == Packing.Kind.PAPERS) s.tickets?.let { i -> rows += { v.ticket.let { t -> if (t == null) PackInfo(i) else GoRow(i.title, i.note, "show the ticket") { Links.wanted.value = Place.Folder(id, FolderSpot.ticket(t)) } } } }
                if (hidden && (s.locked || g != null)) rows += { PackLocked() }
                if (med && !hidden) s.abroad?.let { i -> rows += { GoRow(i.title, i.note, "open the page") { runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(s.abroadUrl)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } } } }
                if (k == Packing.Kind.CLOTHES) s.early?.let { i -> rows += { PackInfo(i) } }
                if (k == last && s.out.isNotEmpty() && live) rows += { GoRow("Not on this trip", s.out.joinToString(", ") { it.title }, "see what is not on it") { outside = true } }
                val soon = if (hidden) emptyList() else if (med) s.runsOut else emptyList(); val foot = g?.foot.orEmpty()
                if (rows.isEmpty() && soon.isEmpty() && foot.isEmpty()) continue
                key(k) { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Section(if (hidden) k.title else s.title(k))
                    if (live) soon.forEach { r -> RunsOutCard(r, v.health) { scope.launch {
                        val w = FolderDesk.work(ctx); val old = if (r.collect) w.medicineCollected(v.health, r.entry) else w.medicineOrdered(v.health, r.entry)
                        if (old != null && snack.offerUndo(ctx, if (r.collect) HealthWords.COLLECTED_SNACK else HealthWords.ORDERED_SNACK)) w.restoreEntry(v.health, old)
                    } } }
                    if (rows.isNotEmpty()) Panel { rows.forEachIndexed { i, r -> if (i > 0) Rule(); r() } }
                    if (foot.isNotEmpty()) Text(foot, style = T.small, color = C.text2)
                } }
            }
            if (s.groups.isEmpty() && s.early == null && s.tickets == null && !s.locked) Text(if (live) "Nothing is on the list yet. Add what you want to take." else "Nothing was on the list.", style = T.body, color = C.text)
        }
        PassingMessage(snack, Modifier.fillMaxWidth())
    }
    if (adding) PackWrite("What do you want to pack?", "", "Add", !prefs.aboutOff, { adding = false }) { t, always ->
        adding = false; val l = PackData.lines(t)
        if (!always) change { it.add(t) } else if (l.size == 1) every(l.first()) else scope.launch {
            val done = l.mapNotNull { desk.pack(it) }; if (snack.offerUndo(ctx, "${done.size} things are on every trip from now on.")) done.asReversed().forEach { desk.unpack(it) }
        }
    }
    changing?.let { n -> v?.data?.own?.firstOrNull { it.id == n }?.let { o -> PackWrite("What is right?", o.text, "Save", false, { changing = null }) { t, _ -> changing = null; change("Changed") { it.change(n, t) } } } }
    if (outside && s != null && live) PickSheet("Not on this trip", { outside = false }, caps = false) {
        if (s.out.isEmpty()) LaunchedEffect(Unit) { outside = false }
        s.out.forEach { l -> SheetRow(l.title, "Put it back on the list") { change { it.bringBack(l.key) } } }
    }
}

/** A line to tick. The whole row is the tick, so it can be done with one thumb. */
@Composable
private fun PackLine(l: Packing.Line, actions: List<MsgAction>, onOpen: (() -> Unit)?, onTick: (() -> Unit)?) = WithMenu(actions, "More for ${l.title}") {
    val spoken = l.spoken.trimEnd('.') + "."
    val base = if (onTick == null) Modifier else Modifier.toggleable(l.ticked, role = Role.Checkbox) { onTick() }
    val said = base.semantics(mergeDescendants = true) { contentDescription = if (onOpen == null) spoken else l.title; stateDescription = if (l.ticked) "Packed" else "Not packed" }
    // Where the words lead away, only the box is the tick.
    if (onOpen != null) Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min).heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(said.fillMaxHeight().padding(start = 14.dp, end = 12.dp), contentAlignment = Alignment.CenterStart) { CheckMark(l.ticked, box = minOf(iconSize(24), 36.dp)) }
        PackWords(l, Modifier.weight(1f).clickable(role = Role.Button, onClickLabel = "open it in Your health", onClick = onOpen).padding(top = 10.dp, bottom = 10.dp, end = 4.dp))
    } else Row(Modifier.fillMaxWidth().then(said).heightIn(min = 56.dp).padding(start = 14.dp, top = 10.dp, bottom = 10.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        CheckMark(l.ticked, box = minOf(iconSize(24), 36.dp))
        PackWords(l, Modifier.weight(1f))
    }
}
@Composable
private fun PackWords(l: Packing.Line, modifier: Modifier) = Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
    Text(l.title, style = if (l.ticked) T.bold.copy(textDecoration = TextDecoration.LineThrough) else T.bold, color = if (l.ticked) C.text2 else C.text)
    if (l.note.isNotEmpty()) Text(l.note, style = T.small, color = C.text2)
}

@Composable
private fun PackInfo(i: Packing.Info) = Column(Modifier.line().semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(2.dp)) { Text(i.title, style = T.bold, color = C.text); if (i.note.isNotEmpty()) Text(i.note, style = T.small, color = C.text2) }

@Composable
private fun PackLocked() { val ctx = LocalContext.current; val big = bigText()
    val words: @Composable (Modifier) -> Unit = { m -> Column(m, verticalArrangement = Arrangement.spacedBy(2.dp)) { Text("Your health is locked", style = T.bold, color = C.text); Text("Unlock it to see what to pack", style = T.small, color = C.text2) } }
    val unlock: @Composable () -> Unit = { TextAction("Unlock", C.text, "Unlock Your health") { AppLockUi.unlocked(ctx, true) {} } }
    if (big) Column(Modifier.line(), verticalArrangement = Arrangement.spacedBy(4.dp)) { words(Modifier.fillMaxWidth()); unlock() }
    else Row(Modifier.line(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) { Icon(Ic.Lock, null, tint = C.text, modifier = Modifier.size(iconSize(24))); words(Modifier.weight(1f)); unlock() }
}

/** A pack that does not last for the trip, with the step that is open. */
@Composable
private fun RunsOutCard(r: Packing.RunsOut, health: Long, onDone: () -> Unit) = Panel(border = C.amber, fill = C.amberBg) {
    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(r.title, style = T.bold, color = C.text); Text(r.text, style = T.body, color = C.text)
        if (r.collect) OutlineButton(HealthWords.COLLECTED, spoken = "${HealthWords.COLLECTED}: ${r.title}", onClick = onDone)
        else ButtonPair { OutlineButton(HealthWords.I_ORDERED, spoken = "${HealthWords.I_ORDERED}: ${r.title}", onClick = onDone); PrimaryButton(HealthWords.ORDER_NOW, spoken = "${HealthWords.ORDER_NOW}: ${r.title}") { Links.wanted.value = Place.Folder(health, "order:${r.entry}") } }
    }
}

/** Where things for a list are written, one on each line. [every]: with the switch for the next trips. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PackWrite(title: String, start: String, button: String, every: Boolean, onClose: () -> Unit, onSave: (String, Boolean) -> Unit) {
    var t by rememberSaveable(stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue(start, TextRange(start.length))) }
    var on by rememberSaveable { mutableStateOf(false) }; val focus = remember { FocusRequester() }
    ModalBottomSheet(onDismissRequest = onClose, sheetState = wholeSheet(), containerColor = C.bg, contentColor = C.text, shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)) {
        Column(Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).navigationBarsPadding().padding(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(title, style = T.bold.copy(fontSize = 20.sp, lineHeight = 26.sp), color = C.text, modifier = Modifier.semantics { heading() })
            BasicTextField(t, { t = it }, textStyle = T.body.copy(color = C.text), cursorBrush = SolidColor(C.accent), modifier = Modifier.fillMaxWidth().border(2.dp, C.edge, RoundedCornerShape(12.dp)).padding(12.dp).heightIn(min = if (start.isEmpty()) 60.dp else 30.dp, max = 220.dp).focusRequester(focus).semantics { contentDescription = title })
            LaunchedEffect(Unit) { focus.requestFocus() }
            if (start.isEmpty()) Text("One thing on each line.", style = T.small, color = C.text2)
            if (every) SwitchRow("Pack every time", on, "Also on your next trips") { on = it }
            ButtonPair(gap = 10.dp) { OutlineButton("Cancel", onClick = onClose); PrimaryButton(button, enabled = t.text.isNotBlank()) { onSave(t.text, on) } }
        }
    }
}
