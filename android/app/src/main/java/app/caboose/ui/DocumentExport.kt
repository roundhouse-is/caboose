package app.caboose.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.caboose.documents.DocForm
import app.caboose.folders.PrivatePapers
import app.caboose.share.ChatText
import app.caboose.share.DocFiles
import app.caboose.share.ShareFiles
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** What a finished step says, and whether it went wrong. An empty [say] shows nothing. */
private data class StepSaid(val say: String, val fault: Boolean)

/** Takes the version that is read out of the app: what it should be, then where it goes. Saving opens the file picker, so the person chooses the place. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DocumentExport(vm: ChatVm, p: DocPage, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val forms = remember(p.kind) { DocForm.of(p.kind) }
    var form by rememberSaveable { mutableStateOf(forms.first()) }
    var busy by remember { mutableStateOf(false) }
    var say by remember { mutableStateOf("") }
    var fault by remember { mutableStateOf(false) }
    val name = remember(p.name) { ChatText.fileName(p.name) }

    /** Closing the sheet stops it. [why] is read when making the file fails for a reason the steps do not name. */
    fun work(why: String, make: suspend (DocFiles, () -> Unit) -> StepSaid) {
        if (busy) return
        busy = true; say = "Making the file"; fault = false
        scope.launch {
            try {
                val told = withContext(Dispatchers.IO) { val c = coroutineContext; make(DocFiles(ctx.applicationContext, p, vm.filesDir())) { c.ensureActive() } }
                say = told.say; fault = told.fault
            } catch (e: CancellationException) { throw e } catch (_: Exception) { say = why; fault = true } finally { busy = false }
        }
    }
    // One for each form: the type of a file is fixed when the picker is made.
    val save = key(form) { rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(form.mime)) { to: Uri? ->
        if (to != null) work("Could not save it. Is there room left there?") { f, alive ->
            (ctx.contentResolver.openOutputStream(to, "wt") ?: throw java.io.IOException("no stream")).use { f.write(form, it, alive) }
            if (vm.temporary.value) app.caboose.agent.TempResidue.recordExport(app.caboose.agent.TempResidue.ExportKind.SAVE, true)
            StepSaid("Saved", false)
        }
    } }
    fun share() = work(ShareFiles.Sent.NO_FILE.why) { f, alive ->
        if (vm.temporary.value) app.caboose.agent.TempResidue.recordExport(app.caboose.agent.TempResidue.ExportKind.SHARE, true)
        ShareFiles.hand(ctx, make = { ShareFiles.pass(ctx, ShareFiles.folder(ctx, vm.sharing()), name, form.mime) { f.write(form, it, alive) } }).let { StepSaid(if (it == ShareFiles.Sent.DONE) "" else it.why, it != ShareFiles.Sent.DONE) }
    }

    /** A private picture is covered in the document and would go out with it. */
    fun unlocked(act: () -> Unit) = AppLockUi.unlocked(ctx, PrivatePapers.shows(ctx, p.text, vm.filesDir()), PrivateWords.UNLOCK, act)

    ModalBottomSheet(onDismissRequest = onClose, sheetState = wholeSheet(), containerColor = C.bg, contentColor = C.text, shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).navigationBarsPadding().padding(bottom = 16.dp)) {
            Display("Share or save", 28)
            Spacer(Modifier.height(8.dp))
            // Only the kinds scroll, so that the buttons are in sight at every text size.
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).selectableGroup()) {
                forms.forEachIndexed { i, f ->
                    Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).focusRing(RoundedCornerShape(8.dp)).selectable(form == f, enabled = !busy, role = Role.RadioButton) { form = f; say = "" }.padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        RadioButton(form == f, null, colors = RadioButtonDefaults.colors(C.text, C.text3))
                        Column(Modifier.weight(1f)) { Text(f.label, style = T.bold, color = C.text); Text(f.line, style = T.small, color = C.text2) }
                    }
                    if (i < forms.lastIndex) Rule()
                }
            }
            Rule()
            // There before it says anything, so that a screen reader hears the change.
            Row(Modifier.fillMaxWidth().padding(vertical = 8.dp).semantics { liveRegion = LiveRegionMode.Polite }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (say.isNotEmpty()) { Lamp(if (fault) C.accent else if (busy) C.amber else C.green, pulse = busy); Text(say, style = T.small, color = C.text) }
            }
            val low = rememberWin().size != SizeClass.Compact
            if (!low) { PrimaryButton("Share", Modifier.fillMaxWidth(), enabled = !busy) { unlocked(::share) }; Spacer(Modifier.height(10.dp)) }
            ButtonPair(gap = 10.dp) {
                if (low) PrimaryButton("Share", enabled = !busy) { unlocked(::share) }
                OutlineButton("Save", enabled = !busy) { unlocked { save.launch("$name.${form.ext}") } }
                if (form == DocForm.Pdf) OutlineButton("Print", enabled = !busy) { unlocked { runCatching { DocFiles.print(ctx, p, vm.filesDir()) }.onFailure { say = "This phone cannot print."; fault = true } } }
            }
        }
    }
}
