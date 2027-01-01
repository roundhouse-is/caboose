package app.caboose.ui

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.caboose.data.*
import app.caboose.folders.Folder
import app.caboose.folders.HealthChats
import app.caboose.folders.HealthWords
import app.caboose.folders.PrivatePapers
import app.caboose.share.ShareFiles
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Shows an attached file in another app. When none did, [say] gets why. */
internal fun openStored(ctx: android.content.Context, m: MediaItem, say: (String) -> Unit) {
    val file = File(m.path)
    if (!file.isFile) return say(ShareFiles.GONE)
    val (uri, mime) = if (m.mime == ShareFiles.PDF || m.mime.startsWith("image/")) {
        val diskName = app.caboose.share.ChatText.fileName(m.name.substringBeforeLast('.'), or = file.nameWithoutExtension) + file.extension.let { if (it.isEmpty()) "" else ".$it" }
        val kept = try {
            ShareFiles.copyStripped(ctx, ShareFiles.folder(ctx, null), diskName, m.mime, file)
        } catch (_: Exception) {
            return say(ShareFiles.GONE)
        }
        kept.uri to kept.mime
    } else {
        (uriOf(ctx, m.path) ?: return say(ShareFiles.GONE)) to m.mime
    }
    ShareFiles.startOrSay(ctx, Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), true, say)
}

/** Every document, picture and attached file of the saved chats, pushed over Chats. */
@Composable
fun FilesPage(chat: ChatVm, onBack: () -> Unit, onDocument: (DocItem) -> Unit, onOpenChat: () -> Unit) {
    val ctx = LocalContext.current
    val dao = remember { AppDb.get(ctx).dao() }
    val documents = remember { AppDb.get(ctx).documents() }
    val scope = rememberCoroutineScope()
    val saved by dao.conversations().collectAsStateWithLifecycle(emptyList())
    val withFiles by remember { dao.withFiles() }.collectAsStateWithLifecycle(null)
    val files by dao.files().collectAsStateWithLifecycle(emptyList())
    val allPapers by remember { documents.items() }.collectAsStateWithLifecycle(null)
    var leaving by remember { mutableStateOf<Set<String>>(emptySet()) }
    val snack = remember { SnackbarHostState() }
    var view by rememberSaveable { mutableStateOf<String?>(null) }
    var chosen by rememberSaveable { mutableStateOf<List<String>?>(null) }
    var asked by remember { mutableStateOf<Pair<List<LibraryEntry>, List<String>>?>(null) }
    var filing by remember { mutableStateOf<LibraryEntry?>(null) }
    val titles = remember(saved) { saved.associate { it.id to it.title } }
    var stored by remember { mutableStateOf<List<MediaItem>?>(null) }
    LaunchedEffect(withFiles, files) {
        val l = withFiles ?: return@LaunchedEffect
        stored = withContext(Dispatchers.IO) { mediaItems(l, files, File(ctx.filesDir, "media").path) { File(it).length() }.filter { it.size > 0 } }
    }
    val locked = AppLockUi.hiddenChats(saved)
    // The chats on a health folder, each with it. What is open of them stays open behind the lock.
    val health by produceState<Map<String, Folder>?>(null, saved) { value = HealthChats.folders(ctx, saved.map { it.id }) }
    val everything = remember(allPapers, stored, leaving, titles) {
        (allPapers.orEmpty().map { LibraryEntry(it, null, it.title) }.filter { it.doc!!.chat in titles } +
            stored.orEmpty().filter { it.chat.isEmpty() || it.chat in titles }.map { LibraryEntry(null, it, titles[it.chat].orEmpty()) }).filter { it.key !in leaving }
    }
    val entries = remember(everything, locked) { everything.filter { it.chat !in locked } }
    val some = everything.any { it.chat in locked && health?.containsKey(it.chat) == true }
    // A menu that was open when the lock shut closes.
    LaunchedEffect(locked) { if (filing?.chat in locked) filing = null; if (asked?.first?.any { it.chat in locked } == true) asked = null }
    val pictures = remember(entries) { entries.filter { it.picture }.sortedByDescending { it.at } }
    fun go(p: Place) { chosen = null; view = null; chat.openAt(p); onOpenChat() }
    fun remove(l: List<LibraryEntry>) = scope.launch {
        val keys = l.map { it.key }.toSet()
        leaving = leaving + keys; chosen = null
        if (view in keys) view = null
        var undo = false
        try { undo = snack.offerUndo(ctx, LibraryWords.deleted(l)) }
        finally { if (undo) leaving = leaving - keys else app.caboose.agent.ContextEngine.scope.launch { deleteEntries(ctx, l) } }
    }
    val privacy = rememberPrivacy { snack.offerUndo(ctx, it) }
    fun unlocked(l: List<LibraryEntry>, then: () -> Unit) = AppLockUi.unlocked(ctx, l.any { it.asks(ctx) }, PrivateWords.UNLOCK, then)
    val act = LibraryActions(
        open = { e -> unlocked(listOf(e)) {
            if (e.doc != null) onDocument(e.doc)
            else if (e.key.startsWith("f") && !e.picture) openStored(ctx, e.media!!) { why -> scope.launch { snack.showSnackbar(why) } }
            else view = e.key
        } },
        chat = ::go,
        privacy = { e -> e.paper?.let { f -> privacy.action(PrivatePapers.asks(ctx, f), { view = null }) { listOf(PrivatePapers.key(f)) } } },
        share = { l -> scope.launch { val shows = withContext(Dispatchers.IO) { documentsAsk(ctx, l) }; AppLockUi.unlocked(ctx, shows || l.any { it.asks(ctx) }, PrivateWords.UNLOCK) { scope.launch {
            val (i, left) = withContext(Dispatchers.IO) { shareEntries(ctx, l) }
            val why = when {
                i == null -> ShareFiles.Sent.NO_FILE.why
                !ShareFiles.start(ctx, i, true) -> ShareFiles.Sent.NO_APP.why
                else -> ""
            }
            if (why.isNotEmpty()) snack.showSnackbar(why)
            else { chosen = null; if (left > 0) snack.showSnackbar(if (left == 1) "One file was left out." else "$left files were left out.") }
        } } } },
        delete = { l -> scope.launch {
            val shown = l.filter { it.picture }.flatMap { documents.showing(it.media!!.path.substringAfterLast('/')) }.distinct().filter { n -> l.none { it.doc?.name == n } }
            if (shown.isEmpty()) remove(l) else asked = l to shown
        } },
        choose = { e -> chosen = chosen.orEmpty().let { if (e.key in it) it - e.key else it + e.key } },
        folder = { filing = it })
    val current by rememberUpdatedState(everything.firstOrNull { it.key == view })
    BackHandler(chosen != null) { chosen = null }
    val choosing = chosen?.toSet()
    Box(Modifier.fillMaxSize().background(C.bg)) {
        Column(Modifier.fillMaxSize()) {
            if (choosing != null) Box(Modifier.statusBarsPadding()) { ChoosingBar(entries, choosing, act, { chosen = entries.map { it.key } }) { chosen = null } }
            else ScreenBar("Files", leading = { IconBtn(Ic.Back, "Back", onClick = { if (chosen != null) chosen = null else onBack() }) })
            if (allPapers == null || stored == null) Spacer(Modifier.weight(1f))
            else if (entries.isEmpty() && !some) Empty("No documents or files yet", "Documents, pictures and files from your chats are kept here, on this phone.")
            else LibraryFiles(entries, choosing, act, Modifier.weight(1f), if (some && choosing == null) ({ LockedFiles() }) else null) { chosen = emptyList() }
        }
        PassingMessage(snack, Modifier.align(Alignment.BottomCenter).padding(16.dp))
    }
    asked?.takeIf { (l) -> l.none { it.chat in locked } }?.let { (l, shown) ->
        AlertDialog(onDismissRequest = { asked = null }, containerColor = C.surface, title = { Text(if (l.size == 1) l[0].what.let { if (it == "photo") "Delete this photo?" else "Delete \u201c$it\u201d?" } else "Delete these ${l.size} files?", style = T.bold, color = C.text) },
            text = { Text(LibraryWords.shown(l.count { it.picture }, shown), style = T.body, color = C.text) },
            confirmButton = { TextAction("Delete") { asked = null; remove(l) } }, dismissButton = { TextAction("Keep", C.text2) { asked = null } })
    }
    filing?.takeIf { it.chat !in locked }?.let { e -> AddToFolderSheet(scope, { folderThing(ctx, e) }, { snack.showSnackbar(it) }) { filing = null } }
    // From a picture without the lock a swipe goes past those that are under it.
    current?.let { e -> health?.let { h -> val private = e.asks(ctx)
        AppLockUi.OpenUnderLock(h[e.chat], { view = null }) { AppLockUi.UnderLock(private, { if (h[e.chat] == null) view = null }) { LibraryViewer(e, act, if (private) pictures else pictures.filterNot { it.asks(ctx) }, onShown = { view = it.key }) { view = null } } }
    } }
}

/** Says that there is more than the page shows, and not how much. */
@Composable
private fun LockedFiles() {
    val ctx = LocalContext.current
    Column(Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 16.dp)) {
        Text(HealthWords.LOCKED_FILES, style = T.body, color = C.text)
        Box(Modifier.offset(x = (-8).dp)) { TextAction(HealthWords.UNLOCK) { AppLockUi.unlocked(ctx, true) {} } }
    }
}
