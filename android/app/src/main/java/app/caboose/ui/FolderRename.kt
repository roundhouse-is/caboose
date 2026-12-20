package app.caboose.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.caboose.folders.Folder
import app.caboose.folders.FolderDesk
import app.caboose.folders.FolderName
import kotlinx.coroutines.launch

/** The sheet that gives a folder a name of the person's own, see docs/design/folder-rename.md. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun RenameFolderSheet(f: Folder, onClose: () -> Unit, onApplied: (said: String, oldGiven: String) -> Unit) {
    val ctx = LocalContext.current; val scope = rememberCoroutineScope(); val dao = remember { FolderDesk.dao(ctx) }
    val all by remember { dao.shelf() }.collectAsStateWithLifecycle(emptyList())
    val others = remember(all, f.id) { all.filter { it.id != f.id }.map { it.shown } }
    var field by rememberSaveable(stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue(f.shown, TextRange(0, f.shown.length))) }
    val text = field.text
    val same = FolderName.sameAsNow(text, f)
    val problem = if (same) null else FolderName.problem(text, others)
    val canSave = FolderName.canSave(text, f, others)
    val counter = FolderName.counter(text)
    val focus = remember { FocusRequester() }
    fun type(v: TextFieldValue) {
        val clean = FolderName.typed(v.text)
        field = if (clean == v.text) v else v.copy(text = clean, selection = TextRange(v.selection.start.coerceAtMost(clean.length), v.selection.end.coerceAtMost(clean.length)))
    }
    fun apply(name: String?) {
        scope.launch {
            val old = FolderDesk.rename(ctx, f.id, name) ?: return@launch
            val back = name == null || FolderName.givenFor(name, f).isEmpty()
            val said = if (back) "Back to Caboose's name: ${f.name}." else "Renamed to ${FolderName.normalized(name.orEmpty())}."
            onApplied(said, old)
        }
    }
    LaunchedEffect(Unit) { withFrameNanos { }; runCatching { focus.requestFocus() } }
    ModalBottomSheet(onDismissRequest = onClose, sheetState = wholeSheet(), containerColor = C.surface, contentColor = C.text, shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().imePadding().verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Rename folder", style = T.bold.copy(fontSize = 20.sp, lineHeight = 26.sp), color = C.text, modifier = Modifier.semantics { heading() })
            Text("Folder name", style = T.small, color = C.text2)
            BasicTextField(field, ::type, textStyle = T.body.copy(color = C.text), cursorBrush = SolidColor(C.accent), singleLine = false, maxLines = Int.MAX_VALUE,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { if (canSave) apply(text) }),
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(10.dp)).background(C.bg).border(2.dp, C.edge, RoundedCornerShape(10.dp))
                    .padding(horizontal = 12.dp, vertical = 10.dp).focusRequester(focus).semantics { contentDescription = "Folder name" })
            if (problem != null) Row(Modifier.semantics { liveRegion = LiveRegionMode.Polite }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Image(rememberVectorPainter(Ic.Warn), null, colorFilter = ColorFilter.tint(C.accentText), modifier = Modifier.size(18.dp))
                Text(problem, style = T.small, color = C.accentText)
            }
            if (counter != null) Text(counter, style = T.small, color = C.text2)
            // At the largest text the buttons stand one under the other, full width.
            if (bigText() || LocalDensity.current.fontScale > 1.8f) Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                PrimaryButton("Save", Modifier.fillMaxWidth().heightIn(min = 52.dp), enabled = canSave) { apply(text) }
                OutlineButton("Cancel", Modifier.fillMaxWidth().heightIn(min = 48.dp), onClick = onClose)
            } else ButtonPair {
                OutlineButton("Cancel", Modifier.heightIn(min = 48.dp), onClick = onClose)
                PrimaryButton("Save", Modifier.heightIn(min = 52.dp), enabled = canSave) { apply(text) }
            }
            if (f.given.isNotBlank()) TextAction("Use Caboose's name: ${f.name}", C.text, spoken = "Use Caboose's name: ${f.name}") { apply(null) }
        }
    }
}
