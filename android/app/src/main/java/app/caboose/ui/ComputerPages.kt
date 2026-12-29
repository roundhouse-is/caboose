package app.caboose.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.border
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import app.caboose.agent.ContextEngine
import app.caboose.computer.ComputerBuild
import app.caboose.computer.ComputerCan
import app.caboose.computer.ComputerDesk
import app.caboose.computer.ComputerFetch
import app.caboose.computer.ComputerFoundFile
import app.caboose.computer.ComputerItem
import app.caboose.computer.ComputerListing
import app.caboose.computer.ComputerMeeting
import app.caboose.computer.ComputerPageWords
import app.caboose.computer.ComputerPairing
import app.caboose.computer.ComputerAsServer
import app.caboose.computer.ComputerStore
import app.caboose.computer.ComputerSwitch
import app.caboose.computer.ComputerWebsites
import app.caboose.computer.ComputerWords
import app.caboose.computer.KnownComputer
import app.caboose.computer.NotConnected
import app.caboose.computer.Standing
import app.caboose.computer.WhoAnswers
import app.caboose.computer.worker
import app.caboose.data.Prefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException

private fun seconds() = System.currentTimeMillis() / 1000

/** The computers of this phone. [read] is false until they are read, and [failed] when they cannot be, which is not the same as none. */
private data class Known(val all: List<KnownComputer> = emptyList(), val read: Boolean = false, val failed: Boolean = false, val lostOne: Boolean = false)

@Composable
private fun known(store: ComputerStore): Known {
    val turn by store.changes.collectAsStateWithLifecycle()
    return produceState(Known(), turn) {
        value = withContext(Dispatchers.IO) { runCatching { Known(store.book.computers, read = true, lostOne = store.lostOne) }.getOrElse { Known(read = true, failed = true) } }
    }.value
}

/** What the row in Settings says. It is blank until the computer was asked. */
@Composable
internal fun computerSetting(network: Boolean): ComputerWords.Setting {
    val ctx = LocalContext.current
    val known = known(remember { ComputerStore.get(ctx) })
    if (known.failed || !known.read) return ComputerWords.Setting("")
    if (known.all.isEmpty()) return ComputerWords.Setting(ComputerPageWords.NEEDS)
    val only = known.all.singleOrNull() ?: return ComputerWords.setting(known.all.map { Standing.Ready })
    val desk = remember(only.id) { ComputerDesk.of(ctx, only.id) }
    val view by desk.view.collectAsStateWithLifecycle()
    LaunchedEffect(desk, only.pairing) { desk.refresh() }
    return ComputerPageWords.setting(view, network, seconds())
}

/** Connecting a computer, and its folders. No release has a way here, see [ComputerSwitch]. */
@Composable
fun ComputerPages(onBack: () -> Unit) {
    if (!ComputerSwitch.on) return
    val ctx = LocalContext.current
    val store = remember { ComputerStore.get(ctx) }
    val known = known(store)
    val names = remember(known) { known.all.map { it.id }.zip(ComputerPageWords.names(known.all)).toMap() }
    var stack by rememberSaveable { mutableStateOf(listOf<String>()) }
    var note by rememberSaveable { mutableStateOf("") }
    fun push(p: String) { note = ""; stack = stack + p }
    fun pop() { note = ""; if (stack.isEmpty()) onBack() else stack = stack.dropLast(1) }
    // The first connection makes this phone know a computer while its page still has to say so.
    var connecting by rememberSaveable { mutableStateOf(false) }
    fun home() { stack = emptyList(); connecting = false }
    BackHandler(enabled = stack.isNotEmpty()) { pop() }
    if (!known.read) { ComputerPage(ComputerPageWords.TITLE, ::pop) {}; return }
    if (known.failed) {
        ComputerPage(ComputerPageWords.TITLE, ::pop) { Said(ComputerPageWords.Line(ComputerPageWords.UNREAD, ComputerPageWords.UNREAD_HOW)) }
        return
    }
    val page = stack.lastOrNull() ?: when { connecting || known.all.isEmpty() -> "connect"; known.all.size == 1 -> "one:${known.all[0].id}"; else -> "all" }
    if (page == "connect" && stack.isEmpty()) LaunchedEffect(Unit) { connecting = true }
    val told = note.ifEmpty { if (known.lostOne) ComputerPageWords.LOST else "" }
    val id = page.split(':').getOrNull(1).orEmpty(); val folder = page.split(':').getOrNull(2).orEmpty()
    val name = names[id] ?: ComputerWords.name(null)
    // It outlives the page that asked for it, so going back in the middle still ends at what is there then.
    val scope = rememberCoroutineScope()
    var leaving by remember { mutableStateOf<String?>(null) }
    var fault by remember(page) { mutableStateOf(false) }
    /** Takes this computer off the phone, and says it when the computer could not be [told]. */
    fun leave(id: String, told: Boolean) {
        if (leaving != null) return
        leaving = id; fault = false
        val gone = ComputerPageWords.notTold(names[id] ?: ComputerWords.name(null))
        scope.launch {
            try {
                val knows = ComputerDesk.of(ctx, id).disconnect()
                // Whoever is somewhere else by then stays there.
                if (stack.any { it.split(':').getOrNull(1) == id }) home()
                note = if (knows || !told) "" else gone
            } catch (_: IOException) { fault = true } finally { leaving = null }
        }
    }
    // Only a way back to a computer that was taken off in the meantime.
    val lost = id.isNotEmpty() && known.all.none { it.id == id } && page.substringBefore(':') != "connect"
    if (lost) { LaunchedEffect(page, leaving) { if (leaving == null) home() } }
    key(page) {
        when (page.substringBefore(':')) {
            "connect" -> ConnectPage(store, told, known.all.isEmpty(), id.ifEmpty { null }, names, leaving != null, fault, ::pop, onRemove = { leave(it, told = false) }) { home() }
            "all" -> AllPage(known.all, names, told, ::pop, onOpen = { push("one:$it") }) { push("connect") }
            "one" -> OnePage(id, name, told, leaving != null, fault, ::pop, onOpen = ::push, onDelete = { leave(id, told = false) }, onAgain = { push("connect:$id") }) { push("connect") }
            "folders" -> FoldersPage(id, name, ::pop, onAny = { push("any:$id") }) { push("folder:$id:$it") }
            "any" -> AnyFilePage(id, name, ::pop)
            "folder" -> FolderPage(id, folder, name, ::pop)
            "sites" -> WebsitesPage(id, name, ::pop)
            "leave" -> LeavePage(id, name, leaving != null, fault, ::pop) { leave(id, told = true) }
        }
    }
    if (known.lostOne) LaunchedEffect(Unit) { note = ComputerPageWords.LOST; withContext(Dispatchers.IO) { runCatching { store.toldLost() } } }
}

/** A page of this part. The buttons stand at the thumb, and at the end of the words when large text needs the room. */
@Composable
internal fun ComputerPage(title: String, onBack: () -> Unit, buttons: (@Composable () -> Unit)? = null, scroll: ScrollState = rememberScrollState(), content: @Composable ColumnScope.() -> Unit) {
    val big = bigText()
    Column(Modifier.fillMaxSize().background(C.bg)) {
        ScreenBar(title, calm = true, leading = { IconBtn(Ic.Back, "Back", onClick = onBack) })
        Column(Modifier.weight(1f).verticalScroll(scroll).padding(16.dp).then(if (big || buttons == null) Modifier.navigationBarsPadding() else Modifier), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            content()
            if (big) buttons?.invoke()
        }
        if (!big && buttons != null) Box(Modifier.fillMaxWidth().navigationBarsPadding().padding(16.dp)) { buttons() }
    }
}

@Composable
internal fun Said(line: ComputerPageWords.Line, amber: Boolean = true, button: String? = null, second: (@Composable () -> Unit)? = null, onClick: () -> Unit = {}) =
    Panel(border = if (amber) C.amber else C.line, fill = if (amber) C.amberBg else C.surface) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Column(Told, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(line.title, style = T.bold, color = C.text)
                if (line.rest.isNotEmpty()) Text(line.rest, style = T.small, color = C.text)
            }
            if (button != null) FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) { OutlineButton(button, onClick = onClick); second?.invoke() }
        }
    }

/** How far taking a computer off this phone is. */
@Composable
private fun Leaving(going: Boolean, fault: Boolean) { if (going) TaskLine(ComputerPageWords.DISCONNECTING) else if (fault) Said(ComputerPageWords.Line(ComputerPageWords.FAILED)) }

/** A line that leads on. */
@Composable
private fun RowInto(title: String, detail: String = "", dim: Boolean = false, onClick: () -> Unit) =
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).focusRing(CardShape).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = T.bold, color = if (dim) C.text2 else C.text)
            if (detail.isNotEmpty()) Text(detail, style = T.small, color = C.text2)
        }
        Image(rememberVectorPainter(Ic.Chevron), null, colorFilter = ColorFilter.tint(C.text3), modifier = Modifier.size(iconSize(18)))
    }

// ---------- Connecting ----------

private object NoMeeting : ComputerMeeting { override suspend fun meet(code: String) = ComputerMeeting.Answer.Not(NotConnected.Other) }

@Composable
private fun ConnectPage(store: ComputerStore, note: String, first: Boolean, again: String?, names: Map<String, String>, leaving: Boolean, fault: Boolean, onBack: () -> Unit, onRemove: (String) -> Unit, onDone: () -> Unit) {
    val scope = rememberCoroutineScope()
    val pairing = remember { ComputerPairing(store, ComputerBuild.meeting ?: NoMeeting, ComputerBuild::line, ::seconds, again) { f -> ContextEngine.scope.launch(Dispatchers.IO) { f() } } }
    val step by pairing.step.collectAsStateWithLifecycle()
    val buttons: (@Composable () -> Unit) = {
        when (val s = step) {
            is ComputerPairing.Step.Hold -> OutlineButton(ComputerPageWords.LATER, Modifier.fillMaxWidth(), onClick = onBack)
            ComputerPairing.Step.Asking, is ComputerPairing.Step.Words -> OutlineButton(ComputerPageWords.STOP, Modifier.fillMaxWidth(), onClick = onBack)
            is ComputerPairing.Step.Connected -> s.old?.let { old ->
                ButtonPair { OutlineButton(ComputerPageWords.KEEP_BOTH, Modifier.heightIn(min = 52.dp), enabled = !leaving, onClick = onDone); PrimaryButton(ComputerPageWords.REMOVE_OLD, enabled = !leaving) { onRemove(old) } }
            } ?: PrimaryButton(ComputerPageWords.DONE, Modifier.fillMaxWidth(), onClick = onDone)
            is ComputerPairing.Step.Not -> if (!s.why.newCodeHelps) PrimaryButton(ComputerPageWords.FINISHED, Modifier.fillMaxWidth(), onClick = onBack)
                else ButtonPair { OutlineButton(ComputerPageWords.LATER, Modifier.heightIn(min = 52.dp), onClick = onBack); PrimaryButton(ComputerPageWords.SCAN_NEW) { pairing.again() } }
        }
    }
    key(step::class) {
        ComputerPage(ComputerPageWords.CONNECT, onBack, buttons) {
            when (val s = step) {
                is ComputerPairing.Step.Hold -> {
                    if (note.isNotEmpty()) Said(ComputerPageWords.Line(note))
                    Display(ComputerPageWords.HOLD, 28)
                    Text(if (first) "${ComputerPageWords.NEEDS_HOW} ${ComputerPageWords.HOLD_HOW}" else ComputerPageWords.HOLD_HOW, style = T.body, color = C.text)
                    if (s.other) Said(ComputerPageWords.Line(ComputerPageWords.OTHER_CODE))
                    ComputerCamera(ComputerBuild.standIn) { code -> scope.launch { pairing.run(code) } }
                    Text(ComputerPageWords.HOLD_CAMERA, style = T.small, color = C.text2)
                }
                ComputerPairing.Step.Asking -> TaskLine(ComputerPageWords.ASKING)
                is ComputerPairing.Step.Words -> {
                    val standIn = ComputerBuild.standIn
                    Display(ComputerPageWords.COMPARE, 28)
                    Panel(if (standIn != null) Modifier.clickable { standIn.yes() } else Modifier, border = C.text) {
                        Column(Modifier.fillMaxWidth().padding(18.dp).semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(8.dp)) { s.words.forEach { Text(it, style = T.display(if (bigText()) 24 else 34), color = C.text) } }
                    }
                    Text(ComputerPageWords.COMPARE_HOW, style = T.body, color = C.text)
                    s.replaces?.let { Text(ComputerPageWords.replaces(it), style = T.body, color = C.text) }
                    TaskLine(ComputerPageWords.waiting(ComputerWords.name(s.name)))
                }
                is ComputerPairing.Step.Connected -> {
                    Row(Told, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) { Lamp(C.green, 14.dp); Display(ComputerPageWords.CONNECTED, 32) }
                    // The new one has not said yet what it is, and only that tells two of the same name apart.
                    val ctx = LocalContext.current
                    if (s.old != null) LaunchedEffect(s.id) { ComputerDesk.of(ctx, s.id).refresh() }
                    Text(ComputerPageWords.connected(names[s.id] ?: ComputerWords.name(s.name)), style = T.body, color = C.text)
                    s.old?.let { old ->
                        val asks = ComputerPageWords.old(names[old] ?: ComputerWords.name(null))
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) { Text(asks.title, style = T.bold, color = C.text); Text(asks.rest, style = T.body, color = C.text) }
                    }
                    Leaving(leaving, fault)
                }
                is ComputerPairing.Step.Not -> {
                    val why = ComputerPageWords.not(s.why)
                    Row(Told, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) { Lamp(C.accent, 14.dp); Display(ComputerPageWords.NOT_CONNECTED, 32) }
                    Column(Told, verticalArrangement = Arrangement.spacedBy(6.dp)) { Text(why.title, style = T.bold, color = C.text); Text(why.rest, style = T.body, color = C.text) }
                }
            }
        }
    }
}

// ---------- The computers ----------

@Composable
private fun AllPage(all: List<KnownComputer>, names: Map<String, String>, note: String, onBack: () -> Unit, onOpen: (String) -> Unit, onAdd: () -> Unit) {
    val ctx = LocalContext.current
    val network by GatewayLink.network.collectAsStateWithLifecycle()
    ComputerPage(ComputerPageWords.ALL, onBack) {
        if (note.isNotEmpty()) Said(ComputerPageWords.Line(note))
        Panel {
            all.forEachIndexed { i, c ->
                key(c.id) {
                    val view = desk(ComputerDesk.of(ctx, c.id))
                    if (i > 0) Rule()
                    RowInto(names[c.id].orEmpty(), ComputerPageWords.setting(view, network, seconds()).value) { onOpen(c.id) }
                }
            }
        }
        OutlineButton(ComputerPageWords.ADD_COMPUTER, Modifier.fillMaxWidth(), onClick = onAdd)
    }
}

/** Asked anew as long as the page is open. */
@Composable
private fun desk(desk: ComputerDesk): ComputerDesk.View {
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(desk, owner) { owner.repeatOnLifecycle(Lifecycle.State.RESUMED) { desk.watch() } }
    return desk.view.collectAsStateWithLifecycle().value
}

/** How it stands, above everything else on a page of this computer. Nothing when all is well. [onNew] leads to a new code. */
@Composable
private fun Top(desk: ComputerDesk, view: ComputerDesk.View, standing: Standing?, name: String, onNew: (() -> Unit)? = null) {
    val scope = rememberCoroutineScope()
    val trying by desk.trying.collectAsStateWithLifecycle()
    val onAgain: () -> Unit = { scope.launch { desk.refresh(byHand = true) } }
    if (view.reach == ComputerDesk.Reach.Asking || trying) { TaskLine(ComputerPageWords.asking(name)); return }
    val update = when (view.reach) { ComputerDesk.Reach.UpdatePhone -> NotConnected.UpdatePhone; ComputerDesk.Reach.UpdateComputer -> NotConnected.UpdateComputer; else -> null }
    if (update != null) { Said(ComputerPageWords.not(update)); return }
    if (view.reach == ComputerDesk.Reach.NotChecked) {
        Said(ComputerPageWords.notChecked(name), button = ComputerPageWords.TRY_AGAIN, second = onNew?.takeIf { view.anew }?.let { new -> { OutlineButton(ComputerPageWords.CONNECT_AGAIN, onClick = new) } }, onClick = onAgain)
        return
    }
    val odd = when (view.reach) { ComputerDesk.Reach.Later -> ComputerDesk.Said.Later(null); ComputerDesk.Reach.Failed -> ComputerDesk.Said.Failed; else -> null }
    if (odd != null) { ComputerPageWords.said(odd, name, seconds())?.let { Said(it, button = ComputerPageWords.TRY_AGAIN, onClick = onAgain) }; return }
    val last = view.computer?.stateAt ?: 0
    ComputerPageWords.top(standing ?: return, name, last, seconds())?.let { line ->
        Said(line, button = if (standing is Standing.Paused || standing == Standing.Waiting || standing == Standing.ConnectAgain) null else ComputerPageWords.TRY_AGAIN, onClick = onAgain)
    }
}

/** Under [Top]: a question that waits for this phone, so that it is not silent about it. */
@Composable
private fun Asks(view: ComputerDesk.View, name: String) { view.question(seconds())?.let { Said(ComputerPageWords.question(it, name)) } }

@Composable
private fun OnePage(id: String, name: String, note: String, leaving: Boolean, fault: Boolean, onBack: () -> Unit, onOpen: (String) -> Unit, onDelete: () -> Unit, onAgain: () -> Unit, onAdd: () -> Unit) {
    val ctx = LocalContext.current
    val desk = remember(id) { ComputerDesk.of(ctx, id) }
    val view = desk(desk)
    val network by GatewayLink.network.collectAsStateWithLifecycle()
    val standing = view.standing(network, seconds())?.worker
    val gone = standing?.let { ComputerPageWords.gone(it, name, seconds()) }
    if (gone != null) {
        ComputerPage(ComputerPageWords.TITLE, onBack, { ButtonPair { OutlineButton(ComputerPageWords.DELETE_NOW, Modifier.heightIn(min = 52.dp), C.accentText, enabled = !leaving, onClick = onDelete); PrimaryButton(ComputerPageWords.CONNECT_AGAIN, enabled = !leaving, onClick = onAgain) } }) {
            Display(ComputerPageWords.NOT_CONNECTED, 32)
            Text(gone.title, style = T.body, color = C.text)
            if (gone.rest.isNotEmpty()) Text(gone.rest, style = T.body, color = C.text)
            Leaving(leaving, fault)
        }
        return
    }
    ComputerPage(name, onBack) {
        if (note.isNotEmpty()) Said(ComputerPageWords.Line(note))
        Top(desk, view, standing, name, onNew = onAgain)
        Asks(view, name)
        if (view.reach == ComputerDesk.Reach.Here && standing == Standing.Ready) Row(Told, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) { Lamp(C.green, 10.dp); Text(ComputerPageWords.READY, style = T.bold, color = C.text) }
        if (standing == Standing.ConnectAgain) PrimaryButton(ComputerPageWords.CONNECT_AGAIN, Modifier.fillMaxWidth(), onClick = onAgain)
        val folders = view.folders
        if (folders != null && ComputerCan.Folders in view.can) Panel { RowInto(ComputerPageWords.FOLDERS, ComputerPageWords.foldersRow(view.computer?.state?.ownFolder != null, folders.size)) { onOpen("folders:$id") } }
        if (ComputerCan.SignIns in view.can) Panel { RowInto(ComputerWebsites.TITLE, view.sites?.let(ComputerWebsites::row).orEmpty()) { onOpen("sites:$id") } }
        ComputerChats(desk, view, name)
        ComputerPageWords.also(view.computer?.state?.others.orEmpty().map { it.name }).takeIf { it.isNotEmpty() }?.let { Text(it, style = T.small, color = C.text2) }
        Refused(desk, view, name)
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlineButton(ComputerPageWords.ADD_COMPUTER, Modifier.fillMaxWidth(), onClick = onAdd)
            OutlineButton(ComputerPageWords.DISCONNECT, Modifier.fillMaxWidth(), C.accentText) { onOpen("leave:$id") }
        }
    }
}

/** Whether the chats of this phone go there. */
@Composable
internal fun ComputerChats(desk: ComputerDesk, view: ComputerDesk.View, name: String) {
    val prefs = Prefs.get(LocalContext.current)
    val settings by prefs.flow.collectAsStateWithLifecycle(prefs.value)
    val used = ComputerAsServer.answersChats(settings, desk.id)
    if (!used && (view.computer?.let(WhoAnswers::of) ?: WhoAnswers.Nobody).let { it == WhoAnswers.Nobody || it == WhoAnswers.NotKnown }) return
    val line = ComputerPageWords.chats(used, name, if (used) ComputerAsServer.after(settings, desk.id) else "")
    Panel {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Column(Told, verticalArrangement = Arrangement.spacedBy(4.dp)) { Text(line.title, style = T.bold, color = C.text); Text(line.rest, style = T.small, color = C.text2) }
            if (used) OutlineButton(ComputerPageWords.STOP_CHATS, Modifier.fillMaxWidth()) { prefs.update { ComputerAsServer.left(it, desk.id) } }
            else PrimaryButton(ComputerPageWords.USE_CHATS, Modifier.fillMaxWidth()) { prefs.update { ComputerAsServer.chosen(it, desk.id, name) } }
        }
    }
}

/** The services that this phone said "Not this one" to, each with the way back. */
@Composable
private fun Refused(desk: ComputerDesk, view: ComputerDesk.View, name: String) {
    val scope = rememberCoroutineScope()
    var going by remember { mutableStateOf(false) }
    var said by remember { mutableStateOf<ComputerDesk.Said?>(null) }
    for (service in view.refused) key(service.service) {
        Panel {
            Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(ComputerWords.refused(service), style = T.bold, color = C.text)
                OutlineButton(ComputerWords.USE_AGAIN, enabled = !going && view.reach == ComputerDesk.Reach.Here) { going = true; scope.launch { try { said = desk.use(service.service, yes = true) } finally { going = false } } }
            }
        }
    }
    if (view.refused.isNotEmpty()) said?.let { ComputerPageWords.said(it, name, seconds()) }?.let { Said(it) }
}

@Composable
private fun LeavePage(id: String, name: String, going: Boolean, fault: Boolean, onBack: () -> Unit, onLeave: () -> Unit) {
    val ctx = LocalContext.current
    val desk = remember(id) { ComputerDesk.of(ctx, id) }
    val view = desk(desk)
    ComputerPage(ComputerPageWords.DISCONNECT, onBack, {
        ButtonPair {
            OutlineButton(ComputerPageWords.STAY, Modifier.heightIn(min = 52.dp), enabled = !going, onClick = onBack)
            PrimaryButton(ComputerPageWords.DISCONNECT, enabled = !going, onClick = onLeave)
        }
    }) {
        Display(ComputerPageWords.disconnect(name), 28)
        Text(ComputerPageWords.disconnectHow(view.reached), style = T.body, color = C.text)
        val settings = Prefs.get(ctx).value
        if (ComputerAsServer.answersChats(settings, id)) ComputerAsServer.after(settings, id).takeIf { it.isNotEmpty() }?.let { Text(ComputerPageWords.chatsGo(it), style = T.body, color = C.text) }
        Leaving(going, fault)
    }
}

// ---------- Its folders ----------

@Composable
private fun FoldersPage(id: String, name: String, onBack: () -> Unit, onAny: () -> Unit, onOpen: (String) -> Unit) {
    val ctx = LocalContext.current
    val desk = remember(id) { ComputerDesk.of(ctx, id) }
    val view = desk(desk)
    val network by GatewayLink.network.collectAsStateWithLifecycle()
    val standing = view.standing(network, seconds())?.worker
    val here = view.reach == ComputerDesk.Reach.Here
    val folders = view.folders
    ComputerPage(ComputerPageWords.FOLDERS, onBack) {
        Top(desk, view, standing, name)
        val gone = standing?.let { ComputerPageWords.gone(it, name, seconds()) }
        if (gone != null) { Said(ComputerPageWords.Line(gone.title, gone.rest)); return@ComputerPage }
        Asks(view, name)
        if (folders == null) return@ComputerPage
        view.computer?.state?.ownFolder?.let { own -> Panel { RowInto(ComputerPageWords.OWN, ComputerPageWords.own(own.things), dim = !here) { onOpen("own") } } }
        if (folders.isEmpty()) Panel {
            Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(ComputerPageWords.NO_FOLDERS, style = T.bold, color = C.text); Text(ComputerPageWords.NO_FOLDERS_HOW, style = T.small, color = C.text2)
            }
        } else Panel {
            folders.forEachIndexed { i, f -> key(f.id) { if (i > 0) Rule(); RowInto(f.name, ComputerPageWords.detail(f, seconds()), dim = !here || f.away != null) { onOpen(f.id) } } }
        }
        if (view.allFiles == true) Panel { RowInto(ComputerPageWords.ALL_FILES, ComputerPageWords.ALL_FILES_HOW, dim = !here, onClick = onAny) }
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(ComputerPageWords.ADD_THERE, style = T.bold, color = C.text); Text(ComputerPageWords.ADD_THERE_HOW, style = T.small, color = C.text2)
            if (view.allFiles == false) Text(ComputerPageWords.ALL_FILES_THERE, style = T.small, color = C.text2)
        }
        Text(ComputerPageWords.ASKS, style = T.small, color = C.text2)
    }
}

// ---------- Its websites ----------

/** Where the person signed in there. Only the computer adds one or signs in again, so nothing here is a button. */
@Composable
private fun WebsitesPage(id: String, name: String, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val desk = remember(id) { ComputerDesk.of(ctx, id) }
    val view = desk(desk)
    val network by GatewayLink.network.collectAsStateWithLifecycle()
    val standing = view.standing(network, seconds())?.worker
    val here = view.reach == ComputerDesk.Reach.Here
    val sites = view.sites
    val scope = rememberCoroutineScope()
    var fault by remember { mutableStateOf<ComputerDesk.Said?>(null) }
    suspend fun ask() { fault = null; fault = desk.askSites().takeIf { it != ComputerDesk.Said.Done } }
    LaunchedEffect(here) { if (here) ask() }
    ComputerPage(ComputerWebsites.TITLE, onBack) {
        Top(desk, view, standing, name)
        val gone = standing?.let { ComputerPageWords.gone(it, name, seconds()) }
        if (gone != null) { Said(ComputerPageWords.Line(gone.title, gone.rest)); return@ComputerPage }
        Asks(view, name)
        if (here) fault?.let { ComputerPageWords.said(it, name, seconds()) }?.let { Said(it, button = ComputerPageWords.TRY_AGAIN) { scope.launch { ask() } } }
        if (sites == null) return@ComputerPage
        if (sites.isEmpty()) Panel {
            Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(ComputerWebsites.NONE, style = T.bold, color = C.text); Text(ComputerWebsites.NONE_HOW, style = T.small, color = C.text2)
            }
        } else Panel {
            ComputerWebsites.lines(sites, seconds()).forEachIndexed { i, s -> key(s.host) {
                if (i > 0) Rule()
                Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp).semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(ComputerWebsites.whole(s.host), style = T.bold, color = if (here) C.text else C.text2, modifier = Modifier.semantics { contentDescription = s.host })
                    Text(s.signedIn, style = T.small, color = C.text2)
                    if (s.asks.isNotEmpty()) Text(s.asks, style = T.small, color = if (here) C.text else C.text2)
                }
            } }
        }
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(ComputerWebsites.ADD, style = T.bold, color = C.text); Text(if (sites.isEmpty()) ComputerWebsites.ADD_HOW else ComputerWebsites.AGAIN_HOW, style = T.small, color = C.text2)
            Text(ComputerWebsites.opensWith(view.computer?.state?.computer?.system), style = T.small, color = C.text2)
        }
    }
}

/** What lies in a folder. A step into another one stays on this page, so the way back goes up first. */
@Composable
private fun FolderPage(id: String, folder: String, name: String, onBack: () -> Unit) {
    val ctx = LocalContext.current; val scope = rememberCoroutineScope()
    val desk = remember(id) { ComputerDesk.of(ctx, id) }
    val view = desk(desk)
    val network by GatewayLink.network.collectAsStateWithLifecycle()
    val shared = view.folders?.firstOrNull { it.id == folder }
    var path by rememberSaveable { mutableStateOf(listOf<ComputerStep>()) }
    var find by rememberSaveable { mutableStateOf("") }
    val listing = remember(desk, folder) { ComputerListing { path, find, after -> desk.list(folder, path, find, after) } }
    val shown by listing.shown.collectAsStateWithLifecycle()
    val said = shown.said
    val trying by desk.trying.collectAsStateWithLifecycle()
    var asks by remember { mutableStateOf(false) }
    var round by remember { mutableStateOf(0) }
    var going by remember { mutableStateOf(false) }
    val own = folder == "own"
    val title = path.lastOrNull()?.name ?: if (own) ComputerPageWords.OWN else shared?.name ?: ComputerPageWords.FOLDERS
    fun up() { if (path.isEmpty()) onBack() else { path = path.dropLast(1); find = "" } }
    BackHandler(enabled = path.isNotEmpty()) { up() }
    val missing by desk.missing.collectAsStateWithLifecycle()
    LaunchedEffect(path, find, round, missing, shared?.away != null) { listing.look(path.lastOrNull()?.path.orEmpty(), find) }
    val standing = view.standing(network, seconds())?.worker
    val paused = standing is Standing.Paused
    LaunchedEffect(paused) { if (!paused) listing.goesOn() }
    // A tap opens it, and nothing else does: after a restart the page stands at the list again.
    var opened by remember { mutableStateOf<ComputerItem?>(null) }
    val scroll = remember(path) { ScrollState(0) }
    opened?.let { file -> ComputerFilePage(desk, file, name, { ComputerFetch.of(it, desk, folder, file) }) { opened = null }; return }
    ComputerPage(title, ::up, scroll = scroll) {
        if (view.reached) ComputerPageWords.top(standing ?: Standing.Ready, name, 0, seconds())?.let { Said(it) }
        val many = (if (own) view.computer?.state?.ownFolder?.things else shared?.files) ?: 0
        val list = shown.items; val line = said?.let { ComputerPageWords.said(it, name, seconds()) }
        // The page says it above already.
        val told = paused && view.reached && said is ComputerDesk.Said.Paused
        if (shared?.away == null && (many >= ComputerPageWords.FIND_FROM && list?.isEmpty() != true && said?.again != false || find.isNotEmpty())) FindBox(find) { find = it }
        if (!trying && !told) line?.let { Said(it, button = if (said?.again == true) ComputerPageWords.TRY_AGAIN else null) { round++; scope.launch { desk.refresh(byHand = true) } } }
        if (list == null && line == null || trying) TaskLine(ComputerPageWords.asking(name))
        if (list != null && list.isEmpty()) Text(if (find.isBlank()) ComputerPageWords.EMPTY else ComputerPageWords.NOTHING_FOUND, style = T.body, color = C.text)
        if (!list.isNullOrEmpty()) Panel {
            list.forEachIndexed { i, item ->
                key(item.path) {
                    if (i > 0) Rule()
                    val inside = item.files
                    if (inside != null) RowInto(item.name, ComputerPageWords.files(inside)) { path = path + ComputerStep(item.name, item.path); find = "" }
                    else RowInto(item.name, ComputerPageWords.size(item.bytes)) { opened = item }
                }
            }
        }
        if (shown.more != null) OutlineButton(ComputerPageWords.MORE, Modifier.fillMaxWidth(), enabled = !shown.going) { scope.launch { listing.more() } }
        if (path.isEmpty() && shared != null && shown.mayStop) OutlineButton(ComputerPageWords.STOP_SHOWING, Modifier.fillMaxWidth(), C.accentText, enabled = !going && view.reach == ComputerDesk.Reach.Here) { asks = true }
    }
    if (asks) AlertDialog(onDismissRequest = { asks = false }, title = { Text("${ComputerPageWords.STOP_SHOWING}?", style = T.bold, color = C.text) }, text = { Text(ComputerPageWords.STOP_SHOWING_HOW, style = T.body, color = C.text) },
        confirmButton = { TextAction(ComputerPageWords.STOP_IT) { asks = false; going = true; scope.launch { val answer = desk.remove(folder); if (answer == ComputerDesk.Said.Done) onBack() else listing.says(answer); going = false } } },
        dismissButton = { TextAction(ComputerPageWords.KEEP, C.text) { asks = false } })
}

/** Any file of the computer, as long as somebody there lets this phone. Only the person sees what is found, and it opens with face, finger or PIN. */
@Composable
private fun AnyFilePage(id: String, name: String, onBack: () -> Unit) {
    val ctx = LocalContext.current; val scope = rememberCoroutineScope(); val keys = LocalSoftwareKeyboardController.current
    val desk = remember(id) { ComputerDesk.of(ctx, id) }
    val view = desk(desk)
    val network by GatewayLink.network.collectAsStateWithLifecycle()
    val standing = view.standing(network, seconds())?.worker
    val key = remember { ComputerBuild.pickKey ?: PhonePickKey(ctx) }
    var locks by remember { mutableStateOf<Boolean?>(null) }
    // The person may set a screen lock in the settings of the phone and come back.
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(owner) { owner.repeatOnLifecycle(Lifecycle.State.RESUMED) { locks = key.public(id) != null } }
    var words by rememberSaveable { mutableStateOf("") }
    var going by remember { mutableStateOf(false) }
    var said by remember { mutableStateOf<ComputerDesk.Said?>(null) }
    // A tap opens it, and nothing else does.
    var opened by remember { mutableStateOf<Pair<String, ComputerFoundFile>?>(null) }
    // What the found files were searched with, whatever is typed since.
    var searched by remember { mutableStateOf("") }
    // Switched on again there: what was said before that counts for nothing.
    LaunchedEffect(view.allFiles) { if (said == ComputerDesk.Said.NotSwitchedOn) said = null }
    fun look() {
        going = true; said = null
        scope.launch { val mine = key.public(id); locks = mine != null; said = mine?.let { desk.find(searched, it) }; going = false }
    }
    fun search() { if (!going && words.isNotBlank()) { searched = words; keys?.hide(); look() } }
    // The list has a file that is gone.
    val missing by desk.missing.collectAsStateWithLifecycle()
    LaunchedEffect(missing) { if (!going && said is ComputerDesk.Said.Found) look() }
    opened?.let { file -> ComputerFilePage(desk, file, name, { ComputerFetch.of(it, desk, id, searched, file.first, file.second, key, name) }) { opened = null }; return }
    ComputerPage(ComputerPageWords.ALL_FILES, onBack) {
        Top(desk, view, standing, name)
        val off = view.allFiles != true || said == ComputerDesk.Said.NotSwitchedOn
        if (off) { ComputerPageWords.said(ComputerDesk.Said.NotSwitchedOn, name, seconds())?.let { Said(it) }; return@ComputerPage }
        if (locks == false) { Said(ComputerPageWords.noLock); return@ComputerPage }
        FindBox(words, ::search) { words = it }
        PrimaryButton(ComputerPageWords.SEARCH, Modifier.fillMaxWidth(), enabled = !going && words.isNotBlank() && locks == true, onClick = ::search)
        if (going) TaskLine(ComputerPageWords.searching(name))
        said?.let { ComputerPageWords.said(it, name, seconds()) }?.let { Said(it) }
        val found = (said as? ComputerDesk.Said.Found)?.found
        if (found == null) { Text(ComputerPageWords.ALL_FILES_SEEN, style = T.small, color = C.text2); return@ComputerPage }
        if (found.files.isEmpty()) Text(ComputerPageWords.NOTHING_FOUND, style = T.body, color = C.text, modifier = Told)
        else Panel { found.files.forEachIndexed { i, f -> key(f.file) { if (i > 0) Rule(); RowInto(f.name, ComputerPageWords.detail(f)) { opened = found.list to f } } } }
        found.notAll?.let { Text(ComputerPageWords.notAll(it), style = T.small, color = C.text2) }
    }
}

/** One step into a folder. The path goes back to the computer as it came, and only the name is for the eye. */
@kotlinx.serialization.Serializable
private data class ComputerStep(val name: String, val path: String) : java.io.Serializable

@Composable
private fun FindBox(words: String, onSearch: (() -> Unit)? = null, onWords: (String) -> Unit) =
    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).background(C.surface, CardShape).border(2.dp, C.edge, CardShape).padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Image(rememberVectorPainter(Ic.Search), null, colorFilter = ColorFilter.tint(C.text2), modifier = Modifier.size(iconSize(20)))
        Box(Modifier.weight(1f)) {
            if (words.isEmpty()) Text(ComputerPageWords.FIND, style = T.body, color = C.text3)
            BasicTextField(words, onWords, textStyle = T.body.copy(color = C.text), singleLine = true, keyboardOptions = KeyboardOptions(imeAction = if (onSearch != null) ImeAction.Search else ImeAction.Default), keyboardActions = KeyboardActions(onSearch = { onSearch?.invoke() }), cursorBrush = SolidColor(C.accent), modifier = Modifier.fillMaxWidth().semantics { contentDescription = ComputerPageWords.FIND })
        }
    }
