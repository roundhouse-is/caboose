package app.caboose.ui

import android.content.ActivityNotFoundException
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import app.caboose.folders.*
import app.caboose.share.ChatText
import app.caboose.share.Kept
import app.caboose.share.ShareFiles
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.Instant

/** Makes one document of a folder. The person says what is in it and sees it before it goes anywhere. */
@Composable
internal fun FolderShare(f: Folder, state: FolderState, files: List<FolderFile>, onClose: () -> Unit) {
    val ctx = LocalContext.current; val scope = rememberCoroutineScope()
    var off by rememberSaveable { mutableStateOf(listOf(FolderBook.Part.Mails.name)) }; var papers by rememberSaveable { mutableStateOf(listOf<Long>()) }
    var made by rememberSaveable { mutableStateOf<String?>(null) }; var lost by rememberSaveable { mutableStateOf("") }; var busy by remember { mutableStateOf(false) }; var fault by rememberSaveable { mutableStateOf("") }
    fun make() { scope.launch { busy = true; fault = ""; try {
        withContext(Dispatchers.IO) {
            val job = coroutineContext; val out = File(ShareFiles.folder(ctx, null), ChatText.fileName(f.shown) + ".pdf")
            val book = FolderBook(f.shown, f.said, state, FolderBook.Part.entries.filter { it.name !in off }.toSet(), papers.toSet(), Instant.now())
            try { val l = FolderPdf.write(ctx, f.shown, book, files, out) { job.ensureActive() }; withContext(Dispatchers.Main) { lost = l; made = out.path } } catch (e: Throwable) { out.delete(); throw e }
        }
    } catch (e: CancellationException) { throw e } catch (_: Exception) { fault = "Could not make the PDF. Is there room left on this phone?" } catch (_: OutOfMemoryError) { fault = "It is too large for this phone. Take some papers out." } finally { busy = false } } }

    val can = state.papers.filter { FolderPdf.can(it, files) }
    PickSheet("Share as PDF", onClose) {
        Text("Made on this phone. You see it before it goes anywhere.", style = T.small, color = C.text2)
        fun turn(n: String) { off = if (n in off) off - n else off + n }
        Panel { Column(Modifier.padding(horizontal = 14.dp)) {
            FolderBook.Part.entries.forEachIndexed { i, p -> if (i > 0) Rule(); SwitchRow(p.title, p.name !in off, p.note) { if (!busy) turn(p.name) } }
        } }
        if (can.isNotEmpty()) { Section("Papers at the end"); Panel { Column(Modifier.padding(horizontal = 14.dp)) {
            can.forEachIndexed { i, p -> if (i > 0) Rule(); SwitchRow(p.subject, p.id in papers, PaperWords.from(p)) { if (!busy) papers = if (p.id in papers) papers - p.id else papers + p.id } }
        } } }
        if (state.papers.any { p -> files.any { it.id == p.file && it.mime == FolderFile.PASS } }) Text("A pass with a code to scan is never put in.", style = T.small, color = C.text2)
        if (fault.isNotEmpty()) Text(fault, style = T.body, color = C.accentText, modifier = Told)
        if (busy) TaskLine("Making the PDF") else PrimaryButton("Look at it", Modifier.fillMaxWidth(), onClick = ::make)
    }
    made?.let { path -> Preview(File(path), lost) { made = null } }
}

@Composable
private fun Preview(file: File, lost: String, onBack: () -> Unit) {
    val ctx = LocalContext.current; val scope = rememberCoroutineScope(); var large by rememberSaveable { mutableStateOf(false) }; var said by rememberSaveable { mutableStateOf("") }
    val shareSheet = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { ShareFiles.discard(file); onBack() }
    FullScreenDialog(C.bg, onBack) {
        Column(Modifier.fillMaxSize().background(C.bg).safeDrawingPadding()) {
            Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                IconBtn(Ic.Back, "Back to what is in it", onClick = onBack); Spacer(Modifier.weight(1f))
                TextAction(if (large) "Smaller" else "Larger", C.text) { large = !large }
            }
            Box(Modifier.weight(1f).fillMaxWidth().background(C.surface2)) { Sheets(file, large) }
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (lost.isNotEmpty()) Text(lost, style = T.small, color = C.amberText)
                Text(said.ifEmpty { "It is still only on this phone." }, style = T.small, color = C.text2, modifier = Told)
                ButtonPair {
                    OutlineButton("Save", Modifier.heightIn(min = 52.dp)) { scope.launch {
                        said = try { "Saved in Downloads as ${withContext(Dispatchers.IO) { ShareFiles.download(ctx, file.nameWithoutExtension, ShareFiles.PDF) { o -> file.inputStream().use { it.copyTo(o) } } }.name}" } catch (e: CancellationException) { throw e } catch (_: Exception) { "Could not save it. Is there room left on this phone?" }
                    } }
                    PrimaryButton("Share") {
                        val k = try { Kept(FileProvider.getUriForFile(ctx, ctx.packageName + ".files", file), file.name, ShareFiles.PDF) } catch (_: Exception) { said = ShareFiles.Sent.NO_FILE.why; null }
                        if (k != null) try { shareSheet.launch(Intent.createChooser(ShareFiles.send(ctx, k), null)) }
                        catch (_: ActivityNotFoundException) { said = ShareFiles.Sent.NO_APP.why }
                    }
                }
            }
        }
    }
}
