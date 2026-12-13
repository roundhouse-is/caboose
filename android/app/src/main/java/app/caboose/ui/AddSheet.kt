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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp

/** Something Caboose can be told to do with the next message. [needs] says what is missing for it right now. */
class Todo(val mode: String, val icon: ImageVector, val label: String, val needs: String? = null)

/** The menu of the **+** button: what to attach first, then what to do. Everything in it can be scrolled to. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddSheet(
    onClose: () -> Unit, canAttach: Boolean, photos: Boolean, onPhoto: () -> Unit, onCamera: () -> Unit, onFile: () -> Unit,
    todo: List<Todo>, /** Null where the switch stands above the text box. */ aloud: Boolean?, onAloud: (Boolean) -> Unit, onPick: (String) -> Unit,
) = ModalBottomSheet(onDismissRequest = onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = C.bg, contentColor = C.text, shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)) {
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).navigationBarsPadding().padding(bottom = 16.dp)) {
        if (canAttach) {
            if (photos) { AddRow(Ic.Image, "Photo") { onClose(); onPhoto() }; AddRow(Ic.Camera, "Camera") { onClose(); onCamera() } }
            AddRow(Ic.Attach, "File") { onClose(); onFile() }
            if (todo.isNotEmpty() || aloud != null) { Spacer(Modifier.height(8.dp)); Rule(color = C.line); Spacer(Modifier.height(8.dp)) }
        }
        todo.forEach { t -> AddRow(t.icon, t.label, t.needs) { onClose(); onPick(t.mode) } }
        aloud?.let { on ->
            Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).focusRing(CardShape).toggleable(on, role = Role.Switch, onValueChange = onAloud), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) { Lamp(if (on) C.green else C.line) }
                Text("Read answers aloud", style = T.bold, color = C.text, modifier = Modifier.weight(1f))
                Text(if (on) "On" else "Off", style = T.small, color = C.text2)
            }
        }
    }
}

/** One that cannot work now is dim, says why, and does nothing. */
@Composable
private fun AddRow(icon: ImageVector, label: String, needs: String? = null, onClick: () -> Unit) =
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).focusRing(CardShape).clickable(enabled = needs == null, role = Role.Button, onClick = onClick).padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Image(rememberVectorPainter(icon), null, colorFilter = ColorFilter.tint(C.text), modifier = Modifier.size(24.dp).alpha(if (needs == null) 1f else 0.5f))
        Column(Modifier.weight(1f)) {
            Text(label, style = T.bold, color = if (needs == null) C.text else C.text2)
            needs?.let { Text(it, style = T.small, color = C.text2) }
        }
    }
