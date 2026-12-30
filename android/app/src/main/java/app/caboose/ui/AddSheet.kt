package app.caboose.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp

/** Something Caboose can be told to do with the next message. [needs] says what is missing for it right now. */
class Todo(val mode: String, val icon: ImageVector, val label: String, val needs: String? = null)

/** The menu of the **+** button: only what can be attached or added to the next message. Everything in it can be scrolled to. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddSheet(
    onClose: () -> Unit, canAttach: Boolean, photos: Boolean, onPhoto: () -> Unit, onCamera: () -> Unit, onFile: () -> Unit, /** A bill or a letter. Null where none can be read now. */ onBill: (() -> Unit)?,
    todo: List<Todo>, onPick: (String) -> Unit, onConnections: () -> Unit = {}, onTalk: (() -> Unit)? = null, /** Null without a mailbox. */ onMail: (() -> Unit)? = null,
    /** Fill a paper or PDF form. Null where none can be read now. */ onForm: (() -> Unit)? = null,
) = ModalBottomSheet(onDismissRequest = onClose, sheetState = wholeSheet(), containerColor = C.bg, contentColor = C.text, shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)) {
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).navigationBarsPadding().padding(bottom = 16.dp)) {
        if (canAttach) {
            if (photos) { AddRow(Ic.Image, "Photo") { onClose(); onPhoto() }; AddRow(Ic.Camera, "Camera") { onClose(); onCamera() } }
            AddRow(Ic.Attach, "File") { onClose(); onFile() }
        }
        onMail?.let { AddRow(Ic.Mail, "Mail") { onClose(); it() } }
        if (canAttach && (todo.isNotEmpty() || onBill != null || onForm != null)) Apart()
        onBill?.let { AddRow(Ic.Bill, "Scan a bill or letter") { onClose(); it() } }
        onForm?.let { AddRow(Ic.Doc, app.caboose.forms.FormSay.MENU_ROW, detail = app.caboose.forms.FormSay.MENU_DETAIL) { onClose(); it() } }
        todo.forEach { t -> AddRow(t.icon, t.label, t.needs) { onClose(); onPick(t.mode) } }
        if (canAttach || todo.isNotEmpty() || onBill != null || onForm != null) Apart()
        onTalk?.let { AddRow(Ic.Wave, "Talk in this chat") { onClose(); it() } }
        AddRow(Ic.Plug, "Connections", "Search, memory, mail and services", trailing = Ic.Chevron) { onClose(); onConnections() }
    }
}

@Composable
private fun Apart() { Spacer(Modifier.height(8.dp)); Rule(color = C.line); Spacer(Modifier.height(8.dp)) }

/** One that cannot work now is dim, says why, and does nothing. */
@Composable
private fun AddRow(icon: ImageVector, label: String, needs: String? = null, trailing: ImageVector? = null, detail: String? = null, onClick: () -> Unit) =
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).focusRing(CardShape).clickable(enabled = needs == null, role = Role.Button, onClick = onClick).padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Image(rememberVectorPainter(icon), null, colorFilter = ColorFilter.tint(if (needs == null) C.text else C.edge), modifier = Modifier.size(iconSize()))
        Column(Modifier.weight(1f)) {
            Text(label, style = T.bold, color = if (needs == null) C.text else C.text2)
            (needs ?: detail)?.let { Text(it, style = T.small, color = C.text2) }
        }
        trailing?.let { Image(rememberVectorPainter(it), null, colorFilter = ColorFilter.tint(C.text3), modifier = Modifier.size(18.dp)) }
    }
