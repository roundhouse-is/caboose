package app.caboose.ui

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import app.caboose.scan.Originals
import app.caboose.scan.ScanPlan
import app.caboose.scan.rememberPaperScanner
import app.caboose.folders.*
import app.caboose.mail.MailFiles
import app.caboose.net.told
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import java.io.File

/** The words about where a paper is from, and why it is not here. */
internal object PaperWords {
    fun from(p: FolderMail): String { val day = FolderWords.day(p.at).replace(' ', '\u00A0'); return when (p.paper) {
        FolderMail.ATTACHED -> if (p.own) "From your mail of $day" else FolderWords.from(p).let { who -> if (who.isBlank()) "From a mail of $day" else "From the mail of $who, $day" }
        FolderMail.CAMERA -> "You took it with the camera on $day"
        FolderMail.BILL -> "From a bill in a chat, added on $day"
        FolderMail.DOC -> "From your Library, added on $day"
        else -> "You added it on $day"
    } }
    fun missing(p: FolderMail): String? = when {
        p.why == FolderPapers.BIG -> "It is larger than ${FolderPapers.MAX_MB} MB, so it stays in its mail."
        p.why == FolderPapers.FULL -> "The papers of this folder take ${FolderPapers.ROOM_MB} MB already, so it stays in its mail."
        p.why == FolderPapers.MANY -> "Its mail has more than ${FolderPapers.PER_MAIL} files, so this one stays there."
        p.file != 0L || (p.paper == FolderMail.BILL || p.paper == FolderMail.DOC) && p.text.isNotBlank() -> null
        p.added -> "The file is no longer on this phone. Caboose still has its words."
        else -> "It is not on this phone yet. Caboose gets it the next time it looks in your mail."
    }
    fun waitingLine(missing: Int): String =
        if (missing == 1) "1 mail has papers not on this phone yet. Tap Look now while you are online."
        else "$missing mails have papers not on this phone yet. Tap Look now while you are online."
    /** The line under A photo or file: whether the picture goes to the server, by whether a model there reads pictures. */
    fun addLineFor(sees: Boolean): String =
        if (sees) "It stays with this folder on your phone. Your server gets the picture once, to read it."
        else "It stays with this folder on your phone. The phone reads the words in it, and your server gets those words."
    fun addLine(ctx: Context): String = addLineFor(app.caboose.scan.PaperServer.model(app.caboose.data.Prefs.get(ctx).value) != null)
}

/** What can be done on the part with the papers. */
internal class PaperActs(val open: Boolean, val view: (FolderFile) -> Unit, val words: (FolderMail) -> Unit, val out: (FolderMail) -> Unit, val explain: ((FolderMail) -> Unit)? = null, /** Reads the paper again with the best reader of now. */ val again: ((FolderMail) -> Unit)? = null, /** The paper that is being read again. */ val rereading: Long? = null, /** Moves these rows to another folder. */ val move: ((List<FolderMail>) -> Unit)? = null,
    val picking: Boolean = false, val isPicked: (List<FolderMail>) -> Boolean = { false }, val pick: ((List<FolderMail>) -> Unit)? = null, val select: ((List<FolderMail>) -> Unit)? = null, /** Paper ids that had Data Matrix codes covered before leaving the phone. */ val covered: Set<Long> = emptySet(), /** Rows of a private paper or of a medical bill, which open under the lock. */ val medical: Set<Long> = emptySet(), /** Those of them that show no picture and no words now, each with its name. */ val locked: Map<Long, String> = emptyMap(), val findDoctor: ((FolderMail) -> Unit)? = null, val findLabel: ((FolderMail) -> String?)? = null, /** The entry that makes a paper private or takes it back. It closes the open paper with the second. */ val privacy: ((FolderPapers.Group, () -> Unit) -> MsgAction?)? = null)

/** Every paper that the folder keeps once, with where it is from. [missing] is how many mails were not asked for theirs yet. */
@Composable
internal fun PapersPart(
    id: Long,
    groups: List<FolderPapers.Group>,
    missing: Int,
    acts: PaperActs,
    showAddButton: Boolean = true,
    bringState: FolderDesk.BringState? = null,
    onBring: (() -> Unit)? = null,
    showDriveHint: Boolean = false,
    replaced: suspend (FolderFiles.Swap) -> Unit = {},
    billLine: ((FolderMail) -> String)? = null,
    billAgain: ((FolderMail) -> Unit)? = null,
    say: suspend (String) -> Unit,
) = Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    LaunchedEffect(id) { FolderDesk.told.value?.takeIf { it.first == id }?.let { FolderDesk.told.value = null; say(it.second) } }
    val ctx = LocalContext.current
    PaperGroupsPart(groups, missing, acts, if (acts.open) ({ FolderDesk.look(ctx, id, now = true) }) else null, billLine, billAgain, say)
    if (bringState?.active == true) {
        TaskLine(HealthWords.readingProgress(bringState.reading, bringState.total))
    } else if (!bringState?.endLine.isNullOrBlank()) {
        Text(bringState!!.endLine, style = T.small, color = C.text2)
    }
    if (acts.open && showAddButton) AddPaper(id, say, replaced, showButton = onBring == null)
    if (acts.open && onBring != null) {
        if (showDriveHint) Text(HealthWords.INSTALL_DRIVE, style = T.small, color = C.text2)
        OutlineButton(HealthWords.BRING_IN_PAPERS, Modifier.fillMaxWidth(), onClick = onBring)
    }
}

/** Puts a paper into a folder: pages from the camera, photos or a file. */
@Composable
private fun AddPaper(id: Long, say: suspend (String) -> Unit, replaced: suspend (FolderFiles.Swap) -> Unit, showButton: Boolean = true) {
    val ctx = LocalContext.current; val scope = rememberCoroutineScope()
    var choosing by rememberSaveable { mutableStateOf(false) }; var pages by rememberSaveable { mutableStateOf(listOf<String>()) }; var next by rememberSaveable { mutableStateOf("") }; var busy by remember { mutableStateOf(false) }
    var replacing by rememberSaveable { mutableStateOf(0L) }
    fun add(how: String, from: List<Uri>, name: String = "", replace: Long = 0, after: () -> Unit = {}) { if (from.isNotEmpty()) scope.launch { busy = true; var swap: FolderFiles.Swap? = null; try { keepPaper(ctx, id, how, from, name, replace, { swap = it })?.let { say(it) } } finally { busy = false; after() }; swap?.let { replaced(it) } } }
    val take = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok -> if (ok) pages = pages + next }
    fun camera() {
        val f = File(ctx.cacheDir, "camera").apply { mkdirs() }.resolve("page-${System.nanoTime()}.jpg"); val u = FileProvider.getUriForFile(ctx, ctx.packageName + ".files", f); next = f.path
        try { take.launch(u) } catch (_: ActivityNotFoundException) { scope.launch { say("No camera app found.") } }
    }
    // The manifest declares the camera for Live, and Android then refuses to open the camera app until the permission is granted.
    val allow = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> if (ok) camera() else scope.launch { say("Camera is blocked. You can allow it in the settings of Android.") } }
    fun shootPlain() { if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) camera() else allow.launch(Manifest.permission.CAMERA) }
    val scanPaper = rememberPaperScanner(
        onDelivered = { res -> add(FolderMail.CAMERA, ScanPlan.paperInputs(res.pdf, res.pages, FolderPapers.PER_MAIL), replace = replacing) { replacing = 0 } },
        onFallback = ::shootPlain,
    )
    fun shoot() = scanPaper(ScanPlan.requestForPaper(FolderPapers.PER_MAIL))
    val photos = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(FolderPapers.PER_MAIL)) { l -> add(FolderMail.SHARED, l, if (l.size == 1) fileName(ctx, l[0]) else "") }
    val file = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u -> u?.let { add(FolderMail.SHARED, listOf(it), fileName(ctx, it)) } }
    // The guided start asked for photos and files.
    LaunchedEffect(id) { if (FolderDesk.addPaper.value == id) { FolderDesk.addPaper.value = null; choosing = true } }
    // A picture that could not be read well is taken again.
    LaunchedEffect(id) { if (FolderDesk.shoot.value == id) { FolderDesk.shoot.value = null; replacing = FolderDesk.replacing.value; FolderDesk.replacing.value = 0; shoot() } }
    if (busy) TaskLine("Putting the paper in") else if (showButton) OutlineButton("Add a paper", Modifier.fillMaxWidth()) { replacing = 0; choosing = true }
    if (choosing) PickSheet("Add a paper", { choosing = false }) {
        Text(PaperWords.addLine(ctx), style = T.small, color = C.text2)
        SheetRow("Camera", "One page after the other") { choosing = false; shoot() }
        SheetRow("Photos", "Pages that you photographed before") { choosing = false; photos.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
        SheetRow("File", "A PDF, a picture or a pass, up to ${FolderPapers.MAX_MB} MB") { choosing = false; file.launch(arrayOf("*/*")) }
    }
    fun clear() { pages.forEach { File(it).delete() }; pages = emptyList(); replacing = 0 }
    if (pages.isNotEmpty() && !busy) PickSheet(if (pages.size == 1) "1 page" else "${pages.size} pages", ::clear) {
        PrimaryButton("Put it in", Modifier.fillMaxWidth()) { add(FolderMail.CAMERA, pages.map { Uri.fromFile(File(it)) }, replace = replacing, after = ::clear) }
        if (pages.size < FolderPapers.PER_MAIL) OutlineButton("Another page", Modifier.fillMaxWidth()) { shootPlain() }
        OutlineButton("Take the last one again", Modifier.fillMaxWidth()) { File(pages.last()).delete(); pages = pages.dropLast(1); shootPlain() }
    }
}

/** Puts a paper in, and gives what the person has to hear, or null when all is well. */
internal suspend fun keepPaper(ctx: Context, id: Long, how: String, from: List<Uri>, name: String, replace: Long = 0, swapped: (FolderFiles.Swap) -> Unit = {}): String? = try { FolderFiles.add(ctx, id, how, from, name, replace)?.let(swapped); null }
    catch (e: CancellationException) { throw e } catch (e: Exception) { e.told("The paper could not be kept.") } catch (_: OutOfMemoryError) { "This picture is too large for this phone." }

internal fun fileName(ctx: Context, u: Uri): String = runCatching { ctx.contentResolver.query(u, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null } }.getOrNull().orEmpty()

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PickSheet(title: String, onClose: () -> Unit, caps: Boolean = true, rows: @Composable ColumnScope.() -> Unit) {
    // ModalBottomSheet composes in its own window, which drops the outer density used by the rest of the app.
    val density = LocalDensity.current
    val configuration = LocalConfiguration.current
    ModalBottomSheet(onDismissRequest = onClose, sheetState = wholeSheet(), containerColor = C.bg, contentColor = C.text, shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)) {
        CompositionLocalProvider(LocalDensity provides density, LocalConfiguration provides configuration) {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).navigationBarsPadding().padding(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) { Display(title, 28, caps = caps); rows() }
        }
    }
}

@Composable
internal fun SheetRow(title: String, note: String, onClick: () -> Unit) = Panel { Column(Modifier.opens("choose", onClick), verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically)) {
    Text(title, style = T.bold, color = C.text); if (note.isNotEmpty()) Text(note, style = T.small, color = C.text2)
} }

/** The open folders, for something that can go into one. Null until they are known. */
@Composable
internal fun openFolders(): List<Folder>? {
    val ctx = LocalContext.current; val dao = remember { FolderDesk.dao(ctx) }
    val all by remember { dao.shelf() }.collectAsState(null)
    return all?.filter { it.state == Folder.KEPT }
}

/** Asks which of [folders] something goes into. */
@Composable
internal fun FolderSheet(folders: List<Folder>, onClose: () -> Unit, onPick: (Folder) -> Unit) = PickSheet("Keep in a folder", onClose) {
    Text("It stays there on your phone. The phone reads the words in it, and your server reads those words.", style = T.small, color = C.text2)
    folders.forEach { f -> key(f.id) { SheetRow(f.shown, "") { onClose(); onPick(f) } } }
}

/**
 * Asks which open folder something of Library goes into as a copy, or a new one that starts with it. [thing] reads it once the person
 * chose, in [scope], which outlives the sheet. [say] hears how it went; a new folder tells its own page.
 */
@Composable
internal fun AddToFolderSheet(scope: CoroutineScope, thing: suspend () -> FolderThing?, say: suspend (String) -> Unit, onClose: () -> Unit) {
    val ctx = LocalContext.current; val l = openFolders() ?: return
    fun pick(f: Folder?) {
        onClose()
        scope.launch {
            val t = withContext(Dispatchers.IO) { try { thing() } catch (e: CancellationException) { throw e } catch (_: Exception) { null } } ?: return@launch say("It could not be read.")
            if (f == null) newFolder(t) else say(FolderDesk.bring(ctx, f.id, t) ?: "Kept in ${f.shown}")
        }
    }
    PickSheet("Add to a folder", onClose) {
        Text("A copy stays with the folder on your phone. Your server reads its words like those of a mail. Taking it out of the folder leaves it here.", style = T.small, color = C.text2)
        l.forEach { f -> key(f.id) { SheetRow(f.shown, "") { pick(f) } } }
        SheetRow("New folder", "Start one with this in it") { pick(null) }
    }
}

/** A button that puts something into a folder. With one folder it names it, and with none it is not there. */
@Composable
internal fun KeepInFolder(onKeep: suspend (Folder) -> String?, say: (String) -> Unit) {
    val scope = rememberCoroutineScope(); val l = openFolders().orEmpty(); var asking by remember { mutableStateOf(false) }
    if (l.isEmpty()) return
    fun keep(f: Folder) { scope.launch { say(onKeep(f) ?: "Kept in ${f.shown}") } }
    TextAction(if (l.size == 1) "Keep in ${l[0].shown}" else "Keep in a folder", C.text) { if (l.size == 1) keep(l[0]) else asking = true }
    if (asking) FolderSheet(l, { asking = false }, ::keep)
}

/** Puts what is attached to the unsent message into a folder instead. Photos that came together are the pages of one paper. */
@Composable
internal fun KeepAttached(all: List<Attachment>, onGone: (List<Attachment>) -> Unit, say: (String) -> Unit) {
    val ctx = LocalContext.current
    val photos = all.filterIsInstance<Attachment.Image>(); val files = all.filterIsInstance<Attachment.Doc>().mapNotNull { a -> Originals.of(ctx, null, a.id)?.let { a to it } }
    if (photos.isEmpty() && files.isEmpty()) return
    KeepInFolder({ f ->
        var fault: String? = null
        if (photos.isNotEmpty()) { fault = keepPaper(ctx, f.id, if (photos.size > 1) FolderMail.CAMERA else FolderMail.SHARED, photos.map { it.uri }, ""); if (fault == null) onGone(photos) }
        for ((a, from) in files) { val no = keepPaper(ctx, f.id, FolderMail.SHARED, listOf(Uri.fromFile(from)), a.name); if (no == null) onGone(listOf(a)) else fault = no }
        fault
    }, say)
}
