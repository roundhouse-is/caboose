package app.caboose.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.caboose.data.Prefs
import app.caboose.data.Settings
import app.caboose.mem.MemSpace
import app.caboose.mem.MemSpaces

/** The space in use. Drawn only when there is something to choose. */
@Composable
fun MemSpaceRow(prefs: Prefs, s: Settings, choice: MemSpaces.Choice) {
    var open by remember { mutableStateOf(false) }
    val names = (choice as? MemSpaces.Choice.Names)?.all
    if (names != null) ValueRow("Space", MemSpaces.name(s)) { open = true }
    if (s.memSpaceGone.isNotBlank()) Text(MemSpaces.goneLine(s.memSpaceGone), style = T.small, color = C.text2)
    if (open && names != null) AlertDialog(onDismissRequest = { open = false }, containerColor = C.surface, title = { Text("Space", style = T.bold, color = C.text) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Column(Modifier.selectableGroup()) { names.forEach { sp -> Name(sp, sp.id == s.memSpace) { prefs.update { MemSpaces.choose(it, sp) }; open = false } } }
                if (s.memSync) Text("Chats that are already in your Mem stay where they are.", style = T.small, color = C.text2, modifier = Modifier.padding(top = 8.dp))
            }
        }, confirmButton = { TextAction("Close", C.text2) { open = false } })
}

@Composable
private fun Name(sp: MemSpace, on: Boolean, onClick: () -> Unit) =
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).focusRing(CardShape).selectable(on, role = Role.RadioButton, onClick = onClick).padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        RadioMark(on)
        Text(sp.name, style = T.body, color = C.text)
    }
