package app.caboose.ui

import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.caboose.agent.Meaning
import app.caboose.data.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import app.caboose.share.ShareFiles
import app.caboose.surfaces.Links
import java.io.File
import java.text.SimpleDateFormat
import java.util.*

/** Chats near in meaning are looked for once the typing pauses, not for every letter. */
private const val TYPING_PAUSE_MS = 600L

internal fun whenLabel(t: Long): String {
    val now = Calendar.getInstance(); val c = Calendar.getInstance().apply { timeInMillis = t }
    return when {
        now.get(Calendar.DAY_OF_YEAR) == c.get(Calendar.DAY_OF_YEAR) && now.get(Calendar.YEAR) == c.get(Calendar.YEAR) -> SimpleDateFormat("HH:mm", Locale.ENGLISH).format(Date(t))
        now.timeInMillis - t < 6 * 86400_000L -> SimpleDateFormat("EEE", Locale.ENGLISH).format(Date(t))
        else -> SimpleDateFormat("d MMM", Locale.ENGLISH).format(Date(t))
    }
}

/** The title has the whole width. The rest is one menu, which a long press on the row opens as well. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ChatRow(c: Conversation, subtitle: String, onOpen: () -> Unit, onPin: () -> Unit, /** Null when no folder can be made. */ onTrack: (() -> Unit)?, onDelete: () -> Unit) {
    val menu = remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).combinedClickable(onLongClickLabel = "More for this chat", onLongClick = { menu.value = true }, onClick = onOpen).padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            // Nothing cut: the bar of the chat may show only the start of it.
            Text(c.title, style = T.bold, color = C.text)
            Text(listOf(whenLabel(c.updatedAt), subtitle).filter { it.isNotBlank() }.joinToString(" · "), style = T.small, maxLines = upTo(1), overflow = TextOverflow.Ellipsis, color = C.text3)
        }
        MoreMenu(listOfNotNull(MsgAction(if (c.pinned) "Unpin chat" else "Pin chat", run = onPin), onTrack?.let { MsgAction("Keep track of this", note = "A folder for what this chat is about", run = it) }, MsgAction("Delete chat", run = onDelete)), C.text3, "More for chat: ${c.title}", menu)
    }
    Rule()
}

@Composable
internal fun MemoryRow(m: Memory, onPin: () -> Unit, onForget: () -> Unit, onSave: (String) -> Unit) {
    var editing by remember(m.id) { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(topEnd = 14.dp, bottomEnd = 14.dp)).background(C.surface).drawBehind { drawRect(if (m.pinned) androidx.compose.ui.graphics.Color(0xFFE23A22) else androidx.compose.ui.graphics.Color(0xFF8B8B7F).copy(alpha = 0.4f), size = androidx.compose.ui.geometry.Size(4.dp.toPx(), size.height)) }.padding(start = 14.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        // One group, or a screen reader says the date after the buttons.
        Column(Modifier.weight(1f).semantics { isTraversalGroup = true }.padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(m.text, style = T.body, color = C.text, modifier = Modifier.clickable(onClickLabel = "Edit this memory") { editing = true })
            Text((if (m.source == "you") "you added" else "learned") + " ${SimpleDateFormat("d MMM", Locale.ENGLISH).format(Date(m.createdAt))}" + if (m.pinned) " · pinned" else "", style = T.mono.copy(fontSize = 12.sp), color = C.text3)
        }
        val which = app.caboose.agent.shorten(m.text, 40)
        IconBtn(Ic.Pin, "${if (m.pinned) "Unpin" else "Pin"} memory: $which", if (m.pinned) C.accentText else C.text3, onPin)
        IconBtn(Ic.Close, "Forget memory: $which", C.text3, onForget)
    }
    if (editing) WriteDialog("Edit memory", "What to remember", m.text, onClose = { editing = false }) { if (it.isNotBlank()) onSave(it.trim()); editing = false }
}

/** What is open beside the list, with what can be done with it. */
class LibraryOpen internal constructor(internal val entry: LibraryEntry, internal val act: LibraryActions, val close: () -> Unit, /** Every picture, for the view over the whole screen. */ internal val pictures: List<LibraryEntry> = emptyList())

/** [history] is false when the sidebar already lists the chats. [beside] is what shows beside the list on a wide screen, null where a file opens over it. [onDocument] opens a document with its chat. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun LibraryScreen(chat: ChatVm, history: Boolean = true, beside: MutableState<LibraryOpen?>? = null, onDocument: (DocItem) -> Unit, onOpenChat: () -> Unit, onSettings: (String) -> Unit) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val dao = remember { AppDb.get(ctx).dao() }
    val documents = remember { AppDb.get(ctx).documents() }
    val scope = rememberCoroutineScope()
    val saved by dao.conversations().collectAsStateWithLifecycle(emptyList())
    val folders by remember { app.caboose.folders.FolderDesk.dao(ctx).shelf() }.collectAsStateWithLifecycle(emptyList())
    var going by remember { mutableStateOf<Set<String>>(emptySet()) }
    val convs = remember(saved, going) { saved.filter { it.id !in going } }
    val paid by remember { AppDb.get(ctx).bills().all() }.collectAsStateWithLifecycle(emptyList())
    val payees = remember(paid) { app.caboose.bills.BillMemory.payees(paid) }
    val mems by dao.memories().collectAsStateWithLifecycle(emptyList())
    val withFiles by remember { dao.withFiles() }.collectAsStateWithLifecycle(null)
    val files by dao.files().collectAsStateWithLifecycle(emptyList())
    val allPapers by remember { documents.items() }.collectAsStateWithLifecycle(null)
    /** Keys of entries whose deletion can still be undone. */
    var leaving by remember { mutableStateOf<Set<String>>(emptySet()) }
    var paperHits by remember { mutableStateOf<List<DocHit>>(emptyList()) }
    val subs by remember { dao.facts().map { subtitles(it) }.flowOn(Dispatchers.Default) }.collectAsStateWithLifecycle(emptyMap())
    val s by Prefs.get(ctx).flow.collectAsStateWithLifecycle()
    val snack = remember { SnackbarHostState() }
    var picked by rememberSaveable { mutableStateOf("History") }
    val tabs = if (history) listOf("History", "Memory", "Files") else listOf("Memory", "Files")
    val tab = if (picked in tabs) picked else tabs.first()
    var q by rememberSaveable { mutableStateOf("") }
    val find = remember { FocusRequester() }
    var hits by remember { mutableStateOf<Set<String>>(emptySet()) }
    var addMem by remember { mutableStateOf(false) }
    var view by rememberSaveable { mutableStateOf<String?>(null) }
    var chosen by rememberSaveable { mutableStateOf<List<String>?>(null) }
    LaunchedEffect(Unit) { Links.wanted.collect { if (it == app.caboose.surfaces.Place.Search) { q = ""; view = null; chosen = null; find.focusSoon(); Links.wanted.value = null } } }
    var asked by remember { mutableStateOf<Pair<List<LibraryEntry>, List<String>>?>(null) }
    var filing by remember { mutableStateOf<LibraryEntry?>(null) }
    val titles = remember(convs) { convs.associate { it.id to it.title } }
    var stored by remember { mutableStateOf<List<MediaItem>?>(null) }
    LaunchedEffect(withFiles, files) { val l = withFiles ?: return@LaunchedEffect; stored = withContext(Dispatchers.IO) { mediaItems(l, files, File(ctx.filesDir, "media").path) { File(it).length() }.filter { it.size > 0 } } }
    val entries = remember(allPapers, stored, leaving, titles) {
        (allPapers.orEmpty().map { LibraryEntry(it, null, it.title) }.filter { it.doc!!.chat in titles } + stored.orEmpty().filter { it.chat.isEmpty() || it.chat in titles }.map { LibraryEntry(null, it, titles[it.chat].orEmpty()) }).filter { it.key !in leaving }
    }
    // Newest first, as the grid shows them.
    val pictures = remember(entries) { entries.filter { it.picture }.sortedByDescending { it.at } }
    val papers = remember(entries) { entries.mapNotNull { it.doc } }; val media = remember(entries) { entries.mapNotNull { it.media } }
    val searching = q.trim().length >= 2
    LaunchedEffect(q) { hits = if (searching) dao.searchConversationIds(likeEscape(q.trim())).toSet() else emptySet() }
    LaunchedEffect(q, allPapers) { paperHits = if (searching) documents.find(q.trim(), allPapers.orEmpty()) else emptyList() }
    var near by remember { mutableStateOf<Meaning.Near?>(null) }
    // One request when the typing stops, not one for each letter.
    LaunchedEffect(q) { near = null; if (searching) { delay(TYPING_PAUSE_MS); near = Meaning.near(AppDb.get(ctx).meanings(), Prefs.get(ctx).value, q.trim()) } }
    val foundPapers = remember(q, papers, paperHits) { searchDocuments(q, papers, paperHits) }
    val found = remember(q, convs, hits, mems, media) { search(q, convs, hits, mems, media) }
    val foundFolders = remember(q, folders, searching) { if (searching) folders.filter { it.shown.contains(q.trim(), true) || it.name.contains(q.trim(), true) } else emptyList() }

    val alikeChats = remember(near, convs, found) { val by = convs.associateBy { it.id }; similar(near?.chats.orEmpty(), by.keys, found.chats.map { it.id }).map(by::getValue) }
    val alikeEntries = remember(near, entries, found, foundPapers) { val by = entries.associateBy { it.key }; similar(near?.entries.orEmpty(), by.keys, found.media.map { it.key } + foundPapers.map { Subject.document(it.first.id).key }).map(by::getValue) }
    val alikeMems = remember(near, mems, found) { val by = mems.associateBy { Subject.memory(it.id).key }; similar(near?.memories.orEmpty(), by.keys, found.memories.map { Subject.memory(it.id).key }).map(by::getValue) }

    fun forget(m: Memory) = scope.launch {
        dao.deleteMemory(m.id)
        if (snack.offerUndo(ctx, "Forgot: " + app.caboose.agent.shorten(m.text, 40))) dao.insert(m)
    }
    // The row goes at once. The chat and its files go when the offer to undo ends, or when this screen does.
    fun remove(c: Conversation) = scope.launch {
        going = going + c.id
        var undo = false
        try { undo = snack.offerUndo(ctx, DocWords.deleted(c.title, documents.count(c.id))) }
        finally { if (undo) going = going - c.id else chat.deleteChat(c.id) }
    }
    fun go(p: Place) { chosen = null; view = null; beside?.value = null; chat.openAt(p); onOpenChat() }
    fun remove(l: List<LibraryEntry>) = scope.launch {
        val keys = l.map { it.key }.toSet()
        leaving = leaving + keys; chosen = null
        if (view in keys) view = null
        if (beside?.value?.entry?.key in keys) beside?.value = null
        var undo = false
        try { undo = snack.offerUndo(ctx, LibraryWords.deleted(l)) }
        finally { if (undo) leaving = leaving - keys else app.caboose.agent.ContextEngine.scope.launch { deleteEntries(ctx, l) } }
    }
    val act = LibraryActions(
        open = { e ->
            if (e.doc != null) onDocument(e.doc)
            else if (e.key.startsWith("f") && !e.picture) uriOf(ctx, e.media!!.path)?.let { uri -> ShareFiles.start(ctx, Intent(Intent.ACTION_VIEW).setDataAndType(uri, e.media.mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), true) }
            else view = e.key
        },
        chat = ::go,
        share = { l -> scope.launch {
            val i = withContext(Dispatchers.IO) { shareEntries(ctx, l) }
            if (i == null || !ShareFiles.start(ctx, i, true)) snack.showSnackbar("Could not share it.") else chosen = null
        } },
        delete = { l -> scope.launch {
            val shown = l.filter { it.picture }.flatMap { documents.showing(it.media!!.path.substringAfterLast('/')) }.distinct().filter { n -> l.none { it.doc?.name == n } }
            if (shown.isEmpty()) remove(l) else asked = l to shown
        } },
        choose = { e -> chosen = chosen.orEmpty().let { if (e.key in it) it - e.key else it + e.key } },
        folder = { filing = it })
    val current by rememberUpdatedState(entries.firstOrNull { it.key == view })
    if (beside != null) LaunchedEffect(view, entries) { if (view != null) beside.value = current?.let { LibraryOpen(it, act, { view = null; beside.value = null }, pictures) } }
    BackHandler(chosen != null) { chosen = null }
    val tracks = remember { chat.tracks() }
    @Composable fun row(c: Conversation) = ChatRow(c, subs[c.id].orEmpty(), { chat.open(c.id); onOpenChat() }, { scope.launch { dao.setPinned(c.id, !c.pinned) } }, if (tracks) ({ chat.open(c.id); onOpenChat(); chat.keepTrack() }) else null, { remove(c) })
    @Composable fun mem(m: Memory) = MemoryRow(m, { scope.launch { dao.update(m.copy(pinned = !m.pinned)) } }, { forget(m) }, { t -> scope.launch { dao.update(m.copy(text = t)) } })

    // What is found stays above the keyboard. On a phone on its side the title makes way for it.
    val squeezed = rememberWin().short && WindowInsets.isImeVisible
    val choosing = chosen?.toSet()
    Box(Modifier.fillMaxSize().background(C.bg).then(if (squeezed) Modifier.statusBarsPadding() else Modifier).imePadding()) {
    Column(Modifier.fillMaxSize()) {
        if (!squeezed && choosing == null) ScreenBar("Library") { IconBtn(Ic.Gear, "Settings") { onSettings("") } }
        if (choosing != null) Box(Modifier.statusBarsPadding()) { ChoosingBar(entries, choosing, act, { chosen = entries.map { it.key } }) { chosen = null } }
        else Column(Modifier.padding(horizontal = 16.dp, vertical = if (squeezed) 4.dp else 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            SearchField(q, "Search Library", Modifier.focusRequester(find)) { q = it }
            if (!searching && !squeezed) Segmented(tabs, tab) { picked = it }
        }
        if (searching) {
            val none = found.isEmpty && foundPapers.isEmpty() && foundFolders.isEmpty(); val alike = alikeChats.isNotEmpty() || alikeEntries.isNotEmpty() || alikeMems.isNotEmpty()
            if (none && !alike) Empty("Nothing matches", "Try other words.")
            else Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (foundPapers.isNotEmpty()) { Section("Documents · ${foundPapers.size}"); foundPapers.forEach { (d, near) -> key("p${d.id}") { LibraryRow(LibraryEntry(d, null, d.title), near, null, act) } } }
                if (foundFolders.isNotEmpty()) { Section("Folders · ${foundFolders.size}", modifier = if (foundPapers.isEmpty()) Modifier else Modifier.padding(top = 8.dp)); foundFolders.forEach { f -> key("folder${f.id}") { FolderSearchRow(f) } } }
                if (found.chats.isNotEmpty()) {
                    Section("History · ${found.chats.size}", modifier = if (foundPapers.isEmpty()) Modifier else Modifier.padding(top = 8.dp))
                    found.chats.forEach { row(it) }
                }
                if (found.memories.isNotEmpty()) { Section("Memory · ${found.memories.size}", modifier = Modifier.padding(top = 8.dp)); found.memories.forEach { mem(it) } }
                if (found.media.isNotEmpty()) { Section("Files · ${found.media.size}", modifier = Modifier.padding(top = 8.dp));
                    val l = found.media.map { LibraryEntry(null, it, titles[it.chat].orEmpty()) }; val (pictures, rest) = l.partition { it.picture }
                    pictures.chunked(tiles()).forEach { LibraryTiles(it, null, act) }; rest.forEach { key(it.key) { LibraryRow(it, chosen = null, act = act) } } }
                if (alike) {
                    Section("Similar", modifier = if (none) Modifier else Modifier.padding(top = 8.dp))
                    if (none) Text("Nothing has these words. This comes closest.", style = T.body, color = C.text2)
                    alikeEntries.forEach { key(it.key) { LibraryRow(it, chosen = null, act = act) } }
                    alikeChats.forEach { key(it.id) { row(it) } }
                    alikeMems.forEach { key(it.id) { mem(it) } }
                }
                Spacer(Modifier.height(16.dp))
            }
        } else when (if (choosing != null) "Files" else tab) {
            "History" -> {
                if (convs.isEmpty()) { FolderShelf(Modifier.padding(horizontal = 16.dp), snack); Empty("No chats yet", "Start one from the Chat tab. It is stored on this phone.") }
                else LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(start = 16.dp, top = 4.dp, end = 16.dp, bottom = 24.dp)) {
                    item("folders") { FolderShelf(Modifier.padding(bottom = 8.dp), snack) }
                    var last = ""
                    convs.forEach { c ->
                        val g = historyGroup(c.updatedAt, c.pinned)
                        if (g != last) { last = g; item("h$g") { Section(g, modifier = Modifier.padding(top = 14.dp, bottom = 4.dp)) } }
                        item(c.id) { row(c) }
                    }
                }
            }
            "Memory" -> {
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (!history) FolderShelf(snack = snack)
                    Panel(Modifier.clickable { onSettings("Backup") }) {
                        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Image(androidx.compose.ui.graphics.vector.rememberVectorPainter(Ic.Lock), null, colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(C.text), modifier = Modifier.size(22.dp))
                            Column(Modifier.weight(1f)) {
                                Text("Stored on this phone", style = T.bold, color = C.text)
                                Text(if (s.lastBackup > 0) "Last backup ${whenLabel(s.lastBackup)}" + (if (BackupPlan.fails(s)) ". New ones do not work" else "") else if (BackupPlan.fails(s)) "Backups do not work" else "Not backed up yet", style = T.small, color = C.text2)
                                if (bigText()) Text("Backup", style = T.bold.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.ExtraBold), color = C.accentText)
                            }
                            if (!bigText()) Text("Backup", style = T.bold.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.ExtraBold), color = C.accentText)
                        }
                    }
                    Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Section("What Caboose remembers · ${mems.size}", modifier = Modifier.weight(1f))
                        TextAction("Add") { addMem = true }
                    }
                    if (mems.isEmpty()) Empty("Nothing remembered", "Caboose saves lasting facts it learns, and tells you when it does. You can add your own.")
                    mems.forEach { m -> key(m.id) { mem(m) } }
                    if (payees.isNotEmpty()) {
                        Section("Payees · ${payees.size}", modifier = Modifier.padding(top = 12.dp))
                        Text("From bills you handed to your bank app or marked as paid. They warn you when an account changes. They stay on this phone and in a locked backup, and no server gets them.", style = T.small, color = C.text2)
                        payees.forEach { p -> key(p.name, p.account) { PayeeRow(p) { scope.launch { AppDb.get(ctx).bills().forget(p.name, p.account) } } } }
                    }
                    Spacer(Modifier.height(16.dp))
                }
            }
            else -> {
                // Nothing is said, and no place in the list is lost, before both have been read.
                if (allPapers == null || stored == null) Spacer(Modifier.weight(1f))
                else if (entries.isEmpty()) Empty("No documents or files yet", "Documents, pictures and files from your chats are kept here, on this phone.")
                else LibraryFiles(entries, choosing, act, Modifier.weight(1f)) { chosen = emptyList() }
            }
        }
    }
    PassingMessage(snack, Modifier.align(Alignment.BottomCenter).padding(16.dp))
    }
    if (addMem) WriteDialog("Remember something", "What to remember", onClose = { addMem = false }) { t ->
        if (t.isNotBlank()) scope.launch { dao.insert(Memory(text = t.trim(), source = "you", createdAt = System.currentTimeMillis())) }
        addMem = false
    }
    asked?.let { (l, shown) ->
        AlertDialog(onDismissRequest = { asked = null }, containerColor = C.surface, title = { Text("Delete it?", style = T.bold, color = C.text) },
            text = { Text(LibraryWords.shown(l.count { it.picture }, shown), style = T.body, color = C.text) },
            confirmButton = { TextAction("Delete") { asked = null; remove(l) } }, dismissButton = { TextAction("Keep", C.text2) { asked = null } })
    }
    filing?.let { e -> AddToFolderSheet(scope, { folderThing(ctx, e) }, { snack.showSnackbar(it) }) { filing = null } }
    if (beside == null) current?.let { e -> LibraryViewer(e, act, pictures) { view = null } }
}

@Composable
fun Empty(title: String, body: String, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        ArchMark(48.dp)
        Display(title, 28, modifier = Modifier.padding(top = 6.dp), align = TextAlign.Center)
        Text(body, style = T.small, color = C.text2, textAlign = TextAlign.Center)
    }
}
