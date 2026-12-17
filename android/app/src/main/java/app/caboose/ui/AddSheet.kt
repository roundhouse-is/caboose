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

/** The menu of the **+** button: what to attach, what to do with the next message, and what holds until it is turned off. Everything in it can be scrolled to. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddSheet(
    onClose: () -> Unit, canAttach: Boolean, photos: Boolean, onPhoto: () -> Unit, onCamera: () -> Unit, onFile: () -> Unit, /** A bill or a letter. Null where none can be read now. */ onBill: (() -> Unit)?,
    todo: List<Todo>, /** Null when there is nothing to switch, for both. */ auto: Boolean?, onAuto: (Boolean) -> Unit, aloud: Boolean?, onAloud: (Boolean) -> Unit, onPick: (String) -> Unit, onConnections: () -> Unit = {},
) = ModalBottomSheet(onDismissRequest = onClose, sheetState = wholeSheet(), containerColor = C.bg, contentColor = C.text, shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)) {
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).navigationBarsPadding().padding(bottom = 16.dp)) {
        if (canAttach) {
            if (photos) { AddRow(Ic.Image, "Photo") { onClose(); onPhoto() }; AddRow(Ic.Camera, "Camera") { onClose(); onCamera() } }
            AddRow(Ic.Attach, "File") { onClose(); onFile() }
        }
        if (canAttach && (todo.isNotEmpty() || onBill != null)) Apart()
        onBill?.let { AddRow(Ic.Bill, "Scan a bill or letter") { onClose(); it() } }
        todo.forEach { t -> AddRow(t.icon, t.label, t.needs) { onClose(); onPick(t.mode) } }
        if ((canAttach || todo.isNotEmpty() || onBill != null) && (auto != null || aloud != null)) Apart()
        auto?.let { AddSwitch("Auto mode", "Runs every tool without asking", it, C.amber, onAuto) }
        aloud?.let { AddSwitch("Read answers aloud", "Speaks each new answer", it, C.green, onAloud) }
        if (canAttach || todo.isNotEmpty() || onBill != null || auto != null || aloud != null) Apart()
        AddRow(Ic.Plug, "Connections", "Search, memory, mail and services", trailing = Ic.Chevron) { onClose(); onConnections() }
    }
}

@Composable
private fun Apart() { Spacer(Modifier.height(8.dp)); Rule(color = C.line); Spacer(Modifier.height(8.dp)) }

@Composable
private fun AddSwitch(label: String, detail: String, on: Boolean, lamp: Color, onChange: (Boolean) -> Unit) =
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).focusRing(CardShape).toggleable(on, role = Role.Switch, onValueChange = onChange).padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Box(Modifier.size(iconSize()), contentAlignment = Alignment.Center) { Lamp(if (on) lamp else C.edge, size = iconSize(10)) }
        TitleAndDetail(label, detail, Modifier.weight(1f), strong = true)
        Text(if (on) "On" else "Off", style = T.small, color = C.text)
    }

/** One that cannot work now is dim, says why, and does nothing. */
@Composable
private fun AddRow(icon: ImageVector, label: String, needs: String? = null, trailing: ImageVector? = null, onClick: () -> Unit) =
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).focusRing(CardShape).clickable(enabled = needs == null, role = Role.Button, onClick = onClick).padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Image(rememberVectorPainter(icon), null, colorFilter = ColorFilter.tint(if (needs == null) C.text else C.edge), modifier = Modifier.size(iconSize()))
        Column(Modifier.weight(1f)) {
            Text(label, style = T.bold, color = if (needs == null) C.text else C.text2)
            needs?.let { Text(it, style = T.small, color = C.text2) }
        }
        trailing?.let { Image(rememberVectorPainter(it), null, colorFilter = ColorFilter.tint(C.text3), modifier = Modifier.size(18.dp)) }
    }
