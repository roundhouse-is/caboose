package app.caboose.ui

import android.content.ClipData
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.caboose.data.AppDb
import app.caboose.data.ChatFiles
import app.caboose.data.DocItem
import app.caboose.data.MediaItem
import app.caboose.data.Message
import app.caboose.data.byMonth
import app.caboose.data.humanSize
import app.caboose.data.libraryFrom
import app.caboose.docs.DocScan
import app.caboose.docs.DocText
import app.caboose.folders.FolderFile
import app.caboose.folders.FolderThing
import app.caboose.folders.PrivatePapers
import app.caboose.documents.DocCard
import app.caboose.documents.DocExport
import app.caboose.documents.DocForm
import app.caboose.documents.DocKind
import app.caboose.documents.Reports
import app.caboose.share.DocFiles
import app.caboose.share.ShareFiles
import kotlinx.coroutines.launch
import java.io.File

/** A place in a chat: a message, or the card of a document. */
data class Place(val chat: String, val message: Long = 0, val doc: Long = 0, /** When the document was written, for a report that has no card. */ val at: Long = 0) {
    /** Null while [messages] are not those of the chat, or when the message is gone. */
    fun index(messages: List<Message>): Int? = if (messages.firstOrNull()?.conversationId != chat) null else
        (if (doc == 0L) messages.indexOfFirst { it.id == message } else messages.indexOfLast { DocCard.of(it)?.doc == doc }.let { i -> if (i >= 0) i else messages.indexOfFirst { Reports.isReport(it) && it.createdAt == at } }).takeIf { it >= 0 }
}

/** One entry under Files: a document, or a picture, a clip or a file out of a chat. [title] is the name of its chat, empty when it has none. */
internal class LibraryEntry(val doc: DocItem?, val media: MediaItem?, val title: String) {
    val key = doc?.let { "p${it.id}" } ?: media!!.key
    val at = doc?.updatedAt ?: media!!.createdAt
    val name = doc?.name ?: media!!.label
    val chat = doc?.chat ?: media!!.chat
    val picture get() = media?.isImage == true
    val place = if (title.isEmpty()) null else doc?.let { Place(it.chat, doc = it.id, at = it.createdAt) } ?: media?.takeIf { it.message > 0 }?.let { Place(it.chat, it.message) }
    val from get() = libraryFrom(title.ifEmpty { media?.from.orEmpty() }, name, doc?.about.orEmpty(), dateLabel(at))
    /** What the word of the person hangs on. Null for what has none: a document or a picture that Caboose made, a clip and a pass. */
    val paper: File? get() = media?.takeIf { !it.isClip && it.mime != FolderFile.PASS && (!it.isImage || it.caption.isBlank()) }?.let { File(it.path).let { f -> if (it.isText) PrivatePapers.kept(f) else f } }
    fun asks(ctx: Context) = paper?.let { PrivatePapers.asks(ctx, it) } == true
    val icon: ImageVector get() = if (media?.isClip == true) Ic.Wave else Ic.Doc
    /** It can go into a folder: a document, a picture, or a file whose words or pages the app keeps. A clip cannot. */
    val folders get() = doc != null || media!!.isImage || media.isText || media.mime in setOf(FolderFile.PDF, FolderFile.PASS)
    /** What the lines for deleting call it. */
    val what get() = if (picture && media!!.caption.isBlank()) "photo" else name
}

internal object LibraryWords {
    fun chosen(n: Int) = if (n == 0) "Choose" else "$n chosen"
    fun deleted(l: List<LibraryEntry>) = if (l.size == 1) DocWords.deleted(l[0].what) else "Deleted: ${l.size} files"
    /** What to say before a picture goes that [documents] show. */
    fun shown(pictures: Int, documents: List<String>) = (if (pictures == 1) "This picture is shown in " else "Some of these pictures are shown in ") +
        (if (documents.size == 1) "the document \u201c${documents[0]}\u201d" else "${documents.size} documents") + (if (pictures == 1) ". It" else ". They") + " will be missing there."
}

/** What a person can do with an entry. The same in the list, in the menu of an entry and where it is open. */
internal class LibraryActions(val open: (LibraryEntry) -> Unit, val chat: (Place) -> Unit, val share: (List<LibraryEntry>) -> Unit, val delete: (List<LibraryEntry>) -> Unit,
    /** Starts to choose with this entry, or adds it and takes it away again. */ val choose: (LibraryEntry) -> Unit,
    /** Asks which folder it goes into. */ val folder: (LibraryEntry) -> Unit = {},
    /** The entry that makes it private or takes it back. */ val privacy: (LibraryEntry) -> MsgAction? = { null })

private const val FEW = 5

/** Documents first, then pictures and files. Each newest first, and by month when there are many. [chosen] is null while nothing is chosen. */
@Composable
internal fun LibraryFiles(all: List<LibraryEntry>, chosen: Set<String>?, act: LibraryActions, modifier: Modifier, top: (@Composable () -> Unit)? = null, onSelect: () -> Unit) {
    val (papers, files) = remember(all) { all.partition { it.doc != null } }
    // A long list of documents would hide that there are pictures below it.
    var whole by rememberSaveable { mutableStateOf(false) }
    val few = !whole && chosen == null && files.isNotEmpty() && papers.size > FEW + 1
    val cols = tiles()
    LazyColumn(modifier, contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp)) {
        top?.let { item("top") { it() } }
        section("Documents", papers, chosen, act, onSelect, cols, if (few) FEW else papers.size)
        if (few) item("all") { Box(Modifier.offset(x = (-8).dp)) { TextAction("Show all ${papers.size} documents", C.text) { whole = true } } }
        section("Pictures and files", files, chosen, act, onSelect, cols, first = papers.isEmpty())
    }
}

private fun LazyListScope.section(title: String, l: List<LibraryEntry>, chosen: Set<String>?, act: LibraryActions, onSelect: (() -> Unit)?, cols: Int, most: Int = l.size, first: Boolean = true) {
    if (l.isEmpty()) return
    item("h$title") {
        // The heading belongs to the rows under it, so the room is above it. Select is 48 dp high and sets the least.
        HeadingAction(Modifier.fillMaxWidth().padding(top = if (first) 0.dp else 32.dp), heading = { Section("$title \u00b7 ${l.size}") },
            action = if (chosen == null && onSelect != null) ({ TextAction("Select", onClick = onSelect) }) else null)
    }
    byMonth(if (most < l.size) l.sortedByDescending { it.at }.take(most) else l) { it.at }.forEach { (month, some) ->
        if (month.isNotEmpty()) item("h$title$month") { Text(month, style = T.bold, color = C.text, modifier = Modifier.padding(top = 10.dp, bottom = 8.dp).semantics { heading() }) }
        val (pictures, rest) = some.partition { it.picture }
        items(pictures.chunked(cols), key = { r -> "r" + r.first().key }) { r -> LibraryTiles(r, chosen, act) }
        items(rest, key = { it.key }) { e -> LibraryRow(e, chosen = chosen?.let { e.key in it }, act = act) }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun LibraryTiles(row: List<LibraryEntry>, chosen: Set<String>?, act: LibraryActions) = Row(Modifier.padding(bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
    row.forEach { e ->
        val on = chosen?.let { e.key in it }
        Box(Modifier.weight(1f).aspectRatio(1f).clip(RoundedCornerShape(10.dp)).background(C.surface2)
            .combinedClickable(onClickLabel = if (on == null) "open" else "choose", onLongClickLabel = "choose several", onLongClick = { act.choose(e) }) { if (on == null) act.open(e) else act.choose(e) }
            .semantics(mergeDescendants = true) { if (on != null) selected = on else customActions = listOfNotNull(e.place?.let { p -> CustomAccessibilityAction("Open chat") { act.chat(p); true } }, CustomAccessibilityAction("Add to a folder") { act.folder(e); true }, act.privacy(e)?.let { a -> CustomAccessibilityAction(a.label) { a.run(); true } }, CustomAccessibilityAction("Delete") { act.delete(listOf(e)); true }) }) {
            FileImage(e.media!!.path, Modifier.fillMaxSize(), 400, desc = "${e.name}. ${e.from}", fill = true)
            if (on == true) Box(Modifier.fillMaxSize().border(4.dp, C.text, RoundedCornerShape(10.dp)))
            if (on != null) Mark(on, Modifier.align(Alignment.TopEnd).padding(6.dp), 28.dp)
        }
    }
    repeat(tiles() - row.size) { Spacer(Modifier.weight(1f)) }
}

/** How many pictures stand in a row: 3, or 2 at the largest text sizes, as on the iPhone. */
@Composable
internal fun tiles() = Adaptive.tiles(androidx.compose.ui.platform.LocalConfiguration.current.fontScale)

/** The circle of a chosen entry. Filled and with a tick when it is, so it does not need its colour. */
@Composable
private fun Mark(on: Boolean, modifier: Modifier = Modifier, size: androidx.compose.ui.unit.Dp = iconSize(28)) = Box(modifier.size(size).clip(CircleShape).background(if (on) C.text else C.bg).border(2.dp, if (on) C.bg else C.text, CircleShape), contentAlignment = Alignment.Center) {
    if (on) Image(rememberVectorPainter(Ic.Check), null, colorFilter = ColorFilter.tint(C.bg), modifier = Modifier.size(size * 0.64f))
}

/** [near] are the words around what was looked for, and stand in the place of its line. No word is cut, at any text size. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun LibraryRow(e: LibraryEntry, near: String = "", chosen: Boolean?, act: LibraryActions) {
    val menu = remember { mutableStateOf(false) }
    val private = e.asks(androidx.compose.ui.platform.LocalContext.current); val shut = AppLockUi.hides(private)
    // While the lock is shut nothing of what is in it, also not the words around what was looked for.
    val about = if (shut) PrivateWords.PRIVATE else near.ifBlank { e.doc?.about ?: e.media?.let { m -> if (m.isClip) "Clip" else if (m.isText) "File you attached" else humanSize(m.size) }.orEmpty() }.let { if (private) PrivateWords.line(it) else it }
    Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).combinedClickable(onClickLabel = if (chosen == null) "open" else "choose", onLongClickLabel = "choose several", onLongClick = { act.choose(e) }) { if (chosen == null) act.open(e) else act.choose(e) }
        .then(if (chosen == null) Modifier else Modifier.semantics(mergeDescendants = true) { selected = chosen }).padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        if (chosen != null) {
            Mark(chosen)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(e.name, style = T.bold, color = C.text)
                if (about.isNotBlank()) Text(about, style = T.small, color = C.text2)
                Text(e.from, style = T.small, color = C.text2)
            }
        } else {
            IconListRow(if (shut) Ic.Lock else e.icon, Modifier.fillMaxWidth(), tint = C.text, contentModifier = if (shut) Modifier.semantics(mergeDescendants = true) { contentDescription = PrivateWords.locked(e.name) + " " + e.from } else Modifier, trailing = {
                MoreMenu(listOfNotNull(e.place?.let { p -> MsgAction("Open chat") { act.chat(p) } }, if (e.folders) MsgAction("Add to a folder", note = "A copy goes into it") { act.folder(e) } else null, act.privacy(e), MsgAction("Share") { act.share(listOf(e)) }, MsgAction("Delete") { act.delete(listOf(e)) }), C.text2, "More for ${e.name}", menu)
            }) {
                Text(e.name, style = T.bold, color = C.text)
                if (about.isNotBlank()) Text(about, style = T.small, color = C.text2)
                Text(e.from, style = T.small, color = C.text2)
            }
        }
    }
    Rule()
}

/** Stands in the place of search and tabs while files are chosen. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ChoosingBar(all: List<LibraryEntry>, chosen: Set<String>, act: LibraryActions, onAll: () -> Unit, onClose: () -> Unit) {
    val some = all.filter { it.key in chosen }
    Column(Modifier.fillMaxWidth().background(C.bg)) {
        Row(Modifier.padding(start = 4.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconBtn(Ic.Close, "Stop choosing", onClick = onClose)
            Text(LibraryWords.chosen(some.size), style = T.bold, color = C.text, modifier = Modifier.weight(1f).semantics { liveRegion = androidx.compose.ui.semantics.LiveRegionMode.Polite })
            if (some.size < all.size) TextAction("Select all", onClick = onAll)
        }
        if (some.isNotEmpty()) FlowRow(Modifier.padding(horizontal = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            some.singleOrNull()?.place?.let { p -> TextAction("Open chat", C.text) { act.chat(p) } }
            TextAction("Share", C.text) { act.share(some) }
            TextAction("Delete") { act.delete(some) }
        }
        Rule()
    }
}

/** The thing itself, as large as there is room. */
@Composable
internal fun LibraryBody(e: LibraryEntry, modifier: Modifier) {
    val m = e.media ?: return
    when {
        m.isImage -> BoxWithConstraints(modifier, contentAlignment = Alignment.Center) { FileImage(m.path, Modifier.fillMaxWidth(), 1600, desc = e.name, maxHeight = maxHeight, ground = Color.Transparent) }
        m.isClip -> Column(modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            AudioPlayer(m.path, e.name, null)
            androidx.compose.foundation.text.selection.SelectionContainer(Modifier.weight(1f)) { LazyColumn { item { Text(m.caption, style = T.body, color = C.text) } } }
        }
        else -> FileWords(m.path, modifier)
    }
}

/** The kept words of an attached file, page by page. */
@Composable
internal fun FileWords(path: String, modifier: Modifier) {
    var read by remember(path) { mutableStateOf<DocText?>(null) }
    var gone by remember(path) { mutableStateOf(false) }
    if (AppLockUi.hides(asks(PrivatePapers.kept(File(path))))) return LockTile("", modifier, says = "The words of this file")
    val tick by app.caboose.scan.LibraryRead.changed.collectAsState()
    LaunchedEffect(path, tick) { read = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { runCatching { DocText.decode(File(path).readText()) }.getOrNull() }; gone = read == null }
    val text = read
    // The list comes with its words, so that it goes on where it was after an unlock.
    if (text == null && !gone) Spacer(modifier) else LazyColumn(modifier, contentPadding = PaddingValues(16.dp)) {
        if (gone) item { Text("The words of this file are no longer on this phone.", style = T.body, color = C.text2) }
        text?.by?.let { app.caboose.scan.Reader.line(it) }?.let { line -> item { Text(line, style = T.small, color = C.text2, modifier = Modifier.padding(bottom = 4.dp)) } }
        text?.pages?.forEachIndexed { i, p -> item {
            if (text.unit == DocText.PAGE) Stencil("Page ${i + 1}", modifier = Modifier.padding(top = 12.dp, bottom = 6.dp))
            androidx.compose.foundation.text.selection.SelectionContainer { Text(app.caboose.docs.ChatMail.shown(text, i).ifBlank { if (i + 1 in text.unread) "This page is a picture. It is read when an answer needs it." else "No words on this page" }, style = T.body, color = C.text, modifier = Modifier.padding(bottom = 8.dp)) }
        } }
    }
}

/** Where it comes from and what can be done with it, under the thing that is open. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun LibraryFoot(e: LibraryEntry, act: LibraryActions, ink: Color, more: @Composable () -> Unit = {}) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val m = e.media ?: return
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var filing by remember(e.key) { mutableStateOf(false) }; var said by remember(e.key) { mutableStateOf("") }
    val tick by app.caboose.scan.LibraryRead.changed.collectAsState()
    val again = m.isText && remember(m.path, tick) { app.caboose.scan.LibraryRead.able(m.path) }
    var rereading by remember(e.key) { mutableStateOf(false) }
    // Words and other ways out of a private one only while the lock is open. It is seen here when a pane shows it beside the list.
    val shut = AppLockUi.hides(e.asks(ctx))
    val read = if (m.isImage && !shut) remember(m.path, tick) { app.caboose.scan.LibraryRead.of(m.path) } else null
    Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp)) {
        if (said.isNotEmpty()) Text(said, style = T.small, color = ink, modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp).then(Told))
        read?.let { r -> app.caboose.scan.Reader.line(r.by)?.let { Text(it, style = T.small, color = ink, modifier = Modifier.padding(horizontal = 8.dp)) }
            Box(Modifier.heightIn(max = 110.dp).verticalScroll(androidx.compose.foundation.rememberScrollState()).padding(horizontal = 8.dp)) { Text(r.pages.joinToString("\n\n"), style = T.small, color = ink) } }
        if (m.isImage && m.caption.isNotBlank()) Box(Modifier.heightIn(max = 110.dp).verticalScroll(androidx.compose.foundation.rememberScrollState()).padding(horizontal = 8.dp)) { Text(m.caption, style = T.small, color = ink) }
        Text(e.from, style = T.small, color = ink, modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            e.place?.let { p -> TextAction("Open chat", ink) { act.chat(p) } }
            more()
            if (m.isImage && m.caption.isBlank()) TextAction(if (rereading) "Reading" else if (read == null) "Read it" else "Read it again", ink) { if (!rereading) scope.launch { rereading = true; try { said = app.caboose.scan.LibraryRead.picture(ctx, m.path, app.caboose.data.Prefs.get(ctx).value).orEmpty() } finally { rereading = false } } }
            if (again) TextAction(if (rereading) "Reading again" else "Read it again", ink) { if (!rereading) scope.launch { rereading = true; try { said = app.caboose.scan.LibraryRead.again(ctx, m.path, app.caboose.data.Prefs.get(ctx).value).orEmpty() } finally { rereading = false } } }
            if (e.folders) TextAction("Add to a folder", ink) { filing = true }
            act.privacy(e)?.let { a -> TextAction(a.label, ink, onClick = a.run) }
            TextAction("Share", ink) { act.share(listOf(e)) }
            if (m.isImage) TextAction("Save", ink) { AppLockUi.unlocked(ctx, e.asks(ctx), PrivateWords.UNLOCK) { saveImage(ctx, m.path) } }
            if (m.isImage) TextAction("Turn", ink) { scope.launch { if (kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { File(m.path).let { f -> val was = PrivatePapers.key(f); app.caboose.vision.Photo.turn(f) { next -> kotlinx.coroutines.runBlocking { PrivatePapers.copied(ctx, was, PrivatePapers.key(next)) } } } }) app.caboose.vision.Photo.turned.let { it[m.path] = (it[m.path] ?: 0) + 1 } } }
            TextAction("Delete", ink) { act.delete(listOf(e)) }
        }
    }
    if (filing) AddToFolderSheet(scope, { folderThing(ctx, e) }, { said = it }) { filing = false }
}

/** A picture, a clip or a file over the whole screen. A picture goes on to the others of [pictures] with a swipe. */
@Composable
internal fun LibraryViewer(e: LibraryEntry, act: LibraryActions, pictures: List<LibraryEntry> = emptyList(), onShown: (LibraryEntry) -> Unit = {}, onClose: () -> Unit) {
    val at = pictures.indexOfFirst { it.key == e.key }
    if (e.picture && at >= 0) return PicturesViewer(pictures, at, onShown, onClose) { LibraryFoot(it, act, C.text) }
    val ground = if (e.picture) Coal950 else C.bg; val ink = if (e.picture) Color.White else C.text
    FullScreenDialog(ground, onClose) {
        Column(Modifier.fillMaxSize().background(ground).safeDrawingPadding()) {
            Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                IconBtn(Ic.Close, "Close", ink, onClose)
                if (!e.picture) Text(e.name, style = T.bold, color = ink, modifier = Modifier.weight(1f).semantics { heading() })
            }
            LibraryBody(e, Modifier.weight(1f).fillMaxWidth())
            LibraryFoot(e, act, ink)
        }
    }
}

/** The same beside the list. [onFull] opens the view over the whole screen. */
@Composable
internal fun LibraryPane(e: LibraryEntry, act: LibraryActions, onFull: () -> Unit, onClose: () -> Unit) = Column(Modifier.fillMaxSize().background(C.bg)) {
    ScreenBar(if (e.picture) "Picture" else if (e.media?.isClip == true) "Clip" else "File") { IconBtn(Ic.Close, "Close", onClick = onClose) }
    if (!e.picture) Text(e.name, style = T.bold, color = C.text, modifier = Modifier.padding(16.dp))
    LibraryBody(e, Modifier.weight(1f).fillMaxWidth().padding(if (e.picture) 16.dp else 0.dp))
    LibraryFoot(e, act, C.text) { TextAction("Full screen", C.text, onFull) }
}

/** True when a document of [all] shows a picture that asks: it covers that one where it is read, and takes it along when it is shared. Call it away from the main thread. */
internal suspend fun documentsAsk(ctx: Context, all: List<LibraryEntry>): Boolean =
    all.any { e -> e.doc?.let { AppDb.get(ctx).documents().newest(it.id) }?.let { PrivatePapers.shows(ctx, it.text, File(ctx.filesDir, "media")) } == true }

/** Hands [all] to another app. Documents go as Markdown, tables as CSV and attached files as their words. [left] counts those that could not be made. Null when none could. Call it away from the main thread. */
internal suspend fun shareEntries(ctx: Context, all: List<LibraryEntry>): Pair<Intent?, Int> {
    val dir = ShareFiles.folder(ctx, null); val names = mutableSetOf<String>()
    fun free(name: String) = generateSequence(1) { it + 1 }.map { if (it == 1) name else "$name $it" }.first { names.add(it.lowercase()) }
    val out = all.mapNotNull { e -> runCatching {
        if (e.doc != null) {
            val d = AppDb.get(ctx).documents(); val row = d.one(e.doc.id)!!; val text = d.newest(e.doc.id)!!.text
            val mime = when (row.kind) { DocKind.CSV -> "text/csv"; DocKind.TEXT -> "text/plain"; DocKind.WEB -> "text/html"; else -> ShareFiles.MARKDOWN }
            val body = when (row.kind) { DocKind.CSV -> DocExport.csv(text); DocKind.TEXT -> text; else -> DocExport.markdown(row.name, text) }
            val page = DocPage(row.id, row.name, row.about, row.kind, text, 0)
            ShareFiles.pass(ctx, dir, free(app.caboose.share.ChatText.fileName(row.name)), mime) { o -> if (row.kind == DocKind.WEB) DocFiles(ctx.applicationContext, page, File(ctx.filesDir, "media")).write(DocForm.Web, o) else o.write(body.toByteArray()) }.let { it.uri to it.mime }
        } else if (e.media!!.isText) {
            val read = DocText.decode(File(e.media.path).readText())!!; val text = read.pages.joinToString("\n\n"); val pdf = File(DocScan.pdf(e.media.path))
            // Pages that are still pictures would be missing from the words.
            if (read.unread.isNotEmpty() && pdf.isFile) ShareFiles.pass(ctx, dir, free(app.caboose.share.ChatText.fileName(e.name.substringBeforeLast('.'))), ShareFiles.PDF) { o -> o.write(app.caboose.docs.DocReader.stripPdfMetadata(pdf.readBytes(), keepTitle = false)) }.let { it.uri to it.mime }
            else ShareFiles.pass(ctx, dir, free(app.caboose.share.ChatText.fileName(e.name.substringBeforeLast('.'))), "text/plain") { it.write(text.toByteArray()) }.let { it.uri to it.mime }
        } else if (e.picture || e.media.mime == ShareFiles.PDF) {
            val src = File(e.media.path)
            if (src.isFile) {
                val ext = src.extension.ifBlank { if (e.picture) "jpg" else "pdf" }
                ShareFiles.copyStripped(ctx, dir, free(app.caboose.share.ChatText.fileName(e.name.substringBeforeLast('.'))) + ".$ext", if (e.picture) "image/*" else ShareFiles.PDF, src).let { it.uri to it.mime }
            } else null
        } else uriOf(ctx, e.media.path)?.let { it to if (e.picture) "image/*" else e.media.mime.ifBlank { "*/*" } }
    }.getOrNull() }
    val left = all.size - out.size
    if (out.isEmpty()) return null to left
    val uris = ArrayList(out.map { it.first }); val mimes = out.map { it.second }.distinct()
    val mime = mimes.singleOrNull() ?: mimes.map { it.substringBefore('/') }.distinct().singleOrNull()?.let { "$it/*" } ?: "*/*"
    val i = if (uris.size == 1) Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris[0]) else Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
    return i.setType(mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION).apply { clipData = ClipData.newUri(ctx.contentResolver, "files", uris[0]).also { c -> uris.drop(1).forEach { c.addItem(ClipData.Item(it)) } } } to left
}

/** What [e] puts into a folder: a document as its words, a picture as itself, an attached file as its PDF or else its words. Call it away from the main thread. */
internal suspend fun folderThing(ctx: Context, e: LibraryEntry): FolderThing? {
    if (e.doc != null) { val d = AppDb.get(ctx).documents(); val row = d.one(e.doc.id) ?: return null; return FolderThing.document(row.name, row.kind, d.newest(row.id)?.text ?: return null) }
    val m = e.media ?: return null
    if (!m.isText) return FolderThing(app.caboose.agent.shorten(e.name, 60), path = m.path)
    File(DocScan.pdf(m.path)).takeIf { it.isFile }?.let { return FolderThing(e.name, path = it.path, from = PrivatePapers.kept(File(m.path)).path) }
    return DocText.decode(File(m.path).readText())?.let { FolderThing(e.name, text = it.pages.joinToString("\n\n").trim(), from = PrivatePapers.kept(File(m.path)).path) }
}

/** Deletes [all] for good. */
internal suspend fun deleteEntries(ctx: Context, all: List<LibraryEntry>) {
    val db = AppDb.get(ctx)
    all.mapNotNull { it.doc?.id }.forEach { ChatFiles.deleteDocument(db, it) }
    all.mapNotNull { it.media }.takeIf { it.isNotEmpty() }?.let { ChatFiles.delete(ctx, db, it) }
}
