package app.caboose.ui

import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import android.content.Intent
import androidx.compose.foundation.*
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.caboose.data.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import java.io.File
import java.text.SimpleDateFormat
import java.util.*

private fun whenLabel(t: Long): String {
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
private fun ChatRow(c: Conversation, subtitle: String, onOpen: () -> Unit, onPin: () -> Unit, onDelete: () -> Unit) {
    val menu = remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).combinedClickable(onLongClickLabel = "Pin or delete", onLongClick = { menu.value = true }, onClick = onOpen).padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(c.title, style = T.bold, maxLines = 2, overflow = TextOverflow.Ellipsis, color = C.text)
            Text(listOf(whenLabel(c.updatedAt), subtitle).filter { it.isNotBlank() }.joinToString(" · "), style = T.small, maxLines = 1, overflow = TextOverflow.Ellipsis, color = C.text3)
        }
        MoreMenu(listOf(MsgAction(if (c.pinned) "Unpin chat" else "Pin chat", run = onPin), MsgAction("Delete chat", run = onDelete)), C.text3, "More for chat: ${c.title}", menu)
    }
    Rule()
}

@Composable
internal fun MemoryRow(m: Memory, onPin: () -> Unit, onForget: () -> Unit, onSave: (String) -> Unit) {
    var editing by remember(m.id) { mutableStateOf(false) }
    var t by remember(m.id, m.text) { mutableStateOf(m.text) }
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(topEnd = 14.dp, bottomEnd = 14.dp)).background(C.surface).drawBehind { drawRect(if (m.pinned) androidx.compose.ui.graphics.Color(0xFFE23A22) else androidx.compose.ui.graphics.Color(0xFF8B8B7F).copy(alpha = 0.4f), size = androidx.compose.ui.geometry.Size(4.dp.toPx(), size.height)) }.padding(start = 14.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (editing) {
                BasicTextField(t, { t = it }, textStyle = T.body.copy(color = C.text), cursorBrush = SolidColor(C.accent), modifier = Modifier.fillMaxWidth().border(2.dp, C.line, RoundedCornerShape(10.dp)).padding(10.dp).semantics { contentDescription = "Memory" })
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextAction("Save") { if (t.isNotBlank()) onSave(t.trim()); editing = false }
                    TextAction("Cancel", C.text2) { t = m.text; editing = false }
                }
            } else {
                Text(m.text, style = T.body, color = C.text, modifier = Modifier.clickable(onClickLabel = "Edit this memory") { editing = true })
                Text((if (m.source == "you") "you added" else "learned") + " ${SimpleDateFormat("d MMM", Locale.ENGLISH).format(Date(m.createdAt))}" + if (m.pinned) " · pinned" else "", style = T.mono.copy(fontSize = 11.5.sp), color = C.text3)
            }
        }
        IconBtn(Ic.Pin, if (m.pinned) "Unpin" else "Pin", if (m.pinned) C.accentText else C.text3, onPin)
        IconBtn(Ic.Close, "Forget this memory", C.text3, onForget)
    }
}

@Composable
private fun MediaRows(items: List<MediaItem>, onOpen: (MediaItem) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        val images = items.filter { it.isImage }
        images.chunked(3).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                row.forEach { m -> Box(Modifier.weight(1f).aspectRatio(1f).clip(RoundedCornerShape(10.dp))) { FileImage(m.path, Modifier.fillMaxSize(), 400, desc = m.caption.ifBlank { m.name }) { onOpen(m) } } }
                repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
        items.filter { !it.isImage }.forEach { m ->
            Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable { onOpen(m) }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(Modifier.weight(1f)) {
                    Text(m.name, style = T.bold, maxLines = 1, overflow = TextOverflow.Ellipsis, color = C.text)
                    Text(humanSize(m.size) + " · " + m.mime.substringAfter('/').ifBlank { "file" }, style = T.small, color = C.text3)
                }
                Text(whenLabel(m.createdAt), style = T.mono, color = C.text3)
            }
            Rule()
        }
    }
}

/** [history] is false when the sidebar already lists the chats. [onImage] shows a picked image beside the list instead of over it. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun LibraryScreen(chat: ChatVm, history: Boolean = true, onImage: ((MediaItem) -> Unit)? = null, onOpenChat: () -> Unit, onSettings: (String) -> Unit) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val dao = remember { AppDb.get(ctx).dao() }
    val documents = remember { AppDb.get(ctx).documents() }
    val scope = rememberCoroutineScope()
    val saved by dao.conversations().collectAsStateWithLifecycle(emptyList())
    var going by remember { mutableStateOf<Set<String>>(emptySet()) }
    val convs = remember(saved, going) { saved.filter { it.id !in going } }
    val mems by dao.memories().collectAsStateWithLifecycle(emptyList())
    val images by dao.images().collectAsStateWithLifecycle(emptyList())
    val files by dao.files().collectAsStateWithLifecycle(emptyList())
    val subs by remember { dao.facts().map { subtitles(it) }.flowOn(Dispatchers.Default) }.collectAsStateWithLifecycle(emptyMap())
    val s by Prefs.get(ctx).flow.collectAsStateWithLifecycle()
    val snack = remember { SnackbarHostState() }
    var picked by rememberSaveable { mutableStateOf("History") }
    val tabs = if (history) listOf("History", "Memory", "Files") else listOf("Memory", "Files")
    val tab = if (picked in tabs) picked else tabs.first()
    var q by rememberSaveable { mutableStateOf("") }
    var hits by remember { mutableStateOf<Set<String>>(emptySet()) }
    var addMem by remember { mutableStateOf(false) }
    var view by remember { mutableStateOf<String?>(null) }
    val media = remember(images, files) { mediaItems(images, files) { File(it).length() } }
    val searching = q.trim().length >= 2
    LaunchedEffect(q) { hits = if (searching) dao.searchConversationIds(likeEscape(q.trim())).toSet() else emptySet() }
    val found = remember(q, convs, hits, mems, media) { search(q, convs, hits, mems, media) }

    fun open(m: MediaItem) {
        if (m.isImage) { if (onImage != null) onImage(m) else view = m.path; return }
        runCatching {
            val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", File(m.path))
            ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_VIEW).setDataAndType(uri, m.mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), m.name))
        }
    }
    fun forget(m: Memory) = scope.launch {
        dao.deleteMemory(m.id)
        val r = snack.showSnackbar("Forgot: " + app.caboose.agent.shorten(m.text, 40), "Undo", duration = SnackbarDuration.Long)
        if (r == SnackbarResult.ActionPerformed) dao.insert(m)
    }
    // The row goes at once. The chat and its files go when the offer to undo ends, or when this screen does.
    fun remove(c: Conversation) = scope.launch {
        going = going + c.id
        snack.currentSnackbarData?.dismiss()
        var undo = false
        try { undo = snack.showSnackbar(DocWords.deleted(c.title, documents.count(c.id)), "Undo", duration = SnackbarDuration.Long) == SnackbarResult.ActionPerformed }
        finally { if (undo) going = going - c.id else chat.deleteChat(c.id) }
    }
    @Composable fun mem(m: Memory) = MemoryRow(m, { scope.launch { dao.update(m.copy(pinned = !m.pinned)) } }, { forget(m) }, { t -> scope.launch { dao.update(m.copy(text = t)) } })

    // What is found stays above the keyboard. On a phone on its side the title makes way for it.
    val squeezed = rememberWin().short && WindowInsets.isImeVisible
    Box(Modifier.fillMaxSize().background(C.bg).then(if (squeezed) Modifier.statusBarsPadding() else Modifier).imePadding()) {
    Column(Modifier.fillMaxSize()) {
        if (!squeezed) ScreenBar("Library") { IconBtn(Ic.Gear, "Settings") { onSettings("") } }
        Column(Modifier.padding(horizontal = 16.dp, vertical = if (squeezed) 4.dp else 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            SearchField(q, "Search chats, memory and files") { q = it }
            if (!searching && !squeezed) Segmented(tabs, tab) { picked = it }
        }
        if (searching) {
            if (found.isEmpty) Empty("Nothing matches", "Try other words.")
            else Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (found.chats.isNotEmpty()) {
                    Stencil("History · ${found.chats.size}")
                    found.chats.forEach { c -> ChatRow(c, subs[c.id].orEmpty(), { chat.open(c.id); onOpenChat() }, { scope.launch { dao.setPinned(c.id, !c.pinned) } }, { remove(c) }) }
                }
                if (found.memories.isNotEmpty()) { Stencil("Memory · ${found.memories.size}", modifier = Modifier.padding(top = 8.dp)); found.memories.forEach { mem(it) } }
                if (found.media.isNotEmpty()) { Stencil("Files · ${found.media.size}", modifier = Modifier.padding(top = 8.dp)); MediaRows(found.media, ::open) }
                Spacer(Modifier.height(16.dp))
            }
        } else when (tab) {
            "History" -> {
                if (convs.isEmpty()) Empty("No chats yet", "Start one from the Chat tab. It is stored on this phone.")
                else LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp)) {
                    var last = ""
                    convs.forEach { c ->
                        val g = historyGroup(c.updatedAt, c.pinned)
                        if (g != last) { last = g; item("h$g") { Stencil(g, modifier = Modifier.padding(top = 14.dp, bottom = 4.dp)) } }
                        item(c.id) { ChatRow(c, subs[c.id].orEmpty(), { chat.open(c.id); onOpenChat() }, { scope.launch { dao.setPinned(c.id, !c.pinned) } }, { remove(c) }) }
                    }
                }
            }
            "Memory" -> {
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Panel(Modifier.clickable { onSettings("Backup") }) {
                        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Image(androidx.compose.ui.graphics.vector.rememberVectorPainter(Ic.Lock), null, colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(C.text), modifier = Modifier.size(22.dp))
                            Column(Modifier.weight(1f)) {
                                Text("Stored on this phone", style = T.bold, color = C.text)
                                Text(if (s.lastBackup > 0) "Last backup ${whenLabel(s.lastBackup)}" + (if (BackupPlan.fails(s)) ". New ones do not work" else "") else if (BackupPlan.fails(s)) "Backups do not work" else "Not backed up yet", style = T.small, color = C.text2)
                            }
                            Text("Backup", style = T.bold.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.ExtraBold), color = C.accentText)
                        }
                    }
                    Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Stencil("What Caboose remembers · ${mems.size}", modifier = Modifier.weight(1f))
                        TextAction("Add") { addMem = true }
                    }
                    if (mems.isEmpty()) Empty("Nothing remembered", "Caboose saves lasting facts it learns, and tells you when it does. You can add your own.")
                    mems.forEach { m -> key(m.id) { mem(m) } }
                    Spacer(Modifier.height(16.dp))
                }
            }
            else -> {
                if (media.isEmpty()) Empty("No pictures or files yet", "Images you generate and files saved for you are kept here, on this phone.")
                else Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp)) { MediaRows(media, ::open) }
            }
        }
    }
    SnackbarHost(snack, Modifier.align(Alignment.BottomCenter).padding(16.dp))
    }
    if (addMem) {
        var t by remember { mutableStateOf("") }
        AlertDialog(onDismissRequest = { addMem = false }, containerColor = C.surface, title = { Text("Remember something", style = T.bold, color = C.text) },
            text = { BasicTextField(t, { t = it }, textStyle = T.body.copy(color = C.text), cursorBrush = SolidColor(C.accent), modifier = Modifier.fillMaxWidth().border(2.dp, C.line, RoundedCornerShape(12.dp)).padding(12.dp).heightIn(min = 80.dp).semantics { contentDescription = "What to remember" }) },
            confirmButton = { TextAction("Save") { if (t.isNotBlank()) scope.launch { dao.insert(Memory(text = t.trim(), source = "you", createdAt = System.currentTimeMillis())) }; addMem = false } },
            dismissButton = { TextAction("Cancel", C.text2) { addMem = false } })
    }
    view?.let { ImageViewer(Viewing(listOf(it))) { view = null } }
}

@Composable
fun Empty(title: String, body: String, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        ArchMark(48.dp)
        Display(title, 28, modifier = Modifier.padding(top = 6.dp))
        Text(body, style = T.small, color = C.text2, textAlign = TextAlign.Center)
    }
}
